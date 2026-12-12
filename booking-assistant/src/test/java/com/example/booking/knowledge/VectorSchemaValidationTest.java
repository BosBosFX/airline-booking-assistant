package com.example.booking.knowledge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.booking.BookingAssistantApplication;
import com.example.booking.support.PostgresIntegrationTest;
import com.example.booking.support.StubModelsConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * A wrong dimension or table name in the configuration must stop the start-up, not show up later as
 * a SQL error on the first question. Starts the application by hand, because the Spring test
 * context would fail before the test could look at the error.
 */
class VectorSchemaValidationTest {

  private ConfigurableApplicationContext start(String tableName, int dimensions) {
    var postgres = PostgresIntegrationTest.POSTGRES;
    return new SpringApplicationBuilder(BookingAssistantApplication.class, StubModelsConfig.class)
        .web(WebApplicationType.NONE)
        .profiles("test")
        // Arguments, not default properties: only they win over application.yml.
        .run(
            "--spring.datasource.url=" + postgres.getJdbcUrl(),
            "--spring.datasource.username=" + postgres.getUsername(),
            "--spring.datasource.password=" + postgres.getPassword(),
            "--spring.ai.vectorstore.pgvector.table-name=" + tableName,
            "--spring.ai.vectorstore.pgvector.dimensions=" + dimensions);
  }

  @Test
  void aTableWithAnotherVectorSizeStopsTheStartUp() {
    // vector_store_openai was created with 1536 dimensions.
    assertThatThrownBy(() -> start("vector_store_openai", 768))
        .hasStackTraceContaining("dimensions");
  }

  @Test
  void aMissingTableStopsTheStartUp() {
    assertThatThrownBy(() -> start("vector_store_missing", 1536))
        .hasStackTraceContaining("vector_store_missing");
  }

  @Test
  void aMatchingTableAndSizeStarts() {
    try (var context = start("vector_store_ollama", 768)) {
      assertThat(context.isRunning()).isTrue();
    }
  }
}
