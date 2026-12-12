package com.example.booking.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;

import com.example.booking.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;

/** With CORS_ALLOWED_ORIGINS empty, no browser on another origin may call the API. */
class NoCorsByDefaultIntegrationTest extends PostgresIntegrationTest {

  @Test
  void noOriginIsAllowedWhenNoneIsConfigured() throws Exception {
    mockMvc
        .perform(get("/api/health").header("Origin", "https://demo.example.com"))
        .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));

    mockMvc
        .perform(
            options("/api/chat")
                .header("Origin", "https://demo.example.com")
                .header("Access-Control-Request-Method", "POST"))
        .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
  }
}
