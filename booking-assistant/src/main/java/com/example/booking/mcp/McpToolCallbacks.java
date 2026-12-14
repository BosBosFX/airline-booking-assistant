package com.example.booking.mcp;

import com.example.booking.error.BookingServiceUnavailableException;
import com.example.booking.logging.CorrelationIdFilter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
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
 * The MCP tools as the ChatClient sees them: the client starter's provider, wrapped for seven jobs.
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
 *   <li>prepare_booking and create_support_ticket are refused when their email is not in one of the
 *       user's own messages (see {@link EmailGuard}): the model is told to ask the user for it.
 *   <li>A call that failed on the network is tried once more for the tools that are safe to repeat
 *       (see {@link #RETRIED_TOOLS}).
 *   <li>Every call is also timed: the Micrometer timer {@code assistant.tool.calls} (tags tool,
 *       outcome, retry), and the outcome goes on the current span, so a trace shows a refusal.
 * </ul>
 */
public class McpToolCallbacks implements ToolCallbackProvider {

  private static final Logger log = LoggerFactory.getLogger(McpToolCallbacks.class);

  /**
   * Key of the tool context entry that holds the user's messages of this conversation (a list of
   * strings). ChatService puts it there; the wrapper reads it for the {@link EmailGuard}.
   */
  public static final String USER_MESSAGES_KEY = "userMessages";

  /** The server's tool errors look like {"error":{"code":"TOKEN_EXPIRED",...}}. */
  private static final Pattern ERROR_CODE = Pattern.compile("\"code\"\\s*:\\s*\"([A-Z_]+)\"");

  private static final EmailGuard EMAIL_GUARD = new EmailGuard();

  /**
   * The tools that are tried a second time after a network failure. An allow-list, so a tool that
   * is added later is not repeated until someone decides it is safe. The read tools change nothing.
   * A second prepare_booking (or first-call cancel_booking) only issues another token, which holds
   * no seats and expires. confirm_booking and cancel_booking with a token are idempotent by token,
   * and the server locks the token row, so a repeat that overlaps the first attempt waits and gets
   * the same result. create_support_ticket is left out on purpose: if its first attempt reached the
   * server and only the answer was lost, a repeat would create a second ticket.
   */
  static final Set<String> RETRIED_TOOLS =
      Set.of(
          "search_flights",
          "get_flight_status",
          "get_booking",
          "list_bookings_by_email",
          "prepare_booking",
          "confirm_booking",
          "cancel_booking");

  /**
   * Covers a dropped or stale connection, which a new request replaces at once. It does not cover a
   * server restart: that refuses connections for seconds, longer than this pause.
   */
  private static final long RETRY_PAUSE_MILLIS = 300;

  private final ToolCallbackProvider delegate;
  private final MeterRegistry meterRegistry;
  private final ObservationRegistry observationRegistry;

  public McpToolCallbacks(
      ToolCallbackProvider delegate,
      MeterRegistry meterRegistry,
      ObservationRegistry observationRegistry) {
    this.delegate = delegate;
    this.meterRegistry = meterRegistry;
    this.observationRegistry = observationRegistry;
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
        .map(tool ->
            new LoggedToolCallback(tool, correlationId, guard, meterRegistry, observationRegistry))
        .toArray(ToolCallback[]::new);
  }

  private record LoggedToolCallback(
      ToolCallback delegate,
      String correlationId,
      ConfirmationGuard guard,
      MeterRegistry meterRegistry,
      ObservationRegistry observationRegistry)
      implements ToolCallback {

    @Override
    public ToolDefinition getToolDefinition() {
      return delegate.getToolDefinition();
    }

    /** No tool context: no user messages, so prepare_booking is refused (fail closed). */
    @Override
    public String call(String toolInput) {
      return timed(toolInput, List.of(), () -> delegate.call(toolInput));
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
      // The delegate gets the one-argument call on purpose: the MCP client copies every entry of
      // a ToolContext into the request's _meta, which would send the user's messages to the
      // booking server.
      return timed(toolInput, userMessagesIn(toolContext), () -> delegate.call(toolInput));
    }

    private static List<String> userMessagesIn(ToolContext toolContext) {
      if (toolContext.getContext().get(USER_MESSAGES_KEY) instanceof List<?> messages) {
        return messages.stream().filter(String.class::isInstance).map(String.class::cast).toList();
      }
      return List.of();
    }

    private String timed(String toolInput, List<String> userMessages, Supplier<String> call) {
      long start = System.nanoTime();
      String outcome = "ok";
      boolean retried = false;
      // The MCP client reads the id from the MDC of the calling thread (see McpClientConfig).
      // Always set the request's id and put back whatever was there, so a pooled thread is left
      // as it was found even if it carried the id of some other request.
      String previousId = MDC.get(CorrelationIdFilter.MDC_KEY);
      if (correlationId != null) {
        MDC.put(CorrelationIdFilter.MDC_KEY, correlationId);
      }
      try {
        String toolName = getToolDefinition().name();
        var emailRefusal = EMAIL_GUARD.refusal(toolName, toolInput, userMessages);
        if (emailRefusal.isPresent()) {
          outcome = EmailGuard.REFUSED_CODE;
          return emailRefusal.get();
        }
        var refusal = guard.refusal(toolName, toolInput);
        if (refusal.isPresent()) {
          outcome = ConfirmationGuard.REFUSED_CODE;
          return refusal.get();
        }
        String result;
        try {
          result = call.get();
        } catch (RuntimeException first) {
          // A plain loop of two attempts, not a retry library: there is exactly one retry. The
          // guards above ran once and are not repeated. A tool error that the server returned on
          // purpose has no I/O failure in its cause chain, so it is never repeated.
          if (!RETRIED_TOOLS.contains(toolName) || !isConnectionFailure(first)) {
            throw first;
          }
          try {
            Thread.sleep(RETRY_PAUSE_MILLIS);
          } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw first;
          }
          retried = true;
          try {
            result = call.get();
          } catch (RuntimeException second) {
            // Both failures show up in the log of the 503. A delegate may throw the same instance
            // twice, and an exception cannot suppress itself.
            if (second != first) {
              second.addSuppressed(first);
            }
            throw second;
          }
        }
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
        Duration duration = Duration.ofNanos(System.nanoTime() - start);
        log.info(
            "tool={} outcome={} durationMs={}{}",
            getToolDefinition().name(),
            outcome,
            duration.toMillis(),
            retried ? " retry=1" : "");
        record(outcome, retried, duration);
        if (correlationId != null) {
          if (previousId == null) {
            MDC.remove(CorrelationIdFilter.MDC_KEY);
          } else {
            MDC.put(CorrelationIdFilter.MDC_KEY, previousId);
          }
        }
      }
    }

    /**
     * One timer sample per tool call (not per attempt). The tags are bounded: tool names come from
     * the server, outcomes from its error codes plus a few constants, retry is true or false. The
     * span gets the outcome as a high-cardinality key, so it never becomes a metric tag.
     */
    private void record(String outcome, boolean retried, Duration duration) {
      String tool = getToolDefinition().name();
      Timer.builder("assistant.tool.calls")
          .tag("tool", tool)
          .tag("outcome", outcome)
          .tag("retry", String.valueOf(retried))
          .register(meterRegistry)
          .record(duration);
      Observation current = observationRegistry.getCurrentObservation();
      if (current != null) {
        current.highCardinalityKeyValue("booking.tool.outcome", outcome);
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
