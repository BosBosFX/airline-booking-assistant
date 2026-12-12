package com.example.booking.booking;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * A single-use token. BOOK tokens carry a snapshot of the request (fare, passengers, email, price);
 * CANCEL tokens carry the booking and the refund quoted.
 */
public record ConfirmationToken(
    String token,
    ConfirmationAction action,
    Long fareId,
    Long bookingId,
    String contactEmail,
    List<PassengerName> passengers,
    Integer passengerCount,
    BigDecimal quotedAmount,
    String currency,
    Instant createdAt,
    Instant expiresAt,
    Instant usedAt) {}
