package com.example.booking.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.opentelemetry.exporter.otlp.http.trace.OtlpHttpSpanExporter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.OpenTelemetryTracingAutoConfiguration;
import org.springframework.boot.micrometer.tracing.opentelemetry.autoconfigure.otlp.OtlpTracingAutoConfiguration;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * The switch for span export is the OTLP endpoint. A plain {@code @SpringBootTest} also has no
 * exporter, but because Boot's test support switches export off; this test shows that the endpoint
 * is the reason, with only Boot's OpenTelemetry auto-configurations running.
 */
class SpanExportEndpointTest {

  private final ApplicationContextRunner app =
      new ApplicationContextRunner()
          .withConfiguration(
              AutoConfigurations.of(
                  OpenTelemetrySdkAutoConfiguration.class,
                  OpenTelemetryTracingAutoConfiguration.class,
                  OtlpTracingAutoConfiguration.class));

  @Test
  void withoutAnEndpointThereIsNoSpanExporter() {
    app.run(context -> assertThat(context).doesNotHaveBean(OtlpHttpSpanExporter.class));
  }

  @Test
  void withAnEndpointThereIsOne() {
    // Not vacuous: the same set-up does create the exporter once an endpoint is configured.
    app.withPropertyValues("management.opentelemetry.otlp.endpoint=http://localhost:4318")
        .run(context -> assertThat(context).hasSingleBean(OtlpHttpSpanExporter.class));
  }
}
