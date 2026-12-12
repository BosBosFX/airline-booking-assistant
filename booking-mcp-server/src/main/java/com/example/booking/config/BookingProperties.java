package com.example.booking.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Booking rules that are configuration, not code.
 *
 * @param tokenTtl how long a confirmation token is valid
 * @param cutoffBeforeDeparture no booking or cancellation later than this before departure
 */
@ConfigurationProperties("app.booking")
public record BookingProperties(Duration tokenTtl, Duration cutoffBeforeDeparture) {}
