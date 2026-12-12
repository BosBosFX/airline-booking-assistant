package com.example.booking.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;

import com.example.booking.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;

/**
 * The page is served from the same origin by nginx, so the assistant has no CORS configuration.
 * This guards against someone adding a permissive one later: a browser on another origin must get
 * no Access-Control-Allow-Origin header, so it cannot read the answers.
 */
class NoCorsIntegrationTest extends PostgresIntegrationTest {

  @Test
  void noOriginIsAllowed() throws Exception {
    mockMvc
        .perform(get("/api/health").header("Origin", "https://demo.example.com"))
        .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));

    for (String path : new String[] {"/api/chat", "/api/chat/stream"}) {
      mockMvc
          .perform(
              options(path)
                  .header("Origin", "https://demo.example.com")
                  .header("Access-Control-Request-Method", "POST")
                  .header("Access-Control-Request-Headers", "content-type"))
          .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }
  }
}
