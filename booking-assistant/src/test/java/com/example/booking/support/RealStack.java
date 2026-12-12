package com.example.booking.support;

import java.nio.file.Path;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * The real stack behind the end-to-end tests: one Postgres container set up by the same script as
 * docker compose ({@code infra/postgres/init/01-init.sql}: two schemas, two users, no cross-access)
 * and the real booking-mcp-server jar running as a child process. The scripted end-to-end tests
 * ({@link RealMcpServerTestBase}) and the opt-in evaluation with a real model share it, so both
 * prove that each app works with the limited user it gets in production.
 *
 * <p>Container and server start once per JVM, when this class is first used.
 */
public final class RealStack {

  /** Not the key of application-test.yml, so a default that happened to match proves nothing. */
  public static final String API_KEY = "e2e-key-1f3a9c";

  private static final String BOOKING_PASSWORD = "booking-pw";
  private static final String ASSISTANT_PASSWORD = "assistant-pw";

  public static final PostgreSQLContainer POSTGRES =
      new PostgreSQLContainer(
              DockerImageName.parse("pgvector/pgvector:pg18").asCompatibleSubstituteFor("postgres"))
          .withDatabaseName("airline")
          .withEnv("BOOKING_DB_PASSWORD", BOOKING_PASSWORD)
          .withEnv("ASSISTANT_DB_PASSWORD", ASSISTANT_PASSWORD)
          // Runs once, on the empty data directory, as the superuser (it uses psql's \getenv, so
          // it cannot go through withInitScript, which sends the file over JDBC).
          .withCopyFileToContainer(
              MountableFile.forHostPath(
                  Path.of("..", "infra", "postgres", "init", "01-init.sql")
                      .toAbsolutePath()
                      .normalize()),
              "/docker-entrypoint-initdb.d/01-init.sql")
          // The image prints "ready" for the temporary server and again for the real one.
          .waitingFor(
              Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2));

  public static final RealMcpServer SERVER;

  /** The superuser, for checking and arranging data in both schemas from the outside. */
  public static final JdbcClient DB;

  static {
    POSTGRES.start();
    SERVER = RealMcpServer.start(POSTGRES.getJdbcUrl(), "booking_app", BOOKING_PASSWORD, API_KEY);
    DB =
        JdbcClient.create(
            new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
  }

  private RealStack() {}

  /** Points the assistant at the container (as assistant_app) and at the real server. */
  public static void register(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", () -> "assistant_app");
    registry.add("spring.datasource.password", () -> ASSISTANT_PASSWORD);
    registry.add("spring.ai.mcp.client.streamable-http.connections.booking.url", SERVER::url);
    registry.add("app.mcp.api-key", () -> API_KEY);
  }
}
