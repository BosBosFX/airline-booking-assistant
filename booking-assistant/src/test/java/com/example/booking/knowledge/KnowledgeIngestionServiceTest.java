package com.example.booking.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.pgvector.autoconfigure.PgVectorStoreProperties;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The chunking and the delete-then-add order, without a database or an embedding model. */
class KnowledgeIngestionServiceTest {

  private final PathMatchingResourcePatternResolver resolver =
      new PathMatchingResourcePatternResolver();
  private final VectorStore vectorStore = mock(VectorStore.class);
  private final PgVectorStoreProperties vectorProperties = new PgVectorStoreProperties();
  private final KnowledgeIngestionService service;

  KnowledgeIngestionServiceTest() {
    vectorProperties.setSchemaName("assistant");
    vectorProperties.setTableName("vector_store_openai");
    service =
        new KnowledgeIngestionService(
            vectorStore, resolver, mock(JdbcClient.class), vectorProperties);
  }

  private List<Resource> files() throws IOException {
    return Arrays.asList(resolver.getResources("classpath:knowledge/*.md"));
  }

  private Resource file(String name) throws IOException {
    return files().stream().filter(r -> name.equals(r.getFilename())).findFirst().orElseThrow();
  }

  @Test
  void everyChunkCarriesSourceTitleSectionAndACitationHeader() throws IOException {
    List<Document> chunks = service.chunks(file("baggage.md"));

    assertThat(chunks).isNotEmpty();
    assertThat(chunks)
        .allSatisfy(chunk -> {
          assertThat(chunk.getMetadata())
              .containsEntry("source", "baggage.md")
              .containsEntry("title", "Baggage")
              .containsKey("section");
          String header =
              "[Source: baggage.md - Baggage - %s]".formatted(chunk.getMetadata().get("section"));
          assertThat(chunk.getText()).startsWith(header + "\n");
        });
    assertThat(chunks)
        .extracting(c -> c.getMetadata().get("section"))
        .contains("Overview", "Cabin baggage", "Checked baggage");
  }

  @Test
  void aChunkHoldsTheTextOfItsSectionOnly() throws IOException {
    Document cabin =
        service.chunks(file("baggage.md")).stream()
            .filter(c -> "Cabin baggage".equals(c.getMetadata().get("section")))
            .findFirst()
            .orElseThrow();

    assertThat(cabin.getText()).contains("one cabin bag and one personal item").contains("8 kg");
    assertThat(cabin.getText()).doesNotContain("Checked baggage").doesNotContain("overweight");
  }

  @Test
  void everyKnowledgeFileProducesSeveralSections() throws IOException {
    assertThat(files()).hasSizeGreaterThanOrEqualTo(6);
    for (Resource file : files()) {
      List<Document> chunks = service.chunks(file);
      assertThat(chunks).as(file.getFilename()).hasSizeGreaterThanOrEqualTo(3);
      assertThat(chunks)
          .as(file.getFilename())
          .allSatisfy(
              c -> assertThat(c.getMetadata().get("title")).isNotEqualTo(file.getFilename()));
    }
  }

  /**
   * The markdown reader joins the paragraphs of one section without a space, so a section must be
   * one paragraph or a list. A missing space would show up as "word.Next".
   */
  @Test
  void noKnowledgeTextHasWordsGluedTogetherAcrossParagraphs() throws IOException {
    for (Resource file : files()) {
      for (Document chunk : service.chunks(file)) {
        assertThat(chunk.getText())
            .as(file.getFilename() + " / " + chunk.getMetadata().get("section"))
            .doesNotContainPattern("[a-z0-9]\\.[A-Z][a-z]");
      }
    }
  }

  /** The documents must not promise what the booking server does not do. */
  @Test
  void theDocumentsAgreeWithTheBookingRules() throws IOException {
    String refunds = text(file("refunds-and-cancellation.md"));
    assertThat(refunds)
        .contains("Economy Saver is non-refundable and the refund is 0 AED")
        .contains("Economy Flex and Business are refundable")
        .contains("until 2 hours before departure");
    String booking = text(file("booking-rules.md"));
    assertThat(booking).contains("1 to 6 passengers").contains("2 hours before departure");
    assertThat(booking).contains("10 minutes");
    assertThat(text(file("fare-rules.md"))).contains("non-refundable").contains("AED");
  }

  @Test
  void ingestDeletesTheChunksOfEachFileJustBeforeAddingTheNewOnes() throws IOException {
    var result = service.ingest();

    assertThat(result.documents()).isEqualTo(files().size());
    assertThat(result.vectorTable()).isEqualTo("vector_store_openai");

    InOrder order = inOrder(vectorStore);
    ArgumentCaptor<Filter.Expression> deletes = ArgumentCaptor.forClass(Filter.Expression.class);
    for (int i = 0; i < files().size(); i++) {
      order.verify(vectorStore).delete(deletes.capture());
      order.verify(vectorStore).add(any());
    }
    // One delete per file, each by the file's name.
    assertThat(deletes.getAllValues())
        .extracting(Filter.Expression::toString)
        .allSatisfy(expression -> assertThat(expression).contains("source").contains(".md"));
    assertThat(deletes.getAllValues()).hasSize(files().size());
    verify(vectorStore, times(files().size())).add(any());
  }

  @Test
  void aTableNameThatIsNotPlainIsRefused() {
    vectorProperties.setTableName("vector; DROP TABLE x");

    org.assertj.core.api.Assertions.assertThatThrownBy(() ->
            new KnowledgeIngestionService(
                vectorStore, resolver, mock(JdbcClient.class), vectorProperties))
        .isInstanceOf(IllegalStateException.class);
  }

  private static String text(Resource file) throws IOException {
    return file.getContentAsString(java.nio.charset.StandardCharsets.UTF_8).replaceAll("\\s+", " ");
  }
}
