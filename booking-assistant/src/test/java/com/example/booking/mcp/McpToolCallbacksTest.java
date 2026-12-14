package com.example.booking.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.booking.error.BookingServiceUnavailableException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.tck.TestObservationRegistry;
import io.micrometer.observation.tck.TestObservationRegistryAssert;
import java.net.ConnectException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.MDC;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

@ExtendWith(OutputCaptureExtension.class)
class McpToolCallbacksTest {

  /** A fresh registry per test: JUnit makes a new instance of this class for each one. */
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

  private McpToolCallbacks wrap(ToolCallbackProvider delegate) {
    return new McpToolCallbacks(delegate, meters, ObservationRegistry.NOOP);
  }

  private static ToolCallback tool(String name, java.util.function.Function<String, String> body) {
    ToolDefinition definition =
        ToolDefinition.builder().name(name).description("d").inputSchema("{}").build();
    return new ToolCallback() {
      @Override
      public ToolDefinition getToolDefinition() {
        return definition;
      }

      @Override
      public String call(String toolInput) {
        return body.apply(toolInput);
      }
    };
  }

  @Test
  void theWrappedToolsKeepTheirDefinitionAndResult() {
    ToolCallbackProvider provider =
        wrap(() -> new ToolCallback[] {tool("search_flights", in -> "result")});

    ToolCallback[] tools = provider.getToolCallbacks();

    assertThat(tools).hasSize(1);
    assertThat(tools[0].getToolDefinition().name()).isEqualTo("search_flights");
    assertThat(tools[0].call("{}")).isEqualTo("result");
  }

  @Test
  void aToolFailureIsRethrownUnchanged() {
    IllegalStateException failure = new IllegalStateException("boom");
    ToolCallbackProvider provider =
        wrap(() ->
            new ToolCallback[] {
              tool(
                  "confirm_booking",
                  in -> {
                    throw failure;
                  })
            });

    assertThatThrownBy(() -> provider.getToolCallbacks()[0].call("{}")).isSameAs(failure);
  }

  @Test
  void failingToListTheToolsMeansTheBookingServiceIsUnavailable() {
    RuntimeException cause = new IllegalStateException("Connection refused");
    ToolCallbackProvider provider =
        wrap(() -> {
          throw cause;
        });

    assertThatThrownBy(provider::getToolCallbacks)
        .isInstanceOf(BookingServiceUnavailableException.class)
        .hasCause(cause);
  }

  @Test
  void aToolRunningOnAnotherThreadStillSeesTheCorrelationIdOfTheRequest() throws Exception {
    AtomicReference<String> seenByTool = new AtomicReference<>();
    ToolCallbackProvider provider =
        wrap(() ->
            new ToolCallback[] {
              tool(
                  "search_flights",
                  in -> {
                    seenByTool.set(MDC.get("correlationId"));
                    return "ok";
                  })
            });
    // The tools are listed on the request thread...
    MDC.put("correlationId", "req-42");
    ToolCallback[] tools;
    try {
      tools = provider.getToolCallbacks();
    } finally {
      MDC.remove("correlationId");
    }

    // ...and called later on a thread that has no MDC, like a Reactor worker.
    AtomicReference<String> leftBehind = new AtomicReference<>("not set");
    Thread worker =
        new Thread(() -> {
          tools[0].call("{}");
          leftBehind.set(MDC.get("correlationId"));
        });
    worker.start();
    worker.join();

    assertThat(seenByTool).hasValue("req-42");
    assertThat(leftBehind).hasValue(null); // the thread is clean again for its next job
  }

