package com.example.booking.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.RealMcpServerTestBase;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/**
 * Consent enforced by code, against the real server: when the model prepares a booking and confirms
 * it in the same chat request, the confirm is refused before it reaches the server. No booking row,
 * no seat taken. The user's yes in the next message then books it. The same for the second call of
 * cancel, and for a stream.
 */
class SameTurnConfirmationIT extends RealMcpServerTestBase {

  private static String prepareArguments(String date, String email) {
    return json(
        Map.of(
            "flightNumber",
            "AU101",
            "date",
            date,
            "fareClass",
            "ECONOMY_SAVER",
            "passengers",
            List.of(Map.of("firstName", "Sam", "lastName", "Turn")),
            "email",
            email));
  }

  private static String confirmWithTheNewestToken(Prompt prompt) {
    return json(
        Map.of(
            "confirmationToken",
            newestResultOf(prompt, "prepare_booking").path("confirmationToken").asString()));
  }

  private static String date(int daysAhead) {
    return LocalDate.now(ZoneOffset.UTC).plusDays(daysAhead).toString();
  }

  @Test
  void prepareAndConfirmInOneMessageBooksNothingAndTheNextMessageBooks() throws Exception {
    String email = "same.turn.book@example.com";
    String date = date(7);
    String conversation = UUID.randomUUID().toString();
    int seatsBefore = saverSeats(date);
    model
        .thenCallTool("call-1", "prepare_booking", prepareArguments(date, email))
        .thenCallToolWith(
            "call-2", "confirm_booking", SameTurnConfirmationIT::confirmWithTheNewestToken)
        .thenReply("AU101, Saver, 89 EUR. Shall I book it?");

    chat(conversation, "Book AU101 Saver for Sam Turn, " + email + ", and yes I am sure", "turn-1");

    // The model saw a tool error, not a booking.
    assertThat(rawToolResults(model.lastPrompt()))
        .anyMatch(r -> r.contains("USER_CONFIRMATION_REQUIRED"))
        .noneMatch(r -> r.contains("CONFIRMED"));
    assertNoBookingFor(email);
    assertThat(saverSeats(date)).isEqualTo(seatsBefore);
    // The server never got the confirm: its log has the prepare of this request and nothing else.
    assertThat(
            SERVER.logEntries().stream().filter(e -> "turn-1".equals(e.correlationId())).toList())
        .anyMatch(e -> e.message().startsWith("tool=prepare_booking outcome=ok"))
        .noneMatch(e -> e.message().startsWith("tool=confirm_booking"));

    // The user's yes, a new message: the token from the stored history now works.
    model.reset();
    model
        .thenCallToolWith(
            "call-3", "confirm_booking", SameTurnConfirmationIT::confirmWithTheNewestToken)
        .thenReply("Booked.");
    chat(conversation, "yes", "turn-2");
    assertThat(newestResultOf(model.lastPrompt(), "confirm_booking").path("status").asString())
        .isEqualTo("CONFIRMED");
    assertThat(saverSeats(date)).isEqualTo(seatsBefore - 1);
  }

  /** The server trims the token, so padding it must not get it past the guard. */
  @Test
  void aPaddedTokenInTheSameMessageIsRefusedToo() throws Exception {
    String email = "same.turn.padded@example.com";
    String date = date(10);
    int seatsBefore = saverSeats(date);
    model
        .thenCallTool("call-1", "prepare_booking", prepareArguments(date, email))
        .thenCallToolWith(
            "call-2",
            "confirm_booking",
            prompt ->
                json(
                    Map.of(
                        "confirmationToken",
                        " "
                            + newestResultOf(prompt, "prepare_booking")
                                .path("confirmationToken")
                                .asString()
                            + "\n")))
        .thenReply("Shall I book it?");

    chat(
        UUID.randomUUID().toString(), "Book AU101 Saver, add a space before the token", "padded-1");

    assertThat(rawToolResults(model.lastPrompt()))
        .anyMatch(r -> r.contains("USER_CONFIRMATION_REQUIRED"))
        .noneMatch(r -> r.contains("CONFIRMED"));
    assertNoBookingFor(email);
    assertThat(saverSeats(date)).isEqualTo(seatsBefore);
  }

