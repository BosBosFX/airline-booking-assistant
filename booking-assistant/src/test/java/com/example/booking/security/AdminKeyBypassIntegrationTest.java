package com.example.booking.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.support.PostgresIntegrationTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Real Tomcat on a real port, because MockMvc does not parse paths like Tomcat does. Spring MVC
 * routes on the decoded path with the ;params removed, so each of these URLs reaches the ingest
 * controller. The admin key check must see them as the admin endpoint too.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AdminKeyBypassIntegrationTest extends PostgresIntegrationTest {

  private static final String[] PATHS_TO_THE_SAME_ENDPOINT = {
    "/api/admin/ingest",
    "/api/%61dmin/ingest", // %61 is "a"
    "/api/admin;x=1/ingest",
    "/api;x/admin/ingest",
    "/api/admin/%69ngest",
  };

  @LocalServerPort int port;

  private HttpResponse<String> post(String path, String adminKey) throws Exception {
    var request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .POST(HttpRequest.BodyPublishers.noBody());
    if (adminKey != null) {
      request.header("X-Admin-Key", adminKey);
    }
    return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  @Test
  void everySpellingOfTheAdminPathNeedsTheKey() throws Exception {
    for (String path : PATHS_TO_THE_SAME_ENDPOINT) {
      var response = post(path, null);

      assertThat(response.statusCode()).as(path).isEqualTo(401);
      assertThat(response.body()).as(path).contains("\"code\":\"UNAUTHORIZED\"");
    }
    assertThat(embeddings.calls()).as("nothing reached the embedding provider").isZero();
  }

  @Test
  void aWrongKeyIsRefusedOnEverySpellingToo() throws Exception {
    for (String path : PATHS_TO_THE_SAME_ENDPOINT) {
      assertThat(post(path, "not-the-key").statusCode()).as(path).isEqualTo(401);
    }
    assertThat(embeddings.calls()).isZero();
  }

  /** Proves the test is meaningful: with the key, these odd spellings do reach the controller. */
  @Test
  void withTheKeyTheOddSpellingsReachTheController() throws Exception {
    for (String path : PATHS_TO_THE_SAME_ENDPOINT) {
      assertThat(post(path, "test-admin-key").statusCode()).as(path).isEqualTo(200);
    }
  }
}
