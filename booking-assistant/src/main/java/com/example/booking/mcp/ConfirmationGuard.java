package com.example.booking.mcp;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Enforces "the user's yes comes in a new message" in code. A confirmation token that a tool result
 * issued during this chat request cannot be used by confirm_booking or cancel_booking in the same
 * request, so a model that was talked into skipping the question (or simply gets it wrong) cannot
 * prepare and confirm in one go: the call is refused before it reaches the booking server.
 *
 * <p>One instance belongs to one request: {@link McpToolCallbacks} creates it when the request asks
 * for the tools and hands it to every callback of that request. That works on a Reactor thread as
 * well (no ThreadLocal, no request scope), and the set is concurrent in case the model asks for
 * several tools at once. Tokens from earlier requests are not in the set, so the normal "yes" in
 * the next message passes.
 */
final class ConfirmationGuard {

  /** Not a server code: only the assistant produces it, as the result of a refused call. */
  static final String REFUSED_CODE = "USER_CONFIRMATION_REQUIRED";

  private static final String REFUSED_MESSAGE =
      "This confirmation token was issued earlier in this same message from the user, so the user "
          + "has not answered yet. Show the user the summary, ask for an explicit yes or no, and "
          + "wait for the reply. Call this tool again only in response to the user's next message.";

  private static final Set<String> TOOLS_THAT_USE_A_TOKEN =
      Set.of("confirm_booking", "cancel_booking");
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final Set<String> issuedInThisRequest = ConcurrentHashMap.newKeySet();

  /** The model-readable error to return instead of calling the tool, if the call must wait. */
  Optional<String> refusal(String toolName, String toolInput) {
    if (!TOOLS_THAT_USE_A_TOKEN.contains(toolName)) {
      return Optional.empty();
    }
    String token = readField(toolInput, "confirmationToken");
    if (token == null || !issuedInThisRequest.contains(token)) {
      return Optional.empty();
    }
    return Optional.of(
        JSON.writeValueAsString(
            java.util.Map.of(
                "error", java.util.Map.of("code", REFUSED_CODE, "message", REFUSED_MESSAGE))));
  }

  /** Notes the token in a tool result, if there is one. Called after every successful tool call. */
  void remember(String toolResult) {
    try {
      JsonNode result = JSON.readTree(toolResult);
      // The MCP client gives the content list of the call: [{"type":"text","text":"<tool JSON>"}].
      if (result.isArray()) {
        result.forEach(part -> rememberFromText(part.path("text").asString("")));
      } else {
        rememberFromText(result.isString() ? result.asString() : toolResult);
      }
    } catch (RuntimeException notJson) {
      // A result that is not JSON has no token.
    }
  }

  private void rememberFromText(String text) {
    String token = readField(text, "confirmationToken");
    if (token != null) {
      issuedInThisRequest.add(token);
    }
  }

  private static String readField(String json, String field) {
    try {
      // trim(), exactly like the server's Inputs.token: it ignores spaces and newlines around the
      // token, so " T1" books the same offer as "T1" and must count as the same token here.
      String value = JSON.readTree(json).path(field).asString("").trim();
      return value.isEmpty() ? null : value;
    } catch (RuntimeException notJson) {
      return null;
    }
  }
}
