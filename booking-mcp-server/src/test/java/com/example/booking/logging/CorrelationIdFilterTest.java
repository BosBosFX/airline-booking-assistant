package com.example.booking.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CorrelationIdFilterTest {

  private final CorrelationIdFilter filter = new CorrelationIdFilter();

  /** Runs the filter and returns the id that was visible in MDC while the request was handled. */
  private String run(String header, MockHttpServletResponse response) throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", "/mcp");
    if (header != null) {
      request.addHeader("X-Correlation-Id", header);
    }
    AtomicReference<String> seen = new AtomicReference<>();
    filter.doFilter(request, response, (req, res) -> seen.set(MDC.get("correlationId")));
    return seen.get();
  }

  @Test
  void aValidIncomingIdIsUsedAndEchoed() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();

    assertThat(run("abc-123", response)).isEqualTo("abc-123");
    assertThat(response.getHeader("X-Correlation-Id")).isEqualTo("abc-123");
  }

  @Test
  void anIdWithUnexpectedCharactersIsReplacedByAGeneratedOne() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();

    String seen = run("bad id\nforged log line", response);

    assertThat(seen).matches("[0-9a-f-]{36}");
    assertThat(response.getHeader("X-Correlation-Id")).isEqualTo(seen);
  }

  @Test
  void aMissingIdIsGenerated() throws Exception {
    assertThat(run(null, new MockHttpServletResponse())).matches("[0-9a-f-]{36}");
  }

  @Test
  void anIdLongerThan64CharactersIsReplaced() throws Exception {
    assertThat(run("a".repeat(65), new MockHttpServletResponse())).hasSize(36);
  }

  @Test
  void theIdIsRemovedFromMdcAfterTheRequest() throws Exception {
    run("abc-123", new MockHttpServletResponse());

    assertThat(MDC.get("correlationId")).isNull();
  }
}
