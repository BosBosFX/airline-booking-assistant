package com.example.booking.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.booking.support.PostgresIntegrationTest;
import com.openai.errors.OpenAIIoException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/** POST /api/admin/ingest: the admin key, the stored chunks, idempotency and rollback. */
class IngestApiIntegrationTest extends PostgresIntegrationTest {

  private static final String TABLE = "vector_store_openai";

  @Autowired VectorStore vectorStore;

  @BeforeEach
  void emptyTable() {
    clearVectorTable(TABLE);
  }

  private ResultActions ingest(String key) throws Exception {
    var request = post("/api/admin/ingest");
    if (key != null) {
      request.header("X-Admin-Key", key);
    }
    return mockMvc.perform(request);
  }

  @Test
  void ingestStoresEveryChunkWithItsCitationMetadata() throws Exception {
    ingest("test-admin-key")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.documents").value(7))
        .andExpect(jsonPath("$.vectorTable").value(TABLE));

    assertThat(vectorRows(TABLE)).isGreaterThan(7);
    var withoutCitation =
        jdbc.sql(
                """
                SELECT count(*) FROM vector_store_openai
                WHERE metadata->>'source' IS NULL OR metadata->>'title' IS NULL
                   OR metadata->>'section' IS NULL OR content NOT LIKE '[Source: %'
                """)
            .query(Integer.class)
            .single();
    assertThat(withoutCitation).isZero();
    var baggageSections =
        jdbc.sql(
                "SELECT metadata->>'section' FROM vector_store_openai WHERE metadata->>'source' = 'baggage.md'")
            .query(String.class)
            .list();
    assertThat(baggageSections).contains("Cabin baggage", "Checked baggage");
  }

  @Test
  void runningItAgainReplacesTheChunksInsteadOfDuplicatingThem() throws Exception {
    ingest("test-admin-key").andExpect(status().isOk());
    int first = vectorRows(TABLE);

    ingest("test-admin-key").andExpect(status().isOk());
    ingest("test-admin-key").andExpect(status().isOk());

    assertThat(vectorRows(TABLE)).isEqualTo(first);
  }

  @Test
  void theReportedChunkCountIsTheNumberOfRowsStored() throws Exception {
    String body =
        ingest("test-admin-key")
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();

    assertThat(body).contains("\"chunks\":" + vectorRows(TABLE));
  }

  @Test
  void aStaleChunkOfAKnowledgeFileIsRemoved() throws Exception {
    vectorStore.add(
        java.util.List.of(
            new Document(
                "[Source: baggage.md - Baggage - Old section]\nThe old rule.",
                java.util.Map.of(
                    "source", "baggage.md", "title", "Baggage", "section", "Old section"))));

    ingest("test-admin-key").andExpect(status().isOk());

    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM vector_store_openai WHERE content LIKE '%The old rule.%'")
                .query(Integer.class)
                .single())
        .isZero();
  }

  @Test
  void aProviderFailureIs502AndKeepsTheChunksThatWereThere() throws Exception {
    ingest("test-admin-key").andExpect(status().isOk());
    int before = vectorRows(TABLE);
    embeddings.failWith(new OpenAIIoException("provider down"));

    ingest("test-admin-key")
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.code").value("MODEL_UNAVAILABLE"));

    // The deletes of the failed run were rolled back with it.
    assertThat(vectorRows(TABLE)).isEqualTo(before);
  }

  @Test
  void withoutTheAdminKeyTheAnswerIs401AndNothingIsEmbedded() throws Exception {
    ingest(null)
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
        .andExpect(jsonPath("$.code").value("UNAUTHORIZED"))
        .andExpect(jsonPath("$.status").value(401))
        .andExpect(jsonPath("$.detail").value("A valid X-Admin-Key header is required."))
        .andExpect(jsonPath("$.instance").value("/api/admin/ingest"))
        .andExpect(jsonPath("$.correlationId").isNotEmpty());

    assertThat(embeddings.calls()).isZero();
    assertThat(vectorRows(TABLE)).isZero();
  }

  @Test
  void aWrongKeyIs401() throws Exception {
    ingest("not-the-key").andExpect(status().isUnauthorized());
    ingest("").andExpect(status().isUnauthorized());
    assertThat(embeddings.calls()).isZero();
  }

  @Test
  void anotherMethodNeverReachesTheController() throws Exception {
    // No handler matches GET, so no interceptor runs and the answer is 405; nothing is ingested.
    mockMvc.perform(get("/api/admin/ingest")).andExpect(status().isMethodNotAllowed());
    assertThat(embeddings.calls()).isZero();
  }
}
