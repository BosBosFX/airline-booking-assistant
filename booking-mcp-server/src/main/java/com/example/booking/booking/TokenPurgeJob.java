package com.example.booking.booking;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs the token purge on a schedule. Only a trigger: the rule is in TokenPurgeService.
 *
 * <p>{@code @EnableScheduling} sits here, not on the application class, so when the job is switched
 * off ({@code app.tokens.purge.enabled=false}, as in the tests) no scheduler exists at all. Several
 * server instances may run this at the same time: the DELETE is idempotent, so the worst case is
 * one instance deleting 0 rows.
 *
 * <p>The first run is one minute after start, so an instance that is restarted often still purges;
 * after that it waits {@code interval} between the end of one run and the start of the next.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(
    name = "app.tokens.purge.enabled",
    havingValue = "true",
    matchIfMissing = true)
class TokenPurgeJob {

  private final TokenPurgeService purgeService;

  TokenPurgeJob(TokenPurgeService purgeService) {
    this.purgeService = purgeService;
  }

  @Scheduled(initialDelayString = "PT1M", fixedDelayString = "${app.tokens.purge.interval}")
  void run() {
    purgeService.purgeOldTokens();
  }
}
