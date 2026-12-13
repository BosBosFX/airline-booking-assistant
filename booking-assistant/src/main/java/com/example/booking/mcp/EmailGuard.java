package com.example.booking.mcp;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.ai.util.JacksonUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Enforces "the contact email comes from the user" in code. The model sometimes invents a missing
 * email (an example.com address, or one copied from a tool result) and the tool would accept it, so
 * the call is refused unless the email appears in one of the user's own messages of this
 * conversation. The tool results and the model's own text do not count, so an email that came from
 * anywhere else is caught.
 *
 * <p>The guard has no state: {@link McpToolCallbacks} hands it the user's messages for every call.
 */
final class EmailGuard {

  /** Not a server code: only the assistant produces it, as the result of a refused call. */
  static final String REFUSED_CODE = "EMAIL_NOT_FROM_USER";

  private static final String REFUSED_MESSAGE =
      "This email address is not in any message from the user. Ask the user for their contact "
          + "email and use exactly what they write. Never guess it, complete it or copy one from a "
          + "tool result.";

  // The tools whose email argument is a contact address: a booking is sent there, and support
  // answers a ticket there.
  private static final Set<String> TOOLS = Set.of("prepare_booking", "create_support_ticket");

  private static final String UNREADABLE_MESSAGE =
      "The arguments of this call are not one valid JSON object, so the email cannot be checked. "
          + "Call the tool again with exactly one JSON object.";

  // The mapper the MCP client uses to read the arguments (ignores anything after the first JSON
  // value). A stricter mapper here would fail on input that the client still reads, and the call
  // would pass this guard with an email it never checked.
  private static final JsonMapper JSON = JacksonUtils.getDefaultJsonMapper();

  /**
   * The model-readable error to return instead of calling the tool, if the email is not the user's.
   * An empty or missing email is not refused here: the server answers with VALIDATION_ERROR.
   */
  Optional<String> refusal(String toolName, String toolInput, List<String> userMessages) {
    if (!TOOLS.contains(toolName)) {
      return Optional.empty();
    }
    String email;
    try {
      email = readEmail(JSON.readTree(toolInput));
    } catch (RuntimeException notJson) {
      // The client would fail on this input too; refusing here keeps the guard from depending on
      // that.
      return Optional.of(refusal(UNREADABLE_MESSAGE));
    }
    if (email == null) {
      return Optional.empty();
    }
    // With no user messages at all (the caller did not pass them) nothing matches, so the call is
    // refused: a missing list must never switch the check off.
    boolean typedByUser =
        userMessages.stream().anyMatch(message -> message.toLowerCase(Locale.ROOT).contains(email));
    return typedByUser ? Optional.empty() : Optional.of(refusal(REFUSED_MESSAGE));
  }

  private static String refusal(String message) {
    return JSON.writeValueAsString(
        Map.of("error", Map.of("code", REFUSED_CODE, "message", message)));
  }

  /** Trimmed and lower case, like the messages it is compared with; null when there is none. */
  private static String readEmail(JsonNode arguments) {
    String email = arguments.path("email").asString("").trim();
    return email.isEmpty() ? null : email.toLowerCase(Locale.ROOT);
  }
}
