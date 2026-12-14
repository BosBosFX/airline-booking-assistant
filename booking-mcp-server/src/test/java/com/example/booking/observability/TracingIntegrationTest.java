package com.example.booking.observability;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.support.PostgresIntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.json.JsonMapper;

/**
 * Traces on the server, with a real MCP client that sends a W3C traceparent. Plain
 * {@code @SpringBootTest} makes Boot's propagator a no-op, so {@code @AutoConfigureTracing} turns
 * it on; the spans stay in memory (application-test.yml switches the OTLP exporter off).
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureTracing
@Import(TracingIntegrationTest.InMemoryExporterConfig.class)
class TracingIntegrationTest extends PostgresIntegrationTest {

  private static final String TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
  private static final String CALLER_SPAN_ID = "00f067aa0ba902b7";
  private static final String TRACEPARENT = "00-" + TRACE_ID + "-" + CALLER_SPAN_ID + "-01";
  private static final String PROBE_EMAIL = "pii-probe-4711@example.com";
  private static final String PROBE_FIRST_NAME = "Zebedee";
  private static final String PROBE_LAST_NAME = "Quixote";

  @TestConfiguration(proxyBeanMethods = false)
  static class InMemoryExporterConfig {
    // Boot adds every SpanExporter bean to its span processor.
    @Bean
    InMemorySpanExporter inMemorySpanExporter() {
      return InMemorySpanExporter.create();
    }
  }

  @LocalServerPort int port;
  @Autowired InMemorySpanExporter spans;
  @Autowired SdkTracerProvider tracerProvider;
  @Autowired MeterRegistry meters;

  private final JsonMapper json = JsonMapper.builder().build();
  private McpSyncClient client;

  @BeforeEach
  void connect() {
    // No reset here: PostgresIntegrationTest's @BeforeEach has just run its own JdbcClient query
    // with no parent, and the tests below must see that it left no span.
    HttpClientStreamableHttpTransport transport =
        HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
            .endpoint("/mcp")
            .openConnectionOnStartup(false)
            .addHttpRequestCustomizer((request, method, uri, body, context) ->
                request.header("X-API-Key", "test-key").header("traceparent", TRACEPARENT))
            .build();
    client = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(30)).build();
    client.initialize();
  }

  @AfterEach
  void disconnect() {
    client.closeGracefully();
    forgetSpansOfEarlierTests();
  }

  @Test
  void theMcpRequestContinuesTheCallersTraceAndTheToolSpanIsItsChild() {
    call("search_flights", Map.of("origin", "DXB", "destination", "LHR", "date", day(1)));

    SpanData tool = onlySpanNamed("tool search_flights");
    SpanData request = spanById(tool.getParentSpanId());
    assertThat(request.getName()).isEqualTo("http post /mcp");
    assertThat(request.getTraceId()).isEqualTo(TRACE_ID);
    assertThat(request.getParentSpanId()).isEqualTo(CALLER_SPAN_ID);
    assertThat(tool.getTraceId()).isEqualTo(TRACE_ID);
  }

  @Test
  void theToolSpanCarriesOnlyTheToolNameAndTheOutcome() {
    call("search_flights", Map.of("origin", "DXB", "destination", "LHR", "date", day(1)));

    SpanData tool = onlySpanNamed("tool search_flights");
    assertThat(attributes(tool))
        .containsEntry("tool", "search_flights")
        .containsEntry("outcome", "ok")
        .hasSize(2);
  }

  @Test
  void sqlSpansExistBelowTheToolSpanAndHoldPlaceholdersNotValues() {
    call("search_flights", Map.of("origin", "DXB", "destination", "LHR", "date", day(1)));

    SpanData tool = onlySpanNamed("tool search_flights");
    // Every query and connection span is below the tool span: the base class's query in
    // @BeforeEach (no parent) must not appear as a span of its own.
    List<SpanData> queries = spansNamed("query");
    assertThat(queries).isNotEmpty();
    for (SpanData query : queries) {
      assertThat(isDescendantOf(query, tool)).as("query span %s below the tool", query).isTrue();
    }
    assertThat(spansNamed("connection")).isNotEmpty();
    for (SpanData connection : spansNamed("connection")) {
      assertThat(isDescendantOf(connection, tool)).as("connection span below the tool").isTrue();
    }
    // The SQL text is kept in an attribute such as jdbc.query[0]; parameters would be jdbc.params.
    assertThat(queries)
        .anySatisfy(query ->
            assertThat(attributes(query).toString())
                .contains("select")
                .contains("?")
                .doesNotContain("DXB", "LHR"));
    assertThat(allAttributeKeys()).noneMatch(key -> key.startsWith("jdbc.params"));
  }

  @Test
  void aBookingFlowLeavesNoEmailNameTokenOrSeedValueInAnySpan() {
    CallToolResult prepared =
        call(
            "prepare_booking",
            Map.of(
                "flightNumber",
                "OX101",
                "date",
                day(1),
                "fareClass",
                "ECONOMY_FLEX",
                "passengers",
                List.of(Map.of("firstName", PROBE_FIRST_NAME, "lastName", PROBE_LAST_NAME)),
                "email",
                PROBE_EMAIL));
    assertThat(prepared.isError()).isFalse();
    String token = json.readTree(text(prepared)).path("confirmationToken").asString();
    CallToolResult confirmed = call("confirm_booking", Map.of("confirmationToken", token));
    assertThat(confirmed.isError()).isFalse();
    String reference = json.readTree(text(confirmed)).path("reference").asString();
    call("get_booking", Map.of("reference", reference, "email", PROBE_EMAIL));

    List<SpanData> exported = exportedSpans();
    // Not vacuous: the three tools and their SQL are there.
    assertThat(exported)
        .extracting(SpanData::getName)
        .contains("tool prepare_booking", "tool confirm_booking", "tool get_booking", "query");
    String everything = describeAll(exported);
    assertThat(everything)
        .doesNotContain(PROBE_EMAIL, PROBE_FIRST_NAME, PROBE_LAST_NAME, token, reference)
        .doesNotContain("jane.doe@example.com", "john.roe@example.com");
  }

  @Test
  void aHealthCheckCreatesNoSpanButAToolCallDoes() throws Exception {
    HttpResponse<String> health =
        HttpClient.newHttpClient()
            .send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health"))
                    .GET()
                    .build(),
                HttpResponse.BodyHandlers.ofString());
    assertThat(health.statusCode()).isEqualTo(200);
    call("search_flights", Map.of("origin", "DXB", "destination", "LHR", "date", day(1)));

    List<SpanData> exported = exportedSpans();
    assertThat(exported).extracting(SpanData::getName).contains("tool search_flights");
    assertThat(describeAll(exported)).doesNotContain("actuator");
    // The health check's own database connections have the dropped request as parent: no spans.
    SpanData tool = onlySpanNamed("tool search_flights");
    for (SpanData span : exported) {
      if (span.getName().equals("query") || span.getName().equals("connection")) {
        assertThat(isDescendantOf(span, tool)).as("SQL span %s below the tool", span).isTrue();
      }
    }
  }

  @Test
  void theToolTimerHasAnOutcomeTagForSuccessAndForAValidationError() {
    call("search_flights", Map.of("origin", "DXB", "destination", "LHR", "date", day(1)));
    CallToolResult invalid =
        call("search_flights", Map.of("origin", "LONDON", "destination", "LHR", "date", day(1)));
    assertThat(invalid.isError()).isTrue();

    assertThat(
            meters
                .find("mcp.tool.calls")
                .tag("tool", "search_flights")
                .tag("outcome", "ok")
                .timer())
        .isNotNull();
    assertThat(
            meters
                .find("mcp.tool.calls")
                .tag("tool", "search_flights")
                .tag("outcome", "VALIDATION_ERROR")
                .timer())
        .isNotNull();
  }

  private CallToolResult call(String tool, Map<String, Object> arguments) {
    return client.callTool(CallToolRequest.builder(tool).arguments(arguments).build());
  }

  private static String text(CallToolResult result) {
    return ((TextContent) result.content().get(0)).text();
  }

  /** The batch processor exports late, so flush first, or an old span lands after the reset. */
  private void forgetSpansOfEarlierTests() {
    tracerProvider.forceFlush().join(10, TimeUnit.SECONDS);
    spans.reset();
  }

  /** Spans end on the server thread before the response is complete; force the batch out. */
  private List<SpanData> exportedSpans() {
    tracerProvider.forceFlush().join(10, TimeUnit.SECONDS);
    return new ArrayList<>(spans.getFinishedSpanItems());
  }

  private List<SpanData> spansNamed(String name) {
    return exportedSpans().stream().filter(span -> span.getName().equals(name)).toList();
  }

  private SpanData onlySpanNamed(String name) {
    List<SpanData> found = spansNamed(name);
    assertThat(found).as("spans named %s", name).hasSize(1);
    return found.get(0);
  }

  private SpanData spanById(String spanId) {
    return exportedSpans().stream()
        .filter(span -> span.getSpanId().equals(spanId))
        .findFirst()
        .orElseThrow();
  }

  private boolean isDescendantOf(SpanData span, SpanData ancestor) {
    Map<String, SpanData> byId =
        exportedSpans().stream().collect(Collectors.toMap(SpanData::getSpanId, s -> s));
    SpanData current = span;
    while (current != null && !current.getParentSpanId().equals(ancestor.getSpanId())) {
      current = byId.get(current.getParentSpanId());
    }
    return current != null;
  }

  private static Map<String, String> attributes(SpanData span) {
    return span.getAttributes().asMap().entrySet().stream()
        .collect(Collectors.toMap(e -> e.getKey().getKey(), e -> String.valueOf(e.getValue())));
  }

  private List<String> allAttributeKeys() {
    return exportedSpans().stream().flatMap(span -> attributes(span).keySet().stream()).toList();
  }

  /** Every name, attribute and event of every span as one string, to search for forbidden text. */
  private static String describeAll(List<SpanData> exported) {
    StringBuilder all = new StringBuilder();
    for (SpanData span : exported) {
      all.append(span.getName()).append(' ').append(span.getAttributes()).append(' ');
      span.getEvents().forEach(event -> all.append(event.getName()).append(event.getAttributes()));
      all.append(span.getStatus().getDescription()).append('\n');
    }
    return all.toString();
  }
}
