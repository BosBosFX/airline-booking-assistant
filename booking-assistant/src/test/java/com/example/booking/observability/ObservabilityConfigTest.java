package com.example.booking.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.common.KeyValue;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationFilter;
import io.micrometer.observation.ObservationPredicate;
import io.micrometer.observation.tck.TestObservationRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ObservabilityConfigTest {

  private final ObservabilityConfig config = new ObservabilityConfig();
  private final ObservationPredicate predicate = config.noHealthChecksAndNoOrphanSql();

  private static ServerRequestObservationContext requestTo(String uri) {
    return new ServerRequestObservationContext(
        new MockHttpServletRequest("GET", uri), new MockHttpServletResponse());
  }

  @Test
  void aHealthCheckRequestIsNotObserved() {
    assertThat(predicate.test("http.server.requests", requestTo("/api/health"))).isFalse();
    assertThat(predicate.test("http.server.requests", requestTo("/api/health/liveness"))).isFalse();
  }

  @Test
  void aChatRequestIsObserved() {
    assertThat(predicate.test("http.server.requests", requestTo("/api/chat"))).isTrue();
    assertThat(predicate.test("http.server.requests", requestTo("/api/chat/stream"))).isTrue();
  }

  @Test
  void sqlWithoutAParentObservationIsNotObserved() {
    assertThat(predicate.test("jdbc.query", new Observation.Context())).isFalse();
    assertThat(predicate.test("jdbc.connection", new Observation.Context())).isFalse();
  }

  @Test
  void sqlWithAParentObservationIsObserved() {
    Observation.Context context = new Observation.Context();
    context.setParentObservation(
        Observation.start("http.server.requests", TestObservationRegistry.create()));

    assertThat(predicate.test("jdbc.query", context)).isTrue();
  }

  @Test
  void sqlWhoseParentWasItselfDroppedIsNotObserved() {
    // A query's parent is its connection observation; a dropped one is a no-op observation.
    Observation.Context context = new Observation.Context();
    context.setParentObservation(Observation.NOOP);

    assertThat(predicate.test("jdbc.query", context)).isFalse();
  }

  @Test
  void aModelCallWithoutAParentIsObserved() {
    // Start-up ingestion embeds documents outside any request; those traces are kept.
    assertThat(predicate.test("gen_ai.client.operation", new Observation.Context())).isTrue();
  }

  @Test
  void theFilterRemovesTheConversationIdAndTheSearchTextAndKeepsTheRest() {
    ObservationFilter filter = config.dropConversationIdAndSearchText();
    Observation.Context context = new Observation.Context();
    context.addHighCardinalityKeyValue(
        KeyValue.of("spring.ai.chat.client.conversation.id", "3f2b0c1e-conversation"));
    context.addHighCardinalityKeyValue(
        KeyValue.of("db.vector.query.content", "my email is a@example.com"));
    context.addHighCardinalityKeyValue(KeyValue.of("db.vector.query.top_k", "4"));
    context.addLowCardinalityKeyValue(KeyValue.of("spring.ai.kind", "chat_client"));

    filter.map(context);

    assertThat(context.getHighCardinalityKeyValues())
        .extracting(KeyValue::getKey)
        .containsExactly("db.vector.query.top_k");
    assertThat(context.getLowCardinalityKeyValues())
        .extracting(KeyValue::getKey)
        .containsExactly("spring.ai.kind");
  }
}
