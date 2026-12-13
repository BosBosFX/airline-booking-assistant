package com.example.booking.booking;

import static com.example.booking.TestData.CLOCK;
import static com.example.booking.TestData.NOW;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.booking.config.TokenPurgeProperties;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/**
 * The purge rule with a fixed clock: the cutoff is now minus the retention. The repository is a
 * mock, so the strict "older than" comparison in the SQL is covered by TokenPurgeIntegrationTest.
 */
@ExtendWith(MockitoExtension.class)
class TokenPurgeServiceTest {

  private static final TokenPurgeProperties ONE_DAY =
      new TokenPurgeProperties(Duration.ofHours(24));

  @Mock ConfirmationTokenRepository tokens;

  @Test
  void purgeDeletesTokensThatExpiredBeforeNowMinusTheRetention() {
    when(tokens.deleteByExpiresAtBefore(Instant.parse("2026-12-11T10:00:00Z"))).thenReturn(3);

    int deleted = new TokenPurgeService(tokens, ONE_DAY, CLOCK).purgeOldTokens();

    assertThat(deleted).isEqualTo(3);
    verify(tokens).deleteByExpiresAtBefore(NOW.minus(Duration.ofHours(24)));
  }

  @Test
  void theCutoffFollowsTheConfiguredRetention() {
    TokenPurgeProperties twoHours = new TokenPurgeProperties(Duration.ofHours(2));

    new TokenPurgeService(tokens, twoHours, CLOCK).purgeOldTokens();

    verify(tokens).deleteByExpiresAtBefore(Instant.parse("2026-12-12T08:00:00Z"));
  }

  @Test
  void aZeroOrNegativeRetentionIsRejectedBecauseItWouldDeleteValidTokens() {
    assertThatThrownBy(() -> new TokenPurgeProperties(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TokenPurgeProperties(Duration.ofHours(-1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new TokenPurgeProperties(null))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
