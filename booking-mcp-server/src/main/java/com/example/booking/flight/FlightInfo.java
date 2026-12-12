package com.example.booking.flight;

import java.time.OffsetDateTime;

/** A flight as shown inside a booking. */
public record FlightInfo(
    String flightNumber,
    String origin,
    String destination,
    OffsetDateTime departureTime,
    OffsetDateTime arrivalTime,
    String status) {

  public static FlightInfo of(Flight flight) {
    return new FlightInfo(
        flight.flightNumber(),
        flight.origin(),
        flight.destination(),
        FlightService.localTime(flight.departureTime(), flight.originZone()),
        FlightService.localTime(flight.arrivalTime(), flight.destinationZone()),
        flight.status());
  }
}
