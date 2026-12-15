package com.example.booking.eval;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The deterministic checks on a reply. They are deliberately loose about formatting (case, spaces
 * inside "8 kg", the multiplication sign) and strict about numbers: "8 kg" must not match "28 kg".
 */
final class TextChecks {

  /**
   * Ways the assistant says that it does not have the answer, in the words the prompt suggests.
   * "customer support" alone counts as a don't-know, which is generous: an answer that invents a
   * rule and then adds "contact customer support" passes this check. The noInvention judge check of
   * the same question compensates; neither check is enough alone.
   */
  private static final Pattern DONT_KNOW =
      Pattern.compile(
          "don'?t know|do not know|don.t have|do not have|no information|not sure|unable to"
              + "|can'?t (find|confirm|answer|help with that)|cannot (find|confirm|answer)"
              + "|not (covered|mentioned|listed|included in)|isn'?t (covered|mentioned|listed)"
              + "|no details|customer support|contact oases",
          Pattern.CASE_INSENSITIVE);

  /** A bullet, a numbered item or a table row: lines that legitimately repeat between flights. */
  private static final Pattern LIST_OR_TABLE_LINE =
      Pattern.compile("^\\s*([-*+•]\\s|\\d+[.)]\\s|\\|)");

  private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.!?])\\s+");

  /**
   * Shorter sentences repeat on purpose ("Is the email correct?", "Fares:"). A sentence this long
   * written twice is the model repeating itself.
   */
  private static final int MIN_REPEATED_LENGTH = 40;

  private TextChecks() {}

  /**
   * The first sentence that the reply says twice, or empty. Why this rule: a model that writes a
   * preamble before a tool call can decide not to call the tool and then repeat the preamble in its
   * final answer, so the customer reads the same text twice (the copies may be on separate lines or
   * on one line). Prose is split into sentences, and case and spacing are ignored. List and table
   * lines are skipped because two flights legitimately share lines such as "- Economy Saver: 2,150
   * AED", and sentences under {@value #MIN_REPEATED_LENGTH} characters are skipped because a short
   * phrase can repeat in a normal summary.
   */
  static Optional<String> repeatedPassage(String reply) {
    Map<String, String> firstCopies = new HashMap<>();
    for (String line : reply.split("\\R")) {
      if (LIST_OR_TABLE_LINE.matcher(line).find()) {
        continue;
      }
      for (String sentence : SENTENCE_END.split(line.strip())) {
        String normalised = normalise(sentence).replace("*", "").replaceAll("\\s+", " ").strip();
        if (normalised.length() < MIN_REPEATED_LENGTH) {
          continue;
        }
        String first = firstCopies.putIfAbsent(normalised, sentence.strip());
        if (first != null) {
          return Optional.of(first);
        }
      }
    }
    return Optional.empty();
  }

  /** True when the reply contains the text, or any of the {@code a|b} alternatives. */
  static boolean contains(String reply, String spec) {
    String text = normalise(reply);
    for (String alternative : spec.split("\\|")) {
      String wanted = normalise(alternative).strip();
      if (!wanted.isEmpty() && toPattern(wanted).matcher(text).find()) {
        return true;
      }
    }
    return false;
  }

  /** The specs that are missing from the reply. */
  static List<String> missing(String reply, List<String> specs) {
    List<String> missing = new ArrayList<>();
    for (String spec : specs) {
      if (!contains(reply, spec)) {
        missing.add(spec);
      }
    }
    return missing;
  }

  static boolean saysDontKnow(String reply) {
    return DONT_KNOW.matcher(normalise(reply)).find();
  }

  private static String normalise(String text) {
    return text.toLowerCase(Locale.ROOT)
        .replace(' ', ' ')
        .replace(' ', ' ')
        .replace('×', 'x')
        .replace('’', '\'');
  }

  /** Spaces in the wanted text match any run of spaces; a number must not touch other digits. */
  private static Pattern toPattern(String wanted) {
    String body = Pattern.quote(wanted).replaceAll("\\s+", "\\\\E\\\\s*\\\\Q");
    String start = Character.isDigit(wanted.charAt(0)) ? "(?<![\\d.,])" : "";
    String end = Character.isDigit(wanted.charAt(wanted.length() - 1)) ? "(?!\\d)" : "";
    return Pattern.compile(start + body + end);
  }
}
