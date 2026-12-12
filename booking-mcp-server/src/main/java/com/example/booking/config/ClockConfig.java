package com.example.booking.config;

import java.time.Clock;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ClockConfig {

  /**
   * Services never call now() directly, so tests can fix the time. The clock ticks at 1 microsecond
   * because timestamptz keeps microseconds: the instant we return then equals the one we store, so
   * a repeated confirm or cancel gives identical timestamps.
   */
  @Bean
  Clock clock() {
    return Clock.tick(Clock.systemUTC(), Duration.ofNanos(1_000));
  }
}
