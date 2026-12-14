package com.example.booking.flight;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.support.PostgresIntegrationTest;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Flight, fare and airport mappings and the two native "departs on this local date" queries,
 * against the real schema. The extra flights are inserted on fixed dates far from the seed, so the
 * results do not depend on the day the test runs, and the answers do not depend on the seed's
 * rolling dates. Reads happen in a new transaction because the associations are lazy.
 */
@SpringBootTest
class FlightMappingIntegrationTest extends PostgresIntegrationTest {

  @Autowired FlightRepository flights;
  @Autowired FareRepository fares;
  @Autowired AirportRepository airports;
  @Autowired TransactionTemplate transaction;

  @Test
  void aJfkEveningDepartureIsFoundOnItsNewYorkDateEvenThoughUtcIsAlreadyTheNextDay() {
    // 21:00 in New York is 02:00 UTC (winter, UTC-5) or 01:00 UTC (summer, UTC-4) the next day.
    insertFlight("OX903", "JFK", "DXB", "2030-01-15", "21:00");
    insertFlight("OX904", "JFK", "DXB", "2030-07-15", "21:00");

    for (var flight : List.of("OX903:2030-01-15", "OX904:2030-07-15")) {
      String number = flight.split(":")[0];
      LocalDate localDate = LocalDate.parse(flight.split(":")[1]);

      Instant departure =
          transaction.execute(status ->
              flights.findByNumberDepartingOn(number, localDate).orElseThrow().getDepartureTime());

      assertThat(departure.atZone(ZoneOffset.UTC).toLocalDate()).isEqualTo(localDate.plusDays(1));
      assertThat(flights.findByNumberDepartingOn(number, localDate)).isPresent();
      assertThat(flights.findByNumberDepartingOn(number, localDate.plusDays(1))).isEmpty();
      assertThat(flights.findByNumberDepartingOn(number, localDate.minusDays(1))).isEmpty();
      assertThat(
              flights.findOnRouteDepartingOn("JFK", "DXB", localDate).stream()
                  .map(Flight::getFlightNumber))
          .containsExactly(number);
      assertThat(flights.findOnRouteDepartingOn("JFK", "DXB", localDate.plusDays(1))).isEmpty();
    }
  }

  @Test
  void flightsJustBeforeAndJustAfterLocalMidnightFallOnDifferentDates() {
    // London in June is UTC+1, so 23:59 local is 22:59 UTC and 00:00 local is 23:00 UTC the
    // previous day. (Dubai has no daylight saving time, so a Dubai origin would not test this.)
    // Both queries must follow the local date, not the UTC date.
    insertFlight("OX905", "LHR", "DXB", "2030-06-09", "23:59");
    insertFlight("OX906", "LHR", "DXB", "2030-06-10", "00:00");

    assertThat(numbersOnRoute("LHR", "DXB", "2030-06-09")).containsExactly("OX905");
    assertThat(numbersOnRoute("LHR", "DXB", "2030-06-10")).containsExactly("OX906");
    assertThat(flights.findByNumberDepartingOn("OX905", LocalDate.parse("2030-06-09"))).isPresent();
    assertThat(flights.findByNumberDepartingOn("OX905", LocalDate.parse("2030-06-10"))).isEmpty();
    assertThat(flights.findByNumberDepartingOn("OX906", LocalDate.parse("2030-06-10"))).isPresent();
    assertThat(flights.findByNumberDepartingOn("OX906", LocalDate.parse("2030-06-09"))).isEmpty();
  }

  @Test
  void theRouteQueryReturnsTheDaysFlightsOrderedByDepartureAndOnlyOnThatRoute() {
    insertFlight("OX908", "LHR", "DXB", "2030-06-12", "18:00");
    insertFlight("OX907", "LHR", "DXB", "2030-06-12", "06:00");
    insertFlight("OX909", "LHR", "CDG", "2030-06-12", "12:00");

    assertThat(numbersOnRoute("LHR", "DXB", "2030-06-12")).containsExactly("OX907", "OX908");
  }

  @Test
  void theSeededJfkReturnFlightIsFoundOnItsLocalDate() {
    // OX502 leaves JFK at 22:45 New York time (03:45 UTC the next day), only on odd days after the
    // seed day: +21 exists, +20 does not.
    var found = flights.findByNumberDepartingOn("OX502", seedDay.plusDays(21));

    assertThat(found).isPresent();
    assertThat(flights.findByNumberDepartingOn("OX502", seedDay.plusDays(20))).isEmpty();
    assertThat(flights.findOnRouteDepartingOn("JFK", "DXB", seedDay.plusDays(21))).hasSize(1);
  }

