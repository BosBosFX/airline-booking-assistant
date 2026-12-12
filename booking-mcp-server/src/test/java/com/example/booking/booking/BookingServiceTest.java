package com.example.booking.booking;

import static com.example.booking.TestData.CLOCK;
import static com.example.booking.TestData.DEPARTURE;
import static com.example.booking.TestData.NOW;
import static com.example.booking.TestData.PROPERTIES;
import static com.example.booking.TestData.booking;
import static com.example.booking.TestData.fare;
import static com.example.booking.TestData.flight;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.booking.error.BookingException;
import com.example.booking.error.ErrorCode;
import com.example.booking.flight.Fare;
import com.example.booking.flight.FareClass;
import com.example.booking.flight.Flight;
import com.example.booking.flight.FlightRepository;
import com.example.booking.flight.FlightService;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * Rules of BookingService with a fixed clock. The repositories are mocks, so what the SQL does (for
 * example the token expiry comparison or the conditional seat UPDATE) is covered by the integration
 * tests; here we check that the service asks the right questions and reacts correctly.
 */
@ExtendWith(MockitoExtension.class)
class BookingServiceTest {

  private static final LocalDate DAY = LocalDate.of(2026, 12, 20);
  private static final String TOKEN = "q3J9xW0b5mVfT1cK8rYpLzA2sDhE7uNiG4oQ6tXwB1M";
  private static final List<PassengerName> JANE = List.of(new PassengerName("Jane", "Doe"));

  @Mock BookingRepository bookings;
  @Mock ConfirmationTokenRepository tokens;
  @Mock FlightRepository flights;
  @Mock TokenGenerator generator;

  BookingService service;

  @BeforeEach
  void setUp() {
    FlightService flightService = new FlightService(flights, PROPERTIES, CLOCK);
    service = new BookingService(bookings, tokens, flightService, generator, PROPERTIES, CLOCK);
  }

