package com.example.booking.support;

import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The real booking-mcp-server, started from its jar as a separate JVM. It cannot run inside the
 * test JVM: both apps use the package {@code com.example.booking} and share class names (for
 * example {@code CorrelationIdFilter}), so their classes would collide on one classpath. A child
 * process also behaves like the deployed one: its own Spring context, its own log, a real network
 * hop, no help from the test's classpath.
 *
 * <p>Its console log (one JSON object per line, ECS format) goes to a file, so a test can check
 * what the server saw: the tool name, the outcome and the correlation id of each call.
 */
public final class RealMcpServer implements AutoCloseable {

  /** One server log line, reduced to the fields the tests look at. */
  public record LogEntry(String level, String message, String correlationId, String traceId) {}

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final Process process;
  private final Path logFile;
  private final int port;

  private RealMcpServer(Process process, Path logFile, int port) {
    this.process = process;
    this.logFile = logFile;
    this.port = port;
  }

  /**
   * Starts the jar and waits until it reports healthy (Flyway has run by then, so the booking
   * schema and the demo data exist).
   */
  public static RealMcpServer start(
      String jdbcUrl, String dbUser, String dbPassword, String apiKey) {
    Path jar = serverJar();
    int port = freePort();
    Path logFile = Path.of("target", "real-mcp-server.log").toAbsolutePath();
    try {
      Files.createDirectories(logFile.getParent());
      Path java = Path.of(System.getProperty("java.home"), "bin", "java");
      // The three management flags keep the child's OTLP exporters (spans, metrics, logs) off,
      // whatever OTEL_* variables the developer's shell has (Boot maps OTEL_EXPORTER_OTLP_ENDPOINT
      // and MANAGEMENT_OPENTELEMETRY_OTLP_ENDPOINT also counts). Propagation stays on,
      // so the server still continues the trace it receives and logs its traceId.
      //
      // UTC like the containers: the seed dates flights from CURRENT_DATE, and the JDBC driver sets
      // the session time zone from the JVM's. On a machine east of UTC the seed's "today" would be
      // a day ahead of the tests' UTC date for part of the night, and every flight a day off.
      ProcessBuilder builder =
          new ProcessBuilder(
                  java.toString(),
                  "-Xmx256m",
                  "-Duser.timezone=UTC",
                  "-jar",
                  jar.toString(),
                  "--management.tracing.export.otlp.enabled=false",
                  "--management.otlp.metrics.export.enabled=false",
                  "--management.logging.export.otlp.enabled=false")
              .redirectErrorStream(true)
              .redirectOutput(logFile.toFile());
      // Same variable names as the deployed server (see its application.yml and .env.example).
      builder
          .environment()
          .putAll(
              Map.of(
                  "PORT", String.valueOf(port),
                  "MCP_API_KEY", apiKey,
                  "BOOKING_DB_URL", jdbcUrl,
                  "BOOKING_DB_USER", dbUser,
                  "BOOKING_DB_PASSWORD", dbPassword));
      RealMcpServer server = new RealMcpServer(builder.start(), logFile, port);
      // The JVM that runs the tests ends without calling anything on a static field.
      Runtime.getRuntime().addShutdownHook(new Thread(server::close));
      server.awaitHealthy();
      return server;
    } catch (IOException e) {
      throw new IllegalStateException("Could not start " + jar, e);
    }
  }

  private static Path serverJar() {
    // failsafe sets the property (see booking-assistant/pom.xml). The fallback is only for running
    // a test from an IDE, where the property is missing; the version is hard-coded because an IDE
    // does not filter it in, so bump it together with the parent pom version.
    String configured = System.getProperty("booking.mcp.server.jar");
    Path jar =
        Path.of(
                configured != null
                    ? configured
                    : "../booking-mcp-server/target/booking-mcp-server-0.1.0-SNAPSHOT.jar")
            .toAbsolutePath()
            .normalize();
    if (!Files.isRegularFile(jar)) {
      throw new IllegalStateException(
          "The MCP server jar is missing: "
              + jar
              + ". Build it with ./mvnw -pl booking-mcp-server,booking-assistant verify"
              + " (or ./mvnw verify from the repository root). -am does not build it: the server is"
              + " not a Maven dependency of the assistant.");
    }
    return jar;
  }

  /**
   * A free port, found by opening and closing a socket. Another process could take it before the
   * server binds it (a small race). The server takes its port from the PORT variable only, so there
   * is no way to ask it to pick one and report it; if this ever flakes, retry the start.
   */
  private static int freePort() {
    try (ServerSocket socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  private void awaitHealthy() {
    HttpClient client = HttpClient.newHttpClient();
    HttpRequest health =
        HttpRequest.newBuilder(URI.create(url() + "/actuator/health")).GET().build();
    try {
      await()
          .atMost(Duration.ofSeconds(120))
          .pollInterval(Duration.ofMillis(300))
          .ignoreExceptions()
          .until(() -> {
            if (!process.isAlive()) {
              throw new IllegalStateException("The MCP server stopped during start-up:\n" + tail());
            }
            return client.send(health, HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
          });
    } catch (RuntimeException e) {
      close();
      throw new IllegalStateException("The MCP server did not become healthy:\n" + tail(), e);
    }
  }

  public String url() {
    return "http://localhost:" + port;
  }

  public Path logFile() {
    return logFile;
  }

  /** Every parseable log line so far, oldest first. */
  public List<LogEntry> logEntries() {
    try {
      return Files.readAllLines(logFile).stream()
          .map(RealMcpServer::parse)
          .filter(entry -> entry != null)
          .toList();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  private static LogEntry parse(String line) {
    if (!line.startsWith("{")) {
      return null;
    }
    try {
      JsonNode node = JSON.readTree(line);
      return new LogEntry(
          node.path("log").path("level").asString(""),
          node.path("message").asString(""),
          node.path("correlationId").asString(null),
          node.path("traceId").asString(null));
    } catch (RuntimeException e) {
      return null;
    }
  }

  private String tail() {
    try {
      List<String> lines = Files.readAllLines(logFile);
      return String.join("\n", lines.subList(Math.max(0, lines.size() - 40), lines.size()));
    } catch (IOException e) {
      return "(no log: " + e.getMessage() + ")";
    }
  }

  /** Asks the server to stop (SIGTERM, so Spring shuts down cleanly), then forces it. */
  @Override
  public void close() {
    process.destroy();
    try {
      if (!process.waitFor(10, TimeUnit.SECONDS)) {
        process.destroyForcibly();
      }
    } catch (InterruptedException e) {
      process.destroyForcibly();
      Thread.currentThread().interrupt();
    }
  }
}
