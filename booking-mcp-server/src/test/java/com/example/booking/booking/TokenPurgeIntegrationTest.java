package com.example.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.support.PostgresIntegrationTest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The purge against Postgres: which tokens go, which stay, and that bookings are not touched. The
 * clock stands still, so every expiry below is an exact offset from "now" and the boundary is
 * tested to the microsecond. The default retention (24 h) comes from application.yml.
 */
@SpringBootTest
class TokenPurgeIntegrationTest extends PostgresIntegrationTest {

  private static final Duration RETENTION = Duration.ofHours(24);

  @Autowired TokenPurgeService purgeService;

  @Autowired(required = false)
  TokenPurgeJob job;

  @Test
  void deletesUsedAndUnusedTokensThatExpiredBeyondTheRetention() {
    Instant tooOld = clock.instant().minus(RETENTION).minusSeconds(1);
    insertBookToken("old-unused", tooOld, false);
    insertBookToken("old-used", tooOld, true);
    insertCancelToken("old-cancel", tooOld, false);

    int deleted = purgeService.purgeOldTokens();

    assertThat(deleted).isEqualTo(3);
    assertThat(remainingTokens()).isEmpty();
  }

  @Test
  void keepsTokensInsideTheRetentionAndTokensThatAreStillValid() {
    Instant now = clock.instant();
    insertBookToken("expired-an-hour-ago-used", now.minus(Duration.ofHours(1)), true);
    insertBookToken("expired-just-now", now, false);
    insertBookToken("still-valid", now.plus(Duration.ofMinutes(10)), false);

    int deleted = purgeService.purgeOldTokens();

    assertThat(deleted).isZero();
    assertThat(remainingTokens())
        .containsExactlyInAnyOrder("expired-an-hour-ago-used", "expired-just-now", "still-valid");
  }

  @Test
  void aTokenThatExpiredExactlyTheRetentionAgoIsKeptButOneMicrosecondOlderGoes() {
    Instant boundary = clock.instant().minus(RETENTION);
    insertBookToken("at-the-boundary", boundary, false);
    insertBookToken("one-microsecond-older", boundary.minus(Duration.ofNanos(1_000)), false);

    int deleted = purgeService.purgeOldTokens();

    assertThat(deleted).isEqualTo(1);
    assertThat(remainingTokens()).containsExactly("at-the-boundary");
  }

  @Test
  void onlyTheOldTokensGoAndTheCountIsTheNumberDeleted() {
    Instant tooOld = clock.instant().minus(RETENTION).minusSeconds(1);
    insertBookToken("old-1", tooOld, false);
    insertBookToken("old-2", tooOld.minus(Duration.ofDays(30)), true);
    insertBookToken("fresh", clock.instant().plusSeconds(60), false);

    assertThat(purgeService.purgeOldTokens()).isEqualTo(2);
    assertThat(remainingTokens()).containsExactly("fresh");
    assertThat(purgeService.purgeOldTokens()).isZero(); // running it again is harmless
  }

  @Test
  void bookingsAndSeatsAreUntouchedWhenTheirTokensArePurged() {
    long bookingsBefore = countBookings();
    int seatsBefore = totalSeats();
    Instant tooOld = clock.instant().minus(RETENTION).minusSeconds(1);
    insertBookToken("used-and-old", tooOld, true); // points to a booking
    insertCancelToken("cancel-and-old", tooOld, true); // points to a booking

    purgeService.purgeOldTokens();

    assertThat(remainingTokens()).isEmpty();
    assertThat(countBookings()).isEqualTo(bookingsBefore);
    assertThat(totalSeats()).isEqualTo(seatsBefore);
  }

  @Test
  void theScheduledJobDoesNotExistInTheTestProfile() {
    // Otherwise a background purge could run between the steps of another test.
    assertThat(job).isNull();
  }

  private List<String> remainingTokens() {
    return jdbc.sql("SELECT token FROM confirmation_token").query(String.class).list();
  }

  private int totalSeats() {
    return jdbc.sql("SELECT sum(seats_available) FROM fare").query(Integer.class).single();
  }

  /** A BOOK token; a used one points to a seeded booking, as the table's CHECK requires. */
  private void insertBookToken(String token, Instant expiresAt, boolean used) {
    jdbc.sql(
            """
            INSERT INTO confirmation_token
              (token, action, fare_id, booking_id, contact_email, passengers, passenger_count,
               quoted_amount, currency, created_at, expires_at, used_at)
            VALUES (:token, 'BOOK', (SELECT min(id) FROM fare),
                    CASE WHEN :used THEN (SELECT min(id) FROM booking) END,
                    'purge.test@example.com', CAST('[{"firstName":"Ada","lastName":"Lovelace"}]' AS jsonb), 1,
                    2150.00, 'AED', :createdAt, :expiresAt, CASE WHEN :used THEN CAST(:expiresAt AS timestamptz) END)
            """)
        .param("token", token)
        .param("used", used)
        .param("createdAt", Timestamp.from(expiresAt.minus(Duration.ofMinutes(10))))
        .param("expiresAt", Timestamp.from(expiresAt))
        .update();
  }

  private void insertCancelToken(String token, Instant expiresAt, boolean used) {
    jdbc.sql(
            """
            INSERT INTO confirmation_token
              (token, action, booking_id, quoted_amount, currency, created_at, expires_at, used_at)
            VALUES (:token, 'CANCEL', (SELECT min(id) FROM booking), 10.00, 'AED',
                    :createdAt, :expiresAt, CASE WHEN :used THEN CAST(:expiresAt AS timestamptz) END)
            """)
        .param("token", token)
        .param("used", used)
        .param("createdAt", Timestamp.from(expiresAt.minus(Duration.ofMinutes(10))))
        .param("expiresAt", Timestamp.from(expiresAt))
        .update();
  }
}