  private static void assertCode(ThrowingCallable call, ErrorCode code) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(BookingException.class, e -> assertThat(e.code()).isEqualTo(code));
  }

  private static ConfirmationToken bookToken(Instant usedAt, Long bookingId) {
    return new ConfirmationToken(
        TOKEN,
        ConfirmationAction.BOOK,
        10L,
        bookingId,
        "jane.doe@example.com",
        JANE,
        1,
        new BigDecimal("89.00"),
        "EUR",
        NOW.minus(Duration.ofMinutes(5)),
        NOW.plus(Duration.ofMinutes(5)),
        usedAt);
  }

  private static ConfirmationToken cancelToken(Instant usedAt, long bookingId, String refund) {
    return new ConfirmationToken(
        TOKEN,
        ConfirmationAction.CANCEL,
        null,
        bookingId,
        null,
        null,
        null,
        new BigDecimal(refund),
        "EUR",
        NOW.minus(Duration.ofMinutes(5)),
        NOW.plus(Duration.ofMinutes(5)),
        usedAt);
  }

  @Nested
  class Prepare {

    private void flightWithSaver(Flight flight, int saverSeats) {
      when(flights.findFlight("AU101", DAY)).thenReturn(Optional.of(flight));
      when(flights.findFare(flight.id(), FareClass.ECONOMY_SAVER))
          .thenReturn(Optional.of(fare(FareClass.ECONOMY_SAVER, "89.00", saverSeats)));
    }

    private PreparedBooking prepare(int passengerCount) {
      List<PassengerName> names =
          java.util.stream.IntStream.range(0, passengerCount)
              .mapToObj(i -> new PassengerName("Jane", "Doe"))
              .toList();
      return service.prepareBooking(
          "au101", "2026-12-20", FareClass.ECONOMY_SAVER, names, "Jane.Doe@Example.com");
    }

    @Test
    void returnsSummaryAndATokenThatExpiresAfterTheConfiguredTtl() {
      flightWithSaver(flight(), 6);
      when(generator.newToken()).thenReturn(TOKEN);

      PreparedBooking prepared = prepare(2);

      assertThat(prepared.confirmationToken()).isEqualTo(TOKEN);
      assertThat(prepared.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
      assertThat(prepared.summary().flightNumber()).isEqualTo("AU101");
      assertThat(prepared.summary().departureTime().toString()).isEqualTo("2026-12-20T08:30+01:00");
      assertThat(prepared.summary().pricePerPassenger().amount()).isEqualByComparingTo("89.00");
      assertThat(prepared.summary().totalPrice().amount()).isEqualByComparingTo("178.00");
      assertThat(prepared.nextStep()).contains("confirm_booking");
    }

    @Test
    void storesATokenBoundToTheBookActionTheFareAndTheQuotedTotal() {
      flightWithSaver(flight(), 6);
      when(generator.newToken()).thenReturn(TOKEN);

      prepare(2);

      ArgumentCaptor<ConfirmationToken> stored = ArgumentCaptor.forClass(ConfirmationToken.class);
      verify(tokens).insert(stored.capture());
      ConfirmationToken token = stored.getValue();
      assertThat(token.action()).isEqualTo(ConfirmationAction.BOOK);
      assertThat(token.fareId()).isEqualTo(10L);
      assertThat(token.passengerCount()).isEqualTo(2);
      assertThat(token.quotedAmount()).isEqualByComparingTo("178.00");
      assertThat(token.contactEmail()).isEqualTo("jane.doe@example.com");
      assertThat(token.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
      assertThat(token.usedAt()).isNull();
    }

    @Test
    void doesNotTakeAnySeats() {
      flightWithSaver(flight(), 6);
      when(generator.newToken()).thenReturn(TOKEN);

      prepare(1);

      verify(flights, never()).decrementSeats(anyLong(), anyInt());
      verify(bookings, never()).insert(any(), anyLong(), any(), anyInt(), any(), any(), any());
    }

    @Test
    void unknownFlightIsFlightNotFound() {
      when(flights.findFlight("AU101", DAY)).thenReturn(Optional.empty());

      assertCode(() -> prepare(1), ErrorCode.FLIGHT_NOT_FOUND);
    }

    @Test
    void cancelledFlightIsNotBookable() {
      when(flights.findFlight("AU101", DAY))
          .thenReturn(Optional.of(flight(DEPARTURE, "CANCELLED")));

      assertCode(() -> prepare(1), ErrorCode.FLIGHT_NOT_BOOKABLE);
    }

    @Test
    void flightInsideTheTwoHourCutoffIsNotBookable() {
      Flight soon = flight(NOW.plus(Duration.ofHours(1)), "SCHEDULED");
      when(flights.findFlight("AU101", DAY)).thenReturn(Optional.of(soon));

      assertCode(() -> prepare(1), ErrorCode.FLIGHT_NOT_BOOKABLE);
    }

    @Test
    void morePassengersThanSeatsIsNotEnoughSeats() {
      flightWithSaver(flight(), 1);

      assertCode(() -> prepare(2), ErrorCode.NOT_ENOUGH_SEATS);
      verify(tokens, never()).insert(any());
    }

    @Test
    void fareClassTheFlightDoesNotSellIsAValidationError() {
      Flight flight = flight();
      when(flights.findFlight("AU101", DAY)).thenReturn(Optional.of(flight));
      when(flights.findFare(flight.id(), FareClass.ECONOMY_SAVER)).thenReturn(Optional.empty());

      assertCode(() -> prepare(1), ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void noPassengersIsAValidationError() {
      assertCode(
          () ->
              service.prepareBooking(
                  "AU101", "2026-12-20", FareClass.BUSINESS, List.of(), "jane@example.com"),
          ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void moreThanSixPassengersIsAValidationError() {
      assertCode(() -> prepare(7), ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void sixPassengersAreAllowed() {
      flightWithSaver(flight(), 6);
      when(generator.newToken()).thenReturn(TOKEN);

      assertThat(prepare(6).summary().passengers()).hasSize(6);
    }

    @Test
    void passengerNamesWithDigitsOrTooLongAreRejected() {
      assertCode(
          () ->
              service.prepareBooking(
                  "AU101",
                  "2026-12-20",
                  FareClass.BUSINESS,
                  List.of(new PassengerName("J4ne", "Doe")),
                  "jane@example.com"),
          ErrorCode.VALIDATION_ERROR);
      assertCode(
          () ->
              service.prepareBooking(
                  "AU101",
                  "2026-12-20",
                  FareClass.BUSINESS,
                  List.of(new PassengerName("Jane", "D".repeat(51))),
                  "jane@example.com"),
          ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void namesWithAccentsApostrophesAndHyphensAreAccepted() {
      flightWithSaver(flight(), 6);
      when(generator.newToken()).thenReturn(TOKEN);

      PreparedBooking prepared =
          service.prepareBooking(
              "AU101",
              "2026-12-20",
              FareClass.ECONOMY_SAVER,
              List.of(new PassengerName("Zoë", "O'Neil-Müller")),
              "jane@example.com");

      assertThat(prepared.summary().passengers().get(0).lastName()).isEqualTo("O'Neil-Müller");
    }

    @Test
    void badEmailMissingFareClassAndBadDateAreValidationErrors() {
      assertCode(
          () ->
              service.prepareBooking(
                  "AU101", "2026-12-20", FareClass.BUSINESS, JANE, "not-an-email"),
          ErrorCode.VALIDATION_ERROR);
      assertCode(
          () -> service.prepareBooking("AU101", "2026-12-20", null, JANE, "jane@example.com"),
          ErrorCode.VALIDATION_ERROR);
      assertCode(
          () ->
              service.prepareBooking(
                  "AU101", "tomorrow", FareClass.BUSINESS, JANE, "jane@example.com"),
          ErrorCode.VALIDATION_ERROR);
    }
  }

  @Nested
  class Confirm {

    private final Fare saver = fare(FareClass.ECONOMY_SAVER, "89.00", 6);

    private void flightIsBookable() {
      when(flights.findFareById(saver.id())).thenReturn(Optional.of(saver));
      when(flights.findFlightById(1L)).thenReturn(Optional.of(flight()));
    }

    private void unusedTokenFound() {
      when(tokens.findForUpdate(TOKEN)).thenReturn(Optional.of(bookToken(null, null)));
    }

    @Test
    void validTokenCreatesTheBookingTakesSeatsAndMarksTheTokenUsedWithItsBooking() {
      flightIsBookable();
      unusedTokenFound();
      when(flights.decrementSeats(saver.id(), 1)).thenReturn(true);
      when(generator.newReference()).thenReturn("K7Q2ZP");
      when(bookings.insert(
              "K7Q2ZP", saver.id(), "jane.doe@example.com", 1, new BigDecimal("89.00"), "EUR", NOW))
          .thenReturn(Optional.of(100L));
      when(bookings.findById(100L))
          .thenReturn(Optional.of(booking(FareClass.ECONOMY_SAVER, flight())));
      when(bookings.findPassengers(100L)).thenReturn(JANE);

      BookingView view = service.confirmBooking(TOKEN);

      assertThat(view.reference()).isEqualTo("K7Q2ZP");
      assertThat(view.status()).isEqualTo("CONFIRMED");
      assertThat(view.passengers()).isEqualTo(JANE);
      verify(bookings).insertPassengers(100L, JANE);
      verify(tokens).markBooked(TOKEN, 100L, NOW);
    }

    @Test
    void tokenIsStillValidOneSecondBeforeItExpires() {
      Instant almostExpired = NOW.plusSeconds(1);
      ConfirmationToken token =
          new ConfirmationToken(
              TOKEN,
              ConfirmationAction.BOOK,
              10L,
              null,
              "jane.doe@example.com",
              JANE,
              1,
              new BigDecimal("89.00"),
              "EUR",
              NOW.minus(Duration.ofMinutes(10)),
              almostExpired,
              null);
      when(tokens.findForUpdate(TOKEN)).thenReturn(Optional.of(token));
      flightIsBookable();
      when(flights.decrementSeats(saver.id(), 1)).thenReturn(true);
      when(generator.newReference()).thenReturn("K7Q2ZP");
      when(bookings.insert(any(), anyLong(), any(), anyInt(), any(), any(), any()))
          .thenReturn(Optional.of(100L));
      when(bookings.findById(100L))
          .thenReturn(Optional.of(booking(FareClass.ECONOMY_SAVER, flight())));

      assertThat(service.confirmBooking(TOKEN).reference()).isEqualTo("K7Q2ZP");
    }

    @Test
    void tokenIsExpiredAtItsExpiryTimeAndNothingIsBooked() {
      ConfirmationToken token =
          new ConfirmationToken(
              TOKEN,
              ConfirmationAction.BOOK,
              10L,
              null,
              "jane.doe@example.com",
              JANE,
              1,
              new BigDecimal("89.00"),
              "EUR",
              NOW.minus(Duration.ofMinutes(10)),
              NOW,
              null);
      when(tokens.findForUpdate(TOKEN)).thenReturn(Optional.of(token));

      assertCode(() -> service.confirmBooking(TOKEN), ErrorCode.TOKEN_EXPIRED);
      verify(flights, never()).decrementSeats(anyLong(), anyInt());
      verify(tokens, never()).markBooked(any(), anyLong(), any());
    }

    @Test
    void unknownTokenIsTokenInvalid() {
      when(tokens.findForUpdate(TOKEN)).thenReturn(Optional.empty());

      assertCode(() -> service.confirmBooking(TOKEN), ErrorCode.TOKEN_INVALID);
    }

    @Test
    void aCancelTokenCannotConfirmABooking() {
      when(tokens.findForUpdate(TOKEN)).thenReturn(Optional.of(cancelToken(null, 100L, "0.00")));

      assertCode(() -> service.confirmBooking(TOKEN), ErrorCode.TOKEN_INVALID);
    }

    @Test
    void confirmingAgainWithAUsedTokenReturnsTheSameBookingWithoutTakingSeatsAgain() {
      when(tokens.findForUpdate(TOKEN)).thenReturn(Optional.of(bookToken(NOW, 100L)));
      when(bookings.findById(100L))
          .thenReturn(Optional.of(booking(FareClass.ECONOMY_SAVER, flight())));
      when(bookings.findPassengers(100L)).thenReturn(JANE);

      BookingView view = service.confirmBooking(TOKEN);

      assertThat(view.reference()).isEqualTo("K7Q2ZP");
      verify(flights, never()).decrementSeats(anyLong(), anyInt());
      verify(bookings, never()).insert(any(), anyLong(), any(), anyInt(), any(), any(), any());
      verify(tokens, never()).markBooked(any(), anyLong(), any());
    }

    @Test
    void aUsedTokenStillReturnsTheBookingAfterItsExpiryTime() {
      ConfirmationToken expiredButUsed =
          new ConfirmationToken(
              TOKEN,
              ConfirmationAction.BOOK,
              10L,
              100L,
              "jane.doe@example.com",
              JANE,
              1,
              new BigDecimal("89.00"),
              "EUR",
              NOW.minus(Duration.ofHours(2)),
              NOW.minus(Duration.ofHours(1)),
              NOW.minus(Duration.ofMinutes(90)));
      when(tokens.findForUpdate(TOKEN)).thenReturn(Optional.of(expiredButUsed));
      when(bookings.findById(100L))
          .thenReturn(Optional.of(booking(FareClass.ECONOMY_SAVER, flight())));
      when(bookings.findPassengers(100L)).thenReturn(JANE);

      assertThat(service.confirmBooking(TOKEN).reference()).isEqualTo("K7Q2ZP");
    }

    @Test
    void seatsSoldOutSinceTheSummaryMeansNotEnoughSeatsAndNoBooking() {
      flightIsBookable();
      unusedTokenFound();
      when(flights.decrementSeats(saver.id(), 1)).thenReturn(false);

      assertCode(() -> service.confirmBooking(TOKEN), ErrorCode.NOT_ENOUGH_SEATS);
      verify(bookings, never()).insert(any(), anyLong(), any(), anyInt(), any(), any(), any());
      verify(tokens, never()).markBooked(any(), anyLong(), any());
    }

    @Test
    void flightThatEnteredTheCutoffSincePrepareIsNotBookableAndNoSeatsAreTaken() {
      when(flights.findFareById(saver.id())).thenReturn(Optional.of(saver));
      when(flights.findFlightById(1L))
          .thenReturn(Optional.of(flight(NOW.plus(Duration.ofMinutes(90)), "SCHEDULED")));
      unusedTokenFound();

      assertCode(() -> service.confirmBooking(TOKEN), ErrorCode.FLIGHT_NOT_BOOKABLE);
      verify(flights, never()).decrementSeats(anyLong(), anyInt());
    }

    @Test
    void aReferenceCollisionIsRetriedWithANewReference() {
      flightIsBookable();
      unusedTokenFound();
      when(flights.decrementSeats(saver.id(), 1)).thenReturn(true);
      when(generator.newReference()).thenReturn("AAAAAA", "BBBBBB");
      when(bookings.insert(eq("AAAAAA"), anyLong(), any(), anyInt(), any(), any(), any()))
          .thenReturn(Optional.empty());
      when(bookings.insert(eq("BBBBBB"), anyLong(), any(), anyInt(), any(), any(), any()))
          .thenReturn(Optional.of(100L));
      when(bookings.findById(100L))
          .thenReturn(Optional.of(booking(FareClass.ECONOMY_SAVER, flight())));

      service.confirmBooking(TOKEN);

      verify(tokens).markBooked(TOKEN, 100L, NOW);
    }

    @Test
    void givesUpAfterThreeReferenceCollisions() {
      flightIsBookable();
      unusedTokenFound();
      when(flights.decrementSeats(saver.id(), 1)).thenReturn(true);
      when(generator.newReference()).thenReturn("AAAAAA");
      when(bookings.insert(any(), anyLong(), any(), anyInt(), any(), any(), any()))
          .thenReturn(Optional.empty());

      assertThatThrownBy(() -> service.confirmBooking(TOKEN))
          .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void tokenOfWrongLengthIsAValidationError() {
      assertCode(() -> service.confirmBooking("short"), ErrorCode.VALIDATION_ERROR);
      assertCode(() -> service.confirmBooking(null), ErrorCode.VALIDATION_ERROR);
      assertCode(() -> service.confirmBooking("x".repeat(65)), ErrorCode.VALIDATION_ERROR);
    }
  }

  @Nested
  class Lookup {

    @Test
    void returnsTheBookingForReferenceAndEmailNormalisingCase() {
      when(bookings.findByReferenceAndEmail("K7Q2ZP", "jane.doe@example.com"))
          .thenReturn(Optional.of(booking(FareClass.ECONOMY_SAVER, flight())));
      when(bookings.findPassengers(100L)).thenReturn(JANE);

      BookingView view = service.getBooking("k7q2zp", " Jane.Doe@Example.com ");

      assertThat(view.reference()).isEqualTo("K7Q2ZP");
      assertThat(view.totalPrice().amount()).isEqualByComparingTo("159.00");
      assertThat(view.refundAmount()).isNull();
    }

    @Test
    void wrongReferenceOrWrongEmailGiveTheSameBookingNotFoundAnswer() {
      when(bookings.findByReferenceAndEmail(any(), any())).thenReturn(Optional.empty());

      String wrongReference = messageOf(() -> service.getBooking("ZZZZZZ", "jane.doe@example.com"));
      String wrongEmail = messageOf(() -> service.getBooking("K7Q2ZP", "other@example.com"));

      assertThat(wrongReference).isEqualTo(wrongEmail);
      assertCode(
          () -> service.getBooking("K7Q2ZP", "other@example.com"), ErrorCode.BOOKING_NOT_FOUND);
    }

    @Test
    void malformedReferenceOrEmailIsRejectedBeforeAnyLookup() {
      assertCode(() -> service.getBooking("K7Q2", "jane@example.com"), ErrorCode.VALIDATION_ERROR);
      assertCode(() -> service.getBooking("K7Q2ZP", "jane"), ErrorCode.VALIDATION_ERROR);
      assertCode(() -> service.getBooking(null, null), ErrorCode.VALIDATION_ERROR);
      verify(bookings, never()).findByReferenceAndEmail(any(), any());
    }

    @Test
    void listNeedsEmailAndLastName() {
      assertCode(() -> service.listBookings("jane@example.com", " "), ErrorCode.VALIDATION_ERROR);
      assertCode(() -> service.listBookings("jane@example.com", null), ErrorCode.VALIDATION_ERROR);
      assertCode(() -> service.listBookings("bad", "Doe"), ErrorCode.VALIDATION_ERROR);
      verify(bookings, never()).findByEmailAndLastName(any(), any(), anyInt());
    }

    @Test
    void listReturnsReferencesAndFlightsOnlyAndAsksForAtMost20() {
      when(bookings.findByEmailAndLastName("jane.doe@example.com", "Doe", 20))
          .thenReturn(List.of(booking(FareClass.ECONOMY_FLEX, flight())));

      BookingList list = service.listBookings("Jane.Doe@example.com", "Doe");

      assertThat(list.bookings()).hasSize(1);
      BookingSummary line = list.bookings().get(0);
      assertThat(line.reference()).isEqualTo("K7Q2ZP");
      assertThat(line.flightNumber()).isEqualTo("AU101");
      assertThat(line.departureTime().toString()).isEqualTo("2026-12-20T08:30+01:00");
      verify(bookings, never()).findPassengers(anyLong());
    }

    @Test
    void listWithNoMatchIsAnEmptyListNotAnError() {
      when(bookings.findByEmailAndLastName(any(), any(), anyInt())).thenReturn(List.of());

      assertThat(service.listBookings("nobody@example.com", "Nobody").bookings()).isEmpty();
    }

    private String messageOf(ThrowingCallable call) {
      return catchThrowable(call).getMessage();
    }
  }

  @Nested
  class CancelFirstCall {

    private void bookingFound(BookingRow row) {
      when(bookings.findByReferenceAndEmail("K7Q2ZP", "jane.doe@example.com"))
          .thenReturn(Optional.of(row));
    }

    @Test
    void saverFareQuotesAZeroRefundAndIssuesATokenWithoutCancelling() {
      bookingFound(booking(FareClass.ECONOMY_SAVER, flight()));
      when(generator.newToken()).thenReturn(TOKEN);

      CancelResult result = service.cancelBooking("K7Q2ZP", "jane.doe@example.com", null);

      assertThat(result.stage()).isEqualTo(CancelStage.CONFIRMATION_REQUIRED);
      assertThat(result.refundAmount().amount()).isEqualByComparingTo("0.00");
      assertThat(result.refundable()).isFalse();
      assertThat(result.confirmationToken()).isEqualTo(TOKEN);
      assertThat(result.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
      verify(bookings, never()).markCancelled(anyLong(), any(), any());
      verify(flights, never()).incrementSeats(anyLong(), anyInt());
    }

    @Test
    void refundableFareQuotesTheFullTotal() {
      bookingFound(booking(FareClass.ECONOMY_FLEX, flight()));
      when(generator.newToken()).thenReturn(TOKEN);

      CancelResult result = service.cancelBooking("K7Q2ZP", "jane.doe@example.com", "");

      assertThat(result.refundAmount().amount()).isEqualByComparingTo("159.00");
    }

    @Test
    void theTokenIsBoundToTheCancelActionAndThisBooking() {
      bookingFound(booking(FareClass.ECONOMY_FLEX, flight()));
      when(generator.newToken()).thenReturn(TOKEN);

      service.cancelBooking("K7Q2ZP", "jane.doe@example.com", null);

      ArgumentCaptor<ConfirmationToken> stored = ArgumentCaptor.forClass(ConfirmationToken.class);
      verify(tokens).insert(stored.capture());
      assertThat(stored.getValue().action()).isEqualTo(ConfirmationAction.CANCEL);
      assertThat(stored.getValue().bookingId()).isEqualTo(100L);
      assertThat(stored.getValue().quotedAmount()).isEqualByComparingTo("159.00");
    }

    @Test
    void wrongReferenceOrEmailIsBookingNotFound() {
      when(bookings.findByReferenceAndEmail(any(), any())).thenReturn(Optional.empty());

      assertCode(
          () -> service.cancelBooking("K7Q2ZP", "other@example.com", null),
          ErrorCode.BOOKING_NOT_FOUND);
    }

    @Test
    void alreadyCancelledBookingIsRejected() {
      BookingRow cancelled =
          new BookingRow(
              100L,
              "K7Q2ZP",
              "jane.doe@example.com",
              1,
              new BigDecimal("159.00"),
              "EUR",
              "CANCELLED",
              new BigDecimal("159.00"),
              NOW,
              NOW,
              11L,
              FareClass.ECONOMY_FLEX,
              true,
              flight());
      bookingFound(cancelled);

      assertCode(
          () -> service.cancelBooking("K7Q2ZP", "jane.doe@example.com", null),
          ErrorCode.BOOKING_ALREADY_CANCELLED);
    }

    @Test
    void flightInsideTheCutoffCannotBeCancelled() {
      bookingFound(
          booking(FareClass.ECONOMY_FLEX, flight(NOW.plus(Duration.ofHours(1)), "SCHEDULED")));

      assertCode(
          () -> service.cancelBooking("K7Q2ZP", "jane.doe@example.com", null),
          ErrorCode.CANCELLATION_NOT_ALLOWED);
      verify(tokens, never()).insert(any());
    }

    @Test
    void departedFlightCannotBeCancelled() {
      bookingFound(
          booking(FareClass.ECONOMY_FLEX, flight(NOW.minus(Duration.ofHours(3)), "DEPARTED")));

      assertCode(
          () -> service.cancelBooking("K7Q2ZP", "jane.doe@example.com", null),
          ErrorCode.CANCELLATION_NOT_ALLOWED);
    }
  }

  @Nested
  class CancelSecondCall {

    private BookingRow row = booking(FareClass.ECONOMY_FLEX, flight());

    private void bookingFound() {
      when(bookings.findByReferenceAndEmail("K7Q2ZP", "jane.doe@example.com"))
          .thenReturn(Optional.of(row));
    }

    private void tokenFound(ConfirmationToken token) {
      when(tokens.findForUpdate(TOKEN)).thenReturn(Optional.of(token));
    }

    private BookingRow cancelledRow() {
      return new BookingRow(
          100L,
          "K7Q2ZP",
          "jane.doe@example.com",
          1,
          new BigDecimal("159.00"),
          "EUR",
          "CANCELLED",
          new BigDecimal("159.00"),
          NOW.minus(Duration.ofDays(1)),
          NOW,
          11L,
          FareClass.ECONOMY_FLEX,
          true,
          flight());
    }

    private CancelResult cancelWithToken() {
      return service.cancelBooking("K7Q2ZP", "jane.doe@example.com", TOKEN);
    }

    @Test
    void validTokenCancelsWithTheQuotedRefundMarksTheTokenUsedAndGivesTheSeatsBack() {
      bookingFound();
      tokenFound(cancelToken(null, 100L, "159.00"));
      when(bookings.markCancelled(100L, NOW, new BigDecimal("159.00"))).thenReturn(true);
      when(bookings.findById(100L)).thenReturn(Optional.of(cancelledRow()));

      CancelResult result = cancelWithToken();

      assertThat(result.stage()).isEqualTo(CancelStage.CANCELLED);
      assertThat(result.refundAmount().amount()).isEqualByComparingTo("159.00");
      assertThat(result.cancelledAt()).isEqualTo(NOW);
      assertThat(result.confirmationToken()).isNull();
      verify(tokens).markUsed(TOKEN, NOW);
      verify(flights).incrementSeats(11L, 1);
    }

    @Test
    void repeatingTheCallWithTheUsedTokenReturnsTheSameResultWithoutReleasingSeatsAgain() {
      bookingFound();
      tokenFound(cancelToken(NOW, 100L, "159.00"));
      when(bookings.findById(100L)).thenReturn(Optional.of(cancelledRow()));

      CancelResult result = cancelWithToken();

      assertThat(result.stage()).isEqualTo(CancelStage.CANCELLED);
      assertThat(result.refundAmount().amount()).isEqualByComparingTo("159.00");
      verify(flights, never()).incrementSeats(anyLong(), anyInt());
      verify(bookings, never()).markCancelled(anyLong(), any(), any());
    }

    @Test
    void tokenIsExpiredAtItsExpiryTimeAndNothingIsCancelled() {
      bookingFound();
      ConfirmationToken atExpiry =
          new ConfirmationToken(
              TOKEN,
              ConfirmationAction.CANCEL,
              null,
              100L,
              null,
              null,
              null,
              new BigDecimal("159.00"),
              "EUR",
              NOW.minus(Duration.ofMinutes(10)),
              NOW,
              null);
      tokenFound(atExpiry);

      assertCode(this::cancelWithToken, ErrorCode.TOKEN_EXPIRED);
      verify(bookings, never()).markCancelled(anyLong(), any(), any());
      verify(tokens, never()).markUsed(any(), any());
    }

    @Test
    void unknownTokenIsTokenInvalid() {
      bookingFound();
      when(tokens.findForUpdate(TOKEN)).thenReturn(Optional.empty());

      assertCode(this::cancelWithToken, ErrorCode.TOKEN_INVALID);
    }

    @Test
    void tokenIssuedForAnotherBookingIsTokenInvalid() {
      bookingFound();
      tokenFound(cancelToken(null, 999L, "0.00"));

      assertCode(this::cancelWithToken, ErrorCode.TOKEN_INVALID);
      verify(bookings, never()).markCancelled(anyLong(), any(), any());
    }

    @Test
    void aBookTokenCannotCancelABooking() {
      bookingFound();
      tokenFound(bookToken(null, null));

      assertCode(this::cancelWithToken, ErrorCode.TOKEN_INVALID);
    }

    @Test
    void flightThatEnteredTheCutoffSinceTheFirstCallCannotBeCancelled() {
      row = booking(FareClass.ECONOMY_FLEX, flight(NOW.plus(Duration.ofMinutes(90)), "SCHEDULED"));
      bookingFound();
      tokenFound(cancelToken(null, 100L, "159.00"));

      assertCode(this::cancelWithToken, ErrorCode.CANCELLATION_NOT_ALLOWED);
      verify(bookings, never()).markCancelled(anyLong(), any(), any());
      verify(tokens, never()).markUsed(any(), any());
    }

    @Test
    void ifAnotherCallCancelledItFirstTheSeatsAreNotReleasedTwice() {
      bookingFound();
      tokenFound(cancelToken(null, 100L, "159.00"));
      when(bookings.markCancelled(100L, NOW, new BigDecimal("159.00"))).thenReturn(false);
      when(bookings.findById(100L)).thenReturn(Optional.of(cancelledRow()));

      CancelResult result = cancelWithToken();

      assertThat(result.stage()).isEqualTo(CancelStage.CANCELLED);
      verify(flights, never()).incrementSeats(anyLong(), anyInt());
    }

    @Test
    void aFreshTokenOnAnAlreadyCancelledBookingReturnsTheCancelledResultWithoutReleasingSeats() {
      row = cancelledRow();
      bookingFound();
      tokenFound(cancelToken(null, 100L, "159.00"));

      CancelResult result = cancelWithToken();

      assertThat(result.stage()).isEqualTo(CancelStage.CANCELLED);
      verify(flights, never()).incrementSeats(anyLong(), anyInt());
      verify(tokens).markUsed(TOKEN, NOW);
    }
  }
}
