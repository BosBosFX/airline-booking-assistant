package com.example.booking.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationPredicate;
import io.micrometer.observation.tck.TestObservationRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.http.server.observation.ServerRequestObservationContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ObservabilityConfigTest {

  private final ObservationPredicate predicate =
      new ObservabilityConfig().noHealthChecksAndNoOrphanSql();

  private static ServerRequestObservationContext requestTo(String uri) {
    return new ServerRequestObservationContext(
        new MockHttpServletRequest("GET", uri), new MockHttpServletResponse());
  }

  @Test
  void aHealthCheckRequestIsNotObserved() {
    assertThat(predicate.test("http.server.requests", requestTo("/actuator/health"))).isFalse();
    assertThat(predicate.test("http.server.requests", requestTo("/actuator/health/liveness")))
        .isFalse();
  }

  @Test
  void aToolRequestIsObserved() {
    assertThat(predicate.test("http.server.requests", requestTo("/mcp"))).isTrue();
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
        Observation.start("mcp.tool.calls", TestObservationRegistry.create()));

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
  void aToolObservationWithoutAParentIsObserved() {
    assertThat(predicate.test("mcp.tool.calls", new Observation.Context())).isTrue();
  }
}
