package com.example.booking.flight;

import java.math.BigDecimal;

public record Fare(
    long id,
    long flightId,
    FareClass fareClass,
    BigDecimal price,
    String currency,
    boolean refundable,
    int seatsAvailable) {}
