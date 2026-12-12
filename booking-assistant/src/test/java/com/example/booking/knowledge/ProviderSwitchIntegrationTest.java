package com.example.booking.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.McpBackedIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;

/**
 * Switching provider is configuration only: another table and another vector size, nothing else.
 * Here the second table (768 dimensions, what the Ollama profile will use) and start-up ingestion,
 * which fills the empty table without a request.
 */
@SpringBootTest(
    properties = {
      "spring.ai.vectorstore.pgvector.table-name=vector_store_ollama",
      "spring.ai.vectorstore.pgvector.dimensions=768",
      "app.knowledge.ingest-on-startup=true"
    })
class ProviderSwitchIntegrationTest extends McpBackedIntegrationTest {

  @Test
  void startUpIngestionFilledTheConfiguredTable() {
    assertThat(vectorRows("vector_store_ollama")).isGreaterThan(7);
  }

  @Test
  void chatSearchesAndCitesFromTheConfiguredTable() throws Exception {
    mockMvc
        .perform(
            post("/api/chat")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"conversationId\":\""
                        + UUID.randomUUID()
                        + "\",\"message\":\"How many cabin bags can I bring?\"}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.sources[?(@.source == 'baggage.md')]").isNotEmpty());
  }

  @Test
  void theIngestResponseNamesTheConfiguredTable() throws Exception {
    mockMvc
        .perform(post("/api/admin/ingest").header("X-Admin-Key", "test-admin-key"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.vectorTable").value("vector_store_ollama"));
  }
}
