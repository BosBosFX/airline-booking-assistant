package com.example.booking.error;

/**
 * A rule was broken. The message is written for the model: short, no internal ids, and it says the
 * next step. Being a RuntimeException it also rolls back the surrounding transaction.
 */
public class BookingException extends RuntimeException {

  private final ErrorCode code;

  public BookingException(ErrorCode code, String message) {
    super(message);
    this.code = code;
  }

  public ErrorCode code() {
    return code;
  }
}
