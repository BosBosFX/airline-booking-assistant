package com.example.booking.support;

import com.example.booking.flight.FareClass;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Base for tests that need the real database. One pgvector/Postgres 18 container is started once
 * per JVM and shared by every subclass (Ryuk removes it at the end), so the suite pays the start-up
 * cost once. The container's default superuser is used and Flyway runs every migration for real.
 *
 * <p>Subclasses add their own {@code @SpringBootTest}. Before each test the schema is dropped and
 * migrated again, so every test starts from the seed data and tests cannot affect each other. The
 * clock is set to 00:00 UTC on the day the seed was created: OX101 "today" is 04:00 in Dubai and
 * leaves at 14:30, well before the booking cutoff; every Dubai departure is at 07:30 or later.
 */
@ActiveProfiles("test")
@Import(TestClockConfig.class)
public abstract class PostgresIntegrationTest {

  @ServiceConnection
  static final PostgreSQLContainer POSTGRES =
      new PostgreSQLContainer(
          DockerImageName.parse("pgvector/pgvector:pg18").asCompatibleSubstituteFor("postgres"));

  static {
    POSTGRES.start();
  }

  @Autowired protected JdbcClient jdbc;
  @Autowired protected MutableClock clock;
  @Autowired private Flyway flyway;

  /** The seed's "today" in Dubai, where OX101 leaves from. Seed offsets count from here. */
  protected LocalDate seedDay;

  @BeforeEach
  void resetDatabaseAndClock() {
    flyway.clean();
    flyway.migrate();
    seedDay =
        jdbc.sql(
                """
                SELECT CAST(f.departure_time AT TIME ZONE 'Asia/Dubai' AS date)
                FROM flight f WHERE f.flight_number = 'OX101' AND f.status = 'DELAYED'
                """)
            .query(LocalDate.class)
            .single();
    clock.set(seedDay.atStartOfDay().toInstant(ZoneOffset.UTC));
  }

  /** The seed day plus an offset, as the yyyy-MM-dd string the tools take. */
  protected String day(int offset) {
    return seedDay.plusDays(offset).toString();
  }

  protected void moveClockTo(Instant instant) {
    clock.set(instant);
  }

  protected void moveClockForward(Duration duration) {
    clock.advance(duration);
  }

  /** The departure instant of a seeded flight, found by its origin-local date. */
  protected Instant departureOf(String flightNumber, int dayOffset) {
    return jdbc.sql(
            """
            SELECT f.departure_time FROM flight f JOIN airport oa ON oa.code = f.origin
            WHERE f.flight_number = :number
              AND CAST(f.departure_time AT TIME ZONE oa.time_zone AS date) = :date
            """)
        .param("number", flightNumber)
        .param("date", seedDay.plusDays(dayOffset))
        .query((rs, row) -> rs.getTimestamp("departure_time").toInstant())
        .single();
  }

  protected int seatsAvailable(String flightNumber, int dayOffset, FareClass fareClass) {
    return jdbc.sql(
            """
            SELECT fa.seats_available FROM fare fa
            JOIN flight f ON f.id = fa.flight_id JOIN airport oa ON oa.code = f.origin
            WHERE f.flight_number = :number
              AND CAST(f.departure_time AT TIME ZONE oa.time_zone AS date) = :date
              AND fa.fare_class = :fareClass
            """)
        .param("number", flightNumber)
        .param("date", seedDay.plusDays(dayOffset))
        .param("fareClass", fareClass.name())
        .query(Integer.class)
        .single();
  }

  protected int countBookings() {
    return jdbc.sql("SELECT count(*) FROM booking").query(Integer.class).single();
  }
}