  @Test
  void theRequestsIdWinsOverAnotherIdOnTheThreadAndThePreviousOneIsPutBack() {
    AtomicReference<String> seenByTool = new AtomicReference<>();
    ToolCallbackProvider provider =
        wrap(() ->
            new ToolCallback[] {
              tool(
                  "search_flights",
                  in -> {
                    seenByTool.set(MDC.get("correlationId"));
                    return "ok";
                  })
            });
    MDC.put("correlationId", "req-1");
    ToolCallback[] tools = provider.getToolCallbacks();
    try {
      // A pooled thread that still carries the id of an earlier request.
      MDC.put("correlationId", "stale-from-other-request");

      tools[0].call("{}");

      assertThat(seenByTool).hasValue("req-1");
      assertThat(MDC.get("correlationId")).isEqualTo("stale-from-other-request");
    } finally {
      MDC.remove("correlationId");
    }
  }

  @Test
  void aRefusedCallNeverReachesTheServerAndIsLoggedWithItsCodeButNotTheToken(
      CapturedOutput output) {
    java.util.List<String> reachedTheServer = new java.util.ArrayList<>();
    String prepared =
        "[{\"type\":\"text\",\"text\":\"{\\\"confirmationToken\\\":\\\"tok-secret-1\\\"}\"}]";
    ToolCallbackProvider provider =
        wrap(() ->
            new ToolCallback[] {
              tool("prepare_booking", in -> prepared),
              tool(
                  "confirm_booking",
                  in -> {
                    reachedTheServer.add(in);
                    return "booked";
                  })
            });
    ToolCallback[] request = provider.getToolCallbacks();

    request[0].call("{}");
    String answer = request[1].call("{\"confirmationToken\":\"tok-secret-1\"}");

    assertThat(answer).contains("USER_CONFIRMATION_REQUIRED");
    assertThat(reachedTheServer).isEmpty();
    assertThat(output.getAll())
        .contains("tool=confirm_booking outcome=USER_CONFIRMATION_REQUIRED")
        .doesNotContain("tok-secret-1");

    // The next request gets new callbacks, and the same token now passes.
    ToolCallback[] nextRequest = provider.getToolCallbacks();
    assertThat(nextRequest[1].call("{\"confirmationToken\":\"tok-secret-1\"}")).isEqualTo("booked");
    assertThat(reachedTheServer).hasSize(1);
  }

  private static ToolContext userSaid(String... messages) {
    return new ToolContext(Map.of(McpToolCallbacks.USER_MESSAGES_KEY, List.of(messages)));
  }

  @Test
  void prepareBookingWithAnEmailTheUserNeverWroteIsRefusedAndLoggedWithItsCodeOnly(
      CapturedOutput output) {
    List<String> reachedTheServer = new ArrayList<>();
    ToolCallbackProvider provider =
        wrap(() ->
            new ToolCallback[] {
              tool(
                  "prepare_booking",
                  in -> {
                    reachedTheServer.add(in);
                    return "prepared";
                  })
            });
    ToolCallback prepare = provider.getToolCallbacks()[0];
    String input = "{\"email\":\"invented.address@example.com\"}";

    String answer = prepare.call(input, userSaid("Book OX101 for Ada Lovelace"));

    assertThat(answer).contains("EMAIL_NOT_FROM_USER");
    assertThat(reachedTheServer).isEmpty();
    assertThat(output.getAll())
        .contains("tool=prepare_booking outcome=EMAIL_NOT_FROM_USER")
        .doesNotContain("invented.address@example.com")
        .doesNotContain("Ada Lovelace");

    // The user gives it in a later message: the same call passes.
    assertThat(
            prepare.call(
                input,
                userSaid("Book OX101 for Ada Lovelace", "it is invented.address@example.com")))
        .isEqualTo("prepared");
    assertThat(reachedTheServer).containsExactly(input);
  }

  @Test
  void prepareBookingWithoutAToolContextIsRefused() {
    ToolCallbackProvider provider =
        wrap(() -> new ToolCallback[] {tool("prepare_booking", in -> "prepared")});
    ToolCallback prepare = provider.getToolCallbacks()[0];
    String input = "{\"email\":\"ada@example.com\"}";

    // No messages given: the one-argument call, an empty context, or one with another entry.
    assertThat(prepare.call(input)).contains("EMAIL_NOT_FROM_USER");
    assertThat(prepare.call(input, new ToolContext(Map.of()))).contains("EMAIL_NOT_FROM_USER");
    assertThat(
            prepare.call(input, new ToolContext(Map.of(McpToolCallbacks.USER_MESSAGES_KEY, "x"))))
        .contains("EMAIL_NOT_FROM_USER");
  }

