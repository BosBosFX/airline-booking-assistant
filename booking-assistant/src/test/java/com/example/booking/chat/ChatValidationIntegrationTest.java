package com.example.booking.chat;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.McpBackedIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/** The error side of the REST contract: every failure is a ProblemDetail with a code. */
class ChatValidationIntegrationTest extends McpBackedIntegrationTest {

  private ResultActions postChat(String json) throws Exception {
    return mockMvc.perform(post("/api/chat").contentType(MediaType.APPLICATION_JSON).content(json));
  }

  private static String validId() {
    return UUID.randomUUID().toString();
  }

  @Test
  void aConversationIdThatIsNotAUuidIsRejected() throws Exception {
    postChat("{\"conversationId\":\"abc\",\"message\":\"hi\"}")
        .andExpect(status().isBadRequest())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.status").value(400))
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.detail").value("Request validation failed."))
        .andExpect(jsonPath("$.instance").value("/api/chat"))
        .andExpect(jsonPath("$.correlationId").isNotEmpty())
        .andExpect(jsonPath("$.errors[0].field").value("conversationId"))
        .andExpect(jsonPath("$.errors[0].message").value("must be a valid UUID"));
  }

  @Test
  void aMissingConversationIdIsRejected() throws Exception {
    postChat("{\"message\":\"hi\"}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.errors[0].field").value("conversationId"));
  }

  @Test
  void aBlankMessageIsRejected() throws Exception {
    postChat("{\"conversationId\":\"" + validId() + "\",\"message\":\"   \"}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("message"));
  }

  @Test
  void aMessageOf2000CharactersIsAcceptedAndOf2001IsRejected() throws Exception {
    postChat("{\"conversationId\":\"" + validId() + "\",\"message\":\"" + "a".repeat(2000) + "\"}")
        .andExpect(status().isOk());

    postChat("{\"conversationId\":\"" + validId() + "\",\"message\":\"" + "a".repeat(2001) + "\"}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.errors[0].field").value("message"));
  }

  @Test
  void anUnknownFieldIsRejected() throws Exception {
    postChat("{\"conversationId\":\"" + validId() + "\",\"message\":\"hi\",\"admin\":true}")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
  }

  @Test
  void malformedJsonIsRejectedWithoutLeakingJacksonDetails() throws Exception {
    postChat("{not json")
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
        .andExpect(
            jsonPath("$.detail")
                .value("The request body is missing, malformed or has unknown fields."));
  }

  @Test
  void aGetOnTheChatEndpointIsAProblemDetailToo() throws Exception {
    mockMvc
        .perform(get("/api/chat"))
        .andExpect(status().isMethodNotAllowed())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.correlationId").isNotEmpty());
  }

  @Test
  void anUnknownPathIsNotFoundWithItsOwnCode() throws Exception {
    mockMvc
        .perform(get("/api/nothing-here"))
        .andExpect(status().isNotFound())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("NOT_FOUND"))
        .andExpect(jsonPath("$.status").value(404))
        .andExpect(jsonPath("$.instance").value("/api/nothing-here"))
        .andExpect(jsonPath("$.correlationId").isNotEmpty());
  }

  @Test
  void aWrongMediaTypeStaysAValidationError() throws Exception {
    mockMvc
        .perform(post("/api/chat").contentType(MediaType.TEXT_PLAIN).content("hello"))
        .andExpect(status().isUnsupportedMediaType())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
  }

  @Test
  void aValidCorrelationIdIsEchoedAndAnInvalidOneIsReplaced() throws Exception {
    mockMvc
        .perform(
            post("/api/chat")
                .header("X-Correlation-Id", "my-id-1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(header().string("X-Correlation-Id", "my-id-1"))
        .andExpect(jsonPath("$.correlationId").value("my-id-1"));

    mockMvc
        .perform(
            post("/api/chat")
                .header("X-Correlation-Id", "bad id\twith spaces")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        .andExpect(status().isBadRequest())
        .andExpect(
            jsonPath("$.correlationId")
                .value(org.hamcrest.Matchers.matchesPattern("[0-9a-f-]{36}")));
  }
}
