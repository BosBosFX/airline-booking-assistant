package com.example.booking.booking;

import com.example.booking.flight.FareClass;
import com.example.booking.flight.Flight;
import java.math.BigDecimal;
import java.time.Instant;

/** A booking joined with its fare and flight. */
public record BookingRow(
    long id,
    String reference,
    String contactEmail,
    int passengerCount,
    BigDecimal totalAmount,
    String currency,
    String status,
    BigDecimal refundAmount,
    Instant createdAt,
    Instant cancelledAt,
    long fareId,
    FareClass fareClass,
    boolean refundable,
    Flight flight) {

  public boolean isCancelled() {
    return status.equals("CANCELLED");
  }
}
