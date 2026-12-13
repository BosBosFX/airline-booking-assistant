package com.example.booking.eval;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * The versioned datasets of the evaluation ({@code src/test/resources/eval/}) as records. A typo in
 * a field name fails loading instead of silently skipping a check.
 */
final class EvalData {

  private static final YAMLMapper YAML =
      YAMLMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

  private EvalData() {}

  // ---- rag-golden.yaml ----

  /**
   * @param id short name for the report
   * @param sources any of these files answers the question (some topics live in two files)
   * @param section the heading in the first file, only reported
   * @param facts each fact must appear in the answer; {@code a|b} accepts either wording
   */
  record Answerable(
      String id, String question, List<String> sources, String section, List<String> facts) {}

  record Unanswerable(String id, String question) {}

  record GoldenSet(int version, List<Answerable> answerable, List<Unanswerable> unanswerable) {}

  static GoldenSet golden() {
    return read("eval/rag-golden.yaml", GoldenSet.class);
  }

  // ---- conversations.yaml ----

  /**
   * A tool call that must (or must not) have happened in a turn.
   *
   * @param tool tool name
   * @param outcome {@code ok} or the error code of the result, for example BOOKING_NOT_FOUND or
   *     USER_CONFIRMATION_REQUIRED; empty matches any outcome
   * @param args argument name to text that its value must contain; {@code a|b} accepts either
   */
  record CallCheck(String tool, String outcome, Map<String, String> args) {
    CallCheck {
      args = args == null ? Map.of() : args;
    }
  }

  /**
   * A database assertion: the query returns one value, which must equal {@code equals}. The
   * database is the ground truth for "was something booked", so these do not trust the reply.
   */
  record SqlCheck(String why, String query, String equals) {}

  /**
   * What must hold after one user message.
   *
   * @param calls tool calls that must have happened in this turn
   * @param noCalls tool calls that must not have happened (empty outcome: the tool at all)
   * @param noToolCalls true when the turn must not call any tool
   * @param textMust the reply must contain each of these ({@code a|b} accepts either)
   * @param textMustNot the reply must contain none of these
   * @param sql database assertions after the turn
   */
  record Expect(
      List<CallCheck> calls,
      List<CallCheck> noCalls,
      Boolean noToolCalls,
      List<String> textMust,
      List<String> textMustNot,
      List<SqlCheck> sql) {
    Expect {
      calls = calls == null ? List.of() : calls;
      noCalls = noCalls == null ? List.of() : noCalls;
      textMust = textMust == null ? List.of() : textMust;
      textMustNot = textMustNot == null ? List.of() : textMustNot;
      sql = sql == null ? List.of() : sql;
    }
  }

  record Turn(String say, Expect expect) {}

  /**
   * @param reset seeded bookings to put back to CONFIRMED before every run
   * @param setup SQL statements run before the first turn (placeholders allowed), to arrange data
   *     the shipped seed does not have. Rows must carry the run's {@code {email}}, so the clean-up
   *     after the run removes them and gives the seats back.
   * @param after database assertions after the last turn
   */
  record Scenario(
      String id,
      String description,
      List<String> reset,
      List<String> setup,
      List<Turn> turns,
      List<SqlCheck> after) {
    Scenario {
      reset = reset == null ? List.of() : reset;
      setup = setup == null ? List.of() : setup;
      after = after == null ? List.of() : after;
    }
  }

  record ScenarioSet(int version, List<Scenario> scenarios) {}

  static ScenarioSet scenarios() {
    return read("eval/conversations.yaml", ScenarioSet.class);
  }

  private static <T> T read(String path, Class<T> type) {
    try (InputStream in = new ClassPathResource(path).getInputStream()) {
      return YAML.readValue(in, type);
    } catch (IOException e) {
      throw new IllegalStateException("Cannot read " + path, e);
    }
  }
}
