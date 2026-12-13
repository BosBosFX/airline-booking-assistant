package com.example.booking.support;

/**
 * Payload v1 of the outbox event support_ticket.created (docs/db-schema.md). A "fat" event, so a
 * consumer never calls back. Every key is always written (null when empty). Fields may be added in
 * v1; removing or renaming one needs version 2. Contains PII: never log it.
 *
 * <p>createdAt is text made with Instant.toString(), so the format does not depend on the JSON
 * mapper's date settings.
 */
public record SupportTicketCreatedV1(
    String reference,
    TicketCategory category,
    String email,
    String name,
    String bookingReference,
    String summary,
    String createdAt) {}
