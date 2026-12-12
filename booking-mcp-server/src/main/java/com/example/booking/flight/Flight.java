package com.example.booking.flight;

import java.time.Instant;
import java.time.ZoneId;

/** A flight as stored: instants in UTC, plus the time zones needed to show local times. */
public record Flight(
    long id,
    String flightNumber,
    String origin,
    String destination,
    Instant departureTime,
    Instant arrivalTime,
    String status,
    int delayMinutes,
    ZoneId originZone,
    ZoneId destinationZone) {}