  /**
   * The MCP client copies every ToolContext entry into the _meta of the request to the server, so
   * the user's messages must stay on our side of the wrapper.
   */
  @Test
  void theUsersMessagesAreNotPassedOnToTheWrappedTool() {
    List<ToolContext> seenByTheTool = new ArrayList<>();
    ToolDefinition definition =
        ToolDefinition.builder().name("search_flights").description("d").inputSchema("{}").build();
    ToolCallback recording =
        new ToolCallback() {
          @Override
          public ToolDefinition getToolDefinition() {
            return definition;
          }

          @Override
          public String call(String toolInput) {
            return "one-argument";
          }

          @Override
          public String call(String toolInput, ToolContext toolContext) {
            seenByTheTool.add(toolContext);
            return "two-arguments";
          }
        };
    ToolCallback wrapped = wrap(() -> new ToolCallback[] {recording}).getToolCallbacks()[0];

    String result = wrapped.call("{}", userSaid("my secret words"));

    assertThat(result).isEqualTo("one-argument");
    assertThat(seenByTheTool).isEmpty();
  }

  @Test
  void aConnectionFailureDuringAToolCallMeansTheBookingServiceIsUnavailable() {
    // What SyncMcpToolCallback throws when the HTTP call fails.
    RuntimeException failure =
        new RuntimeException("Exception while tool calling", new ConnectException("refused"));
    ToolCallbackProvider provider =
        wrap(() ->
            new ToolCallback[] {
              tool(
                  "confirm_booking",
                  in -> {
                    throw failure;
                  })
            });

    assertThatThrownBy(() -> provider.getToolCallbacks()[0].call("{}"))
        .isInstanceOf(BookingServiceUnavailableException.class)
        .hasCause(failure);
  }

  /** A tool that throws the given failures one by one, then answers; counts its calls. */
  private static ToolCallback flaky(
      String name, AtomicInteger calls, String answer, RuntimeException... failures) {
    return tool(
        name,
        in -> {
          int attempt = calls.getAndIncrement();
          if (attempt < failures.length) {
            throw failures[attempt];
          }
          return answer;
        });
  }

  /** What SyncMcpToolCallback throws when the HTTP call fails. */
  private static RuntimeException dropped() {
    return new RuntimeException("Exception while tool calling", new ConnectException("reset"));
  }

  @Test
  void aDroppedConnectionIsRetriedOnceAndTheSecondResultIsReturned(CapturedOutput output) {
    AtomicInteger calls = new AtomicInteger();
    ToolCallback search =
        wrap(() -> new ToolCallback[] {flaky("search_flights", calls, "flights", dropped())})
            .getToolCallbacks()[0];

    assertThat(search.call("{}")).isEqualTo("flights");

    assertThat(calls).hasValue(2);
    assertThat(output.getAll())
        .containsPattern("tool=search_flights outcome=ok durationMs=\\d+ retry=1");
  }

  @Test
  void aCallThatNeededNoRetryHasNoRetryInItsLogLine(CapturedOutput output) {
    // A tool name no other test uses: the captured output holds the log lines of the whole class.
    ToolCallback list =
        wrap(() -> new ToolCallback[] {tool("list_bookings_by_email", in -> "x")})
            .getToolCallbacks()[0];

    list.call("{}");

    assertThat(output.getAll())
        .containsPattern("tool=list_bookings_by_email outcome=ok durationMs=\\d+")
        .doesNotContainPattern("tool=list_bookings_by_email .*retry=1");
  }

