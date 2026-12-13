package com.example.booking.chat;

import static com.example.booking.support.StreamRequests.chatStream;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.FakeMcpServer.ToolOutput;
import com.example.booking.support.McpBackedIntegrationTest;
import com.openai.errors.OpenAIIoException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/**
 * POST /api/chat/stream: token events, then done; failures after the start become an error event.
 */
@ExtendWith(OutputCaptureExtension.class)
class ChatStreamIntegrationTest extends McpBackedIntegrationTest {

  /** Runs the request and returns the complete event stream text once the stream has closed. */
  private String stream(String conversationId, String message) throws Exception {
    MvcResult started =
        mockMvc
            .perform(
                chatStream(conversationId, message).header("X-Correlation-Id", "stream-corr-1"))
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

  /**
   * What an SSE client does with a stream: one entry per event, the data lines joined with "\n"
   * after the one optional space after the colon is removed (the SSE specification).
   */
  private static List<String[]> parse(String events) {
    List<String[]> parsed = new ArrayList<>();
    for (String block : events.split("\n\n")) {
      String name = "message";
      List<String> data = new ArrayList<>();
      for (String line : block.split("\n", -1)) {
        if (line.startsWith("event:")) {
          name = line.substring("event:".length());
        } else if (line.startsWith("data:")) {
          String value = line.substring("data:".length());
          data.add(value.startsWith(" ") ? value.substring(1) : value);
        }
      }
      parsed.add(new String[] {name, String.join("\n", data)});
    }
    return parsed;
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
  void theUsageOnlyChunkAtTheEndOfAStreamMakesNoTokenEvent() throws Exception {
    // With usage switched on, OpenAI ends a stream with a chunk that has no choices (R9: it feeds
    // gen_ai.client.token.usage). It must not reach the browser, not even as an empty token.
    String id = UUID.randomUUID().toString();
    model.thenReply("One cabin bag.");
    model.streamEndsWithUsageChunk();

    String events = stream(id, "bags?");

    assertThat(parse(events).stream().map(event -> event[0]))
        .containsExactly("token", "token", "token", "sources", "done");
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
   * The message travels in the request body, never in the URL, but our own logs must still not echo
   * it: not after a good stream, a failed one, a rejected body (400) or a wrong content type (415).
   */
  @Test
  void theMessageOfAStreamIsNotWrittenToTheApplicationLog(CapturedOutput output) throws Exception {
    model.thenReply("Fine.");
    stream(UUID.randomUUID().toString(), "my passport is X1234567-marker");
    model.reset();
    model.thenFail(new OpenAIIoException("timeout"));
    stream(UUID.randomUUID().toString(), "another secret-marker-99");
    mockMvc
        .perform(
            post("/api/chat/stream")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .content("{\"conversationId\":\"nope\",\"message\":\"invalid-marker-55\"}"))
        .andExpect(status().isBadRequest());
    mockMvc
        .perform(
            post("/api/chat/stream")
                .contentType(MediaType.TEXT_PLAIN)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .content("plain-marker-77"))
        .andExpect(status().isUnsupportedMediaType());

    assertThat(output.getAll())
        .doesNotContain("X1234567-marker")
        .doesNotContain("secret-marker-99")
        .doesNotContain("invalid-marker-55")
        .doesNotContain("plain-marker-77");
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
        .perform(chatStream("nope", "hi"))
        // A browser sends Accept: text/event-stream, and still gets the error as plain JSON.
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.errors[0].field").value("conversationId"));
  }

  @Test
  void aMissingMessageBeforeTheStreamIsAProblemDetail() throws Exception {
    mockMvc
        .perform(
            post("/api/chat/stream")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .content("{\"conversationId\":\"%s\"}".formatted(UUID.randomUUID())))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.errors[0].field").value("message"));
  }

  @Test
  void aBodyThatIsNotJsonIsA400ProblemDetailNotAnEventStream() throws Exception {
    mockMvc
        .perform(
            post("/api/chat/stream")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .content("{not json"))
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.instance").value("/api/chat/stream"));
  }

  @Test
  void aBodyThatIsNotJsonContentTypeIs415() throws Exception {
    mockMvc
        .perform(
            post("/api/chat/stream")
                .contentType(MediaType.TEXT_PLAIN)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .content("hello"))
        .andExpect(status().isUnsupportedMediaType())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
  }

  @Test
  void theOldGetIsGone() throws Exception {
    mockMvc
        .perform(
            get("/api/chat/stream")
                .queryParam("conversationId", UUID.randomUUID().toString())
                .queryParam("message", "hi")
                .accept(MediaType.TEXT_EVENT_STREAM))
        .andExpect(status().isMethodNotAllowed())
        .andExpect(header().string("Allow", "POST"))
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
  }

  @Test
  void theCorrelationIdIsInTheResponseHeadersBeforeTheFirstEvent() throws Exception {
    model.thenReply("Fine.");

    MvcResult started =
        mockMvc
            .perform(
                chatStream(UUID.randomUUID().toString(), "hi")
                    .header("X-Correlation-Id", "stream-corr-1"))
            .andExpect(request().asyncStarted())
            .andExpect(header().string("X-Correlation-Id", "stream-corr-1"))
            .andReturn();
    started.getAsyncResult(10_000);
  }

  @Test
  void aStreamWithoutAnIdGetsOneAndTheErrorEventCarriesTheSameId() throws Exception {
    model.thenFail(new OpenAIIoException("timeout"));

    MvcResult started =
        mockMvc
            .perform(chatStream(UUID.randomUUID().toString(), "hi"))
            .andExpect(request().asyncStarted())
            .andReturn();
    String headerId = started.getResponse().getHeader("X-Correlation-Id");
    started.getAsyncResult(10_000);
    String events =
        mockMvc.perform(asyncDispatch(started)).andReturn().getResponse().getContentAsString();

    assertThat(headerId).isNotBlank();
    assertThat(events).contains("\"correlationId\":\"" + headerId + "\"");
  }

  /**
   * Spring's SseEmitter writes one data: line per line of the text, and an SSE client joins them
   * with a line feed, so a chat reply with a line break arrives intact (docs/api, wire format).
   */
  @Test
  void aTokenWithALineBreakIsSeveralDataLinesThatAClientJoinsBack() throws Exception {
    String reply = "Cabin bag:\n- 8 kg\n- one piece\n\nChecked bag: extra.";
    model.thenReply(reply);

    String events = stream(UUID.randomUUID().toString(), "bags?");

    // One data: line per line of the chunk, an empty line (the blank one in the reply) included.
    assertThat(events)
        .contains("event:token\ndata: bag:\ndata: - \n\n")
        .contains("event:token\ndata: piece\ndata: \ndata: Checked \n\n");
    String rebuilt =
        parse(events).stream()
            .filter(event -> event[0].equals("token"))
            .map(event -> event[1])
            .collect(Collectors.joining());
    assertThat(rebuilt).isEqualTo(reply);
  }

  @Test
  void aModelFailureAfterTheStartIsAnErrorEvent() throws Exception {
    model.thenFail(new OpenAIIoException("timeout"));

    String events = stream(UUID.randomUUID().toString(), "hi");

    assertThat(events).contains("event:error").contains("\"code\":\"MODEL_UNAVAILABLE\"");
    assertThat(events).doesNotContain("event:done");
  }

  /**
   * The SPA tells "the reply is complete" from "it failed" by the last event, so an error must not
   * be followed by a sources or done event, and must carry the ProblemDetail fields it shows.
   */
  @Test
  void anErrorEventHasNoSourcesOrDoneAndCarriesTheProblemFields() throws Exception {
    model.thenFail(new OpenAIIoException("timeout"));

    String events = stream(UUID.randomUUID().toString(), "hi");

    assertThat(events).doesNotContain("event:sources").doesNotContain("event:done");
    List<String[]> parsed = parse(events.stripTrailing());
    String[] last = parsed.get(parsed.size() - 1);
    assertThat(last[0]).isEqualTo("error");
    assertThat(last[1])
        .contains("\"status\":502")
        .contains("\"instance\":\"/api/chat/stream\"")
        .contains("\"detail\":\"The language model is not available.");
  }
}
