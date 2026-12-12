package com.example.booking.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.config.AppProperties;
import jakarta.servlet.FilterChain;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

class AdminKeyFilterTest {

  private final AtomicBoolean reachedController = new AtomicBoolean();
  private final FilterChain chain = (req, res) -> reachedController.set(true);

  private MockHttpServletResponse call(String configuredKey, String path, String headerValue)
      throws Exception {
    var filter =
        new AdminKeyFilter(
            new AppProperties(null, null, new AppProperties.Admin(configuredKey), null, null),
            JsonMapper.builder().build());
    var request = new MockHttpServletRequest("POST", path);
    if (headerValue != null) {
      request.addHeader("X-Admin-Key", headerValue);
    }
    var response = new MockHttpServletResponse();
    filter.doFilter(request, response, chain);
    return response;
  }

  @Test
  void theRightKeyPassesThrough() throws Exception {
    var response = call("secret", "/api/admin/ingest", "secret");

    assertThat(reachedController).isTrue();
    assertThat(response.getStatus()).isEqualTo(200);
  }

  @Test
  void aMissingOrWrongKeyIsRefusedWithAProblemDetail() throws Exception {
    for (String given : new String[] {null, "", "secre", "secret ", "SECRET", "other"}) {
      reachedController.set(false);

      var response = call("secret", "/api/admin/ingest", given);

      assertThat(reachedController).as("key: " + given).isFalse();
      assertThat(response.getStatus()).as("key: " + given).isEqualTo(401);
      assertThat(response.getContentType()).startsWith("application/problem+json");
      assertThat(response.getContentAsString())
          .contains("\"code\":\"UNAUTHORIZED\"")
          .contains("\"status\":401")
          .doesNotContain("secret");
    }
  }

  @Test
  void withNoKeyConfiguredNothingPasses() throws Exception {
    for (String configured : new String[] {"", null}) {
      for (String given : new String[] {null, "", "anything"}) {
        reachedController.set(false);

        var response = call(configured, "/api/admin/ingest", given);

        assertThat(reachedController).isFalse();
        assertThat(response.getStatus()).isEqualTo(401);
      }
    }
  }

  @Test
  void otherPathsAreNotChecked() throws Exception {
    var response = call("secret", "/api/chat", null);

    assertThat(reachedController).isTrue();
    assertThat(response.getStatus()).isEqualTo(200);
  }
}