  @Test
  void twoDroppedConnectionsAre503AfterTwoCallsAndTheLogSaysRetry(CapturedOutput output) {
    AtomicInteger calls = new AtomicInteger();
    RuntimeException first = dropped();
    RuntimeException second = dropped();
    ToolCallback confirm =
        wrap(() -> new ToolCallback[] {flaky("confirm_booking", calls, "booked", first, second)})
            .getToolCallbacks()[0];

    assertThatThrownBy(() -> confirm.call("{}"))
        .isInstanceOf(BookingServiceUnavailableException.class)
        .hasCause(second);
    assertThat(second.getSuppressed()).containsExactly(first);

    assertThat(calls).hasValue(2);
    assertThat(output.getAll())
        .containsPattern("tool=confirm_booking outcome=UNAVAILABLE durationMs=\\d+ retry=1");
  }

  @Test
  void aFailureThatIsNotAnIoErrorIsNotRetried() {
    AtomicInteger calls = new AtomicInteger();
    IllegalStateException toolError = new IllegalStateException("Error calling tool: [...]");
    ToolCallback confirm =
        wrap(() -> new ToolCallback[] {flaky("confirm_booking", calls, "booked", toolError)})
            .getToolCallbacks()[0];

    assertThatThrownBy(() -> confirm.call("{}")).isSameAs(toolError);

    assertThat(calls).hasValue(1);
  }

  @Test
  void aTicketIsNeverRetriedBecauseItIsNotIdempotent(CapturedOutput output) {
    AtomicInteger calls = new AtomicInteger();
    ToolCallback ticket =
        wrap(() -> new ToolCallback[] {flaky("create_support_ticket", calls, "T-1", dropped())})
            .getToolCallbacks()[0];
    String input = "{\"email\":\"ada@example.com\"}";

    assertThatThrownBy(() -> ticket.call(input, userSaid("ada@example.com")))
        .isInstanceOf(BookingServiceUnavailableException.class);

    assertThat(calls).hasValue(1);
    // Only this test calls the ticket tool with a failure; the output holds the whole class.
    assertThat(output.getAll())
        .containsPattern("tool=create_support_ticket outcome=UNAVAILABLE durationMs=\\d+")
        .doesNotContainPattern("tool=create_support_ticket .*retry=1");
  }

  @Test
  void aToolThatIsNotOnTheAllowListIsNotRetried() {
    AtomicInteger calls = new AtomicInteger();
    ToolCallback unknown =
        wrap(() -> new ToolCallback[] {flaky("added_later", calls, "x", dropped())})
            .getToolCallbacks()[0];

    assertThatThrownBy(() -> unknown.call("{}"))
        .isInstanceOf(BookingServiceUnavailableException.class);

    assertThat(calls).hasValue(1);
  }

  @Test
  void everyGateZeroToolIsOnTheAllowListAndTheTicketToolIsNot() {
    assertThat(McpToolCallbacks.RETRIED_TOOLS)
        .containsExactlyInAnyOrder(
            "search_flights",
            "get_flight_status",
            "get_booking",
            "list_bookings_by_email",
            "prepare_booking",
            "confirm_booking",
            "cancel_booking");
  }

  @Test
  void aRefusedCallIsNeverAttemptedAndSoNeverRetried() {
    AtomicInteger calls = new AtomicInteger();
    ToolCallback prepare =
        wrap(() -> new ToolCallback[] {flaky("prepare_booking", calls, "prepared", dropped())})
            .getToolCallbacks()[0];

    String answer = prepare.call("{\"email\":\"made.up@example.com\"}", userSaid("hello"));

    assertThat(answer).contains("EMAIL_NOT_FROM_USER");
    assertThat(calls).hasValue(0);
  }

