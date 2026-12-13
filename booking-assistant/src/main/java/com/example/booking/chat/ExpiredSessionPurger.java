package com.example.booking.chat;

import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.session.SessionService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes sessions whose {@code spring.ai.session.time-to-live} has passed, together with their
 * events. Spring AI only stores {@code expires_at}; nothing in the library reads it, so without
 * this job the messages, emails and tokens would stay in the database forever.
 *
 * <p>The library also does not check the expiry when it loads a session, so an expired session that
 * has not been purged yet is still replayed. That gap is at most one interval long, which is why
 * the default is one hour (plus a first run one minute after start-up). The expiry is fixed at the
 * first message (a later message does not extend it): a conversation older than the time-to-live
 * starts again from nothing.
 *
 * <p>Switched off with {@code app.session.purge.enabled=false}; {@code @EnableScheduling} sits on
 * this class, so no scheduler exists then either. Several instances may run the job at once: each
 * session is deleted by its id with the expiry checked in the DELETE, so the second instance
 * deletes nothing and fails nothing.
 */
@Component
@EnableScheduling
@ConditionalOnProperty(
    name = "app.session.purge.enabled",
    havingValue = "true",
    matchIfMissing = true)
class ExpiredSessionPurger {

  private static final Logger log = LoggerFactory.getLogger(ExpiredSessionPurger.class);

  private final SessionService sessions;
  private final Clock clock;

  ExpiredSessionPurger(SessionService sessions, Clock clock) {
    this.sessions = sessions;
    this.clock = clock;
  }

  /**
   * The first run is one minute after start-up: it clears what built up while the job was off, and
   * the application is fully started and serving by then.
   */
  @Scheduled(initialDelayString = "PT1M", fixedDelayString = "${app.session.purge.interval}")
  void purge() {
    int deleted = sessions.deleteExpiredSessions(clock.instant());
    log.info("session purge outcome=ok deleted={}", deleted);
  }
}
