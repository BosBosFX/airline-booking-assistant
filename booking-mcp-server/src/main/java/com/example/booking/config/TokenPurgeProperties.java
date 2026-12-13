package com.example.booking.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings of the confirmation-token purge. The switch ({@code enabled}) and the schedule ({@code
 * interval}) are read by the job itself; only the retention is a rule the service needs.
 *
 * @param after how long after its expiry a token is kept before the purge deletes it
 */
@ConfigurationProperties("app.tokens.purge")
public record TokenPurgeProperties(Duration after) {

  public TokenPurgeProperties {
    // A zero or negative retention would delete tokens that are still valid.
    if (after == null || after.isZero() || after.isNegative()) {
      throw new IllegalArgumentException("app.tokens.purge.after must be a positive duration");
    }
  }
}
