package com.example.booking.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.FakeMcpServer.ToolOutput;
import com.example.booking.support.McpBackedIntegrationTest;
import com.example.booking.support.StreamRequests;
import com.zaxxer.hikari.HikariDataSource;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;

/**
 * A browser that closes the tab in the middle of an SSE answer. MockMvc cannot do that, so these
 * tests run the assistant on a real port and read the stream with a plain HTTP client. A client
 * that goes away is normal, so it must not be logged as a server failure, must not keep a database
 * connection or the model stream, and must not damage the conversation for the next request.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
class ChatStreamAbortIntegrationTest extends McpBackedIntegrationTest {

  private static final String LONG_ANSWER =
      "One cabin bag up to eight kilograms is included in every fare and a checked bag can be added"
          + " at the airport or online before check-in closes for the flight of your choice today.";

  @LocalServerPort int port;
  @Autowired DataSource dataSource;

  private final HttpClient http =
      HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

  private HttpRequest streamRequest(String conversationId, String message) {
    return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/chat/stream"))
        .header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
        .header("Accept", MediaType.TEXT_EVENT_STREAM_VALUE)
        .POST(HttpRequest.BodyPublishers.ofString(StreamRequests.body(conversationId, message)))
        .build();
  }

  /** Reads lines until one starts with the given prefix. */
  private static void readUntil(BufferedReader reader, String prefix) throws IOException {
    String line;
    while ((line = reader.readLine()) != null) {
      if (line.startsWith(prefix)) {
        return;
      }
    }
    throw new AssertionError("The stream ended before a line starting with " + prefix);
  }

  private int activeConnections() throws SQLException {
    return dataSource.unwrap(HikariDataSource.class).getHikariPoolMXBean().getActiveConnections();
  }

  @Test
  void aClientThatLeavesMidStreamIsNotAServerFailureAndFreesEverything(CapturedOutput output)
      throws Exception {
    String id = UUID.randomUUID().toString();
    int chunksInTheAnswer = LONG_ANSWER.split("(?<= )").length;
    model.thenReply(LONG_ANSWER);
    model.streamChunksEvery(Duration.ofMillis(40));

    // Read the first token, then close the connection like a closed browser tab.
    HttpResponse<InputStream> response =
        http.send(streamRequest(id, "bags?"), HttpResponse.BodyHandlers.ofInputStream());
    assertThat(response.statusCode()).isEqualTo(200);
    try (BufferedReader reader =
        new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
      readUntil(reader, "event:token");
    }

    // The model stream is cancelled, so the model is not asked for the rest of the answer.
    await().atMost(Duration.ofSeconds(10)).until(() -> model.streamsCancelled() == 1);
    assertThat(model.streamChunksSent()).isLessThan(chunksInTheAnswer);
    await().atMost(Duration.ofSeconds(10)).until(() -> activeConnections() == 0);
    // Not an error, and not a finished answer either.
    assertThat(output.getAll())
        .doesNotContain("\"level\":\"ERROR\"")
        .doesNotContain("chat stream failed")
        .doesNotContain("chat stream outcome=ok");

    // The same conversation goes on, as a normal request and as a stream.
    model.reset();
    model.thenReply("Welcome back.");
    mockMvc
        .perform(
            post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"conversationId\":\"%s\",\"message\":\"hello again\"}".formatted(id)))
        .andExpect(status().isOk());
    assertThat(model.lastPrompt().getInstructions())
        .anyMatch(m -> m.getText() != null && m.getText().startsWith("hello again"));

    model.thenReply("Anything else?");
    HttpResponse<String> next =
        http.send(streamRequest(id, "and one more thing"), HttpResponse.BodyHandlers.ofString());
    assertThat(next.statusCode()).isEqualTo(200);
    assertThat(next.body()).contains("event:token").contains("event:done");
  }

  /**
   * The worst moment to leave is while a tool runs (a booking being confirmed, say). The server
   * only notices the closed connection when it next writes, so the tool loop finishes and the turn
   * is stored. Whichever way a Spring AI version handles it, the next request must not carry a
   * model message that asked for a tool and has no result: the model provider refuses that with a
   * 400, and the conversation would be stuck for good.
   */
  @Test
  void aClientThatLeavesWhileAToolRunsLeavesNoUnansweredToolCallInTheHistory(CapturedOutput output)
      throws Exception {
    String id = UUID.randomUUID().toString();
    CountDownLatch toolStarted = new CountDownLatch(1);
    CountDownLatch toolMayFinish = new CountDownLatch(1);
    CountDownLatch toolFinished = new CountDownLatch(1);
    MCP.tool(
        "search_flights",
        args -> {
          toolStarted.countDown();
          try {
            toolMayFinish.await(20, TimeUnit.SECONDS);
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
          }
          toolFinished.countDown();
          return ToolOutput.ok("{\"flights\":[]}");
        });
    model
        .thenCallTool("call-gone", "search_flights", "{}")
        .thenReply("No flights found on that day, sorry.");

    CompletableFuture<HttpResponse<InputStream>> pending =
        http.sendAsync(streamRequest(id, "flights?"), HttpResponse.BodyHandlers.ofInputStream());
    assertThat(toolStarted.await(20, TimeUnit.SECONDS)).isTrue();
    pending.cancel(true); // the client disconnects while the tool is running
    toolMayFinish.countDown();
    assertThat(toolFinished.await(20, TimeUnit.SECONDS)).isTrue();
    // The session log has the question, the tool call and the tool result once the loop is done.
    await().atMost(Duration.ofSeconds(10)).until(() -> storedEvents(id) >= 3);

    model.reset();
    model.thenReply("Hello again.");
    mockMvc
        .perform(
            post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"conversationId\":\"%s\",\"message\":\"hello again\"}".formatted(id)))
        .andExpect(status().isOk());

    List<Message> sent = model.lastPrompt().getInstructions();
    Set<String> asked = new HashSet<>();
    Set<String> answered = new HashSet<>();
    for (Message message : sent) {
      if (message instanceof AssistantMessage assistant) {
        assistant.getToolCalls().forEach(call -> asked.add(call.id()));
      }
      if (message instanceof ToolResponseMessage results) {
        results.getResponses().forEach(result -> answered.add(result.id()));
      }
    }
    // The call is in the history (otherwise this test would prove nothing), and it has an answer.
    assertThat(asked).contains("call-gone");
    assertThat(answered).containsAll(asked);
    assertThat(output.getAll()).doesNotContain("\"level\":\"ERROR\"");
  }
}
