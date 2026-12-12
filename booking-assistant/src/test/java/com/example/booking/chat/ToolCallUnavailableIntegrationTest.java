package com.example.booking.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.FakeMcpServer;
import com.example.booking.support.PostgresIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The MCP server goes away after the tools were listed. A tool call then fails on the network, and
 * the user gets 503 instead of a model that explains an error it cannot know the meaning of. Its
 * own server and context, because this test closes the server.
 */
class ToolCallUnavailableIntegrationTest extends PostgresIntegrationTest {

  private static final FakeMcpServer MCP = new FakeMcpServer("test-key", "confirm_booking");

  @DynamicPropertySource
  static void mcpUrl(DynamicPropertyRegistry registry) {
    registry.add("spring.ai.mcp.client.streamable-http.connections.booking.url", MCP::url);
  }

  private org.springframework.test.web.servlet.ResultActions chat(String message) throws Exception {
    return mockMvc.perform(
        post("/api/chat")
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                "{\"conversationId\":\""
                    + UUID.randomUUID()
                    + "\",\"message\":\""
                    + message
                    + "\"}"));
  }

  @Test
  void aServerThatDiesBetweenListingAndCallingIsA503() throws Exception {
    chat("hello").andExpect(status().isOk()); // lists the tools while the server is up
    MCP.close();
    model.thenCallTool("call-1", "confirm_booking", "{}");

    chat("yes")
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("BOOKING_SERVICE_UNAVAILABLE"));

    // The model got no tool result to invent an explanation from: it was asked once.
    assertThat(model.prompts()).hasSize(2);
  }
}
