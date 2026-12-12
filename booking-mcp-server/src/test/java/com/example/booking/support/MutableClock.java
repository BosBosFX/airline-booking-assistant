package com.example.booking.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A clock the test moves by hand. Services read the time only through the injected Clock, so a test
 * can expire a token by moving this forward instead of sleeping.
 */
public class MutableClock extends Clock {

  private final AtomicReference<Instant> now = new AtomicReference<>(Instant.EPOCH);
  private final ZoneId zone;

  public MutableClock() {
    this(ZoneOffset.UTC);
  }

  private MutableClock(ZoneId zone) {
    this.zone = zone;
  }

  public void set(Instant instant) {
    now.set(instant);
  }

  public void advance(Duration duration) {
    now.updateAndGet(instant -> instant.plus(duration));
  }

  @Override
  public Instant instant() {
    return now.get();
  }

  @Override
  public ZoneId getZone() {
    return zone;
  }

  /** A view with another zone that still follows this clock's time. */
  @Override
  public Clock withZone(ZoneId otherZone) {
    MutableClock parent = this;
    return new Clock() {
      @Override
      public ZoneId getZone() {
        return otherZone;
      }

      @Override
      public Clock withZone(ZoneId zone) {
        return parent.withZone(zone);
      }

      @Override
      public Instant instant() {
        return parent.instant();
      }
    };
  }
}
