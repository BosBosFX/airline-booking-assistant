package com.example.booking.eval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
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

  @Test
  void aRepeatedSentenceIsAFailureThatNamesTheTurnAndShowsTheSentence() {
    List<String> failures = new ArrayList<>();

    ConversationRunner.checkNoRepeatedText(
        "turn 2",
        "Please send the first passenger’s full name and your email address."
            + " Please send the first passenger’s full name and your email address.",
        failures);

    assertThat(failures)
        .containsExactly(
            "turn 2: the reply repeats itself: \"Please send the first passenger’s full name and"
                + " your email address.\"");
  }

  @Test
  void aReplyWithoutRepetitionAddsNoFailure() {
    List<String> failures = new ArrayList<>();

    ConversationRunner.checkNoRepeatedText("turn 1", "OX101 leaves at 14:30.", failures);

    assertThat(failures).isEmpty();
  }
}
