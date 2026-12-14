package com.example.booking.observability;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.support.PostgresIntegrationTest;
import io.micrometer.registry.otlp.OtlpMeterRegistry;
import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import io.opentelemetry.exporter.otlp.trace.OtlpGrpcSpanExporter;
import io.opentelemetry.sdk.logs.export.LogRecordExporter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;

/** Nothing in the default build may send telemetry anywhere (docs/architecture.md, R9). */
@SpringBootTest
class NoTelemetryExportTest extends PostgresIntegrationTest {

  @Autowired ApplicationContext context;
  @Autowired Environment environment;

  @Test
  void noOtlpSpanExporterIsCreated() {
    assertThat(context.getBeansOfType(OtlpHttpSpanExporter.class)).isEmpty();
    assertThat(context.getBeansOfType(OtlpGrpcSpanExporter.class)).isEmpty();
  }

  @Test
  void noLogRecordExporterIsCreated() {
    // The Logback appender feeds the SDK in every run, but without an exporter the lines go
    // nowhere.
    assertThat(context.getBeansOfType(LogRecordExporter.class)).isEmpty();
  }

  @Test
  void noOtlpMeterRegistryIsCreated() {
    assertThat(context.getBeansOfType(OtlpMeterRegistry.class)).isEmpty();
  }

  @Test
  void theOtlpMetricsSwitchIsOffAndNoEndpointIsConfigured() {
    assertThat(environment.getProperty("management.otlp.metrics.export.enabled"))
        .isEqualTo("false");
    assertThat(environment.getProperty("management.opentelemetry.otlp.endpoint")).isNull();
    assertThat(environment.getProperty("management.opentelemetry.logging.export.otlp.endpoint"))
        .isNull();
  }
}
