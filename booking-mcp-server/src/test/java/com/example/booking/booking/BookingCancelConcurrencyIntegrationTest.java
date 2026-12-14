package com.example.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.flight.FareClass;
import com.example.booking.support.PostgresIntegrationTest;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Two confirming cancel calls on the same booking with two different tokens, really running at the
 * same time. Different tokens means the token row lock cannot serialise them: only the lock on the
 * booking row stops both from releasing the seats. Each repetition gets a freshly migrated database
 * (see PostgresIntegrationTest), so every run starts from the same seed and the race is run many
 * times, because one lucky ordering would prove nothing.
 */
@SpringBootTest
class BookingCancelConcurrencyIntegrationTest extends PostgresIntegrationTest {

  private static final int REPETITIONS = 25;

  // Seeded: OX111 day +3, ECONOMY_FLEX (refundable), 2 passengers, total 7100.00. 6 of 8 seats
  // left.
  private static final String REFERENCE = "R4T8WN";
  private static final String EMAIL = "john.roe@example.com";

  @Autowired BookingService bookingService;

  @RepeatedTest(REPETITIONS)
  void twoCancelsWithDifferentTokensCancelOnceAndReleaseTheSeatsOnce() throws Exception {
    String firstToken = bookingService.cancelBooking(REFERENCE, EMAIL, null).confirmationToken();
    String secondToken = bookingService.cancelBooking(REFERENCE, EMAIL, null).confirmationToken();
    assertThat(firstToken).isNotEqualTo(secondToken);

    List<CancelResult> results =
        runTogether(
            () -> bookingService.cancelBooking(REFERENCE, EMAIL, firstToken),
            () -> bookingService.cancelBooking(REFERENCE, EMAIL, secondToken));

    // Both callers are told the booking is cancelled, with the same refund.
    assertThat(results)
        .allSatisfy(result -> {
          assertThat(result.stage()).isEqualTo(CancelStage.CANCELLED);
          assertThat(result.refundAmount().amount()).isEqualByComparingTo("7100.00");
        });
    // The booking was cancelled once, the refund recorded once, and the seats given back once.
    assertThat(
            jdbc.sql("SELECT count(*) FROM booking WHERE status = 'CANCELLED'")
                .query(Integer.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql("SELECT refund_amount FROM booking WHERE reference = :reference")
                .param("reference", REFERENCE)
                .query(BigDecimal.class)
                .single())
        .isEqualByComparingTo("7100.00");
    assertThat(seatsAvailable("OX111", 3, FareClass.ECONOMY_FLEX)).isEqualTo(8);
    // Neither token is left usable: one did the cancel, the other found it done and was spent.
    assertThat(
            jdbc.sql("SELECT count(*) FROM confirmation_token WHERE used_at IS NULL")
                .query(Integer.class)
                .single())
        .isZero();
  }

  @RepeatedTest(REPETITIONS)
  void twoCancelsWithTheSameTokenCancelOnceAndBothGetTheSameResult() throws Exception {
    String token = bookingService.cancelBooking(REFERENCE, EMAIL, null).confirmationToken();

    List<CancelResult> results =
        runTogether(
            () -> bookingService.cancelBooking(REFERENCE, EMAIL, token),
            () -> bookingService.cancelBooking(REFERENCE, EMAIL, token));

    assertThat(results.get(0)).isEqualTo(results.get(1));
    assertThat(results.get(0).stage()).isEqualTo(CancelStage.CANCELLED);
    assertThat(seatsAvailable("OX111", 3, FareClass.ECONOMY_FLEX)).isEqualTo(8);
  }

  /**
   * Runs both calls on their own threads and releases them from one barrier, so they hit the
   * database at the same moment. No sleeps: the timeouts only stop a hung test. Any exception,
   * including a database error, fails the test, because both callers must succeed.
   */
  private static <T> List<T> runTogether(Callable<T> first, Callable<T> second) throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      CyclicBarrier start = new CyclicBarrier(2);
      List<Future<T>> futures = new ArrayList<>();
      for (Callable<T> call : List.of(first, second)) {
        futures.add(
            pool.submit(() -> {
              start.await(10, TimeUnit.SECONDS);
              return call.call();
            }));
      }
      List<T> results = new ArrayList<>();
      for (Future<T> future : futures) {
        try {
          results.add(future.get(30, TimeUnit.SECONDS));
        } catch (ExecutionException e) {
          throw new AssertionError("A concurrent cancel failed unexpectedly", e.getCause());
        }
      }
      return results;
    } finally {
      pool.shutdownNow();
    }
  }
}
