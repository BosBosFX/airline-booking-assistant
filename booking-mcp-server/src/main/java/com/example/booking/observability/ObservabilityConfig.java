package com.example.booking.observability;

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
      // SQL with no parent is start-up work (Flyway and its seed): noise, and the seed SQL holds
      // literal (fictional) emails.
      return !name.startsWith("jdbc.") || context.getParentObservation() != null;
    };
  }
}
