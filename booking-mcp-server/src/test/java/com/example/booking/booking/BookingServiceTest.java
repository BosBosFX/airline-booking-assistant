package com.example.booking.booking;

import static com.example.booking.TestData.CLOCK;
import static com.example.booking.TestData.DEPARTURE;
import static com.example.booking.TestData.NOW;
import static com.example.booking.TestData.PROPERTIES;
import static com.example.booking.TestData.booking;
import static com.example.booking.TestData.cancelledBooking;
import static com.example.booking.TestData.fare;
import static com.example.booking.TestData.flight;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.booking.error.BookingException;
import com.example.booking.error.ErrorCode;
import com.example.booking.flight.Fare;
import com.example.booking.flight.FareClass;
import com.example.booking.flight.Flight;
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
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Limit;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Rules of BookingService with a fixed clock. The repositories and FlightService are mocks, so what
 * the SQL does (for example the row locks or the conditional seat UPDATE) is covered by the
 * integration tests, and the cutoff and bookability rules by FlightServiceTest; here we check that
 * the service asks the right questions and reacts correctly.
 */
@ExtendWith(MockitoExtension.class)
class BookingServiceTest {

  private static final LocalDate DAY = LocalDate.of(2026, 12, 20);
  private static final String TOKEN = "q3J9xW0b5mVfT1cK8rYpLzA2sDhE7uNiG4oQ6tXwB1M";
  private static final String EMAIL = "jane.doe@example.com";
  private static final List<PassengerName> JANE = List.of(new PassengerName("Jane", "Doe"));

  @Mock BookingRepository bookings;
  @Mock ConfirmationTokenRepository tokens;
  @Mock FlightService flightService;
  @Mock TokenGenerator generator;

  BookingService service;

  @BeforeEach
  void setUp() {
    service = new BookingService(bookings, tokens, flightService, generator, PROPERTIES, CLOCK);
  }

  private static void assertCode(ThrowingCallable call, ErrorCode code) {
    assertThatThrownBy(call)
        .isInstanceOfSatisfying(BookingException.class, e -> assertThat(e.code()).isEqualTo(code));
  }

  private static ConfirmationToken bookToken(Instant usedAt, Long bookingId) {
    return bookToken(NOW.plus(Duration.ofMinutes(5)), usedAt, bookingId);
  }

  private static ConfirmationToken bookToken(Instant expiresAt, Instant usedAt, Long bookingId) {
    ConfirmationToken token =
        ConfirmationToken.forBooking(
            TOKEN,
            10L,
            EMAIL,
            JANE,
            new BigDecimal("2150.00"),
            "AED",
            NOW.minus(Duration.ofMinutes(5)),
            expiresAt);
    if (usedAt != null) {
      token.markBooked(bookingId, usedAt);
    }
    return token;
  }

  private static ConfirmationToken cancelToken(Instant usedAt, long bookingId, String refund) {
    return cancelToken(NOW.plus(Duration.ofMinutes(5)), usedAt, bookingId, refund);
  }

  private static ConfirmationToken cancelToken(
      Instant expiresAt, Instant usedAt, long bookingId, String refund) {
    ConfirmationToken token =
        ConfirmationToken.forCancellation(
            TOKEN,
            bookingId,
            new BigDecimal(refund),
            "AED",
            NOW.minus(Duration.ofMinutes(5)),
            expiresAt);
    if (usedAt != null) {
      token.markUsed(usedAt);
    }
    return token;
  }

  @Nested
  class Prepare {

    private void flightWithSaver(Flight flight, int saverSeats) {
      when(flightService.findFlight("OX101", DAY)).thenReturn(flight);
      when(flightService.isBookable(flight)).thenReturn(true);
      when(flightService.findFare(flight, FareClass.ECONOMY_SAVER))
          .thenReturn(fare(flight, FareClass.ECONOMY_SAVER, "2150.00", saverSeats));
    }

