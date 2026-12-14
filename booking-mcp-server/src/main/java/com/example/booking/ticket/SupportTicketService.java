package com.example.booking.ticket;

import com.example.booking.booking.TokenGenerator;
import com.example.booking.error.BookingException;
import com.example.booking.error.ErrorCode;
import com.example.booking.outbox.OutboxWriter;
import com.example.booking.validation.Inputs;
import java.time.Clock;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates support tickets. A handoff is a ticket, not a live transfer: a person answers by email
 * later. There is no duplicate check (a design decision): a model that calls this twice makes two
 * tickets, and staff merge them. Entities stay in this class; the tool gets a record.
 */
@Service
@Transactional(readOnly = true)
public class SupportTicketService {

  static final String STATUS_OPEN = SupportTicket.OPEN;
  static final String AGGREGATE_TYPE = "support_ticket";
  static final String EVENT_CREATED = "support_ticket.created";
  static final int EVENT_VERSION = 1;

  static final int MAX_SUMMARY = 1000;
  static final int MAX_NAME = 100;
  static final int MAX_BOOKING_REFERENCE = 20;

  private static final int REFERENCE_ATTEMPTS = 3;

  static final String NEXT_STEP =
      "Tell the user the ticket reference and that a person from the Oases Airlines support team"
          + " will contact them by email. Do not say that the chat is being transferred or that a"
          + " person will join it, and do not promise an outcome.";

  private final SupportTicketRepository tickets;
  private final OutboxWriter outbox;
  private final TokenGenerator generator;
  private final Clock clock;

  public SupportTicketService(
      SupportTicketRepository tickets, OutboxWriter outbox, TokenGenerator generator, Clock clock) {
    this.tickets = tickets;
    this.outbox = outbox;
    this.generator = generator;
    this.clock = clock;
  }

  /**
   * Saves the ticket and its outbox event in one transaction: both rows commit together or neither
   * does. Validation runs first, so a bad input writes nothing.
   */
  @Transactional
  public CreatedTicket createTicket(
      TicketCategory category, String email, String summary, String name, String bookingReference) {
    if (category == null) {
      throw new BookingException(ErrorCode.VALIDATION_ERROR, "category is required");
    }
    String contactEmail = Inputs.email(email);
    String text = Inputs.text("summary", summary, MAX_SUMMARY);
    String contactName = Inputs.optionalText("name", name, MAX_NAME);
    // Stored as written: it is not checked against any booking, so a typo must not block the user.
    String bookingRef =
        Inputs.optionalText("bookingReference", bookingReference, MAX_BOOKING_REFERENCE);

    Instant now = clock.instant();
    SupportTicket ticket =
        tickets.save(
            new SupportTicket(
                freshReference(), category, contactEmail, contactName, bookingRef, text, now));

    outbox.append(
        AGGREGATE_TYPE,
        ticket.getReference(),
        EVENT_CREATED,
        EVENT_VERSION,
        new SupportTicketCreatedV1(
            ticket.getReference(),
            category,
            contactEmail,
            contactName,
            bookingRef,
            text,
            now.toString()));

    return new CreatedTicket(ticket.getReference(), STATUS_OPEN, NEXT_STEP);
  }

  /**
   * The "T-" prefix keeps it apart from booking references (which have no hyphen). A drawn
   * reference is checked first; the UNIQUE constraint stays as the safety net for the rare race.
   */
  private String freshReference() {
    for (int attempt = 0; attempt < REFERENCE_ATTEMPTS; attempt++) {
      String reference = "T-" + generator.newReference();
      if (!tickets.existsByReference(reference)) {
        return reference;
      }
    }
    throw new IllegalStateException("Could not find a free ticket reference");
  }
}
