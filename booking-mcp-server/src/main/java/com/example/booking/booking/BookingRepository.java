package com.example.booking.booking;

import com.example.booking.flight.FareClass;
import com.example.booking.flight.FlightRepository;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Plain SQL only. Every lookup that takes a user's input also takes their email. */
@Repository
public class BookingRepository {

  private static final String BOOKING_SELECT =
      "SELECT b.id AS booking_id, b.reference, b.contact_email, b.passenger_count, b.total_amount,"
          + " b.currency, b.status, b.refund_amount, b.created_at, b.cancelled_at,"
          + " fa.id AS fare_id, fa.fare_class, fa.refundable, "
          + FlightRepository.FLIGHT_COLUMNS
          + " FROM booking b JOIN fare fa ON fa.id = b.fare_id"
          + " JOIN flight f ON f.id = fa.flight_id "
          + FlightRepository.FLIGHT_JOINS;

  private final JdbcClient jdbc;

  public BookingRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  /** One query for reference and email: a wrong reference and a wrong email look the same. */
  public Optional<BookingRow> findByReferenceAndEmail(String reference, String email) {
    return jdbc.sql(BOOKING_SELECT + " WHERE b.reference = :reference AND b.contact_email = :email")
        .param("reference", reference)
        .param("email", email)
        .query(BookingRepository::mapRow)
        .optional();
  }

  public Optional<BookingRow> findById(long id) {
    return jdbc.sql(BOOKING_SELECT + " WHERE b.id = :id")
        .param("id", id)
        .query(BookingRepository::mapRow)
        .optional();
  }

  public List<BookingRow> findByEmailAndLastName(String email, String lastName, int limit) {
    return jdbc.sql(
            BOOKING_SELECT
                + """
                 WHERE b.contact_email = :email
                   AND EXISTS (SELECT 1 FROM passenger p
                               WHERE p.booking_id = b.id AND lower(p.last_name) = lower(:lastName))
                 ORDER BY f.departure_time
                 LIMIT :limit
                """)
        .param("email", email)
        .param("lastName", lastName)
        .param("limit", limit)
        .query(BookingRepository::mapRow)
        .list();
  }

  public List<PassengerName> findPassengers(long bookingId) {
    return jdbc.sql(
            "SELECT first_name, last_name FROM passenger WHERE booking_id = :id ORDER BY position")
        .param("id", bookingId)
        .query((rs, rowNum) ->
            new PassengerName(rs.getString("first_name"), rs.getString("last_name")))
        .list();
  }

  /**
   * Inserts a CONFIRMED booking. ON CONFLICT instead of catching the unique violation, because a
   * violation would abort the whole transaction in Postgres and a retry would be impossible.
   *
   * @return the new id, or empty if the reference is already taken
   */
  public Optional<Long> insert(
      String reference,
      long fareId,
      String email,
      int passengerCount,
      BigDecimal total,
      String currency,
      Instant createdAt) {
    return jdbc.sql(
            """
            INSERT INTO booking (reference, fare_id, contact_email, passenger_count,
              total_amount, currency, status, created_at)
            VALUES (:reference, :fareId, :email, :count, :total, :currency, 'CONFIRMED', :createdAt)
            ON CONFLICT (reference) DO NOTHING
            RETURNING id
            """)
        .param("reference", reference)
        .param("fareId", fareId)
        .param("email", email)
        .param("count", passengerCount)
        .param("total", total)
        .param("currency", currency)
        .param("createdAt", Timestamp.from(createdAt))
        .query(Long.class)
        .optional();
  }

  public void insertPassengers(long bookingId, List<PassengerName> passengers) {
    int position = 1;
    for (PassengerName passenger : passengers) {
      jdbc.sql(
              """
              INSERT INTO passenger (booking_id, position, first_name, last_name)
              VALUES (:bookingId, :position, :firstName, :lastName)
              """)
          .param("bookingId", bookingId)
          .param("position", position++)
          .param("firstName", passenger.firstName())
          .param("lastName", passenger.lastName())
          .update();
    }
  }

  /**
   * Cancels only a CONFIRMED booking.
   *
   * @return false if it was already cancelled (by another call)
   */
  public boolean markCancelled(long bookingId, Instant cancelledAt, BigDecimal refund) {
    int rows =
        jdbc.sql(
                """
                UPDATE booking SET status = 'CANCELLED', cancelled_at = :cancelledAt,
                  refund_amount = :refund
                WHERE id = :id AND status = 'CONFIRMED'
                """)
            .param("cancelledAt", Timestamp.from(cancelledAt))
            .param("refund", refund)
            .param("id", bookingId)
            .update();
    return rows == 1;
  }

  private static BookingRow mapRow(ResultSet rs, int rowNum) throws SQLException {
    Timestamp cancelledAt = rs.getTimestamp("cancelled_at");
    return new BookingRow(
        rs.getLong("booking_id"),
        rs.getString("reference"),
        rs.getString("contact_email"),
        rs.getInt("passenger_count"),
        rs.getBigDecimal("total_amount"),
        rs.getString("currency"),
        rs.getString("status"),
        rs.getBigDecimal("refund_amount"),
        rs.getTimestamp("created_at").toInstant(),
        cancelledAt == null ? null : cancelledAt.toInstant(),
        rs.getLong("fare_id"),
        FareClass.valueOf(rs.getString("fare_class")),
        rs.getBoolean("refundable"),
        FlightRepository.mapFlight(rs, rowNum));
  }
}
