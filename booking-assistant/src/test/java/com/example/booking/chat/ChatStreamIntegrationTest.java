package com.example.booking.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.FakeMcpServer.ToolOutput;
import com.example.booking.support.McpBackedIntegrationTest;
import com.openai.errors.OpenAIIoException;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/**
 * GET /api/chat/stream: token events, then done; failures after the start become an error event.
 */
@ExtendWith(OutputCaptureExtension.class)
class ChatStreamIntegrationTest extends McpBackedIntegrationTest {

  /** Runs the request and returns the complete event stream text once the stream has closed. */
  private String stream(String conversationId, String message) throws Exception {
    MvcResult started =
        mockMvc
            .perform(
                get("/api/chat/stream")
                    .queryParam("conversationId", conversationId)
                    .queryParam("message", message)
                    .header("X-Correlation-Id", "stream-corr-1")
                    .accept(MediaType.TEXT_EVENT_STREAM))
            .andExpect(request().asyncStarted())
            .andReturn();
    started.getAsyncResult(10_000);
    return mockMvc
        .perform(asyncDispatch(started))
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString();
  }

  @Test
  void textArrivesAsTokenEventsAndEndsWithDone() throws Exception {
    String id = UUID.randomUUID().toString();
    model.thenReply("One cabin bag up to 8 kg.");

    String events = stream(id, "bags?");

    assertThat(events)
        .contains("event:token\ndata: One \n")
        .contains("event:token\ndata: cabin \n")
        .endsWith("event:done\ndata: {\"conversationId\":\"" + id + "\"}\n\n");
    assertThat(storedEvents(id)).isEqualTo(2);
  }

  @Test
  void aStreamedReplyIsInTheHistoryOfTheNextMessage() throws Exception {
    String id = UUID.randomUUID().toString();
    model.thenReply("Where to?");
    stream(id, "I want to fly");

    stream(id, "London");

    assertThat(model.lastPrompt().getInstructions()).anyMatch(m -> "Where to?".equals(m.getText()));
  }

  @Test
  void theLogLinesOfAStreamCarryTheCorrelationId(CapturedOutput output) throws Exception {
    model.thenReply("Fine.");
    stream(UUID.randomUUID().toString(), "hi");

    // The line is written on a Reactor thread, where the MDC starts empty.
    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() ->
            assertThat(lineWith(output, "chat stream outcome=ok"))
                .contains("\"correlationId\":\"stream-corr-1\""));
  }

  @Test
  void theFailureLineOfAStreamCarriesTheCorrelationIdToo(CapturedOutput output) throws Exception {
    model.thenFail(new OpenAIIoException("timeout"));
    stream(UUID.randomUUID().toString(), "hi");

    await()
        .atMost(Duration.ofSeconds(5))
        .untilAsserted(() ->
            assertThat(lineWith(output, "chat stream failed code=MODEL_UNAVAILABLE"))
                .contains("\"correlationId\":\"stream-corr-1\""));
  }

  /**
   * The message is in the URL of the stream (see the known limits); our own logs must not echo it.
   */
  @Test
  void theMessageOfAStreamIsNotWrittenToTheApplicationLog(CapturedOutput output) throws Exception {
    model.thenReply("Fine.");
    stream(UUID.randomUUID().toString(), "my passport is X1234567-marker");
    model.reset();
    model.thenFail(new OpenAIIoException("timeout"));
    stream(UUID.randomUUID().toString(), "another secret-marker-99");

    assertThat(output.getAll())
        .doesNotContain("X1234567-marker")
        .doesNotContain("secret-marker-99");
  }

  private static String lineWith(CapturedOutput output, String text) {
    return output.getAll().lines().filter(line -> line.contains(text)).findFirst().orElse("");
  }

  @Test
  void toolsAreCalledDuringAStream() throws Exception {
    MCP.tool("search_flights", args -> ToolOutput.ok("{\"flights\":[]}"));
    model.thenCallTool("call-1", "search_flights", "{}").thenReply("No flights.");

    String events = stream(UUID.randomUUID().toString(), "flights?");

    assertThat(events).contains("event:token").contains("event:done");
    // The tool loop of a stream runs on another thread; the id must still reach the MCP server.
    assertThat(MCP.toolCalls())
        .singleElement()
        .satisfies(call -> assertThat(call.correlationId()).isEqualTo("stream-corr-1"));
  }

  @Test
  void aValidationErrorBeforeTheStreamIsAProblemDetail() throws Exception {
    mockMvc
        .perform(
            get("/api/chat/stream")
                .queryParam("conversationId", "nope")
                .queryParam("message", "hi")
                .accept(MediaType.TEXT_EVENT_STREAM))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.errors[0].field").value("conversationId"));
  }

  @Test
  void aMissingMessageBeforeTheStreamIsAProblemDetail() throws Exception {
    mockMvc
        .perform(
            get("/api/chat/stream")
                .queryParam("conversationId", UUID.randomUUID().toString())
                .accept(MediaType.TEXT_EVENT_STREAM))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("message"));
  }

  @Test
  void aModelFailureAfterTheStartIsAnErrorEvent() throws Exception {
    model.thenFail(new OpenAIIoException("timeout"));

    String events = stream(UUID.randomUUID().toString(), "hi");

    assertThat(events).contains("event:error").contains("\"code\":\"MODEL_UNAVAILABLE\"");
    assertThat(events).doesNotContain("event:done");
  }
}
