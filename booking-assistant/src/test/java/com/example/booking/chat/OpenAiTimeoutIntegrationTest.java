package com.example.booking.chat;

import static com.example.booking.support.StreamRequests.body;
import static com.example.booking.support.StreamRequests.chatStream;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.FakeMcpServer;
import com.example.booking.support.FakeOpenAiServer;
import com.example.booking.support.PostgresIntegrationTest;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The real OpenAI chat and embedding clients, against a fake OpenAI that never answers. The
 * "openai" profile is on, so the retry count is the one the application ships with; only the
 * timeout is shortened (1 s instead of 30 s), to keep the test fast. The point: a slow model ends
 * as the contract's MODEL_UNAVAILABLE after the first call plus the configured retries, not after
 * the SDK defaults (60 s, 3 retries) and not after a second retry layer multiplied the attempts.
 */
@SpringBootTest(
    properties = {
      "spring.ai.model.chat=openai",
      "spring.ai.model.embedding=openai",
      "spring.ai.openai.api-key=test-key",
      "spring.ai.openai.timeout=1s"
    })
@AutoConfigureMockMvc
// "openai" before "test": the test profile switches the models off, the properties above win.
@ActiveProfiles({"openai", "test"})
class OpenAiTimeoutIntegrationTest {

  private static final FakeOpenAiServer OPENAI = new FakeOpenAiServer();

  private static final FakeMcpServer MCP = new FakeMcpServer("test-key", "search_flights");

  @ServiceConnection static final PostgreSQLContainer POSTGRES = PostgresIntegrationTest.POSTGRES;

  @DynamicPropertySource
  static void fakes(DynamicPropertyRegistry registry) {
    registry.add("spring.ai.openai.base-url", OPENAI::baseUrl);
    registry.add("spring.ai.mcp.client.streamable-http.connections.booking.url", MCP::url);
  }

  @Autowired MockMvc mockMvc;
  @Autowired ApplicationContext context;

  @Value("${spring.ai.openai.max-retries:3}")
  int configuredRetries;

  @BeforeEach
  void reset() {
    OPENAI.reset();
  }

  @AfterAll
  static void stopFakes() {
    OPENAI.close();
    MCP.close();
  }

  private org.springframework.test.web.servlet.ResultActions chat() throws Exception {
    return mockMvc.perform(
        post("/api/chat")
            .contentType(MediaType.APPLICATION_JSON)
            .content(body(UUID.randomUUID().toString(), "hi")));
  }

  @Test
  void aFastModelAnswersThroughTheRealClientWithOneCall() throws Exception {
    chat()
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.reply").value("Hello from the fake model."));

    assertThat(OPENAI.embeddingCalls()).isEqualTo(1);
    assertThat(OPENAI.chatCalls()).isEqualTo(1);
  }

  @Test
  void aModelThatNeverAnswersIsAModelUnavailableAfterOneRetry() throws Exception {
    OPENAI.chatHangs();
    long start = System.nanoTime();

    chat()
        .andExpect(status().isBadGateway())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("MODEL_UNAVAILABLE"));

    // The first call plus the configured retries: the retry layers do not multiply.
    assertThat(configuredRetries).isEqualTo(1);
    assertThat(OPENAI.chatCalls()).isEqualTo(1 + configuredRetries);
    // 2 x 1 s timeout plus the SDK's back-off (about 0.5 s). The SDK default would take minutes.
    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
  }

  @Test
  void anEmbeddingCallThatNeverAnswersIsTheSameErrorAndTheModelIsNotAsked() throws Exception {
    // The RAG advisor embeds the question on every message, before the chat model is called.
    OPENAI.embeddingsHang();

    chat()
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.code").value("MODEL_UNAVAILABLE"));

    assertThat(OPENAI.embeddingCalls()).isEqualTo(1 + configuredRetries);
    assertThat(OPENAI.chatCalls()).isZero();
  }

  @Test
  void aStreamWhoseModelNeverAnswersEndsWithAnErrorEventAfterOneRetry() throws Exception {
    OPENAI.chatHangs();

    MvcResult started =
        mockMvc
            .perform(chatStream(UUID.randomUUID().toString(), "hi"))
            .andExpect(request().asyncStarted())
            .andReturn();
    started.getAsyncResult(10_000);
    String events =
        mockMvc.perform(asyncDispatch(started)).andReturn().getResponse().getContentAsString();

    assertThat(events).contains("event:error").contains("\"code\":\"MODEL_UNAVAILABLE\"");
    assertThat(OPENAI.chatCalls()).isEqualTo(1 + configuredRetries);
  }

  @Test
  void theTimeoutIsForTheWholeCallSoAStreamLongerThanItIsCutOffWithoutARetry() throws Exception {
    // A healthy stream: a word every 0.5 s for 3 s, against a 1 s timeout. The limit is on the
    // whole call, not on the silence between two words, so 30 s in production is also the
    // longest answer a stream can have. Answers here are a few seconds, so this is accepted.
    OPENAI.chatStreams(6, Duration.ofMillis(500));

    MvcResult started =
        mockMvc
            .perform(chatStream(UUID.randomUUID().toString(), "hi"))
            .andExpect(request().asyncStarted())
            .andReturn();
    started.getAsyncResult(10_000);
    String events =
        mockMvc.perform(asyncDispatch(started)).andReturn().getResponse().getContentAsString();

    assertThat(events).contains("event:token").contains("\"code\":\"MODEL_UNAVAILABLE\"");
    // Words were already sent to the client, so the SDK cannot retry: one call only.
    assertThat(OPENAI.chatCalls()).isEqualTo(1);
  }

  @Test
  void springAiRetryIsNotInTheWay() {
    // spring.ai.retry.* (10 attempts by default) would multiply with the SDK's own retries. In
    // Spring AI 2.1 the OpenAI models do not use it, and without spring-ai-retry on the classpath
    // its auto-configuration does not even create the RetryTemplate bean.
    assertThat(context.getBeanNamesForType(RetryTemplate.class)).isEmpty();
  }
}
