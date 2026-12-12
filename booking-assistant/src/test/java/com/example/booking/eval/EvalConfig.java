package com.example.booking.eval;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * Settings of the evaluation. Each one is a system property ({@code -Deval.runs=1}) or, if that is
 * not set, an environment variable ({@code EVAL_RUNS=1}), so it works the same from Maven, from
 * make and from an IDE. The defaults run the full suite.
 */
final class EvalConfig {

  private EvalConfig() {}

  /** How many golden questions to use; 0 or less means all. Smoke runs use a few. */
  static int questions() {
    return integer("eval.questions", 0);
  }

  static int unanswerable() {
    return integer("eval.unanswerable", 0);
  }

  /** Question ids to use (answerable and unanswerable), comma separated; empty means all. */
  static List<String> ids() {
    return list("eval.ids");
  }

  /** Scenario ids to run, comma separated; empty means all. */
  static List<String> scenarios() {
    return list("eval.scenarios");
  }

  /** How often each scenario runs. A model is not deterministic, so one run proves little. */
  static int runs() {
    return Math.max(1, integer("eval.runs", 3));
  }

  /** Minimum share of golden questions whose expected file is in the top 4 results. */
  static double retrievalThreshold() {
    return number("eval.threshold.retrieval", 0.9);
  }

  /** Minimum share of questions (answerable and unanswerable) that pass every answer check. */
  static double answersThreshold() {
    return number("eval.threshold.answers", 0.85);
  }

  /** Minimum pass rate of every conversation scenario (2 of 3 runs is 0.66). */
  static double scenarioThreshold() {
    return number("eval.threshold.scenario", 0.66);
  }

  /**
   * The judge is a stronger model than the assistant's default, so it does not share the
   * assistant's blind spots. EVAL_JUDGE_MODEL overrides it.
   */
  static String judgeModel() {
    return get("eval.judge.model", "gpt-5.4");
  }

  /** Empty means: 0, unless the model family rejects a temperature (see {@link Judge}). */
  static String judgeTemperature() {
    return get("eval.judge.temperature", "");
  }

  static Path outputDir() {
    return Path.of(get("eval.output", "target/eval"));
  }

  /** Rejects a missing key before anything starts (Docker, the server jar, Spring). */
  static void requireOpenAiKey() {
    String key = System.getenv("OPENAI_API_KEY");
    if (key == null || key.isBlank()) {
      throw new IllegalStateException(
          "The evaluation calls the real OpenAI API and needs OPENAI_API_KEY in the environment."
              + " Load it first, for example: set -a; . ./.env; set +a");
    }
  }

  private static String get(String property, String fallback) {
    String value = System.getProperty(property);
    if (value == null || value.isBlank()) {
      value = System.getenv(property.toUpperCase().replace('.', '_'));
    }
    return value == null || value.isBlank() ? fallback : value.strip();
  }

  private static List<String> list(String property) {
    String value = get(property, "");
    return value.isBlank()
        ? List.of()
        : Arrays.stream(value.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
  }

  private static int integer(String property, int fallback) {
    return Integer.parseInt(get(property, String.valueOf(fallback)));
  }

  private static double number(String property, double fallback) {
    return Double.parseDouble(get(property, String.valueOf(fallback)));
  }
}