    private PreparedBooking prepare(int passengerCount) {
      List<PassengerName> names =
          java.util.stream.IntStream.range(0, passengerCount)
              .mapToObj(i -> new PassengerName("Jane", "Doe"))
              .toList();
      return service.prepareBooking(
          "ox101", "2026-12-20", FareClass.ECONOMY_SAVER, names, "Jane.Doe@Example.com");
    }

    @Test
    void returnsSummaryAndATokenThatExpiresAfterTheConfiguredTtl() {
      flightWithSaver(flight(), 6);
      when(generator.newToken()).thenReturn(TOKEN);

      PreparedBooking prepared = prepare(2);

      assertThat(prepared.confirmationToken()).isEqualTo(TOKEN);
      assertThat(prepared.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
      assertThat(prepared.summary().flightNumber()).isEqualTo("OX101");
      assertThat(prepared.summary().departureTime().toString()).isEqualTo("2026-12-20T14:30+04:00");
      assertThat(prepared.summary().pricePerPassenger().amount()).isEqualByComparingTo("2150.00");
      assertThat(prepared.summary().totalPrice().amount()).isEqualByComparingTo("4300.00");
      assertThat(prepared.nextStep())
          .contains("confirm_booking")
          .contains("check the contact email");
    }

    @Test
    void summaryCarriesTheValidatedLowerCasedContactEmail() {
      flightWithSaver(flight(), 6);
      when(generator.newToken()).thenReturn(TOKEN);

      // prepare() passes "Jane.Doe@Example.com".
      assertThat(prepare(1).summary().contactEmail()).isEqualTo("jane.doe@example.com");
    }

    @Test
    void storesATokenBoundToTheBookActionTheFareAndTheQuotedTotal() {
      flightWithSaver(flight(), 6);
      when(generator.newToken()).thenReturn(TOKEN);

      prepare(2);

      ArgumentCaptor<ConfirmationToken> stored = ArgumentCaptor.forClass(ConfirmationToken.class);
      verify(tokens).save(stored.capture());
      ConfirmationToken token = stored.getValue();
      assertThat(token.getToken()).isEqualTo(TOKEN);
      assertThat(token.getAction()).isEqualTo(ConfirmationAction.BOOK);
      assertThat(token.getFareId()).isEqualTo(10L);
      assertThat(token.getPassengerCount()).isEqualTo(2);
      assertThat(token.getQuotedAmount()).isEqualByComparingTo("4300.00");
      assertThat(token.getContactEmail()).isEqualTo("jane.doe@example.com");
      assertThat(token.getExpiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
      assertThat(token.getUsedAt()).isNull();
    }

    @Test
    void doesNotTakeAnySeats() {
      flightWithSaver(flight(), 6);
      when(generator.newToken()).thenReturn(TOKEN);

      prepare(1);

      verify(flightService, never()).reserveSeats(anyLong(), anyInt());
      verify(bookings, never()).save(any());
    }

    @Test
    void unknownFlightIsFlightNotFound() {
      when(flightService.findFlight("OX101", DAY))
          .thenThrow(new BookingException(ErrorCode.FLIGHT_NOT_FOUND, "No flight OX101"));

      assertCode(() -> prepare(1), ErrorCode.FLIGHT_NOT_FOUND);
    }

    @Test
    void aFlightThatFlightServiceCallsNotBookableIsRefusedAndNoTokenIsIssued() {
      Flight notBookable = flight(DEPARTURE, "CANCELLED");
      when(flightService.findFlight("OX101", DAY)).thenReturn(notBookable);
      when(flightService.isBookable(notBookable)).thenReturn(false);

      assertCode(() -> prepare(1), ErrorCode.FLIGHT_NOT_BOOKABLE);
      verify(tokens, never()).save(any());
    }

    @Test
    void morePassengersThanSeatsIsNotEnoughSeats() {
      flightWithSaver(flight(), 1);

      assertCode(() -> prepare(2), ErrorCode.NOT_ENOUGH_SEATS);
      verify(tokens, never()).save(any());
    }

    @Test
    void fareClassTheFlightDoesNotSellIsAValidationError() {
      Flight flight = flight();
      when(flightService.findFlight("OX101", DAY)).thenReturn(flight);
      when(flightService.isBookable(flight)).thenReturn(true);
      when(flightService.findFare(flight, FareClass.ECONOMY_SAVER))
          .thenThrow(new BookingException(ErrorCode.VALIDATION_ERROR, "fareClass is not sold"));

      assertCode(() -> prepare(1), ErrorCode.VALIDATION_ERROR);
    }

    @Test
    void noPassengersIsAValidationError() {
      assertCode(
          () ->
              service.prepareBooking(
                  "OX101", "2026-12-20", FareClass.BUSINESS, List.of(), "jane@example.com"),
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
                  "OX101",
                  "2026-12-20",
                  FareClass.BUSINESS,
                  List.of(new PassengerName("J4ne", "Doe")),
                  "jane@example.com"),
          ErrorCode.VALIDATION_ERROR);
      assertCode(
          () ->
              service.prepareBooking(
                  "OX101",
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
              "OX101",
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
                  "OX101", "2026-12-20", FareClass.BUSINESS, JANE, "not-an-email"),
          ErrorCode.VALIDATION_ERROR);
      assertCode(
          () -> service.prepareBooking("OX101", "2026-12-20", null, JANE, "jane@example.com"),
          ErrorCode.VALIDATION_ERROR);
      assertCode(
          () ->
              service.prepareBooking(
                  "OX101", "tomorrow", FareClass.BUSINESS, JANE, "jane@example.com"),
          ErrorCode.VALIDATION_ERROR);
    }
  }

