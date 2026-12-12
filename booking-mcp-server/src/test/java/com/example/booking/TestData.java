package com.example.booking;

import com.example.booking.booking.BookingRow;
import com.example.booking.config.BookingProperties;
import com.example.booking.flight.Fare;
import com.example.booking.flight.FareClass;
import com.example.booking.flight.Flight;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** Shared fixtures. "Now" is 2026-12-12 10:00 UTC; the sample flight leaves 8 days later. */
public final class TestData {

  public static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");
  public static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
  public static final BookingProperties PROPERTIES =
      new BookingProperties(Duration.ofMinutes(10), Duration.ofHours(2));

  public static final ZoneId AMSTERDAM = ZoneId.of("Europe/Amsterdam");
  public static final ZoneId LONDON = ZoneId.of("Europe/London");

  /** 08:30 in Amsterdam (+01:00), arriving 08:45 in London (Z). */
  public static final Instant DEPARTURE = Instant.parse("2026-12-20T07:30:00Z");

  private TestData() {}

  public static Flight flight() {
    return flight(DEPARTURE, "SCHEDULED");
  }

  public static Flight flight(Instant departure, String status) {
    return new Flight(
        1L,
        "AU101",
        "AMS",
        "LHR",
        departure,
        departure.plus(Duration.ofMinutes(75)),
        status,
        0,
        AMSTERDAM,
        LONDON);
  }

  public static Fare fare(FareClass fareClass, String price, int seats) {
    return new Fare(
        10L + fareClass.ordinal(),
        1L,
        fareClass,
        new BigDecimal(price),
        "EUR",
        fareClass != FareClass.ECONOMY_SAVER,
        seats);
  }

  /** A confirmed booking of one passenger on the sample flight. */
  public static BookingRow booking(FareClass fareClass, Flight flight) {
    boolean refundable = fareClass != FareClass.ECONOMY_SAVER;
    return new BookingRow(
        100L,
        "K7Q2ZP",
        "jane.doe@example.com",
        1,
        new BigDecimal("159.00"),
        "EUR",
        "CONFIRMED",
        null,
        NOW.minus(Duration.ofDays(1)),
        null,
        10L + fareClass.ordinal(),
        fareClass,
        refundable,
        flight);
  }
}
