package com.example.booking.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.support.RealMcpServerTestBase;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.prompt.Prompt;
import tools.jackson.databind.JsonNode;

/**
 * The confirmation token rules that matter to a customer, seen through the whole stack: a retry of
 * "yes" must not book twice, and an offer that is too old must not be booked. The server's own
 * tests cover the rules with a fixed clock; here the expiry is set on a real row in Postgres.
 */
class TokenRulesIT extends RealMcpServerTestBase {

  private static String prepareArguments(int daysAhead, String email) {
    return json(
        Map.of(
            "flightNumber",
            "OX101",
            "date",
            LocalDate.now(ZoneOffset.UTC).plusDays(daysAhead).toString(),
            "fareClass",
            "ECONOMY_FLEX",
            "passengers",
            List.of(Map.of("firstName", "Tess", "lastName", "Token")),
            "email",
            email));
  }

  private static String confirmWithTheLatestToken(Prompt prompt) {
    return json(
        Map.of(
            "confirmationToken",
            newestResultOf(prompt, "prepare_booking").path("confirmationToken").asString()));
  }

  @Test
  void confirmingTwiceWithTheSameTokenReturnsTheSameBookingAndBooksOnce() throws Exception {
    String email = "idempotent.confirm@example.com";
    String conversation = UUID.randomUUID().toString();
    model
        .thenCallTool("call-1", "prepare_booking", prepareArguments(10, email))
        .thenReply("Shall I book it?");
    chat(conversation, "Book OX101 Flex for Tess Token, " + email, "token-prepare");

    model.reset();
    model
        .thenCallToolWith("call-2", "confirm_booking", TokenRulesIT::confirmWithTheLatestToken)
        .thenReply("Booked.");
    chat(conversation, "yes", "token-confirm-1");
    JsonNode first = newestResultOf(model.lastPrompt(), "confirm_booking");

    // The user's yes arrives twice (a double click, a retry after a timeout).
    model.reset();
    model
        .thenCallToolWith("call-3", "confirm_booking", TokenRulesIT::confirmWithTheLatestToken)
        .thenReply("Booked.");
    chat(conversation, "yes", "token-confirm-2");
    JsonNode second = newestResultOf(model.lastPrompt(), "confirm_booking");

    assertThat(second.path("reference").asString()).isEqualTo(first.path("reference").asString());
    assertThat(
            DB.sql("SELECT count(*) FROM booking.booking WHERE contact_email = :e")
                .param("e", email)
                .query(Integer.class)
                .single())
        .isEqualTo(1);
  }

  @Test
  void anExpiredTokenIsRefusedAndNothingIsBooked() throws Exception {
    String email = "expired.token@example.com";
    String conversation = UUID.randomUUID().toString();
    model
        .thenCallTool("call-1", "prepare_booking", prepareArguments(14, email))
        .thenReply("Shall I book it?");
    chat(conversation, "Book OX101 Flex for Tess Token, " + email, "expired-prepare");
    String token =
        newestResultOf(model.lastPrompt(), "prepare_booking").path("confirmationToken").asString();
    // The user took too long to say yes: the 10 minute offer ran out a minute ago.
    assertThat(
            DB.sql(
                    "UPDATE booking.confirmation_token SET expires_at = now() - interval '1 minute' WHERE token = :t")
                .param("t", token)
                .update())
        .isEqualTo(1);

    model.reset();
    model
        .thenCallToolWith("call-2", "confirm_booking", TokenRulesIT::confirmWithTheLatestToken)
        .thenReply("That offer expired. Shall I prepare it again?");
    chat(conversation, "yes", "expired-confirm");

    assertThat(rawToolResults(model.lastPrompt()).getLast()).contains("TOKEN_EXPIRED");
    assertNoBookingFor(email);
  }
}
