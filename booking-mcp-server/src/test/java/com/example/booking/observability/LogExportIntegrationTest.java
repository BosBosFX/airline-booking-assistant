package com.example.booking.observability;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.example.booking.support.PostgresIntegrationTest;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.logs.SdkLoggerProvider;
import io.opentelemetry.sdk.logs.data.LogRecordData;
import io.opentelemetry.sdk.testing.exporter.InMemoryLogRecordExporter;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;

/**
 * A log line written inside a traced MCP request reaches the OpenTelemetry SDK with the request's
 * trace id and the correlation id.
 *
 * <p>Every Spring context adds its own appender to the one root logger of the JVM, and each line
 * goes to the SDK of every context that is still alive. Boot resets Logback (all appenders are
 * detached) when a context starts after another one has closed, because closing calls the logging
 * system's cleanUp. A context cached from an earlier class can therefore have lost its appender.
 * This class has a context of its own (its own {@code @Import}), started just before its tests and
 * closed after the class by {@code @DirtiesContext}, so its appender is there for every test.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTracing
@Import(LogExportIntegrationTest.InMemoryLogExporterConfig.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class LogExportIntegrationTest extends PostgresIntegrationTest {

  private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
  private static final String TRACEPARENT = "00-" + TRACE_ID + "-00f067aa0ba902b7-01";
  private static final AttributeKey<String> CORRELATION_ID =
      AttributeKey.stringKey("correlationId");

  @TestConfiguration(proxyBeanMethods = false)
  static class InMemoryLogExporterConfig {
    // Boot adds every LogRecordExporter bean to its log record processor.
    @Bean
    InMemoryLogRecordExporter inMemoryLogRecordExporter() {
      return InMemoryLogRecordExporter.create();
    }
  }

  @LocalServerPort int port;
  @Autowired InMemoryLogRecordExporter logs;
  @Autowired SdkLoggerProvider loggerProvider;

  private McpSyncClient client;

  @BeforeEach
  void connect() {
    HttpClientStreamableHttpTransport transport =
        HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
            .endpoint("/mcp")
            .openConnectionOnStartup(false)
            .addHttpRequestCustomizer((request, method, uri, body, context) ->
                request
                    .header("X-API-Key", "test-key")
                    .header("X-Correlation-Id", "corr-log-1")
                    .header("traceparent", TRACEPARENT))
            .build();
    client = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(30)).build();
    client.initialize();
    exportedLogs(); // flush what start-up and the set-up wrote
    logs.reset();
  }

  @AfterEach
  void disconnect() {
    client.closeGracefully();
    exportedLogs();
    logs.reset();
  }

  @Test
  void theToolLineCarriesTheTraceIdTheCorrelationIdAndTheServiceName() {
    client.callTool(
        CallToolRequest.builder("search_flights")
            .arguments(
                Map.of(
                    "origin", "DXB", "destination", "LHR", "date", seedDay.plusDays(1).toString()))
            .build());

    LogRecordData line = onlyLineStartingWith("tool=search_flights outcome=ok");
    assertThat(line.getSpanContext().getTraceId()).isEqualTo(TRACE_ID);
    assertThat(line.getSpanContext().getSpanId()).isNotEqualTo("0000000000000000");
    assertThat(line.getAttributes().asMap()).containsOnlyKeys(CORRELATION_ID);
    assertThat(line.getAttributes().get(CORRELATION_ID)).isEqualTo("corr-log-1");
    assertThat(line.getResource().getAttributes().asMap())
        .containsEntry(AttributeKey.stringKey("service.name"), "booking-mcp-server");
    assertThat(line.getSeverityText()).isEqualTo("INFO");
  }

  @Test
  void aLineOutsideARequestHasNoTraceAndNoCorrelationId() {
    LoggerFactory.getLogger("com.example.booking.test").info("outside-request-probe");

    LogRecordData line = onlyLineStartingWith("outside-request-probe");
    assertThat(line.getSpanContext().isValid()).isFalse();
    assertThat(line.getAttributes().isEmpty()).isTrue();
  }

  @Test
  void theSdksOwnLinesAreNotExported() {
    LoggerFactory.getLogger("io.opentelemetry.exporter.test").warn("sdk-own-line-probe");
    LoggerFactory.getLogger("com.example.booking.test").warn("normal-line-probe");

    waitUntilExported("normal-line-probe");

    assertThat(exportedLogs())
        .extracting(line -> line.getBodyValue().asString())
        .contains("normal-line-probe")
        .doesNotContain("sdk-own-line-probe");
  }

  private LogRecordData onlyLineStartingWith(String start) {
    waitUntilExported(start);
    List<LogRecordData> found =
        exportedLogs().stream()
            .filter(line -> line.getBodyValue().asString().startsWith(start))
            .toList();
    assertThat(found).as("log lines starting with '%s'", start).hasSize(1);
    return found.get(0);
  }

  /**
   * One forceFlush is not enough. The SDK's batch worker completes a flush request before it clears
   * it, so a second forceFlush right after the first can get that finished result back and return
   * without flushing; the line then stays queued and is exported up to a second later. So flush
   * again until the line is there.
   */
  private void waitUntilExported(String start) {
    await()
        .atMost(Duration.ofSeconds(10))
        .until(() ->
            exportedLogs().stream()
                .anyMatch(line -> line.getBodyValue().asString().startsWith(start)));
  }

  /** The batch processor exports late; force it out, then read. */
  private List<LogRecordData> exportedLogs() {
    loggerProvider.forceFlush().join(10, TimeUnit.SECONDS);
    return new ArrayList<>(logs.getFinishedLogRecordItems());
  }
}
