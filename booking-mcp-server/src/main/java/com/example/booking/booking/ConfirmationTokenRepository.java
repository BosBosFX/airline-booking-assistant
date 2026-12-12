package com.example.booking.booking;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class ConfirmationTokenRepository {

  private static final TypeReference<List<PassengerName>> PASSENGER_LIST = new TypeReference<>() {};

  private static final String COLUMNS =
      """
      token, action, fare_id, booking_id, contact_email, CAST(passengers AS text) AS passengers,
      passenger_count, quoted_amount, currency, created_at, expires_at, used_at
      """;

  private final JdbcClient jdbc;
  private final JsonMapper jsonMapper;

  public ConfirmationTokenRepository(JdbcClient jdbc, JsonMapper jsonMapper) {
    this.jdbc = jdbc;
    this.jsonMapper = jsonMapper;
  }

  public void insert(ConfirmationToken t) {
    String passengersJson =
        t.passengers() == null ? null : jsonMapper.writeValueAsString(t.passengers());
    jdbc.sql(
            """
            INSERT INTO confirmation_token (token, action, fare_id, booking_id, contact_email,
              passengers, passenger_count, quoted_amount, currency, created_at, expires_at)
            VALUES (:token, :action, :fareId, :bookingId, :email,
              CAST(:passengers AS jsonb), :count, :amount, :currency, :createdAt, :expiresAt)
            """)
        .param("token", t.token())
        .param("action", t.action().name())
        .param("fareId", t.fareId(), Types.BIGINT)
        .param("bookingId", t.bookingId(), Types.BIGINT)
        .param("email", t.contactEmail(), Types.VARCHAR)
        .param("passengers", passengersJson, Types.VARCHAR)
        .param("count", t.passengerCount(), Types.SMALLINT)
        .param("amount", t.quotedAmount())
        .param("currency", t.currency())
        .param("createdAt", Timestamp.from(t.createdAt()))
        .param("expiresAt", Timestamp.from(t.expiresAt()))
        .update();
  }

  /**
   * Reads the token and locks its row until the transaction ends. Two concurrent confirms with the
   * same token therefore run one after the other: the second one waits, then sees the token as used
   * and returns the booking the first one made.
   */
  public Optional<ConfirmationToken> findForUpdate(String token) {
    return jdbc.sql(
            "SELECT " + COLUMNS + " FROM confirmation_token WHERE token = :token FOR UPDATE")
        .param("token", token)
        .query(this::map)
        .optional();
  }

  /** Marks a CANCEL token as used. */
  public void markUsed(String token, Instant usedAt) {
    jdbc.sql("UPDATE confirmation_token SET used_at = :usedAt WHERE token = :token")
        .param("usedAt", Timestamp.from(usedAt))
        .param("token", token)
        .update();
  }

  /**
   * Marks a BOOK token as used and points it to its booking in one statement: the table requires a
   * used BOOK token to have a booking, which is what makes confirm idempotent.
   */
  public void markBooked(String token, long bookingId, Instant usedAt) {
    jdbc.sql(
            "UPDATE confirmation_token SET used_at = :usedAt, booking_id = :bookingId"
                + " WHERE token = :token")
        .param("usedAt", Timestamp.from(usedAt))
        .param("bookingId", bookingId)
        .param("token", token)
        .update();
  }

  private ConfirmationToken map(ResultSet rs, int rowNum) throws SQLException {
    String passengersJson = rs.getString("passengers");
    return new ConfirmationToken(
        rs.getString("token"),
        ConfirmationAction.valueOf(rs.getString("action")),
        rs.getObject("fare_id", Long.class),
        rs.getObject("booking_id", Long.class),
        rs.getString("contact_email"),
        passengersJson == null ? null : jsonMapper.readValue(passengersJson, PASSENGER_LIST),
        rs.getObject("passenger_count", Integer.class),
        rs.getBigDecimal("quoted_amount"),
        rs.getString("currency"),
        rs.getTimestamp("created_at").toInstant(),
        rs.getTimestamp("expires_at").toInstant(),
        instant(rs.getTimestamp("used_at")));
  }

  private static Instant instant(Timestamp timestamp) {
    return timestamp == null ? null : timestamp.toInstant();
  }
}
