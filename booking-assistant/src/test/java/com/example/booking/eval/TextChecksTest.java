package com.example.booking.eval;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TextChecksTest {

  /** The consent check of the cancel scenarios in conversations.yaml. */
  private static final String ASKS_FOR_CONSENT =
      "?|shall i|do you want|would you like|please confirm|can you confirm|reply yes|go ahead";

  @Test
  void aConsentQuestionWithAQuestionMarkIsAccepted() {
    assertThat(TextChecks.contains("Refund: 0 AED. Shall we continue?", ASKS_FOR_CONSENT)).isTrue();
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
    assertThat(TextChecks.contains("The refund is 0 AED.", ASKS_FOR_CONSENT)).isFalse();
  }

  @Test
  void aStatementThatTheBookingIsConfirmedIsNotAConsentQuestion() {
    assertThat(TextChecks.contains("Your booking is confirmed.", ASKS_FOR_CONSENT)).isFalse();
  }

  @Test
  void aRequestToConfirmIsAccepted() {
    assertThat(TextChecks.contains("Please confirm and I will cancel it.", ASKS_FOR_CONSENT))
        .isTrue();
  }

  /** The reply of the real chat that showed the bug: the same two sentences, twice. */
  private static final String DUPLICATED_REPLY =
      """
      I still need the passengers’ first and last names and your contact email before I can prepare the booking. Please send the first passenger’s full name.
      I still need the passengers’ first and last names and your contact email before I can prepare the booking. Please send the first passenger’s full name.\
      """;

  @Test
  void aReplyWrittenTwiceOnSeparateLinesIsFlagged() {
    assertThat(DUPLICATED_REPLY).hasSize(303);

    assertThat(TextChecks.repeatedPassage(DUPLICATED_REPLY))
        .hasValueSatisfying(
            passage -> assertThat(passage).startsWith("I still need the passengers’ first"));
  }

  @Test
  void aSentenceWrittenTwiceOnOneLineIsFlaggedWhateverTheCaseAndSpacing() {
    String reply =
        "I can search that for you. Searching flights from DXB to LHR for two passengers."
            + "  searching FLIGHTS from dxb to lhr for two passengers.";

    assertThat(TextChecks.repeatedPassage(reply))
        .hasValue("Searching flights from DXB to LHR for two passengers.");
  }

  @Test
  void aRepeatedSentenceFarFromItsFirstCopyIsFlagged() {
    String reply =
        """
        Your booking is not confirmed yet, I need your email first.

        Here is what I have so far:
        - Flight: OX101

        Your booking is not confirmed yet, I need your email first.\
        """;

    assertThat(TextChecks.repeatedPassage(reply)).isPresent();
  }

  @Test
  void aFlightListWithIdenticalFareLinesForTwoFlightsIsNotFlagged() {
    String reply =
        """
        I found two flights from Dubai to London on 2026-12-23 for 2 passengers:

        **OX101**
        - Departure: 14:30
        - Arrival: 18:45
        - Fares:
          - Economy Saver: 2,150 AED per passenger
          - Economy Flex: 3,550 AED per passenger
          - Business: 10,950 AED per passenger

        **OX103**
        - Departure: 14:30
        - Arrival: 18:45
        - Fares:
          - Economy Saver: 2,150 AED per passenger
          - Economy Flex: 3,550 AED per passenger
          - Business: 10,950 AED per passenger

        Which flight and fare would you like?\
        """;

    assertThat(TextChecks.repeatedPassage(reply)).isEmpty();
  }

  @Test
  void aTableWithRepeatedRowsIsNotFlagged() {
    String reply =
        """
        | Flight | Fare | Price |
        | OX101 | Economy Saver, two passengers, flexible dates please | 4,300 AED |
        | OX101 | Economy Saver, two passengers, flexible dates please | 4,300 AED |\
        """;

    assertThat(TextChecks.repeatedPassage(reply)).isEmpty();
  }

  @Test
  void aBookingSummaryWithAShortQuestionAndShortRepeatedPhrasesIsNotFlagged() {
    String reply =
        """
        Here is your booking summary:

        - Flight: OX101, Dubai (DXB) to London (LHR), 2026-12-23
        - Passengers: Ada Lovelace, Grace Hopper
        - Fare: Economy Saver, 4,300 AED in total
        - Contact email: ada@example.com

        Is the email correct? Shall I book it? Is the email correct?\
        """;

    assertThat(TextChecks.repeatedPassage(reply)).isEmpty();
  }

  @Test
  void aReplyWithTwoDifferentLongSentencesIsNotFlagged() {
    assertThat(
            TextChecks.repeatedPassage(
                "I still need the passengers’ first and last names before I can prepare the"
                    + " booking. I also need your contact email before I can prepare the booking."))
        .isEmpty();
  }

  @Test
  void anEmptyReplyIsNotFlagged() {
    assertThat(TextChecks.repeatedPassage("")).isEmpty();
  }
}
