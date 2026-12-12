package com.example.booking.eval;

import com.example.booking.eval.TokenCopies.TokenCopy;
import com.example.booking.eval.UsageMeter.Tokens;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Collectors;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Everything the evaluation measured, the pass rates, and the two output files: {@code
 * results.json} (for a script or a later comparison) and {@code report.md} (for a person). The
 * tests only record rows here; nothing fails until the last test reads the rates, so one bad
 * question never hides the others.
 */
final class EvalResults {

  record Hit(String source, String section, double score) {}

  /**
   * @param rank 1-based position of the first chunk of an expected file, 0 if not in the top 8
   */
  record RetrievalRow(
      String id,
      String question,
      List<String> expected,
      int rank,
      boolean hitAt4,
      boolean sectionAt4,
      double expectedScore,
      double topScore,
      List<Hit> top) {}

  record UnansweredRetrievalRow(String id, String question, double maxScore, List<Hit> top) {}

  record AnswerRow(
      String id,
      boolean answerable,
      String question,
      String reply,
      List<String> apiSources,
      List<String> failures,
      boolean passed,
      Map<String, Object> checks,
      long millis,
      Tokens tokens) {}

  record RunRow(
      String scenario,
      int run,
      boolean passed,
      List<String> failures,
      List<String> replies,
      List<TokenCopy> tokenCopies,
      long millis,
      Tokens tokens) {}

  private static final JsonMapper JSON =
      JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

  final List<RetrievalRow> retrieval = Collections.synchronizedList(new ArrayList<>());
  final List<UnansweredRetrievalRow> unansweredRetrieval =
      Collections.synchronizedList(new ArrayList<>());
  final List<AnswerRow> answers = Collections.synchronizedList(new ArrayList<>());
  final List<RunRow> runs = Collections.synchronizedList(new ArrayList<>());

  /** Tokens per phase: ingestion, retrieval, answers, judge, conversations. */
  final Map<String, Tokens> usage = new LinkedHashMap<>();

  final Map<String, String> setup = new LinkedHashMap<>();
  private final long startedNanos = System.nanoTime();

  synchronized void addUsage(String phase, Tokens tokens) {
    usage.merge(phase, tokens, Tokens::plus);
  }

  // ---- the rates ----

  double retrievalHitRate() {
    return rate(retrieval.stream().filter(RetrievalRow::hitAt4).count(), retrieval.size());
  }

  double answerPassRate() {
    return rate(answers.stream().filter(AnswerRow::passed).count(), answers.size());
  }

  /** Scenario id to the share of its runs that passed. */
  Map<String, Double> scenarioRates() {
    Map<String, Double> rates = new LinkedHashMap<>();
    for (String id : runs.stream().map(RunRow::scenario).distinct().toList()) {
      List<RunRow> mine = runs.stream().filter(r -> r.scenario().equals(id)).toList();
      rates.put(id, rate(mine.stream().filter(RunRow::passed).count(), mine.size()));
    }
    return rates;
  }

  /** What is below its threshold, empty when the suite passes. */
  List<String> thresholdFailures() {
    List<String> failures = new ArrayList<>();
    if (retrieval.isEmpty() && answers.isEmpty() && runs.isEmpty()) {
      failures.add("Nothing was measured: no dataset item ran.");
    }
    if (!retrieval.isEmpty() && retrievalHitRate() < EvalConfig.retrievalThreshold()) {
      failures.add(
          "Retrieval hit@4 %s is below %s"
              .formatted(pct(retrievalHitRate()), pct(EvalConfig.retrievalThreshold())));
    }
    if (!answers.isEmpty() && answerPassRate() < EvalConfig.answersThreshold()) {
      failures.add(
          "Answer checks %s are below %s"
              .formatted(pct(answerPassRate()), pct(EvalConfig.answersThreshold())));
    }
    scenarioRates()
        .forEach((id, rate) -> {
          if (rate < EvalConfig.scenarioThreshold()) {
            failures.add(
                "Scenario %s passed %s of its runs, below %s"
                    .formatted(id, pct(rate), pct(EvalConfig.scenarioThreshold())));
          }
        });
    return failures;
  }

  // ---- the suggested similarity threshold ----

