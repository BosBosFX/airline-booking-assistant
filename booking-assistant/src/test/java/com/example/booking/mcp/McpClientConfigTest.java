package com.example.booking.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.booking.config.AppProperties;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer;
import io.modelcontextprotocol.common.McpTransportContext;
import java.net.URI;
import java.net.http.HttpRequest;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;

class McpClientConfigTest {

  private static final String TRACEPARENT =
      "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";

  private final Tracer tracer = mock(Tracer.class);
  private final Propagator propagator = mock(Propagator.class);
  private final McpClientConfig config = new McpClientConfig();

  @AfterEach
  void clearMdc() {
    MDC.clear();
  }

  /** The context provider that the customizer bean registers on the MCP client. */
  @SuppressWarnings("unchecked")
  private Supplier<McpTransportContext> provider() {
    McpClient.SyncSpec spec = mock(McpClient.SyncSpec.class);
    config.requestContext(tracer, propagator).customize("booking", spec);
    ArgumentCaptor<Supplier<McpTransportContext>> captor = ArgumentCaptor.forClass(Supplier.class);
    verify(spec).transportContextProvider(captor.capture());
    return captor.getValue();
  }

  private void currentSpanIs(Span span) {
    when(tracer.currentSpan()).thenReturn(span);
  }

  /** Makes the propagator write the given headers, like the W3C propagator does. */
  private void propagatorWrites(Map<String, String> headers) {
    doAnswer(
            call -> {
              Propagator.Setter<Map<String, String>> setter = call.getArgument(2);
              headers.forEach((name, value) -> setter.set(call.getArgument(1), name, value));
              return null;
            })
        .when(propagator)
        .inject(any(TraceContext.class), any(), any());
  }

  private static java.net.http.HttpHeaders sentHeaders(McpTransportContext context) {
    HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost/mcp"));
    AppProperties properties =
        new AppProperties(new AppProperties.Mcp("secret-key"), null, null, null);
    McpSyncHttpClientRequestCustomizer customizer =
        new McpClientConfig().mcpRequestHeaders(properties);
    customizer.customize(request, "POST", URI.create("http://localhost/mcp"), "{}", context);
    return request.POST(HttpRequest.BodyPublishers.noBody()).build().headers();
  }

  @Test
  void theProviderPutsTheTraceHeadersOfTheCurrentSpanInTheContext() {
    Span span = mock(Span.class);
    when(span.context()).thenReturn(mock(TraceContext.class));
    currentSpanIs(span);
    propagatorWrites(Map.of("traceparent", TRACEPARENT, "tracestate", "k=v"));

    McpTransportContext context = provider().get();

    assertThat(context.get("traceHeaders"))
        .isEqualTo(Map.of("traceparent", TRACEPARENT, "tracestate", "k=v"));
  }

  @Test
  void theProviderHasNoTraceHeadersWhenThereIsNoCurrentSpan() {
    currentSpanIs(null);

    McpTransportContext context = provider().get();

    assertThat(context).isSameAs(McpTransportContext.EMPTY);
  }

  @Test
  void theProviderKeepsTheCorrelationIdWithOrWithoutASpan() {
    MDC.put("correlationId", "req-7");
    currentSpanIs(null);
    assertThat(provider().get().get("correlationId")).isEqualTo("req-7");
    assertThat(provider().get().get("traceHeaders")).isNull();

    Span span = mock(Span.class);
    when(span.context()).thenReturn(mock(TraceContext.class));
    currentSpanIs(span);
    propagatorWrites(Map.of("traceparent", TRACEPARENT));
    McpTransportContext context = provider().get();
    assertThat(context.get("correlationId")).isEqualTo("req-7");
    assertThat(context.get("traceHeaders")).isEqualTo(Map.of("traceparent", TRACEPARENT));
  }

  @Test
  void theCustomizerCopiesEveryTraceHeaderOntoTheRequestAndKeepsTheOthers() {
    McpTransportContext context =
        McpTransportContext.create(
            Map.of(
                "correlationId",
                "req-7",
                "traceHeaders",
                Map.of("traceparent", TRACEPARENT, "tracestate", "k=v")));

    var headers = sentHeaders(context);

    assertThat(headers.firstValue("traceparent")).hasValue(TRACEPARENT);
    assertThat(headers.firstValue("tracestate")).hasValue("k=v");
    assertThat(headers.firstValue("X-Correlation-Id")).hasValue("req-7");
    assertThat(headers.firstValue("X-API-Key")).hasValue("secret-key");
  }

  @Test
  void theCustomizerSetsNoTraceHeaderWithoutThem() {
    var headers = sentHeaders(McpTransportContext.EMPTY);

    assertThat(headers.firstValue("traceparent")).isEmpty();
    assertThat(headers.firstValue("tracestate")).isEmpty();
    assertThat(headers.firstValue("X-API-Key")).hasValue("secret-key");
  }
}
