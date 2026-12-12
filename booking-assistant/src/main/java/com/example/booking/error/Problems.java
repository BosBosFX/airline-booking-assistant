package com.example.booking.error;

import com.openai.errors.OpenAIException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import org.springframework.http.ProblemDetail;
import org.springframework.web.util.UriUtils;

/**
 * Turns a failure into an {@link ErrorCode} and a {@link ProblemDetail}. One place for both the
 * REST error handler and the SSE error event, so the two always say the same thing.
 */
public final class Problems {

  private Problems() {}

  public static ErrorCode classify(Throwable failure) {
    // Wrappers (Reactor, tool loop) can hide the real cause, so look down the whole chain.
    for (Throwable t = failure; t != null; t = t.getCause()) {
      if (t instanceof AdminUnauthorizedException) {
        return ErrorCode.UNAUTHORIZED;
      }
      if (t instanceof BookingServiceUnavailableException) {
        return ErrorCode.BOOKING_SERVICE_UNAVAILABLE;
      }
      // Phase 5 (Ollama) adds its own exception type here.
      if (t instanceof OpenAIException) {
        return ErrorCode.MODEL_UNAVAILABLE;
      }
    }
    return ErrorCode.INTERNAL_ERROR;
  }

  public static ProblemDetail of(ErrorCode code, String instance, String correlationId) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(code.status(), code.message());
    problem.setInstance(instanceUri(instance));
    return withCodeAndCorrelationId(problem, code, correlationId);
  }

  /**
   * The request path as a URI. The raw path is already valid URI text, so it is used as it is
   * (encoding it again would turn %61 into %2561). Only a path that is not valid, such as one with
   * a space or a quote, is encoded, so a hostile path can never make the error handler fail.
   */
  public static URI instanceUri(String path) {
    if (path == null) {
      return null;
    }
    try {
      return URI.create(path);
    } catch (IllegalArgumentException notValidUri) {
      return URI.create(UriUtils.encodePath(path, StandardCharsets.UTF_8));
    }
  }

  /** Adds the contract's extra fields to any problem, including the ones Spring MVC builds. */
  public static ProblemDetail withCodeAndCorrelationId(
      ProblemDetail problem, ErrorCode code, String correlationId) {
    problem.setProperty("code", code.name());
    if (correlationId != null) {
      problem.setProperty("correlationId", correlationId);
    }
    return problem;
  }
}
