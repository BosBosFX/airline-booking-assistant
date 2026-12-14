package com.example.booking.mcp;

import com.example.booking.config.AppProperties;
import com.example.booking.logging.CorrelationIdFilter;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer;
import io.modelcontextprotocol.common.McpTransportContext;
import java.util.HashMap;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.ai.mcp.customizer.McpClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Two small beans that the MCP client starter picks up: one hands the correlation id and the trace
 * headers from the calling thread to the HTTP layer, the other adds the headers to every request to
 * the server.
 */
@Configuration
class McpClientConfig {

  private static final String API_KEY_HEADER = "X-API-Key";

  /** Key of the transport context entry that holds the W3C trace headers (a Map). */
  static final String TRACE_HEADERS_KEY = "traceHeaders";

  /**
   * The HTTP customizer below runs where the MDC and the current span are not visible, so the
   * correlation id and the trace headers travel in the MCP transport context. The provider is
   * called on the thread that makes the tool call. The JDK HttpClient that the MCP client uses is
   * not instrumented by Boot, so the traceparent is written by hand: the server then continues the
   * trace of the tool call.
   */
  @Bean
  McpClientCustomizer<McpClient.SyncSpec> requestContext(Tracer tracer, Propagator propagator) {
    return (connectionName, spec) ->
        spec.transportContextProvider(() -> {
          Map<String, Object> values = new HashMap<>();
          String id = MDC.get(CorrelationIdFilter.MDC_KEY);
          if (id != null) {
            values.put(CorrelationIdFilter.MDC_KEY, id);
          }
          Span span = tracer.currentSpan();
          if (span != null) {
            Map<String, String> headers = new HashMap<>();
            propagator.inject(span.context(), headers, Map::put);
            values.put(TRACE_HEADERS_KEY, headers);
          }
          return values.isEmpty() ? McpTransportContext.EMPTY : McpTransportContext.create(values);
        });
  }

  @Bean
  McpSyncHttpClientRequestCustomizer mcpRequestHeaders(AppProperties properties) {
    String apiKey = properties.mcp().apiKey();
    return (request, method, endpoint, body, context) -> {
      request.setHeader(API_KEY_HEADER, apiKey);
      Object correlationId = context.get(CorrelationIdFilter.MDC_KEY);
      if (correlationId != null) {
        request.setHeader(CorrelationIdFilter.HEADER, correlationId.toString());
      }
      // Never logged: the values are only ids, but the rule is to log no header at all.
      if (context.get(TRACE_HEADERS_KEY) instanceof Map<?, ?> traceHeaders) {
        traceHeaders.forEach((name, value) -> request.setHeader(name.toString(), value.toString()));
      }
    };
  }
}