  @Test
  void theGuardsRunOnceNotOncePerAttemptAndTheSecondResultIsRemembered() {
    // prepare_booking's second attempt succeeds: its token, not a missing one, is what the
    // ConfirmationGuard must remember, so a confirm with it in the same request is refused.
    AtomicInteger prepareCalls = new AtomicInteger();
    List<String> reachedTheServer = new ArrayList<>();
    String prepared =
        "[{\"type\":\"text\",\"text\":\"{\\\"confirmationToken\\\":\\\"tok-2\\\"}\"}]";
    ToolCallback[] request =
        wrap(() ->
                new ToolCallback[] {
                  flaky("prepare_booking", prepareCalls, prepared, dropped()),
                  tool(
                      "confirm_booking",
                      in -> {
                        reachedTheServer.add(in);
                        return "booked";
                      })
                })
            .getToolCallbacks();

    request[0].call("{\"email\":\"ada@example.com\"}", userSaid("ada@example.com"));
    String answer = request[1].call("{\"confirmationToken\":\"tok-2\"}");

    assertThat(prepareCalls).hasValue(2);
    assertThat(answer).contains("USER_CONFIRMATION_REQUIRED");
    assertThat(reachedTheServer).isEmpty();
  }

  @Test
  void anInterruptDuringThePauseStopsTheRetryAndKeepsTheInterruptFlag() {
    AtomicInteger calls = new AtomicInteger();
    ToolCallback search =
        wrap(() -> new ToolCallback[] {flaky("search_flights", calls, "flights", dropped())})
            .getToolCallbacks()[0];
    Thread.currentThread().interrupt();
    try {
      assertThatThrownBy(() -> search.call("{}"))
          .isInstanceOf(BookingServiceUnavailableException.class);

      assertThat(Thread.currentThread().isInterrupted()).isTrue();
      assertThat(calls).hasValue(1);
    } finally {
      Thread.interrupted(); // clear the flag for the other tests
    }
  }

  @Test
  void aTimeoutIsAConnectionFailureButAToolErrorIsNot() {
    assertThat(McpToolCallbacks.isConnectionFailure(new RuntimeException(new TimeoutException())))
        .isTrue();
    assertThat(
            McpToolCallbacks.isConnectionFailure(
                new RuntimeException(new IllegalStateException("Error calling tool: [...]"))))
        .isFalse();
  }

  @Test
  void theOutcomeIsTheServersErrorCodeWhenTheFailureHasOne() {
    // The shape Spring AI gives a tool error: the MCP content list printed into the message.
    Exception failure =
        new RuntimeException(
            "Error calling tool: [TextContent[annotations=null, text={\"error\":{\"code\":\"TOKEN_EXPIRED\","
                + "\"message\":\"The token has expired.\"}}, meta=null]]");

    assertThat(McpToolCallbacks.outcomeOf(failure)).isEqualTo("TOKEN_EXPIRED");
    assertThat(McpToolCallbacks.outcomeOf(new RuntimeException("wrapper", failure)))
        .isEqualTo("TOKEN_EXPIRED");
  }

  @Test
  void theOutcomeIsJustErrorWhenThereIsNoCode() {
    assertThat(McpToolCallbacks.outcomeOf(new RuntimeException("timeout"))).isEqualTo("error");
    assertThat(McpToolCallbacks.outcomeOf(new RuntimeException())).isEqualTo("error");
  }

  // The timer assistant.tool.calls: one sample per tool call, tagged like the log line.

  /** The number of samples of assistant.tool.calls with exactly these tags. */
  private long samples(String tool, String outcome, String retry) {
    var timer =
        meters
            .find("assistant.tool.calls")
            .tags("tool", tool, "outcome", outcome, "retry", retry)
            .timer();
    return timer == null ? 0 : timer.count();
  }

  private long allSamples() {
    return meters.find("assistant.tool.calls").timers().stream().mapToLong(t -> t.count()).sum();
  }

  @Test
  void aSuccessfulCallIsTimedWithOutcomeOkAndRetryFalse() {
    ToolCallback search =
        wrap(() -> new ToolCallback[] {tool("search_flights", in -> "result")})
            .getToolCallbacks()[0];

    search.call("{}");

    assertThat(samples("search_flights", "ok", "false")).isEqualTo(1);
    assertThat(allSamples()).isEqualTo(1);
  }

