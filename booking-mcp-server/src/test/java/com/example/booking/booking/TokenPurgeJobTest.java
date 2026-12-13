package com.example.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.support.PostgresIntegrationTest;
import java.sql.Timestamp;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * The switch is on here (the test profile turns it off): the job bean exists and its run purges.
 * The scheduled method is called by hand, because the first scheduled run is a minute away and a
 * test must not wait for it.
 */
@SpringBootTest(properties = "app.tokens.purge.enabled=true")
class TokenPurgeJobTest extends PostgresIntegrationTest {

  @Autowired(required = false)
  TokenPurgeJob job;

  @Test
  void theJobExistsWhenSwitchedOnAndItsRunPurgesOldTokens() {
    assertThat(job).isNotNull();
    jdbc.sql(
            """
            INSERT INTO confirmation_token (token, action, booking_id, quoted_amount, currency,
                                            created_at, expires_at)
            VALUES ('old', 'CANCEL', (SELECT min(id) FROM booking), 10.00, 'EUR', :at, :at)
            """)
        .param("at", Timestamp.from(clock.instant().minus(Duration.ofDays(3))))
        .update();

    job.run();

    assertThat(jdbc.sql("SELECT count(*) FROM confirmation_token").query(Integer.class).single())
        .isZero();
  }

  @Test
  void theRunMethodIsScheduledWithTheConfiguredPause() throws NoSuchMethodException {
    Scheduled scheduled =
        TokenPurgeJob.class.getDeclaredMethod("run").getAnnotation(Scheduled.class);

    assertThat(scheduled.fixedDelayString()).isEqualTo("${app.tokens.purge.interval}");
  }
}
