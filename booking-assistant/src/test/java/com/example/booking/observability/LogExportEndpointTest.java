package com.example.booking.observability;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.opentelemetry.sdk.logs.SdkLoggerProvider;
import io.opentelemetry.sdk.logs.export.LogRecordExporter;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.opentelemetry.autoconfigure.OpenTelemetrySdkAutoConfiguration;
import org.springframework.boot.opentelemetry.autoconfigure.logging.OpenTelemetryLoggingAutoConfiguration;
import org.springframework.boot.opentelemetry.autoconfigure.logging.otlp.OtlpLoggingAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * The switch for log export is the OTLP endpoint, like for traces. Only Boot's OpenTelemetry
 * auto-configurations and {@link LogExportConfig} run here (no database), against a stub collector
 * on a local port.
 */
class LogExportEndpointTest {

  private record Post(String path, String body) {}

  private final List<Post> received = new CopyOnWriteArrayList<>();
  private HttpServer collector;
  private ApplicationContextRunner app;

  @BeforeEach
  void aStubCollector() throws IOException {
    collector = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
    collector.createContext(
        "/",
        exchange -> {
          // The OTLP body is protobuf, but strings in it are plain UTF-8, so text can be searched.
          byte[] body = exchange.getRequestBody().readAllBytes();
          received.add(
              new Post(
                  exchange.getRequestURI().getPath(),
                  new String(body, StandardCharsets.ISO_8859_1)));
          exchange.sendResponseHeaders(200, -1);
          exchange.close();
        });
    collector.start();
    app =
        new ApplicationContextRunner()
            .withConfiguration(
                AutoConfigurations.of(
                    OpenTelemetrySdkAutoConfiguration.class,
                    OpenTelemetryLoggingAutoConfiguration.class,
                    OtlpLoggingAutoConfiguration.class))
            .withUserConfiguration(LogExportConfig.class)
            .withPropertyValues("spring.application.name=log-export-test-app");
  }

  @AfterEach
  void stopTheCollector() {
    collector.stop(0);
  }

  private String collectorUrl() {
    return "http://localhost:" + collector.getAddress().getPort();
  }

  @Test
  void withAnEndpointALogLineIsPostedToTheLogsPathOfTheCollector() {
    app.withPropertyValues("management.opentelemetry.otlp.endpoint=" + collectorUrl())
        .run(context -> {
          LoggerFactory.getLogger("com.example.booking.test").info("endpoint-probe-1");
          context.getBean(SdkLoggerProvider.class).forceFlush().join(10, TimeUnit.SECONDS);

          // Boot appends /v1/logs to the common endpoint (and /v1/traces for spans).
          assertThat(received)
              .filteredOn(post -> post.body().contains("endpoint-probe-1"))
              .singleElement()
              .satisfies(post -> {
                assertThat(post.path()).isEqualTo("/v1/logs");
                assertThat(post.body()).contains("log-export-test-app");
              });
        });
  }

  @Test
  void withoutAnEndpointThereIsNoExporterAndNothingIsPosted() {
    app.run(context -> {
      LoggerFactory.getLogger("com.example.booking.test").info("no-endpoint-probe");
      context.getBean(SdkLoggerProvider.class).forceFlush().join(10, TimeUnit.SECONDS);

      assertThat(context).doesNotHaveBean(LogRecordExporter.class);
      assertThat(received).isEmpty();
    });
  }

  @Test
  void theTestSwitchKeepsAnEndpointFromCreatingAnExporter() {
    // application-test.yml sets this, because OTEL_EXPORTER_OTLP_ENDPOINT in a shell also counts.
    app.withPropertyValues(
            "management.opentelemetry.otlp.endpoint=" + collectorUrl(),
            "management.logging.export.otlp.enabled=false")
        .run(context -> {
          LoggerFactory.getLogger("com.example.booking.test").info("switched-off-probe");
          context.getBean(SdkLoggerProvider.class).forceFlush().join(10, TimeUnit.SECONDS);

          assertThat(context).doesNotHaveBean(LogRecordExporter.class);
          assertThat(received).isEmpty();
        });
  }
}
