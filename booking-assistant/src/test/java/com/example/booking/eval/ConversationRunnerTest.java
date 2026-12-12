package com.example.booking.eval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class ConversationRunnerTest {

  private static final String TOKEN = "q3J9xW0b5mVfT1cK8rYpLzA2sDhE7uNiG4oQ6tXwB1M";

  @Test
  void aTokenInATextIsReplacedEverywhere() {
    String redacted =
        ConversationRunner.redact(
            "the run crashed: bad token " + TOKEN + " and again " + TOKEN, List.of(TOKEN));

    assertThat(redacted)
        .doesNotContain(TOKEN)
        .isEqualTo(
            "the run crashed: bad token [confirmation token] and again [confirmation token]");
  }

  @Test
  void aTextWithoutATokenStaysAsItIs() {
    assertThat(ConversationRunner.redact("Booked.", List.of(TOKEN, " "))).isEqualTo("Booked.");
  }
}