  @Nested
  class Confirm {

    private final Fare saver = fare(FareClass.ECONOMY_SAVER, "2150.00", 6);

    private void fareFound(boolean flightBookable) {
      when(flightService.getFare(saver.getId())).thenReturn(saver);
      when(flightService.isBookable(saver.getFlight())).thenReturn(flightBookable);
    }

    private void unusedTokenFound() {
      when(tokens.findForUpdateByToken(TOKEN)).thenReturn(Optional.of(bookToken(null, null)));
    }

    /** What the database does on save: gives the new booking its id. */
    private void bookingSavedWithId(long id) {
      when(bookings.save(any(Booking.class)))
          .thenAnswer(call -> {
            Booking saved = call.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", id);
            return saved;
          });
    }

    @Test
    void validTokenCreatesTheBookingTakesSeatsAndMarksTheTokenUsedWithItsBooking() {
      fareFound(true);
      ConfirmationToken token = bookToken(null, null);
      when(tokens.findForUpdateByToken(TOKEN)).thenReturn(Optional.of(token));
      when(generator.newReference()).thenReturn("K7Q2ZP");
      bookingSavedWithId(100L);

      BookingView view = service.confirmBooking(TOKEN);

      assertThat(view.reference()).isEqualTo("K7Q2ZP");
      assertThat(view.status()).isEqualTo("CONFIRMED");
      assertThat(view.passengers()).isEqualTo(JANE);
      assertThat(view.totalPrice().amount()).isEqualByComparingTo("2150.00");
      verify(flightService).reserveSeats(saver.getId(), 1);
      ArgumentCaptor<Booking> saved = ArgumentCaptor.forClass(Booking.class);
      verify(bookings).save(saved.capture());
      assertThat(saved.getValue().getFare()).isSameAs(saver);
      assertThat(saved.getValue().getContactEmail()).isEqualTo(EMAIL);
      assertThat(saved.getValue().getPassengerCount()).isEqualTo(1);
      assertThat(saved.getValue().getCreatedAt()).isEqualTo(NOW);
      assertThat(token.getUsedAt()).isEqualTo(NOW);
      assertThat(token.getBookingId()).isEqualTo(100L);
    }

