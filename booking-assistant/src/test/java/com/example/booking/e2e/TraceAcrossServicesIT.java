package com.example.booking.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.RealMcpServer.LogEntry;
import com.example.booking.support.RealMcpServerTestBase;
import com.example.booking.support.StreamRequests;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.http.MediaType;

/**
 * One trace across both apps, with the real server jar: the chat request carries a known W3C
 * traceparent, and the server (a separate JVM) logs the same trace id for the tool call. Plain
 * {@code @SpringBootTest} turns propagation off, hence {@code @AutoConfigureTracing}; nothing is
 * exported (the test profile and RealMcpServer switch the OTLP exporters off).
 */
@AutoConfigureTracing
class TraceAcrossServicesIT extends RealMcpServerTestBase {

  private static final String TRACE_ID = "0af7651916cd43dd8448eb211c80319c";
  private static final String TRACEPARENT = "00-" + TRACE_ID + "-b7ad6b7169203331-01";

  @Test
  void theServerContinuesTheTraceOfTheChatRequestAndLogsItsId() throws Exception {
    String correlationId = "trace-it-" + UUID.randomUUID();
    String date = LocalDate.now(ZoneOffset.UTC).plusDays(5).toString();
    model
        .thenCallTool(
            "call-1",
            "search_flights",
            json(Map.of("origin", "DXB", "destination", "LHR", "date", date)))
        .thenReply("Done.");

    mockMvc
        .perform(
            post("/api/chat")
                .header("X-Correlation-Id", correlationId)
                .header("traceparent", TRACEPARENT)
                .contentType(MediaType.APPLICATION_JSON)
                .content(StreamRequests.body(UUID.randomUUID().toString(), "Flights to London")))
        .andExpect(status().isOk());

    List<LogEntry> ofThisRequest =
        SERVER.logEntries().stream()
            .filter(entry -> correlationId.equals(entry.correlationId()))
            .toList();
    // The correlation id picks out this request's lines; the trace id on them is the one we sent,
    // so the server did not start a trace of its own.
    assertThat(ofThisRequest)
        .anySatisfy(
            entry -> assertThat(entry.message()).startsWith("tool=search_flights outcome=ok"));
    assertThat(ofThisRequest).extracting(LogEntry::traceId).containsOnly(TRACE_ID);
  }
}
