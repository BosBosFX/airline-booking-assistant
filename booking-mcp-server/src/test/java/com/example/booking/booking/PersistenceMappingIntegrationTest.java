package com.example.booking.booking;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.booking.flight.Fare;
import com.example.booking.flight.FareClass;
import com.example.booking.support.PostgresIntegrationTest;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Entity mappings against the real Flyway schema. Hibernate runs with ddl-auto=none, so a wrong
 * column type or name shows up here and nowhere else. Every read happens in a new transaction, so
 * it comes from the database and not from the persistence context. The flight-side mappings are in
 * the flight package's FlightMappingIntegrationTest, because its repositories are package-private.
 */
@SpringBootTest
class PersistenceMappingIntegrationTest extends PostgresIntegrationTest {

  private static final String EMAIL = "mapping.test@example.com";

  @Autowired BookingRepository bookings;
  @Autowired ConfirmationTokenRepository tokens;
  @Autowired TransactionTemplate transaction;
  @Autowired EntityManager entityManager;

  @Test
  void passengersAreNumberedFromOneInTheOrderGivenAndComeBackInThatOrder() {
    long id =
        saveBooking(
            "ABC234",
            Instant.parse("2026-12-12T10:15:30Z"),
            List.of(
                new PassengerName("Zoe", "Zed"),
                new PassengerName("Adam", "Able"),
                new PassengerName("Mia", "Mid")));

    List<String> reloaded =
        transaction.execute(status ->
            bookings.findById(id).orElseThrow().getPassengers().stream()
                .map(p -> p.getPosition() + ":" + p.getFirstName() + " " + p.getLastName())
                .toList());

    // Alphabetical order would put Adam first: the order is the position, not the name or the id.
    assertThat(reloaded).containsExactly("1:Zoe Zed", "2:Adam Able", "3:Mia Mid");
    assertThat(
            jdbc.sql("SELECT position FROM passenger WHERE booking_id = :id ORDER BY id")
                .param("id", id)
                .query(Integer.class)
                .list())
        .containsExactly(1, 2, 3);
  }

  @Test
  void passengersAreReadInPositionOrderEvenWhenTheyWereInsertedInAnotherOrder() {
    long id = bookingIdOf("K7Q2ZP"); // seeded with passenger position 1 only
    insertPassenger(id, 3, "Third", "Person");
    insertPassenger(id, 2, "Second", "Person");

    List<Integer> positions =
        transaction.execute(status ->
            bookings.findById(id).orElseThrow().getPassengers().stream()
                .map(Passenger::getPosition)
                .toList());

    assertThat(positions).containsExactly(1, 2, 3);
  }

  @Test
  void fixedLengthColumnsComeBackExactlyAsStoredWithoutPadding() {
    saveBooking(
        "ABC234", Instant.parse("2026-12-12T10:15:30Z"), List.of(new PassengerName("Ada", "Lee")));

    var found =
        transaction.execute(status ->
            bookings
                .findByReferenceAndContactEmail("ABC234", EMAIL)
                .map(b -> List.of(b.getReference(), b.getCurrency()))
                .orElseThrow());

    assertThat(found).containsExactly("ABC234", "AED");
    assertThat(bookings.existsByReference("ABC234")).isTrue();
    assertThat(bookings.existsByReference("ABC235")).isFalse();
  }

  @Test
  void instantsRoundTripExactlyThroughTimestamptzToTheMicrosecond() {
    // Postgres keeps microseconds, so this is the finest value that can survive.
    Instant created = Instant.parse("2026-12-12T23:59:59.123456Z");
    Instant cancelled = Instant.parse("2026-12-13T00:00:00.000001Z");
    long id = saveBooking("ABC234", created, List.of(new PassengerName("Ada", "Lee")));
    transaction.executeWithoutResult(
        status -> bookings.findById(id).orElseThrow().cancel(cancelled, new BigDecimal("12.50")));

    var reloaded = transaction.execute(status -> bookings.findById(id).orElseThrow());

    assertThat(reloaded.getCreatedAt()).isEqualTo(created);
    assertThat(reloaded.getCancelledAt()).isEqualTo(cancelled);
    // Read back in SQL as microseconds since the epoch, so the JVM's own time zone cannot hide a
    // shift in either direction.
    assertThat(
            jdbc.sql(
                    "SELECT (extract(epoch FROM created_at) * 1000000)::bigint FROM booking"
                        + " WHERE id = :id")
                .param("id", id)
                .query(Long.class)
                .single())
        .isEqualTo(created.getEpochSecond() * 1_000_000 + created.getNano() / 1_000);
  }

