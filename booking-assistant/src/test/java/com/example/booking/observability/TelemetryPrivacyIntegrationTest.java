package com.example.booking.observability;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.support.FakeMcpServer.ToolOutput;
import com.example.booking.support.TracedIntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.env.Environment;

/**
 * What a trace or a metric may never hold: the user's message, names, emails, tokens and the id of
 * the conversation. A chat with a RAG search, a guarded booking tool and a SQL-backed memory runs
 * on POST and on the stream; then every span and every meter tag is searched for the probes.
 */
@ExtendWith(OutputCaptureExtension.class)
class TelemetryPrivacyIntegrationTest extends TracedIntegrationTest {

  private static final String EMAIL = "pii-probe-4711@example.com";
  private static final String FIRST_NAME = "Zebedee";
  private static final String LAST_NAME = "Quixote";
  private static final String MARKER = "marker-8c1f2a";
  private static final String TOKEN = "tok-probe-9921";

  @Autowired MeterRegistry meters;
  @Autowired Environment environment;

  /** The user writes the email (the email guard needs that), the model calls the booking tool. */
  private String scriptTheChat() {
    String conversationId = UUID.randomUUID().toString();
    MCP.tool(
        "prepare_booking",
        args ->
            ToolOutput.ok(
                "{\"confirmationToken\":\""
                    + TOKEN
                    + "\",\"summary\":\""
                    + FIRST_NAME
                    + " on OX101\"}"));
    model
        .thenCallTool(
            "call-1",
            "prepare_booking",
            "{\"flightNumber\":\"OX101\",\"date\":\"2026-12-21\",\"fareClass\":\"ECONOMY_SAVER\","
                + "\"passengers\":[{\"firstName\":\""
                + FIRST_NAME
                + "\",\"lastName\":\""
                + LAST_NAME
                + "\"}],\"email\":\""
                + EMAIL
                + "\"}")
        .thenReply("Please check " + EMAIL + " and say yes.");
    return conversationId;
  }

  private static String userMessage() {
    return "Book OX101 on 21 Dec for "
        + FIRST_NAME
        + " "
        + LAST_NAME
        + ", email "
        + EMAIL
        + ". "
        + MARKER;
  }

  private void assertNothingPrivateWasRecorded(String conversationId) {
    List<SpanData> exported = exportedSpans();
    // Not vacuous: the chat, the tool, the vector search and SQL are all there.
    assertThat(exported)
        .extracting(SpanData::getName)
        .contains(
            "spring_ai chat_client", "execute_tool prepare_booking", "pg_vector query", "query");
    String everything = describeAll(exported);
    assertThat(everything)
        .doesNotContain(EMAIL, FIRST_NAME, LAST_NAME, MARKER, TOKEN, conversationId)
        .doesNotContain(conversationId.toUpperCase());
    assertThat(
            exported.stream()
                .flatMap(span -> attributes(span).keySet().stream())
                .collect(Collectors.toSet()))
        .doesNotContain("db.vector.query.content", "spring.ai.chat.client.conversation.id");
    assertThat(allMeterTags())
        .noneMatch(tag ->
            tag.contains(EMAIL)
                || tag.contains(FIRST_NAME)
                || tag.contains(LAST_NAME)
                || tag.contains(MARKER)
                || tag.contains(TOKEN)
                || tag.contains(conversationId));
    // The guarded tool was refused or answered, and either way its span says so without content.
    assertThat(attributes(onlyTool(exported, "execute_tool prepare_booking")))
        .containsEntry("booking.tool.outcome", "ok");
  }

  private static SpanData onlyTool(List<SpanData> spans, String name) {
    List<SpanData> found = spans.stream().filter(s -> s.getName().equals(name)).toList();
    assertThat(found).hasSize(1);
    return found.get(0);
  }

  private Set<String> allMeterTags() {
    return meters.getMeters().stream()
        .flatMap(meter -> meter.getId().getTags().stream())
        .map(Tag::getValue)
        .collect(Collectors.toSet());
  }

  private static String describeAll(List<SpanData> exported) {
    StringBuilder all = new StringBuilder();
    for (SpanData span : exported) {
      all.append(span.getName()).append(' ').append(span.getAttributes()).append(' ');
      span.getEvents().forEach(event -> all.append(event.getName()).append(event.getAttributes()));
      all.append(span.getStatus().getDescription()).append('\n');
    }
    return all.toString();
  }

