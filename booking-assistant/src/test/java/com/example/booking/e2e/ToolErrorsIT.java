package com.example.booking.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.support.RealMcpServerTestBase;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The real server's business errors, as the model receives them: a tool result with the error code,
 * never an HTTP error from the assistant. The rules themselves are tested in the server module;
 * this checks that they cross the MCP hop and the assistant intact.
 */
class ToolErrorsIT extends RealMcpServerTestBase {

  private static LocalDate today() {
    return LocalDate.now(ZoneOffset.UTC);
  }

  static Stream<Arguments> refusals() {
    String saverSoldOutDay = today().plusDays(2).toString(); // seed: OX101 Saver is sold out
    return Stream.of(
        Arguments.of(
            "search_flights",
            Map.of("origin", "DXB", "destination", "XXX", "date", today().plusDays(3).toString()),
            "AIRPORT_NOT_SERVED"),
        Arguments.of(
            "search_flights",
            Map.of("origin", "DXB", "destination", "LHR", "date", today().minusDays(1).toString()),
            "VALIDATION_ERROR"),
        Arguments.of(
            "prepare_booking",
            Map.of(
                "flightNumber", "OX101",
                "date", saverSoldOutDay,
                "fareClass", "ECONOMY_SAVER",
                "passengers", List.of(Map.of("firstName", "Sold", "lastName", "Out")),
                "email", "sold.out@example.com"),
            "NOT_ENOUGH_SEATS"),
        Arguments.of(
            "get_flight_status",
            Map.of("flightNumber", "OX101", "date", today().plusDays(90).toString()),
            "FLIGHT_NOT_FOUND"),
        Arguments.of(
            "get_booking",
            Map.of("reference", "K7Q2ZP", "email", "someone.else@example.com"),
            "BOOKING_NOT_FOUND"));
  }

  @ParameterizedTest(name = "{0} answers {2}")
  @MethodSource("refusals")
  void aRefusalOfTheServerReachesTheModelAsAToolResult(
      String tool, Map<String, ?> arguments, String expectedCode) throws Exception {
    model.thenCallTool("call-1", tool, json(arguments)).thenReply("I could not do that.");

    // The filter accepts only letters, digits and dashes in a correlation id.
    String correlationId = "err-" + expectedCode.toLowerCase().replace('_', '-');

    // A user who asks for a booking has given their email: prepare_booking is refused without it.
    String message =
        arguments.containsKey("email") ? "please, my email is " + arguments.get("email") : "please";

    String reply = chat(UUID.randomUUID().toString(), message, correlationId);

    assertThat(reply).isEqualTo("I could not do that.");
    assertThat(rawToolResults(model.lastPrompt()))
        .singleElement()
        .satisfies(result -> assertThat(result).contains(expectedCode));
    assertThat(SERVER.logEntries())
        .anySatisfy(entry -> {
          assertThat(entry.message()).startsWith("tool=" + tool + " outcome=" + expectedCode);
          assertThat(entry.correlationId()).isEqualTo(correlationId);
        });
  }

  @Test
  void aWrongEmailAndAnUnknownReferenceGetTheSameAnswer() throws Exception {
    model
        .thenCallTool(
            "call-1",
            "get_booking",
            json(Map.of("reference", "K7Q2ZP", "email", "not.jane@example.com")))
        .thenCallTool(
            "call-2",
            "get_booking",
            json(Map.of("reference", "ZZZZZZ", "email", "jane.doe@example.com")))
        .thenReply("I could not find that booking.");

    chat(UUID.randomUUID().toString(), "Show me booking K7Q2ZP", "err-privacy");

    List<String> results = rawToolResults(model.lastPrompt());
    assertThat(results).hasSize(2);
    // Same message for both, and nothing about the real booking (passenger name, flight).
    assertThat(results.get(0)).isEqualTo(results.get(1)).contains("BOOKING_NOT_FOUND");
    assertThat(results.get(0)).doesNotContain("Doe").doesNotContain("OX101");
  }
}
