package com.example.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.error.BookingException;
import com.example.booking.error.ErrorCode;
import com.example.booking.flight.FareClass;
import com.example.booking.support.PostgresIntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Two confirms really running at the same time on two database connections. The latches release
 * both threads together; the row lock on the token and the conditional seat UPDATE decide the
 * outcome, which is what these tests pin.
 */
@SpringBootTest
class BookingConcurrencyIntegrationTest extends PostgresIntegrationTest {

  private static final String EMAIL = "new.customer@example.com";

  @Autowired BookingService bookingService;

  @Test
  void twoConfirmsOfTheSameTokenCreateOneBookingAndBothGetItsReference() throws Exception {
    PreparedBooking prepared = prepare(day(1), FareClass.ECONOMY_SAVER, "Ada", "Lovelace");

    List<Outcome> outcomes =
        runTogether(
            () -> bookingService.confirmBooking(prepared.confirmationToken()),
            () -> bookingService.confirmBooking(prepared.confirmationToken()));

    assertThat(outcomes).allSatisfy(o -> assertThat(o.error()).isNull());
    assertThat(outcomes.get(0).booking().reference())
        .isEqualTo(outcomes.get(1).booking().reference());
    assertThat(countBookings()).isEqualTo(4); // 3 seeded + 1 new
    assertThat(seatsAvailable("AU101", 1, FareClass.ECONOMY_SAVER)).isEqualTo(5);
  }

  @Test
  void twoDifferentTokensRacingForTheLastSeatSellItOnce() throws Exception {
    // AU101 day +3 Business has exactly one seat left.
    PreparedBooking forAda = prepare(day(3), FareClass.BUSINESS, "Ada", "Lovelace");
    PreparedBooking forBob = prepare(day(3), FareClass.BUSINESS, "Bob", "Lee");

    List<Outcome> outcomes =
        runTogether(
            () -> bookingService.confirmBooking(forAda.confirmationToken()),
            () -> bookingService.confirmBooking(forBob.confirmationToken()));

    List<Outcome> sold = outcomes.stream().filter(o -> o.booking() != null).toList();
    List<Outcome> refused = outcomes.stream().filter(o -> o.error() != null).toList();
    assertThat(sold).hasSize(1);
    assertThat(refused).hasSize(1);
    assertThat(refused.get(0).error().code()).isEqualTo(ErrorCode.NOT_ENOUGH_SEATS);
    assertThat(seatsAvailable("AU101", 3, FareClass.BUSINESS)).isZero();
    assertThat(countBookings()).isEqualTo(4);
    assertThat(unusedTokens()).isEqualTo(1); // the loser's token was rolled back to unused
  }

  private PreparedBooking prepare(String date, FareClass fareClass, String first, String last) {
    return bookingService.prepareBooking(
        "AU101", date, fareClass, List.of(new PassengerName(first, last)), EMAIL);
  }

  private int unusedTokens() {
    return jdbc.sql("SELECT count(*) FROM confirmation_token WHERE used_at IS NULL")
        .query(Integer.class)
        .single();
  }

  /** What one thread got: a booking or the rule it broke. */
  private record Outcome(BookingView booking, BookingException error) {}

  /**
   * Starts both calls on their own threads, waits until both are ready, then releases them with one
   * latch. No sleeps: the timeouts only stop a hung test.
   */
  private static List<Outcome> runTogether(
      Callable<BookingView> first, Callable<BookingView> second) throws Exception {
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      CountDownLatch ready = new CountDownLatch(2);
      CountDownLatch go = new CountDownLatch(1);
      List<Future<Outcome>> futures = new ArrayList<>();
      for (Callable<BookingView> call : List.of(first, second)) {
        futures.add(
            pool.submit(() -> {
              ready.countDown();
              go.await();
              try {
                return new Outcome(call.call(), null);
              } catch (BookingException e) {
                return new Outcome(null, e);
              }
            }));
      }
      assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
      go.countDown();
      List<Outcome> outcomes = new ArrayList<>();
      for (Future<Outcome> future : futures) {
        try {
          outcomes.add(future.get(30, TimeUnit.SECONDS));
        } catch (ExecutionException e) {
          throw new AssertionError("A confirm failed unexpectedly", e.getCause());
        }
      }
      return outcomes;
    } finally {
      pool.shutdownNow();
    }
  }
}
