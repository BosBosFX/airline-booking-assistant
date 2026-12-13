package com.example.booking.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.FakeMcpServer;
import com.example.booking.support.FakeMcpServer.ToolOutput;
import com.example.booking.support.PostgresIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.ResultActions;

/**
 * The one retry of a tool call (architecture.md section 7, R7), over the wire: the fake MCP server
 * drops the connection of the first {@code tools/call} without answering, and the real MCP client
 * of the assistant must still be able to make the second attempt in the same call. Its own server
 * and context, because the tests break connections on purpose.
 */
@ExtendWith(OutputCaptureExtension.class)
class ToolCallRetryIntegrationTest extends PostgresIntegrationTest {

  private static final FakeMcpServer MCP =
      new FakeMcpServer("test-key", "search_flights", "confirm_booking", "create_support_ticket");

  @DynamicPropertySource
  static void mcpUrl(DynamicPropertyRegistry registry) {
    registry.add("spring.ai.mcp.client.streamable-http.connections.booking.url", MCP::url);
  }

  @BeforeEach
  void resetFakeServer() {
    MCP.reset();
  }

  private ResultActions chat(String message) throws Exception {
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
  void aDroppedConnectionIsRetriedAndTheUserNeverSeesIt(CapturedOutput output) throws Exception {
    MCP.tool("search_flights", args -> ToolOutput.ok("{\"flights\":[\"AU101\"]}"));
    MCP.dropNextToolCalls(1);
    model.thenCallTool("call-1", "search_flights", "{}").thenReply("AU101 leaves at 08:30.");

    chat("flights please")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value("AU101 leaves at 08:30."));

    // Two requests reached the server: the dropped one and the one that was answered.
    assertThat(MCP.toolCalls()).hasSize(2);
    assertThat(output.getAll())
        .containsPattern("tool=search_flights outcome=ok durationMs=\\d+ retry=1");
  }

  @Test
  void twoDroppedConnectionsAreA503AfterTwoRequests(CapturedOutput output) throws Exception {
    MCP.tool("confirm_booking", args -> ToolOutput.ok("{\"reference\":\"K7Q2ZP\"}"));
    MCP.dropNextToolCalls(2);
    model.thenCallTool("call-1", "confirm_booking", "{\"confirmationToken\":\"t\"}");

    chat("yes")
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("BOOKING_SERVICE_UNAVAILABLE"));

    assertThat(MCP.toolCalls()).hasSize(2);
    assertThat(output.getAll())
        .containsPattern("tool=confirm_booking outcome=UNAVAILABLE durationMs=\\d+ retry=1");
  }

  @Test
  void aTicketIsNotRetried() throws Exception {
    MCP.tool("create_support_ticket", args -> ToolOutput.ok("{\"ticketReference\":\"T-1\"}"));
    MCP.dropNextToolCalls(1);
    model.thenCallTool(
        "call-1",
        "create_support_ticket",
        "{\"category\":\"OTHER\",\"email\":\"ada@example.com\",\"summary\":\"Help\"}");

    chat("Please create a ticket for ada@example.com")
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.code").value("BOOKING_SERVICE_UNAVAILABLE"));

    assertThat(MCP.toolCalls()).hasSize(1);
  }

  @Test
  void aToolErrorFromTheServerIsNotRetried() throws Exception {
    MCP.tool("confirm_booking", args -> ToolOutput.error("TOKEN_EXPIRED", "The token expired."));
    model
        .thenCallTool("call-1", "confirm_booking", "{\"confirmationToken\":\"t\"}")
        .thenReply("The offer expired.");

    chat("yes")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value("The offer expired."));

    assertThat(MCP.toolCalls()).hasSize(1);
  }

  @Test
  void aTicketWithAnEmailTheUserNeverWroteDoesNotReachTheServer() throws Exception {
    MCP.tool("create_support_ticket", args -> ToolOutput.ok("{\"ticketReference\":\"T-1\"}"));
    model
        .thenCallTool(
            "call-1",
            "create_support_ticket",
            "{\"category\":\"OTHER\",\"email\":\"made.up@example.com\",\"summary\":\"Help\"}")
        .thenReply("What is your email?");

    chat("I want a human").andExpect(status().isOk());

    assertThat(MCP.toolCalls()).isEmpty();
  }
}
