package com.example.booking.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.McpBackedIntegrationTest;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

/**
 * The session time-to-live (ExpiredSessionPurger). Spring AI stores {@code expires_at} but never
 * deletes on it, so the purge job is what keeps emails and tokens from staying in the database. The
 * test profile switches the job off; this class switches it on and calls {@code purge()} itself, so
 * no timer can delete a session in the middle of a test (the first scheduled run is a minute after
 * start, and the context is closed after the class).
 */
// The live scheduler must not outlive this class: with the fixed test clock a late run could
// delete sessions of other tests.
@DirtiesContext
@TestPropertySource(properties = "app.session.purge.enabled=true")
class ExpiredSessionPurgeIntegrationTest extends McpBackedIntegrationTest {

  @Autowired ExpiredSessionPurger purger;
  @Autowired ScheduledAnnotationBeanPostProcessor scheduler;
  @Autowired Clock clock;

  private void say(String conversationId, String message) throws Exception {
    mockMvc
        .perform(
            post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"conversationId\":\"%s\",\"message\":\"%s\"}"
                        .formatted(conversationId, message)))
        .andExpect(status().isOk());
  }

  /** Sets the expiry relative to the injected clock, the one the job compares against. */
  private void expireIn(String conversationId, Duration fromNow) {
    // The column is a UTC timestamp without a time zone (V1__session_memory.sql).
    LocalDateTime expiresAt =
        LocalDateTime.ofInstant(clock.instant().plus(fromNow), ZoneOffset.UTC);
    jdbc.sql("UPDATE ai_session SET expires_at = :at WHERE id = :id")
        .param("at", expiresAt)
        .param("id", conversationId)
        .update();
  }

  private int sessionRows(String conversationId) {
    return jdbc.sql("SELECT count(*) FROM ai_session WHERE id = :id")
        .param("id", conversationId)
        .query(Integer.class)
        .single();
  }

  @Test
  void anExpiredSessionIsDeletedWithItsMessagesAndALiveOneIsKept() throws Exception {
    String expired = UUID.randomUUID().toString();
    String live = UUID.randomUUID().toString();
    say(expired, "my email is old@example.com");
    say(live, "my email is new@example.com");
    expireIn(expired, Duration.ofHours(-1));
    expireIn(live, Duration.ofDays(1));
    assertThat(storedEvents(expired)).isPositive();

    purger.purge();

    assertThat(sessionRows(expired)).isZero();
    assertThat(storedEvents(expired)).isZero();
    assertThat(sessionRows(live)).isOne();
    assertThat(storedEvents(live)).isPositive();
  }

  @Test
  void aPurgedConversationIdStartsAnEmptyConversation() throws Exception {
    String id = UUID.randomUUID().toString();
    say(id, "my email is old@example.com");
    expireIn(id, Duration.ofHours(-1));
    purger.purge();

    say(id, "hello again");

    assertThat(model.lastPrompt().getInstructions())
        .filteredOn(m -> m.getMessageType() == MessageType.USER)
        .singleElement()
        // The RAG advisor appends its policy context to the user text.
        .satisfies(m -> assertThat(m.getText()).startsWith("hello again"));
    assertThat(model.lastPrompt().getContents()).doesNotContain("old@example.com");
    assertThat(
            jdbc.sql("SELECT count(*) FROM ai_session_event WHERE message_content LIKE :text")
                .param("text", "%old@example.com%")
                .query(Integer.class)
                .single())
        .isZero();
  }

  /**
   * Not a wish but the reason the job runs hourly: Spring AI 2.1 loads a session without checking
   * its expiry. If an upgrade starts to filter, this fails, and the interval can be reconsidered.
   */
  @Test
  void anExpiredSessionIsStillReplayedUntilThePurgeRuns() throws Exception {
    String id = UUID.randomUUID().toString();
    say(id, "my email is old@example.com");
    expireIn(id, Duration.ofHours(-1));

    say(id, "hello again");

    assertThat(model.lastPrompt().getContents()).contains("old@example.com");
  }

  @Test
  void theJobIsScheduledWithTheConfiguredFixedDelayAndAOneMinuteFirstRunDelay() {
    var tasks =
        scheduler.getScheduledTasks().stream()
            .map(task -> task.getTask())
            .filter(FixedDelayTask.class::isInstance)
            .map(FixedDelayTask.class::cast)
            // The runnable is wrapped by Spring; its toString names the method.
            .filter(task -> task.getRunnable().toString().endsWith("ExpiredSessionPurger.purge"))
            .toList();

    assertThat(tasks)
        .singleElement()
        .satisfies(task -> {
          assertThat(task.getIntervalDuration()).isEqualTo(Duration.ofHours(1));
          assertThat(task.getInitialDelayDuration()).isEqualTo(Duration.ofMinutes(1));
        });
  }
}
