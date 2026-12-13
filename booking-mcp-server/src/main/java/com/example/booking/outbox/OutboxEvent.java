package com.example.booking.outbox;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * One row of the transactional outbox. It knows no event types: only a type name, an id, a version
 * and a JSON payload. publishedAt, attempts and lastError belong to the relay of Phase K (ADR
 * 0011); nothing writes them yet, so a new row keeps their defaults.
 */
@Entity
public class OutboxEvent {

  /** The event id, generated in Java so the insert needs no extra SELECT. */
  @Id
  @GeneratedValue(strategy = GenerationType.UUID)
  private UUID id;

  private String aggregateType;

  private String aggregateId;

  private String eventType;

  private int eventVersion;

  /** JSON text. The column is jsonb, so Postgres stores it parsed and can query it. */
  @JdbcTypeCode(SqlTypes.JSON)
  private String payload;

  private Instant createdAt;

  private Instant publishedAt;

  private int attempts;

  private String lastError;

  protected OutboxEvent() {}

  OutboxEvent(
      String aggregateType,
      String aggregateId,
      String eventType,
      int eventVersion,
      String payload,
      Instant createdAt) {
    this.aggregateType = aggregateType;
    this.aggregateId = aggregateId;
    this.eventType = eventType;
    this.eventVersion = eventVersion;
    this.payload = payload;
    this.createdAt = createdAt;
  }

  public UUID getId() {
    return id;
  }

  public String getAggregateType() {
    return aggregateType;
  }

  public String getAggregateId() {
    return aggregateId;
  }

  public String getEventType() {
    return eventType;
  }

  public int getEventVersion() {
    return eventVersion;
  }

  public String getPayload() {
    return payload;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getPublishedAt() {
    return publishedAt;
  }

  public int getAttempts() {
    return attempts;
  }

  public String getLastError() {
    return lastError;
  }
}
