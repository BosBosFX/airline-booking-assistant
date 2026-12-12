package com.example.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.example.booking.error.BookingException;
import com.example.booking.error.ErrorCode;
import com.example.booking.flight.FareClass;
import com.example.booking.support.PostgresIntegrationTest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** prepare_booking and confirm_booking: the token life cycle and the seat inventory in Postgres. */
@SpringBootTest
class BookingConfirmIntegrationTest extends PostgresIntegrationTest {

  private static final String EMAIL = "new.customer@example.com";
  private static final List<PassengerName> ONE = List.of(new PassengerName("Ada", "Lovelace"));

  @Autowired BookingService bookingService;

  @Test
  void prepareStoresAnUnusedTokenAndHoldsNoSeats() {
    PreparedBooking prepared = prepareSaver(ONE);

    assertThat(prepared.confirmationToken()).hasSize(43);
    assertThat(prepared.expiresAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(10)));
    assertThat(prepared.summary().totalPrice().amount()).isEqualByComparingTo("89.00");
    assertThat(usedAt(prepared.confirmationToken())).isNull();
    assertThat(seatsAvailable("AU101", 1, FareClass.ECONOMY_SAVER)).isEqualTo(6);
    assertThat(countBookings()).isEqualTo(3);
  }

  @Test
  void confirmCreatesTheBookingTakesTheSeatAndMarksTheTokenUsedWithItsBooking() {
    PreparedBooking prepared = prepareSaver(ONE);

    BookingView booking = bookingService.confirmBooking(prepared.confirmationToken());

    assertThat(booking.reference()).matches("[A-HJ-NP-Z2-9]{6}");
    assertThat(booking.status()).isEqualTo("CONFIRMED");
    assertThat(booking.passengers()).isEqualTo(ONE);
    assertThat(booking.totalPrice().amount()).isEqualByComparingTo("89.00");
    assertThat(seatsAvailable("AU101", 1, FareClass.ECONOMY_SAVER)).isEqualTo(5);
    assertThat(usedAt(prepared.confirmationToken())).isEqualTo(clock.instant());
    assertThat(bookingIdOfToken(prepared.confirmationToken())).isEqualTo(idOf(booking.reference()));
    assertThat(bookingService.getBooking(booking.reference(), EMAIL).reference())
        .isEqualTo(booking.reference());
  }

  @Test
  void confirmTakesOneSeatPerPassenger() {
    PreparedBooking prepared =
        prepareSaver(
            List.of(new PassengerName("Ada", "Lovelace"), new PassengerName("Bob", "Lee")));

    bookingService.confirmBooking(prepared.confirmationToken());

    assertThat(seatsAvailable("AU101", 1, FareClass.ECONOMY_SAVER)).isEqualTo(4);
  }

  @Test
  void confirmingTheSameTokenAgainReturnsTheSameBookingWithoutTakingMoreSeats() {
    PreparedBooking prepared = prepareSaver(ONE);
    BookingView first = bookingService.confirmBooking(prepared.confirmationToken());

    BookingView second = bookingService.confirmBooking(prepared.confirmationToken());

    assertThat(second.reference()).isEqualTo(first.reference());
    assertThat(second.createdAt()).isEqualTo(first.createdAt());
    assertThat(countBookings()).isEqualTo(4);
    assertThat(seatsAvailable("AU101", 1, FareClass.ECONOMY_SAVER)).isEqualTo(5);
  }

  @Test
  void confirmingAUsedTokenAfterItsExpiryStillReturnsTheBooking() {
    PreparedBooking prepared = prepareSaver(ONE);
    BookingView first = bookingService.confirmBooking(prepared.confirmationToken());

    moveClockForward(Duration.ofHours(1));

    assertThat(bookingService.confirmBooking(prepared.confirmationToken()).reference())
        .isEqualTo(first.reference());
  }

  @Test
  void confirmWithAnExpiredTokenIsRejectedAndNothingChanges() {
    PreparedBooking prepared = prepareSaver(ONE);
    moveClockForward(Duration.ofMinutes(10)); // the token is valid only before its expiry time

    BookingException error =
        failureOf(() -> bookingService.confirmBooking(prepared.confirmationToken()));

    assertThat(error.code()).isEqualTo(ErrorCode.TOKEN_EXPIRED);
    assertThat(usedAt(prepared.confirmationToken())).isNull();
    assertThat(seatsAvailable("AU101", 1, FareClass.ECONOMY_SAVER)).isEqualTo(6);
    assertThat(countBookings()).isEqualTo(3);
  }

  @Test
  void confirmJustBeforeExpiryStillWorks() {
    PreparedBooking prepared = prepareSaver(ONE);
    moveClockForward(Duration.ofMinutes(10).minusSeconds(1));

    assertThat(bookingService.confirmBooking(prepared.confirmationToken()).status())
        .isEqualTo("CONFIRMED");
  }

  @Test
  void confirmWithAnUnknownTokenIsTokenInvalid() {
    BookingException error = failureOf(() -> bookingService.confirmBooking("x".repeat(43)));

    assertThat(error.code()).isEqualTo(ErrorCode.TOKEN_INVALID);
  }

  @Test
  void confirmWithACancelTokenIsTokenInvalid() {
    CancelResult cancel = bookingService.cancelBooking("K7Q2ZP", "jane.doe@example.com", null);

    BookingException error =
        failureOf(() -> bookingService.confirmBooking(cancel.confirmationToken()));

    assertThat(error.code()).isEqualTo(ErrorCode.TOKEN_INVALID);
  }

  @Test
  void whenTheSeatIsGoneAtConfirmTheBookingFailsAndTheTokenStaysUnused() {
    // Business on day +3 has exactly one seat. Two people prepared; the first one confirms.
    PreparedBooking first = prepareBusinessDay3("Ada", "Lovelace");
    PreparedBooking second = prepareBusinessDay3("Bob", "Lee");
    bookingService.confirmBooking(first.confirmationToken());

    BookingException error =
        failureOf(() -> bookingService.confirmBooking(second.confirmationToken()));

    assertThat(error.code()).isEqualTo(ErrorCode.NOT_ENOUGH_SEATS);
    assertThat(usedAt(second.confirmationToken())).isNull();
    assertThat(seatsAvailable("AU101", 3, FareClass.BUSINESS)).isZero();
    assertThat(countBookings()).isEqualTo(4);
  }

  @Test
  void aFailedConfirmRollsBackEverythingItDid() {
    PreparedBooking prepared =
        prepareSaver(
            List.of(new PassengerName("Ada", "Lovelace"), new PassengerName("Bob", "Lee")));
    // Someone else buys seats after prepare: 1 is left, but this booking needs 2.
    jdbc.sql(
            """
            UPDATE fare SET seats_available = 1
            WHERE fare_class = 'ECONOMY_SAVER' AND flight_id =
              (SELECT id FROM flight WHERE flight_number = 'AU101'
                 AND CAST(departure_time AT TIME ZONE 'Europe/Amsterdam' AS date) = :day)
            """)
        .param("day", seedDay.plusDays(1))
        .update();

    BookingException error =
        failureOf(() -> bookingService.confirmBooking(prepared.confirmationToken()));

    assertThat(error.code()).isEqualTo(ErrorCode.NOT_ENOUGH_SEATS);
    assertThat(seatsAvailable("AU101", 1, FareClass.ECONOMY_SAVER)).isEqualTo(1);
    assertThat(usedAt(prepared.confirmationToken())).isNull();
    assertThat(countBookings()).isEqualTo(3);
  }

  @Test
  void prepareForMorePassengersThanSeatsIsNotEnoughSeats() {
    BookingException error =
        failureOf(() ->
            bookingService.prepareBooking(
                "AU101",
                day(3),
                FareClass.BUSINESS,
                List.of(new PassengerName("Ada", "Lovelace"), new PassengerName("Bob", "Lee")),
                EMAIL));

    assertThat(error.code()).isEqualTo(ErrorCode.NOT_ENOUGH_SEATS);
  }

  @Test
  void confirmFailsWhenTheFlightEntersTheBookingCutoffAfterPrepare() {
    Instant departure = departureOf("AU101", 1);
    moveClockTo(departure.minus(Duration.ofHours(2)).minus(Duration.ofMinutes(5)));
    PreparedBooking prepared = prepareSaver(ONE);
    moveClockForward(Duration.ofMinutes(6)); // inside the 2 h cutoff, token still valid

    BookingException error =
        failureOf(() -> bookingService.confirmBooking(prepared.confirmationToken()));

    assertThat(error.code()).isEqualTo(ErrorCode.FLIGHT_NOT_BOOKABLE);
    assertThat(usedAt(prepared.confirmationToken())).isNull();
    assertThat(seatsAvailable("AU101", 1, FareClass.ECONOMY_SAVER)).isEqualTo(6);
  }

  @Test
  void prepareForTheCancelledFlightIsNotBookable() {
    BookingException error =
        failureOf(() ->
            bookingService.prepareBooking("AU201", day(0), FareClass.ECONOMY_SAVER, ONE, EMAIL));

    assertThat(error.code()).isEqualTo(ErrorCode.FLIGHT_NOT_BOOKABLE);
  }

  @Test
  void prepareForAnUnknownFlightDateIsFlightNotFound() {
    BookingException error =
        failureOf(() ->
            bookingService.prepareBooking("AU101", day(4), FareClass.ECONOMY_SAVER, ONE, EMAIL));

    assertThat(error.code()).isEqualTo(ErrorCode.FLIGHT_NOT_FOUND);
  }

  private PreparedBooking prepareSaver(List<PassengerName> passengers) {
    return bookingService.prepareBooking(
        "AU101", day(1), FareClass.ECONOMY_SAVER, passengers, EMAIL);
  }

  private PreparedBooking prepareBusinessDay3(String first, String last) {
    return bookingService.prepareBooking(
        "AU101", day(3), FareClass.BUSINESS, List.of(new PassengerName(first, last)), EMAIL);
  }

  private static BookingException failureOf(Runnable action) {
    return catchThrowableOfType(BookingException.class, action::run);
  }

  /** Null while the token is unused. */
  private Instant usedAt(String token) {
    return jdbc.sql("SELECT used_at FROM confirmation_token WHERE token = :token")
        .param("token", token)
        .query((rs, row) -> {
          Timestamp usedAt = rs.getTimestamp("used_at");
          return usedAt == null ? null : usedAt.toInstant();
        })
        .list()
        .get(0);
  }

  private Long bookingIdOfToken(String token) {
    return jdbc.sql("SELECT booking_id FROM confirmation_token WHERE token = :token")
        .param("token", token)
        .query(Long.class)
        .single();
  }

  private long idOf(String reference) {
    return jdbc.sql("SELECT id FROM booking WHERE reference = :reference")
        .param("reference", reference)
        .query(Long.class)
        .single();
  }
}
