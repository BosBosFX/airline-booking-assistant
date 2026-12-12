package com.example.booking.flight;

import java.time.OffsetDateTime;

/** A flight as shown inside a booking. Built inside a transaction: it reads lazy airports. */
public record FlightInfo(
    String flightNumber,
    String origin,
    String destination,
    OffsetDateTime departureTime,
    OffsetDateTime arrivalTime,
    String status) {

  public static FlightInfo of(Flight flight) {
    Airport origin = flight.getOrigin();
    Airport destination = flight.getDestination();
    return new FlightInfo(
        flight.getFlightNumber(),
        origin.getCode(),
        destination.getCode(),
        FlightService.localTime(flight.getDepartureTime(), origin.getTimeZone()),
        FlightService.localTime(flight.getArrivalTime(), destination.getTimeZone()),
        flight.getStatus());
  }
}
