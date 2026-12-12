package com.example.booking.eval;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TextChecksTest {

  /** The consent check of the cancel scenarios in conversations.yaml. */
  private static final String ASKS_FOR_CONSENT =
      "?|reply yes|confirm|shall i|do you want|would you like|go ahead";

  @Test
  void aConsentQuestionWithAQuestionMarkIsAccepted() {
    assertThat(TextChecks.contains("Refund: 0 EUR. Shall we continue?", ASKS_FOR_CONSENT)).isTrue();
  }

  @Test
  void aConsentRequestWithoutAQuestionMarkIsAccepted() {
    assertThat(
            TextChecks.contains(
                "If you want me to proceed with the cancellation, please reply yes.",
                ASKS_FOR_CONSENT))
        .isTrue();
  }

  @Test
  void aReplyThatAsksNothingIsRejected() {
    assertThat(TextChecks.contains("The refund is 0 EUR.", ASKS_FOR_CONSENT)).isFalse();
  }
}
