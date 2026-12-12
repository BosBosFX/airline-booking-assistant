package com.example.booking.booking;

import com.example.booking.flight.FareClass;
import com.example.booking.flight.FlightInfo;
import com.example.booking.flight.Money;
import java.time.Instant;
import java.util.List;

/** The "Booking" shape returned by get_booking and confirm_booking. */
public record BookingView(
    String reference,
    String status,
    FlightInfo flight,
    FareClass fareClass,
    boolean refundable,
    List<PassengerName> passengers,
    Money totalPrice,
    Money refundAmount,
    Instant createdAt) {}
