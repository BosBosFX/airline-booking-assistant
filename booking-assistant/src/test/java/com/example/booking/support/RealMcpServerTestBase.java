package com.example.booking.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Base for the end-to-end tests with the real booking-mcp-server: the assistant (stub chat model,
 * MockMvc) talks over HTTP to the server jar running as a child process, and both use one Postgres
 * container that is set up by the same script as docker compose ({@code
 * infra/postgres/init/01-init.sql}): two schemas, two users, no cross-access. So these tests also
 * prove that each app works with the limited user it gets in production.
 *
 * <p>Container and server start once per JVM and are shared by all subclasses. The tests share the
 * database too, so each one uses its own email, flight date and conversation id.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(StubModelsConfig.class)
public abstract class RealMcpServerTestBase {

  /** Not the key of application-test.yml, so a default that happened to match proves nothing. */
  protected static final String API_KEY = "e2e-key-1f3a9c";

  private static final String BOOKING_PASSWORD = "booking-pw";
  private static final String ASSISTANT_PASSWORD = "assistant-pw";
  private static final JsonMapper JSON = JsonMapper.builder().build();

  protected static final PostgreSQLContainer POSTGRES =
      new PostgreSQLContainer(
              DockerImageName.parse("pgvector/pgvector:pg18").asCompatibleSubstituteFor("postgres"))
          .withDatabaseName("airline")
          .withEnv("BOOKING_DB_PASSWORD", BOOKING_PASSWORD)
          .withEnv("ASSISTANT_DB_PASSWORD", ASSISTANT_PASSWORD)
          // Runs once, on the empty data directory, as the superuser (it uses psql's \getenv, so
          // it cannot go through withInitScript, which sends the file over JDBC).
          .withCopyFileToContainer(
              MountableFile.forHostPath(
                  Path.of("..", "infra", "postgres", "init", "01-init.sql")
                      .toAbsolutePath()
                      .normalize()),
              "/docker-entrypoint-initdb.d/01-init.sql")
          // The image prints "ready" for the temporary server and again for the real one.
          .waitingFor(
              Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2));

  protected static final RealMcpServer SERVER;

  /** The superuser, for checking and arranging data in both schemas from the outside. */
  protected static final JdbcClient DB;

  static {
    POSTGRES.start();
    SERVER = RealMcpServer.start(POSTGRES.getJdbcUrl(), "booking_app", BOOKING_PASSWORD, API_KEY);
    DB =
        JdbcClient.create(
            new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
  }

  @DynamicPropertySource
  static void realStack(DynamicPropertyRegistry registry) {
    registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
    registry.add("spring.datasource.username", () -> "assistant_app");
    registry.add("spring.datasource.password", () -> ASSISTANT_PASSWORD);
    registry.add("spring.ai.mcp.client.streamable-http.connections.booking.url", SERVER::url);
    registry.add("app.mcp.api-key", () -> API_KEY);
  }

  @Autowired protected MockMvc mockMvc;
  @Autowired protected ScriptedChatModel model;

  @BeforeEach
  void resetModel() {
    model.reset();
  }

  /** POST /api/chat; the reply text of the (scripted) model. */
  protected String chat(String conversationId, String message, String correlationId)
      throws Exception {
    String body =
        JSON.writeValueAsString(Map.of("conversationId", conversationId, "message", message));
    String response =
        mockMvc
            .perform(
                post("/api/chat")
                    .header("X-Correlation-Id", correlationId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(body))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return JSON.readTree(response).path("reply").asString();
  }

  /** The newest result of a tool in the messages the model was sent, as JSON. */
  protected static JsonNode newestResultOf(Prompt prompt, String toolName) {
    List<Message> messages = prompt.getInstructions();
    for (int i = messages.size() - 1; i >= 0; i--) {
      if (messages.get(i) instanceof ToolResponseMessage results) {
        for (ToolResponseMessage.ToolResponse result : results.getResponses().reversed()) {
          if (toolName.equals(result.name())) {
            return resultJson(result.responseData());
          }
        }
      }
    }
    throw new AssertionError("No " + toolName + " result in the prompt: " + messages);
  }

  /**
   * The newest confirmationToken that a result of this tool carried. A model copies the token from
   * the result that has one, not from a later result that is an error without it.
   */
  protected static String newestTokenOf(Prompt prompt, String toolName) {
    List<Message> messages = prompt.getInstructions();
    for (int i = messages.size() - 1; i >= 0; i--) {
      if (messages.get(i) instanceof ToolResponseMessage results) {
        for (ToolResponseMessage.ToolResponse result : results.getResponses().reversed()) {
          if (toolName.equals(result.name())) {
            String token = resultJson(result.responseData()).path("confirmationToken").asString("");
            if (!token.isBlank()) {
              return token;
            }
          }
        }
      }
    }
    throw new AssertionError("No " + toolName + " result with a token in the prompt: " + messages);
  }

  /**
   * The tool result as the model sees it. The MCP client hands over the content list of the call
   * result, so a successful call is {@code [{"type":"text","text":"<the tool's JSON>"}]}; this
   * unwraps it.
   */
  protected static JsonNode resultJson(String responseData) {
    JsonNode node = JSON.readTree(responseData);
    if (node.isArray() && node.size() > 0 && node.get(0).has("text")) {
      return JSON.readTree(node.get(0).path("text").asString());
    }
    if (node.isString()) {
      return JSON.readTree(node.asString());
    }
    return node;
  }

  protected static String json(Map<String, ?> map) {
    return JSON.writeValueAsString(map);
  }

  /** Every tool result the model was sent in one prompt, as raw text. */
  protected static List<String> rawToolResults(Prompt prompt) {
    return prompt.getInstructions().stream()
        .filter(ToolResponseMessage.class::isInstance)
        .map(ToolResponseMessage.class::cast)
        .flatMap(m -> m.getResponses().stream())
        .map(ToolResponseMessage.ToolResponse::responseData)
        .toList();
  }

  protected static void assertNoBookingFor(String email) {
    assertThat(
            DB.sql("SELECT count(*) FROM booking.booking WHERE contact_email = :e")
                .param("e", email)
                .query(Integer.class)
                .single())
        .isZero();
  }
}
