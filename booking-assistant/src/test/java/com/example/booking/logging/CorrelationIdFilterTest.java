package com.example.booking.logging;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.FilterChain;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CorrelationIdFilterTest {

  private final CorrelationIdFilter filter = new CorrelationIdFilter();

  /** Runs the filter and returns the id that was in the MDC while the request was handled. */
  private String run(String incomingHeader, MockHttpServletResponse response) throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest();
    if (incomingHeader != null) {
      request.addHeader(CorrelationIdFilter.HEADER, incomingHeader);
    }
    AtomicReference<String> seen = new AtomicReference<>();
    FilterChain chain = (req, res) -> seen.set(MDC.get(CorrelationIdFilter.MDC_KEY));
    filter.doFilter(request, response, chain);
    return seen.get();
  }

  @Test
  void aValidIncomingIdIsUsedAndEchoed() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();

    String seen = run("abc-123", response);

    assertThat(seen).isEqualTo("abc-123");
    assertThat(response.getHeader(CorrelationIdFilter.HEADER)).isEqualTo("abc-123");
  }

  @Test
  void aMissingIdIsGenerated() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();

    String seen = run(null, response);

    assertThat(seen).matches("[0-9a-f-]{36}");
    assertThat(response.getHeader(CorrelationIdFilter.HEADER)).isEqualTo(seen);
  }

  @Test
  void anIdWithOddCharactersIsReplacedSoItCannotInjectIntoLogs() throws Exception {
    String seen = run("x\",\"admin\":true", new MockHttpServletResponse());

    assertThat(seen).matches("[0-9a-f-]{36}");
  }

  @Test
  void anIdLongerThan64CharactersIsReplaced() throws Exception {
    String seen = run("a".repeat(65), new MockHttpServletResponse());

    assertThat(seen).hasSize(36);
  }

  @Test
  void theMdcIsClearedAfterTheRequest() throws Exception {
    run("abc-123", new MockHttpServletResponse());

    assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
  }
}
