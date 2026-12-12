package com.example.booking.support;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Base for tests that run the whole assistant: real Postgres (pgvector image, Flyway migrations),
 * stub chat model, MockMvc. One container is started once per JVM and shared by all subclasses. The
 * MCP server is not part of this base: a subclass adds the URL of a fake or real one with its own
 * {@code @DynamicPropertySource}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(StubModelsConfig.class)
public abstract class PostgresIntegrationTest {

  @ServiceConnection
  public static final PostgreSQLContainer POSTGRES =
      new PostgreSQLContainer(
              DockerImageName.parse("pgvector/pgvector:pg18").asCompatibleSubstituteFor("postgres"))
          // The vector extension needs a superuser; the init script runs as one, before Flyway.
          .withInitScript("pgvector-extension.sql");

  static {
    POSTGRES.start();
  }

  @Autowired protected MockMvc mockMvc;
  @Autowired protected JdbcClient jdbc;
  @Autowired protected ScriptedChatModel model;
  @Autowired protected KeywordEmbeddingModel embeddings;

  @BeforeEach
  void resetStubs() {
    model.reset();
    embeddings.reset();
  }

  /** Chunks in a vector table of the assistant schema. */
  protected int vectorRows(String table) {
    return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
  }

  protected void clearVectorTable(String table) {
    jdbc.sql("DELETE FROM " + table).update();
  }

  /** Stored events of one conversation (user, assistant and tool messages). */
  protected int storedEvents(String conversationId) {
    return jdbc.sql("SELECT count(*) FROM ai_session_event WHERE session_id = :id")
        .param("id", conversationId)
        .query(Integer.class)
        .single();
  }
}