  @Test
  void anEmailRefusalIsTimedWithItsCode() {
    ToolCallback prepare =
        wrap(() -> new ToolCallback[] {tool("prepare_booking", in -> "prepared")})
            .getToolCallbacks()[0];

    prepare.call("{\"email\":\"invented@example.com\"}", userSaid("hello"));

    assertThat(samples("prepare_booking", "EMAIL_NOT_FROM_USER", "false")).isEqualTo(1);
    assertThat(allSamples()).isEqualTo(1);
  }

  @Test
  void aSameRequestConfirmationRefusalIsTimedWithItsCode() {
    String prepared =
        "[{\"type\":\"text\",\"text\":\"{\\\"confirmationToken\\\":\\\"tok-1\\\"}\"}]";
    ToolCallback[] request =
        wrap(() ->
                new ToolCallback[] {
                  tool("prepare_booking", in -> prepared), tool("confirm_booking", in -> "booked")
                })
            .getToolCallbacks();
    request[0].call("{}");

    request[1].call("{\"confirmationToken\":\"tok-1\"}");

    assertThat(samples("confirm_booking", "USER_CONFIRMATION_REQUIRED", "false")).isEqualTo(1);
  }

  @Test
  void aCallThatSucceedsOnTheSecondAttemptIsOneSampleWithRetryTrue() {
    ToolCallback search =
        wrap(() ->
                new ToolCallback[] {
                  flaky("search_flights", new AtomicInteger(), "flights", dropped())
                })
            .getToolCallbacks()[0];

    search.call("{}");

    assertThat(samples("search_flights", "ok", "true")).isEqualTo(1);
    assertThat(allSamples()).isEqualTo(1);
  }

  @Test
  void aCallThatFailsTwiceIsOneSampleUnavailableWithRetryTrue() {
    ToolCallback search =
        wrap(() ->
                new ToolCallback[] {
                  flaky("search_flights", new AtomicInteger(), "x", dropped(), dropped())
                })
            .getToolCallbacks()[0];

    assertThatThrownBy(() -> search.call("{}"))
        .isInstanceOf(BookingServiceUnavailableException.class);

    assertThat(samples("search_flights", "UNAVAILABLE", "true")).isEqualTo(1);
    assertThat(allSamples()).isEqualTo(1);
  }

  @Test
  void aToolErrorFromTheServerIsTimedWithTheServersCodeAndRetryFalse() {
    RuntimeException toolError =
        new RuntimeException(
            "Error calling tool: [TextContent[text={\"error\":{\"code\":\"TOKEN_EXPIRED\","
                + "\"message\":\"The token has expired.\"}}]]");
    ToolCallback confirm =
        wrap(() ->
                new ToolCallback[] {flaky("confirm_booking", new AtomicInteger(), "x", toolError)})
            .getToolCallbacks()[0];

    assertThatThrownBy(() -> confirm.call("{}")).isSameAs(toolError);

    assertThat(samples("confirm_booking", "TOKEN_EXPIRED", "false")).isEqualTo(1);
  }

  @Test
  void theOutcomeAlsoGoesOnTheCurrentObservationAsAHighCardinalityKeyOnly() {
    TestObservationRegistry observations = TestObservationRegistry.create();
    ToolCallback search =
        new McpToolCallbacks(
                () -> new ToolCallback[] {tool("search_flights", in -> "result")},
                meters,
                observations)
            .getToolCallbacks()[0];
    Observation toolSpan = Observation.start("spring.ai.tool", observations);

    try (Observation.Scope ignored = toolSpan.openScope()) {
      search.call("{}");
    }
    toolSpan.stop();

    TestObservationRegistryAssert.assertThat(observations)
        .hasObservationWithNameEqualTo("spring.ai.tool")
        .that()
        .hasHighCardinalityKeyValue("booking.tool.outcome", "ok")
        .doesNotHaveLowCardinalityKeyValueWithKey("booking.tool.outcome");
  }

  @Test
  void aCallWithoutACurrentObservationStillWorks() {
    ToolCallback search =
        wrap(() -> new ToolCallback[] {tool("search_flights", in -> "result")})
            .getToolCallbacks()[0];

    assertThat(search.call("{}")).isEqualTo("result");
  }
}