  @Test
  void smallintColumnsAndMoneyColumnsRoundTrip() {
    List<PassengerName> six =
        List.of(
            new PassengerName("A", "One"),
            new PassengerName("B", "Two"),
            new PassengerName("C", "Three"),
            new PassengerName("D", "Four"),
            new PassengerName("E", "Five"),
            new PassengerName("F", "Six"));
    long id = saveBooking("ABC234", Instant.parse("2026-12-12T10:15:30Z"), six);
    transaction.executeWithoutResult(status ->
        bookings
            .findById(id)
            .orElseThrow()
            .cancel(Instant.parse("2026-12-13T10:00:00Z"), new BigDecimal("477.00")));

    var reloaded = transaction.execute(status -> bookings.findById(id).orElseThrow());

    assertThat(reloaded.getPassengerCount()).isEqualTo(6);
    assertThat(reloaded.getTotalAmount()).isEqualByComparingTo("2150.00");
    assertThat(reloaded.getRefundAmount()).isEqualByComparingTo("477.00");
    assertThat(reloaded.getStatus()).isEqualTo("CANCELLED");
    // The assertions above only mean something if the columns really are smallint.
    assertThat(columnType("booking", "passenger_count")).isEqualTo("smallint");
    assertThat(columnType("passenger", "position")).isEqualTo("smallint");
    assertThat(columnType("confirmation_token", "passenger_count")).isEqualTo("smallint");
  }

  @Test
  void aBookTokenKeepsItsPassengersAsJsonbAndReadsThemBack() {
    String token = "book-token-for-the-mapping-test-0001";
    List<PassengerName> passengers =
        List.of(new PassengerName("Zoë", "O'Brien-Müller"), new PassengerName("Ada", "Lovelace"));
    long fareId = fareId("OX101", 1, FareClass.ECONOMY_SAVER);
    Instant created = Instant.parse("2026-12-12T10:00:00.5Z");
    Instant expires = Instant.parse("2026-12-12T10:10:00.5Z");
    tokens.save(
        ConfirmationToken.forBooking(
            token, fareId, EMAIL, passengers, new BigDecimal("4300.00"), "AED", created, expires));

    ConfirmationToken reloaded =
        transaction.execute(status -> tokens.findById(token).orElseThrow());

    assertThat(reloaded.getAction()).isEqualTo(ConfirmationAction.BOOK);
    assertThat(reloaded.getPassengers()).containsExactlyElementsOf(passengers);
    assertThat(reloaded.getPassengerCount()).isEqualTo(2);
    assertThat(reloaded.getFareId()).isEqualTo(fareId);
    assertThat(reloaded.getContactEmail()).isEqualTo(EMAIL);
    assertThat(reloaded.getQuotedAmount()).isEqualByComparingTo("4300.00");
    assertThat(reloaded.getCreatedAt()).isEqualTo(created);
    assertThat(reloaded.getExpiresAt()).isEqualTo(expires);
    assertThat(reloaded.getBookingId()).isNull();
    assertThat(reloaded.getUsedAt()).isNull();
    // Stored as a real jsonb array, not as a string holding JSON.
    assertThat(
            jdbc.sql("SELECT pg_typeof(passengers)::text FROM confirmation_token WHERE token = :t")
                .param("t", token)
                .query(String.class)
                .single())
        .isEqualTo("jsonb");
    assertThat(
            jdbc.sql(
                    "SELECT jsonb_array_length(passengers) FROM confirmation_token"
                        + " WHERE token = :t")
                .param("t", token)
                .query(Integer.class)
                .single())
        .isEqualTo(2);
    assertThat(
            jdbc.sql(
                    "SELECT passengers -> 0 ->> 'lastName' FROM confirmation_token"
                        + " WHERE token = :t")
                .param("t", token)
                .query(String.class)
                .single())
        .isEqualTo("O'Brien-Müller");
  }

