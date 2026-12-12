package com.example.booking.knowledge;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/** ADMIN_API_KEY unset: the endpoint must be closed, even for a request that sends an empty key. */
@SpringBootTest(properties = "app.admin.api-key=")
class AdminKeyNotConfiguredIntegrationTest extends PostgresIntegrationTest {

  @Test
  void theEndpointIsClosedWhenNoKeyIsConfigured() throws Exception {
    mockMvc.perform(post("/api/admin/ingest")).andExpect(status().isUnauthorized());
    mockMvc
        .perform(post("/api/admin/ingest").header("X-Admin-Key", ""))
        .andExpect(status().isUnauthorized())
        .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
  }
}
