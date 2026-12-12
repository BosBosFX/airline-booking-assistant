package com.example.booking.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.support.RealMcpServer.LogEntry;
import com.example.booking.support.RealMcpServerTestBase;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The demo flow of the project brief, end to end: search, prepare, the user says yes, confirm, look
 * the booking up, cancel in two calls. The chat model is scripted, everything else is real: the
 * assistant, its Session Memory in Postgres, the MCP client, the HTTP hop, the real
 * booking-mcp-server and its schema. The model's tool calls copy tokens and references out of the
 * earlier tool results, as a real model would.
 */
class BookingFlowIT extends RealMcpServerTestBase {

  /** Five days ahead is far from the 2 hour cutoff and has full inventory (seed data). */
  private static final String DEPARTURE_DATE = LocalDate.now(ZoneOffset.UTC).plusDays(5).toString();

  private static final String EMAIL = "flow.tester@example.com";

  private static List<Map<String, String>> passengers() {
    return List.of(Map.of("firstName", "Flora", "lastName", "Tester"));
  }

  @Test
  void searchPrepareYesConfirmGetAndTwoStepCancelWorkAgainstTheRealServer() throws Exception {
    String conversation = UUID.randomUUID().toString();
    int saverSeatsBefore = saverSeats();

    // 1. Search. The result comes from the seeded data of the real server.
    model
        .thenCallTool(
            "call-1",
            "search_flights",
            json(
                Map.of(
                    "origin",
                    "AMS",
                    "destination",
                    "LHR",
                    "date",
                    DEPARTURE_DATE,
                    "passengers",
                    1)))
        .thenReply("AU101 has Saver for 89 EUR. Which fare do you want?");
    assertThat(
            chat(
                conversation,
                "Flights from Amsterdam to London on " + DEPARTURE_DATE,
                "flow-search"))
        .isEqualTo("AU101 has Saver for 89 EUR. Which fare do you want?");
    JsonNode search = newestResultOf(model.lastPrompt(), "search_flights");
    assertThat(search.path("flights")).isNotEmpty();
    assertThat(search.path("flights").get(0).path("flightNumber").asString()).isEqualTo("AU101");

    // 2. Prepare. Nothing is booked yet and no seat is held.
    model.reset();
    model
        .thenCallTool(
            "call-2",
            "prepare_booking",
            json(
                Map.of(
                    "flightNumber",
                    "AU101",
                    "date",
                    DEPARTURE_DATE,
                    "fareClass",
                    "ECONOMY_SAVER",
                    "passengers",
                    passengers(),
                    "email",
                    EMAIL)))
        .thenReply("AU101, Saver, Flora Tester, 89 EUR in total. Shall I book it?");
    chat(conversation, "Saver, for Flora Tester, my email is " + EMAIL, "flow-prepare");
    JsonNode prepared = newestResultOf(model.lastPrompt(), "prepare_booking");
    assertThat(prepared.path("confirmationToken").asString()).hasSizeGreaterThan(20);
    assertThat(prepared.path("summary").path("totalPrice").path("amount").decimalValue())
        .isEqualByComparingTo("89.00");
    assertNoBookingFor(EMAIL);
    assertThat(saverSeats()).isEqualTo(saverSeatsBefore);

    // 3. The user says yes: the model confirms with the token from step 2, which it finds in the
    // history that Session Memory stored in the assistant schema.
    model.reset();
    model
        .thenCallToolWith(
            "call-3",
            "confirm_booking",
            prompt ->
                json(
                    Map.of(
                        "confirmationToken",
                        newestResultOf(prompt, "prepare_booking")
                            .path("confirmationToken")
                            .asString())))
        .thenReply("Booked.");
    chat(conversation, "yes", "flow-confirm");
    JsonNode confirmed = newestResultOf(model.lastPrompt(), "confirm_booking");
    String reference = confirmed.path("reference").asString();
    assertThat(reference).hasSize(6);
    assertThat(confirmed.path("status").asString()).isEqualTo("CONFIRMED");
    // The booking is in the booking schema, written by the server as booking_app.
    assertThat(
            DB.sql("SELECT status FROM booking.booking WHERE reference = :r AND contact_email = :e")
                .param("r", reference)
                .param("e", EMAIL)
                .query(String.class)
                .single())
        .isEqualTo("CONFIRMED");
    assertThat(saverSeats()).isEqualTo(saverSeatsBefore - 1);
    assertThat(
            DB.sql("SELECT used_at IS NOT NULL FROM booking.confirmation_token WHERE token = :t")
                .param("t", prepared.path("confirmationToken").asString())
                .query(Boolean.class)
                .single())
        .isTrue();

    // 4. Look it up with reference and email.
    model.reset();
    model
        .thenCallToolWith(
            "call-4",
            "get_booking",
            prompt ->
                json(
                    Map.of(
                        "reference",
                        newestResultOf(prompt, "confirm_booking").path("reference").asString(),
                        "email",
                        EMAIL)))
        .thenReply("Your booking is confirmed.");
    chat(conversation, "What is the status of my booking?", "flow-get");
    JsonNode looked = newestResultOf(model.lastPrompt(), "get_booking");
    assertThat(looked.path("reference").asString()).isEqualTo(reference);
    assertThat(looked.path("status").asString()).isEqualTo("CONFIRMED");
    assertThat(looked.path("passengers").get(0).path("lastName").asString()).isEqualTo("Tester");

    // 5. Cancel, call one: only a quote. The booking stays confirmed.
    model.reset();
    model
        .thenCallToolWith(
            "call-5",
            "cancel_booking",
            prompt -> json(Map.of("reference", reference, "email", EMAIL)))
        .thenReply("A Saver fare is not refundable (0 EUR). Cancel anyway?");
    chat(conversation, "Cancel it please", "flow-cancel-quote");
    JsonNode quote = newestResultOf(model.lastPrompt(), "cancel_booking");
    assertThat(quote.path("stage").asString()).isEqualTo("CONFIRMATION_REQUIRED");
    assertThat(quote.path("refundAmount").path("amount").decimalValue()).isEqualByComparingTo("0");
    assertThat(bookingStatus(reference)).isEqualTo("CONFIRMED");

    // 6. Cancel, call two: after the user's yes, with the token of the quote.
    model.reset();
    model
        .thenCallToolWith(
            "call-6",
            "cancel_booking",
            prompt ->
                json(
                    Map.of(
                        "reference",
                        reference,
                        "email",
                        EMAIL,
                        "confirmationToken",
                        newestResultOf(prompt, "cancel_booking")
                            .path("confirmationToken")
                            .asString())))
        .thenReply("Your booking is cancelled.");
    chat(conversation, "yes", "flow-cancel-confirm");
    assertThat(newestResultOf(model.lastPrompt(), "cancel_booking").path("stage").asString())
        .isEqualTo("CANCELLED");
    assertThat(bookingStatus(reference)).isEqualTo("CANCELLED");
    assertThat(saverSeats()).isEqualTo(saverSeatsBefore);

    // The whole conversation is one session in the assistant schema: 6 user messages and their
    // replies and tool calls, written by assistant_app.
    assertThat(
            DB.sql(
                    "SELECT count(*) FROM assistant.ai_session_event WHERE session_id = :id AND message_type = 'USER'")
                .param("id", conversation)
                .query(Integer.class)
                .single())
        .isEqualTo(6);

    // The server logged each call as name, outcome and time. No email, name or token in the log.
    String serverLog = Files.readString(SERVER.logFile());
    assertThat(serverLog)
        .contains("tool=confirm_booking outcome=ok")
        .contains("tool=cancel_booking outcome=ok")
        .doesNotContain(EMAIL)
        .doesNotContain("Tester")
        .doesNotContain(prepared.path("confirmationToken").asString())
        .doesNotContain(quote.path("confirmationToken").asString());
  }

