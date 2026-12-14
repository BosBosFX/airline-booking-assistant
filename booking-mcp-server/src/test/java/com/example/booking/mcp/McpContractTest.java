package com.example.booking.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.support.PostgresIntegrationTest;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The server on a random port, spoken to by the real MCP Java SDK client over streamable HTTP, the
 * same way the assistant will use it. Pins the tool names, descriptions, required parameters, the
 * result and error format and the API-key check from docs/mcp-tools.md.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class McpContractTest extends PostgresIntegrationTest {

  private static final String API_KEY = "test-key"; // application-test.yml
  private static final String INITIALIZE =
      """
      {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18",
       "capabilities":{},"clientInfo":{"name":"contract-test","version":"1"}}}
      """;

  /** Tool name to its required parameters, copied from docs/mcp-tools.md. */
  private static final Map<String, List<String>> CONTRACT =
      Map.of(
          "search_flights", List.of("origin", "destination", "date"),
          "get_flight_status", List.of("flightNumber", "date"),
          "get_booking", List.of("reference", "email"),
          "list_bookings_by_email", List.of("email", "lastName"),
          "prepare_booking", List.of("flightNumber", "date", "fareClass", "passengers", "email"),
          "confirm_booking", List.of("confirmationToken"),
          "cancel_booking", List.of("reference", "email"),
          "create_support_ticket", List.of("category", "email", "summary"));

  @LocalServerPort int port;

  private final JsonMapper json = JsonMapper.builder().build();
  private McpSyncClient client;

  @BeforeEach
  void connect() {
    // The server is STATELESS: it never sends a session id and has no GET /mcp event stream, so
    // every call is a self-contained POST. The client needs no special setting for that (it also
    // works with the default); openConnectionOnStartup(false) just states that no stream is wanted.
    HttpClientStreamableHttpTransport transport =
        HttpClientStreamableHttpTransport.builder("http://localhost:" + port)
            .endpoint("/mcp")
            .openConnectionOnStartup(false)
            .addHttpRequestCustomizer(
                (request, method, uri, body, context) -> request.header("X-API-Key", API_KEY))
            .build();
    client = McpClient.sync(transport).requestTimeout(Duration.ofSeconds(30)).build();
    client.initialize();
  }

  @AfterEach
  void disconnect() {
    client.closeGracefully();
  }

  @Test
  void toolsListReturnsExactlyTheEightContractTools() {
    List<Tool> tools = client.listTools().tools();

    assertThat(tools).extracting(Tool::name).containsExactlyInAnyOrderElementsOf(CONTRACT.keySet());
  }

  @Test
  void everyToolHasADescriptionAndTheRequiredParametersOfTheContract() {
    for (Tool tool : client.listTools().tools()) {
      assertThat(tool.description()).as("description of %s", tool.name()).isNotBlank();
      assertThat(requiredOf(tool))
          .as("required parameters of %s", tool.name())
          .containsExactlyInAnyOrderElementsOf(CONTRACT.get(tool.name()));
    }
  }

  @Test
  void searchFlightsParametersSayAirportCodesNotCityCodes() {
    // The model picked LON for "London" until the descriptions said so; keep that wording.
    Map<String, Object> properties =
        (Map<String, Object>) toolNamed("search_flights").inputSchema().get("properties");

    for (String name : List.of("origin", "destination")) {
      assertThat(properties.get(name).toString())
          .as("description of %s", name)
          .contains("3 letters", "LON", "LHR");
    }
  }

  @Test
  void searchFlightsDescriptionSaysEveryFlightStartsOrEndsInDubai() {
    // Without it the model searches London to Mumbai and tells the user there is no flight.
    assertThat(toolNamed("search_flights").description())
        .contains(
            "Oases Airlines",
            "starts or ends in Dubai (DXB)",
            "offer to search the two flights via DXB",
            "two separate bookings");
    Map<String, Object> properties =
        (Map<String, Object>) toolNamed("search_flights").inputSchema().get("properties");
    assertThat(properties.get("origin").toString()).contains("e.g. DXB");
  }

  @Test
  void flightNumberParametersGiveOx101AsTheExample() {
    for (String tool : List.of("get_flight_status", "prepare_booking")) {
      Map<String, Object> properties =
          (Map<String, Object>) toolNamed(tool).inputSchema().get("properties");
      assertThat(properties.get("flightNumber").toString()).as(tool).contains("e.g. OX101");
    }
    assertThat(toolNamed("get_flight_status").description()).contains("Oases Airlines flight");
  }

  @Test
  void supportTicketDescriptionNamesTheCarrier() {
    assertThat(toolNamed("create_support_ticket").description())
        .contains("Oases Airlines support team");
  }

  @Test
  void theServerIntroducesItselfAsOasesBooking() {
    assertThat(client.getServerInfo().name()).isEqualTo("oases-booking");
  }

  @Test
  void aFlightNumberOfTheOldCarrierIsAValidationErrorWithAnExample() {
    CallToolResult result =
        call("get_flight_status", Map.of("flightNumber", "AU101", "date", day(1)));

    assertThat(result.isError()).isTrue();
    assertThat(parse(result).path("error").path("code").asString()).isEqualTo("VALIDATION_ERROR");
    assertThat(parse(result).path("error").path("message").asString())
        .isEqualTo("flightNumber must look like OX101");
  }

  @Test
  void prepareBookingDescriptionSaysToAskForMissingDetailsFirst() {
    assertThat(toolNamed("prepare_booking").description())
        .contains("Every parameter is required", "ask the user for any missing detail");
  }

  @Test
  void prepareBookingDescriptionSaysToShowAndCheckTheContactEmail() {
    assertThat(toolNamed("prepare_booking").description())
        .contains("contact email", "check the email");
  }

  @Test
  void listBookingsByEmailRequiresEmailAndLastName() {
    Tool tool = toolNamed("list_bookings_by_email");

    assertThat(requiredOf(tool)).containsExactlyInAnyOrder("email", "lastName");
  }

  @Test
  void createSupportTicketSchemaHasTheCategoryEnumAndTheOptionalFields() {
    Tool tool = toolNamed("create_support_ticket");
    Map<String, Object> properties = (Map<String, Object>) tool.inputSchema().get("properties");

    assertThat(properties.keySet())
        .containsExactlyInAnyOrder("category", "email", "summary", "name", "bookingReference");
    assertThat(((Map<String, Object>) properties.get("category")).get("enum"))
        .isEqualTo(
            List.of("HUMAN_REQUEST", "COMPLAINT", "SPECIAL_ASSISTANCE", "REFUND_DISPUTE", "OTHER"));
    assertThat(requiredOf(tool)).doesNotContain("name", "bookingReference");
  }

  @Test
  void createSupportTicketAnnotationsSayItWritesAndIsNotIdempotent() {
    var annotations = toolNamed("create_support_ticket").annotations();

    assertThat(annotations.readOnlyHint()).isFalse();
    assertThat(annotations.destructiveHint()).isFalse();
    assertThat(annotations.idempotentHint()).isFalse();
    assertThat(annotations.openWorldHint()).isFalse();
  }

  @Test
  void createSupportTicketDescriptionKeepsTheRulesTheModelMustFollow() {
    assertThat(toolNamed("create_support_ticket").description())
        .contains(
            "It does not transfer the chat",
            "never say that you are transferring the user",
            "never guess it",
            "show the summary to the user and ask whether to send it",
            "only after the user explicitly said yes in a later message",
            "say you can do it here; offer the ticket only if they still want a person",
            "Calling it twice creates two tickets",
            "do not promise an outcome");
  }

  @Test
  void createSupportTicketThroughMcpReturnsAReferenceAndStoresTheTicketAndTheEvent() {
    CallToolResult result =
        call(
            "create_support_ticket",
            Map.of(
                "category", "SPECIAL_ASSISTANCE",
                "email", "Jane.Doe@Example.com",
                "summary", "Jane needs a wheelchair from check-in to the gate.",
                "bookingReference", "K7Q2ZP"));

    assertThat(result.isError()).isFalse();
    JsonNode ticket = parse(result);
    assertThat(ticket.path("ticketReference").asString()).matches("T-[A-HJ-NP-Z2-9]{6}");
    assertThat(ticket.path("status").asString()).isEqualTo("OPEN");
    assertThat(ticket.path("nextStep").asString()).contains("by email");
    // Nothing the user wrote is echoed back.
    assertThat(ticket.has("email")).isFalse();
    assertThat(ticket.has("summary")).isFalse();
    assertThat(
            jdbc.sql("SELECT payload->>'reference' FROM outbox_event WHERE aggregate_id = :ref")
                .param("ref", ticket.path("ticketReference").asString())
                .query(String.class)
                .single())
        .isEqualTo(ticket.path("ticketReference").asString());
  }

  @Test
  void createSupportTicketWithABlankSummaryIsAValidationErrorAndWritesNothing() {
    CallToolResult result =
        call(
            "create_support_ticket",
            Map.of("category", "COMPLAINT", "email", "jane.doe@example.com", "summary", "   "));

    assertThat(result.isError()).isTrue();
    JsonNode error = parse(result).path("error");
    assertThat(error.path("code").asString()).isEqualTo("VALIDATION_ERROR");
    assertThat(error.path("message").asString()).isEqualTo("summary is required");
    assertThat(jdbc.sql("SELECT count(*) FROM support_ticket").query(Integer.class).single())
        .isZero();
    assertThat(jdbc.sql("SELECT count(*) FROM outbox_event").query(Integer.class).single())
        .isZero();
  }

  @Test
  void toolAnnotationsSayWhichToolsOnlyReadAndWhichOneIsDestructive() {
    assertThat(toolNamed("search_flights").annotations().readOnlyHint()).isTrue();
    assertThat(toolNamed("get_booking").annotations().readOnlyHint()).isTrue();
    assertThat(toolNamed("confirm_booking").annotations().readOnlyHint()).isFalse();
    assertThat(toolNamed("cancel_booking").annotations().destructiveHint()).isTrue();
  }

  @Test
  void searchThenPrepareThenConfirmWorksThroughMcp() {
    CallToolResult search =
        call(
            "search_flights",
            Map.of("origin", "DXB", "destination", "LHR", "date", day(1), "passengers", 1));
    assertThat(search.isError()).isFalse();
    JsonNode flight = parse(search).path("flights").get(0);
    assertThat(flight.path("flightNumber").asString()).isEqualTo("OX101");
    assertThat(flight.path("fares")).hasSize(3);

    CallToolResult prepare =
        call(
            "prepare_booking",
            Map.of(
                "flightNumber", "OX101",
                "date", day(1),
                "fareClass", "ECONOMY_FLEX",
                "passengers", List.of(Map.of("firstName", "Ada", "lastName", "Lovelace")),
                "email", "Ada@Example.com"));
    assertThat(prepare.isError()).isFalse();
    JsonNode prepared = parse(prepare);
    String token = prepared.path("confirmationToken").asString();
    assertThat(token).hasSizeGreaterThanOrEqualTo(20);
    assertThat(prepared.path("summary").path("totalPrice").path("amount").decimalValue())
        .isEqualByComparingTo("3550.00");
    assertThat(prepared.path("summary").path("contactEmail").asString())
        .isEqualTo("ada@example.com");

    CallToolResult confirm = call("confirm_booking", Map.of("confirmationToken", token));
    assertThat(confirm.isError()).isFalse();
    JsonNode booking = parse(confirm);
    assertThat(booking.path("status").asString()).isEqualTo("CONFIRMED");
    String reference = booking.path("reference").asString();
    assertThat(reference).matches("[A-HJ-NP-Z2-9]{6}");

    CallToolResult again = call("confirm_booking", Map.of("confirmationToken", token));
    assertThat(again.isError()).isFalse();
    assertThat(parse(again).path("reference").asString()).isEqualTo(reference);
  }

  @Test
  void getBookingThroughMcpReturnsTheSeededBooking() {
    CallToolResult result =
        call("get_booking", Map.of("reference", "K7Q2ZP", "email", "jane.doe@example.com"));

    assertThat(result.isError()).isFalse();
    assertThat(parse(result).path("passengers").get(0).path("lastName").asString())
        .isEqualTo("Doe");
  }

  @Test
  void anErrorComesBackAsIsErrorWithACodeAndAMessage() {
    CallToolResult result = call("confirm_booking", Map.of("confirmationToken", "x".repeat(43)));

    assertThat(result.isError()).isTrue();
    JsonNode error = parse(result).path("error");
    assertThat(error.path("code").asString()).isEqualTo("TOKEN_INVALID");
    assertThat(error.path("message").asString()).isNotBlank();
  }

  @Test
  void aRuleErrorIsReportedWithItsOwnCode() {
    CallToolResult result =
        call("get_booking", Map.of("reference", "K7Q2ZP", "email", "someone.else@example.com"));

    assertThat(result.isError()).isTrue();
    assertThat(parse(result).path("error").path("code").asString()).isEqualTo("BOOKING_NOT_FOUND");
  }

  @Test
  void postToMcpWithoutAnApiKeyIsUnauthorized() throws Exception {
    assertThat(postInitialize(null).statusCode()).isEqualTo(401);
  }

  @Test
  void postToMcpWithAWrongApiKeyIsUnauthorized() throws Exception {
    assertThat(postInitialize("wrong-key").statusCode()).isEqualTo(401);
  }

  @Test
  void postToMcpWithTheRightApiKeyIsAccepted() throws Exception {
    assertThat(postInitialize(API_KEY).statusCode()).isEqualTo(200);
  }

  @Test
  void healthPathTrickWithoutAKeyDoesNotReachTheMcpEndpoint() throws Exception {
    // Java's HttpClient sends the path as written. The filter must judge the container's
    // normalised path (/mcp), not the raw URI that merely starts with /actuator/health.
    HttpRequest request =
        HttpRequest.newBuilder(URI.create(baseUrl() + "/actuator/health/..;/../mcp"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString(INITIALIZE))
            .build();

    HttpResponse<String> response = send(request);

    assertThat(response.statusCode() / 100).isNotEqualTo(2);
    assertThat(response.body()).doesNotContain("\"jsonrpc\"");
  }

  @Test
  void healthCheckNeedsNoApiKeyAndReportsUp() throws Exception {
    HttpResponse<String> response =
        send(HttpRequest.newBuilder(URI.create(baseUrl() + "/actuator/health")).GET().build());

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(json.readTree(response.body()).path("status").asString()).isEqualTo("UP");
  }

  private CallToolResult call(String tool, Map<String, Object> arguments) {
    return client.callTool(CallToolRequest.builder(tool).arguments(arguments).build());
  }

  private JsonNode parse(CallToolResult result) {
    assertThat(result.content()).hasSize(1);
    return json.readTree(((TextContent) result.content().get(0)).text());
  }

  private Tool toolNamed(String name) {
    return client.listTools().tools().stream()
        .filter(tool -> tool.name().equals(name))
        .findFirst()
        .orElseThrow();
  }

  @SuppressWarnings("unchecked")
  private static List<String> requiredOf(Tool tool) {
    return (List<String>) tool.inputSchema().getOrDefault("required", List.of());
  }

  private HttpResponse<String> postInitialize(String apiKey) throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create(baseUrl() + "/mcp"))
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .POST(HttpRequest.BodyPublishers.ofString(INITIALIZE));
    if (apiKey != null) {
      request.header("X-API-Key", apiKey);
    }
    return send(request.build());
  }

  private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
    return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
  }

  private String baseUrl() {
    return "http://localhost:" + port;
  }
}
