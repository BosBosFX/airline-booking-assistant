package com.example.booking.support;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Replaces the OpenAI chat and embedding models and the clock. */
@TestConfiguration(proxyBeanMethods = false)
public class StubModelsConfig {

  /** The date the system prompt must show. */
  public static final String TODAY = "2026-12-20";

  @Bean
  ScriptedChatModel scriptedChatModel() {
    return new ScriptedChatModel();
  }

  @Bean
  KeywordEmbeddingModel keywordEmbeddingModel(
      @Value("${spring.ai.vectorstore.pgvector.dimensions}") int dimensions) {
    return new KeywordEmbeddingModel(dimensions);
  }

  @Bean
  @Primary
  Clock fixedClock() {
    return Clock.fixed(Instant.parse(TODAY + "T10:00:00Z"), ZoneOffset.UTC);
  }
}
