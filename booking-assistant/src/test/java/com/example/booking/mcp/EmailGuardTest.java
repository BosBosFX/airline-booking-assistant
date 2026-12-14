package com.example.booking.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class EmailGuardTest {

  private final EmailGuard guard = new EmailGuard();

  private static String prepare(String email) {
    return "{\"flightNumber\":\"OX101\",\"email\":\"" + email + "\"}";
  }

  @Test
  void otherToolsAreNeverRefused() {
    assertThat(guard.refusal("get_booking", prepare("x@y.com"), List.of())).isEmpty();
    assertThat(guard.refusal("search_flights", "{}", List.of("nothing"))).isEmpty();
  }

  private static String ticket(String email) {
    return "{\"category\":\"COMPLAINT\",\"email\":\"" + email + "\",\"summary\":\"Late bag\"}";
  }

  @Test
  void aTicketWithAnEmailTheUserNeverWroteIsRefused() {
    var refusal =
        guard.refusal(
            "create_support_ticket", ticket("invented@example.com"), List.of("I want a human"));

    assertThat(refusal).isPresent();
    assertThat(refusal.get())
        .contains("\"code\":\"EMAIL_NOT_FROM_USER\"")
        .doesNotContain("invented@example.com");
  }

  @Test
  void aTicketWithTheUsersOwnEmailPasses() {
    assertThat(
            guard.refusal(
                "create_support_ticket",
                ticket("Ada@Example.com"),
                List.of("I want a human", "my email is ada@example.com")))
        .isEmpty();
  }

  @Test
  void aTicketWithoutUserMessagesOrWithUnreadableArgumentsIsRefused() {
    assertThat(guard.refusal("create_support_ticket", ticket("ada@example.com"), List.of()))
        .isPresent();
    assertThat(guard.refusal("create_support_ticket", "not json", List.of("ada@example.com")))
        .isPresent();
  }

  @Test
  void anEmailInTheCurrentMessagePasses() {
    assertThat(
            guard.refusal(
                "prepare_booking", prepare("ada@example.com"), List.of("Book it, ada@example.com")))
        .isEmpty();
  }

  @Test
  void anEmailInAnEarlierMessagePasses() {
    List<String> messages = List.of("My email is ada@example.com", "OX101 Saver please");

    assertThat(guard.refusal("prepare_booking", prepare("ada@example.com"), messages)).isEmpty();
  }

  @Test
  void theCaseDoesNotMatter() {
    assertThat(
            guard.refusal(
                "prepare_booking", prepare("Ada@Example.COM"), List.of("ada@example.com")))
        .isEmpty();
    assertThat(
            guard.refusal(
                "prepare_booking", prepare("ada@example.com"), List.of("Mail: ADA@EXAMPLE.COM.")))
        .isEmpty();
  }

  @Test
  void spacesAroundTheEmailArgumentAreIgnored() {
    assertThat(
            guard.refusal(
                "prepare_booking", prepare("  ada@example.com\\n"), List.of("ada@example.com")))
        .isEmpty();
  }

  @Test
  void anEmailThatIsNotInTheUsersMessagesIsRefusedWithAModelReadableError() {
    // The model could have copied it from a tool result or made it up: either way the user did not
    // write it, so only the user's messages are passed in.
    var refusal =
        guard.refusal(
            "prepare_booking", prepare("passenger@example.com"), List.of("Book OX101 for Ada"));

    assertThat(refusal).isPresent();
    assertThat(refusal.get())
        .contains("\"error\"")
        .contains("\"code\":\"EMAIL_NOT_FROM_USER\"")
        .contains("\"message\"")
        .contains("Ask the user")
        .doesNotContain("passenger@example.com");
  }

  @Test
  void withoutAnyUserMessagesTheCallIsRefused() {
    assertThat(guard.refusal("prepare_booking", prepare("ada@example.com"), List.of())).isPresent();
  }

  @Test
  void aBlankOrMissingEmailIsLeftToTheServer() {
    assertThat(guard.refusal("prepare_booking", prepare("   "), List.of())).isEmpty();
    assertThat(guard.refusal("prepare_booking", "{\"flightNumber\":\"OX101\"}", List.of()))
        .isEmpty();
  }

  /**
   * The MCP client reads the first JSON value and ignores the rest (for example two merged argument
   * objects), so the guard must read the same email the server would get.
   */
  @Test
  void anythingAfterTheFirstJsonObjectIsIgnoredLikeTheClientDoes() {
    assertThat(guard.refusal("prepare_booking", prepare("x@y.com") + " {}", List.of())).isPresent();
    assertThat(guard.refusal("prepare_booking", prepare("x@y.com") + " {}", List.of("x@y.com")))
        .isEmpty();
  }

  @Test
  void argumentsThatAreNotJsonAreRefusedBecauseTheEmailCannotBeChecked() {
    var refusal = guard.refusal("prepare_booking", "not json", List.of("ada@example.com"));

    assertThat(refusal).isPresent();
    assertThat(refusal.get()).contains("\"code\":\"EMAIL_NOT_FROM_USER\"").contains("valid JSON");
    assertThat(guard.refusal("get_booking", "not json", List.of())).isEmpty();
  }
}
