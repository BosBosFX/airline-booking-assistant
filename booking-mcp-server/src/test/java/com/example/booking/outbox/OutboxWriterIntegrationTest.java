package com.example.booking.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.booking.support.PostgresIntegrationTest;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The outbox on its own, against the real schema. The payload is a String mapped to jsonb
 * with @JdbcTypeCode(SqlTypes.JSON); these tests prove Postgres gets a JSON object (not a quoted
 * JSON string) by querying it with SQL, and that the writer refuses to run without a transaction.
 */
@SpringBootTest
class OutboxWriterIntegrationTest extends PostgresIntegrationTest {

  /** Not a ticket: the outbox must work for any record. */
  record Example(String reference, Integer seats, String note, Map<String, String> nested) {}

  @Autowired OutboxWriter writer;
  @Autowired OutboxEventRepository events;
  @Autowired TransactionTemplate transaction;

  @Test
  void payloadIsStoredAsAJsonbObjectThatSqlCanQuery() {
    Example payload = new Example("T-4KX9QP", 3, null, Map.of("k", "v \"quoted\" é"));

    transaction.executeWithoutResult(
        status -> writer.append("example", "T-4KX9QP", "example.happened", 1, payload));

    assertThat(
            jdbc.sql("SELECT jsonb_typeof(payload) FROM outbox_event").query(String.class).single())
        .isEqualTo("object");
    assertThat(
            jdbc.sql("SELECT payload->>'reference' FROM outbox_event").query(String.class).single())
        .isEqualTo("T-4KX9QP");
    assertThat(
            jdbc.sql("SELECT (payload->>'seats')::int FROM outbox_event")
                .query(Integer.class)
                .single())
        .isEqualTo(3);
    assertThat(jdbc.sql("SELECT payload->'note' FROM outbox_event").query(String.class).single())
        .isEqualTo("null"); // JSON null, so the key is present
    assertThat(
            jdbc.sql("SELECT payload->'nested'->>'k' FROM outbox_event")
                .query(String.class)
                .single())
        .isEqualTo("v \"quoted\" é");
  }

  @Test
  void payloadReadBackThroughTheEntityIsTheSameJsonObject() {
    transaction.executeWithoutResult(status ->
        writer.append(
            "example", "T-4KX9QP", "example.happened", 1, new Example("R1", 1, "n", Map.of())));

    String payload = transaction.execute(status -> events.findAll().get(0).getPayload());

    // Not "\"{...}\"": a JSON string holding JSON would mean the String was double-encoded.
    assertThat(payload).startsWith("{").contains("\"reference\"").contains("\"R1\"");
  }

  @Test
  void aNewRowHasTheColumnsOfTheContractAndTheRelayColumnsAtTheirDefaults() {
    Instant now = clock.instant();

    transaction.executeWithoutResult(status ->
        writer.append(
            "example", "agg-1", "example.happened", 2, new Example("R", 1, null, Map.of())));

    Map<String, Object> row = jdbc.sql("SELECT * FROM outbox_event").query().singleRow();
    assertThat(row.get("id")).isInstanceOf(UUID.class);
    assertThat(row.get("aggregate_type")).isEqualTo("example");
    assertThat(row.get("aggregate_id")).isEqualTo("agg-1");
    assertThat(row.get("event_type")).isEqualTo("example.happened");
    assertThat(row.get("event_version")).isEqualTo(2);
    assertThat(((java.sql.Timestamp) row.get("created_at")).toInstant()).isEqualTo(now);
    assertThat(row.get("published_at")).isNull();
    assertThat(row.get("attempts")).isEqualTo(0);
    assertThat(row.get("last_error")).isNull();
  }

  @Test
  void appendWithoutATransactionFailsAndWritesNothing() {
    assertThatThrownBy(() ->
            writer.append(
                "example", "agg-1", "example.happened", 1, new Example("R", 1, null, Map.of())))
        .isInstanceOf(IllegalTransactionStateException.class);

    assertThat(jdbc.sql("SELECT count(*) FROM outbox_event").query(Integer.class).single())
        .isZero();
  }
}