  @Test
  void aCancelTokenStoresSqlNullsForTheBookOnlyColumns() {
    String token = "cancel-token-for-the-mapping-test-01";
    long bookingId = bookingIdOf("K7Q2ZP");
    tokens.save(
        ConfirmationToken.forCancellation(
            token,
            bookingId,
            new BigDecimal("0.00"),
            "AED",
            Instant.parse("2026-12-12T10:00:00Z"),
            Instant.parse("2026-12-12T10:10:00Z")));

    ConfirmationToken reloaded =
        transaction.execute(status -> tokens.findById(token).orElseThrow());

    assertThat(reloaded.getAction()).isEqualTo(ConfirmationAction.CANCEL);
    assertThat(reloaded.getBookingId()).isEqualTo(bookingId);
    assertThat(reloaded.getPassengers()).isNull();
    assertThat(reloaded.getFareId()).isNull();
    assertThat(reloaded.getPassengerCount()).isNull();
    assertThat(reloaded.getContactEmail()).isNull();
    // A JSON null would be stored as the jsonb value 'null'; it must be a SQL NULL.
    assertThat(
            jdbc.sql(
                    """
                    SELECT count(*) FROM confirmation_token
                    WHERE token = :t AND passengers IS NULL AND fare_id IS NULL
                      AND passenger_count IS NULL AND contact_email IS NULL
                    """)
                .param("t", token)
                .query(Integer.class)
                .single())
        .isEqualTo(1);
  }

  @Test
  void markingATokenUsedIsWrittenOnCommitThroughTheLockedRead() {
    String token = "book-token-for-the-mapping-test-0002";
    long bookingId = bookingIdOf("K7Q2ZP");
    tokens.save(
        ConfirmationToken.forBooking(
            token,
            fareId("OX101", 1, FareClass.ECONOMY_SAVER),
            EMAIL,
            List.of(new PassengerName("Ada", "Lee")),
            new BigDecimal("2150.00"),
            "AED",
            Instant.parse("2026-12-12T10:00:00Z"),
            Instant.parse("2026-12-12T10:10:00Z")));
    Instant usedAt = Instant.parse("2026-12-12T10:05:00.25Z");

    transaction.executeWithoutResult(
        status -> tokens.findForUpdateByToken(token).orElseThrow().markBooked(bookingId, usedAt));

    ConfirmationToken reloaded =
        transaction.execute(status -> tokens.findById(token).orElseThrow());
    assertThat(reloaded.getUsedAt()).isEqualTo(usedAt);
    assertThat(reloaded.getBookingId()).isEqualTo(bookingId);
  }

  private long saveBooking(String reference, Instant createdAt, List<PassengerName> names) {
    long fareId = fareId("OX101", 1, FareClass.ECONOMY_SAVER);
    return transaction.execute(status -> {
      Fare fare = entityManager.getReference(Fare.class, fareId);
      return bookings
          .save(
              new Booking(
                  reference, fare, EMAIL, new BigDecimal("2150.00"), "AED", createdAt, names))
          .getId();
    });
  }

  private long fareId(String flightNumber, int dayOffset, FareClass fareClass) {
    return jdbc.sql(
            """
            SELECT fa.id FROM fare fa
            JOIN flight f ON f.id = fa.flight_id JOIN airport oa ON oa.code = f.origin
            WHERE f.flight_number = :number
              AND CAST(f.departure_time AT TIME ZONE oa.time_zone AS date) = :date
              AND fa.fare_class = :fareClass
            """)
        .param("number", flightNumber)
        .param("date", seedDay.plusDays(dayOffset))
        .param("fareClass", fareClass.name())
        .query(Long.class)
        .single();
  }

  private long bookingIdOf(String reference) {
    return jdbc.sql("SELECT id FROM booking WHERE reference = :reference")
        .param("reference", reference)
        .query(Long.class)
        .single();
  }

  private void insertPassenger(long bookingId, int position, String first, String last) {
    jdbc.sql(
            "INSERT INTO passenger (booking_id, position, first_name, last_name)"
                + " VALUES (:booking, :position, :first, :last)")
        .param("booking", bookingId)
        .param("position", position)
        .param("first", first)
        .param("last", last)
        .update();
  }

  private String columnType(String table, String column) {
    return jdbc.sql(
            """
            SELECT data_type FROM information_schema.columns
            WHERE table_schema = current_schema() AND table_name = :table AND column_name = :column
            """)
        .param("table", table)
        .param("column", column)
        .query(String.class)
        .single();
  }
}
