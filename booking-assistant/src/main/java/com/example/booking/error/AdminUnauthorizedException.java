package com.example.booking.error;

/** The X-Admin-Key header is missing or wrong, or no admin key is configured at all. */
public class AdminUnauthorizedException extends RuntimeException {

  public AdminUnauthorizedException() {
    // No detail on purpose: nothing about the attempt should reach a log or a response.
    super("admin key missing or wrong");
  }
}
