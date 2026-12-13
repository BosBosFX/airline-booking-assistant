package com.example.booking.validation;

import com.example.booking.error.BookingException;
import com.example.booking.error.ErrorCode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Shape checks for tool input. They live next to the services (not in the tools) so that any future
 * adapter gets the same behaviour. Each method returns the normalised value.
 */
public final class Inputs {

  /** Mirrors CHECK (passenger_count BETWEEN 1 AND 6) on booking in V1__booking_schema.sql. */
  public static final int MAX_PASSENGERS = 6;

  private static final Pattern AIRPORT = Pattern.compile("^[A-Za-z]{3}$");
  private static final Pattern FLIGHT_NUMBER = Pattern.compile("^[Aa][Uu][0-9]{1,4}$");
  private static final Pattern REFERENCE = Pattern.compile("^[A-Za-z0-9]{6}$");
  private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
  private static final Pattern PERSON_NAME = Pattern.compile("^\\p{L}[\\p{L} '\\-]{0,49}$");

  private Inputs() {}

  public static String airportCode(String field, String value) {
    return matching(field, value, AIRPORT, "must be a 3-letter airport code such as AMS")
        .toUpperCase(Locale.ROOT);
  }

  public static String flightNumber(String value) {
    return matching("flightNumber", value, FLIGHT_NUMBER, "must look like AU101")
        .toUpperCase(Locale.ROOT);
  }

  public static String reference(String value) {
    return matching("reference", value, REFERENCE, "must be 6 letters or digits")
        .toUpperCase(Locale.ROOT);
  }

  /** Emails are stored and compared in lower case. */
  public static String email(String value) {
    String trimmed = required("email", value);
    if (trimmed.length() > 254 || !EMAIL.matcher(trimmed).matches()) {
      throw invalid("email must be a valid email address");
    }
    return trimmed.toLowerCase(Locale.ROOT);
  }

  public static LocalDate date(String field, String value) {
    String trimmed = required(field, value);
    try {
      return LocalDate.parse(trimmed);
    } catch (DateTimeParseException e) {
      throw invalid(field + " must be a date in the format yyyy-MM-dd");
    }
  }

  public static String personName(String field, String value) {
    return matching(field, value, PERSON_NAME, "must be 1 to 50 letters (spaces, ' and - allowed)");
  }

  /** Case-insensitive search term, so only the length is checked. */
  public static String lastNameFilter(String value) {
    String trimmed = required("lastName", value);
    if (trimmed.length() > 50) {
      throw invalid("lastName must be at most 50 characters");
    }
    return trimmed;
  }

  public static String token(String value) {
    String trimmed = required("confirmationToken", value);
    if (trimmed.length() < 20 || trimmed.length() > 64) {
      throw invalid("confirmationToken must be the token returned by the first call");
    }
    return trimmed;
  }

  /** Required free text of at most {@code max} characters, for example a support ticket summary. */
  public static String text(String field, String value, int max) {
    String trimmed = required(field, value);
    if (trimmed.length() > max) {
      throw invalid(field + " must be at most " + max + " characters");
    }
    return trimmed;
  }

  /** Optional free text: null or blank means none (returns null). */
  public static String optionalText(String field, String value, int max) {
    if (value == null || value.isBlank()) {
      return null;
    }
    return text(field, value, max);
  }

  private static String matching(String field, String value, Pattern pattern, String rule) {
    String trimmed = required(field, value);
    if (!pattern.matcher(trimmed).matches()) {
      throw invalid(field + " " + rule);
    }
    return trimmed;
  }

  private static String required(String field, String value) {
    if (value == null || value.isBlank()) {
      throw invalid(field + " is required");
    }
    return value.trim();
  }

  private static BookingException invalid(String message) {
    return new BookingException(ErrorCode.VALIDATION_ERROR, message);
  }
}
