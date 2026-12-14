package com.example.booking.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.McpBackedIntegrationTest;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.http.MediaType;

/**
 * Session Memory compaction (ChatClientConfig): once a conversation holds more than 20 turns, the
 * history sent to the model is cut to the last 10. The stored log is never cut, so a support person
 * can still read the whole conversation.
 */
class SessionCompactionIntegrationTest extends McpBackedIntegrationTest {

  private void say(String conversationId, int turn) throws Exception {
    mockMvc
        .perform(
            post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"conversationId\":\"%s\",\"message\":\"question-%02d\"}"
                        .formatted(conversationId, turn)))
        .andExpect(status().isOk());
  }

  /** The turn numbers of the user messages in one prompt: "question-07" gives 7. */
  private static List<Integer> turnsIn(Prompt prompt) {
    return prompt.getInstructions().stream()
        .filter(m -> m.getMessageType() == MessageType.USER)
        .map(m ->
            Integer.parseInt(m.getText().substring("question-".length(), "question-".length() + 2)))
        .toList();
  }

  @Test
  void aConversationOfTwentyOneTurnsStillSendsAllOfThem() throws Exception {
    String id = UUID.randomUUID().toString();

    for (int turn = 1; turn <= 21; turn++) {
      say(id, turn);
    }

    // The 21st request is the one that crosses the limit; it still saw the 20 before it.
    assertThat(turnsIn(model.lastPrompt()))
        .containsExactlyElementsOf(IntStream.rangeClosed(1, 21).boxed().toList());
  }

  @Test
  void afterMoreThanTwentyTurnsOnlyTheLastTenAndTheNewMessageAreSent() throws Exception {
    String id = UUID.randomUUID().toString();
    for (int turn = 1; turn <= 21; turn++) {
      say(id, turn);
    }

    say(id, 22);

    Prompt sent = model.lastPrompt();
    // Turns 12 to 21 are the last ten; turn 22 is the new message.
    assertThat(turnsIn(sent))
        .containsExactlyElementsOf(IntStream.rangeClosed(12, 22).boxed().toList());
    // The assistant's replies of the dropped turns went with them, and the system prompt is still
    // there once.
    assertThat(sent.getInstructions())
        .filteredOn(m -> m.getMessageType() == MessageType.ASSISTANT)
        .hasSize(10)
        .noneMatch(m -> m.getText().contains("question-11"))
        .anyMatch(m -> m.getText().contains("question-12"));
    assertThat(sent.getInstructions())
        .filteredOn(m -> m.getMessageType() == MessageType.SYSTEM)
        .singleElement()
        .satisfies(system -> assertThat(system.getText()).contains("Oases Airlines"));
  }

  @Test
  void compactionCutsWhatTheModelSeesButNotTheStoredConversation() throws Exception {
    String id = UUID.randomUUID().toString();

    for (int turn = 1; turn <= 22; turn++) {
      say(id, turn);
    }

    // 22 turns, each a user message and a reply, are all still in the log.
    assertThat(storedEvents(id)).isGreaterThanOrEqualTo(44);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM ai_session_event WHERE session_id = :id AND message_content = 'question-01'")
                .param("id", id)
                .query(Integer.class)
                .single())
        .isEqualTo(1);
    // The cut is one boundary event in the same log.
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM ai_session_event WHERE session_id = :id AND event_type = 'COMPACTION'")
                .param("id", id)
                .query(Integer.class)
                .single())
        .isEqualTo(1);
  }

  @Test
  void aShortConversationIsNeverCompacted() throws Exception {
    String id = UUID.randomUUID().toString();

    for (int turn = 1; turn <= 5; turn++) {
      say(id, turn);
    }

    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM ai_session_event WHERE session_id = :id AND event_type = 'COMPACTION'")
                .param("id", id)
                .query(Integer.class)
                .single())
        .isZero();
  }
}
