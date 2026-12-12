package com.example.booking.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ClockConfig {

  /** The prompt tells the model today's date, and tests fix the clock to check it. */
  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }
}