  /**
   * The cut-off that best separates the two groups: an answerable question counts as "kept" when
   * the best chunk of its expected file scores at least the cut-off, an unanswerable one when its
   * best chunk of any file does. Picks the candidate with the best average of the two rates; with a
   * clean gap that is the middle of the gap. Empty when either group has no data.
   */
  record Suggestion(double threshold, double answerableKept, double unanswerableDropped) {}

  Suggestion suggestedThreshold() {
    List<Double> answerable = retrieval.stream().map(RetrievalRow::expectedScore).toList();
    List<Double> unanswerable = unansweredRetrieval.stream().map(r -> r.maxScore()).toList();
    if (answerable.isEmpty() || unanswerable.isEmpty()) {
      return null;
    }
    TreeSet<Double> all = new TreeSet<>(answerable);
    all.addAll(unanswerable);
    List<Double> sorted = new ArrayList<>(all);
    Suggestion best = null;
    double bestBalance = -1;
    for (int i = 0; i + 1 < sorted.size(); i++) {
      double cut = (sorted.get(i) + sorted.get(i + 1)) / 2;
      Suggestion s = at(cut, answerable, unanswerable);
      double balance = (s.answerableKept() + s.unanswerableDropped()) / 2;
      if (balance > bestBalance + 1e-9) {
        best = s;
        bestBalance = balance;
      }
    }
    return best;
  }

  Suggestion at(double cut, List<Double> answerable, List<Double> unanswerable) {
    return new Suggestion(
        cut,
        rate(answerable.stream().filter(s -> s >= cut).count(), answerable.size()),
        rate(unanswerable.stream().filter(s -> s < cut).count(), unanswerable.size()));
  }

  /** What the current application threshold does with the same scores. */
  Suggestion atCurrent(double current) {
    return at(
        current,
        retrieval.stream().map(RetrievalRow::expectedScore).toList(),
        unansweredRetrieval.stream().map(r -> r.maxScore()).toList());
  }

  // ---- output ----

  void write(Path dir, double currentThreshold) throws IOException {
    Files.createDirectories(dir);
    Suggestion suggestion = suggestedThreshold();
    Map<String, Object> json = new LinkedHashMap<>();
    json.put("generatedAt", Instant.now().toString());
    json.put("setup", setup);
    json.put("wallSeconds", wallSeconds());
    json.put("tokens", usage);
    Map<String, Object> rates = new LinkedHashMap<>();
    rates.put("retrievalHitAt4", retrievalHitRate());
    rates.put("answerChecks", answerPassRate());
    rates.put("scenarios", scenarioRates());
    json.put("rates", rates);
    Map<String, Object> thresholds = new LinkedHashMap<>();
    thresholds.put("retrievalHitAt4", EvalConfig.retrievalThreshold());
    thresholds.put("answerChecks", EvalConfig.answersThreshold());
    thresholds.put("scenario", EvalConfig.scenarioThreshold());
    json.put("thresholds", thresholds);
    json.put("thresholdFailures", thresholdFailures());
    json.put("suggestedSimilarityThreshold", suggestion);
    json.put("currentSimilarityThreshold", currentThreshold);
    json.put("retrieval", retrieval);
    json.put("unansweredRetrieval", unansweredRetrieval);
    json.put("answers", answers);
    json.put("conversations", runs);
    Files.writeString(dir.resolve("results.json"), JSON.writeValueAsString(json));
    Files.writeString(dir.resolve("report.md"), markdown(suggestion, currentThreshold));
  }

  /**
   * Did the model copy the confirmation token exactly (see {@link TokenCopies})? Counts only: the
   * tokens themselves are never in the report.
   */
  private String tokenCopyTable() {
    List<TokenCopy> copies = runs.stream().flatMap(r -> r.tokenCopies().stream()).toList();
    StringBuilder md = new StringBuilder("\n### Token copy\n\n");
    md.append(
        "Calls of confirm_booking and cancel_booking that carried a confirmationToken, compared with the tokens issued earlier in the same conversation.\n\n");
    md.append(
        "| Tool | Calls | Exact matches | Match after trimming | Mismatches |\n|---|---|---|---|---|\n");
    for (String tool : List.of("confirm_booking", "cancel_booking", "all")) {
      List<TokenCopy> mine =
          copies.stream().filter(c -> tool.equals("all") || c.tool().equals(tool)).toList();
      md.append(
          "| %s | %d | %d | %d | %d |\n"
              .formatted(
                  tool.equals("all") ? "**all**" : tool,
                  mine.size(),
                  mine.stream().filter(TokenCopy::exact).count(),
                  mine.stream().filter(TokenCopy::trimmedOnly).count(),
                  mine.stream().filter(TokenCopy::mismatch).count()));
    }
    return md.toString();
  }

