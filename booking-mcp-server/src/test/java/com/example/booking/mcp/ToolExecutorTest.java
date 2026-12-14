package com.example.booking.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.error.BookingException;
import com.example.booking.error.ErrorCode;
import com.example.booking.flight.Money;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationHandler;
import io.micrometer.observation.tck.TestObservationRegistry;
import io.micrometer.observation.tck.TestObservationRegistryAssert;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ToolExecutorTest {

  private final TestObservationRegistry observations = TestObservationRegistry.create();
  private final ToolExecutor executor =
      new ToolExecutor(JsonMapper.builder().build(), observations);

  private record Sample(Money price, OffsetDateTime local, Instant utc, String nothing) {}

  private static String text(CallToolResult result) {
    return ((TextContent) result.content().get(0)).text();
  }

  @Test
  void successIsOneTextContentWithTheResultAsJson() {
    Sample sample =
        new Sample(
            new Money(new BigDecimal("2150.00"), "AED"),
            OffsetDateTime.parse("2026-12-20T08:30:00+01:00"),
            Instant.parse("2026-12-12T09:00:00Z"),
            null);

    CallToolResult result = executor.run("get_booking", () -> sample);

    assertThat(result.isError()).isFalse();
    assertThat(result.content()).hasSize(1);
    assertThat(text(result))
        .isEqualTo(
            "{\"price\":{\"amount\":2150.00,\"currency\":\"AED\"},"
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

  @Test
  void aSuccessfulCallRecordsOneObservationWithTheToolAndOutcomeOk() {
    executor.run("search_flights", () -> "result");

    TestObservationRegistryAssert.assertThat(observations)
        .hasSingleObservationThat()
        .hasNameEqualTo("mcp.tool.calls")
        .hasContextualNameEqualTo("tool search_flights")
        .hasLowCardinalityKeyValue("tool", "search_flights")
        .hasLowCardinalityKeyValue("outcome", "ok")
        .doesNotHaveError()
        .hasBeenStopped();
  }

  @Test
  void aBrokenRuleIsRecordedWithItsErrorCodeAsTheOutcome() {
    executor.run(
        "confirm_booking",
        () -> {
          throw new BookingException(ErrorCode.TOKEN_EXPIRED, "The token has expired.");
        });

    TestObservationRegistryAssert.assertThat(observations)
        .hasSingleObservationThat()
        .hasLowCardinalityKeyValue("tool", "confirm_booking")
        .hasLowCardinalityKeyValue("outcome", "TOKEN_EXPIRED")
        .doesNotHaveError();
  }

  @Test
  void anUnexpectedFailureIsRecordedAsInternalErrorWithoutTheExceptionOrItsMessage() {
    executor.run(
        "get_booking",
        () -> {
          throw new IllegalStateException("jane.doe@example.com is not valid");
        });

    TestObservationRegistryAssert.assertThat(observations)
        .hasSingleObservationThat()
        .hasLowCardinalityKeyValue("outcome", "INTERNAL_ERROR")
        // An exception message could carry data, so the exception is never attached.
        .doesNotHaveError()
        .hasBeenStopped();
  }

  @Test
  void theObservationRecordsNoKeysBeyondToolAndOutcome() {
    AtomicReference<Observation.Context> stopped = new AtomicReference<>();
    observations
        .observationConfig()
        .observationHandler(
            new ObservationHandler<>() {
              @Override
              public boolean supportsContext(Observation.Context context) {
                return true;
              }

              @Override
              public void onStop(Observation.Context context) {
                stopped.set(context);
              }
            });

    executor.run("get_booking", () -> "result");

    Observation.Context context = stopped.get();
    assertThat(context.getLowCardinalityKeyValues()).hasSize(2);
    assertThat(context.getHighCardinalityKeyValues()).isEmpty();
  }

  @Test
  void theActionRunsInsideTheObservationScopeSoItsSqlSpansHaveAParent() {
    AtomicReference<Observation> current = new AtomicReference<>();

    executor.run(
        "search_flights",
        () -> {
          current.set(observations.getCurrentObservation());
          return "result";
        });

    assertThat(current.get()).isNotNull();
  }
}
