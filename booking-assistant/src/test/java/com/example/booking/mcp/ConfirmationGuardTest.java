package com.example.booking.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ConfirmationGuardTest {

  /** What the MCP client hands over for a tool result: the content list, the tool JSON inside. */
  private static String result(String toolJson) {
    return "[{\"type\":\"text\",\"text\":" + quote(toolJson) + "}]";
  }

  private static String quote(String text) {
    return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
  }

  private static final String PREPARED = result("{\"confirmationToken\":\"tok-1\",\"summary\":{}}");

  @Test
  void aTokenIssuedInThisRequestCannotConfirmInTheSameRequest() {
    var guard = new ConfirmationGuard();
    guard.remember(PREPARED);

    var refusal = guard.refusal("confirm_booking", "{\"confirmationToken\":\"tok-1\"}");

    assertThat(refusal).isPresent();
    assertThat(refusal.get())
        .contains("\"error\"")
        .contains("\"code\":\"USER_CONFIRMATION_REQUIRED\"")
        .contains("\"message\"")
        .contains("wait for the reply")
        .doesNotContain("tok-1");
  }

  /** The server trims the token, so a padded token books the same offer and must be refused too. */
  @Test
  void aTokenWithSpacesOrNewlinesAroundItIsTheSameToken() {
    var guard = new ConfirmationGuard();
    guard.remember(PREPARED);

    for (String padded :
        new String[] {" tok-1", "tok-1 ", "tok-1\\n", "\\ttok-1\\r\\n", "  tok-1  "}) {
      assertThat(guard.refusal("confirm_booking", "{\"confirmationToken\":\"" + padded + "\"}"))
          .as("padded: [" + padded + "]")
          .isPresent();
      assertThat(guard.refusal("cancel_booking", "{\"confirmationToken\":\"" + padded + "\"}"))
          .isPresent();
    }
  }

  @Test
  void aPaddedTokenInAResultIsRememberedWithoutThePadding() {
    var guard = new ConfirmationGuard();
    guard.remember(result("{\"confirmationToken\":\" tok-2\\n\"}"));

    assertThat(guard.refusal("confirm_booking", "{\"confirmationToken\":\"tok-2\"}")).isPresent();
  }

  @Test
  void theSameGoesForTheSecondCallOfCancel() {
    var guard = new ConfirmationGuard();
    guard.remember(result("{\"stage\":\"CONFIRMATION_REQUIRED\",\"confirmationToken\":\"tok-c\"}"));

    assertThat(
            guard.refusal(
                "cancel_booking",
                "{\"reference\":\"K7Q2ZP\",\"email\":\"a@b.c\",\"confirmationToken\":\"tok-c\"}"))
        .isPresent();
  }

  @Test
  void aTokenFromAnEarlierRequestIsAccepted() {
    var guard = new ConfirmationGuard(); // a new request: nothing remembered yet

    assertThat(guard.refusal("confirm_booking", "{\"confirmationToken\":\"tok-1\"}")).isEmpty();
  }

  @Test
  void anotherTokenIsAcceptedEvenWhenOneWasIssuedInThisRequest() {
    var guard = new ConfirmationGuard();
    guard.remember(PREPARED);

    assertThat(guard.refusal("confirm_booking", "{\"confirmationToken\":\"tok-older\"}")).isEmpty();
  }

  @Test
  void cancelWithoutATokenIsTheFirstCallAndIsAllowed() {
    var guard = new ConfirmationGuard();
    guard.remember(PREPARED);

    assertThat(guard.refusal("cancel_booking", "{\"reference\":\"K7Q2ZP\",\"email\":\"a@b.c\"}"))
        .isEmpty();
  }

  @Test
  void otherToolsAreNeverRefused() {
    var guard = new ConfirmationGuard();
    guard.remember(PREPARED);

    assertThat(guard.refusal("get_booking", "{\"confirmationToken\":\"tok-1\"}")).isEmpty();
    assertThat(guard.refusal("prepare_booking", "{}")).isEmpty();
  }

  @Test
  void inputAndResultsThatAreNotJsonOrHaveNoTokenAreIgnored() {
    var guard = new ConfirmationGuard();

    guard.remember("not json at all");
    guard.remember(result("{\"flights\":[]}"));
    guard.remember("[]");

    assertThat(guard.refusal("confirm_booking", "{}")).isEmpty();
    assertThat(guard.refusal("confirm_booking", "{\"confirmationToken\":\"\"}")).isEmpty();
  }

  @Test
  void aTokenInAPlainJsonResultIsRemembered() {
    var guard = new ConfirmationGuard();
    guard.remember("{\"confirmationToken\":\"tok-plain\"}");

    assertThat(guard.refusal("confirm_booking", "{\"confirmationToken\":\"tok-plain\"}"))
        .isPresent();
  }

  /** The MCP client reads the first JSON value and ignores the rest, so the guard must too. */
  @Test
  void anythingAfterTheFirstJsonObjectIsIgnoredLikeTheClientDoes() {
    var guard = new ConfirmationGuard();
    guard.remember(PREPARED);

    assertThat(guard.refusal("confirm_booking", "{\"confirmationToken\":\"tok-1\"} {}"))
        .isPresent();
    assertThat(guard.refusal("cancel_booking", "{\"confirmationToken\":\"tok-1\"}{\"a\":1}"))
        .isPresent();
  }

  @Test
  void aTokenInAResultWithTrailingTextIsStillRemembered() {
    var guard = new ConfirmationGuard();
    guard.remember(result("{\"confirmationToken\":\"tok-9\"} trailing"));
    guard.remember("{\"confirmationToken\":\"tok-8\"} {}");

    assertThat(guard.refusal("confirm_booking", "{\"confirmationToken\":\"tok-9\"}")).isPresent();
    assertThat(guard.refusal("confirm_booking", "{\"confirmationToken\":\"tok-8\"}")).isPresent();
  }

  @Test
  void argumentsThatAreNotJsonAreRefusedBecauseTheTokenCannotBeChecked() {
    var guard = new ConfirmationGuard();

    var refusal = guard.refusal("confirm_booking", "also not json");

    assertThat(refusal).isPresent();
    assertThat(refusal.get())
        .contains("\"code\":\"USER_CONFIRMATION_REQUIRED\"")
        .contains("valid JSON");
    assertThat(guard.refusal("cancel_booking", "{\"confirmationToken\":")).isPresent();
    assertThat(guard.refusal("get_booking", "also not json")).isEmpty();
  }
}
