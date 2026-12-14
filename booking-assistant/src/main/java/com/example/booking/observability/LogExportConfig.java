package com.example.booking.observability;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.filter.Filter;
import ch.qos.logback.core.spi.FilterReply;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.instrumentation.logback.appender.v1_0.OpenTelemetryAppender;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Sends the application's log lines to the OpenTelemetry SDK, which Boot has already set up. Boot
 * 4.2 builds the SDK's log pipeline and an OTLP exporter when an endpoint is configured, but it
 * does not connect Logback to it; this bean does. Without an endpoint the SDK has no exporter, so
 * the lines go nowhere.
 *
 * <p>The appender is added in code, not through a logback-spring.xml: an XML file would replace
 * Boot's own console set-up (structured ECS output, threshold, charset), and the console must stay
 * exactly as it is.
 */
@Configuration(proxyBeanMethods = false)
public class LogExportConfig {

  @Bean
  LogbackToOpenTelemetry logbackToOpenTelemetry(OpenTelemetry openTelemetry) {
    return new LogbackToOpenTelemetry(openTelemetry);
  }

  /** Spring calls close() when the context closes, so a closed SDK is never fed again. */
  static final class LogbackToOpenTelemetry implements AutoCloseable {

    private final Logger root;
    private final OpenTelemetryAppender appender = new OpenTelemetryAppender();

    LogbackToOpenTelemetry(OpenTelemetry openTelemetry) {
      LoggerContext logback = (LoggerContext) LoggerFactory.getILoggerFactory();
      root = logback.getLogger(Logger.ROOT_LOGGER_NAME);
      appender.setContext(logback);
      appender.setName("OTEL");
      // Only the correlation id. Every other MDC key stays out; traceId and spanId do not need
      // copying, because the record takes the trace and span from the current OpenTelemetry
      // context.
      appender.setMdcAttributesIncluded("correlationId");
      // The SDK reports its own export failures through java.util.logging, which Boot bridges to
      // Logback. Exporting those lines would feed the exporter with its own errors.
      appender.addFilter(new IgnoreOpenTelemetryOwnLogs());
      appender.setOpenTelemetry(openTelemetry);
      appender.start();
      root.addAppender(appender);
    }

    @Override
    public void close() {
      root.detachAppender(appender);
      appender.stop();
    }
  }

  private static final class IgnoreOpenTelemetryOwnLogs extends Filter<ILoggingEvent> {
    @Override
    public FilterReply decide(ILoggingEvent event) {
      return event.getLoggerName().startsWith("io.opentelemetry")
          ? FilterReply.DENY
          : FilterReply.NEUTRAL;
    }
  }
}
