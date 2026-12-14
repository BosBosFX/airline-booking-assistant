package com.example.booking.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.FakeMcpServer.ToolOutput;
import com.example.booking.support.McpBackedIntegrationTest;
import com.example.booking.support.StubModelsConfig;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;

/** POST /api/chat and /api/health through the whole stack: memory in Postgres, tools over MCP. */
@ExtendWith(OutputCaptureExtension.class)
class ChatApiIntegrationTest extends McpBackedIntegrationTest {

  private static String body(String conversationId, String message) {
    return """
    {"conversationId":"%s","message":"%s"}\
    """
        .formatted(conversationId, message);
  }

  private org.springframework.test.web.servlet.ResultActions chat(String id, String message)
      throws Exception {
    return mockMvc.perform(
        post("/api/chat").contentType(MediaType.APPLICATION_JSON).content(body(id, message)));
  }

  @Test
  void replyComesBackWithTheConversationIdAndNoSources() throws Exception {
    String id = UUID.randomUUID().toString();

    chat(id, "hello")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.conversationId").value(id))
        .andExpect(jsonPath("$.reply").value("Stub reply to: hello"))
        .andExpect(jsonPath("$.sources").isEmpty());
  }

  @Test
  void secondMessageCarriesTheFirstOneAsHistory() throws Exception {
    String id = UUID.randomUUID().toString();
    model.thenReply("Where to?").thenReply("Noted.");

    chat(id, "I want to fly").andExpect(status().isOk());
    chat(id, "to London").andExpect(status().isOk());

    List<Message> second = model.lastPrompt().getInstructions();
    assertThat(second)
        .extracting(Message::getMessageType, Message::getText)
        .contains(
            org.assertj.core.groups.Tuple.tuple(MessageType.USER, "I want to fly"),
            org.assertj.core.groups.Tuple.tuple(MessageType.ASSISTANT, "Where to?"));
    // The current message also carries the (empty) policy context, so only its start is compared.
    assertThat(second)
        .anyMatch(
            m -> m.getMessageType() == MessageType.USER && m.getText().startsWith("to London"));
    assertThat(storedEvents(id)).isEqualTo(4);
  }

  @Test
  void conversationsDoNotShareHistory() throws Exception {
    chat(UUID.randomUUID().toString(), "secret of the first user").andExpect(status().isOk());

    chat(UUID.randomUUID().toString(), "hi").andExpect(status().isOk());

    assertThat(model.lastPrompt().getInstructions())
        .noneMatch(m -> m.getText() != null && m.getText().contains("secret of the first user"));
  }

  @Test
  void uppercaseAndLowercaseSpellingOfAnIdOpenTheSameConversation() throws Exception {
    String id = UUID.randomUUID().toString();

    chat(id, "first").andExpect(status().isOk());
    chat(id.toUpperCase(), "second").andExpect(status().isOk());

    assertThat(model.lastPrompt().getInstructions()).anyMatch(m -> "first".equals(m.getText()));
  }

  @Test
  void systemPromptHasTheGuardrailsAndTodaysDateAndIsSentOnce() throws Exception {
    String id = UUID.randomUUID().toString();

    chat(id, "hi").andExpect(status().isOk());
    chat(id, "again").andExpect(status().isOk());

    List<Message> system =
        model.lastPrompt().getInstructions().stream()
            .filter(m -> m.getMessageType() == MessageType.SYSTEM)
            .toList();
    assertThat(system).hasSize(1);
    assertThat(system.getFirst().getText())
        .contains("Oases Airlines")
        .contains("Today's date is " + StubModelsConfig.TODAY)
        .contains("only from tool results")
        .contains("explicitly said yes");
  }

