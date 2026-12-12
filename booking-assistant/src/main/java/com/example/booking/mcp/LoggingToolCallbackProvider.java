package com.example.booking.mcp;

import com.example.booking.error.BookingServiceUnavailableException;
import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.definition.ToolDefinition;

/**
 * Wraps the MCP tool provider for two reasons. Every tool call is logged as name, outcome and
 * duration (never the arguments or result: they hold names and emails). And a failure to reach the
 * MCP server, when listing the tools or when calling one, becomes a domain exception that the API
 * maps to 503 instead of a generic 500.
 */
public class LoggingToolCallbackProvider implements ToolCallbackProvider {

  private static final Logger log = LoggerFactory.getLogger(LoggingToolCallbackProvider.class);

  /** The server's tool errors look like {"error":{"code":"TOKEN_EXPIRED",...}}. */
  private static final Pattern ERROR_CODE = Pattern.compile("\"code\"\\s*:\\s*\"([A-Z_]+)\"");

  private final ToolCallbackProvider delegate;

  public LoggingToolCallbackProvider(ToolCallbackProvider delegate) {
    this.delegate = delegate;
  }

  @Override
  public ToolCallback[] getToolCallbacks() {
    ToolCallback[] tools;
    try {
      tools = delegate.getToolCallbacks();
    } catch (RuntimeException e) {
      throw new BookingServiceUnavailableException(e);
    }
    return Arrays.stream(tools).map(LoggedToolCallback::new).toArray(ToolCallback[]::new);
  }

  private record LoggedToolCallback(ToolCallback delegate) implements ToolCallback {

    @Override
    public ToolDefinition getToolDefinition() {
      return delegate.getToolDefinition();
    }

    @Override
    public String call(String toolInput) {
      return timed(() -> delegate.call(toolInput));
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
      return timed(() -> delegate.call(toolInput, toolContext));
    }

    private String timed(Supplier<String> call) {
      long start = System.nanoTime();
      String outcome = "ok";
      try {
        return call.get();
      } catch (RuntimeException e) {
        if (isConnectionFailure(e)) {
          outcome = "UNAVAILABLE";
          throw new BookingServiceUnavailableException(e);
        }
        outcome = outcomeOf(e);
        throw e;
      } finally {
        log.info(
            "tool={} outcome={} durationMs={}",
            getToolDefinition().name(),
            outcome,
            Duration.ofNanos(System.nanoTime() - start).toMillis());
      }
    }
  }

  /**
   * True when the server could not be reached or did not answer in time. Such a failure must not go
   * to the model as a tool result: for confirm_booking the outcome is unknown, and the model could
   * tell the user something false. It ends the request with 503 instead. A tool error that the
   * server reports on purpose (isError) has no I/O exception in its cause chain.
   */
  static boolean isConnectionFailure(Throwable failure) {
    for (Throwable t = failure; t != null; t = t.getCause()) {
      if (t instanceof IOException || t instanceof TimeoutException) {
        return true;
      }
    }
    return false;
  }

  /** The server's error code if the failure carries one, else just "error". */
  static String outcomeOf(Throwable failure) {
    for (Throwable t = failure; t != null; t = t.getCause()) {
      if (t.getMessage() != null) {
        Matcher m = ERROR_CODE.matcher(t.getMessage());
        if (m.find()) {
          return m.group(1);
        }
      }
    }
    return "error";
  }
}
