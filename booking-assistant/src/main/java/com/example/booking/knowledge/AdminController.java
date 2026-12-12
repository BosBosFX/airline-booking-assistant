package com.example.booking.knowledge;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Protected by {@code AdminKeyInterceptor}, which runs before any request gets here. */
@RestController
@RequestMapping("/api/admin")
class AdminController {

  private final KnowledgeIngestionService ingestion;

  AdminController(KnowledgeIngestionService ingestion) {
    this.ingestion = ingestion;
  }

  @PostMapping("/ingest")
  IngestResponse ingest() {
    return ingestion.ingest();
  }
}
