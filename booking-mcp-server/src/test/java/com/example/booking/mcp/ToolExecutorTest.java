package com.example.booking.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.error.BookingException;
import com.example.booking.error.ErrorCode;
import com.example.booking.flight.Money;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ToolExecutorTest {

  private final ToolExecutor executor = new ToolExecutor(JsonMapper.builder().build());

  private record Sample(Money price, OffsetDateTime local, Instant utc, String nothing) {}

  private static String text(CallToolResult result) {
    return ((TextContent) result.content().get(0)).text();
  }

  @Test
  void successIsOneTextContentWithTheResultAsJson() {
    Sample sample =
        new Sample(
            new Money(new BigDecimal("89.00"), "EUR"),
            OffsetDateTime.parse("2026-12-20T08:30:00+01:00"),
            Instant.parse("2026-12-12T09:00:00Z"),
            null);

    CallToolResult result = executor.run("get_booking", () -> sample);

    assertThat(result.isError()).isFalse();
    assertThat(result.content()).hasSize(1);
    assertThat(text(result))
        .isEqualTo(
            "{\"price\":{\"amount\":89.00,\"currency\":\"EUR\"},"
                + "\"local\":\"2026-12-20T08:30:00+01:00\","
                + "\"utc\":\"2026-12-12T09:00:00Z\",\"nothing\":null}");
  }

  @Test
  void aBrokenRuleBecomesAnErrorResultWithCodeAndMessage() {
    CallToolResult result =
        executor.run(
            "confirm_booking",
            () -> {
              throw new BookingException(ErrorCode.TOKEN_EXPIRED, "The token has expired.");
            });

    assertThat(result.isError()).isTrue();
    assertThat(text(result))
        .isEqualTo(
            "{\"error\":{\"code\":\"TOKEN_EXPIRED\",\"message\":\"The token has expired.\"}}");
  }

  @Test
  void anUnexpectedFailureGivesAGenericMessageWithoutLeakingDetails() {
    CallToolResult result =
        executor.run(
            "get_booking",
            () -> {
              throw new IllegalStateException("password=secret relation booking missing");
            });

    assertThat(result.isError()).isTrue();
    assertThat(text(result)).contains("INTERNAL_ERROR").doesNotContain("secret", "relation");
  }
}
