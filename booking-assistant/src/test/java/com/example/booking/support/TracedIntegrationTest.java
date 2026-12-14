package com.example.booking.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/**
 * Base for tests that look at traces: the assistant on a real port (so the stream runs the way it
 * does in production), tracing switched on, and the spans kept in memory. A plain
 * {@code @SpringBootTest} turns Boot's propagator into a no-op, so {@code @AutoConfigureTracing} is
 * needed; nothing is exported (application-test.yml switches the OTLP exporter off).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTracing
@Import(TracedIntegrationTest.InMemoryExporterConfig.class)
public abstract class TracedIntegrationTest extends McpBackedIntegrationTest {

  @TestConfiguration(proxyBeanMethods = false)
  static class InMemoryExporterConfig {
    // Boot adds every SpanExporter bean to its span processor.
    @Bean
    InMemorySpanExporter inMemorySpanExporter() {
      return InMemorySpanExporter.create();
    }
  }

  @LocalServerPort protected int port;
  @Autowired protected InMemorySpanExporter spans;
  @Autowired protected SdkTracerProvider tracerProvider;

  private final HttpClient http = HttpClient.newHttpClient();

  /**
   * Server spans of the requests sent since the last reset, by span name, e.g. "http post
   * /api/chat".
   */
  private final Map<String, Integer> requestSpansSent = new HashMap<>();

  @AfterEach
  void forgetSpans() {
    // Wait for the server span of every request first, or one that ends late (the stream's) lands
    // after the reset and leaks into the next test.
    exportedSpans();
    spans.reset();
    requestSpansSent.clear();
  }

  /** POST /api/chat; returns the HTTP status. Extra headers come as name, value pairs. */
  protected int postChat(String conversationId, String message, String... headers)
      throws IOException, InterruptedException {
    return send("/api/chat", conversationId, message, headers).statusCode();
  }

  /** POST /api/chat/stream; returns the whole event stream once it has closed. */
  protected String postStream(String conversationId, String message, String... headers)
      throws IOException, InterruptedException {
    return send("/api/chat/stream", conversationId, message, headers).body();
  }

  private HttpResponse<String> send(
      String path, String conversationId, String message, String... headers)
      throws IOException, InterruptedException {
    requestSpansSent.merge("http post " + path, 1, Integer::sum);
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .POST(
                HttpRequest.BodyPublishers.ofString(StreamRequests.body(conversationId, message)));
    for (int i = 0; i < headers.length; i += 2) {
      request.header(headers[i], headers[i + 1]);
    }
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  protected int get(String path) throws IOException, InterruptedException {
    return http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).GET().build(),
            HttpResponse.BodyHandlers.ofString())
        .statusCode();
  }

  /**
   * Spans end on other threads, possibly after the response: the stream's server span is ended by
   * the async listener when the client already has the whole body. Wait until the server span of
   * every request sent is exported, then read.
   */
  protected List<SpanData> exportedSpans() {
    await()
        .atMost(Duration.ofSeconds(10))
        .untilAsserted(() -> {
          tracerProvider.forceFlush().join(10, TimeUnit.SECONDS);
          List<SpanData> exported = new ArrayList<>(spans.getFinishedSpanItems());
          requestSpansSent.forEach((name, sent) ->
              assertThat(exported.stream().filter(span -> span.getName().equals(name)))
                  .as("exported spans named %s", name)
                  .hasSize(sent));
        });
    return new ArrayList<>(spans.getFinishedSpanItems());
  }

  protected List<SpanData> spansNamed(String name) {
    return exportedSpans().stream().filter(span -> span.getName().equals(name)).toList();
  }

  protected static Map<String, String> attributes(SpanData span) {
    return span.getAttributes().asMap().entrySet().stream()
        .collect(Collectors.toMap(e -> e.getKey().getKey(), e -> String.valueOf(e.getValue())));
  }
}
