package com.example.booking.error;

/** Error codes shared with the assistant (see docs/mcp-tools.md). */
public enum ErrorCode {
  VALIDATION_ERROR,
  AIRPORT_NOT_SERVED,
  FLIGHT_NOT_FOUND,
  FLIGHT_NOT_BOOKABLE,
  NOT_ENOUGH_SEATS,
  BOOKING_NOT_FOUND,
  TOKEN_INVALID,
  TOKEN_EXPIRED,
  BOOKING_ALREADY_CANCELLED,
  CANCELLATION_NOT_ALLOWED,
  INTERNAL_ERROR
}
