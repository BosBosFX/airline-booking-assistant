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

## 1. Schema `booking` (V1__booking_schema.sql; V3 adds `support_ticket` and `outbox_event`)

### airport
| Column | Type | Constraints |
|---|---|---|
| code | `char(3)` | PK, `CHECK (code ~ '^[A-Z]{3}$')` |
| name | `varchar(100)` | NOT NULL |
| city | `varchar(100)` | NOT NULL |
| country_code | `char(2)` | NOT NULL |
| time_zone | `varchar(64)` | NOT NULL, IANA id, e.g. `Europe/Amsterdam` |

### flight
| Column | Type | Constraints |
|---|---|---|
| id | `bigint GENERATED ALWAYS AS IDENTITY` | PK |
| flight_number | `varchar(6)` | NOT NULL, `CHECK (flight_number ~ '^AU[0-9]{1,4}$')` |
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
| currency | `char(3)` | NOT NULL DEFAULT `'EUR'` |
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
 "bookingReference":"K7Q2ZP","summary":"Jane needs a wheelchair from check-in to the gate for her flight AU101 on 2026-12-17.",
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

## 3. Seed data plan (booking V2__seed_demo_data.sql)

Dates are relative to the migration date: `((CURRENT_DATE + day_offset) + time 'HH:MM') AT TIME ZONE origin.time_zone`, and arrival = departure + block time. Flights are inserted from a `VALUES` list (flight number, origin, destination, day offset, local time, minutes). Fares are inserted with `INSERT ... SELECT` from flights cross-joined with the 3 fare classes and a per-route price list. The data drifts as days pass, so re-seed before a demo (`make reset`); see open question 3 in architecture.md.

**Airports (9):** AMS (hub, Europe/Amsterdam), LHR (Europe/London), CDG (Europe/Paris), FRA (Europe/Berlin), MAD (Europe/Madrid), FCO (Europe/Rome), CPH (Europe/Copenhagen), DUB (Europe/Dublin), JFK (America/New_York). Real airport codes, fictional carrier.

**Flights (32, offsets 0 to +30 in the origin airport's local date):**
| Flight | Route | Local dep | Block | Days (offset from today) | Count |
|---|---|---|---|---|---|
| AU101 | AMS-LHR | 08:30 | 75 min | 0, +1, +2, +3, +5, +7, +10, +14, +21, +28 | 10 |
| AU102 | LHR-AMS | 18:00 | 70 min | +1, +6, +8, +15, +22 | 5 |
| AU201 | AMS-CDG | 09:15 | 80 min | 0, +3, +9, +16, +30 | 5 |
| AU202 | CDG-AMS | 17:40 | 80 min | +4, +17 | 2 |
| AU301 | AMS-FRA | 07:50 | 70 min | +2, +12 | 2 |
| AU302 | FRA-AMS | 19:10 | 70 min | +4, +18 | 2 |
| AU401 | AMS-MAD | 10:05 | 160 min | +19 | 1 |
| AU501 | AMS-FCO | 11:20 | 145 min | +8 | 1 |
| AU601 | AMS-CPH | 13:00 | 80 min | +11 | 1 |
| AU701 | AMS-DUB | 14:30 | 95 min | +25 | 1 |
| AU901 | AMS-JFK | 12:00 | 500 min | +14 | 1 |
| AU902 | JFK-AMS | 18:30 | 435 min | +21 | 1 |

Each flight has all 3 fare classes (96 fares). Today (offset 0) has two flights: AU101 and AU201.

**Status demo cases:** AU101 today is `DELAYED` by 45 min; AU201 today is `CANCELLED`. The rest are `SCHEDULED`.

**Fares (per passenger, EUR; Saver / Flex / Business; same price in both directions):** AMS-LHR 89 / 159 / 329; AMS-CDG 79 / 149 / 299; AMS-FRA 85 / 155 / 310; MAD and FCO 119 / 199 / 449; CPH and DUB 99 / 169 / 359; JFK 399 / 699 / 2190. Seats: Saver 6, Flex 8, Business 4.
**Inventory demo cases (AU101, Amsterdam local date):** day +2: Saver `seats_available = 0` (sold out). day +3: Business `seats_available = 1` (2 passengers get `NOT_ENOUGH_SEATS`).

**Sample bookings** (fictional people, `example.com` emails; seats already decremented):
| Ref | Flight | Fare | Passengers | Email |
|---|---|---|---|---|
| K7Q2ZP | AU101 day +5 | ECONOMY_SAVER (non-refundable) | Jane Doe | jane.doe@example.com |
| P9X3LM | AU102 day +6 | ECONOMY_FLEX (refundable) | Jane Doe | jane.doe@example.com |
| R4T8WN | AU201 day +3 | ECONOMY_FLEX | John Roe, Mary Roe | john.roe@example.com |

These cover `get_booking`, `list_bookings_by_email` (Jane has two), cancel with refund 0 (K7Q2ZP) and cancel with a full refund (P9X3LM).
