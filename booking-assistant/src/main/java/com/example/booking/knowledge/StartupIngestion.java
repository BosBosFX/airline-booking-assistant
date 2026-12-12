package com.example.booking.knowledge;

import com.example.booking.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Fills an empty vector table at start-up so a fresh deployment answers policy questions at once. A
 * table that already has chunks is left alone (use the admin endpoint to refresh it).
 */
@Component
class StartupIngestion implements ApplicationRunner {

  private static final Logger log = LoggerFactory.getLogger(StartupIngestion.class);

  private final KnowledgeIngestionService ingestion;
  private final boolean enabled;

  StartupIngestion(KnowledgeIngestionService ingestion, AppProperties properties) {
    this.ingestion = ingestion;
    this.enabled = properties.knowledge().ingestOnStartup();
  }

  @Override
  public void run(ApplicationArguments args) {
    if (!enabled || !ingestion.isEmpty()) {
      return;
    }
    try {
      ingestion.ingest();
    } catch (RuntimeException e) {
      // Chat and tools work without the documents, so a provider that is down or has a bad key
      // must not stop the whole app. Only the type is logged: the message can echo the key.
      log.error(
          "Start-up ingestion failed ({}). Policy answers stay empty until POST /api/admin/ingest works.",
          e.getClass().getSimpleName());
    }
  }
}
