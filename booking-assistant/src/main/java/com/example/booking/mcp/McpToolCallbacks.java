package com.example.booking.mcp;

import com.example.booking.error.BookingServiceUnavailableException;
import com.example.booking.logging.CorrelationIdFilter;
import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.definition.ToolDefinition;

/**
 * The MCP tools as the ChatClient sees them: the client starter's provider, wrapped for three jobs.
 *
 * <ul>
 *   <li>Every tool call is logged as name, outcome and duration (never the arguments or result:
 *       they hold names and emails).
 *   <li>A failure to reach the MCP server, when listing the tools or when calling one, becomes a
 *       domain exception that the API maps to 503 instead of a generic 500.
 *   <li>The correlation id of the request is carried to the thread that runs the call, which
 *       matters when a stream runs the tools on a Reactor thread.
 *   <li>A confirmation token issued during this request cannot be used in the same request (see
 *       {@link ConfirmationGuard}): the call is refused and the model is told to wait for the user.
 * </ul>
 */
public class McpToolCallbacks implements ToolCallbackProvider {

  private static final Logger log = LoggerFactory.getLogger(McpToolCallbacks.class);

  /** The server's tool errors look like {"error":{"code":"TOKEN_EXPIRED",...}}. */
  private static final Pattern ERROR_CODE = Pattern.compile("\"code\"\\s*:\\s*\"([A-Z_]+)\"");

  private final ToolCallbackProvider delegate;

  public McpToolCallbacks(ToolCallbackProvider delegate) {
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
    // This method runs on the request thread, where the MDC still has the id. When the tools run
    // later on a Reactor thread (streaming), the wrapper puts the id back for the length of the
    // call.
    String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
    // One guard per request, shared by all the callbacks created for it.
    ConfirmationGuard guard = new ConfirmationGuard();
    return Arrays.stream(tools)
        .map(tool -> new LoggedToolCallback(tool, correlationId, guard))
        .toArray(ToolCallback[]::new);
  }

  private record LoggedToolCallback(
      ToolCallback delegate, String correlationId, ConfirmationGuard guard)
      implements ToolCallback {

    @Override
    public ToolDefinition getToolDefinition() {
      return delegate.getToolDefinition();
    }

    @Override
    public String call(String toolInput) {
      return timed(toolInput, () -> delegate.call(toolInput));
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
      return timed(toolInput, () -> delegate.call(toolInput, toolContext));
    }

    private String timed(String toolInput, Supplier<String> call) {
      long start = System.nanoTime();
      String outcome = "ok";
      // The MCP client reads the id from the MDC of the calling thread (see McpClientConfig).
      // Always set the request's id and put back whatever was there, so a pooled thread is left
      // as it was found even if it carried the id of some other request.
      String previousId = MDC.get(CorrelationIdFilter.MDC_KEY);
      if (correlationId != null) {
        MDC.put(CorrelationIdFilter.MDC_KEY, correlationId);
      }
      try {
        var refusal = guard.refusal(getToolDefinition().name(), toolInput);
        if (refusal.isPresent()) {
          outcome = ConfirmationGuard.REFUSED_CODE;
          return refusal.get();
        }
        String result = call.get();
        guard.remember(result);
        return result;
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
        if (correlationId != null) {
          if (previousId == null) {
            MDC.remove(CorrelationIdFilter.MDC_KEY);
          } else {
            MDC.put(CorrelationIdFilter.MDC_KEY, previousId);
          }
        }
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
