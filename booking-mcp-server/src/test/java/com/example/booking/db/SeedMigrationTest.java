package com.example.booking.db;

import static org.assertj.core.api.Assertions.assertThat;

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
  void migrationsV1ToV3AreApplied() {
    var versions =
        jdbc.sql(
                "SELECT version FROM flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank")
            .query(String.class)
            .list();

    assertThat(versions).containsExactly("1", "2", "3");
  }

  @Test
  void seedHas9AirportsAnd32FlightsWith3FaresEach() {
    assertThat(count("airport")).isEqualTo(9);
    assertThat(count("flight")).isEqualTo(32);
    assertThat(count("fare")).isEqualTo(96);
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
  void flightsSpreadOverTheNext30DaysInAmsterdamLocalDates() {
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
  void au101TodayIsDelayedAndAu201TodayIsCancelled() {
    assertThat(statusOf("AU101")).isEqualTo("DELAYED");
    assertThat(statusOf("AU201")).isEqualTo("CANCELLED");
  }

  @Test
  void seedHasThreeSampleBookingsWithTheirPassengers() {
    assertThat(count("booking")).isEqualTo(3);
    assertThat(count("passenger")).isEqualTo(4);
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
