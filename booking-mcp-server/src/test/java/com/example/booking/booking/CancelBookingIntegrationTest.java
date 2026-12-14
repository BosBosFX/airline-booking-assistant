package com.example.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.example.booking.error.BookingException;
import com.example.booking.error.ErrorCode;
import com.example.booking.flight.FareClass;
import com.example.booking.support.PostgresIntegrationTest;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** cancel_booking: the two-call flow, refunds and seat release against the seeded bookings. */
@SpringBootTest
class CancelBookingIntegrationTest extends PostgresIntegrationTest {

  private static final String JANE = "jane.doe@example.com";
  private static final String SAVER = "K7Q2ZP"; // OX101 day +5, non-refundable, 2150.00
  private static final String FLEX = "P9X3LM"; // OX102 day +6, refundable, 3550.00

  @Autowired BookingService bookingService;

  @Test
  void firstCallQuotesTheRefundAndCancelsNothing() {
    CancelResult quote = bookingService.cancelBooking(SAVER, JANE, null);

    assertThat(quote.stage()).isEqualTo(CancelStage.CONFIRMATION_REQUIRED);
    assertThat(quote.confirmationToken()).hasSize(43);
    assertThat(quote.expiresAt()).isEqualTo(clock.instant().plus(Duration.ofMinutes(10)));
    assertThat(bookingService.getBooking(SAVER, JANE).status()).isEqualTo("CONFIRMED");
    assertThat(seatsAvailable("OX101", 5, FareClass.ECONOMY_SAVER)).isEqualTo(5);
  }

  @Test
  void cancellingASaverFareRefundsNothingAndReleasesTheSeat() {
    CancelResult quote = bookingService.cancelBooking(SAVER, JANE, null);
    assertThat(quote.refundAmount().amount()).isEqualByComparingTo("0.00");

    CancelResult done = bookingService.cancelBooking(SAVER, JANE, quote.confirmationToken());

    assertThat(done.stage()).isEqualTo(CancelStage.CANCELLED);
    assertThat(done.refundAmount().amount()).isEqualByComparingTo("0.00");
    assertThat(done.cancelledAt()).isEqualTo(clock.instant());
    assertThat(done.confirmationToken()).isNull();
    BookingView booking = bookingService.getBooking(SAVER, JANE);
    assertThat(booking.status()).isEqualTo("CANCELLED");
    assertThat(booking.refundAmount().amount()).isEqualByComparingTo("0.00");
    assertThat(seatsAvailable("OX101", 5, FareClass.ECONOMY_SAVER)).isEqualTo(6);
  }

  @Test
  void cancellingAFlexFareRefundsTheFullPriceAndReleasesTheSeat() {
    CancelResult quote = bookingService.cancelBooking(FLEX, JANE, null);
    assertThat(quote.refundAmount().amount()).isEqualByComparingTo("3550.00");
    assertThat(seatsAvailable("OX102", 6, FareClass.ECONOMY_FLEX)).isEqualTo(7);

    CancelResult done = bookingService.cancelBooking(FLEX, JANE, quote.confirmationToken());

    assertThat(done.refundAmount().amount()).isEqualByComparingTo("3550.00");
    assertThat(bookingService.getBooking(FLEX, JANE).refundAmount().amount())
        .isEqualByComparingTo("3550.00");
    assertThat(seatsAvailable("OX102", 6, FareClass.ECONOMY_FLEX)).isEqualTo(8);
  }

  @Test
  void cancellingATwoPassengerBookingReleasesBothSeats() {
    String email = "john.roe@example.com";
    CancelResult quote = bookingService.cancelBooking("R4T8WN", email, null);
    assertThat(seatsAvailable("OX111", 3, FareClass.ECONOMY_FLEX)).isEqualTo(6);

    bookingService.cancelBooking("R4T8WN", email, quote.confirmationToken());

    assertThat(seatsAvailable("OX111", 3, FareClass.ECONOMY_FLEX)).isEqualTo(8);
  }

  @Test
  void repeatingTheSecondCallWithTheSameTokenReturnsTheSameResultAndReleasesSeatsOnce() {
    CancelResult quote = bookingService.cancelBooking(FLEX, JANE, null);
    CancelResult first = bookingService.cancelBooking(FLEX, JANE, quote.confirmationToken());

    CancelResult again = bookingService.cancelBooking(FLEX, JANE, quote.confirmationToken());

    assertThat(again).isEqualTo(first);
    assertThat(seatsAvailable("OX102", 6, FareClass.ECONOMY_FLEX)).isEqualTo(8);
  }

  @Test
  void firstCallOnACancelledBookingIsBookingAlreadyCancelled() {
    CancelResult quote = bookingService.cancelBooking(SAVER, JANE, null);
    bookingService.cancelBooking(SAVER, JANE, quote.confirmationToken());

    BookingException error = failureOf(() -> bookingService.cancelBooking(SAVER, JANE, null));

    assertThat(error.code()).isEqualTo(ErrorCode.BOOKING_ALREADY_CANCELLED);
  }

  @Test
  void anExpiredCancelTokenIsRejectedAndTheBookingStaysConfirmed() {
    CancelResult quote = bookingService.cancelBooking(FLEX, JANE, null);
    moveClockForward(Duration.ofMinutes(10));

    BookingException error =
        failureOf(() -> bookingService.cancelBooking(FLEX, JANE, quote.confirmationToken()));

    assertThat(error.code()).isEqualTo(ErrorCode.TOKEN_EXPIRED);
    assertThat(bookingService.getBooking(FLEX, JANE).status()).isEqualTo("CONFIRMED");
    assertThat(seatsAvailable("OX102", 6, FareClass.ECONOMY_FLEX)).isEqualTo(7);
  }

  @Test
  void aCancelTokenOfAnotherBookingIsTokenInvalid() {
    CancelResult quoteForSaver = bookingService.cancelBooking(SAVER, JANE, null);

    BookingException error =
        failureOf(
            () -> bookingService.cancelBooking(FLEX, JANE, quoteForSaver.confirmationToken()));

    assertThat(error.code()).isEqualTo(ErrorCode.TOKEN_INVALID);
    assertThat(bookingService.getBooking(FLEX, JANE).status()).isEqualTo("CONFIRMED");
  }

  @Test
  void aBookTokenCannotCancelABooking() {
    PreparedBooking prepared =
        bookingService.prepareBooking(
            "OX101",
            day(1),
            FareClass.ECONOMY_SAVER,
            List.of(new PassengerName("Jane", "Doe")),
            JANE);

    BookingException error =
        failureOf(() -> bookingService.cancelBooking(SAVER, JANE, prepared.confirmationToken()));

    assertThat(error.code()).isEqualTo(ErrorCode.TOKEN_INVALID);
  }

  @Test
  void cancelWithAWrongEmailIsBookingNotFound() {
    BookingException error =
        failureOf(() -> bookingService.cancelBooking(SAVER, "someone.else@example.com", null));

    assertThat(error.code()).isEqualTo(ErrorCode.BOOKING_NOT_FOUND);
  }

  @Test
  void cancelInsideTheCutoffBeforeDepartureIsNotAllowed() {
    moveClockTo(departureOf("OX101", 5).minus(Duration.ofHours(1)));

    BookingException error = failureOf(() -> bookingService.cancelBooking(SAVER, JANE, null));

    assertThat(error.code()).isEqualTo(ErrorCode.CANCELLATION_NOT_ALLOWED);
  }

  private static BookingException failureOf(Runnable action) {
    return catchThrowableOfType(BookingException.class, action::run);
  }
}
