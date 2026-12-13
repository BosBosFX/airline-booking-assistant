package com.example.booking.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.booking.error.BookingServiceUnavailableException;
import java.net.ConnectException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.definition.ToolDefinition;

@org.junit.jupiter.api.extension.ExtendWith(
    org.springframework.boot.test.system.OutputCaptureExtension.class)
class McpToolCallbacksTest {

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
        new McpToolCallbacks(() -> new ToolCallback[] {tool("search_flights", in -> "result")});

    ToolCallback[] tools = provider.getToolCallbacks();

    assertThat(tools).hasSize(1);
    assertThat(tools[0].getToolDefinition().name()).isEqualTo("search_flights");
    assertThat(tools[0].call("{}")).isEqualTo("result");
  }

  @Test
  void aToolFailureIsRethrownUnchanged() {
    IllegalStateException failure = new IllegalStateException("boom");
    ToolCallbackProvider provider =
        new McpToolCallbacks(() ->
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
        new McpToolCallbacks(() -> {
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
        new McpToolCallbacks(() ->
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
        new McpToolCallbacks(() ->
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
      org.springframework.boot.test.system.CapturedOutput output) {
    java.util.List<String> reachedTheServer = new java.util.ArrayList<>();
    String prepared =
        "[{\"type\":\"text\",\"text\":\"{\\\"confirmationToken\\\":\\\"tok-secret-1\\\"}\"}]";
    ToolCallbackProvider provider =
        new McpToolCallbacks(() ->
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
      org.springframework.boot.test.system.CapturedOutput output) {
    List<String> reachedTheServer = new ArrayList<>();
    ToolCallbackProvider provider =
        new McpToolCallbacks(() ->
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

    String answer = prepare.call(input, userSaid("Book AU101 for Ada Lovelace"));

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
                userSaid("Book AU101 for Ada Lovelace", "it is invented.address@example.com")))
        .isEqualTo("prepared");
    assertThat(reachedTheServer).containsExactly(input);
  }

  @Test
  void prepareBookingWithoutAToolContextIsRefused() {
    ToolCallbackProvider provider =
        new McpToolCallbacks(() -> new ToolCallback[] {tool("prepare_booking", in -> "prepared")});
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
    ToolCallback wrapped =
        new McpToolCallbacks(() -> new ToolCallback[] {recording}).getToolCallbacks()[0];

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
        new McpToolCallbacks(() ->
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
}
