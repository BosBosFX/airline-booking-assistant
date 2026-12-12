package com.example.booking.security;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.ServletException;
import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ApiKeyFilterTest {

  private static final String KEY = "s3cret-key";

  private final ApiKeyFilter filter = new ApiKeyFilter(KEY);

  private static MockHttpServletRequest request(String path, String key) {
    MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
    request.setServletPath(path);
    if (key != null) {
      request.addHeader("X-API-Key", key);
    }
    return request;
  }

  private static boolean passes(
      ApiKeyFilter filter, MockHttpServletRequest request, MockHttpServletResponse response)
      throws ServletException, IOException {
    MockFilterChain chain = new MockFilterChain();
    filter.doFilter(request, response, chain);
    return chain.getRequest() != null;
  }

  @Test
  void requestWithTheRightKeyIsPassedOn() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();

    assertThat(passes(filter, request("/mcp", KEY), response)).isTrue();
    assertThat(response.getStatus()).isEqualTo(200);
  }

  @Test
  void requestWithoutAKeyGets401AndIsNotPassedOn() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();

    assertThat(passes(filter, request("/mcp", null), response)).isFalse();
    assertThat(response.getStatus()).isEqualTo(401);
  }

  @Test
  void requestWithAWrongKeyGets401() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();

    assertThat(passes(filter, request("/mcp", "s3cret-kez"), response)).isFalse();
    assertThat(response.getStatus()).isEqualTo(401);
  }

  @Test
  void aKeyThatOnlyStartsWithTheRightKeyIsRejected() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();

    assertThat(passes(filter, request("/mcp", KEY + "x"), response)).isFalse();
    assertThat(response.getStatus()).isEqualTo(401);
  }

  @Test
  void healthCheckNeedsNoKey() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();

    assertThat(passes(filter, request("/actuator/health", null), response)).isTrue();
    assertThat(passes(filter, request("/actuator/health/readiness", null), response)).isTrue();
  }

  @Test
  void otherActuatorEndpointsNeedTheKey() throws Exception {
    MockHttpServletResponse response = new MockHttpServletResponse();

    assertThat(passes(filter, request("/actuator/env", null), response)).isFalse();
    assertThat(response.getStatus()).isEqualTo(401);
  }

  @Test
  void healthPrefixTrickInTheRawUriDoesNotOpenOtherPaths() throws Exception {
    MockHttpServletRequest request = request("/mcp", null);
    request.setRequestURI("/actuator/health/../mcp");
    MockHttpServletResponse response = new MockHttpServletResponse();

    assertThat(passes(filter, request, response)).isFalse();
    assertThat(response.getStatus()).isEqualTo(401);
  }

  @Test
  void withNoKeyConfiguredEverythingIsRejectedEvenAnEmptyHeader() throws Exception {
    ApiKeyFilter unconfigured = new ApiKeyFilter("");

    MockHttpServletResponse withEmptyHeader = new MockHttpServletResponse();
    MockHttpServletResponse withoutHeader = new MockHttpServletResponse();

    assertThat(passes(unconfigured, request("/mcp", ""), withEmptyHeader)).isFalse();
    assertThat(passes(unconfigured, request("/mcp", null), withoutHeader)).isFalse();
    assertThat(withEmptyHeader.getStatus()).isEqualTo(401);
    assertThat(withoutHeader.getStatus()).isEqualTo(401);
  }

  @Test
  void withNoKeyConfiguredHealthStaysOpen() throws Exception {
    ApiKeyFilter unconfigured = new ApiKeyFilter("");

    assertThat(
            passes(unconfigured, request("/actuator/health", null), new MockHttpServletResponse()))
        .isTrue();
  }
}