    @Test
    void passengersAreSavedInOrderNumberedFromOne() {
      fareFound(true);
      ConfirmationToken token =
          ConfirmationToken.forBooking(
              TOKEN,
              saver.getId(),
              EMAIL,
              List.of(new PassengerName("Jane", "Doe"), new PassengerName("John", "Doe")),
              new BigDecimal("4300.00"),
              "AED",
              NOW.minus(Duration.ofMinutes(5)),
              NOW.plus(Duration.ofMinutes(5)));
      when(tokens.findForUpdateByToken(TOKEN)).thenReturn(Optional.of(token));
      when(generator.newReference()).thenReturn("K7Q2ZP");
      bookingSavedWithId(100L);

      service.confirmBooking(TOKEN);

      ArgumentCaptor<Booking> saved = ArgumentCaptor.forClass(Booking.class);
      verify(bookings).save(saved.capture());
      assertThat(saved.getValue().getPassengerCount()).isEqualTo(2);
      assertThat(saved.getValue().getPassengers())
          .extracting(Passenger::getPosition, Passenger::getFirstName)
          .containsExactly(
              org.assertj.core.groups.Tuple.tuple(1, "Jane"),
              org.assertj.core.groups.Tuple.tuple(2, "John"));
      verify(flightService).reserveSeats(saver.getId(), 2);
    }

    @Test
    void tokenIsStillValidOneSecondBeforeItExpires() {
      when(tokens.findForUpdateByToken(TOKEN))
          .thenReturn(Optional.of(bookToken(NOW.plusSeconds(1), null, null)));
      fareFound(true);
      when(generator.newReference()).thenReturn("K7Q2ZP");
      bookingSavedWithId(100L);

      assertThat(service.confirmBooking(TOKEN).reference()).isEqualTo("K7Q2ZP");
    }

    @Test
    void tokenIsExpiredAtItsExpiryTimeAndNothingIsBooked() {
      ConfirmationToken expired = bookToken(NOW, null, null);
      when(tokens.findForUpdateByToken(TOKEN)).thenReturn(Optional.of(expired));

      assertCode(() -> service.confirmBooking(TOKEN), ErrorCode.TOKEN_EXPIRED);
      verify(flightService, never()).reserveSeats(anyLong(), anyInt());
      verify(bookings, never()).save(any());
      assertThat(expired.getUsedAt()).isNull();
    }

    @Test
    void unknownTokenIsTokenInvalid() {
      when(tokens.findForUpdateByToken(TOKEN)).thenReturn(Optional.empty());

      assertCode(() -> service.confirmBooking(TOKEN), ErrorCode.TOKEN_INVALID);
    }

    @Test
    void aCancelTokenCannotConfirmABooking() {
      when(tokens.findForUpdateByToken(TOKEN))
          .thenReturn(Optional.of(cancelToken(null, 100L, "0.00")));

      assertCode(() -> service.confirmBooking(TOKEN), ErrorCode.TOKEN_INVALID);
    }

    @Test
    void confirmingAgainWithAUsedTokenReturnsTheSameBookingWithoutTakingSeatsAgain() {
      when(tokens.findForUpdateByToken(TOKEN)).thenReturn(Optional.of(bookToken(NOW, 100L)));
      when(bookings.findWithFlightById(100L))
          .thenReturn(Optional.of(booking(FareClass.ECONOMY_SAVER, flight())));

      BookingView view = service.confirmBooking(TOKEN);

      assertThat(view.reference()).isEqualTo("K7Q2ZP");
      assertThat(view.passengers()).isEqualTo(JANE);
      verify(flightService, never()).reserveSeats(anyLong(), anyInt());
      verify(bookings, never()).save(any());
    }

    @Test
    void aUsedTokenStillReturnsTheBookingAfterItsExpiryTime() {
      ConfirmationToken expiredButUsed =
          bookToken(NOW.minus(Duration.ofHours(1)), NOW.minus(Duration.ofMinutes(90)), 100L);
      when(tokens.findForUpdateByToken(TOKEN)).thenReturn(Optional.of(expiredButUsed));
      when(bookings.findWithFlightById(100L))
          .thenReturn(Optional.of(booking(FareClass.ECONOMY_SAVER, flight())));

      assertThat(service.confirmBooking(TOKEN).reference()).isEqualTo("K7Q2ZP");
    }

