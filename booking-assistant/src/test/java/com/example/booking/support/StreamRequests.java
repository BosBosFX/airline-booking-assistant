package com.example.booking.support;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/** The request a browser sends to POST /api/chat/stream, so every test builds it the same way. */
public final class StreamRequests {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private StreamRequests() {}

  /** The JSON body of a chat request; the mapper escapes quotes and line breaks in the message. */
  public static String body(String conversationId, String message) {
    return JSON.writeValueAsString(Map.of("conversationId", conversationId, "message", message));
  }

  public static MockHttpServletRequestBuilder chatStream(String conversationId, String message) {
    return post("/api/chat/stream")
        .contentType(MediaType.APPLICATION_JSON)
        .accept(MediaType.TEXT_EVENT_STREAM)
        .content(body(conversationId, message));
  }
}
