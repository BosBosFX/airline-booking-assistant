# Database schema

One Postgres 18 database `airline` (image `pgvector/pgvector:pg18`) with two schemas. Each app owns its schema, has its own DB user and runs its own Flyway migrations. No table is shared, and no app reads the other's schema.

| Schema | Owner user | Used by | Flyway history table |
|---|---|---|---|
| `booking` | `booking_app` | booking-mcp-server | `booking.flyway_schema_history` |
| `assistant` | `assistant_app` | booking-assistant | `assistant.flyway_schema_history` |

## 0. One-time init (superuser)

Run once by the Postgres superuser: by compose as `infra/postgres/init/01-init.sql` (mounted into `docker-entrypoint-initdb.d`), by hand with psql on Railway. Passwords come from env vars, never from git.

```sql
CREATE EXTENSION IF NOT EXISTS vector;            -- lives in schema public; needs superuser
CREATE ROLE booking_app   LOGIN PASSWORD '...';
CREATE ROLE assistant_app LOGIN PASSWORD '...';
CREATE SCHEMA booking   AUTHORIZATION booking_app;
CREATE SCHEMA assistant AUTHORIZATION assistant_app;
```

- `search_path` is set per app through `spring.datasource.hikari.connection-init-sql`: `SET search_path TO booking` for the server, and `SET search_path TO assistant, public` for the assistant (`public` holds the `vector` type and operators). Table names in the code are unqualified (server entities have no `schema` attribute, and native queries use bare names).
- Tests (Testcontainers) connect as the container's superuser, and Flyway creates the schema (`spring.flyway.schemas`). The server's tests need no init script. The assistant's tests need the `vector` extension; the real-server `*IT` tests set the database up with `infra/postgres/init/01-init.sql` (extension, two schemas, two users).
- Timestamps are `timestamptz` (instants). Local times are computed with `airport.time_zone`. Postgres keeps microseconds, so the server's `Clock` ticks at 1 microsecond (`ClockConfig`): the instant a confirm or cancel returns equals the one it stored, and a repeat call gives identical timestamps.

## 1. Schema `booking` (V1__booking_schema.sql; V3 adds `support_ticket` and `outbox_event`; V4 replaces the seed and changes two column rules, ADR 0013)

### airport
| Column | Type | Constraints |
|---|---|---|
| code | `char(3)` | PK, `CHECK (code ~ '^[A-Z]{3}$')` |
| name | `varchar(100)` | NOT NULL |
| city | `varchar(100)` | NOT NULL |
| country_code | `char(2)` | NOT NULL |
| time_zone | `varchar(64)` | NOT NULL, IANA id, e.g. `Asia/Dubai` |

### flight
| Column | Type | Constraints |
|---|---|---|
| id | `bigint GENERATED ALWAYS AS IDENTITY` | PK |
| flight_number | `varchar(6)` | NOT NULL, `CHECK (flight_number ~ '^OX[0-9]{1,4}$')`, constraint name `flight_flight_number_check` (V4; V1 created it with `'^AU[0-9]{1,4}$'`) |
| origin | `char(3)` | NOT NULL, FK -> airport(code) |
| destination | `char(3)` | NOT NULL, FK -> airport(code), `CHECK (origin <> destination)` |
| departure_time | `timestamptz` | NOT NULL |
| arrival_time | `timestamptz` | NOT NULL, `CHECK (arrival_time > departure_time)` |
| status | `varchar(16)` | NOT NULL DEFAULT `'SCHEDULED'`, `CHECK (status IN ('SCHEDULED','DELAYED','DEPARTED','ARRIVED','CANCELLED'))` |
| delay_minutes | `integer` | NOT NULL DEFAULT 0, `CHECK (delay_minutes >= 0)` |

Indexes: `UNIQUE (flight_number, departure_time)`; `flight_route_departure_idx (origin, destination, departure_time)` for search.
Lookup by local date (search, status): `(departure_time AT TIME ZONE origin_airport.time_zone)::date = :date`.

### fare (fare class with its own seat inventory)
| Column | Type | Constraints |
|---|---|---|
| id | `bigint GENERATED ALWAYS AS IDENTITY` | PK |
| flight_id | `bigint` | NOT NULL, FK -> flight(id) |
| fare_class | `varchar(20)` | NOT NULL, `CHECK (fare_class IN ('ECONOMY_SAVER','ECONOMY_FLEX','BUSINESS'))` |
| price_amount | `numeric(10,2)` | NOT NULL, `CHECK (price_amount > 0)`, per passenger, taxes included |
| currency | `char(3)` | NOT NULL DEFAULT `'AED'` (V4; V1 had `'EUR'`). No CHECK on the value: the seed writes `'AED'` explicitly, and the column stays generic |
| refundable | `boolean` | NOT NULL (Saver false; Flex and Business true) |
| seats_total | `integer` | NOT NULL, `CHECK (seats_total >= 0)` |
| seats_available | `integer` | NOT NULL, `CHECK (seats_available BETWEEN 0 AND seats_total)` |

Indexes: `UNIQUE (flight_id, fare_class)` (also serves lookups by flight).
Simplification: inventory per fare class, not per cabin with booking classes as real airlines do.