    @Test
    void seatsSoldOutSinceTheSummaryMeansNotEnoughSeatsAndNoBooking() {
      fareFound(true);
      ConfirmationToken token = bookToken(null, null);
      when(tokens.findForUpdateByToken(TOKEN)).thenReturn(Optional.of(token));
      doThrow(new BookingException(ErrorCode.NOT_ENOUGH_SEATS, "no seats"))
          .when(flightService)
          .reserveSeats(saver.getId(), 1);

      assertCode(() -> service.confirmBooking(TOKEN), ErrorCode.NOT_ENOUGH_SEATS);
      verify(bookings, never()).save(any());
      assertThat(token.getUsedAt()).isNull();
    }

    @Test
    void flightThatIsNoLongerBookableMeansNoSeatsAreTaken() {
      fareFound(false);
      unusedTokenFound();

      assertCode(() -> service.confirmBooking(TOKEN), ErrorCode.FLIGHT_NOT_BOOKABLE);
      verify(flightService, never()).reserveSeats(anyLong(), anyInt());
      verify(bookings, never()).save(any());
    }

    @Test
    void aReferenceCollisionIsRetriedWithANewReference() {
      fareFound(true);
      unusedTokenFound();
      when(generator.newReference()).thenReturn("AAAAAA", "BBBBBB");
      when(bookings.existsByReference("AAAAAA")).thenReturn(true);
      when(bookings.existsByReference("BBBBBB")).thenReturn(false);
      bookingSavedWithId(100L);

      service.confirmBooking(TOKEN);

      ArgumentCaptor<Booking> saved = ArgumentCaptor.forClass(Booking.class);
      verify(bookings).save(saved.capture());
      assertThat(saved.getValue().getReference()).isEqualTo("BBBBBB");
    }

    @Test
    void givesUpAfterThreeReferenceCollisions() {
      fareFound(true);
      unusedTokenFound();
      when(generator.newReference()).thenReturn("AAAAAA");
      when(bookings.existsByReference("AAAAAA")).thenReturn(true);

      assertThatThrownBy(() -> service.confirmBooking(TOKEN))
          .isInstanceOf(IllegalStateException.class);
      verify(generator, times(3)).newReference();
      verify(bookings, never()).save(any());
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
      when(bookings.findByReferenceAndContactEmail("K7Q2ZP", "jane.doe@example.com"))
          .thenReturn(Optional.of(booking(FareClass.ECONOMY_SAVER, flight())));

      BookingView view = service.getBooking("k7q2zp", " Jane.Doe@Example.com ");

      assertThat(view.reference()).isEqualTo("K7Q2ZP");
      assertThat(view.totalPrice().amount()).isEqualByComparingTo("3550.00");
      assertThat(view.passengers()).isEqualTo(JANE);
      assertThat(view.refundAmount()).isNull();
    }

    @Test
    void wrongReferenceOrWrongEmailGiveTheSameBookingNotFoundAnswer() {
      when(bookings.findByReferenceAndContactEmail(any(), any())).thenReturn(Optional.empty());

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
      verify(bookings, never()).findByReferenceAndContactEmail(any(), any());
    }

    @Test
    void listNeedsEmailAndLastName() {
      assertCode(() -> service.listBookings("jane@example.com", " "), ErrorCode.VALIDATION_ERROR);
      assertCode(() -> service.listBookings("jane@example.com", null), ErrorCode.VALIDATION_ERROR);
      assertCode(() -> service.listBookings("bad", "Doe"), ErrorCode.VALIDATION_ERROR);
      verify(bookings, never()).findByEmailAndLastName(any(), any(), any());
    }

