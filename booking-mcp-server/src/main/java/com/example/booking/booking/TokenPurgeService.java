package com.example.booking.booking;

import com.example.booking.config.TokenPurgeProperties;
import java.time.Clock;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deletes old confirmation tokens, so the table does not grow forever and tokens with booking
 * details do not linger. A separate small service instead of a method on BookingService: it has one
 * rule (the retention) and needs none of the booking collaborators.
 *
 * <p>Why a retention after the expiry and not "delete at expiry": confirm and cancel are idempotent
 * by token, so a used token replays its booking even after it expired (ADR 0003). Deleting a token
 * ends that replay, and a repeat after that gets TOKEN_INVALID. Keeping tokens for a day after
 * expiry is far longer than any client retry, and still bounds the table and the stored emails and
 * names to about a day of traffic.
 */
@Service
public class TokenPurgeService {

  private static final Logger log = LoggerFactory.getLogger(TokenPurgeService.class);

  private final ConfirmationTokenRepository tokens;
  private final TokenPurgeProperties properties;
  private final Clock clock;

  public TokenPurgeService(
      ConfirmationTokenRepository tokens, TokenPurgeProperties properties, Clock clock) {
    this.tokens = tokens;
    this.properties = properties;
    this.clock = clock;
  }

  /**
   * Deletes the tokens that expired more than the retention ago, used or not. A token that expired
   * exactly the retention ago is kept (strictly older only).
   *
   * @return how many tokens were deleted
   */
  @Transactional
  public int purgeOldTokens() {
    Instant cutoff = clock.instant().minus(properties.after());
    int deleted = tokens.deleteByExpiresAtBefore(cutoff);
    log.info("Purged {} confirmation tokens that expired before the retention cutoff", deleted);
    return deleted;
  }
}
