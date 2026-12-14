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

  private static final ZoneId DUBAI = ZoneId.of("Asia/Dubai");

  @Autowired FlightService flightService;

  @Test
  void searchReturnsTheSeededFlightWithLocalTimesAndAllThreeFares() {
    FlightSearchResult result = flightService.search("dxb", "lhr", day(1), 1);

    assertThat(result.flights()).hasSize(1);
    FlightOffer ox101 = result.flights().get(0);
    assertThat(ox101.flightNumber()).isEqualTo("OX101");
    assertThat(ox101.departureTime().toLocalTime()).isEqualTo(LocalTime.of(14, 30));
    assertThat(ox101.departureTime().getOffset())
        .isEqualTo(DUBAI.getRules().getOffset(ox101.departureTime().toInstant()));
    assertThat(ox101.durationMinutes()).isEqualTo(460);
    assertThat(ox101.fares())
        .extracting(FareOffer::fareClass)
        .containsExactly(FareClass.ECONOMY_SAVER, FareClass.ECONOMY_FLEX, FareClass.BUSINESS);
    assertThat(ox101.fares().get(0).pricePerPassenger().amount()).isEqualByComparingTo("2150.00");
  }

  @Test
  void searchMatchesTheDateInTheOriginsLocalTimeNotInUtc() {
    // 02:00 in Dubai is 22:00 UTC the day before, so a UTC date comparison would miss it.
    jdbc.sql(
            """
            INSERT INTO flight (flight_number, origin, destination, departure_time, arrival_time)
            SELECT 'OX999', 'DXB', 'LHR',
                   ((CAST(:day AS date) + time '02:00') AT TIME ZONE 'Asia/Dubai'),
                   ((CAST(:day AS date) + time '02:00') AT TIME ZONE 'Asia/Dubai')
                     + interval '460 minutes'
            """)
        .param("day", seedDay.plusDays(20))
        .update();
    jdbc.sql(
            """
            INSERT INTO fare (flight_id, fare_class, price_amount, refundable, seats_total,
              seats_available)
            SELECT id, 'ECONOMY_SAVER', 50, false, 6, 6 FROM flight WHERE flight_number = 'OX999'
            """)
        .update();

    var onTheLocalDay = flightService.search("DXB", "LHR", day(20), 1);
    var onTheUtcDay = flightService.search("DXB", "LHR", day(19), 1);

    assertThat(onTheLocalDay.flights()).extracting(FlightOffer::flightNumber).contains("OX999");
    assertThat(onTheUtcDay.flights()).extracting(FlightOffer::flightNumber).doesNotContain("OX999");
  }

  @Test
  void searchExcludesTheCancelledFlightOfToday() {
    var result = flightService.search("DXB", "CDG", day(0), 1);

    assertThat(result.flights()).isEmpty();
  }

  @Test
  void searchShowsTodaysDelayedFlightBecauseItCanStillBeBooked() {
    var result = flightService.search("DXB", "LHR", day(0), 1);

    assertThat(result.flights())
        .singleElement()
        .satisfies(flight -> {
          assertThat(flight.flightNumber()).isEqualTo("OX101");
          assertThat(flight.status()).isEqualTo("DELAYED");
        });
  }

  @Test
  void searchLeavesOutAFareThatIsSoldOut() {
    var result = flightService.search("DXB", "LHR", day(2), 1);

    assertThat(result.flights().get(0).fares())
        .extracting(FareOffer::fareClass)
        .containsExactly(FareClass.ECONOMY_FLEX, FareClass.BUSINESS);
  }

  @Test
  void searchLeavesOutAFareWithFewerSeatsThanPassengers() {
    var forOne = flightService.search("DXB", "LHR", day(3), 1);
    var forTwo = flightService.search("DXB", "LHR", day(3), 2);

    assertThat(forOne.flights().get(0).fares())
        .extracting(FareOffer::fareClass)
        .contains(FareClass.BUSINESS);
    assertThat(forTwo.flights().get(0).fares())
        .extracting(FareOffer::fareClass)
        .containsExactly(FareClass.ECONOMY_SAVER, FareClass.ECONOMY_FLEX);
    assertThat(forTwo.flights().get(0).fares().get(0).totalPrice().amount())
        .isEqualByComparingTo("4300.00");
  }

  @Test
  void searchOnADayWithoutFlightsReturnsAnEmptyList() {
    var result = flightService.search("DXB", "JFK", day(1), 1);

    assertThat(result.flights()).isEmpty();
  }

  @Test
  void searchBetweenTwoSpokeAirportsIsEmptyBecauseEveryFlightStartsOrEndsInDubai() {
    var result = flightService.search("LHR", "BOM", day(1), 1);

    assertThat(result.flights()).isEmpty();
  }

  @Test
  void searchForAnUnservedAirportIsRejectedWithTheServedCodes() {
    assertThatThrownBy(() -> flightService.search("DXB", "XXX", day(1), 1))
        .isInstanceOfSatisfying(
            BookingException.class,
            e -> {
              assertThat(e.code()).isEqualTo(ErrorCode.AIRPORT_NOT_SERVED);
              assertThat(e.getMessage()).contains("DXB", "LHR", "JFK");
            });
  }

  @Test
  void statusOfTodaysOx101ShowsTheDelayAndEstimatedTimes() {
    FlightStatus status = flightService.status("ox101", day(0));

    assertThat(status.status()).isEqualTo("DELAYED");
    assertThat(status.delayMinutes()).isEqualTo(45);
    assertThat(status.estimatedDeparture().toLocalTime()).isEqualTo(LocalTime.of(15, 15));
    assertThat(status.scheduledDeparture().toLocalTime()).isEqualTo(LocalTime.of(14, 30));
  }

  @Test
  void statusOfTheCancelledFlightSaysCancelled() {
    assertThat(flightService.status("OX111", day(0)).status()).isEqualTo("CANCELLED");
  }

  @Test
  void statusOfAFlightOnTheWrongDateIsFlightNotFound() {
    assertThatThrownBy(() -> flightService.status("OX501", day(1)))
        .isInstanceOfSatisfying(
            BookingException.class,
            e -> assertThat(e.code()).isEqualTo(ErrorCode.FLIGHT_NOT_FOUND));
  }
}
