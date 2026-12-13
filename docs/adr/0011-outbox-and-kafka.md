# 0011. Transactional outbox now, Kafka later
Date: 2026-12-14   Status: **Proposed (Phase K, after the demo).** Only the outbox table is built now (R7, V3); everything about the relay, Kafka and consumers below is a plan, not code.

## Context
Since R7, `create_support_ticket` stores a `support_ticket` row and, in the same transaction, an `outbox_event` row (`support_ticket.created`, payload v1, docs/db-schema.md). Nothing reads the outbox yet. Later consumers would be: a **helpdesk-service** that owns the ticket lifecycle (queue, assign, notes, resolve; its own schema), **notifications** (emails to the user), **analytics/audit**, and a **back-office dashboard** (a staff SPA with OIDC login, for example Keycloak, roles `AGENT` and `SUPERVISOR`) on the helpdesk REST API. Status changes (`ticket.status-changed`) flow back to booking-mcp-server, so the assistant can answer "what is the status of T-4KX9QP?" with a future tool. booking-mcp-server must not call each of these services directly: that couples it to their uptime and grows with every new consumer.

**The dual-write problem.** Saving the ticket in Postgres and sending an event to a broker are two writes to two systems with no shared transaction. Commit first and crash before the send: the event is lost. Send first and roll back: consumers act on a ticket that does not exist. The outbox turns the second write into a row in the first transaction, and a separate relay sends it afterwards.

## Decision (proposed)
1. **Transactional outbox** (built in R7): `outbox_event` is written by `OutboxWriter` inside the business transaction (`propagation = MANDATORY`). Generic columns: `id` (the event id), `aggregate_type`, `aggregate_id`, `event_type`, `event_version`, `payload` jsonb, `created_at`, `published_at`, `attempts`, `last_error`, and a partial index on unpublished rows.
2. **Polling relay** in booking-mcp-server (`@Scheduled`, fixed delay): in one transaction, `SELECT ... FROM outbox_event WHERE published_at IS NULL ORDER BY created_at LIMIT n FOR UPDATE SKIP LOCKED`; send each row to Kafka and wait for the broker's ack; set `published_at`. On a failure: `attempts + 1`, `last_error` (no PII), stop the batch (keeps the order), and back off before the next poll. `SKIP LOCKED` lets a second instance take other rows instead of waiting.
3. **Producer:** `acks=all` and `enable.idempotence=true`. Both are already the defaults of current Kafka clients (Kafka 4.4 producer configs); we set them explicitly so the choice is visible. The idempotent producer removes duplicates caused by its own internal retries, not a duplicate caused by a relay crash (see the table).
4. **Kafka in KRaft mode** (Kafka 4.0 removed ZooKeeper, so KRaft is the only mode): a compose profile `kafka` with one broker locally. Not started by `make up`.
5. **Topics and messages:** `support.ticket.v1` now, later `booking.events.v1`; one producing service per topic, so status changes from helpdesk-service go to its own topic. Message key = ticket reference, so all events of one ticket land in one partition and keep their order. Envelope: `eventId`, `type`, `version`, `occurredAt`, `ticketReference`, `payload` (built by the relay from the outbox columns). Headers: `traceparent` (W3C), so a trace can cross Kafka once OpenTelemetry is added (review item R9, skipped for now).
6. **Schema evolution:** additive changes only within a version (consumers ignore unknown fields); a breaking change gets a new `type`/`version` or a new topic (`.v2`), and both run side by side until consumers move. A JSON Schema file per event type and version in the repo now; a schema registry only when more than one team produces events.
7. **Fat events** (the payload carries everything a consumer needs, including email, name and summary), protected by short topic retention, topic ACLs (each service reads only its topics), and TLS (plus SASL) to the broker outside a laptop.
8. **Consumers:** at-least-once delivery. Each consumer is **idempotent**: a `processed_event(event_id uuid PRIMARY KEY, processed_at timestamptz)` row is inserted in the **same DB transaction** as the consumer's own change; a duplicate key means "already done", so the record is skipped. Offsets are committed after the DB commit (the listener returns, then the container commits). Errors: Spring Kafka's `DefaultErrorHandler` with a back-off, then `DeadLetterPublishingRecoverer`; fatal errors (`DeserializationException`, behind an `ErrorHandlingDeserializer`) go to the dead-letter topic at once. The default dead-letter topic name in Spring for Apache Kafka 4.2 is `<topic>-dlt`, so `support.ticket.v1-dlt`; it needs at least as many partitions as the source topic.
9. **No Kafka transactions / exactly-once.** Kafka's exactly-once covers read-from-Kafka, write-to-Kafka. Here both ends are databases (outbox in Postgres, consumer state in Postgres), so it would not cover the writes that matter; the outbox plus idempotent consumers gives the same result with less to explain.