  @Test
  void aFlightKeepsItsInstantsAirportsZonesAndStatusWhenReadBack() {
    insertFlight("OX903", "JFK", "DXB", "2030-01-15", "21:00");

    var read =
        transaction.execute(status -> {
          Flight flight =
              flights.findByNumberDepartingOn("OX903", LocalDate.parse("2030-01-15")).orElseThrow();
          return new Object[] {
            flight.getDepartureTime(),
            flight.getArrivalTime(),
            flight.getOrigin().getCode(),
            flight.getOrigin().getTimeZone(),
            flight.getDestination().getCode(),
            flight.getDestination().getTimeZone(),
            flight.getStatus(),
            flight.getDelayMinutes()
          };
        });

    // 21:00 EST on 2030-01-15 is 02:00 UTC on the 16th; the flight is 6 hours long.
    assertThat(read[0]).isEqualTo(Instant.parse("2030-01-16T02:00:00Z"));
    assertThat(read[1]).isEqualTo(Instant.parse("2030-01-16T08:00:00Z"));
    // char(3) columns: exactly three characters, no padding.
    assertThat(read[2]).isEqualTo("JFK");
    assertThat(read[3]).isEqualTo(ZoneId.of("America/New_York"));
    assertThat(read[4]).isEqualTo("DXB");
    assertThat(read[5]).isEqualTo(ZoneId.of("Asia/Dubai"));
    assertThat(read[6]).isEqualTo("SCHEDULED");
    assertThat(read[7]).isEqualTo(0);
  }

  @Test
  void aSeededFareKeepsItsPriceCurrencyRefundFlagClassAndSeats() {
    var read =
        transaction.execute(status -> {
          Flight flight =
              flights.findByNumberDepartingOn("OX102", seedDay.plusDays(6)).orElseThrow();
          Fare fare = fares.findByFlightAndFareClass(flight, FareClass.ECONOMY_FLEX).orElseThrow();
          return new Object[] {
            fare.getFareClass(),
            fare.getPrice(),
            fare.getCurrency(),
            fare.isRefundable(),
            fare.getSeatsAvailable(),
            fare.getFlight().getFlightNumber()
          };
        });

    assertThat(read[0]).isEqualTo(FareClass.ECONOMY_FLEX);
    assertThat((BigDecimal) read[1]).isEqualByComparingTo("3550.00");
    assertThat(read[2]).isEqualTo("AED");
    assertThat(read[3]).isEqualTo(true);
    assertThat(read[4]).isEqualTo(7); // 8 seats, one taken by the seeded booking P9X3LM
    assertThat(read[5]).isEqualTo("OX102");
  }

  @Test
  void airportsAreLoadedByTheirThreeLetterCodeWithTheirZone() {
    var jfk = airports.findById("JFK").orElseThrow();

    assertThat(jfk.getCode()).isEqualTo("JFK");
    assertThat(jfk.getTimeZone()).isEqualTo(ZoneId.of("America/New_York"));
    assertThat(airports.findAll()).hasSize(13);
  }

  @Test
  void theRepositoriesStayPackagePrivateSoOtherFeaturesMustGoThroughFlightService() {
    for (Class<?> repository :
        List.of(FlightRepository.class, FareRepository.class, AirportRepository.class)) {
      assertThat(Modifier.isPublic(repository.getModifiers()))
          .as(repository.getSimpleName() + " is public")
          .isFalse();
    }
  }

  private List<String> numbersOnRoute(String origin, String destination, String date) {
    return transaction.execute(status ->
        flights.findOnRouteDepartingOn(origin, destination, LocalDate.parse(date)).stream()
            .map(Flight::getFlightNumber)
            .toList());
  }

  /** Departs at the given local time on the given local date at the origin; flies for 6 hours. */
  private void insertFlight(
      String number, String origin, String destination, String localDate, String localTime) {
    jdbc.sql(
            """
            INSERT INTO flight (flight_number, origin, destination, departure_time, arrival_time)
            SELECT :number, :origin, :destination, dep.t, dep.t + interval '6 hours'
            FROM (SELECT (CAST(:date AS date) + CAST(:time AS time))
                         AT TIME ZONE (SELECT time_zone FROM airport WHERE code = :origin) AS t) dep
            """)
        .param("number", number)
        .param("origin", origin)
        .param("destination", destination)
        .param("date", localDate)
        .param("time", localTime)
        .update();
    jdbc.sql(
            """
            INSERT INTO fare (flight_id, fare_class, price_amount, refundable, seats_total,
              seats_available)
            SELECT id, 'ECONOMY_SAVER', 50, false, 6, 6 FROM flight WHERE flight_number = :number
            """)
        .param("number", number)
        .update();
  }
}
