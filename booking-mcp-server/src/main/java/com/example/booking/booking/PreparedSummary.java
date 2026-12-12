package com.example.booking.booking;

import com.example.booking.flight.FareClass;
import com.example.booking.flight.Money;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * What the user is asked to approve in step 1 of a booking. The contact email is shown so the user
 * can catch an address the model made up (ADR 0003).
 */
public record PreparedSummary(
    String flightNumber,
    String origin,
    String destination,
    OffsetDateTime departureTime,
    OffsetDateTime arrivalTime,
    FareClass fareClass,
    boolean refundable,
    List<PassengerName> passengers,
    String contactEmail,
    Money pricePerPassenger,
    Money totalPrice) {}
