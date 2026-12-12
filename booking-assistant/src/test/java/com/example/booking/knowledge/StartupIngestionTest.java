package com.example.booking.knowledge;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.booking.config.AppProperties;
import org.junit.jupiter.api.Test;

class StartupIngestionTest {

  private final KnowledgeIngestionService ingestion = mock(KnowledgeIngestionService.class);

  private StartupIngestion startup(boolean enabled) {
    var properties =
        new AppProperties(null, null, null, null, new AppProperties.Knowledge(enabled));
    return new StartupIngestion(ingestion, properties);
  }

  @Test
  void anEmptyTableIsFilled() {
    when(ingestion.isEmpty()).thenReturn(true);

    startup(true).run(null);

    verify(ingestion).ingest();
  }

  @Test
  void aTableWithChunksIsLeftAlone() {
    when(ingestion.isEmpty()).thenReturn(false);

    startup(true).run(null);

    verify(ingestion, never()).ingest();
  }

  @Test
  void nothingHappensWhenItIsSwitchedOff() {
    startup(false).run(null);

    verify(ingestion, never()).isEmpty();
    verify(ingestion, never()).ingest();
  }

  @Test
  void aFailingProviderDoesNotStopTheApplication() {
    when(ingestion.isEmpty()).thenReturn(true);
    when(ingestion.ingest()).thenThrow(new IllegalStateException("provider down, key sk-secret"));

    startup(true).run(null); // must not throw
  }
}
