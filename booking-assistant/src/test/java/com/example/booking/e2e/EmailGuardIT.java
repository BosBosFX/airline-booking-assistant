package com.example.booking.e2e;

import static com.example.booking.support.StreamRequests.chatStream;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.RealMcpServerTestBase;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The contact email must come from the user, checked in code against the real server. A script that
 * plays a model inventing the email gets EMAIL_NOT_FROM_USER as the tool result, and the call never
 * reaches the server: no confirmation token exists. After the user writes the email in a later
 * message, the same call passes. A stream is guarded like a POST.
 */
class EmailGuardIT extends RealMcpServerTestBase {

  private static String prepareArguments(String email) {
    return json(
        Map.of(
            "flightNumber",
            "AU101",
            "date",
            LocalDate.now(ZoneOffset.UTC).plusDays(21).toString(),
            "fareClass",
            "ECONOMY_FLEX",
            "passengers",
            List.of(Map.of("firstName", "Ada", "lastName", "Lovelace")),
            "email",
            email));
  }

  @Test
  void aMadeUpEmailIsRefusedBeforeTheServerAndTheEmailTheUserGivesNextPasses() throws Exception {
    String email = "email.guard.post@example.com";
    String conversation = UUID.randomUUID().toString();
    model
        .thenCallTool("call-1", "prepare_booking", prepareArguments(email))
        .thenReply("What is your contact email?");

    // The user wrote no email, so the one in the call came from the model.
    chat(conversation, "Book AU101 Flex for Ada Lovelace", "email-guard-1");

    assertThat(rawToolResults(model.lastPrompt()))
        .singleElement()
        .satisfies(r -> assertThat(r).contains("EMAIL_NOT_FROM_USER").doesNotContain(email));
    assertThat(tokensFor(email)).isZero();
    assertThat(
            SERVER.logEntries().stream()
                .filter(e -> "email-guard-1".equals(e.correlationId()))
                .toList())
        .noneMatch(e -> e.message().startsWith("tool=prepare_booking"));

    // The user answers the question, in a new message: the same call is now the user's own email.
    model.reset();
    model
        .thenCallTool("call-2", "prepare_booking", prepareArguments(email))
        .thenReply("Shall I book it?");
    chat(conversation, "It is " + email.toUpperCase(), "email-guard-2");

    assertThat(
            newestResultOf(model.lastPrompt(), "prepare_booking")
                .path("confirmationToken")
                .asString())
        .isNotBlank();
    assertThat(tokensFor(email)).isEqualTo(1);
  }

  /**
   * The email is in an earlier message, not the current one: only a read of the stored conversation
   * finds it. The second turn uses the upper-case spelling of the conversation id, which the API
   * maps to the same session.
   */
  @Test
  void anEmailTheUserWroteInAnEarlierTurnPasses() throws Exception {
    String email = "email.guard.earlier@example.com";
    String conversation = UUID.randomUUID().toString();
    model.thenReply("Thanks. Which fare class do you want?");
    chat(conversation, "Hello, I am Ada Lovelace and my email is " + email, "email-guard-5");
    assertThat(tokensFor(email)).isZero();

    model.reset();
    model
        .thenCallTool("call-1", "prepare_booking", prepareArguments(email))
        .thenReply("Shall I book it?");
    chat(conversation.toUpperCase(), "Flex please", "email-guard-6");

    assertThat(
            newestResultOf(model.lastPrompt(), "prepare_booking")
                .path("confirmationToken")
                .asString())
        .isNotBlank();
    assertThat(tokensFor(email)).isEqualTo(1);
  }

  @Test
  void aStreamIsGuardedLikeAPost() throws Exception {
    String email = "email.guard.stream@example.com";
    String conversation = UUID.randomUUID().toString();
    model
        .thenCallTool("call-1", "prepare_booking", prepareArguments(email))
        .thenReply("What is your contact email?");

    stream(conversation, "Book AU101 Flex for Ada Lovelace");

    assertThat(rawToolResults(model.lastPrompt()))
        .singleElement()
        .satisfies(r -> assertThat(r).contains("EMAIL_NOT_FROM_USER"));
    assertThat(tokensFor(email)).isZero();

    model.reset();
    model
        .thenCallTool("call-2", "prepare_booking", prepareArguments(email))
        .thenReply("Shall I book it?");
    stream(conversation, "My email is " + email);

    assertThat(tokensFor(email)).isEqualTo(1);
  }

  private int tokensFor(String email) {
    return DB.sql("SELECT count(*) FROM booking.confirmation_token WHERE contact_email = :e")
        .param("e", email)
        .query(Integer.class)
        .single();
  }

  private void stream(String conversationId, String message) throws Exception {
    MvcResult started =
        mockMvc
            .perform(chatStream(conversationId, message))
            .andExpect(request().asyncStarted())
            .andReturn();
    started.getAsyncResult(20_000);
    mockMvc.perform(asyncDispatch(started)).andExpect(status().isOk());
  }
}
