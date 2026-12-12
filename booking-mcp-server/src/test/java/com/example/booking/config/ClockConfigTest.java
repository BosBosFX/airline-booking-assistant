package com.example.booking.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import org.junit.jupiter.api.Test;

class ClockConfigTest {

  /** timestamptz stores microseconds; a finer instant would differ from what a re-read returns. */
  @Test
  void theRealClockNeverReturnsSubMicrosecondPrecision() {
    Clock clock = new ClockConfig().clock();

    for (int i = 0; i < 1000; i++) {
      assertThat(clock.instant().getNano() % 1000).isZero();
    }
  }
}
