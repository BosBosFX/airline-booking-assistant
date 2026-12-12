package com.example.booking.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.McpBackedIntegrationTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.session.CreateSessionRequest;
import org.springframework.ai.session.SessionService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

/**
 * A conversation that was left with a tool call and no result (a crash or a restart between the two
 * writes). The model provider rejects such a history, so the next request would fail for ever if
 * Session Memory did not close the call. This pins that safety net with our own configuration.
 */
class OpenToolCallRecoveryIntegrationTest extends McpBackedIntegrationTest {

  @Autowired SessionService sessions;

  @Test
  void aToolCallWithoutAResultIsAnsweredBeforeTheNextRequestIsSentToTheModel() throws Exception {
    String id = UUID.randomUUID().toString();
    sessions.create(CreateSessionRequest.builder().id(id).build());
    sessions.appendMessage(id, new UserMessage("Please book AU101"));
    sessions.appendMessage(
        id,
        AssistantMessage.builder()
            .toolCalls(
                List.of(
                    new AssistantMessage.ToolCall(
                        "call-open",
                        "function",
                        "confirm_booking",
                        "{\"confirmationToken\":\"x\"}")))
            .build());
    model.thenReply("Sorry about that. Shall I try again?");

    mockMvc
        .perform(
            post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"conversationId\":\"%s\",\"message\":\"hello?\"}".formatted(id)))
        .andExpect(status().isOk());

    assertThat(model.lastPrompt().getInstructions())
        .filteredOn(ToolResponseMessage.class::isInstance)
        .flatExtracting(m -> ((ToolResponseMessage) m).getResponses())
        .singleElement()
        .satisfies(result -> {
          assertThat(result.id()).isEqualTo("call-open");
          // Says the call did not complete, so the model cannot take it for a success.
          assertThat(result.responseData()).contains("No result was recorded");
        });
  }
}
