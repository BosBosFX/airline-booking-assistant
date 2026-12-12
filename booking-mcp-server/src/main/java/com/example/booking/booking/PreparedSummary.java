package com.example.booking.booking;

import com.example.booking.flight.FareClass;
import com.example.booking.flight.Money;
import java.time.OffsetDateTime;
import java.util.List;

/** What the user is asked to approve in step 1 of a booking. */
public record PreparedSummary(
    String flightNumber,
    String origin,
    String destination,
    OffsetDateTime departureTime,
    OffsetDateTime arrivalTime,
    FareClass fareClass,
    boolean refundable,
    List<PassengerName> passengers,
    Money pricePerPassenger,
    Money totalPrice) {}
