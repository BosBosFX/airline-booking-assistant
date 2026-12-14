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
import org.springframework.transaction.annotation.Transactional;

/**
 * Flight search, flight status and the seat/cutoff rules that BookingService also relies on. It is
 * the only way into flight data for other features, because the repositories are package-private.
 * Read-only by default; the seat methods write, so they open a write transaction (or join the
 * caller's).
 */
@Service
@Transactional(readOnly = true)
public class FlightService {

  private static final int MAX_SEARCH_RESULTS = 10;

  private final AirportRepository airports;
  private final FlightRepository flights;
  private final FareRepository fares;
  private final BookingProperties properties;
  private final Clock clock;

  public FlightService(
      AirportRepository airports,
      FlightRepository flights,
      FareRepository fares,
      BookingProperties properties,
      Clock clock) {
    this.airports = airports;
    this.flights = flights;
    this.fares = fares;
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

    // findAll() also puts every Airport into the persistence context, so the lazy
    // flight.getOrigin() and getDestination() later need no extra query.
    Map<String, ZoneId> zones =
        airports.findAll().stream()
            .collect(Collectors.toMap(Airport::getCode, Airport::getTimeZone));
    requireServed(zones, from);
    requireServed(zones, to);
    // "Today" depends on where the flight leaves from.
    if (day.isBefore(LocalDate.now(clock.withZone(zones.get(from))))) {
      throw validation("date must not be in the past");
    }

    List<Flight> bookable =
        flights.findOnRouteDepartingOn(from, to, day).stream().filter(this::isBookable).toList();
    // Limit last: flights without a fare for this many passengers must not use up the 10 places.
    List<FlightOffer> offers =
        offersWithSeats(bookable, count).stream().limit(MAX_SEARCH_RESULTS).toList();
    return new FlightSearchResult(from, to, day, count, offers);
  }

  public FlightStatus status(String flightNumber, String date) {
    Flight flight = findFlight(Inputs.flightNumber(flightNumber), Inputs.date("date", date));
    Duration delay = Duration.ofMinutes(flight.getDelayMinutes());
    Instant estimatedDeparture = flight.getDepartureTime().plus(delay);
    Instant estimatedArrival = flight.getArrivalTime().plus(delay);
    ZoneId originZone = flight.getOrigin().getTimeZone();
    ZoneId destinationZone = flight.getDestination().getTimeZone();
    return new FlightStatus(
        flight.getFlightNumber(),
        flight.getOrigin().getCode(),
        flight.getDestination().getCode(),
        flight.getStatus(),
        flight.getDelayMinutes(),
        localTime(flight.getDepartureTime(), originZone),
        localTime(estimatedDeparture, originZone),
        localTime(flight.getArrivalTime(), destinationZone),
        localTime(estimatedArrival, destinationZone));
  }

  /** The flight with this number that departs on this date in the origin's local time. */
  public Flight findFlight(String flightNumber, LocalDate date) {
    return flights
        .findByNumberDepartingOn(flightNumber, date)
        .orElseThrow(() ->
            new BookingException(
                ErrorCode.FLIGHT_NOT_FOUND,
                "No flight "
                    + flightNumber
                    + " on "
                    + date
                    + ". Check the flight number and date."));
  }

  /** The fare reaches its flight, and the flight its airports, through lazy getters. */
  public Fare getFare(long fareId) {
    return fares.findById(fareId).orElseThrow(FlightService::internalMissing);
  }

  /**
   * @throws BookingException VALIDATION_ERROR if the flight does not sell this fare class
   */
  public Fare findFare(Flight flight, FareClass fareClass) {
    return fares
        .findByFlightAndFareClass(flight, fareClass)
        .orElseThrow(() ->
            validation(
                "fareClass " + fareClass + " is not sold on flight " + flight.getFlightNumber()));
  }

  /** Flights that are cancelled, departed or inside the cutoff cannot be booked. */
  public boolean isBookable(Flight flight) {
    boolean sellable =
        flight.getStatus().equals("SCHEDULED") || flight.getStatus().equals("DELAYED");
    return sellable && isBeyondCutoff(flight);
  }

  /** True if departure is later than now plus the cutoff (2 h by default). */
  public boolean isBeyondCutoff(Flight flight) {
    return flight
        .getDepartureTime()
        .isAfter(clock.instant().plus(properties.cutoffBeforeDeparture()));
  }

  /** Takes the seats or throws NOT_ENOUGH_SEATS; see FareRepository.decrementSeats. */
  @Transactional
  public void reserveSeats(long fareId, int count) {
    if (fares.decrementSeats(fareId, count) != 1) {
      throw new BookingException(
          ErrorCode.NOT_ENOUGH_SEATS,
          "There are not enough seats left in this fare class. Search again for other options.");
    }
  }

  @Transactional
  public void releaseSeats(long fareId, int count) {
    fares.incrementSeats(fareId, count);
  }

  /** Local time of one airport as an ISO offset date-time, e.g. 2026-12-20T08:30:00+01:00. */
  public static OffsetDateTime localTime(Instant instant, ZoneId zone) {
    return instant.atZone(zone).toOffsetDateTime();
  }

  private List<FlightOffer> offersWithSeats(List<Flight> candidates, int passengers) {
    if (candidates.isEmpty()) {
      return List.of();
    }
    List<Long> ids = candidates.stream().map(Flight::getId).toList();
    Map<Long, List<Fare>> faresByFlight =
        fares.findByFlightIdIn(ids).stream()
            .collect(Collectors.groupingBy(fare -> fare.getFlight().getId()));

    return candidates.stream()
        .map(flight ->
            toOffer(flight, faresByFlight.getOrDefault(flight.getId(), List.of()), passengers))
        .filter(offer -> !offer.fares().isEmpty())
        .toList();
  }

  private FlightOffer toOffer(Flight flight, List<Fare> flightFares, int passengers) {
    List<FareOffer> offers =
        flightFares.stream()
            .filter(fare -> fare.getSeatsAvailable() >= passengers)
            .sorted(Comparator.comparing(Fare::getFareClass))
            .map(fare -> {
              Money perPassenger = new Money(fare.getPrice(), fare.getCurrency());
              return new FareOffer(
                  fare.getFareClass(),
                  fare.isRefundable(),
                  fare.getSeatsAvailable(),
                  perPassenger,
                  perPassenger.times(passengers));
            })
            .toList();
    return new FlightOffer(
        flight.getFlightNumber(),
        localTime(flight.getDepartureTime(), flight.getOrigin().getTimeZone()),
        localTime(flight.getArrivalTime(), flight.getDestination().getTimeZone()),
        ChronoUnit.MINUTES.between(flight.getDepartureTime(), flight.getArrivalTime()),
        flight.getStatus(),
        offers);
  }

  private static void requireServed(Map<String, ZoneId> zones, String code) {
    if (!zones.containsKey(code)) {
      String served = zones.keySet().stream().sorted().collect(Collectors.joining(", "));
      throw new BookingException(
          ErrorCode.AIRPORT_NOT_SERVED,
          "Airport " + code + " is not served by Oases Airlines. Served airports: " + served + ".");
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