### booking
| Column | Type | Constraints |
|---|---|---|
| id | `bigint GENERATED ALWAYS AS IDENTITY` | PK |
| reference | `char(6)` | NOT NULL UNIQUE, `CHECK (reference ~ '^[A-HJ-NP-Z2-9]{6}$')` (no 0/O/1/I) |
| fare_id | `bigint` | NOT NULL, FK -> fare(id) (the flight comes via the fare) |
| contact_email | `varchar(254)` | NOT NULL, stored lower-case, `CHECK (contact_email = lower(contact_email))` |
| passenger_count | `smallint` | NOT NULL, `CHECK (passenger_count BETWEEN 1 AND 6)` |
| total_amount | `numeric(10,2)` | NOT NULL, the price quoted at prepare time |
| currency | `char(3)` | NOT NULL |
| status | `varchar(16)` | NOT NULL, `CHECK (status IN ('CONFIRMED','CANCELLED'))` |
| refund_amount | `numeric(10,2)` | NULL until cancelled |
| created_at | `timestamptz` | NOT NULL |
| cancelled_at | `timestamptz` | NULL, `CHECK ((status = 'CANCELLED') = (cancelled_at IS NOT NULL))` |

Indexes: unique on `reference`; `booking_contact_email_idx (contact_email)`.
The reference is 6 random characters from `SecureRandom`. The service checks `existsByReference` and draws a new one up to 3 times, then persists. The `UNIQUE` constraint is the safety net for the very rare race between the check and the insert (that one confirm fails).

### passenger
| Column | Type | Constraints |
|---|---|---|
| id | `bigint GENERATED ALWAYS AS IDENTITY` | PK |
| booking_id | `bigint` | NOT NULL, FK -> booking(id) ON DELETE CASCADE |
| position | `smallint` | NOT NULL, 1-based order |
| first_name | `varchar(50)` | NOT NULL |
| last_name | `varchar(50)` | NOT NULL |

Indexes: `UNIQUE (booking_id, position)`.

### confirmation_token (single-use tokens for book and cancel)
| Column | Type | Constraints |
|---|---|---|
| token | `varchar(64)` | PK; 32 random bytes, base64url (43 chars) |
| action | `varchar(10)` | NOT NULL, `CHECK (action IN ('BOOK','CANCEL'))` |
| fare_id | `bigint` | FK -> fare(id); required for BOOK |
| booking_id | `bigint` | FK -> booking(id); CANCEL: the target from the start; BOOK: set when used |
| contact_email | `varchar(254)` | BOOK only, lower-case |
| passengers | `jsonb` | BOOK only: `[{"firstName":"Jane","lastName":"Doe"}]`, a snapshot never queried |
| passenger_count | `smallint` | BOOK only |
| quoted_amount | `numeric(10,2)` | NOT NULL: BOOK = total price, CANCEL = refund |
| currency | `char(3)` | NOT NULL |
| created_at | `timestamptz` | NOT NULL |
| expires_at | `timestamptz` | NOT NULL (`created_at + app.booking.token-ttl`, default 10 min) |
| used_at | `timestamptz` | NULL until used |

Checks:
- `CHECK (action <> 'BOOK' OR (fare_id IS NOT NULL AND contact_email IS NOT NULL AND passengers IS NOT NULL AND passenger_count IS NOT NULL))`
- `CHECK (action <> 'CANCEL' OR booking_id IS NOT NULL)`
- `CHECK (action <> 'BOOK' OR used_at IS NULL OR booking_id IS NOT NULL)`: a used BOOK token always points to its booking, which makes confirm idempotent.

Tokens are stored as plain values: short-lived, single-use, never logged. Hashing them (SHA-256) is the production step; it is listed, not built.

**Purge.** `TokenPurgeJob` runs hourly (first run 1 minute after start) and `TokenPurgeService` deletes, with one bulk `DELETE`, every token whose `expires_at` is more than 24 hours ago, used or not, `BOOK` and `CANCEL` (`app.tokens.purge.after: PT24H`; switch `app.tokens.purge.enabled`). A token that expired exactly 24 hours ago is kept. Bookings and passengers are never touched: the foreign key points from the token to the booking, not the other way round. There is no index on `expires_at`; at demo size that does not matter, at millions of rows it would.

**Replay trade-off.** A used token returns its booking (confirm) or its cancellation (cancel) again, also after it expired, because both calls are idempotent (ADR 0003). The purge ends that replay: 24 hours after expiry a repeat call gets `TOKEN_INVALID`. Until the purge runs, an unused expired token still gives `TOKEN_EXPIRED`; after it, `TOKEN_INVALID`.

### Support tickets and the outbox (V3__support_ticket_and_outbox.sql, review item R7)

Owned by booking-mcp-server, schema `booking`, written by `create_support_ticket` (docs/mcp-tools.md section 8). Table names unqualified, like V1.

#### support_ticket
| Column | Type | Constraints |
|---|---|---|
| id | `bigint GENERATED ALWAYS AS IDENTITY` | PK |
| reference | `char(8)` | NOT NULL UNIQUE, `CHECK (reference ~ '^T-[A-HJ-NP-Z2-9]{6}$')` (same alphabet as `booking.reference`) |
| category | `varchar(20)` | NOT NULL, `CHECK (category IN ('HUMAN_REQUEST','COMPLAINT','SPECIAL_ASSISTANCE','REFUND_DISPUTE','OTHER'))` |
| contact_email | `varchar(254)` | NOT NULL, stored lower-case, `CHECK (contact_email = lower(contact_email))` |
| name | `varchar(100)` | NULL (optional) |
| booking_reference | `varchar(20)` | NULL; as the user wrote it. **No foreign key** to `booking`: it is not checked and may be wrong (a ticket is a request, not an authorisation) |
| summary | `varchar(1000)` | NOT NULL, `CHECK (summary <> '')` |
| status | `varchar(16)` | NOT NULL DEFAULT `'OPEN'`, `CHECK (status IN ('OPEN'))` |
| created_at | `timestamptz` | NOT NULL |

