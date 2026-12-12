package com.example.booking.error;

import com.example.booking.logging.CorrelationIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Every error leaves the API as RFC 7807 ProblemDetail with a contract {@code code} and the
 * correlation id. Extending Spring's base class keeps its mapping of the usual MVC exceptions (405,
 * 415, missing parameter, ...) and we only add our fields.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  @Override
  protected ResponseEntity<Object> handleMethodArgumentNotValid(
      MethodArgumentNotValidException ex,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    ProblemDetail problem = ex.getBody();
    problem.setDetail(ErrorCode.VALIDATION_ERROR.message());
    problem.setProperty("errors", fieldErrors(ex.getBindingResult()));
    return super.handleMethodArgumentNotValid(ex, headers, status, request);
  }

  @Override
  protected ResponseEntity<Object> handleHttpMessageNotReadable(
      HttpMessageNotReadableException ex,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    // Jackson's own message names internal classes, so the caller gets a fixed sentence.
    ProblemDetail problem =
        createProblemDetail(
            ex,
            status,
            "The request body is missing, malformed or has unknown fields.",
            null,
            null,
            request);
    return handleExceptionInternal(ex, problem, headers, status, request);
  }

  /**
   * Every Spring MVC error (400, 404, 405, 415, ...) ends here with its ProblemDetail built, so
   * this is the one place that adds our fields.
   */
  @Override
  protected ResponseEntity<Object> createResponseEntity(
      Object body, HttpHeaders headers, HttpStatusCode statusCode, WebRequest request) {
    if (body instanceof ProblemDetail problem) {
      // 404 has its own code; every other client-side MVC error (400, 405, 415, ...) is a
      // request that is not valid, which the contract calls VALIDATION_ERROR.
      ErrorCode code =
          statusCode.value() == 404
              ? ErrorCode.NOT_FOUND
              : statusCode.is4xxClientError()
                  ? ErrorCode.VALIDATION_ERROR
                  : ErrorCode.INTERNAL_ERROR;
      Problems.withCodeAndCorrelationId(problem, code, MDC.get(CorrelationIdFilter.MDC_KEY));
      if (problem.getInstance() == null && request instanceof ServletWebRequest servletRequest) {
        problem.setInstance(Problems.instanceUri(servletRequest.getRequest().getRequestURI()));
      }
    }
    return super.createResponseEntity(body, headers, statusCode, request);
  }

  @ExceptionHandler(Exception.class)
  ResponseEntity<ProblemDetail> handleAny(Exception ex, HttpServletRequest request) {
    ErrorCode code = Problems.classify(ex);
    if (code == ErrorCode.INTERNAL_ERROR) {
      log.error("Unexpected error", ex);
    } else {
      // Only the type: the provider's message can echo parts of the request or key.
      log.warn("code={} cause={}", code, ex.getClass().getSimpleName());
    }
    ProblemDetail problem =
        Problems.of(code, request.getRequestURI(), MDC.get(CorrelationIdFilter.MDC_KEY));
    return ResponseEntity.status(code.status()).body(problem);
  }

  private static List<Map<String, String>> fieldErrors(BindingResult result) {
    return result.getFieldErrors().stream()
        .map(e -> Map.of("field", e.getField(), "message", String.valueOf(e.getDefaultMessage())))
        .toList();
  }
}
