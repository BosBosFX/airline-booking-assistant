package com.example.booking;

import com.example.booking.booking.Booking;
import com.example.booking.booking.PassengerName;
import com.example.booking.config.BookingProperties;
import com.example.booking.flight.Airport;
import com.example.booking.flight.Fare;
import com.example.booking.flight.FareClass;
import com.example.booking.flight.Flight;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Shared fixtures. "Now" is 2026-12-12 10:00 UTC; the sample flight leaves 8 days later. Entities
 * get their ids from the database, so the fixtures set them by reflection.
 */
public final class TestData {

  public static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");
  public static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
  public static final BookingProperties PROPERTIES =
      new BookingProperties(Duration.ofMinutes(10), Duration.ofHours(2));

  public static final ZoneId DUBAI = ZoneId.of("Asia/Dubai");
  public static final ZoneId LONDON = ZoneId.of("Europe/London");

  public static final Airport DXB = new Airport("DXB", DUBAI);
  public static final Airport LHR = new Airport("LHR", LONDON);

  /** 14:30 in Dubai (+04:00), arriving 18:10 in London (Z) after 460 minutes. */
  public static final Instant DEPARTURE = Instant.parse("2026-12-20T10:30:00Z");

  private TestData() {}

  public static Flight flight() {
    return flight(DEPARTURE, "SCHEDULED");
  }

  public static Flight flight(Instant departure, String status) {
    return flight(1L, "OX101", departure, status, 0);
  }

  public static Flight flight(
      long id, String number, Instant departure, String status, int delayMinutes) {
    Flight flight =
        new Flight(
            number,
            DXB,
            LHR,
            departure,
            departure.plus(Duration.ofMinutes(460)),
            status,
            delayMinutes);
    return withId(flight, id);
  }

  /** A fare on the sample flight. */
  public static Fare fare(FareClass fareClass, String price, int seats) {
    return fare(flight(), fareClass, price, seats);
  }

  public static Fare fare(Flight flight, FareClass fareClass, String price, int seats) {
    Fare fare =
        new Fare(
            flight,
            fareClass,
            new BigDecimal(price),
            "AED",
            fareClass != FareClass.ECONOMY_SAVER,
            seats);
    return withId(fare, 10L + fareClass.ordinal());
  }

  /** A confirmed booking of one passenger (Jane Doe) on the sample flight. */
  public static Booking booking(FareClass fareClass, Flight flight) {
    Fare fare = fare(flight, fareClass, "3550.00", 5);
    Booking booking =
        new Booking(
            "K7Q2ZP",
            fare,
            "jane.doe@example.com",
            new BigDecimal("3550.00"),
            "AED",
            NOW.minus(Duration.ofDays(1)),
            List.of(new PassengerName("Jane", "Doe")));
    return withId(booking, 100L);
  }

  /** The same booking, already cancelled by an earlier call. */
  public static Booking cancelledBooking() {
    Booking booking = booking(FareClass.ECONOMY_FLEX, flight());
    booking.cancel(NOW, new BigDecimal("3550.00"));
    return booking;
  }

  private static <T> T withId(T entity, long id) {
    ReflectionTestUtils.setField(entity, "id", id);
    return entity;
  }
}
