package com.example.booking.mcp;

import com.example.booking.config.AppProperties;
import com.example.booking.logging.CorrelationIdFilter;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer;
import io.modelcontextprotocol.common.McpTransportContext;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.ai.mcp.customizer.McpClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Two small beans that the MCP client starter picks up: one hands the correlation id from the
 * request thread to the HTTP layer, the other adds the headers to every request to the server.
 */
@Configuration
class McpClientConfig {

  private static final String API_KEY_HEADER = "X-API-Key";

  /**
   * The HTTP customizer below runs where the MDC may be empty, so the id travels in the MCP
   * transport context. The provider is called on the thread that makes the tool call.
   */
  @Bean
  McpClientCustomizer<McpClient.SyncSpec> correlationIdContext() {
    return (connectionName, spec) ->
        spec.transportContextProvider(() -> {
          String id = MDC.get(CorrelationIdFilter.MDC_KEY);
          return id == null
              ? McpTransportContext.EMPTY
              : McpTransportContext.create(Map.of(CorrelationIdFilter.MDC_KEY, id));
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
    };
  }
}
