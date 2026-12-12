package com.example.booking.chat;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Locale;

/**
 * One user message. The same record is the JSON body of POST /api/chat and POST /api/chat/stream.
 *
 * @param conversationId a UUID made by the client. It is the only key to the stored conversation,
 *     so it must be unguessable: that is why a UUID is required and not any string.
 * @param message what the user typed
 */
public record ChatRequest(
    @NotNull
        @Pattern(
            regexp = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}",
            message = "must be a valid UUID")
        String conversationId,
    @NotBlank @Size(max = MAX_MESSAGE_LENGTH, message = "must be at most 2000 characters")
        String message) {

  public static final int MAX_MESSAGE_LENGTH = 2000;

  /** Upper and lower case spellings of one UUID must open the same conversation. */
  String sessionId() {
    return conversationId.toLowerCase(Locale.ROOT);
  }
}
