package com.example.booking.observability;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationFilter;
import io.micrometer.observation.ObservationPredicate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.observation.ServerRequestObservationContext;

/**
 * What never leaves the app as a span or a metric. Boot registers every ObservationPredicate and
 * ObservationFilter bean with the observation registry.
 */
@Configuration(proxyBeanMethods = false)
public class ObservabilityConfig {

  /** A refused observation makes no span and no metric. */
  @Bean
  ObservationPredicate noHealthChecksAndNoOrphanSql() {
    return (name, context) -> {
      if (context instanceof ServerRequestObservationContext request) {
        // Docker checks health every 10 s; as traces these would bury the chat requests.
        return !request.getCarrier().getRequestURI().startsWith("/api/health");
      }
      // SQL with no parent, or whose parent was dropped, is noise: the health check's queries and
      // work outside any observation (Flyway is never traced, it has its own data source). The
      // scheduled purge jobs are observed by Boot, so their SQL has a real parent and is traced.
      // A dropped parent is a no-op observation (a query's parent is its connection).
      var parent = context.getParentObservation();
      boolean hasRealParent = parent != null && !(parent instanceof Observation o && o.isNoop());
      return !name.startsWith("jdbc.") || hasRealParent;
    };
  }

  /**
   * Spring AI 2.1 records both values by default: the conversation id is the key to a stored
   * conversation, and the search text of the vector store is the user's own message. Filters run
   * after the convention has added its keys and before the tracing handler writes them to the span.
   */
  @Bean
  ObservationFilter dropConversationIdAndSearchText() {
    return context ->
        context
            .removeHighCardinalityKeyValue("spring.ai.chat.client.conversation.id")
            .removeHighCardinalityKeyValue("db.vector.query.content");
  }
}
