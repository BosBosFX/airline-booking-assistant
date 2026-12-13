package com.example.booking.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.support.RealMcpServerTestBase;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The handoff end to end (review item R7): the user asks for a person and gives an email, the
 * (scripted) model shows a summary and asks, and after the user's yes in a later message it calls
 * create_support_ticket on the real server. The server writes the ticket and an outbox row. The
 * "yes" is the model's job (prompt only, architecture.md section 5, rule 10), so the script plays
 * it; what the code enforces, and this test checks, is that the email must be the user's own.
 */
class HandoffIT extends RealMcpServerTestBase {

  private static String ticketArguments(String email) {
    return json(
        Map.of(
            "category",
            "HUMAN_REQUEST",
            "email",
            email,
            "summary",
            "The user wants to speak to a person about the delay of flight AU101."));
  }

  @Test
  void aTicketIsCreatedAfterTheUsersYesWithOneTicketRowAndOneOutboxRow() throws Exception {
    String email = "handoff.user@example.com";
    String conversation = UUID.randomUUID().toString();
    model.thenReply("I will send this to our support team: ... Shall I send it?");

    chat(
        conversation,
        "I want to speak to a human about my delayed flight AU101. My email is " + email,
        "handoff-1");

    assertThat(ticketRows(email)).isZero();

    model.reset();
    model
        .thenCallTool("call-1", "create_support_ticket", ticketArguments(email))
        .thenReply("Done. Your ticket reference is shown above.");
    chat(conversation, "yes", "handoff-2");

    JsonNode created = newestResultOf(model.lastPrompt(), "create_support_ticket");
    String reference = created.path("ticketReference").asString();
    assertThat(reference).matches("T-[A-HJ-NP-Z2-9]{6}");
    assertThat(created.path("status").asString()).isEqualTo("OPEN");
    assertThat(ticketRows(email)).isEqualTo(1);
    assertThat(
            DB.sql("SELECT reference FROM booking.support_ticket WHERE contact_email = :e")
                .param("e", email)
                .query(String.class)
                .single())
        .isEqualTo(reference);
    assertThat(
            DB.sql("SELECT count(*) FROM booking.outbox_event WHERE aggregate_id = :r")
                .param("r", reference)
                .query(Integer.class)
                .single())
        .isEqualTo(1);
    // One call reached the server, and its log line has no email or reference.
    assertThat(
            SERVER.logEntries().stream()
                .filter(e -> "handoff-2".equals(e.correlationId()))
                .map(e -> e.message())
                .filter(m -> m.startsWith("tool=create_support_ticket outcome=ok"))
                .toList())
        .hasSize(1)
        .noneMatch(m -> m.contains(email) || m.contains(reference));
  }

  @Test
  void aTicketWithAnEmailTheUserNeverWroteIsRefusedAndNothingIsStored() throws Exception {
    String email = "invented.by.model@example.com";
    int ticketsBefore = allTickets();
    int eventsBefore = allOutboxEvents();
    model
        .thenCallTool("call-1", "create_support_ticket", ticketArguments(email))
        .thenReply("What is your contact email?");

    chat(UUID.randomUUID().toString(), "I want to speak to a human", "handoff-3");

    assertThat(rawToolResults(model.lastPrompt()))
        .singleElement()
        .satisfies(r -> assertThat(r).contains("EMAIL_NOT_FROM_USER").doesNotContain(email));
    assertThat(ticketRows(email)).isZero();
    assertThat(allTickets()).isEqualTo(ticketsBefore);
    assertThat(allOutboxEvents()).isEqualTo(eventsBefore);
    assertThat(
            SERVER.logEntries().stream()
                .filter(e -> "handoff-3".equals(e.correlationId()))
                .toList())
        .noneMatch(e -> e.message().startsWith("tool=create_support_ticket"));
  }

  private static int ticketRows(String email) {
    return DB.sql("SELECT count(*) FROM booking.support_ticket WHERE contact_email = :e")
        .param("e", email)
        .query(Integer.class)
        .single();
  }

  private static int allTickets() {
    return DB.sql("SELECT count(*) FROM booking.support_ticket").query(Integer.class).single();
  }

  private static int allOutboxEvents() {
    return DB.sql("SELECT count(*) FROM booking.outbox_event").query(Integer.class).single();
  }
}
