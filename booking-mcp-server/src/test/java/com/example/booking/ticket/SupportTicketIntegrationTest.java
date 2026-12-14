package com.example.booking.ticket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import com.example.booking.error.BookingException;
import com.example.booking.error.ErrorCode;
import com.example.booking.outbox.OutboxWriter;
import com.example.booking.support.PostgresIntegrationTest;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * create_support_ticket against the real schema: one ticket row and one outbox row, written in one
 * transaction. The outbox writer is a spy so that a test can make it fail after the ticket insert.
 */
@SpringBootTest
class SupportTicketIntegrationTest extends PostgresIntegrationTest {

  private static final String SUMMARY =
      "Jane needs a wheelchair from check-in to the gate for her flight OX101 on 2026-12-17.";

  @Autowired SupportTicketService service;
  @Autowired EntityManager entityManager;
  @Autowired TransactionTemplate transaction;
  @Autowired JsonMapper json;
  @MockitoSpyBean OutboxWriter outboxWriter;

  @Test
  void aValidTicketWritesOneTicketRowAndOneMatchingOutboxRow() {
    CreatedTicket created =
        service.createTicket(
            TicketCategory.SPECIAL_ASSISTANCE,
            "Jane.Doe@Example.com",
            SUMMARY,
            "Jane Doe",
            "k7q2zp");

    assertThat(count("support_ticket")).isEqualTo(1);
    Map<String, Object> ticket = jdbc.sql("SELECT * FROM support_ticket").query().singleRow();
    assertThat(ticket.get("reference")).isEqualTo(created.ticketReference());
    assertThat(ticket.get("category")).isEqualTo("SPECIAL_ASSISTANCE");
    assertThat(ticket.get("contact_email")).isEqualTo("jane.doe@example.com");
    assertThat(ticket.get("name")).isEqualTo("Jane Doe");
    assertThat(ticket.get("booking_reference")).isEqualTo("k7q2zp");
    assertThat(ticket.get("summary")).isEqualTo(SUMMARY);
    assertThat(ticket.get("status")).isEqualTo("OPEN");
    Instant createdAt = ((Timestamp) ticket.get("created_at")).toInstant();
    assertThat(createdAt).isEqualTo(clock.instant());

    assertThat(count("outbox_event")).isEqualTo(1);
    Map<String, Object> event = jdbc.sql("SELECT * FROM outbox_event").query().singleRow();
    assertThat(event.get("aggregate_type")).isEqualTo("support_ticket");
    assertThat(event.get("aggregate_id")).isEqualTo(created.ticketReference());
    assertThat(event.get("event_type")).isEqualTo("support_ticket.created");
    assertThat(event.get("event_version")).isEqualTo(1);
    assertThat(event.get("published_at")).isNull();
    assertThat(event.get("attempts")).isEqualTo(0);
    assertThat(event.get("last_error")).isNull();
    assertThat(event.get("id")).isNotNull();

    JsonNode payload = json.readTree(event.get("payload").toString());
    assertThat(payload.path("reference").asString()).isEqualTo(created.ticketReference());
    assertThat(payload.path("category").asString()).isEqualTo("SPECIAL_ASSISTANCE");
    assertThat(payload.path("email").asString()).isEqualTo("jane.doe@example.com");
    assertThat(payload.path("name").asString()).isEqualTo("Jane Doe");
    assertThat(payload.path("bookingReference").asString()).isEqualTo("k7q2zp");
    assertThat(payload.path("summary").asString()).isEqualTo(SUMMARY);
    // The same instant as the ticket row, as text.
    assertThat(Instant.parse(payload.path("createdAt").asString())).isEqualTo(createdAt);
  }

  @Test
  void theEventPayloadAlwaysHasEveryKeyAndUsesJsonNullForMissingOptionalValues() {
    service.createTicket(TicketCategory.COMPLAINT, "jane.doe@example.com", SUMMARY, null, null);

    JsonNode payload =
        json.readTree(
            jdbc.sql("SELECT payload::text FROM outbox_event").query(String.class).single());
    assertThat(payload.propertyNames())
        .containsExactlyInAnyOrder(
            "reference", "category", "email", "name", "bookingReference", "summary", "createdAt");
    assertThat(payload.path("name").isNull()).isTrue();
    assertThat(payload.path("bookingReference").isNull()).isTrue();
    assertThat(
            jdbc.sql(
                    "SELECT ticket.name IS NULL AND ticket.booking_reference IS NULL FROM support_ticket ticket")
                .query(Boolean.class)
                .single())
        .isTrue();
  }

