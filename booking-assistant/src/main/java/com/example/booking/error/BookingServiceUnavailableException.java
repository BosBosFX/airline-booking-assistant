package com.example.booking.error;

/** The MCP server could not be reached (or refused our key), so no tool can run. */
public class BookingServiceUnavailableException extends RuntimeException {

  public BookingServiceUnavailableException(Throwable cause) {
    // The cause message is kept out of this one: it can name hosts, and the API must not show it.
    super("booking MCP server unavailable", cause);
  }
}
