package com.example.booking.flight;

import static com.example.booking.TestData.CLOCK;
import static com.example.booking.TestData.DEPARTURE;
import static com.example.booking.TestData.DXB;
import static com.example.booking.TestData.LHR;
import static com.example.booking.TestData.NOW;
import static com.example.booking.TestData.PROPERTIES;
import static com.example.booking.TestData.fare;
import static com.example.booking.TestData.flight;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.booking.error.BookingException;
import com.example.booking.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class FlightServiceTest {

  private static final LocalDate DAY = LocalDate.of(2026, 12, 20);

  @Mock AirportRepository airports;
  @Mock FlightRepository flights;
  @Mock FareRepository fares;

  FlightService service;

  @BeforeEach
  void setUp() {
    service = new FlightService(airports, flights, fares, PROPERTIES, CLOCK);
  }

  private void airportsServed() {
    when(airports.findAll())
        .thenReturn(List.of(DXB, LHR, new Airport("CDG", ZoneId.of("Europe/Paris"))));
  }

  private void flightsOnRoute(Flight... found) {
    when(flights.findOnRouteDepartingOn("DXB", "LHR", DAY)).thenReturn(List.of(found));
  }

  // --- search ---

  @Test
  void searchShowsPricesPerPassengerAndInTotalWithTimesInAirportLocalOffsets() {
    airportsServed();
    flightsOnRoute(flight());
    when(fares.findByFlightIdIn(List.of(1L)))
        .thenReturn(List.of(fare(FareClass.ECONOMY_SAVER, "2150.00", 6)));

    FlightSearchResult result = service.search("dxb", "lhr", "2026-12-20", 2);

    assertThat(result.origin()).isEqualTo("DXB");
    assertThat(result.passengers()).isEqualTo(2);
    FlightOffer offer = result.flights().get(0);
    assertThat(offer.departureTime().toString()).isEqualTo("2026-12-20T14:30+04:00");
    assertThat(offer.arrivalTime().toString()).isEqualTo("2026-12-20T18:10Z");
    assertThat(offer.durationMinutes()).isEqualTo(460);
    FareOffer fareOffer = offer.fares().get(0);
    assertThat(fareOffer.pricePerPassenger().amount()).isEqualByComparingTo("2150.00");
    assertThat(fareOffer.totalPrice().amount()).isEqualByComparingTo("4300.00");
  }

  @Test
  void searchOmitsFareClassesWithFewerSeatsThanPassengers() {
    airportsServed();
    flightsOnRoute(flight());
    when(fares.findByFlightIdIn(List.of(1L)))
        .thenReturn(
            List.of(
                fare(FareClass.BUSINESS, "10950.00", 1),
                fare(FareClass.ECONOMY_SAVER, "2150.00", 6)));

    FlightSearchResult result = service.search("DXB", "LHR", "2026-12-20", 2);

    assertThat(result.flights().get(0).fares())
        .extracting(FareOffer::fareClass)
        .containsExactly(FareClass.ECONOMY_SAVER);
  }

  @Test
  void searchListsFaresFromCheapestClassToMostExpensive() {
    airportsServed();
    flightsOnRoute(flight());
    when(fares.findByFlightIdIn(List.of(1L)))
        .thenReturn(
            List.of(
                fare(FareClass.BUSINESS, "10950.00", 4),
                fare(FareClass.ECONOMY_SAVER, "2150.00", 6),
                fare(FareClass.ECONOMY_FLEX, "3550.00", 8)));

    FlightSearchResult result = service.search("DXB", "LHR", "2026-12-20", null);

    assertThat(result.flights().get(0).fares())
        .extracting(FareOffer::fareClass)
        .containsExactly(FareClass.ECONOMY_SAVER, FareClass.ECONOMY_FLEX, FareClass.BUSINESS);
  }

  @Test
  void searchDefaultsToOnePassenger() {
    airportsServed();
    flightsOnRoute();

    assertThat(service.search("DXB", "LHR", "2026-12-20", null).passengers()).isEqualTo(1);
  }

  @Test
  void searchLeavesOutFlightsWithNoFareForAllPassengers() {
    airportsServed();
    flightsOnRoute(flight());
    when(fares.findByFlightIdIn(List.of(1L)))
        .thenReturn(List.of(fare(FareClass.ECONOMY_SAVER, "2150.00", 0)));

    assertThat(service.search("DXB", "LHR", "2026-12-20", 1).flights()).isEmpty();
  }

  @Test
  void searchLeavesOutCancelledFlightsAndFlightsInsideTheCutoff() {
    airportsServed();
    Instant insideCutoff = NOW.plus(Duration.ofHours(2));
    Flight cancelled = flight(DEPARTURE, "CANCELLED");
    flightsOnRoute(cancelled, flight(insideCutoff, "SCHEDULED"));

    assertThat(service.search("DXB", "LHR", "2026-12-20", 1).flights()).isEmpty();
  }

  @Test
  void searchKeepsDelayedFlights() {
    airportsServed();
    flightsOnRoute(flight(DEPARTURE, "DELAYED"));
    when(fares.findByFlightIdIn(List.of(1L)))
        .thenReturn(List.of(fare(FareClass.ECONOMY_FLEX, "3550.00", 8)));

    assertThat(service.search("DXB", "LHR", "2026-12-20", 1).flights())
        .extracting(FlightOffer::status)
        .containsExactly("DELAYED");
  }

  @Test
  void searchReturnsAtMostTenFlights() {
    airportsServed();
    List<Flight> many = new ArrayList<>();
    for (int i = 1; i <= 12; i++) {
      many.add(flight(i, "OX" + i, DEPARTURE, "SCHEDULED", 0));
    }
    when(flights.findOnRouteDepartingOn("DXB", "LHR", DAY)).thenReturn(many);
    when(fares.findByFlightIdIn(any()))
        .thenAnswer(call -> {
          List<Long> ids = call.getArgument(0);
          return ids.stream().map(id -> saverOn(many.get(id.intValue() - 1), 5)).toList();
        });

    assertThat(service.search("DXB", "LHR", "2026-12-20", 1).flights()).hasSize(10);
  }

  @Test
  void flightsWithoutSeatsDoNotUseUpTheTenPlacesOfTheLimit() {
    airportsServed();
    List<Flight> twelve = new ArrayList<>();
    for (int i = 1; i <= 12; i++) {
      twelve.add(flight(i, "OX" + i, DEPARTURE, "SCHEDULED", 0));
    }
    when(flights.findOnRouteDepartingOn("DXB", "LHR", DAY)).thenReturn(twelve);
    // The first 3 flights are sold out, the other 9 have seats.
    when(fares.findByFlightIdIn(any()))
        .thenAnswer(call -> {
          List<Long> ids = call.getArgument(0);
          return ids.stream()
              .map(id -> saverOn(twelve.get(id.intValue() - 1), id <= 3 ? 0 : 5))
              .toList();
        });

    assertThat(service.search("DXB", "LHR", "2026-12-20", 1).flights()).hasSize(9);
  }

  @Test
  void searchWithUnknownAirportListsTheServedOnes() {
    airportsServed();

    assertThatThrownBy(() -> service.search("DXB", "XYZ", "2026-12-20", 1))
        .isInstanceOfSatisfying(
            BookingException.class,
            e -> {
              assertThat(e.code()).isEqualTo(ErrorCode.AIRPORT_NOT_SERVED);
              assertThat(e.getMessage()).contains("XYZ", "Oases Airlines", "CDG, DXB, LHR");
            });
  }

  @Test
  void searchRejectsSameOriginAndDestination() {
    assertValidationError(() -> service.search("DXB", "dxb", "2026-12-20", 1), "different");
  }

  @Test
  void searchRejectsMalformedAirportCodesAndDates() {
    assertValidationError(() -> service.search("DXBX", "LHR", "2026-12-20", 1), "origin");
    assertValidationError(() -> service.search("DXB", "L1R", "2026-12-20", 1), "destination");
    assertValidationError(() -> service.search("DXB", "LHR", "20-12-2026", 1), "date");
    assertValidationError(() -> service.search("DXB", "LHR", null, 1), "date");
  }

  @Test
  void searchRejectsPassengerCountsOutsideOneToMax() {
    assertValidationError(() -> service.search("DXB", "LHR", "2026-12-20", 0), "passengers");
    assertValidationError(() -> service.search("DXB", "LHR", "2026-12-20", 7), "passengers");
  }

  @Test
  void searchRejectsAPastDateButAcceptsTodayInTheOriginsLocalTime() {
    airportsServed();
    // 23:30 UTC on 12 Dec is already 13 Dec in Dubai.
    Clock lateEvening = Clock.fixed(Instant.parse("2026-12-12T23:30:00Z"), ZoneOffset.UTC);
    FlightService late = new FlightService(airports, flights, fares, PROPERTIES, lateEvening);
    when(flights.findOnRouteDepartingOn("DXB", "LHR", LocalDate.of(2026, 12, 13)))
        .thenReturn(List.of());

    assertValidationError(() -> late.search("DXB", "LHR", "2026-12-12", 1), "past");
    assertThat(late.search("DXB", "LHR", "2026-12-13", 1).flights()).isEmpty();
  }

  // --- status ---

  @Test
  void statusAddsTheDelayToEstimatedTimes() {
    Flight delayed = flight(1L, "OX101", DEPARTURE, "DELAYED", 45);
    when(flights.findByNumberDepartingOn("OX101", DAY)).thenReturn(Optional.of(delayed));

    FlightStatus status = service.status("ox101", "2026-12-20");

    assertThat(status.status()).isEqualTo("DELAYED");
    assertThat(status.delayMinutes()).isEqualTo(45);
    assertThat(status.scheduledDeparture().toString()).isEqualTo("2026-12-20T14:30+04:00");
    assertThat(status.estimatedDeparture().toString()).isEqualTo("2026-12-20T15:15+04:00");
    assertThat(status.scheduledArrival().toString()).isEqualTo("2026-12-20T18:10Z");
    assertThat(status.estimatedArrival().toString()).isEqualTo("2026-12-20T18:55Z");
  }

  @Test
  void statusOfAnUnknownFlightIsFlightNotFound() {
    when(flights.findByNumberDepartingOn("OX999", DAY)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.status("OX999", "2026-12-20"))
        .isInstanceOfSatisfying(
            BookingException.class,
            e -> assertThat(e.code()).isEqualTo(ErrorCode.FLIGHT_NOT_FOUND));
  }

  @Test
  void statusRejectsMalformedFlightNumbers() {
    assertValidationError(() -> service.status("XX101", "2026-12-20"), "flightNumber");
    assertValidationError(() -> service.status("AU101", "2026-12-20"), "OX101");
    assertValidationError(() -> service.status("OX", "2026-12-20"), "flightNumber");
  }

  // --- bookable, cutoff, seats ---

  @Test
  void flightLeavingJustAfterTheCutoffIsBookable() {
    assertThat(
            service.isBookable(flight(NOW.plus(Duration.ofHours(2)).plusSeconds(1), "SCHEDULED")))
        .isTrue();
  }

  @Test
  void flightLeavingExactlyAtTheCutoffIsNotBookable() {
    assertThat(service.isBookable(flight(NOW.plus(Duration.ofHours(2)), "SCHEDULED"))).isFalse();
  }

  @Test
  void cancelledDepartedAndArrivedFlightsAreNotBookable() {
    assertThat(service.isBookable(flight(DEPARTURE, "CANCELLED"))).isFalse();
    assertThat(service.isBookable(flight(DEPARTURE, "DEPARTED"))).isFalse();
    assertThat(service.isBookable(flight(DEPARTURE, "ARRIVED"))).isFalse();
  }

  @Test
  void reservingMoreSeatsThanLeftIsNotEnoughSeats() {
    when(fares.decrementSeats(10L, 3)).thenReturn(0);

    assertThatThrownBy(() -> service.reserveSeats(10L, 3))
        .isInstanceOfSatisfying(
            BookingException.class,
            e -> assertThat(e.code()).isEqualTo(ErrorCode.NOT_ENOUGH_SEATS));
  }

  @Test
  void reservingSeatsThatAreLeftSucceeds() {
    when(fares.decrementSeats(10L, 2)).thenReturn(1);

    service.reserveSeats(10L, 2);
  }

  @Test
  void releasingSeatsAddsThemBackToTheFare() {
    service.releaseSeats(10L, 2);

    verify(fares).incrementSeats(10L, 2);
  }

  // --- fares and flights as other features use them ---

  @Test
  void findFareLooksUpTheFareOfThatFlightAndClass() {
    Flight flight = flight();
    Fare business = fare(flight, FareClass.BUSINESS, "10950.00", 4);
    when(fares.findByFlightAndFareClass(flight, FareClass.BUSINESS))
        .thenReturn(Optional.of(business));

    assertThat(service.findFare(flight, FareClass.BUSINESS)).isSameAs(business);
  }

  @Test
  void findFareForAClassTheFlightDoesNotSellIsAValidationError() {
    Flight flight = flight();
    when(fares.findByFlightAndFareClass(flight, FareClass.BUSINESS)).thenReturn(Optional.empty());

    assertValidationError(() -> service.findFare(flight, FareClass.BUSINESS), "BUSINESS");
  }

  @Test
  void findFlightOfAnUnknownNumberAndDateIsFlightNotFound() {
    when(flights.findByNumberDepartingOn("OX999", DAY)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.findFlight("OX999", DAY))
        .isInstanceOfSatisfying(
            BookingException.class,
            e -> assertThat(e.code()).isEqualTo(ErrorCode.FLIGHT_NOT_FOUND));
  }

  @Test
  void aFlightIsBeyondTheCutoffOnlyWhenItLeavesLaterThanNowPlusTheCutoff() {
    assertThat(
            service.isBeyondCutoff(
                flight(NOW.plus(Duration.ofHours(2)).plusSeconds(1), "SCHEDULED")))
        .isTrue();
    assertThat(service.isBeyondCutoff(flight(NOW.plus(Duration.ofHours(2)), "SCHEDULED")))
        .isFalse();
    // The cutoff applies to a booking even when the flight is already cancelled.
    assertThat(service.isBeyondCutoff(flight(DEPARTURE, "CANCELLED"))).isTrue();
  }

  private static Fare saverOn(Flight flight, int seats) {
    return fare(flight, FareClass.ECONOMY_SAVER, "10.00", seats);
  }

  private static void assertValidationError(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String fieldInMessage) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(
            BookingException.class,
            e -> {
              assertThat(e.code()).isEqualTo(ErrorCode.VALIDATION_ERROR);
              assertThat(e.getMessage()).contains(fieldInMessage);
            });
  }
}
