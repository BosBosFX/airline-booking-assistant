package com.example.booking.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.booking.support.PostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * The Flyway migrations really ran against Postgres and produced the data that docs/db-schema.md
 * promises.
 */
@SpringBootTest
class SeedMigrationTest extends PostgresIntegrationTest {

  @Test
  void migrationsV1ToV4AreApplied() {
    var versions =
        jdbc.sql(
                "SELECT version FROM flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank")
            .query(String.class)
            .list();

    assertThat(versions).containsExactly("1", "2", "3", "4");
  }

  @Test
  void seedHas13Airports651FlightsAndEachFlightHasThreeFares() {
    assertThat(count("airport")).isEqualTo(13);
    assertThat(count("flight")).isEqualTo(651);
    assertThat(count("fare")).isEqualTo(1953);
    var flightsWithoutThreeFares =
        jdbc.sql(
                """
                SELECT count(*) FROM (SELECT flight_id FROM fare GROUP BY flight_id
                                      HAVING count(*) <> 3) odd
                """)
            .query(Integer.class)
            .single();
    assertThat(flightsWithoutThreeFares).isZero();
  }

  @Test
  void flightsSpreadOverTheNext30DaysInTheirOriginsLocalDates() {
    var span =
        jdbc.sql(
                """
                SELECT min(CAST(f.departure_time AT TIME ZONE oa.time_zone AS date)) AS first_day,
                       max(CAST(f.departure_time AT TIME ZONE oa.time_zone AS date)) AS last_day
                FROM flight f JOIN airport oa ON oa.code = f.origin
                """)
            .query((rs, row) ->
                rs.getDate("last_day").toLocalDate().toEpochDay()
                    - rs.getDate("first_day").toLocalDate().toEpochDay())
            .single();

    assertThat(span).isEqualTo(30L);
  }

  @Test
  void ox101TodayIsDelayedAndOx111TodayIsCancelled() {
    assertThat(statusOf("OX101")).isEqualTo("DELAYED");
    assertThat(statusOf("OX111")).isEqualTo("CANCELLED");
  }

  @Test
  void everyFlightStartsOrEndsInDubaiAndNoRouteConnectsTwoSpokes() {
    var withoutHub =
        jdbc.sql("SELECT count(*) FROM flight WHERE 'DXB' NOT IN (origin, destination)")
            .query(Integer.class)
            .single();

    assertThat(withoutHub).isZero();
  }

  @Test
  void theSeedIsPricedInDirhamsOnly() {
    var currencies = jdbc.sql("SELECT DISTINCT currency FROM fare").query(String.class).list();

    assertThat(currencies).containsExactly("AED");
  }

  @Test
  void aFlightNumberOfTheOldCarrierIsRejectedByTheDatabase() {
    assertThatThrownBy(() ->
            jdbc.sql(
                    """
                    INSERT INTO flight (flight_number, origin, destination, departure_time,
                      arrival_time)
                    VALUES ('AU101', 'DXB', 'LHR', now(), now() + interval '1 hour')
                    """)
                .update())
        .hasMessageContaining("flight_flight_number_check");
  }

  @Test
  void aRouteThatFliesEveryOtherDayLeavesDubaiOnEvenDaysAndNewYorkOnOddDays() {
    assertThat(flightsOnDay("OX501", 2)).isEqualTo(1);
    assertThat(flightsOnDay("OX501", 1)).isZero();
    assertThat(flightsOnDay("OX502", 1)).isEqualTo(1);
    assertThat(flightsOnDay("OX502", 2)).isZero();
  }

  @Test
  void seedHasThreeSampleBookingsWithTheirPassengers() {
    assertThat(count("booking")).isEqualTo(3);
    assertThat(count("passenger")).isEqualTo(4);
  }

  /** Flights of this number that leave on the seed day plus the offset, in the origin's date. */
  private int flightsOnDay(String flightNumber, int dayOffset) {
    return jdbc.sql(
            """
            SELECT count(*) FROM flight f JOIN airport oa ON oa.code = f.origin
            WHERE f.flight_number = :number
              AND CAST(f.departure_time AT TIME ZONE oa.time_zone AS date) = :date
            """)
        .param("number", flightNumber)
        .param("date", seedDay.plusDays(dayOffset))
        .query(Integer.class)
        .single();
  }

  private int count(String table) {
    return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
  }

  /** The flight of this number that leaves on the seed day. */
  private String statusOf(String flightNumber) {
    return jdbc.sql(
            """
            SELECT f.status FROM flight f JOIN airport oa ON oa.code = f.origin
            WHERE f.flight_number = :number
              AND CAST(f.departure_time AT TIME ZONE oa.time_zone AS date) = :date
            """)
        .param("number", flightNumber)
        .param("date", seedDay)
        .query(String.class)
        .single();
  }
}
