package com.example.booking.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.FakeMcpServer;
import com.example.booking.support.PostgresIntegrationTest;
import java.io.IOException;
import java.net.ServerSocket;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The MCP server is down, or refuses our key. The assistant must still start, report healthy, and
 * answer chat with 503. Its own context, because the MCP URL is different from the other tests.
 */
class BookingServiceUnavailableIntegrationTest extends PostgresIntegrationTest {

  /** Accepts only another key, so every request of the assistant gets 401. */
  private static final FakeMcpServer SERVER_WITH_OTHER_KEY =
      new FakeMcpServer("another-key", "search_flights");

  private static final String CLOSED_PORT_URL = "http://localhost:" + freePort();

  private static int freePort() {
    try (ServerSocket socket = new ServerSocket(0)) {
      return socket.getLocalPort();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  @DynamicPropertySource
  static void mcpUrl(DynamicPropertyRegistry registry) {
    // One context per class: this one points at a closed port.
    registry.add(
        "spring.ai.mcp.client.streamable-http.connections.booking.url", () -> CLOSED_PORT_URL);
  }

  @AfterAll
  static void stop() {
    SERVER_WITH_OTHER_KEY.close();
  }

  private String chatJson() {
    return "{\"conversationId\":\"" + UUID.randomUUID() + "\",\"message\":\"hi\"}";
  }

  @Test
  void chatIs503WhenTheServerCannotBeReached() throws Exception {
    mockMvc
        .perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON).content(chatJson()))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("BOOKING_SERVICE_UNAVAILABLE"))
        .andExpect(
            jsonPath("$.detail")
                .value("The booking service is not available. Please try again later."))
        .andExpect(jsonPath("$.correlationId").isNotEmpty());
    // The model was never asked: without tools the assistant must not answer from imagination.
    assertThat(model.prompts()).isEmpty();
  }

  @Test
  void theStreamIs503BeforeItStartsWhenTheServerCannotBeReached() throws Exception {
    // The tools are listed before the first event, so this is still a normal HTTP error.
    mockMvc
        .perform(
            get("/api/chat/stream")
                .queryParam("conversationId", UUID.randomUUID().toString())
                .queryParam("message", "hi")
                .accept(MediaType.TEXT_EVENT_STREAM))
        .andExpect(status().isServiceUnavailable())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("BOOKING_SERVICE_UNAVAILABLE"));
  }

  @Test
  void healthIsStillUpWhileTheServerIsDown() throws Exception {
    mockMvc
        .perform(get("/api/health"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("UP"));
  }
}
