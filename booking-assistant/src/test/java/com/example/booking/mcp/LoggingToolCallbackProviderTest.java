package com.example.booking.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.booking.error.BookingServiceUnavailableException;
import java.net.ConnectException;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.definition.ToolDefinition;

class LoggingToolCallbackProviderTest {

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
        new LoggingToolCallbackProvider(
            () -> new ToolCallback[] {tool("search_flights", in -> "result")});

    ToolCallback[] tools = provider.getToolCallbacks();

    assertThat(tools).hasSize(1);
    assertThat(tools[0].getToolDefinition().name()).isEqualTo("search_flights");
    assertThat(tools[0].call("{}")).isEqualTo("result");
  }

  @Test
  void aToolFailureIsRethrownUnchanged() {
    IllegalStateException failure = new IllegalStateException("boom");
    ToolCallbackProvider provider =
        new LoggingToolCallbackProvider(() ->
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
        new LoggingToolCallbackProvider(() -> {
          throw cause;
        });

    assertThatThrownBy(provider::getToolCallbacks)
        .isInstanceOf(BookingServiceUnavailableException.class)
        .hasCause(cause);
  }

  @Test
  void aConnectionFailureDuringAToolCallMeansTheBookingServiceIsUnavailable() {
    // What SyncMcpToolCallback throws when the HTTP call fails.
    RuntimeException failure =
        new RuntimeException("Exception while tool calling", new ConnectException("refused"));
    ToolCallbackProvider provider =
        new LoggingToolCallbackProvider(() ->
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
    assertThat(
            LoggingToolCallbackProvider.isConnectionFailure(
                new RuntimeException(new TimeoutException())))
        .isTrue();
    assertThat(
            LoggingToolCallbackProvider.isConnectionFailure(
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

    assertThat(LoggingToolCallbackProvider.outcomeOf(failure)).isEqualTo("TOKEN_EXPIRED");
    assertThat(LoggingToolCallbackProvider.outcomeOf(new RuntimeException("wrapper", failure)))
        .isEqualTo("TOKEN_EXPIRED");
  }

  @Test
  void theOutcomeIsJustErrorWhenThereIsNoCode() {
    assertThat(LoggingToolCallbackProvider.outcomeOf(new RuntimeException("timeout")))
        .isEqualTo("error");
    assertThat(LoggingToolCallbackProvider.outcomeOf(new RuntimeException())).isEqualTo("error");
  }
}
