package com.example.booking.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.support.LostAnswerProxy;
import com.example.booking.support.RealMcpServerSupport;
import com.example.booking.support.RealStack;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The reason confirm_booking is on the retry allow-list: when the first attempt reached the real
 * server and only the answer was lost, the second attempt returns the same booking. The assistant
 * talks to the server through a proxy that loses the answer of the first confirm, after the server
 * has booked.
 */
class ConfirmRetryIT extends RealMcpServerSupport {

  private static final LostAnswerProxy PROXY = new LostAnswerProxy(SERVER.url());

  private static final String EMAIL = "confirm.retry@example.com";

  @DynamicPropertySource
  static void realStack(DynamicPropertyRegistry registry) {
    RealStack.register(registry);
    // Replaces the server URL that RealStack just registered: the last add of a name wins.
    registry.add("spring.ai.mcp.client.streamable-http.connections.booking.url", PROXY::url);
  }

  @BeforeEach
  void resetProxy() {
    PROXY.reset();
  }

  @AfterAll
  static void stopProxy() {
    PROXY.close();
  }

  @Test
  void aConfirmWhoseAnswerWasLostIsRetriedAndStillGivesOneBooking() throws Exception {
    String conversation = UUID.randomUUID().toString();
    model
        .thenCallTool(
            "call-1",
            "prepare_booking",
            json(
                Map.of(
                    "flightNumber",
                    "OX101",
                    "date",
                    LocalDate.now(ZoneOffset.UTC).plusDays(14).toString(),
                    "fareClass",
                    "ECONOMY_FLEX",
                    "passengers",
                    List.of(Map.of("firstName", "Rita", "lastName", "Retry")),
                    "email",
                    EMAIL)))
        .thenReply("Shall I book it?");
    chat(conversation, "OX101 Flex for Rita Retry, my email is " + EMAIL, "confirm-retry-1");
    PROXY.reset();

    model.reset();
    model
        .thenCallToolWith(
            "call-2",
            "confirm_booking",
            prompt ->
                json(
                    Map.of(
                        "confirmationToken",
                        newestResultOf(prompt, "prepare_booking")
                            .path("confirmationToken")
                            .asString())))
        .thenReply("Booked.");
    PROXY.loseNextAnswers(1);
    assertThat(chat(conversation, "yes", "confirm-retry-2")).isEqualTo("Booked.");

    // Attempt 1 reached the server and booked; its answer was lost; attempt 2 got the same booking.
    assertThat(PROXY.forwardedToolCalls()).containsExactly("confirm_booking", "confirm_booking");
    assertThat(
            SERVER.logEntries().stream()
                .filter(e -> "confirm-retry-2".equals(e.correlationId()))
                .filter(e -> e.message().startsWith("tool=confirm_booking outcome=ok"))
                .count())
        .isEqualTo(2);
    String reference =
        newestResultOf(model.lastPrompt(), "confirm_booking").path("reference").asString();
    assertThat(reference).hasSize(6);
    assertThat(
            DB.sql("SELECT count(*) FROM booking.booking WHERE contact_email = :e")
                .param("e", EMAIL)
                .query(Integer.class)
                .single())
        .isEqualTo(1);
    assertThat(
            DB.sql("SELECT reference FROM booking.booking WHERE contact_email = :e")
                .param("e", EMAIL)
                .query(String.class)
                .single())
        .isEqualTo(reference);
  }
}