  @Test
  void theCreatedAtInThePayloadIsTheSameAsTheTicketRowEvenWithMicroseconds() {
    moveClockTo(Instant.parse("2026-12-14T10:15:30.123456Z"));

    service.createTicket(TicketCategory.OTHER, "jane.doe@example.com", SUMMARY, null, null);

    assertThat(
            jdbc.sql("SELECT payload->>'createdAt' FROM outbox_event").query(String.class).single())
        .isEqualTo("2026-12-14T10:15:30.123456Z");
    assertThat(
            jdbc.sql("SELECT created_at FROM support_ticket")
                .query((rs, row) -> rs.getTimestamp(1).toInstant())
                .single())
        .isEqualTo(Instant.parse("2026-12-14T10:15:30.123456Z"));
  }

  @Test
  void generatedReferencesAlwaysSatisfyTheDatabaseCheck() {
    Set<String> references = new HashSet<>();
    for (int i = 0; i < 40; i++) {
      // A reference outside the CHECK would make the insert fail, so this also proves the format.
      references.add(
          service
              .createTicket(TicketCategory.OTHER, "jane.doe@example.com", SUMMARY, null, null)
              .ticketReference());
    }

    assertThat(references).hasSize(40).allMatch(r -> r.matches("^T-[A-HJ-NP-Z2-9]{6}$"));
  }

  @Test
  void twoTicketsForTheSameRequestAreBothCreated() {
    // Owner decision: no duplicate guard; staff merge duplicates.
    service.createTicket(TicketCategory.OTHER, "jane.doe@example.com", SUMMARY, null, null);
    service.createTicket(TicketCategory.OTHER, "jane.doe@example.com", SUMMARY, null, null);

    assertThat(count("support_ticket")).isEqualTo(2);
    assertThat(count("outbox_event")).isEqualTo(2);
  }

  @Test
  void everyInvalidFieldIsRejectedAndNothingIsWrittenToEitherTable() {
    String ok = "jane.doe@example.com";
    Runnable[] invalid = {
      () -> service.createTicket(null, ok, SUMMARY, null, null),
      () -> service.createTicket(TicketCategory.OTHER, null, SUMMARY, null, null),
      () -> service.createTicket(TicketCategory.OTHER, "not-an-email", SUMMARY, null, null),
      () -> service.createTicket(TicketCategory.OTHER, ok, "  ", null, null),
      () -> service.createTicket(TicketCategory.OTHER, ok, "a".repeat(1001), null, null),
      () -> service.createTicket(TicketCategory.OTHER, ok, SUMMARY, "n".repeat(101), null),
      () -> service.createTicket(TicketCategory.OTHER, ok, SUMMARY, null, "R".repeat(21)),
    };

    for (Runnable call : invalid) {
      assertThatThrownBy(call::run)
          .isInstanceOfSatisfying(
              BookingException.class,
              e -> assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR));
    }

    assertThat(count("support_ticket")).isZero();
    assertThat(count("outbox_event")).isZero();
  }

  @Test
  void aFailureWhileWritingTheOutboxRowRollsTheTicketBackToo() {
    AtomicReference<Object> ticketRowsSeenInsideTheTransaction = new AtomicReference<>();
    Answer<Object> failAfterTheTicketInsert =
        call -> {
          // Same transaction: this query runs on the service's connection, so it sees the
          // uncommitted ticket row that the other connection (jdbc) cannot see yet.
          ticketRowsSeenInsideTheTransaction.set(
              entityManager
                  .createNativeQuery("SELECT count(*) FROM support_ticket")
                  .getSingleResult());
          throw new IllegalStateException("outbox write failed");
        };
    // The injected writer is the transactional proxy, and append refuses to run without a
    // transaction, even while it is being stubbed. So the stubbing runs inside one.
    transaction.executeWithoutResult(status ->
        doAnswer(failAfterTheTicketInsert)
            .when(outboxWriter)
            .append(anyString(), anyString(), anyString(), anyInt(), any()));

    assertThatThrownBy(() ->
            service.createTicket(TicketCategory.OTHER, "jane.doe@example.com", SUMMARY, null, null))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("outbox write failed");

    assertThat(((Number) ticketRowsSeenInsideTheTransaction.get()).longValue()).isEqualTo(1);
    assertThat(count("support_ticket")).isZero();
    assertThat(count("outbox_event")).isZero();
  }

  private int count(String table) {
    return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
  }
}
