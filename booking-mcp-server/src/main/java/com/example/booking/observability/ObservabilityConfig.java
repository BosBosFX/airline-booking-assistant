package com.example.booking.observability;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/**
 * What is never traced. Boot registers every ObservationPredicate bean with the observation
 * registry; a refused observation makes no span and no metric.
 */
@Configuration(proxyBeanMethods = false)
public class ObservabilityConfig {

  @Bean
  ObservationPredicate noHealthChecksAndNoOrphanSql() {
    return (name, context) -> {
      if (context instanceof ServerRequestObservationContext request) {
        // Docker checks health every 10 s; as traces these would bury the tool calls.
        return !request.getCarrier().getRequestURI().startsWith("/actuator/health");
      }
      // SQL with no real parent is start-up or health-check work: noise. A parent that was itself
      // dropped is a no-op observation (a query's parent is its connection), so it does not count.
      var parent = context.getParentObservation();
      boolean hasRealParent = parent != null && !(parent instanceof Observation o && o.isNoop());
      return !name.startsWith("jdbc.") || hasRealParent;
    };
  }
}