  @Test
  void aMessageWithCurlyBracesIsNotTreatedAsATemplate() throws Exception {
    chat(UUID.randomUUID().toString(), "my seat is {12A} and {today}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value("Stub reply to: my seat is {12A} and {today}"));
  }

  @Test
  void toolsAreDiscoveredFromTheMcpServerAndCalledWithTheApiKeyAndCorrelationId(
      CapturedOutput output) throws Exception {
    MCP.tool(
        "search_flights", args -> ToolOutput.ok("{\"flights\":[{\"flightNumber\":\"OX101\"}]}"));
    model
        .thenCallTool(
            "call-1", "search_flights", "{\"origin\":\"DXB\",\"email\":\"jane.doe@example.com\"}")
        .thenReply("OX101 leaves at 14:30.");

    mockMvc
        .perform(
            post("/api/chat")
                .header("X-Correlation-Id", "corr-123")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(UUID.randomUUID().toString(), "flights please")))
        .andExpect(status().isOk())
        .andExpect(header().string("X-Correlation-Id", "corr-123"))
        .andExpect(jsonPath("$.reply").value("OX101 leaves at 14:30."));

    // The model was offered the tool that the server lists, and received its result.
    assertThat(model.prompts().getFirst().getOptions())
        .isInstanceOfSatisfying(
            org.springframework.ai.model.tool.ToolCallingChatOptions.class,
            options ->
                assertThat(options.getToolCallbacks())
                    .extracting(t -> t.getToolDefinition().name())
                    .containsExactly(
                        "search_flights", "prepare_booking", "confirm_booking", "cancel_booking"));
    assertThat(toolResults(model.lastPrompt().getInstructions()))
        .anyMatch(r -> r.contains("OX101"));
    // The call reached the server with the key and the id of this request.
    assertThat(MCP.toolCalls())
        .singleElement()
        .satisfies(call -> {
          assertThat(call.apiKey()).isEqualTo("test-key");
          assertThat(call.correlationId()).isEqualTo("corr-123");
        });
    // Logged as name, outcome and duration; the arguments (with the email) are not logged.
    assertThat(output.getAll())
        .contains("tool=search_flights outcome=ok durationMs=")
        .doesNotContain("jane.doe@example.com");
  }

  @Test
  void aToolErrorIsGivenToTheModelNotReturnedAsAnHttpError(CapturedOutput output) throws Exception {
    MCP.tool(
        "confirm_booking", args -> ToolOutput.error("TOKEN_EXPIRED", "The token has expired."));
    model
        .thenCallTool("call-1", "confirm_booking", "{\"confirmationToken\":\"abc\"}")
        .thenReply("That offer expired. Shall I prepare it again?");

    chat(UUID.randomUUID().toString(), "yes")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value("That offer expired. Shall I prepare it again?"));

    assertThat(toolResults(model.lastPrompt().getInstructions()))
        .anyMatch(r -> r.contains("TOKEN_EXPIRED"));
    assertThat(output.getAll()).contains("tool=confirm_booking outcome=TOKEN_EXPIRED");
  }

  /**
   * The point of storing tool results: the token from prepare is still known when the user says
   * yes.
   */
  @Test
  void aToolResultFromOneRequestIsStillInTheHistoryOfTheNextRequest() throws Exception {
    String id = UUID.randomUUID().toString();
    MCP.tool("prepare_booking", args -> ToolOutput.ok("{\"confirmationToken\":\"tok-abc\"}"));
    model
        .thenCallTool("call-1", "prepare_booking", "{}")
        .thenReply("Total 2150 AED. Shall I book it?")
        .thenReply("Booked.");

    chat(id, "book OX101 Saver").andExpect(status().isOk());
    chat(id, "yes").andExpect(status().isOk());

    List<Message> secondRequest = model.lastPrompt().getInstructions();
    assertThat(toolResults(secondRequest)).anyMatch(r -> r.contains("tok-abc"));
    assertThat(secondRequest).anyMatch(m -> m instanceof AssistantMessage a && a.hasToolCalls());
    assertThat(storedEvents(id)).isGreaterThanOrEqualTo(5);
  }

  @Test
  void healthIsUpWithoutDetails() throws Exception {
    mockMvc
        .perform(get("/api/health"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("UP"))
        .andExpect(jsonPath("$.components").doesNotExist());
  }

  private static List<String> toolResults(List<Message> messages) {
    return messages.stream()
        .filter(ToolResponseMessage.class::isInstance)
        .map(ToolResponseMessage.class::cast)
        .flatMap(m -> m.getResponses().stream())
        .map(ToolResponseMessage.ToolResponse::responseData)
        .toList();
  }
}