  @Test
  void theApiKeyAndTheCorrelationIdOfEachRequestReachTheServer() throws Exception {
    // A key that differs from the one in application-test.yml is configured here, and the server
    // accepts only that one: every call below would be a 401 if the assistant did not send it.
    model
        .thenCallTool(
            "call-1",
            "search_flights",
            json(Map.of("origin", "AMS", "destination", "CDG", "date", DEPARTURE_DATE)))
        .thenReply("Done.");

    chat(UUID.randomUUID().toString(), "Flights to Paris", "corr-e2e-4711");

    assertThat(newestResultOf(model.lastPrompt(), "search_flights").path("flights")).isNotNull();
    List<LogEntry> serverLog = SERVER.logEntries();
    assertThat(serverLog)
        .anySatisfy(entry -> {
          assertThat(entry.message()).startsWith("tool=search_flights outcome=ok");
          assertThat(entry.correlationId()).isEqualTo("corr-e2e-4711");
        });
  }

  private int saverSeats() {
    return DB.sql(
            """
            SELECT f.seats_available FROM booking.fare f JOIN booking.flight fl ON fl.id = f.flight_id
            WHERE fl.flight_number = 'AU101' AND f.fare_class = 'ECONOMY_SAVER'
              AND (fl.departure_time AT TIME ZONE 'Europe/Amsterdam')::date = :d
            """)
        .param("d", LocalDate.parse(DEPARTURE_DATE))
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
