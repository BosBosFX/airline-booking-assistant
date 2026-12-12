package com.example.booking.flight;

import java.time.OffsetDateTime;

public record FlightStatus(
    String flightNumber,
    String origin,
    String destination,
    String status,
    int delayMinutes,
    OffsetDateTime scheduledDeparture,
    OffsetDateTime estimatedDeparture,
    OffsetDateTime scheduledArrival,
    OffsetDateTime estimatedArrival) {}
