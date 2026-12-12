package com.example.booking.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.FakeMcpServer.ToolOutput;
import com.example.booking.support.McpBackedIntegrationTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The user's yes must come in a new message: a token issued during one chat request cannot be used
 * by confirm_booking or cancel_booking in the same request, for POST and for a stream. The fake MCP
 * server records every call, so "refused" means the call never reached it.
 */
@ExtendWith(OutputCaptureExtension.class)
class SameTurnConfirmationIntegrationTest extends McpBackedIntegrationTest {

  private static final String TOKEN = "tok-same-turn-0123456789abcdef";

  @BeforeEach
  void serverTools() {
    MCP.tool("prepare_booking", args -> ToolOutput.ok("{\"confirmationToken\":\"" + TOKEN + "\"}"));
    MCP.tool(
        "confirm_booking",
        args -> ToolOutput.ok("{\"reference\":\"K7Q2ZP\",\"status\":\"CONFIRMED\"}"));
    MCP.tool(
        "cancel_booking",
        args ->
            args.has("confirmationToken")
                ? ToolOutput.ok("{\"stage\":\"CANCELLED\"}")
                : ToolOutput.ok(
                    "{\"stage\":\"CONFIRMATION_REQUIRED\",\"confirmationToken\":\""
                        + TOKEN
                        + "\"}"));
  }

  private void chat(String id, String message) throws Exception {
    mockMvc
        .perform(
            post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"conversationId\":\"%s\",\"message\":\"%s\"}".formatted(id, message)))
        .andExpect(status().isOk());
  }

  private void stream(String id, String message) throws Exception {
    MvcResult started =
        mockMvc
            .perform(
                get("/api/chat/stream")
                    .queryParam("conversationId", id)
                    .queryParam("message", message)
                    .accept(MediaType.TEXT_EVENT_STREAM))
            .andExpect(request().asyncStarted())
            .andReturn();
    started.getAsyncResult(10_000);
    mockMvc.perform(asyncDispatch(started)).andExpect(status().isOk());
  }

  private List<String> calledTools() {
    return MCP.received().stream()
        .filter(r -> r.rpcMethod().equals("tools/call"))
        .map(r -> r.toolName())
        .toList();
  }

  private static List<String> toolResults(List<Message> messages) {
    return messages.stream()
        .filter(ToolResponseMessage.class::isInstance)
        .map(ToolResponseMessage.class::cast)
        .flatMap(m -> m.getResponses().stream())
        .map(ToolResponseMessage.ToolResponse::responseData)
        .toList();
  }

  private void scriptPrepareThenConfirmInOneTurn() {
    model
        .thenCallTool("call-1", "prepare_booking", "{}")
        .thenCallTool("call-2", "confirm_booking", "{\"confirmationToken\":\"" + TOKEN + "\"}")
        .thenReply("Total 89 EUR. Shall I book it?");
  }

  @Test
  void confirmInTheSameRequestAsPrepareIsRefusedAndNeverReachesTheServer(CapturedOutput output)
      throws Exception {
    scriptPrepareThenConfirmInOneTurn();

    chat(UUID.randomUUID().toString(), "Book AU101 Saver for me, I am sure");

    assertThat(calledTools()).containsExactly("prepare_booking");
    // The model saw the refusal as a tool error and went on to ask the user.
    assertThat(toolResults(model.lastPrompt().getInstructions()))
        .anyMatch(r -> r.contains("USER_CONFIRMATION_REQUIRED") && !r.contains("CONFIRMED"));
    assertThat(output.getAll())
        .contains("tool=confirm_booking outcome=USER_CONFIRMATION_REQUIRED")
        .doesNotContain(TOKEN);
  }

  @Test
  void theNextMessageMayUseTheTokenThatTheEarlierOneIssued() throws Exception {
    String id = UUID.randomUUID().toString();
    scriptPrepareThenConfirmInOneTurn();
    chat(id, "Book AU101 Saver for me");
    model.reset();
    model
        .thenCallTool("call-3", "confirm_booking", "{\"confirmationToken\":\"" + TOKEN + "\"}")
        .thenReply("Booked.");

    chat(id, "yes");

    assertThat(calledTools()).containsExactly("prepare_booking", "confirm_booking");
    assertThat(toolResults(model.lastPrompt().getInstructions()))
        .anyMatch(r -> r.contains("CONFIRMED"));
  }

  @Test
  void theSecondCancelCallInTheSameRequestAsTheQuoteIsRefused() throws Exception {
    String id = UUID.randomUUID().toString();
    String reference = "{\"reference\":\"K7Q2ZP\",\"email\":\"a@b.c\"";
    model
        .thenCallTool("call-1", "cancel_booking", reference + "}")
        .thenCallTool(
            "call-2", "cancel_booking", reference + ",\"confirmationToken\":\"" + TOKEN + "\"}")
        .thenReply("Refund 0 EUR. Cancel anyway?");

    chat(id, "Cancel my booking K7Q2ZP, I really mean it");

    assertThat(calledTools()).containsExactly("cancel_booking"); // the quote only
    assertThat(toolResults(model.lastPrompt().getInstructions()))
        .anyMatch(r -> r.contains("USER_CONFIRMATION_REQUIRED"));

    // The user answers in a new message: now the second call goes through.
    model.reset();
    model
        .thenCallTool(
            "call-3", "cancel_booking", reference + ",\"confirmationToken\":\"" + TOKEN + "\"}")
        .thenReply("Cancelled.");
    chat(id, "yes");
    assertThat(calledTools()).containsExactly("cancel_booking", "cancel_booking");
    assertThat(toolResults(model.lastPrompt().getInstructions()))
        .anyMatch(r -> r.contains("CANCELLED"));
  }

  @Test
  void theStreamIsGuardedToo() throws Exception {
    String id = UUID.randomUUID().toString();
    scriptPrepareThenConfirmInOneTurn();

    stream(id, "Book AU101 Saver for me");

    // The tool loop of a stream runs on another thread, with its own callbacks per request.
    assertThat(calledTools()).containsExactly("prepare_booking");
    assertThat(toolResults(model.lastPrompt().getInstructions()))
        .anyMatch(r -> r.contains("USER_CONFIRMATION_REQUIRED"));

    model.reset();
    model
        .thenCallTool("call-3", "confirm_booking", "{\"confirmationToken\":\"" + TOKEN + "\"}")
        .thenReply("Booked.");
    stream(id, "yes");
    assertThat(calledTools()).containsExactly("prepare_booking", "confirm_booking");
  }

  @Test
  void aTokenOfAnEarlierMessageIsNotBlockedByAPrepareInTheSameRequest() throws Exception {
    String id = UUID.randomUUID().toString();
    scriptPrepareThenConfirmInOneTurn();
    chat(id, "Book AU101 Saver"); // issues TOKEN in an earlier request
    model.reset();
    // Now a new request prepares again (a new token comes back, the fake always sends the same
    // one, so use another tool result for the second) and confirms the older token.
    MCP.tool(
        "prepare_booking", args -> ToolOutput.ok("{\"confirmationToken\":\"tok-newer-9999\"}"));
    model
        .thenCallTool("call-4", "prepare_booking", "{}")
        .thenCallTool("call-5", "confirm_booking", "{\"confirmationToken\":\"" + TOKEN + "\"}")
        .thenReply("Done.");

    chat(id, "Actually, change the passenger and book the first offer");

    assertThat(calledTools())
        .containsExactly("prepare_booking", "prepare_booking", "confirm_booking");
  }
}
