package com.example.booking.chat;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.McpBackedIntegrationTest;
import com.openai.errors.OpenAIIoException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/** What the caller sees when the model fails or the code has a bug. */
class ChatFailureIntegrationTest extends McpBackedIntegrationTest {

  private ResultActions chat() throws Exception {
    return mockMvc.perform(
        post("/api/chat")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"conversationId\":\"" + UUID.randomUUID() + "\",\"message\":\"hi\"}"));
  }

  @Test
  void aFailingModelIsA502WithModelUnavailable() throws Exception {
    model.thenFail(new OpenAIIoException("connection reset by peer, key sk-secret-123"));

    chat()
        .andExpect(status().isBadGateway())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("MODEL_UNAVAILABLE"))
        .andExpect(
            jsonPath("$.detail")
                .value("The language model is not available. Please try again later."))
        .andExpect(jsonPath("$.correlationId").isNotEmpty());
  }

  @Test
  void aBugIsA500WithoutDetails() throws Exception {
    model.thenFail(new IllegalStateException("internal detail that must not leak"));

    chat()
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
        .andExpect(jsonPath("$.detail").value("Something went wrong."));
  }
}
