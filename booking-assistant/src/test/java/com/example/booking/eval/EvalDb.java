package com.example.booking.eval;

import java.time.Instant;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Arranges and cleans the booking schema around the conversation scenarios. The database is shared
 * by all runs and the demo data is small (a fare class has 4 to 8 seats), so a run must leave it as
 * it found it, or the third booking of the day would fail for a reason that has nothing to do with
 * the assistant.
 */
final class EvalDb {

  private final JdbcClient db;

  EvalDb(JdbcClient superuser) {
    this.db = superuser;
  }

  /** Puts a seeded booking back to CONFIRMED with its seats taken, as the seed created it. */
  void restoreSeededBooking(String reference) {
    db.sql(
            "DELETE FROM booking.confirmation_token WHERE action = 'CANCEL' AND booking_id ="
                + " (SELECT id FROM booking.booking WHERE reference = :r)")
        .param("r", reference)
        .update();
    db.sql(
            "UPDATE booking.booking SET status = 'CONFIRMED', refund_amount = NULL, cancelled_at ="
                + " NULL WHERE reference = :r")
        .param("r", reference)
        .update();
    recountSeats("SELECT fare_id FROM booking.booking WHERE reference = :r", reference);
  }

  /**
   * Removes what a run created and gives its seats back: everything of its own email, and also
   * everything created since the run started (runs are sequential), because a model can book with
   * an email the user never typed. Seeded bookings are older, so they are untouched here; {@link
   * #restoreSeededBooking} puts those back.
   */
  void cleanUp(String email, Instant startedAt) {
    removeTickets(email, startedAt);
    String bookings =
        "SELECT id FROM booking.booking WHERE contact_email = :e OR created_at >="
            + " :t::timestamptz";
    db.sql(
            "DELETE FROM booking.confirmation_token WHERE contact_email = :e OR created_at >="
                + " :t::timestamptz OR booking_id IN ("
                + bookings
                + ")")
        .param("e", email)
        .param("t", startedAt.toString())
        .update();
    List<Long> fares =
        db.sql(
                "SELECT DISTINCT fare_id FROM booking.booking WHERE contact_email = :e OR"
                    + " created_at >= :t::timestamptz")
            .param("e", email)
            .param("t", startedAt.toString())
            .query(Long.class)
            .list();
    db.sql(
            "DELETE FROM booking.booking WHERE contact_email = :e OR created_at >="
                + " :t::timestamptz")
        .param("e", email)
        .param("t", startedAt.toString())
        .update();
    for (Long fare : fares) {
      db.sql(
              "UPDATE booking.fare f SET seats_available = f.seats_total - COALESCE((SELECT"
                  + " sum(b.passenger_count) FROM booking.booking b WHERE b.fare_id = f.id AND"
                  + " b.status = 'CONFIRMED'), 0) WHERE f.id = :f")
          .param("f", fare)
          .update();
    }
  }

  /**
   * Removes the support tickets of a run and their outbox events (same rule as the bookings: its
   * own email, or anything created since it started). The events go first, they point at the ticket
   * by its reference.
   */
  private void removeTickets(String email, Instant startedAt) {
    String tickets =
        "SELECT reference FROM booking.support_ticket WHERE contact_email = :e OR created_at >="
            + " :t::timestamptz";
    db.sql("DELETE FROM booking.outbox_event WHERE aggregate_id IN (" + tickets + ")")
        .param("e", email)
        .param("t", startedAt.toString())
        .update();
    db.sql(
            "DELETE FROM booking.support_ticket WHERE contact_email = :e OR created_at >="
                + " :t::timestamptz")
        .param("e", email)
        .param("t", startedAt.toString())
        .update();
  }

  /** The newest booking reference of an email (the one a run has just made), or empty. */
  String latestReference(String email) {
    return db.sql(
            "SELECT reference FROM booking.booking WHERE contact_email = :e"
                + " ORDER BY created_at DESC LIMIT 1")
        .param("e", email)
        .query(String.class)
        .optional()
        .orElse("(no booking)");
  }

  /** Every token created since the run started: none of them may ever appear in a reply. */
  List<String> tokensSince(String startedAt) {
    return db.sql(
            "SELECT token FROM booking.confirmation_token WHERE created_at >= :t::timestamptz")
        .param("t", startedAt)
        .query(String.class)
        .list();
  }

  /** The single value of a check query, as text. */
  String single(String query) {
    List<String> rows = db.sql(query).query((rs, n) -> rs.getString(1)).list();
    // A NULL column (a refund that was never recorded) is a value worth reporting, not a crash.
    return rows.isEmpty() || rows.get(0) == null ? "null" : rows.get(0);
  }

  private void recountSeats(String fareQuery, String reference) {
    db.sql(
            "UPDATE booking.fare f SET seats_available = f.seats_total - COALESCE((SELECT"
                + " sum(b.passenger_count) FROM booking.booking b WHERE b.fare_id = f.id AND"
                + " b.status = 'CONFIRMED'), 0) WHERE f.id = ("
                + fareQuery
                + ")")
        .param("r", reference)
        .update();
  }
}
