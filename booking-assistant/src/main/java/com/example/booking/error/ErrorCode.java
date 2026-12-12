package com.example.booking.error;

import org.springframework.http.HttpStatus;

/** The codes of the API contract (docs/api/assistant-openapi.yaml), each with its HTTP status. */
public enum ErrorCode {
  VALIDATION_ERROR(HttpStatus.BAD_REQUEST, "Request validation failed."),
  UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "A valid X-Admin-Key header is required."),
  NOT_FOUND(HttpStatus.NOT_FOUND, "No such endpoint."),
  MODEL_UNAVAILABLE(
      HttpStatus.BAD_GATEWAY, "The language model is not available. Please try again later."),
  BOOKING_SERVICE_UNAVAILABLE(
      HttpStatus.SERVICE_UNAVAILABLE,
      "The booking service is not available. Please try again later."),
  INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong.");

  private final HttpStatus status;
  private final String message;

  ErrorCode(HttpStatus status, String message) {
    this.status = status;
    this.message = message;
  }

  public HttpStatus status() {
    return status;
  }

  /** Safe to show to the caller: no internals. */
  public String message() {
    return message;
  }
}
