package com.example.booking.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;

@SpringBootTest(properties = "app.cors.allowed-origins=https://demo.example.com")
class CorsIntegrationTest extends PostgresIntegrationTest {

  @Test
  void aConfiguredOriginMayCallTheApi() throws Exception {
    mockMvc
        .perform(
            options("/api/chat")
                .header("Origin", "https://demo.example.com")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "content-type,x-correlation-id"))
        .andExpect(status().isOk())
        .andExpect(header().string("Access-Control-Allow-Origin", "https://demo.example.com"));

    mockMvc
        .perform(
            post("/api/chat")
                .header("Origin", "https://demo.example.com")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
        // An error response needs the CORS headers too, or the browser hides it from the page.
        .andExpect(status().isBadRequest())
        .andExpect(header().string("Access-Control-Allow-Origin", "https://demo.example.com"))
        .andExpect(header().string("Access-Control-Expose-Headers", "X-Correlation-Id"));
  }

  @Test
  void anyOtherOriginIsRefused() throws Exception {
    mockMvc
        .perform(
            options("/api/chat")
                .header("Origin", "https://evil.example.org")
                .header("Access-Control-Request-Method", "POST"))
        .andExpect(status().isForbidden())
        .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
  }
}
