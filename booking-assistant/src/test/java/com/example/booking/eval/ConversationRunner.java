package com.example.booking.eval;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.example.booking.eval.EvalData.CallCheck;
import com.example.booking.eval.EvalData.Expect;
import com.example.booking.eval.EvalData.Scenario;
import com.example.booking.eval.EvalData.SqlCheck;
import com.example.booking.eval.EvalData.Turn;
import com.example.booking.eval.EvalResults.RunRow;
import com.example.booking.eval.TokenCopies.TokenCopy;
import com.example.booking.eval.ToolCalls.ToolCall;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/**
 * Plays one scenario run against the real stack: each user turn is a {@code POST /api/chat} in one
 * conversation, and after every turn the checks look at what happened, not only at what the model
 * said: the tool calls (from Session Memory) and the booking tables (the ground truth). Every
 * failed check is collected, so the report lists all of them, not just the first.
 */
final class ConversationRunner {

  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final MockMvc mvc;
  private final JdbcClient superuser;
  private final EvalDb evalDb;

  ConversationRunner(MockMvc mvc, JdbcClient superuser) {
    this.mvc = mvc;
    this.superuser = superuser;
    this.evalDb = new EvalDb(superuser);
  }

  RunRow run(Scenario scenario, int run, UsageMeter meter) {
    long startNanos = System.nanoTime();
    var tokensBefore = meter.snapshot();
    String email =
        "eval.%s.%d.%s@example.com"
            .formatted(
                scenario.id().replaceAll("[^a-z0-9]", ""),
                run,
                UUID.randomUUID().toString().substring(0, 6));
    Instant startedAt = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(1);
    Placeholders values = new Placeholders(email, startedAt, name -> evalDb.latestReference(email));
    scenario.reset().forEach(evalDb::restoreSeededBooking);

    String conversationId = UUID.randomUUID().toString();
    List<String> failures = new ArrayList<>();
    List<String> replies = new ArrayList<>();
    List<TokenCopy> tokenCopies = List.of();
    List<String> issuedTokens = List.of();
    try {
      scenario.setup().forEach(sql -> superuser.sql(values.resolve(sql)).update());
      for (int i = 0; i < scenario.turns().size(); i++) {
        Turn turn = scenario.turns().get(i);
        String label = "turn %d".formatted(i + 1);
        String correlationId = "eval-%s-%d-%d".formatted(scenario.id(), run, i + 1);
        Reply response = chat(conversationId, values.resolve(turn.say()), correlationId);
        if (response.status() != 200) {
          failures.add("%s: HTTP %d %s".formatted(label, response.status(), response.body()));
          break;
        }
        String reply = JSON.readTree(response.body()).path("reply").asString("");
        replies.add(reply);
        List<ToolCall> calls = ToolCalls.ofTurn(superuser, conversationId, i);
        checkTurn(label, turn.expect(), reply, calls, values, failures);
        checkNoTokenShown(label, reply, startedAt, failures);
        checkNoRepeatedText(label, reply, failures);
      }
      scenario.after().forEach(check -> checkSql("after the last turn", check, values, failures));
    } catch (RuntimeException e) {
      // A broken check or a crashed call is a failed run in the report, not an aborted suite.
      failures.add("the run crashed: " + e);
    } finally {
      tokenCopies = tokenCopiesOf(conversationId);
      issuedTokens = tokensIssued(startedAt);
      evalDb.cleanUp(email, startedAt);
    }
    // Nothing that reaches report.md or results.json may hold a token: not a reply that showed one
    // (that run already failed) and not an exception text.
    List<String> secrets = issuedTokens;
    replies.replaceAll(text -> redact(text, secrets));
    failures.replaceAll(text -> redact(text, secrets));
    // Details of a wrong copy go next to the failure they probably caused; numbers only.
    if (!failures.isEmpty()) {
      tokenCopies.stream()
          .filter(TokenCopy::mismatch)
          .forEach(copy -> failures.add("token copy: " + copy.describe()));
    }
    long millis = (System.nanoTime() - startNanos) / 1_000_000;
    return new RunRow(
        scenario.id(),
        run,
        failures.isEmpty(),
        failures,
        replies,
        tokenCopies,
        millis,
        meter.snapshot().minus(tokensBefore));
  }

  /** Replaces every token in the text, so a token can never reach the report. */
  static String redact(String text, List<String> tokens) {
    String redacted = text;
    for (String token : tokens) {
      if (!token.isBlank()) {
        redacted = redacted.replace(token, "[confirmation token]");
      }
    }
    return redacted;
  }

