package com.example.booking.flight;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Plain SQL only. The rules (cutoff, seats, status) are in FlightService. */
@Repository
public class FlightRepository {

  /** Shared with BookingRepository so the flight columns are mapped in one place. */
  public static final String FLIGHT_COLUMNS =
      """
      f.id AS flight_id, f.flight_number, f.origin, f.destination, f.departure_time,
      f.arrival_time, f.status AS flight_status, f.delay_minutes,
      oa.time_zone AS origin_zone, da.time_zone AS destination_zone
      """;

  public static final String FLIGHT_JOINS =
      """
      JOIN airport oa ON oa.code = f.origin
      JOIN airport da ON da.code = f.destination
      """;

  private static final String FLIGHT_SELECT =
      "SELECT " + FLIGHT_COLUMNS + " FROM flight f " + FLIGHT_JOINS;

  private static final String FARE_COLUMNS =
      "id, flight_id, fare_class, price_amount, currency, refundable, seats_available";

  private final JdbcClient jdbc;

  public FlightRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  public List<Airport> findAirports() {
    return jdbc.sql("SELECT code, time_zone FROM airport ORDER BY code")
        .query(
            (rs, rowNum) -> new Airport(rs.getString("code"), ZoneId.of(rs.getString("time_zone"))))
        .list();
  }

  /** Flights on a route whose departure falls on this date in the origin's local time. */
  public List<Flight> findFlights(String origin, String destination, LocalDate localDate) {
    return jdbc.sql(
            FLIGHT_SELECT
                + """
                WHERE f.origin = :origin AND f.destination = :destination
                  AND CAST(f.departure_time AT TIME ZONE oa.time_zone AS date) = :date
                ORDER BY f.departure_time
                """)
        .param("origin", origin)
        .param("destination", destination)
        .param("date", localDate)
        .query(FlightRepository::mapFlight)
        .list();
  }

  /** The seed has one departure per flight number per day; LIMIT 1 keeps optional() safe anyway. */
  public Optional<Flight> findFlight(String flightNumber, LocalDate localDate) {
    return jdbc.sql(
            FLIGHT_SELECT
                + """
                WHERE f.flight_number = :flightNumber
                  AND CAST(f.departure_time AT TIME ZONE oa.time_zone AS date) = :date
                ORDER BY f.departure_time
                LIMIT 1
                """)
        .param("flightNumber", flightNumber)
        .param("date", localDate)
        .query(FlightRepository::mapFlight)
        .optional();
  }

  public Optional<Flight> findFlightById(long id) {
    return jdbc.sql(FLIGHT_SELECT + " WHERE f.id = :id")
        .param("id", id)
        .query(FlightRepository::mapFlight)
        .optional();
  }

  public List<Fare> findFares(List<Long> flightIds) {
    return jdbc.sql("SELECT " + FARE_COLUMNS + " FROM fare WHERE flight_id IN (:ids)")
        .param("ids", flightIds)
        .query(FlightRepository::mapFare)
        .list();
  }

  public Optional<Fare> findFare(long flightId, FareClass fareClass) {
    return jdbc.sql(
            "SELECT "
                + FARE_COLUMNS
                + " FROM fare WHERE flight_id = :flightId AND fare_class = :fareClass")
        .param("flightId", flightId)
        .param("fareClass", fareClass.name())
        .query(FlightRepository::mapFare)
        .optional();
  }

  public Optional<Fare> findFareById(long id) {
    return jdbc.sql("SELECT " + FARE_COLUMNS + " FROM fare WHERE id = :id")
        .param("id", id)
        .query(FlightRepository::mapFare)
        .optional();
  }

  /**
   * The check and the decrement are one statement, so two buyers can never take the last seat: the
   * second UPDATE waits for the first and then matches no row.
   *
   * @return false when fewer than {@code count} seats are left
   */
  public boolean decrementSeats(long fareId, int count) {
    int rows =
        jdbc.sql(
                """
                UPDATE fare SET seats_available = seats_available - :count
                WHERE id = :id AND seats_available >= :count
                """)
            .param("count", count)
            .param("id", fareId)
            .update();
    return rows == 1;
  }

  public void incrementSeats(long fareId, int count) {
    jdbc.sql("UPDATE fare SET seats_available = seats_available + :count WHERE id = :id")
        .param("count", count)
        .param("id", fareId)
        .update();
  }

  public static Flight mapFlight(ResultSet rs, int rowNum) throws SQLException {
    return new Flight(
        rs.getLong("flight_id"),
        rs.getString("flight_number"),
        rs.getString("origin"),
        rs.getString("destination"),
        rs.getTimestamp("departure_time").toInstant(),
        rs.getTimestamp("arrival_time").toInstant(),
        rs.getString("flight_status"),
        rs.getInt("delay_minutes"),
        ZoneId.of(rs.getString("origin_zone")),
        ZoneId.of(rs.getString("destination_zone")));
  }

  private static Fare mapFare(ResultSet rs, int rowNum) throws SQLException {
    return new Fare(
        rs.getLong("id"),
        rs.getLong("flight_id"),
        FareClass.valueOf(rs.getString("fare_class")),
        rs.getBigDecimal("price_amount"),
        rs.getString("currency"),
        rs.getBoolean("refundable"),
        rs.getInt("seats_available"));
  }
}