## Alternatives
- **Send to Kafka in the request, no outbox:** the dual-write problem above; one lost or phantom event per crash.
- **CDC (Debezium reading the Postgres WAL) instead of the polling relay:** no polling query and lower latency; the scale option. Needs Kafka Connect, a replication slot and a connector to run and explain. Polling is enough for tickets.
- **Thin events** (only `eventId` and `ticketReference`; consumers call back for details): no PII in Kafka, but every consumer needs a read API on booking-mcp-server (which is MCP-only, ADR 0007) and an auth scheme for it, and loses the data if the ticket is later deleted.
- **RabbitMQ:** simpler for work queues, but no replayable log for analytics and audit; Kafka and RabbitMQ were both on the review-round skip list, and this ADR keeps Kafka for after the demo.
- **Spring Modulith event publication registry:** an outbox inside one application; our consumers are other services, so we would still need the external part.
- **Kafka transactions / EOS:** see Decision 9.

## Failure modes
| Failure | What happens | Why it is safe |
|---|---|---|
| Broker down | The relay's send fails; `attempts` and `last_error` grow; rows stay unpublished; tickets are still created | The outbox is in Postgres; the relay sends when the broker is back. Alert on the oldest unpublished row's age |
| Relay crashes after the send, before `published_at` is set | The row is sent again on the next poll | Consumers deduplicate on `eventId` (`processed_event`) |
| Consumer down | Lag grows; nothing is lost while the topic retention is longer than the outage | It resumes from its last committed offset |
| Poison message (bad payload, a bug) | Retried with back-off, then sent to `support.ticket.v1-dlt`; the partition moves on | Nothing blocks behind it; the dead-letter topic is inspected and replayed by hand |
| Schema change | Additive: old consumers ignore new fields. Breaking: a new version or topic; both run in parallel | No consumer breaks on deploy order |
| Two relay instances | `SKIP LOCKED` gives each different rows | No double send from a lock race; order across instances for one ticket is only guaranteed with one instance, which is enough |

## Monitoring (Phase K; tracing needs OpenTelemetry, which was review item R9, skipped for now)
Consumer lag per group; age of the oldest unpublished outbox row (`now() - min(created_at) WHERE published_at IS NULL`, as a gauge); rows with `attempts > 0`; dead-letter topic message count; relay send failures per minute. `traceparent` in the Kafka headers continues the trace from the chat request to the consumer. To continue it after the relay (which runs later, in another thread), the outbox row must store the trace context when it is written: one more column, decided in Phase K.

## Consequences
- Tickets never depend on the broker being up, and every consumer can be added without touching booking-mcp-server.
- Duplicates are normal (at-least-once), so every consumer needs the `processed_event` table and must be tested for a replay.
- Events arrive later than the commit (one poll interval plus the send): fine for email and helpdesk queues, not for anything the user waits on in the chat.
- PII travels in events and sits in Kafka until retention ends; deleting one person's data from a log is not possible before retention, which is why retention stays short.
- Two more things to run (broker, relay) and to explain in an interview; that is why it is Phase K and not part of the demo.

## Not decided yet
- **Versions:** Kafka, the Kafka image, Spring for Apache Kafka (Spring Boot 4.2.0 manages one; check), and any Debezium or registry version. Check Maven Central and the Kafka releases page when Phase K starts. Nothing is pinned by this ADR (the version names above only say which docs were read on 2026-12-14).
- Partition counts, topic retention, poll interval, batch size, back-off numbers and the dead-letter retry count.
- Whether helpdesk-service is a Spring Boot module in this repo or a separate repository, and the name of its status topic.
- Retention of `support_ticket` and of published `outbox_event` rows (delete, or blank the payload), decided with the support process.
- Whether the outbox gets a `next_attempt_at` column (per-row back-off) and a trace-context column.
- The tool that lets the assistant read a ticket's status (reference plus email, like bookings).