  @Test
  void aChatOnPostLeavesNoPersonalDataNoPromptTextAndNoConversationIdInSpansOrMeters()
      throws Exception {
    String conversationId = scriptTheChat();

    assertThat(postChat(conversationId, userMessage())).isEqualTo(200);

    assertNothingPrivateWasRecorded(conversationId);
  }

  @Test
  void aChatOnTheStreamLeavesNoPersonalDataNoPromptTextAndNoConversationIdInSpansOrMeters()
      throws Exception {
    String conversationId = scriptTheChat();

    assertThat(postStream(conversationId, userMessage())).contains("event:done");

    assertNothingPrivateWasRecorded(conversationId);
  }

  @Test
  void theToolLogLineHasTheTraceIdOfTheRequestAndItsCorrelationId(CapturedOutput output)
      throws Exception {
    MCP.tool("search_flights", args -> ToolOutput.ok("{\"flights\":[]}"));
    model
        .thenCallTool(
            "call-1",
            "search_flights",
            "{\"origin\":\"DXB\",\"destination\":\"LHR\",\"date\":\"2026-12-21\"}")
        .thenReply("Nothing found.");

    postChat(
        UUID.randomUUID().toString(), "Flights DXB to LHR", "X-Correlation-Id", "corr-t4-post");

    String traceId = onlySpanNamed("http post /api/chat").getTraceId();
    assertThat(toolLogLine(output, "search_flights"))
        .contains("\"traceId\":\"" + traceId + "\"")
        .contains("\"correlationId\":\"corr-t4-post\"");
  }

  @Test
  void theToolLogLineOfAStreamHasTheTraceIdAndTheCorrelationIdToo(CapturedOutput output)
      throws Exception {
    MCP.tool("search_flights", args -> ToolOutput.ok("{\"flights\":[]}"));
    model
        .thenCallTool(
            "call-1",
            "search_flights",
            "{\"origin\":\"DXB\",\"destination\":\"LHR\",\"date\":\"2026-12-21\"}")
        .thenReply("Nothing found.");

    postStream(
        UUID.randomUUID().toString(), "Flights DXB to LHR", "X-Correlation-Id", "corr-t4-stream");

    String traceId = onlySpanNamed("http post /api/chat/stream").getTraceId();
    assertThat(toolLogLine(output, "search_flights"))
        .contains("\"traceId\":\"" + traceId + "\"")
        .contains("\"correlationId\":\"corr-t4-stream\"");
  }

  private static String toolLogLine(CapturedOutput output, String tool) {
    List<String> lines =
        output.getAll().lines().filter(l -> l.contains("tool=" + tool + " outcome=ok")).toList();
    assertThat(lines).as("tool log lines").hasSize(1);
    return lines.get(0);
  }

  private SpanData onlySpanNamed(String name) {
    return onlyTool(exportedSpans(), name);
  }

  @Test
  void aHealthCheckCreatesNoSpanAndNeitherDoesSqlWithoutAParent() throws Exception {
    MCP.tool("search_flights", args -> ToolOutput.ok("{\"flights\":[]}"));
    model
        .thenCallTool(
            "call-1",
            "search_flights",
            "{\"origin\":\"DXB\",\"destination\":\"LHR\",\"date\":\"2026-12-21\"}")
        .thenReply("Nothing found.");
    assertThat(get("/api/health")).isEqualTo(200);

    postChat(UUID.randomUUID().toString(), "Flights DXB to LHR");

    // Everything exported belongs to the chat request's one trace: the health request would be a
    // trace of its own, and so would the base class's SQL before this test (no parent).
    List<SpanData> exported = exportedSpans();
    assertThat(exported).extracting(SpanData::getName).contains("http post /api/chat");
    assertThat(exported.stream().map(SpanData::getTraceId).distinct()).hasSize(1);
    assertThat(describeAll(exported)).doesNotContain("/api/health");
  }

  @Test
  void theSpringAiContentPropertiesAreWrittenOutAsFalse() {
    for (String key :
        List.of(
            "spring.ai.chat.client.observations.log-prompt",
            "spring.ai.chat.client.observations.log-completion",
            "spring.ai.chat.observations.log-prompt",
            "spring.ai.chat.observations.log-completion",
            "spring.ai.chat.observations.include-error-logging",
            "spring.ai.tools.observations.include-content",
            "spring.ai.vectorstore.observations.log-query-response",
            "jdbc.datasource-proxy.include-parameter-values")) {
      assertThat(environment.getProperty(key)).as(key).isEqualTo("false");
    }
  }
}
