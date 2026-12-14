package com.example.booking.observability;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.support.FakeMcpServer.Received;
import com.example.booking.support.FakeMcpServer.ToolOutput;
import com.example.booking.support.TracedIntegrationTest;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * One chat request is one trace: the traceparent that the assistant sends to the MCP server names
 * the span of the tool call, on POST and on the stream (where the tools run on Reactor threads).
 */
@ExtendWith(OutputCaptureExtension.class)
class TracePropagationIntegrationTest extends TracedIntegrationTest {

  // Flags 01 is "sampled"; OpenTelemetry 1.68 also sets 02 ("random trace id"), so 03 is normal.
  private static final String TRACEPARENT_FORMAT = "00-[0-9a-f]{32}-[0-9a-f]{16}-0[13]";
  private static final String CALLER_TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736";
  private static final String CALLER_SPAN_ID = "00f067aa0ba902b7";
  private static final String CALLER_TRACEPARENT =
      "00-" + CALLER_TRACE_ID + "-" + CALLER_SPAN_ID + "-01";

  @BeforeEach
  void aSearchToolAndAScriptedCall() {
    MCP.tool("search_flights", args -> ToolOutput.ok("{\"flights\":[]}"));
    model
        .thenCallTool(
            "call-1",
            "search_flights",
            "{\"origin\":\"AMS\",\"destination\":\"LHR\",\"date\":\"2026-12-21\"}")
        .thenReply("Nothing found.");
  }

  private Received theToolCall() {
    List<Received> calls = MCP.toolCalls();
    assertThat(calls).hasSize(1);
    return calls.get(0);
  }

  private SpanData onlySpanNamed(String name) {
    List<SpanData> found = spansNamed(name);
    assertThat(found).as("spans named %s", name).hasSize(1);
    return found.get(0);
  }

  @Test
  void postChatSendsATraceparentThatNamesTheToolSpanOfTheSameTrace() throws Exception {
    assertThat(
            postChat(
                UUID.randomUUID().toString(), "Flights AMS to LHR", "X-Correlation-Id", "corr-t3a"))
        .isEqualTo(200);

    Received call = theToolCall();
    assertThat(call.traceparent()).matches(TRACEPARENT_FORMAT);
    SpanData request = onlySpanNamed("http post /api/chat");
    SpanData tool = onlySpanNamed("execute_tool search_flights");
    assertThat(call.traceparent().split("-")[1]).isEqualTo(request.getTraceId());
    assertThat(call.traceparent().split("-")[2]).isEqualTo(tool.getSpanId());
    assertThat(call.correlationId()).isEqualTo("corr-t3a");
    // Whatever else this request sent (initialize, tools/list on a fresh client) is in the trace
    // too.
    assertThat(MCP.received())
        .allSatisfy(r -> assertThat(r.traceparent().split("-")[1]).isEqualTo(request.getTraceId()));
  }

  @Test
  void theStreamSendsATraceparentThatNamesTheToolSpanOfTheSameTrace(CapturedOutput output)
      throws Exception {
    // The model answers on another thread, like the OpenAI client: the tool then runs there, and
    // the current span must have followed it (spring.reactor.context-propagation).
    model.streamOnAnotherThread();
    String events =
        postStream(
            UUID.randomUUID().toString(), "Flights AMS to LHR", "X-Correlation-Id", "corr-t3b");
    assertThat(events).contains("event:done");

    Received call = theToolCall();
    assertThat(call.traceparent()).matches(TRACEPARENT_FORMAT);
    SpanData request = onlySpanNamed("http post /api/chat/stream");
    SpanData tool = onlySpanNamed("execute_tool search_flights");
    assertThat(tool.getTraceId()).isEqualTo(request.getTraceId());
    assertThat(call.traceparent().split("-")[1]).isEqualTo(request.getTraceId());
    assertThat(call.traceparent().split("-")[2]).isEqualTo(tool.getSpanId());
    assertThat(call.correlationId()).isEqualTo("corr-t3b");
    // Not vacuous: the tool really ran on a Reactor thread, not on the request thread.
    assertThat(output.getAll().lines().filter(l -> l.contains("tool=search_flights outcome=ok")))
        .singleElement()
        .asString()
        .contains("boundedElastic");
  }

  @Test
  void everySpanOfAStreamedChatIsInTheTraceOfTheRequest() throws Exception {
    // With the model answering on another thread the vector search of the second model round runs
    // there. Only spring.reactor.context-propagation=auto keeps it in the request's trace: with
    // "limited" its span starts a trace of its own (checked by changing the setting).
    model.streamOnAnotherThread();

    postStream(UUID.randomUUID().toString(), "Flights AMS to LHR");

    SpanData request = onlySpanNamed("http post /api/chat/stream");
    assertThat(spansNamed("pg_vector query")).hasSize(2);
    assertThat(exportedSpans()).extracting(SpanData::getTraceId).containsOnly(request.getTraceId());
  }

  @Test
  void aTraceparentOnTheChatRequestIsContinuedAndReachesTheMcpServer() throws Exception {
    postChat(UUID.randomUUID().toString(), "Flights AMS to LHR", "traceparent", CALLER_TRACEPARENT);

    assertThat(theToolCall().traceparent().split("-")[1]).isEqualTo(CALLER_TRACE_ID);
    SpanData request = onlySpanNamed("http post /api/chat");
    assertThat(request.getTraceId()).isEqualTo(CALLER_TRACE_ID);
    assertThat(request.getParentSpanId()).isEqualTo(CALLER_SPAN_ID);
  }

  @Test
  void aTraceparentOnTheStreamRequestIsContinuedAndReachesTheMcpServer() throws Exception {
    postStream(
        UUID.randomUUID().toString(), "Flights AMS to LHR", "traceparent", CALLER_TRACEPARENT);

    assertThat(theToolCall().traceparent().split("-")[1]).isEqualTo(CALLER_TRACE_ID);
  }
}
