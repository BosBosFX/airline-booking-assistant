package com.example.booking.booking;

import com.example.booking.flight.FareClass;
import com.example.booking.flight.FlightInfo;
import com.example.booking.flight.Money;
import java.time.Instant;
import java.time.OffsetDateTime;

/**
 * Result of both cancel calls. CONFIRMATION_REQUIRED fills token, expiresAt and nextStep; CANCELLED
 * fills cancelledAt.
 */
public record CancelResult(
    CancelStage stage,
    String reference,
    String flightNumber,
    OffsetDateTime departureTime,
    FareClass fareClass,
    boolean refundable,
    Money refundAmount,
    String confirmationToken,
    Instant expiresAt,
    Instant cancelledAt,
    String nextStep) {

  /** First call: what would be refunded, and the token to confirm with. Nothing is cancelled. */
  public static CancelResult quote(
      BookingRow booking, Money refund, String token, Instant expiresAt, String nextStep) {
    FlightInfo flight = FlightInfo.of(booking.flight());
    return new CancelResult(
        CancelStage.CONFIRMATION_REQUIRED,
        booking.reference(),
        flight.flightNumber(),
        flight.departureTime(),
        booking.fareClass(),
        booking.refundable(),
        refund,
        token,
        expiresAt,
        null,
        nextStep);
  }

  /** Second call: the booking is cancelled. No token and no next step any more. */
  public static CancelResult cancelled(BookingRow booking, Money refund) {
    FlightInfo flight = FlightInfo.of(booking.flight());
    return new CancelResult(
        CancelStage.CANCELLED,
        booking.reference(),
        flight.flightNumber(),
        flight.departureTime(),
        booking.fareClass(),
        booking.refundable(),
        refund,
        null,
        null,
        booking.cancelledAt(),
        null);
  }
}