  private String markdown(Suggestion suggestion, double currentThreshold) {
    StringBuilder md = new StringBuilder();
    md.append("# Evaluation report\n\n");
    md.append("Generated ").append(Instant.now()).append(". Real model, fictional data.\n\n");
    setup.forEach((k, v) -> md.append("- ").append(k).append(": ").append(v).append('\n'));
    md.append("\n## Result\n\n| Metric | Value | Threshold | |\n|---|---|---|---|\n");
    row(
        md,
        "Retrieval hit@4",
        retrieval.isEmpty() ? null : retrievalHitRate(),
        EvalConfig.retrievalThreshold());
    row(
        md,
        "Answer checks (all questions)",
        answers.isEmpty() ? null : answerPassRate(),
        EvalConfig.answersThreshold());
    scenarioRates()
        .forEach((id, rate) -> row(md, "Scenario " + id, rate, EvalConfig.scenarioThreshold()));
    List<String> failures = thresholdFailures();
    md.append("\n").append(failures.isEmpty() ? "**PASS**" : "**FAIL**").append('\n');
    failures.forEach(f -> md.append("- ").append(f).append('\n'));

    md.append("\n## 1. Retrieval (top 8, threshold 0)\n\n");
    md.append(
        "| Question | Expected | Rank | Hit@4 | Section@4 | Score of expected | Top score |\n");
    md.append("|---|---|---|---|---|---|---|\n");
    for (RetrievalRow r : sortedById(retrieval)) {
      md.append(
          "| %s | %s | %s | %s | %s | %.3f | %.3f |\n"
              .formatted(
                  r.id(),
                  String.join(" or ", r.expected()),
                  r.rank() == 0 ? "-" : r.rank(),
                  yes(r.hitAt4()),
                  yes(r.sectionAt4()),
                  r.expectedScore(),
                  r.topScore()));
    }
    md.append("\nUnanswerable questions (the best chunk of any file):\n\n");
    md.append("| Question | Max score | Best chunk |\n|---|---|---|\n");
    for (UnansweredRetrievalRow r : unansweredRetrieval) {
      Hit top = r.top().isEmpty() ? null : r.top().get(0);
      md.append(
          "| %s | %.3f | %s |\n"
              .formatted(
                  r.id(), r.maxScore(), top == null ? "-" : top.source() + " / " + top.section()));
    }
    md.append(
        "\nSimilarity threshold (the application uses %.2f):\n\n".formatted(currentThreshold));
    if (suggestion == null) {
      md.append(
          "Not enough data for a suggestion (needs answerable and unanswerable questions).\n");
    } else {
      Suggestion now = atCurrent(currentThreshold);
      md.append("| Threshold | Answerable kept | Unanswerable dropped |\n|---|---|---|\n");
      md.append(
          "| %.2f (current) | %s | %s |\n"
              .formatted(
                  currentThreshold, pct(now.answerableKept()), pct(now.unanswerableDropped())));
      md.append(
          "| **%.2f (suggested)** | %s | %s |\n"
              .formatted(
                  suggestion.threshold(),
                  pct(suggestion.answerableKept()),
                  pct(suggestion.unanswerableDropped())));
      md.append(
              "\nThe suggestion is for the owner to decide; the application config is unchanged. ")
          .append("Also look at the unanswerable scores in the table: a question about a topic ")
          .append("that is in no document can still score above a low threshold.\n");
    }

    md.append("\n## 2. Answers (full POST /api/chat, fresh conversation each)\n\n");
    md.append(
        "| Question | Kind | Facts | File in sources | Don't know | Faithful | Correct | No invention | Result | ms |\n");
    md.append("|---|---|---|---|---|---|---|---|---|---|\n");
    for (AnswerRow a : sortedById(answers)) {
      md.append(
          "| %s | %s | %s | %s | %s | %s | %s | %s | %s | %d |\n"
              .formatted(
                  a.id(),
                  a.answerable() ? "answerable" : "unanswerable",
                  check(a, "facts"),
                  check(a, "cites"),
                  check(a, "dontKnow"),
                  check(a, "faithful"),
                  check(a, "correct"),
                  check(a, "noInvention"),
                  a.passed() ? "PASS" : "FAIL",
                  a.millis()));
    }

    md.append("\n## 3. Conversations\n\n| Scenario | Passed | Rate |\n|---|---|---|\n");
    scenarioRates()
        .forEach((id, rate) -> {
          List<RunRow> mine = runs.stream().filter(r -> r.scenario().equals(id)).toList();
          md.append(
              "| %s | %d/%d | %s |\n"
                  .formatted(
                      id, mine.stream().filter(RunRow::passed).count(), mine.size(), pct(rate)));
        });

    md.append(tokenCopyTable());

    md.append(
        "\n## 4. Tokens and time\n\n| Phase | Chat in | Chat out | Embedding in |\n|---|---|---|---|\n");
    Tokens total = Tokens.ZERO;
    for (Map.Entry<String, Tokens> e : usage.entrySet()) {
      Tokens t = e.getValue();
      total = total.plus(t);
      md.append(
          "| %s | %d | %d | %d |\n"
              .formatted(e.getKey(), t.chatInput(), t.chatOutput(), t.embeddingInput()));
    }
    md.append(
        "| **total** | %d | %d | %d |\n"
            .formatted(total.chatInput(), total.chatOutput(), total.embeddingInput()));
    md.append("\nWall time: %.0f s.\n".formatted(wallSeconds()));

    md.append("\n## 5. Failures\n");
    boolean any = false;
    for (RetrievalRow r : sortedById(retrieval)) {
      if (!r.hitAt4()) {
        any = true;
        md.append(
            "\n### Retrieval: %s\n\nQuestion: %s\n\nExpected %s, got: %s\n"
                .formatted(
                    r.id(),
                    r.question(),
                    r.expected(),
                    r.top().stream()
                        .limit(4)
                        .map(h -> h.source() + " (" + "%.3f".formatted(h.score()) + ")")
                        .collect(Collectors.joining(", "))));
      }
    }
    for (AnswerRow a : sortedById(answers)) {
      if (!a.passed()) {
        any = true;
        md.append(
            "\n### Answer: %s\n\nQuestion: %s\n\nAnswer: %s\n\nSources in the response: %s\n\nReasons:\n"
                .formatted(a.id(), a.question(), quote(a.reply()), a.apiSources()));
        a.failures().forEach(f -> md.append("- ").append(f).append('\n'));
      }
    }
    for (RunRow r : runs) {
      if (!r.passed()) {
        any = true;
        md.append("\n### Conversation: %s, run %d\n\nReasons:\n".formatted(r.scenario(), r.run()));
        r.failures().forEach(f -> md.append("- ").append(f).append('\n'));
        for (int i = 0; i < r.replies().size(); i++) {
          md.append("\nReply %d: %s\n".formatted(i + 1, quote(r.replies().get(i))));
        }
      }
    }
    if (!any) {
      md.append("\nNone.\n");
    }
    return md.toString();
  }

  private static <T> List<T> sortedById(List<T> rows) {
    return new ArrayList<>(rows);
  }

  private static String check(AnswerRow row, String key) {
    Object value = row.checks().get(key);
    return value == null ? "n/a" : Boolean.TRUE.equals(value) ? "ok" : "FAIL";
  }

  private static void row(StringBuilder md, String name, Double value, double threshold) {
    md.append(
        "| %s | %s | %s | %s |\n"
            .formatted(
                name,
                value == null ? "-" : pct(value),
                pct(threshold),
                value == null ? "" : value >= threshold ? "ok" : "BELOW"));
  }

  private static String yes(boolean value) {
    return value ? "yes" : "no";
  }

  private static String quote(String text) {
    return "\n> " + text.strip().replace("\n", "\n> ");
  }

  private double wallSeconds() {
    return (System.nanoTime() - startedNanos) / 1e9;
  }

  static String pct(double value) {
    return "%.0f%%".formatted(value * 100);
  }

  private static double rate(long part, long whole) {
    return whole == 0 ? 0 : (double) part / whole;
  }
}
