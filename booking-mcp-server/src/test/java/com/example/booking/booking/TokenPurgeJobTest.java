package com.example.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.support.PostgresIntegrationTest;
import java.sql.Timestamp;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.test.annotation.DirtiesContext;

/**
 * The switch is on here (the test profile turns it off): the job bean exists and its run purges.
 * The scheduled method is called by hand, because the first scheduled run is a minute away and a
 * test must not wait for it.
 *
 * <p>@DirtiesContext closes this context after the class. Otherwise Spring caches it with its
 * scheduler alive, and a minute later the job could purge in the background during a later test
 * class and race its inserts and counts.
 */
@SpringBootTest(properties = "app.tokens.purge.enabled=true")
@DirtiesContext
class TokenPurgeJobTest extends PostgresIntegrationTest {

  @Autowired(required = false)
  TokenPurgeJob job;

  @Autowired ScheduledAnnotationBeanPostProcessor scheduler;

  @Test
  void theJobExistsWhenSwitchedOnAndItsRunPurgesOldTokens() {
    assertThat(job).isNotNull();
    jdbc.sql(
            """
            INSERT INTO confirmation_token (token, action, booking_id, quoted_amount, currency,
                                            created_at, expires_at)
            VALUES ('old', 'CANCEL', (SELECT min(id) FROM booking), 10.00, 'AED', :at, :at)
            """)
        .param("at", Timestamp.from(clock.instant().minus(Duration.ofDays(3))))
        .update();

    job.run();

    assertThat(jdbc.sql("SELECT count(*) FROM confirmation_token").query(Integer.class).single())
        .isZero();
  }

  @Test
  void theRunMethodIsScheduledWithTheConfiguredPauseAndAMinuteOfInitialDelay() {
    var tasks =
        scheduler.getScheduledTasks().stream()
            .map(task -> task.getTask())
            .filter(FixedDelayTask.class::isInstance)
            .map(FixedDelayTask.class::cast)
            // The runnable is wrapped by Spring; its toString names the method.
            .filter(task -> task.getRunnable().toString().endsWith("TokenPurgeJob.run"))
            .toList();

    assertThat(tasks).hasSize(1);
    assertThat(tasks.get(0).getIntervalDuration()).isEqualTo(Duration.ofHours(1));
    assertThat(tasks.get(0).getInitialDelayDuration()).isEqualTo(Duration.ofMinutes(1));
  }
}
