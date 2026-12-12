package com.example.booking.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ClockConfig {

  /** Services never call now() directly, so tests can fix the time. */
  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }
}
