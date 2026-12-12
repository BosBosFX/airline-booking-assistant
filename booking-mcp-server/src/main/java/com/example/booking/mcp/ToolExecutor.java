package com.example.booking.mcp;

import com.example.booking.error.BookingException;
import com.example.booking.error.ErrorCode;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import java.util.Map;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * The one place that turns a service call into a CallToolResult: JSON on success, {"error": {...}}
 * on failure, plus the log line (tool, outcome, duration). If a tool simply threw, Spring AI would
 * write the message twice (message plus root cause), so we never let exceptions escape.
 */
@Component
public class ToolExecutor {

  private static final Logger log = LoggerFactory.getLogger(ToolExecutor.class);

  private final JsonMapper jsonMapper;

  public ToolExecutor(JsonMapper jsonMapper) {
    this.jsonMapper = jsonMapper;
  }

  public CallToolResult run(String tool, Supplier<?> action) {
    long start = System.nanoTime();
    try {
      String json = jsonMapper.writeValueAsString(action.get());
      logOutcome(tool, "ok", start);
      return CallToolResult.builder().addTextContent(json).isError(false).build();
    } catch (BookingException e) {
      logOutcome(tool, e.code().name(), start);
      return error(e.code(), e.getMessage());
    } catch (RuntimeException e) {
      // The details go to the server log only; the model gets a generic message.
      log.error("Unexpected failure in tool {}", tool, e);
      logOutcome(tool, ErrorCode.INTERNAL_ERROR.name(), start);
      return error(
          ErrorCode.INTERNAL_ERROR, "Something went wrong on our side. Please try again later.");
    }
  }

  private CallToolResult error(ErrorCode code, String message) {
    String json =
        jsonMapper.writeValueAsString(Map.of("error", new ToolError(code.name(), message)));
    return CallToolResult.builder().addTextContent(json).isError(true).build();
  }

  private void logOutcome(String tool, String outcome, long startNanos) {
    long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
    log.info("tool={} outcome={} durationMs={}", tool, outcome, durationMs);
  }
}
