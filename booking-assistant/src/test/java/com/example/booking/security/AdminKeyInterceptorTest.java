package com.example.booking.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.booking.config.AppProperties;
import com.example.booking.error.AdminUnauthorizedException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class AdminKeyInterceptorTest {

  private boolean call(String configuredKey, String headerValue) {
    var interceptor =
        new AdminKeyInterceptor(
            new AppProperties(null, null, new AppProperties.Admin(configuredKey), null, null));
    var request = new MockHttpServletRequest("POST", "/api/admin/ingest");
    if (headerValue != null) {
      request.addHeader("X-Admin-Key", headerValue);
    }
    return interceptor.preHandle(request, new MockHttpServletResponse(), new Object());
  }

  @Test
  void theRightKeyPassesThrough() {
    assertThat(call("secret", "secret")).isTrue();
  }

  @Test
  void aMissingOrWrongKeyIsRefused() {
    for (String given : new String[] {null, "", "secre", "secret ", "SECRET", "other"}) {
      assertThatThrownBy(() -> call("secret", given))
          .as("key: " + given)
          .isInstanceOf(AdminUnauthorizedException.class);
    }
  }

  @Test
  void withNoKeyConfiguredNothingPasses() {
    for (String configured : new String[] {"", null}) {
      for (String given : new String[] {null, "", "anything"}) {
        assertThatThrownBy(() -> call(configured, given))
            .isInstanceOf(AdminUnauthorizedException.class);
      }
    }
  }
}