    @Test
    void listReturnsReferencesAndFlightsOnlyAndAsksForAtMost20() {
      when(bookings.findByEmailAndLastName("jane.doe@example.com", "Doe", Limit.of(20)))
          .thenReturn(List.of(booking(FareClass.ECONOMY_FLEX, flight())));

      BookingList list = service.listBookings("Jane.Doe@example.com", "Doe");

      assertThat(list.bookings()).hasSize(1);
      BookingSummary line = list.bookings().get(0);
      assertThat(line.reference()).isEqualTo("K7Q2ZP");
      assertThat(line.flightNumber()).isEqualTo("OX101");
      assertThat(line.departureTime().toString()).isEqualTo("2026-12-20T14:30+04:00");
    }

    @Test
    void listWithNoMatchIsAnEmptyListNotAnError() {
      when(bookings.findByEmailAndLastName(any(), any(), any())).thenReturn(List.of());

      assertThat(service.listBookings("nobody@example.com", "Nobody").bookings()).isEmpty();
    }

    private String messageOf(ThrowingCallable call) {
      return catchThrowable(call).getMessage();
    }
  }

  @Nested
  class CancelFirstCall {

    private void bookingFound(Booking found) {
      when(bookings.findByReferenceAndContactEmail("K7Q2ZP", "jane.doe@example.com"))
          .thenReturn(Optional.of(found));
    }

    private void cutoffNotReached(Booking found) {
      when(flightService.isBeyondCutoff(found.getFare().getFlight())).thenReturn(true);
    }

    @Test
    void saverFareQuotesAZeroRefundAndIssuesATokenWithoutCancelling() {
      Booking saver = booking(FareClass.ECONOMY_SAVER, flight());
      bookingFound(saver);
      cutoffNotReached(saver);
      when(generator.newToken()).thenReturn(TOKEN);

      CancelResult result = service.cancelBooking("K7Q2ZP", "jane.doe@example.com", null);

      assertThat(result.stage()).isEqualTo(CancelStage.CONFIRMATION_REQUIRED);
      assertThat(result.refundAmount().amount()).isEqualByComparingTo("0.00");
      assertThat(result.refundable()).isFalse();
      assertThat(result.confirmationToken()).isEqualTo(TOKEN);
      assertThat(result.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
      assertThat(saver.isCancelled()).isFalse();
      verify(flightService, never()).releaseSeats(anyLong(), anyInt());
    }

    @Test
    void refundableFareQuotesTheFullTotal() {
      Booking flex = booking(FareClass.ECONOMY_FLEX, flight());
      bookingFound(flex);
      cutoffNotReached(flex);
      when(generator.newToken()).thenReturn(TOKEN);

      CancelResult result = service.cancelBooking("K7Q2ZP", "jane.doe@example.com", "");

      assertThat(result.refundAmount().amount()).isEqualByComparingTo("3550.00");
    }

    @Test
    void theTokenIsBoundToTheCancelActionAndThisBooking() {
      Booking flex = booking(FareClass.ECONOMY_FLEX, flight());
      bookingFound(flex);
      cutoffNotReached(flex);
      when(generator.newToken()).thenReturn(TOKEN);

      service.cancelBooking("K7Q2ZP", "jane.doe@example.com", null);

      ArgumentCaptor<ConfirmationToken> stored = ArgumentCaptor.forClass(ConfirmationToken.class);
      verify(tokens).save(stored.capture());
      assertThat(stored.getValue().getAction()).isEqualTo(ConfirmationAction.CANCEL);
      assertThat(stored.getValue().getBookingId()).isEqualTo(100L);
      assertThat(stored.getValue().getQuotedAmount()).isEqualByComparingTo("3550.00");
    }

    @Test
    void theFirstCallDoesNotTakeTheRowLock() {
      Booking flex = booking(FareClass.ECONOMY_FLEX, flight());
      bookingFound(flex);
      cutoffNotReached(flex);
      when(generator.newToken()).thenReturn(TOKEN);

      service.cancelBooking("K7Q2ZP", "jane.doe@example.com", null);

      verify(bookings, never()).findForUpdateByReferenceAndContactEmail(any(), any());
    }

    @Test
    void wrongReferenceOrEmailIsBookingNotFound() {
      when(bookings.findByReferenceAndContactEmail(any(), any())).thenReturn(Optional.empty());

      assertCode(
          () -> service.cancelBooking("K7Q2ZP", "other@example.com", null),
          ErrorCode.BOOKING_NOT_FOUND);
    }

    @Test
    void alreadyCancelledBookingIsRejected() {
      bookingFound(cancelledBooking());

      assertCode(
          () -> service.cancelBooking("K7Q2ZP", "jane.doe@example.com", null),
          ErrorCode.BOOKING_ALREADY_CANCELLED);
    }

    @Test
    void flightInsideTheCutoffCannotBeCancelled() {
      Booking soon =
          booking(FareClass.ECONOMY_FLEX, flight(NOW.plus(Duration.ofHours(1)), "SCHEDULED"));
      bookingFound(soon);
      when(flightService.isBeyondCutoff(soon.getFare().getFlight())).thenReturn(false);

      assertCode(
          () -> service.cancelBooking("K7Q2ZP", "jane.doe@example.com", null),
          ErrorCode.CANCELLATION_NOT_ALLOWED);
      verify(tokens, never()).save(any());
    }

    @Test
    void departedFlightCannotBeCancelled() {
      Booking departed =
          booking(FareClass.ECONOMY_FLEX, flight(NOW.minus(Duration.ofHours(3)), "DEPARTED"));
      bookingFound(departed);
      when(flightService.isBeyondCutoff(departed.getFare().getFlight())).thenReturn(false);

      assertCode(
          () -> service.cancelBooking("K7Q2ZP", "jane.doe@example.com", null),
          ErrorCode.CANCELLATION_NOT_ALLOWED);
    }
  }