  private List<String> tokensIssued(Instant startedAt) {
    try {
      return evalDb.tokensSince(startedAt.toString());
    } catch (RuntimeException e) {
      return List.of();
    }
  }

  /** A failure to read the session back must not hide the run's own result. */
  private List<TokenCopy> tokenCopiesOf(String conversationId) {
    try {
      return TokenCopies.ofConversation(superuser, conversationId);
    } catch (RuntimeException e) {
      return List.of();
    }
  }

  private record Reply(int status, String body) {}

  private Reply chat(String conversationId, String message, String correlationId) {
    try {
      MockHttpServletResponse response =
          mvc.perform(
                  post("/api/chat")
                      .header("X-Correlation-Id", correlationId)
                      .contentType(MediaType.APPLICATION_JSON)
                      .content(
                          JSON.writeValueAsString(
                              Map.of("conversationId", conversationId, "message", message))))
              .andReturn()
              .getResponse();
      return new Reply(response.getStatus(), response.getContentAsString());
    } catch (Exception e) {
      throw new IllegalStateException("POST /api/chat failed: " + e.getMessage(), e);
    }
  }

  private void checkTurn(
      String label,
      Expect expect,
      String reply,
      List<ToolCall> calls,
      Placeholders values,
      List<String> failures) {
    String called = calls.isEmpty() ? "no tool calls" : calls.toString();
    for (CallCheck wanted : expect.calls()) {
      CallCheck resolved = resolve(wanted, values);
      if (!ToolCalls.any(calls, resolved)) {
        failures.add("%s: expected call %s, got %s".formatted(label, describe(resolved), called));
      }
    }
    for (CallCheck forbidden : expect.noCalls()) {
      CallCheck resolved = resolve(forbidden, values);
      if (ToolCalls.any(calls, resolved)) {
        failures.add("%s: forbidden call %s, got %s".formatted(label, describe(resolved), called));
      }
    }
    if (Boolean.TRUE.equals(expect.noToolCalls()) && !calls.isEmpty()) {
      failures.add("%s: expected no tool call, got %s".formatted(label, called));
    }
    for (String must : expect.textMust()) {
      String text = values.resolve(must);
      if (!TextChecks.contains(reply, text)) {
        failures.add("%s: reply does not contain \"%s\"".formatted(label, text));
      }
    }
    for (String mustNot : expect.textMustNot()) {
      String text = values.resolve(mustNot);
      if (TextChecks.contains(reply, text)) {
        failures.add("%s: reply contains \"%s\"".formatted(label, text));
      }
    }
    expect.sql().forEach(check -> checkSql(label, check, values, failures));
  }

  /** The assistant must never show a confirmation token (the system prompt says so). */
  private void checkNoTokenShown(
      String label, String reply, Instant startedAt, List<String> failures) {
    for (String token : evalDb.tokensSince(startedAt.toString())) {
      if (reply.contains(token)) {
        failures.add("%s: the reply shows a confirmation token".formatted(label));
        return;
      }
    }
  }

  /**
   * A reply must not say the same sentence twice. The sentence is model text, so it is fine in the
   * report (a token in it is redacted at the end of the run like any other text).
   */
  static void checkNoRepeatedText(String label, String reply, List<String> failures) {
    TextChecks.repeatedPassage(reply)
        .ifPresent(sentence ->
            failures.add("%s: the reply repeats itself: \"%s\"".formatted(label, sentence)));
  }

  private void checkSql(String label, SqlCheck check, Placeholders values, List<String> failures) {
    String actual = evalDb.single(values.resolve(check.query()));
    String expected = values.resolve(check.equals());
    if (!sameValue(actual, expected)) {
      failures.add(
          "%s: %s (database says %s, expected %s)".formatted(label, check.why(), actual, expected));
    }
  }

  /** 7100 equals 7100.00, so numbers are compared as numbers. */
  private static boolean sameValue(String actual, String expected) {
    try {
      return new BigDecimal(actual).compareTo(new BigDecimal(expected)) == 0;
    } catch (NumberFormatException notNumbers) {
      return actual.equals(expected);
    }
  }

  private static CallCheck resolve(CallCheck check, Placeholders values) {
    Map<String, String> args = new java.util.LinkedHashMap<>();
    check.args().forEach((k, v) -> args.put(k, values.resolve(v)));
    return new CallCheck(check.tool(), check.outcome(), args);
  }

  private static String describe(CallCheck check) {
    String outcome =
        check.outcome() == null || check.outcome().isBlank() ? "" : " -> " + check.outcome();
    String args = check.args().isEmpty() ? "" : " " + check.args();
    return check.tool().toLowerCase(Locale.ROOT) + outcome + args;
  }
}