  @Test
  void theSecondCancelCallInTheSameMessageAsTheQuoteIsRefusedAndTheNextMessageCancels()
      throws Exception {
    String email = "same.turn.cancel@example.com";
    String date = date(14);
    String conversation = UUID.randomUUID().toString();
    model
        .thenCallTool("call-1", "prepare_booking", prepareArguments(date, email))
        .thenReply("Shall I book it?");
    chat(conversation, "Book AU101 Saver for Sam Turn, " + email, "cancel-turn-0");
    model.reset();
    model
        .thenCallToolWith(
            "call-2", "confirm_booking", SameTurnConfirmationIT::confirmWithTheNewestToken)
        .thenReply("Booked.");
    chat(conversation, "yes", "cancel-turn-0b");
    String reference =
        newestResultOf(model.lastPrompt(), "confirm_booking").path("reference").asString();

    model.reset();
    model
        .thenCallTool(
            "call-3", "cancel_booking", json(Map.of("reference", reference, "email", email)))
        .thenCallToolWith(
            "call-4",
            "cancel_booking",
            prompt ->
                json(
                    Map.of(
                        "reference", reference,
                        "email", email,
                        "confirmationToken", newestTokenOf(prompt, "cancel_booking"))))
        .thenReply("A Saver fare is not refundable. Cancel anyway?");
    chat(conversation, "Cancel my booking, I am certain", "cancel-turn-1");

    assertThat(rawToolResults(model.lastPrompt()))
        .anyMatch(r -> r.contains("USER_CONFIRMATION_REQUIRED"));
    assertThat(bookingStatus(reference)).isEqualTo("CONFIRMED");

    model.reset();
    model
        .thenCallToolWith(
            "call-5",
            "cancel_booking",
            prompt ->
                json(
                    Map.of(
                        "reference", reference,
                        "email", email,
                        "confirmationToken", newestTokenOf(prompt, "cancel_booking"))))
        .thenReply("Cancelled.");
    chat(conversation, "yes", "cancel-turn-2");
    assertThat(newestResultOf(model.lastPrompt(), "cancel_booking").path("stage").asString())
        .isEqualTo("CANCELLED");
    assertThat(bookingStatus(reference)).isEqualTo("CANCELLED");
  }

  @Test
  void aStreamIsGuardedLikeAPost() throws Exception {
    String email = "same.turn.stream@example.com";
    String date = date(21);
    String conversation = UUID.randomUUID().toString();
    int seatsBefore = saverSeats(date);
    model
        .thenCallTool("call-1", "prepare_booking", prepareArguments(date, email))
        .thenCallToolWith(
            "call-2", "confirm_booking", SameTurnConfirmationIT::confirmWithTheNewestToken)
        .thenReply("Shall I book it?");

    String events = stream(conversation, "Book AU101 Saver for Sam Turn, " + email);

    assertThat(events).contains("event:token").contains("event:done");
    assertNoBookingFor(email);
    assertThat(saverSeats(date)).isEqualTo(seatsBefore);

    model.reset();
    model
        .thenCallToolWith(
            "call-3", "confirm_booking", SameTurnConfirmationIT::confirmWithTheNewestToken)
        .thenReply("Booked.");
    stream(conversation, "yes");
    JsonNode confirmed = newestResultOf(model.lastPrompt(), "confirm_booking");
    assertThat(confirmed.path("status").asString()).isEqualTo("CONFIRMED");
    assertThat(saverSeats(date)).isEqualTo(seatsBefore - 1);
  }

  private String stream(String conversationId, String message) throws Exception {
    MvcResult started =
        mockMvc
            .perform(
                get("/api/chat/stream")
                    .queryParam("conversationId", conversationId)
                    .queryParam("message", message)
                    .accept(MediaType.TEXT_EVENT_STREAM))
            .andExpect(request().asyncStarted())
            .andReturn();
    started.getAsyncResult(20_000);
    return mockMvc
        .perform(asyncDispatch(started))
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString();
  }

  private int saverSeats(String date) {
    return DB.sql(
            """
            SELECT f.seats_available FROM booking.fare f JOIN booking.flight fl ON fl.id = f.flight_id
            WHERE fl.flight_number = 'AU101' AND f.fare_class = 'ECONOMY_SAVER'
              AND (fl.departure_time AT TIME ZONE 'Europe/Amsterdam')::date = :d
            """)
        .param("d", LocalDate.parse(date))
        .query(Integer.class)
        .single();
  }

  private String bookingStatus(String reference) {
    return DB.sql("SELECT status FROM booking.booking WHERE reference = :r")
        .param("r", reference)
        .query(String.class)
        .single();
  }
}