  @Nested
  class CancelSecondCall {

    private Booking row = booking(FareClass.ECONOMY_FLEX, flight());

    /** The second call reads the booking with the row lock, as its very first load. */
    private void bookingFound() {
      when(bookings.findForUpdateByReferenceAndContactEmail("K7Q2ZP", "jane.doe@example.com"))
          .thenReturn(Optional.of(row));
    }

    private void cutoffNotReached() {
      when(flightService.isBeyondCutoff(row.getFare().getFlight())).thenReturn(true);
    }

    private void tokenFound(ConfirmationToken token) {
      when(tokens.findForUpdateByToken(TOKEN)).thenReturn(Optional.of(token));
    }

    private CancelResult cancelWithToken() {
      return service.cancelBooking("K7Q2ZP", "jane.doe@example.com", TOKEN);
    }

    @Test
    void validTokenCancelsWithTheQuotedRefundMarksTheTokenUsedAndGivesTheSeatsBack() {
      bookingFound();
      cutoffNotReached();
      ConfirmationToken token = cancelToken(null, 100L, "3550.00");
      tokenFound(token);

      CancelResult result = cancelWithToken();

      assertThat(result.stage()).isEqualTo(CancelStage.CANCELLED);
      assertThat(result.refundAmount().amount()).isEqualByComparingTo("3550.00");
      assertThat(result.cancelledAt()).isEqualTo(NOW);
      assertThat(result.confirmationToken()).isNull();
      assertThat(row.isCancelled()).isTrue();
      assertThat(row.getRefundAmount()).isEqualByComparingTo("3550.00");
      assertThat(token.getUsedAt()).isEqualTo(NOW);
      verify(flightService).releaseSeats(11L, 1);
    }