Indexes: only the unique index on `reference` (from the constraint): it is the ticket's public id, and a later status lookup (by reference plus email, like bookings) uses it. No index on `contact_email` or `created_at`: no query reads by them yet. Add one with the query that needs it.

- The reference is drawn like a booking reference: `"T-" + TokenGenerator.newReference()`, `existsByReference` up to 3 times, the `UNIQUE` constraint as the safety net. `varchar(1000)` counts characters in Postgres; the Java check counts UTF-16 units, so Java is the stricter of the two and the DB limit is never the first to fail.
- The `status` CHECK allows only `OPEN`. When a ticket lifecycle arrives (helpdesk-service, ADR 0011, Phase K) a new migration widens it; it is not built now.

#### outbox_event (a generic transactional outbox)
| Column | Type | Constraints |
|---|---|---|
| id | `uuid` | PK, DEFAULT `gen_random_uuid()`. **The event id** that consumers deduplicate on. The entity generates it in Java (`@GeneratedValue(strategy = GenerationType.UUID)`), so Hibernate inserts with `persist` and no extra `SELECT`; the DB default is only for rows inserted by hand |
| aggregate_type | `varchar(50)` | NOT NULL, e.g. `support_ticket` |
| aggregate_id | `varchar(64)` | NOT NULL, e.g. the ticket reference `T-4KX9QP` (later the Kafka message key) |
| event_type | `varchar(100)` | NOT NULL, e.g. `support_ticket.created` |
| event_version | `integer` | NOT NULL, `CHECK (event_version >= 1)` |
| payload | `jsonb` | NOT NULL; the event's payload (below), not the whole envelope |
| created_at | `timestamptz` | NOT NULL; the time the event happened (the envelope's `occurredAt`) |
| published_at | `timestamptz` | NULL until a relay has sent it |
| attempts | `integer` | NOT NULL DEFAULT 0, `CHECK (attempts >= 0)` |
| last_error | `text` | NULL |

Indexes: `outbox_event_unpublished_idx ON outbox_event (created_at) WHERE published_at IS NULL`, a partial index for the future relay's "oldest unpublished rows first" query. It stays small, because published rows leave it.

- **Same transaction.** `SupportTicketService.createTicket` (`@Transactional`) saves the ticket and then calls `OutboxWriter.append(...)` (package `outbox`, `@Transactional(propagation = MANDATORY)`, so it fails if there is no surrounding transaction). Both rows commit together or not at all: there is never a ticket without its event, or an event without its ticket. This is the whole point of an outbox (ADR 0011).
- **Generic on purpose.** `outbox` knows nothing about tickets: it stores a type, an id, a version and a JSON payload. Later events (`booking.events.v1` in ADR 0011) use the same table.
- **Nothing reads it yet.** There is no relay and no Kafka before Phase K (ADR 0011, Proposed). Rows stay with `published_at IS NULL` and `attempts = 0`. `published_at`, `attempts` and `last_error` exist now so that Phase K needs no change to this table for the basic relay.

**Envelope (built by the future relay from the columns):** `eventId` = `id`, `type` = `event_type`, `version` = `event_version`, `occurredAt` = `created_at`, `ticketReference` = `aggregate_id`, `payload` = `payload`.

**Payload v1 of `support_ticket.created`** (a "fat" event: everything a consumer needs, so it never calls back):

| Field | JSON type | Notes |
|---|---|---|
| `reference` | string | `T-4KX9QP` |
| `category` | string | one of the five categories |
| `email` | string | lower-case contact email (**PII**) |
| `name` | string or null | (**PII**) |
| `bookingReference` | string or null | as written, unchecked |
| `summary` | string | free text written by the model from the user's words (**may hold PII**; untrusted text for any consumer that shows it or feeds it to a model) |
| `createdAt` | string | ISO-8601 instant in UTC, the same value as `support_ticket.created_at` (written with `Instant.toString()`, so the format does not depend on the JSON mapper's date settings) |

Every key is always present (`null` when there is no value). New fields may be added in v1 (consumers ignore unknown fields); removing or renaming one is a new version (ADR 0011).

```json
{"reference":"T-4KX9QP","category":"SPECIAL_ASSISTANCE","email":"jane.doe@example.com","name":"Jane Doe",
 "bookingReference":"K7Q2ZP","summary":"Jane needs a wheelchair from check-in to the gate for her flight OX101 on 2026-12-17.",
 "createdAt":"2026-12-14T10:15:30.123456Z"}
```

**Retention and PII.** Both tables hold an email, maybe a name, and free text. Neither is purged: `TokenPurgeJob` deletes tokens only. How long tickets and outbox rows are kept (and whether a published outbox row is deleted or its payload blanked) is decided together with the support process in Phase K; it is not built now. Like everything else, this data is fictional in the demo.

### JPA mapping (booking-mcp-server, ADR 0008)

Flyway owns these tables (`spring.jpa.hibernate.ddl-auto=none`). Column names come from Boot's snake_case naming; `@Column` only where the name differs.

| Table | Entity (package) | Notes |
|---|---|---|
| `airport` | `Airport` (flight) | `code` is the assigned `@Id`; only `code` and `time_zone` are mapped (`name`, `city`, `country_code` are unused) |
| `flight` | `Flight` (flight) | `id` IDENTITY; `origin` / `destination` are `@ManyToOne(LAZY) Airport` (join columns `origin`, `destination`); `status` is a `String` |
| `fare` | `Fare` (flight) | `flight` is `@ManyToOne(LAZY)`; `fareClass` `@Enumerated(STRING)`; field `price` -> `@Column(name = "price_amount")`; `seats_total` is not mapped. No setters: seats change only through the conditional `UPDATE` |
| `booking` | `Booking` (booking) | `fare` is `@ManyToOne(LAZY) Fare`; `passengers` is `@OneToMany(mappedBy = "booking", cascade = ALL) @OrderBy("position")`; `status` is a `String` |
| `passenger` | `Passenger` (booking) | `booking` is `@ManyToOne(LAZY)`; `position` is 1-based |
| `confirmation_token` | `ConfirmationToken` (booking) | `token` is the assigned `@Id`; `action` `@Enumerated(STRING)`; `fareId` / `bookingId` are plain `Long` columns, not associations (the token is a snapshot we never navigate from); `passengers` is `@JdbcTypeCode(SqlTypes.JSON) List<PassengerName>` |
| `support_ticket` | `SupportTicket` (ticket) | `id` IDENTITY; `category` `@Enumerated(STRING) TicketCategory`; `status` a `String` (only `OPEN`); `bookingReference` a plain `String`, not an association |
| `outbox_event` | `OutboxEvent` (outbox) | `id` `UUID` with `@GeneratedValue(strategy = GenerationType.UUID)`; `payload` is a `String` holding JSON with `@JdbcTypeCode(SqlTypes.JSON)`: `OutboxWriter.append` serialises the payload record (`SupportTicketCreatedV1`, package ticket) with the app's `JsonMapper`, so the outbox stays generic and never knows the record type (`OutboxWriterIntegrationTest` checks the stored `jsonb`); `publishedAt`, `attempts`, `lastError` mapped but never written before Phase K |

Entities never leave the services. The MCP tools get records.

### Seat consistency and idempotency (`confirm_booking`)

One `@Transactional` service method, READ COMMITTED (the Postgres default):

1. `ConfirmationTokenRepository` read with `@Lock(PESSIMISTIC_WRITE)` (Hibernate emits `SELECT ... FOR NO KEY UPDATE`). This locks the token row, so a concurrent confirm with the same token waits here until the first one commits. This must be the first load of the token in the transaction (see the note below).
   - No row, or wrong action: `TOKEN_INVALID`.
   - `used_at` is set: return the booking in `booking_id` (**idempotent**, even after expiry).
   - Expired (checked in Java with the injected `Clock`, so it is unit-tested): `TOKEN_EXPIRED`.
2. Check the flight is still bookable (not cancelled, departure > now + cutoff), else `FLIGHT_NOT_BOOKABLE` (rollback).
3. `FlightService.reserveSeats` runs one JPQL `@Modifying` statement: `update Fare f set f.seatsAvailable = f.seatsAvailable - :count where f.id = :fareId and f.seatsAvailable >= :count`.
   - 0 rows: throw `NOT_ENOUGH_SEATS`. The transaction rolls back, so the token stays unused. **This conditional update is what prevents overselling**: the check and the decrement are one atomic statement. The `CHECK (seats_available >= 0)` is a second safety net.
   - No `clearAutomatically`: clearing would detach the locked token, which step 5 still changes. Any `Fare` already loaded keeps its old `seatsAvailable`. That is harmless because `Fare` has no setters (never dirty) and nothing reads its seats after this step.
4. Draw a reference that `existsByReference` does not find (up to 3 tries), then persist `Booking` (status CONFIRMED, `total_amount = quoted_amount`). Its `Passenger` rows go in through the cascade.
5. Set `usedAt` and `bookingId` on the managed token. Hibernate writes both in one `UPDATE` at flush, so the CHECK "a used BOOK token points to its booking" always holds.

(Changed in Phase 1: the first draft marked the token used in step 1, which that CHECK forbids. Row lock first, then mark used at the end.)

**Cancel** (the call with a token, ADR 0008) replaces the old conditional `UPDATE ... WHERE status = 'CONFIRMED'` with a row lock:
1. Read the booking by reference + email with `@Lock(PESSIMISTIC_WRITE)`. This is the first load of the booking in that transaction. A second cancel with a different token waits here.
2. Read the CANCEL token with `@Lock(PESSIMISTIC_WRITE)` and check it (wrong booking or action: `TOKEN_INVALID`; used: return the cancelled booking; expired: `TOKEN_EXPIRED`). The lock order is always booking, then token.
3. If the booking is already `CANCELLED` (another token won), mark this token used and return the cancelled booking, releasing no seats. Otherwise set status `CANCELLED`, `cancelled_at` and `refund_amount` on the entity, mark the token used, and give the seats back: `update Fare f set f.seatsAvailable = f.seatsAvailable + :count where f.id = :fareId`.

**Note: locked reads and the persistence context.** If an entity is already loaded in the transaction, a later locking query takes the row lock but returns the old object without re-reading it. So each locked read must be the first load of that row in its transaction. Locked reads also need a write (`@Transactional`, not `readOnly`) transaction, because Postgres rejects `FOR UPDATE` / `FOR NO KEY UPDATE` in a `READ ONLY` transaction.

## 2. Schema `assistant`

### Session memory (V1__session_memory.sql)

A verbatim copy of `org/springframework/ai/session/jdbc/schema-postgresql.sql` from `spring-ai-session-jdbc` 2.1.0. `spring.ai.session.repository.jdbc.initialize-schema: never`. The names are unqualified and land in `assistant` through `search_path`. Postgres folds them to lower case. We own the DDL, but Spring AI owns the data.

| Table | Columns (types as in the script) | Notes |
|---|---|---|
| `ai_session` | `id varchar(255) PK`, `created_at timestamp`, `expires_at timestamp`, `metadata text`, `event_version bigint default 0` | index on `expires_at`; `id` = our `conversationId` |
| `ai_session_index` | `session_id`, `attr_name`, `attr_value`; PK `(session_id, attr_name)` | FK -> ai_session ON DELETE CASCADE |
| `ai_session_event` | `seq bigint identity`, `id varchar(255) PK`, `session_id`, `"timestamp"`, `event_type varchar(64)`, `message_type varchar(20)`, `message_content text`, `payload text`, `synthetic boolean`, `metadata text` | FK -> ai_session ON DELETE CASCADE; indexes `(session_id, seq)`, `(session_id, event_type, seq)` |

On a Spring AI upgrade, diff the script and add a new migration if it changed.

**Retention.** `spring.ai.session.time-to-live: P7D` only fills `expires_at`, 7 days after the first message (a later message does not extend it). Spring AI does not delete on it and does not check it when it loads a session. `ExpiredSessionPurger` (assistant) deletes the expired `ai_session` rows first 1 minute after start and then one hour after each run ends; `ai_session_event` and `ai_session_index` rows go with them through `ON DELETE CASCADE`. Until the purge runs, an expired session can still be replayed (at most one interval). After it, the same `conversationId` starts an empty conversation. The index on `expires_at` comes from the Spring AI script.

### Vector store (V2__vector_store.sql)

One table per model profile, so vectors from different embedding models never mix. Columns and index follow `PgVectorStore.initializeSchema()` at v2.1.0 (`id uuid`, `content text`, `metadata json`, `embedding vector(n)`; HNSW with `vector_cosine_ops` for `COSINE_DISTANCE`). `gen_random_uuid()` is built into Postgres, so no `uuid-ossp` extension is needed.

```sql
CREATE TABLE vector_store_openai (
  id        uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  content   text,
  metadata  json,
  embedding public.vector(1536)     -- text-embedding-3-small
);
CREATE INDEX vector_store_openai_hnsw ON vector_store_openai USING hnsw (embedding public.vector_cosine_ops);

CREATE TABLE vector_store_ollama (
  id        uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  content   text,
  metadata  json,
  embedding public.vector(768)      -- assumed nomic-embed-text; confirmed in Phase 5
);
CREATE INDEX vector_store_ollama_hnsw ON vector_store_ollama USING hnsw (embedding public.vector_cosine_ops);
```

- `vector` and `vector_cosine_ops` are written with the `public.` prefix because Flyway may run with `search_path` set to `assistant` only (checked by hand: unqualified fails with `type "vector" does not exist`). The migrations never run `CREATE EXTENSION` (the app user is not a superuser; section 0 does it).
- To change the embedding model: never edit an applied migration. Add a new migration (V3...) that creates `vector_store_<profile>` with the new size and index, point `table-name` and `dimensions` at it, and re-ingest (`make ingest`). To re-create an existing table at another size, the new migration drops it first (the vectors are re-ingested anyway).
- The app selects its table with `spring.ai.vectorstore.pgvector.table-name` and `dimensions`, both set per profile. `schema-validation: true` fails fast if the table is missing.
- Why not Flyway placeholders: a versioned migration runs once per database, so a placeholder-driven table would exist only for the profile that ran first. A new model means a new migration that adds its table.
- Metadata per chunk: `{"source":"baggage.md","title":"Baggage","section":"Cabin baggage"}`. Re-ingest deletes `source == '<file>'` first (`VectorStore.delete(String filterExpression)`).

## 3. Seed data (booking V4__oases_airlines_network.sql, ADR 0013)

Fictional carrier **Oases Airlines (OX)**, hub Dubai (DXB), fares in AED. Real airports and IANA zones; the schedule, fares and people are invented. No real airline's flight numbers, schedules or fares are copied.

**History.** V2__seed_demo_data.sql held the first seed (Aurora Air, AU, Amsterdam hub, EUR, 9 airports, 32 flights). It is applied history and is never edited (Flyway checksums). On every database, old or new, V2 still runs first and V4 then deletes its rows and inserts the seed below. A clean database therefore ends in the same state as an existing one.

### V4 steps (one file, one transaction)

Flyway runs a Postgres migration in one transaction; `TRUNCATE` and `ALTER TABLE` are transactional in Postgres, so a failure leaves the old seed in place.

1. **Delete everything in schema `booking`, fresh start (owner decision; no conversion):**
   `TRUNCATE outbox_event, support_ticket, confirmation_token, passenger, booking, fare, flight, airport RESTART IDENTITY;`
   All tables that reference each other are in the one statement, so no `CASCADE` is needed. `RESTART IDENTITY` restarts the identity columns (new ids start at 1). Tickets and outbox rows go too: they are demo data that names the old flights.
2. **Flight-number rule:** `ALTER TABLE flight DROP CONSTRAINT flight_flight_number_check;` then `ALTER TABLE flight ADD CONSTRAINT flight_flight_number_check CHECK (flight_number ~ '^OX[0-9]{1,4}$');`. `flight_flight_number_check` is the name Postgres gave V1's unnamed column check (`<table>_<column>_check`); check it once with `\d booking.flight` before writing the file. Use plain `DROP CONSTRAINT` (no `IF EXISTS`), so a wrong name fails loudly.
3. **Currency default:** `ALTER TABLE fare ALTER COLUMN currency SET DEFAULT 'AED';`. `booking.currency` and `confirmation_token.currency` have no default and are copied from the fare, as before.
4. Insert the 13 airports, then the flights, the status cases, the fares, the inventory cases and the sample bookings, in that order, as below.

### How dates are generated (the same rolling approach as V2)

- **Day offsets 0 to 30**, counted in the **origin airport's local date**, from `CURRENT_DATE` of the migration session. Departure = `((CURRENT_DATE + day_offset) + local_time) AT TIME ZONE origin.time_zone`; arrival = departure + `make_interval(mins => block_minutes)`. Postgres applies the zone rules, so DST in London, Paris, Frankfurt, Cairo (Egypt has DST again since 2023), New York and Sydney is handled. Dubai, Riyadh, India, Bangkok, Singapore and Johannesburg have no DST.
- **Which days.** Each schedule row has `days` = `'DAILY'` (every offset 0..30), `'EVEN'` (0, 2, ..., 30: 16 flights) or `'ODD'` (1, 3, ..., 29: 15 flights). Rows are expanded with `CROSS JOIN generate_series(0, 30) AS d(day_offset)` and a `WHERE` on `days` and `d.day_offset % 2`. One flight per flight number and day.
- **`CURRENT_DATE`** is the session's date: UTC in compose, CI and the real-server ITs (`RealMcpServer` starts the child JVM with `-Duser.timezone=UTC`); the laptop zone for the server's own Testcontainers tests, which read the seed day back from the data (below), so they do not care. A `make reset` run between 00:00 and 04:00 Dubai time seeds "today" as the UTC date, which is the day before in Dubai (ADR 0013, item 9).
- The data ages as days pass: re-seed before a demo (`make reset`). No top-up job.

Reference SQL for the flights (the data-engineer may format it differently, the result must be the same):

```sql
INSERT INTO flight (flight_number, origin, destination, departure_time, arrival_time, status, delay_minutes)
SELECT s.flight_number, s.origin, s.destination,
       dep.departure_time, dep.departure_time + make_interval(mins => s.block_minutes),
       'SCHEDULED', 0
FROM (VALUES
    -- flight_number, origin, destination, local_time, block_minutes, days
    ('OX101', 'DXB', 'LHR', time '14:30', 460, 'DAILY'),
    -- ... the other 23 rows of the schedule table below
    ('OX502', 'JFK', 'DXB', time '22:45', 750, 'ODD')
) AS s(flight_number, origin, destination, local_time, block_minutes, days)
JOIN airport a ON a.code = s.origin
CROSS JOIN generate_series(0, 30) AS d(day_offset)
CROSS JOIN LATERAL (
    SELECT ((CURRENT_DATE + d.day_offset) + s.local_time) AT TIME ZONE a.time_zone AS departure_time
) AS dep
WHERE s.days = 'DAILY'
   OR (s.days = 'EVEN' AND d.day_offset % 2 = 0)
   OR (s.days = 'ODD'  AND d.day_offset % 2 = 1);
```

Status and inventory cases select their flight by number and local date, for example `WHERE flight_number = 'OX101' AND (departure_time AT TIME ZONE 'Asia/Dubai')::date = CURRENT_DATE + 2`. Sample bookings join flights by number and `(departure_time AT TIME ZONE origin.time_zone)::date = CURRENT_DATE + day_offset`, exactly as in V2.

### Airports (13)

| Code | name | city | country_code | time_zone | Role |
|---|---|---|---|---|---|
| DXB | Dubai International | Dubai | AE | Asia/Dubai | hub |
| LHR | London Heathrow | London | GB | Europe/London | |
| CDG | Paris Charles de Gaulle | Paris | FR | Europe/Paris | |
| FRA | Frankfurt am Main | Frankfurt | DE | Europe/Berlin | |
| CAI | Cairo International | Cairo | EG | Africa/Cairo | |
| RUH | King Khalid International | Riyadh | SA | Asia/Riyadh | |
| BOM | Chhatrapati Shivaji Maharaj International | Mumbai | IN | Asia/Kolkata | |
| DEL | Indira Gandhi International | Delhi | IN | Asia/Kolkata | |
| BKK | Bangkok Suvarnabhumi | Bangkok | TH | Asia/Bangkok | |
| SIN | Singapore Changi | Singapore | SG | Asia/Singapore | |
| SYD | Sydney Kingsford Smith | Sydney | AU | Australia/Sydney | |
| JFK | New York JFK | New York | US | America/New_York | |
| JNB | O. R. Tambo International | Johannesburg | ZA | Africa/Johannesburg | |

Only `code` and `time_zone` are mapped by JPA; the other columns are reference data. Sydney's `country_code` is `AU`: that is Australia, not the old airline code. The `AIRPORT_NOT_SERVED` message lists the codes sorted: `BKK, BOM, CAI, CDG, DEL, DXB, FRA, JFK, JNB, LHR, RUH, SIN, SYD`.

### Network and schedule (hub and spoke; no route between two spokes)

Flight numbers: the first digit is the region (1 Europe, 2 Middle East and Africa, 3 India, 4 Asia-Pacific, 5 Americas); odd leaves Dubai, the even number above returns. Numbers 900 to 999 are never used by the seed; tests use them for their own inserted flights. Arrival times are for December and only for reading; the seed computes them from the block time.

| Flight | Route | Days | Local dep | Block (min) | Arrives (local, December) | Band | Fleet (described, not stored) |
|---|---|---|---|---|---|---|---|
| OX101 | DXB-LHR | DAILY | 14:30 | 460 (7 h 40) | 18:10 | long-haul | wide-body twin |
| OX102 | LHR-DXB | DAILY | 20:30 | 415 (6 h 55) | 07:25 +1 | long-haul | wide-body twin |
| OX111 | DXB-CDG | DAILY | 09:00 | 445 (7 h 25) | 13:25 | long-haul | wide-body twin |
| OX112 | CDG-DXB | DAILY | 15:30 | 400 (6 h 40) | 01:10 +1 | long-haul | wide-body twin |
| OX121 | DXB-FRA | DAILY | 08:15 | 415 (6 h 55) | 12:10 | long-haul | wide-body twin |
| OX122 | FRA-DXB | DAILY | 14:00 | 375 (6 h 15) | 23:15 | long-haul | wide-body twin |
| OX201 | DXB-CAI | DAILY | 07:30 | 230 (3 h 50) | 09:20 | regional | narrow-body twin |
| OX202 | CAI-DXB | DAILY | 11:00 | 215 (3 h 35) | 16:35 | regional | narrow-body twin |
| OX211 | DXB-RUH | DAILY | 10:45 | 115 (1 h 55) | 11:40 | Gulf | narrow-body twin |
| OX212 | RUH-DXB | DAILY | 13:00 | 105 (1 h 45) | 15:45 | Gulf | narrow-body twin |
| OX221 | DXB-JNB | EVEN | 10:15 | 490 (8 h 10) | 16:25 | long-haul | wide-body twin |
| OX222 | JNB-DXB | ODD | 19:00 | 470 (7 h 50) | 04:50 +1 | long-haul | wide-body twin |
| OX301 | DXB-BOM | DAILY | 15:20 | 185 (3 h 05) | 19:55 | regional | narrow-body twin |
| OX302 | BOM-DXB | DAILY | 09:15 | 200 (3 h 20) | 11:05 | regional | narrow-body twin |
| OX311 | DXB-DEL | DAILY | 10:00 | 210 (3 h 30) | 15:00 | regional | narrow-body twin |
| OX312 | DEL-DXB | DAILY | 17:30 | 230 (3 h 50) | 19:50 | regional | narrow-body twin |
| OX401 | DXB-BKK | DAILY | 09:40 | 370 (6 h 10) | 18:50 | long-haul | wide-body twin |
| OX402 | BKK-DXB | DAILY | 21:00 | 405 (6 h 45) | 00:45 +1 | long-haul | wide-body twin |
| OX411 | DXB-SIN | DAILY | 08:45 | 445 (7 h 25) | 20:10 | long-haul | wide-body twin |
| OX412 | SIN-DXB | DAILY | 22:30 | 460 (7 h 40) | 02:10 +1 | long-haul | wide-body twin |
| OX421 | DXB-SYD | EVEN | 10:00 | 835 (13 h 55) | 06:55 +1 | ultra-long-haul | long-range wide-body twin |
| OX422 | SYD-DXB | ODD | 21:15 | 890 (14 h 50) | 05:05 +1 | ultra-long-haul | long-range wide-body twin |
| OX501 | DXB-JFK | EVEN | 08:30 | 850 (14 h 10) | 13:40 | ultra-long-haul | long-range wide-body twin |
| OX502 | JFK-DXB | ODD | 22:45 | 750 (12 h 30) | 20:15 +1 | ultra-long-haul | long-range wide-body twin |

Counts: 9 daily routes x 2 directions x 31 days = 558, plus 3 alternate-day routes x (16 + 15) = 93, so **651 flights** and **1,953 fares**. Every DXB departure is at 07:30 local or later, so at the server tests' clock (00:00 UTC on the seed day = 04:00 Dubai) every DXB flight of day 0 is still beyond the 2-hour cutoff.

### Fares (AED, per passenger, one way, taxes included; the same in both directions)

| Band | Spokes | ECONOMY_SAVER (refundable: no) | ECONOMY_FLEX (yes) | BUSINESS (yes) |
|---|---|---|---|---|
| Gulf | RUH | 650.00 | 1,150.00 | 2,850.00 |
| Regional | CAI, BOM, DEL | 950.00 | 1,650.00 | 4,450.00 |
| Long-haul | LHR, CDG, FRA, BKK, SIN, JNB | 2,150.00 | 3,550.00 | 10,950.00 |
| Ultra-long-haul | JFK, SYD | 3,250.00 | 5,250.00 | 16,950.00 |

- Seats per flight unchanged: Saver 6, Flex 8, Business 4 (`seats_total = seats_available` at insert). A tiny inventory on purpose: sold-out cases are easy to reach.
- Insert: flights joined to a 12-row price list on the spoke (`ON p.spoke IN (f.origin, f.destination)`: every flight has DXB at one end, so exactly one row matches), cross-joined with the 3 classes, `currency = 'AED'`.
- The largest possible total is 6 x 16,950.00 = 101,700.00, well inside `numeric(10,2)`.
- **Refund rules (unchanged, ADR 0003):** Saver refund `0.00` AED; Flex and Business refund the full `total_amount`; no refund and no cancellation within 2 hours of departure (`CANCELLATION_NOT_ALLOWED`). No rule depended on EUR.

### Demo cases

| Case | Flight | Day | Change after insert |
|---|---|---|---|
| Delayed today | OX101 DXB-LHR | 0 | `status = 'DELAYED'`, `delay_minutes = 45` (scheduled 14:30, estimated 15:15 Dubai time) |
| Cancelled today | OX111 DXB-CDG | 0 | `status = 'CANCELLED'` (a search DXB-CDG for today is empty) |
| Saver sold out | OX101 | +2 | Saver `seats_available = 0` |
| One Business seat | OX101 | +3 | Business `seats_available = 1` (2 passengers get `NOT_ENOUGH_SEATS`) |
| No flight that day | DXB-JFK, DXB-SYD, DXB-JNB | any odd day, e.g. +1 | (from the EVEN/ODD rule) `FLIGHT_NOT_FOUND` for OX501 on day +1; an empty search DXB-JFK on day +1 |

Dates of the status and inventory cases are read in Asia/Dubai (OX101 and OX111 leave from DXB).

### Sample bookings (fictional people, `example.com` emails; seats already decremented)

| Ref | Flight | Fare | Passengers | Email | Total | Refund on cancel |
|---|---|---|---|---|---|---|
| K7Q2ZP | OX101 DXB-LHR day +5 | ECONOMY_SAVER (non-refundable) | Jane Doe | jane.doe@example.com | 2,150.00 AED | 0.00 AED |
| P9X3LM | OX102 LHR-DXB day +6 | ECONOMY_FLEX (refundable) | Jane Doe | jane.doe@example.com | 3,550.00 AED | 3,550.00 AED |
| R4T8WN | OX111 DXB-CDG day +3 | ECONOMY_FLEX | John Roe, Mary Roe | john.roe@example.com | 7,100.00 AED | 7,100.00 AED |

References, people and emails are unchanged from V2, so `list_bookings_by_email` (Jane has two), cancel with refund 0 (K7Q2ZP) and cancel with a full refund (P9X3LM) work as before. `created_at = now() - interval '2 days'`. Seats after the seed: OX101 day +5 Saver 5, OX102 day +6 Flex 7, OX111 day +3 Flex 6.

### Mapping for tests, fixtures and eval data (old V2 value -> new V4 value)

| Old | New | Note |
|---|---|---|
| AU101 AMS-LHR 08:30, 75 min | OX101 DXB-LHR 14:30, 460 min | delayed today, Saver sold out +2, 1 Business seat +3, K7Q2ZP +5 |
| AU102 LHR-AMS 18:00 | OX102 LHR-DXB 20:30, 415 min | P9X3LM +6 |
| AU201 AMS-CDG 09:15 | OX111 DXB-CDG 09:00, 445 min | cancelled today, R4T8WN +3 |
| AU202 CDG-AMS / AU301 AMS-FRA / AU302 FRA-AMS | OX112 CDG-DXB / OX121 DXB-FRA / OX122 FRA-DXB | daily now |
| AU401 MAD, AU501 FCO, AU601 CPH, AU701 DUB | none (airports dropped) | if a test needs "another route", use OX211 DXB-RUH or OX201 DXB-CAI |
| AU901 AMS-JFK day +14 | OX501 DXB-JFK day +14 | EVEN days |
| AU902 JFK-AMS 18:30 day +21 | OX502 JFK-DXB 22:45 day +21 | ODD days: +21 exists, +20 does not; 22:45 New York is 03:45 UTC the next day, a stronger local-date test than before |
| "AMS-LHR on day +4 is empty", "AU101 on day +4 is FLIGHT_NOT_FOUND" | "DXB-JFK on day +1 is empty", "OX501 on day +1 is FLIGHT_NOT_FOUND" | DXB-LHR is daily now, so it has no empty day |
| Test-only flights AU9xx (inserted by tests) | OX9xx | the seed never uses 900 to 999 |
| Hub in tests: AMS, `Europe/Amsterdam` | DXB, `Asia/Dubai` | seed day: `OX101` with `status = 'DELAYED'` read in `Asia/Dubai` |
| DST tests with an AMS origin ("Amsterdam in June is UTC+2") | an LHR origin (`Europe/London`, UTC+1 in June) or JFK | Dubai has no DST, so a DXB origin would no longer test it |
| "00:30 in Amsterdam is the day before in UTC" | "02:00 in Dubai is 22:00 UTC the day before" | |
| Unit fixture departure 2026-12-20T07:30:00Z (08:30 Amsterdam), 75 min | 2026-12-20T10:30:00Z (14:30 Dubai), 460 min, arriving 18:10Z | `TestData` |
| Prices 89 / 159 / 329 EUR (AMS-LHR) | 2150.00 / 3550.00 / 10950.00 AED | any old route maps to its band |
| 178.00 (2 x Saver) / 298.00 (R4T8WN) | 4300.00 / 7100.00 | |
| `'EUR'` | `'AED'` | also in hand-written SQL inserts in tests |
| 9 airports, 32 flights, 96 fares; Flyway versions 1, 2, 3 | 13 airports, 651 flights, 1,953 fares; versions 1, 2, 3, 4 | `SeedMigrationTest` |
| User text "Amsterdam to London" | "Dubai to London" | London still maps LON -> LHR |

### Schema `assistant` after the switch (no migration there)

The assistant schema needs no migration, but two kinds of data name the old carrier: the vector store (chunks of the old knowledge documents) and the session tables (old conversations about AU flights, which the model would replay). The owner runs `make reset` once after the merge: it drops the database volume, so both schemas are recreated, V1 to V4 run, and the start-up ingestion fills the empty vector table with the new documents. Without a reset (for example on Railway later): run `make ingest` (it replaces each file's chunks) and either wait for the session purge (7 days) or delete `assistant.ai_session` rows by hand (events and index rows cascade).
