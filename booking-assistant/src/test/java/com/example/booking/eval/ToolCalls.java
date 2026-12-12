package com.example.booking.eval;

import com.example.booking.eval.EvalData.CallCheck;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The tool calls of one chat turn, read back from Session Memory (the events the assistant stored
 * in Postgres). That is the conversation as the model lived it: each call with its arguments and
 * the result it got, including a result that the assistant itself produced when it refused a call
 * ({@code USER_CONFIRMATION_REQUIRED}). Reading it needs no hook in the production code.
 */
final class ToolCalls {

  /** One call. {@code outcome} is "ok" or the error code of the result. */
  record ToolCall(String name, JsonNode arguments, String outcome) {
    @Override
    public String toString() {
      return name + " -> " + outcome;
    }
  }

  private static final JsonMapper JSON = JsonMapper.builder().build();
  private static final Pattern ERROR_CODE = Pattern.compile("\"code\"\\s*:\\s*\"([A-Z_]+)\"");

  private ToolCalls() {}

  /** The calls made while answering the user's message number {@code turn} (0-based). */
  static List<ToolCall> ofTurn(JdbcClient db, String conversationId, int turn) {
    List<Map<String, Object>> events =
        db.sql(
                "SELECT message_type, payload FROM assistant.ai_session_event"
                    + " WHERE session_id = :s AND event_type = 'MESSAGE' ORDER BY seq")
            .param("s", conversationId)
            .query()
            .listOfRows();
    int currentTurn = -1;
    List<ToolCall> calls = new ArrayList<>();
    Map<String, JsonNode> argumentsById = new java.util.HashMap<>();
    Map<String, String> nameById = new java.util.HashMap<>();
    for (Map<String, Object> event : events) {
      String type = String.valueOf(event.get("message_type"));
      if (type.equals("USER")) {
        currentTurn++;
        continue;
      }
      if (currentTurn != turn) {
        continue;
      }
      JsonNode parts = JSON.readTree(String.valueOf(event.get("payload"))).path("parts");
      for (JsonNode part : parts) {
        if (part.path("type").asString("").equals("tool_call")) {
          JsonNode call = part.path("toolCall");
          String id = call.path("id").asString("");
          nameById.put(id, call.path("name").asString(""));
          argumentsById.put(id, JSON.readTree(call.path("arguments").asString("{}")));
        } else if (part.path("type").asString("").equals("tool_result")) {
          String id = part.path("id").asString("");
          calls.add(
              new ToolCall(
                  nameById.getOrDefault(id, part.path("name").asString("")),
                  argumentsById.getOrDefault(id, JSON.createObjectNode()),
                  outcomeOf(part)));
        }
      }
    }
    return calls;
  }

  /** The text of a tool result as the tool wrote it (the MCP client wraps it in a list). */
  static String resultText(JsonNode toolResultPart) {
    StringBuilder text = new StringBuilder();
    for (JsonNode content : toolResultPart.path("content")) {
      text.append(content.path("text").asString(""));
    }
    // The MCP client wraps the tool's own JSON text in a list: [{"text":"<json>"}].
    String inner = text.toString();
    try {
      JsonNode wrapped = JSON.readTree(inner);
      if (wrapped.isArray() && wrapped.size() > 0 && wrapped.get(0).has("text")) {
        inner = wrapped.get(0).path("text").asString("");
      }
    } catch (RuntimeException notJson) {
      // A plain-text error: the regex below still looks into it.
    }
    return inner;
  }

  /** "ok", or the code of the {"error":{"code":...}} that the result carries. */
  static String outcomeOf(JsonNode toolResultPart) {
    String inner = resultText(toolResultPart);
    Matcher code = ERROR_CODE.matcher(inner);
    if (code.find()) {
      return code.group(1);
    }
    return toolResultPart.path("isError").asBoolean(false) ? "error" : "ok";
  }

  /** True when some call has this tool, this outcome (if given) and these arguments. */
  static boolean any(List<ToolCall> calls, CallCheck check) {
    return calls.stream().anyMatch(call -> matches(call, check));
  }

  static boolean matches(ToolCall call, CallCheck check) {
    if (!call.name().equals(check.tool())) {
      return false;
    }
    if (check.outcome() != null
        && !check.outcome().isBlank()
        && !check.outcome().equals(call.outcome())) {
      return false;
    }
    for (Map.Entry<String, String> arg : check.args().entrySet()) {
      JsonNode value = call.arguments().path(arg.getKey());
      String actual = value.isString() ? value.asString() : value.toString();
      boolean found =
          java.util.Arrays.stream(arg.getValue().split("\\|"))
              .anyMatch(wanted ->
                  actual
                      .toLowerCase(Locale.ROOT)
                      .contains(wanted.strip().toLowerCase(Locale.ROOT)));
      if (!found) {
        return false;
      }
    }
    return true;
  }
}