    @Test
    void theBookingIsLockedBeforeTheTokenAndNeverReadWithoutTheLockFirst() {
      bookingFound();
      cutoffNotReached();
      tokenFound(cancelToken(null, 100L, "3550.00"));

      cancelWithToken();

      InOrder order = inOrder(bookings, tokens);
      order.verify(bookings).findForUpdateByReferenceAndContactEmail(any(), any());
      order.verify(tokens).findForUpdateByToken(TOKEN);
      // An unlocked load first would make Hibernate keep a possibly stale CONFIRMED booking.
      verify(bookings, never()).findByReferenceAndContactEmail(any(), any());
      verify(bookings, never()).findWithFlightById(any());
    }

    @Test
    void repeatingTheCallWithTheUsedTokenReturnsTheSameResultWithoutReleasingSeatsAgain() {
      row = cancelledBooking();
      bookingFound();
      tokenFound(cancelToken(NOW, 100L, "3550.00"));

      CancelResult result = cancelWithToken();

      assertThat(result.stage()).isEqualTo(CancelStage.CANCELLED);
      assertThat(result.refundAmount().amount()).isEqualByComparingTo("3550.00");
      verify(flightService, never()).releaseSeats(anyLong(), anyInt());
    }

    @Test
    void tokenIsExpiredAtItsExpiryTimeAndNothingIsCancelled() {
      bookingFound();
      ConfirmationToken atExpiry = cancelToken(NOW, null, 100L, "3550.00");
      tokenFound(atExpiry);

      assertCode(this::cancelWithToken, ErrorCode.TOKEN_EXPIRED);
      assertThat(row.isCancelled()).isFalse();
      assertThat(atExpiry.getUsedAt()).isNull();
    }

    @Test
    void unknownTokenIsTokenInvalid() {
      bookingFound();
      when(tokens.findForUpdateByToken(TOKEN)).thenReturn(Optional.empty());

      assertCode(this::cancelWithToken, ErrorCode.TOKEN_INVALID);
    }

    @Test
    void tokenIssuedForAnotherBookingIsTokenInvalid() {
      bookingFound();
      tokenFound(cancelToken(null, 999L, "0.00"));

      assertCode(this::cancelWithToken, ErrorCode.TOKEN_INVALID);
      assertThat(row.isCancelled()).isFalse();
    }

    @Test
    void aBookTokenCannotCancelABooking() {
      bookingFound();
      tokenFound(bookToken(null, null));

      assertCode(this::cancelWithToken, ErrorCode.TOKEN_INVALID);
    }

    @Test
    void wrongReferenceOrEmailIsBookingNotFoundAndTheTokenIsNotRead() {
      when(bookings.findForUpdateByReferenceAndContactEmail(any(), any()))
          .thenReturn(Optional.empty());

      assertCode(this::cancelWithToken, ErrorCode.BOOKING_NOT_FOUND);
      verify(tokens, never()).findForUpdateByToken(any());
    }

    @Test
    void flightThatEnteredTheCutoffSinceTheFirstCallCannotBeCancelled() {
      row = booking(FareClass.ECONOMY_FLEX, flight(NOW.plus(Duration.ofMinutes(90)), "SCHEDULED"));
      bookingFound();
      when(flightService.isBeyondCutoff(row.getFare().getFlight())).thenReturn(false);
      ConfirmationToken token = cancelToken(null, 100L, "3550.00");
      tokenFound(token);

      assertCode(this::cancelWithToken, ErrorCode.CANCELLATION_NOT_ALLOWED);
      assertThat(row.isCancelled()).isFalse();
      assertThat(token.getUsedAt()).isNull();
      verify(flightService, never()).releaseSeats(anyLong(), anyInt());
    }

    @Test
    void aFreshTokenOnAnAlreadyCancelledBookingReturnsTheCancelledResultWithoutReleasingSeats() {
      row = cancelledBooking();
      bookingFound();
      ConfirmationToken token = cancelToken(null, 100L, "3550.00");
      tokenFound(token);

      CancelResult result = cancelWithToken();

      assertThat(result.stage()).isEqualTo(CancelStage.CANCELLED);
      verify(flightService, never()).releaseSeats(anyLong(), anyInt());
      assertThat(token.getUsedAt()).isEqualTo(NOW);
    }
  }
}
