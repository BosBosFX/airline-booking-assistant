package com.example.booking.booking;

import java.time.Instant;

public record PreparedBooking(
    String confirmationToken, Instant expiresAt, PreparedSummary summary, String nextStep) {}
