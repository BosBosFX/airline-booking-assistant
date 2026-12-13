package com.example.booking.outbox;

import java.time.Clock;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Appends an event to the outbox. The row must commit or roll back together with the business
 * change that caused it, so this joins the caller's transaction and refuses to run without one (a
 * lone append could leave an event for something that never happened).
 */
@Service
public class OutboxWriter {

  private final OutboxEventRepository events;
  private final JsonMapper jsonMapper;
  private final Clock clock;

  public OutboxWriter(OutboxEventRepository events, JsonMapper jsonMapper, Clock clock) {
    this.events = events;
    this.jsonMapper = jsonMapper;
    this.clock = clock;
  }

  /** The payload is any record; it is written as JSON, so this class never knows its type. */
  @Transactional(propagation = Propagation.MANDATORY)
  public void append(
      String aggregateType, String aggregateId, String eventType, int version, Object payload) {
    events.save(
        new OutboxEvent(
            aggregateType,
            aggregateId,
            eventType,
            version,
            jsonMapper.writeValueAsString(payload),
            clock.instant()));
  }
}
