package com.example.booking.ticket;

/** Kind of request. Mirrors the CHECK on support_ticket.category (docs/db-schema.md). */
public enum TicketCategory {
  HUMAN_REQUEST,
  COMPLAINT,
  SPECIAL_ASSISTANCE,
  REFUND_DISPUTE,
  OTHER
}
