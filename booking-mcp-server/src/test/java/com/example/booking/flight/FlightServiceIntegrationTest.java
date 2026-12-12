package com.example.booking.flight;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.booking.error.BookingException;
import com.example.booking.error.ErrorCode;
import com.example.booking.support.PostgresIntegrationTest;
import java.time.LocalTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** search_flights and get_flight_status against the seeded database. */
@SpringBootTest
class FlightServiceIntegrationTest extends PostgresIntegrationTest {

  private static final ZoneId AMSTERDAM = ZoneId.of("Europe/Amsterdam");

  @Autowired FlightService flightService;

  @Test
  void searchReturnsTheSeededFlightWithLocalTimesAndAllThreeFares() {
    FlightSearchResult result = flightService.search("ams", "lhr", day(1), 1);

    assertThat(result.flights()).hasSize(1);
    FlightOffer au101 = result.flights().get(0);
    assertThat(au101.flightNumber()).isEqualTo("AU101");
    assertThat(au101.departureTime().toLocalTime()).isEqualTo(LocalTime.of(8, 30));
    assertThat(au101.departureTime().getOffset())
        .isEqualTo(AMSTERDAM.getRules().getOffset(au101.departureTime().toInstant()));
    assertThat(au101.durationMinutes()).isEqualTo(75);
    assertThat(au101.fares())
        .extracting(FareOffer::fareClass)
        .containsExactly(FareClass.ECONOMY_SAVER, FareClass.ECONOMY_FLEX, FareClass.BUSINESS);
    assertThat(au101.fares().get(0).pricePerPassenger().amount()).isEqualByComparingTo("89.00");
  }

  @Test
  void searchMatchesTheDateInTheOriginsLocalTimeNotInUtc() {
    // 00:30 in Amsterdam is still the day before in UTC, so a UTC date comparison would miss it.
    jdbc.sql(
            """
            INSERT INTO flight (flight_number, origin, destination, departure_time, arrival_time)
            SELECT 'AU999', 'AMS', 'LHR',
                   ((CAST(:day AS date) + time '00:30') AT TIME ZONE 'Europe/Amsterdam'),
                   ((CAST(:day AS date) + time '00:30') AT TIME ZONE 'Europe/Amsterdam')
                     + interval '75 minutes'
            """)
        .param("day", seedDay.plusDays(20))
        .update();
    jdbc.sql(
            """
            INSERT INTO fare (flight_id, fare_class, price_amount, refundable, seats_total,
              seats_available)
            SELECT id, 'ECONOMY_SAVER', 50, false, 6, 6 FROM flight WHERE flight_number = 'AU999'
            """)
        .update();

    var onTheLocalDay = flightService.search("AMS", "LHR", day(20), 1);
    var onTheUtcDay = flightService.search("AMS", "LHR", day(19), 1);

    assertThat(onTheLocalDay.flights()).extracting(FlightOffer::flightNumber).contains("AU999");
    assertThat(onTheUtcDay.flights()).extracting(FlightOffer::flightNumber).doesNotContain("AU999");
  }

  @Test
  void searchExcludesTheCancelledFlightOfToday() {
    var result = flightService.search("AMS", "CDG", day(0), 1);

    assertThat(result.flights()).isEmpty();
  }

  @Test
  void searchShowsTodaysDelayedFlightBecauseItCanStillBeBooked() {
    var result = flightService.search("AMS", "LHR", day(0), 1);

    assertThat(result.flights())
        .singleElement()
        .satisfies(flight -> {
          assertThat(flight.flightNumber()).isEqualTo("AU101");
          assertThat(flight.status()).isEqualTo("DELAYED");
        });
  }

  @Test
  void searchLeavesOutAFareThatIsSoldOut() {
    var result = flightService.search("AMS", "LHR", day(2), 1);

    assertThat(result.flights().get(0).fares())
        .extracting(FareOffer::fareClass)
        .containsExactly(FareClass.ECONOMY_FLEX, FareClass.BUSINESS);
  }

  @Test
  void searchLeavesOutAFareWithFewerSeatsThanPassengers() {
    var forOne = flightService.search("AMS", "LHR", day(3), 1);
    var forTwo = flightService.search("AMS", "LHR", day(3), 2);

    assertThat(forOne.flights().get(0).fares())
        .extracting(FareOffer::fareClass)
        .contains(FareClass.BUSINESS);
    assertThat(forTwo.flights().get(0).fares())
        .extracting(FareOffer::fareClass)
        .containsExactly(FareClass.ECONOMY_SAVER, FareClass.ECONOMY_FLEX);
    assertThat(forTwo.flights().get(0).fares().get(0).totalPrice().amount())
        .isEqualByComparingTo("178.00");
  }

  @Test
  void searchOnADayWithoutFlightsReturnsAnEmptyList() {
    var result = flightService.search("AMS", "LHR", day(4), 1);

    assertThat(result.flights()).isEmpty();
  }

  @Test
  void searchForAnUnservedAirportIsRejectedWithTheServedCodes() {
    assertThatThrownBy(() -> flightService.search("AMS", "XXX", day(1), 1))
        .isInstanceOfSatisfying(
            BookingException.class,
            e -> {
              assertThat(e.code()).isEqualTo(ErrorCode.AIRPORT_NOT_SERVED);
              assertThat(e.getMessage()).contains("AMS", "LHR", "JFK");
            });
  }

  @Test
  void statusOfTodaysAu101ShowsTheDelayAndEstimatedTimes() {
    FlightStatus status = flightService.status("au101", day(0));

    assertThat(status.status()).isEqualTo("DELAYED");
    assertThat(status.delayMinutes()).isEqualTo(45);
    assertThat(status.estimatedDeparture().toLocalTime()).isEqualTo(LocalTime.of(9, 15));
    assertThat(status.scheduledDeparture().toLocalTime()).isEqualTo(LocalTime.of(8, 30));
  }

  @Test
  void statusOfTheCancelledFlightSaysCancelled() {
    assertThat(flightService.status("AU201", day(0)).status()).isEqualTo("CANCELLED");
  }

  @Test
  void statusOfAFlightOnTheWrongDateIsFlightNotFound() {
    assertThatThrownBy(() -> flightService.status("AU101", day(4)))
        .isInstanceOfSatisfying(
            BookingException.class,
            e -> assertThat(e.code()).isEqualTo(ErrorCode.FLIGHT_NOT_FOUND));
  }
}
