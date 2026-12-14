package com.example.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.booking.error.BookingException;
import com.example.booking.error.ErrorCode;
import com.example.booking.flight.FareClass;
import com.example.booking.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** get_booking and list_bookings_by_email against the three seeded sample bookings. */
@SpringBootTest
class BookingLookupIntegrationTest extends PostgresIntegrationTest {

  @Autowired BookingService bookingService;

  @Test
  void getBookingWithReferenceAndEmailReturnsTheSeededBooking() {
    BookingView booking = bookingService.getBooking("K7Q2ZP", "jane.doe@example.com");

    assertThat(booking.reference()).isEqualTo("K7Q2ZP");
    assertThat(booking.status()).isEqualTo("CONFIRMED");
    assertThat(booking.flight().flightNumber()).isEqualTo("OX101");
    assertThat(booking.fareClass()).isEqualTo(FareClass.ECONOMY_SAVER);
    assertThat(booking.refundable()).isFalse();
    assertThat(booking.passengers()).containsExactly(new PassengerName("Jane", "Doe"));
    assertThat(booking.totalPrice().amount()).isEqualByComparingTo("2150.00");
    assertThat(booking.refundAmount()).isNull();
  }

  @Test
  void getBookingIgnoresTheCaseOfEmailAndReference() {
    BookingView booking = bookingService.getBooking("k7q2zp", "Jane.DOE@Example.com");

    assertThat(booking.reference()).isEqualTo("K7Q2ZP");
  }

  @Test
  void getBookingWithAWrongEmailIsBookingNotFound() {
    assertThatThrownBy(() -> bookingService.getBooking("K7Q2ZP", "someone.else@example.com"))
        .isInstanceOfSatisfying(
            BookingException.class,
            e -> assertThat(e.code()).isEqualTo(ErrorCode.BOOKING_NOT_FOUND));
  }

  @Test
  void aWrongReferenceGivesTheSameAnswerAsAWrongEmail() {
    Throwable wrongEmail =
        org.assertj.core.api.Assertions.catchThrowable(
            () -> bookingService.getBooking("K7Q2ZP", "someone.else@example.com"));
    Throwable wrongReference =
        org.assertj.core.api.Assertions.catchThrowable(
            () -> bookingService.getBooking("ZZZZZZ", "jane.doe@example.com"));

    assertThat(wrongReference).hasMessage(wrongEmail.getMessage());
  }

  @Test
  void aBookingWithTwoPassengersReturnsThemInOrder() {
    BookingView booking = bookingService.getBooking("R4T8WN", "john.roe@example.com");

    assertThat(booking.passengers())
        .containsExactly(new PassengerName("John", "Roe"), new PassengerName("Mary", "Roe"));
    assertThat(booking.totalPrice().amount()).isEqualByComparingTo("7100.00");
  }

  @Test
  void listBookingsWithEmailAndLastNameReturnsBothOfJanesBookingsByDeparture() {
    BookingList list = bookingService.listBookings("jane.doe@example.com", "Doe");

    assertThat(list.bookings())
        .extracting(BookingSummary::reference)
        .containsExactly("K7Q2ZP", "P9X3LM");
  }

  @Test
  void listBookingsIgnoresTheCaseOfTheLastName() {
    assertThat(bookingService.listBookings("JANE.DOE@example.com", "dOe").bookings()).hasSize(2);
  }

  @Test
  void listBookingsWithAWrongLastNameReturnsNothing() {
    assertThat(bookingService.listBookings("jane.doe@example.com", "Roe").bookings()).isEmpty();
  }

  @Test
  void listBookingsWithAnUnknownEmailReturnsNothing() {
    assertThat(bookingService.listBookings("nobody@example.com", "Doe").bookings()).isEmpty();
  }
}
