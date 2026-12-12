package com.example.booking.flight;

import java.time.OffsetDateTime;
import java.util.List;

/** Times carry the offset of the airport they refer to. */
public record FlightOffer(
    String flightNumber,
    OffsetDateTime departureTime,
    OffsetDateTime arrivalTime,
    long durationMinutes,
    String status,
    List<FareOffer> fares) {}
