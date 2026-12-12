package com.example.booking.error;

import static org.assertj.core.api.Assertions.assertThat;

import com.openai.errors.OpenAIIoException;
import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;

class ProblemsTest {

  @Test
  void anUnreachableMcpServerIsBookingServiceUnavailable() {
    assertThat(Problems.classify(new BookingServiceUnavailableException(new RuntimeException())))
        .isEqualTo(ErrorCode.BOOKING_SERVICE_UNAVAILABLE);
  }

  @Test
  void aProviderFailureIsModelUnavailable() {
    assertThat(Problems.classify(new OpenAIIoException("down")))
        .isEqualTo(ErrorCode.MODEL_UNAVAILABLE);
  }

  @Test
  void aWrappedCauseIsStillFound() {
    Throwable wrapped = new IllegalStateException("wrapper", new OpenAIIoException("down"));

    assertThat(Problems.classify(wrapped)).isEqualTo(ErrorCode.MODEL_UNAVAILABLE);
  }

  @Test
  void anythingElseIsInternalError() {
    assertThat(Problems.classify(new NullPointerException())).isEqualTo(ErrorCode.INTERNAL_ERROR);
  }

  @Test
  void theProblemCarriesStatusCodeInstanceAndCorrelationId() {
    ProblemDetail problem = Problems.of(ErrorCode.MODEL_UNAVAILABLE, "/api/chat", "corr-1");

    assertThat(problem.getStatus()).isEqualTo(502);
    assertThat(problem.getDetail()).isEqualTo(ErrorCode.MODEL_UNAVAILABLE.message());
    assertThat(problem.getInstance()).hasToString("/api/chat");
    assertThat(problem.getProperties())
        .containsEntry("code", "MODEL_UNAVAILABLE")
        .containsEntry("correlationId", "corr-1");
  }

  @Test
  void aHostilePathDoesNotBreakTheErrorHandler() {
    ProblemDetail problem = Problems.of(ErrorCode.INTERNAL_ERROR, "/api/a b|c\"<", "corr-1");

    assertThat(problem.getInstance()).isNotNull();
  }

  @Test
  void aPathThatIsAlreadyValidIsNotEncodedAgain() {
    assertThat(Problems.instanceUri("/api/%61dmin/ingest")).hasToString("/api/%61dmin/ingest");
    assertThat(Problems.instanceUri("/api/admin;x=1/ingest")).hasToString("/api/admin;x=1/ingest");
  }

  @Test
  void aWrongAdminKeyIsUnauthorized() {
    assertThat(Problems.classify(new AdminUnauthorizedException()))
        .isEqualTo(ErrorCode.UNAUTHORIZED);
  }

  @Test
  void aMissingCorrelationIdIsLeftOut() {
    ProblemDetail problem = Problems.of(ErrorCode.INTERNAL_ERROR, "/api/chat", null);

    assertThat(problem.getProperties()).doesNotContainKey("correlationId");
  }
}
