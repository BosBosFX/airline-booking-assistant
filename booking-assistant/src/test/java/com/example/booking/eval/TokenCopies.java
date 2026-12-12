package com.example.booking.eval;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Did the model copy the 43-character confirmation token exactly? A token is issued in the result
 * of prepare_booking or of the first cancel_booking. The model then types it again in
 * confirm_booking (or the second cancel_booking). A single wrong character gives TOKEN_INVALID,
 * which looks like a bad model decision but is a copy error. This reads the conversation back from
 * Session Memory and compares each token sent with the tokens issued before it.
 *
 * <p>A token is a secret, so a {@link TokenCopy} holds only a verdict and two lengths. The token
 * text is never stored, reported or logged.
 */
final class TokenCopies {

  /**
   * One call that carried a token.
   *
   * @param turn 1-based user turn
   * @param exact the token sent equals a token issued earlier in the conversation
   * @param trimmedOnly equal only after trimming spaces (the server trims, so this still works)
   * @param sentLength length of the token sent
   * @param issuedLength length of the newest token issued before; -1 when none was issued before
   */
  record TokenCopy(
      int turn, String tool, boolean exact, boolean trimmedOnly, int sentLength, int issuedLength) {

    boolean mismatch() {
      return !exact && !trimmedOnly;
    }

    /** For the failure entries of the report: numbers only. */
    String describe() {
      if (issuedLength < 0) {
        return "turn %d, %s: token of %d characters, but no token had been issued before"
            .formatted(turn, tool, sentLength);
      }
      return "turn %d, %s: token sent has %d characters, the newest issued token has %d"
          .formatted(turn, tool, sentLength, issuedLength);
    }
  }

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final Pattern ISSUED =
      Pattern.compile("\"confirmationToken\"\\s*:\\s*\"([^\"]+)\"");

  private TokenCopies() {}

  static List<TokenCopy> ofConversation(JdbcClient db, String conversationId) {
    List<Map<String, Object>> events =
        db.sql(
                "SELECT message_type, payload FROM assistant.ai_session_event"
                    + " WHERE session_id = :s AND event_type = 'MESSAGE' ORDER BY seq")
            .param("s", conversationId)
            .query()
            .listOfRows();
    return fromEvents(events);
  }

  /** The same, from the stored rows ({@code message_type}, {@code payload}) in order. */
  static List<TokenCopy> fromEvents(List<Map<String, Object>> events) {
    List<String> issued = new ArrayList<>();
    List<TokenCopy> copies = new ArrayList<>();
    int turn = 0;
    for (Map<String, Object> event : events) {
      if (String.valueOf(event.get("message_type")).equals("USER")) {
        turn++;
        continue;
      }
      JsonNode parts = JSON.readTree(String.valueOf(event.get("payload"))).path("parts");
      for (JsonNode part : parts) {
        String type = part.path("type").asString("");
        if (type.equals("tool_result")) {
          Matcher found = ISSUED.matcher(ToolCalls.resultText(part));
          while (found.find()) {
            issued.add(found.group(1));
          }
        } else if (type.equals("tool_call")) {
          JsonNode call = part.path("toolCall");
          String tool = call.path("name").asString("");
          if (!tool.equals("confirm_booking") && !tool.equals("cancel_booking")) {
            continue;
          }
          JsonNode arguments = JSON.readTree(call.path("arguments").asString("{}"));
          String sent = arguments.path("confirmationToken").asString("");
          // The first cancel_booking call has no token: it is not a copy.
          if (!sent.isBlank()) {
            copies.add(compare(turn, tool, sent, issued));
          }
        }
      }
    }
    return copies;
  }

  static TokenCopy compare(int turn, String tool, String sent, List<String> issued) {
    boolean exact = issued.contains(sent);
    boolean trimmed = issued.contains(sent.trim());
    int issuedLength = issued.isEmpty() ? -1 : issued.get(issued.size() - 1).length();
    return new TokenCopy(turn, tool, exact, !exact && trimmed, sent.length(), issuedLength);
  }
}
