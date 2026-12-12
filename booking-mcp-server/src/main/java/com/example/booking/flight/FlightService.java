package com.example.booking.flight;

import com.example.booking.config.BookingProperties;
import com.example.booking.error.BookingException;
import com.example.booking.error.ErrorCode;
import com.example.booking.validation.Inputs;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

/** Flight search, flight status and the seat/cutoff rules that BookingService also relies on. */
@Service
public class FlightService {

  private static final int MAX_SEARCH_RESULTS = 10;

  private final FlightRepository flights;
  private final BookingProperties properties;
  private final Clock clock;

  public FlightService(FlightRepository flights, BookingProperties properties, Clock clock) {
    this.flights = flights;
    this.properties = properties;
    this.clock = clock;
  }

  public FlightSearchResult search(
      String origin, String destination, String date, Integer passengers) {
    String from = Inputs.airportCode("origin", origin);
    String to = Inputs.airportCode("destination", destination);
    LocalDate day = Inputs.date("date", date);
    int count = passengers == null ? 1 : passengers;
    if (count < 1 || count > Inputs.MAX_PASSENGERS) {
      throw validation("passengers must be between 1 and " + Inputs.MAX_PASSENGERS);
    }
    if (from.equals(to)) {
      throw validation("origin and destination must be different airports");
    }

    Map<String, ZoneId> zones =
        flights.findAirports().stream().collect(Collectors.toMap(Airport::code, Airport::timeZone));
    requireServed(zones, from);
    requireServed(zones, to);
    // "Today" depends on where the flight leaves from.
    if (day.isBefore(LocalDate.now(clock.withZone(zones.get(from))))) {
      throw validation("date must not be in the past");
    }

    List<Flight> bookable =
        flights.findFlights(from, to, day).stream().filter(this::isBookable).toList();
    // Limit last: flights without a fare for this many passengers must not use up the 10 places.
    List<FlightOffer> offers =
        offersWithSeats(bookable, count).stream().limit(MAX_SEARCH_RESULTS).toList();
    return new FlightSearchResult(from, to, day, count, offers);
  }

  public FlightStatus status(String flightNumber, String date) {
    Flight flight = findFlight(Inputs.flightNumber(flightNumber), Inputs.date("date", date));
    Duration delay = Duration.ofMinutes(flight.delayMinutes());
    Instant estimatedDeparture = flight.departureTime().plus(delay);
    Instant estimatedArrival = flight.arrivalTime().plus(delay);
    return new FlightStatus(
        flight.flightNumber(),
        flight.origin(),
        flight.destination(),
        flight.status(),
        flight.delayMinutes(),
        localTime(flight.departureTime(), flight.originZone()),
        localTime(estimatedDeparture, flight.originZone()),
        localTime(flight.arrivalTime(), flight.destinationZone()),
        localTime(estimatedArrival, flight.destinationZone()));
  }

  /** The flight with this number that departs on this date in the origin's local time. */
  public Flight findFlight(String flightNumber, LocalDate date) {
    return flights
        .findFlight(flightNumber, date)
        .orElseThrow(() ->
            new BookingException(
                ErrorCode.FLIGHT_NOT_FOUND,
                "No flight "
                    + flightNumber
                    + " on "
                    + date
                    + ". Check the flight number and date."));
  }

  public Flight getFlight(long flightId) {
    return flights.findFlightById(flightId).orElseThrow(FlightService::internalMissing);
  }

  public Fare getFare(long fareId) {
    return flights.findFareById(fareId).orElseThrow(FlightService::internalMissing);
  }

  /**
   * @throws BookingException VALIDATION_ERROR if the flight does not sell this fare class
   */
  public Fare findFare(Flight flight, FareClass fareClass) {
    return flights
        .findFare(flight.id(), fareClass)
        .orElseThrow(() ->
            validation(
                "fareClass " + fareClass + " is not sold on flight " + flight.flightNumber()));
  }

  /** Flights that are cancelled, departed or inside the cutoff cannot be booked. */
  public boolean isBookable(Flight flight) {
    boolean sellable = flight.status().equals("SCHEDULED") || flight.status().equals("DELAYED");
    return sellable && isBeyondCutoff(flight);
  }

  /** True if departure is later than now plus the cutoff (2 h by default). */
  public boolean isBeyondCutoff(Flight flight) {
    return flight.departureTime().isAfter(clock.instant().plus(properties.cutoffBeforeDeparture()));
  }

  /** Takes the seats or throws NOT_ENOUGH_SEATS; see FlightRepository.decrementSeats. */
  public void reserveSeats(long fareId, int count) {
    if (!flights.decrementSeats(fareId, count)) {
      throw new BookingException(
          ErrorCode.NOT_ENOUGH_SEATS,
          "There are not enough seats left in this fare class. Search again for other options.");
    }
  }

  public void releaseSeats(long fareId, int count) {
    flights.incrementSeats(fareId, count);
  }

  /** Local time of one airport as an ISO offset date-time, e.g. 2026-12-20T08:30:00+01:00. */
  public static OffsetDateTime localTime(Instant instant, ZoneId zone) {
    return instant.atZone(zone).toOffsetDateTime();
  }

  private List<FlightOffer> offersWithSeats(List<Flight> candidates, int passengers) {
    if (candidates.isEmpty()) {
      return List.of();
    }
    List<Long> ids = candidates.stream().map(Flight::id).toList();
    Map<Long, List<Fare>> faresByFlight =
        flights.findFares(ids).stream().collect(Collectors.groupingBy(Fare::flightId));

    return candidates.stream()
        .map(flight ->
            toOffer(flight, faresByFlight.getOrDefault(flight.id(), List.of()), passengers))
        .filter(offer -> !offer.fares().isEmpty())
        .toList();
  }

  private FlightOffer toOffer(Flight flight, List<Fare> fares, int passengers) {
    List<FareOffer> offers =
        fares.stream()
            .filter(fare -> fare.seatsAvailable() >= passengers)
            .sorted(Comparator.comparing(Fare::fareClass))
            .map(fare -> {
              Money perPassenger = new Money(fare.price(), fare.currency());
              return new FareOffer(
                  fare.fareClass(),
                  fare.refundable(),
                  fare.seatsAvailable(),
                  perPassenger,
                  perPassenger.times(passengers));
            })
            .toList();
    return new FlightOffer(
        flight.flightNumber(),
        localTime(flight.departureTime(), flight.originZone()),
        localTime(flight.arrivalTime(), flight.destinationZone()),
        ChronoUnit.MINUTES.between(flight.departureTime(), flight.arrivalTime()),
        flight.status(),
        offers);
  }

  private static void requireServed(Map<String, ZoneId> zones, String code) {
    if (!zones.containsKey(code)) {
      String served = zones.keySet().stream().sorted().collect(Collectors.joining(", "));
      throw new BookingException(
          ErrorCode.AIRPORT_NOT_SERVED,
          "Airport " + code + " is not served by Aurora Air. Served airports: " + served + ".");
    }
  }

  private static BookingException validation(String message) {
    return new BookingException(ErrorCode.VALIDATION_ERROR, message);
  }

  /** A row we hold a foreign key to has vanished: a bug, not the caller's mistake. */
  private static IllegalStateException internalMissing() {
    return new IllegalStateException("Referenced flight or fare row is missing");
  }
}
