package com.example.booking.eval;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.TemporalAdjusters;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fills the {@code {placeholders}} of the scenario file. The seed data is relative to the day the
 * database was created, so a scenario names its dates relative to today: {@code {today+7}}, {@code
 * {comingFriday}}. Other values belong to one run: {@code {email}} (unique, so runs never see each
 * other's bookings), {@code {startedAt}}, and {@code {bookingRef}} (read from the database when it
 * is needed). An unknown name fails the run: a typo must not pass silently.
 */
final class Placeholders {

  private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z]+)(\\+(\\d+))?}");

  private final LocalDate today;
  private final String email;
  private final Instant startedAt;
  private final Function<String, String> lookup;

  /**
   * @param lookup resolves the values that live in the database ({@code bookingRef})
   */
  Placeholders(String email, Instant startedAt, Function<String, String> lookup) {
    this.today = LocalDate.now(ZoneOffset.UTC);
    this.email = email;
    this.startedAt = startedAt;
    this.lookup = lookup;
  }

  String email() {
    return email;
  }

  Instant startedAt() {
    return startedAt;
  }

  String resolve(String text) {
    Matcher matcher = PLACEHOLDER.matcher(text);
    StringBuilder out = new StringBuilder();
    while (matcher.find()) {
      int plus = matcher.group(3) == null ? 0 : Integer.parseInt(matcher.group(3));
      matcher.appendReplacement(out, Matcher.quoteReplacement(value(matcher.group(1), plus)));
    }
    matcher.appendTail(out);
    return out.toString();
  }

  private String value(String name, int plusDays) {
    return switch (name) {
      case "today" -> today.plusDays(plusDays).toString();
      // The first Friday after today. "next Friday" can also mean the one after; a scenario
      // accepts both with {comingFriday}|{comingFriday+7}.
      case "comingFriday" ->
          today.with(TemporalAdjusters.next(DayOfWeek.FRIDAY)).plusDays(plusDays).toString();
      case "email" -> email;
      case "startedAt" -> startedAt.toString();
      case "bookingRef" -> lookup.apply(name);
      default -> throw new IllegalArgumentException("Unknown placeholder {" + name + "}");
    };
  }
}
