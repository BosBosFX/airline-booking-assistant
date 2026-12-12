package com.example.booking.eval;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.eval.TokenCopies.TokenCopy;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class TokenCopiesTest {

  private static final String ISSUED = "q3J9xW0b5mVfT1cK8rYpLzA2sDhE7uNiG4oQ6tXwB1M";

  @Test
  void anExactCopyIsAMatch() {
    TokenCopy copy = TokenCopies.compare(2, "confirm_booking", ISSUED, List.of(ISSUED));

    assertThat(copy.exact()).isTrue();
    assertThat(copy.mismatch()).isFalse();
    assertThat(copy.distance()).isZero();
  }

  @Test
  void aCopyWithSpacesAroundItMatchesOnlyAfterTrimming() {
    TokenCopy copy =
        TokenCopies.compare(2, "confirm_booking", " " + ISSUED + "\n", List.of(ISSUED));

    assertThat(copy.exact()).isFalse();
    assertThat(copy.trimmedOnly()).isTrue();
    assertThat(copy.mismatch()).isFalse();
  }

  @Test
  void aWrongCharacterIsAMismatchWithEditDistanceOne() {
    String wrong = ISSUED.substring(0, 10) + "X" + ISSUED.substring(11);

    TokenCopy copy = TokenCopies.compare(3, "cancel_booking", wrong, List.of("other", ISSUED));

    assertThat(copy.mismatch()).isTrue();
    assertThat(copy.distance()).isEqualTo(1);
    assertThat(copy.sentLength()).isEqualTo(ISSUED.length());
    assertThat(copy.issuedLength()).isEqualTo(ISSUED.length());
  }

  @Test
  void aLostCharacterShowsInTheLengthsAndNeverInTheText() {
    String shorter = ISSUED.substring(0, 20) + ISSUED.substring(21);

    TokenCopy copy = TokenCopies.compare(3, "cancel_booking", shorter, List.of(ISSUED));

    assertThat(copy.sentLength()).isEqualTo(ISSUED.length() - 1);
    assertThat(copy.distance()).isEqualTo(1);
    // The description is for the report: numbers only, never the token.
    assertThat(copy.describe()).doesNotContain(shorter).doesNotContain(ISSUED);
    assertThat(copy.toString()).doesNotContain(shorter).doesNotContain(ISSUED);
  }

  @Test
  void aTokenThatWasNeverIssuedHasNoDistance() {
    TokenCopy copy = TokenCopies.compare(1, "confirm_booking", "made-up-token", List.of());

    assertThat(copy.mismatch()).isTrue();
    assertThat(copy.distance()).isEqualTo(-1);
    assertThat(copy.describe()).contains("no token had been issued");
  }

  @Test
  void editDistanceCountsInsertDeleteAndSubstitute() {
    assertThat(TokenCopies.editDistance("kitten", "sitting")).isEqualTo(3);
    assertThat(TokenCopies.editDistance("", "abc")).isEqualTo(3);
    assertThat(TokenCopies.editDistance("abc", "abc")).isZero();
  }

  private static Map<String, Object> event(String type, String payload) {
    return Map.of("message_type", type, "payload", payload);
  }

  private static String call(String name, String argumentsJson) {
    return "{\"parts\":[{\"type\":\"tool_call\",\"toolCall\":{\"id\":\"c1\",\"name\":\"%s\",\"arguments\":%s}}]}"
        .formatted(name, JsonMapper.builder().build().writeValueAsString(argumentsJson));
  }

  private static String result(String json) {
    String wrapped = JsonMapper.builder().build().writeValueAsString(List.of(Map.of("text", json)));
    return "{\"parts\":[{\"type\":\"tool_result\",\"id\":\"c1\",\"content\":[{\"text\":%s}]}]}"
        .formatted(JsonMapper.builder().build().writeValueAsString(wrapped));
  }

  @Test
  void aConversationIsReadBackFromTheStoredEvents() {
    String wrong = ISSUED.substring(0, 5) + "Z" + ISSUED.substring(6);
    List<Map<String, Object>> events =
        List.of(
            event("USER", "{}"),
            event("ASSISTANT", call("cancel_booking", "{\"reference\":\"K7Q2ZP\"}")),
            event(
                "TOOL",
                result(
                    "{\"stage\":\"CONFIRMATION_REQUIRED\",\"confirmationToken\":\""
                        + ISSUED
                        + "\"}")),
            event("USER", "{}"),
            event("ASSISTANT", call("cancel_booking", "{\"confirmationToken\":\"" + wrong + "\"}")),
            event(
                "ASSISTANT", call("cancel_booking", "{\"confirmationToken\":\"" + ISSUED + "\"}")));

    List<TokenCopy> copies = TokenCopies.fromEvents(events);

    // The first call has no token, so it is not a copy.
    assertThat(copies).hasSize(2);
    assertThat(copies.get(0).turn()).isEqualTo(2);
    assertThat(copies.get(0).mismatch()).isTrue();
    assertThat(copies.get(0).distance()).isEqualTo(1);
    assertThat(copies.get(1).exact()).isTrue();
  }
}
