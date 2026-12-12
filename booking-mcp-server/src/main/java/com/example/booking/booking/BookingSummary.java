package com.example.booking.booking;

import java.time.OffsetDateTime;

/** One line of list_bookings_by_email: no passenger details. */
public record BookingSummary(
    String reference,
    String status,
    String flightNumber,
    String origin,
    String destination,
    OffsetDateTime departureTime) {}
