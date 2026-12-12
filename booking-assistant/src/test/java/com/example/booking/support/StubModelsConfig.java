package com.example.booking.support;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Replaces the OpenAI chat model and the clock. The embedding stub arrives with RAG. */
@TestConfiguration(proxyBeanMethods = false)
public class StubModelsConfig {

  /** The date the system prompt must show. */
  public static final String TODAY = "2026-12-20";

  @Bean
  ScriptedChatModel scriptedChatModel() {
    return new ScriptedChatModel();
  }

  @Bean
  @Primary
  Clock fixedClock() {
    return Clock.fixed(Instant.parse(TODAY + "T10:00:00Z"), ZoneOffset.UTC);
  }
}
