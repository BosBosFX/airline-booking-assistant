package com.example.booking.flight;

public record FareOffer(
    FareClass fareClass,
    boolean refundable,
    int seatsAvailable,
    Money pricePerPassenger,
    Money totalPrice) {}
