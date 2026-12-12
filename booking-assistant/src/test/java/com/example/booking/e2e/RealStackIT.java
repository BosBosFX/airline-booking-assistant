package com.example.booking.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.RealMcpServerTestBase;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Facts about the real stack that the other end-to-end tests rely on: what the model is offered,
 * streaming with real tools, the health check as the limited database user, and the two-user
 * isolation that infra/postgres/init/01-init.sql promises.
 */
class RealStackIT extends RealMcpServerTestBase {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  @Test
  void theModelIsOfferedTheSevenToolsOfTheRealServerWithTheirRequiredParameters() throws Exception {
    chat(UUID.randomUUID().toString(), "hello", "stack-tools");

    ToolCallingChatOptions options = (ToolCallingChatOptions) model.lastPrompt().getOptions();
    Map<String, Set<String>> required =
        options.getToolCallbacks().stream()
            .collect(
                Collectors.toMap(
                    tool -> tool.getToolDefinition().name(), RealStackIT::requiredParameters));
    assertThat(required)
        .containsOnly(
            Map.entry("search_flights", Set.of("origin", "destination", "date")),
            Map.entry("get_flight_status", Set.of("flightNumber", "date")),
            Map.entry("get_booking", Set.of("reference", "email")),
            Map.entry("list_bookings_by_email", Set.of("email", "lastName")),
            Map.entry(
                "prepare_booking",
                Set.of("flightNumber", "date", "fareClass", "passengers", "email")),
            Map.entry("confirm_booking", Set.of("confirmationToken")),
            Map.entry("cancel_booking", Set.of("reference", "email")));
  }

  private static Set<String> requiredParameters(ToolCallback tool) {
    JsonNode schema = JSON.readTree(tool.getToolDefinition().inputSchema());
    return StreamSupport.stream(schema.path("required").spliterator(), false)
        .map(JsonNode::asString)
        .collect(Collectors.toSet());
  }

  @Test
  void aStreamedAnswerCanCallTheRealToolsAndTheCorrelationIdFollows() throws Exception {
    model
        .thenCallTool(
            "call-1",
            "get_flight_status",
            JSON.writeValueAsString(
                Map.of(
                    "flightNumber",
                    "AU101",
                    "date",
                    LocalDate.now(ZoneOffset.UTC).plusDays(1).toString())))
        .thenReply("AU101 is on time.");

    MvcResult started =
        mockMvc
            .perform(
                get("/api/chat/stream")
                    .queryParam("conversationId", UUID.randomUUID().toString())
                    .queryParam("message", "Is AU101 on time tomorrow?")
                    .header("X-Correlation-Id", "stream-e2e-77")
                    .accept(MediaType.TEXT_EVENT_STREAM))
            .andExpect(request().asyncStarted())
            .andReturn();
    started.getAsyncResult(20_000);
    String events =
        mockMvc
            .perform(asyncDispatch(started))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertThat(events).contains("event:token").contains("event:done");
    assertThat(rawToolResults(model.lastPrompt()))
        .singleElement()
        .satisfies(r -> assertThat(r).contains("SCHEDULED"));
    // The streaming tool loop runs on another thread; the id must still reach the real server.
    assertThat(SERVER.logEntries())
        .anySatisfy(entry -> {
          assertThat(entry.message()).startsWith("tool=get_flight_status outcome=ok");
          assertThat(entry.correlationId()).isEqualTo("stream-e2e-77");
        });
  }

  @Test
  void healthIsUpWhenTheAssistantRunsAsItsLimitedDatabaseUser() throws Exception {
    mockMvc
        .perform(get("/api/health"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("UP"));
  }

  @Test
  void theServerRefusesARequestWithoutTheApiKey() throws Exception {
    HttpResponse<String> response =
        HttpClient.newHttpClient()
            .send(
                HttpRequest.newBuilder(URI.create(SERVER.url() + "/mcp"))
                    .header("Content-Type", "application/json")
                    .POST(
                        HttpRequest.BodyPublishers.ofString(
                            "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}"))
                    .build(),
                HttpResponse.BodyHandlers.ofString());

    assertThat(response.statusCode()).isEqualTo(401);
  }

  @Test
  void eachAppsDatabaseUserSeesOnlyItsOwnSchema() throws Exception {
    // Same init script as docker compose: booking_app owns "booking", assistant_app owns
    // "assistant".
    assertThatThrownBy(
            () -> queryAs("assistant_app", "assistant-pw", "SELECT count(*) FROM booking.booking"))
        .isInstanceOf(SQLException.class)
        .hasMessageContaining("permission denied");
    assertThatThrownBy(
            () -> queryAs("booking_app", "booking-pw", "SELECT count(*) FROM assistant.ai_session"))
        .isInstanceOf(SQLException.class)
        .hasMessageContaining("permission denied");
    assertThat(queryAs("booking_app", "booking-pw", "SELECT count(*) FROM booking.flight"))
        .isGreaterThan(0);
    assertThat(
            queryAs("assistant_app", "assistant-pw", "SELECT count(*) FROM assistant.ai_session"))
        .isGreaterThanOrEqualTo(0);
  }

  private static int queryAs(String user, String password, String sql) throws SQLException {
    try (Connection connection =
            DriverManager.getConnection(POSTGRES.getJdbcUrl(), user, password);
        Statement statement = connection.createStatement();
        var rows = statement.executeQuery(sql)) {
      rows.next();
      return rows.getInt(1);
    }
  }
}
