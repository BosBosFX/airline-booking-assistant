# Database schema

One Postgres 18 database `airline` (image `pgvector/pgvector:pg18`) with two schemas. Each app owns its schema, has its own DB user and runs its own Flyway migrations. No table is shared, and no app reads the other's schema.

| Schema | Owner user | Used by | Flyway history table |
|---|---|---|---|
| `booking` | `booking_app` | booking-mcp-server | `booking.flyway_schema_history` |
| `assistant` | `assistant_app` | booking-assistant | `assistant.flyway_schema_history` |

## 0. One-time init (superuser)

Run once by the Postgres superuser: by compose as `docker-entrypoint-initdb.d/00-init.sql`, by hand with psql on Railway. Passwords come from env vars, never from git.

```sql
CREATE EXTENSION IF NOT EXISTS vector;            -- lives in schema public; needs superuser
CREATE ROLE booking_app   LOGIN PASSWORD '...';
CREATE ROLE assistant_app LOGIN PASSWORD '...';
CREATE SCHEMA booking   AUTHORIZATION booking_app;
CREATE SCHEMA assistant AUTHORIZATION assistant_app;
```

- `search_path` is set per app through `spring.datasource.hikari.connection-init-sql`: `SET search_path TO booking` for the server, and `SET search_path TO assistant, public` for the assistant (`public` holds the `vector` type and operators). SQL in the code uses unqualified table names.
- Tests (Testcontainers) connect as the container's superuser. A test init script creates the `vector` extension, and Flyway creates the schema (`spring.flyway.schemas`).
- Timestamps are `timestamptz` (instants). Local times are computed with `airport.time_zone`.

## 1. Schema `booking` (V1__booking_schema.sql)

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
The reference is 6 random characters from `SecureRandom`. On a unique-constraint clash the service retries up to 3 times.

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

Tokens are stored as plain values: short-lived, single-use, never logged. Hashing them (SHA-256) is the production step; it is listed, not built. Expired tokens are not cleaned up (fine for a demo).

### Seat consistency and idempotency (`confirm_booking`)

One `@Transactional` service method, READ COMMITTED (the Postgres default):

1. `UPDATE confirmation_token SET used_at = :now WHERE token = :t AND action = 'BOOK' AND used_at IS NULL AND expires_at > :now`
   - 1 row: continue.
   - 0 rows: read the token. Unknown or wrong action: `TOKEN_INVALID`. `used_at` is set: return the booking in `booking_id` (**idempotent**, even after expiry). Otherwise: `TOKEN_EXPIRED`.
   - Two concurrent confirms: the second `UPDATE` waits for the first one's row lock, re-checks `used_at IS NULL` after the commit, matches 0 rows and then returns the same booking.
2. Check the flight is still bookable (not cancelled, departure > now + cutoff), else `FLIGHT_NOT_BOOKABLE` (rollback).
3. `UPDATE fare SET seats_available = seats_available - :count WHERE id = :fareId AND seats_available >= :count`
   - 0 rows: throw `NOT_ENOUGH_SEATS`. The transaction rolls back, so the token stays unused. **This conditional update is what prevents overselling**: the check and the decrement are one atomic statement. The `CHECK (seats_available >= 0)` is a second safety net.
4. Insert `booking` (status CONFIRMED, `total_amount = quoted_amount`) and the `passenger` rows.
5. `UPDATE confirmation_token SET booking_id = :bookingId WHERE token = :t`.

Cancel (call with a token) works the same way. Mark the CANCEL token used (same conditional update). Then run `UPDATE booking SET status='CANCELLED', cancelled_at=:now, refund_amount=:quoted WHERE id=:id AND status='CONFIRMED'`: 0 rows means another call already cancelled it, so return the cancelled booking. Then give the seats back with `UPDATE fare SET seats_available = seats_available + :count WHERE id = :fareId`.

## 2. Schema `assistant`

### Session memory (V1__session_memory.sql)

A verbatim copy of `org/springframework/ai/session/jdbc/schema-postgresql.sql` from `spring-ai-session-jdbc` 2.1.0. `spring.ai.session.repository.jdbc.initialize-schema: never`. The names are unqualified and land in `assistant` through `search_path`. Postgres folds them to lower case. We own the DDL, but Spring AI owns the data.

| Table | Columns (types as in the script) | Notes |
|---|---|---|
| `ai_session` | `id varchar(255) PK`, `created_at timestamp`, `expires_at timestamp`, `metadata text`, `event_version bigint default 0` | index on `expires_at`; `id` = our `conversationId` |
| `ai_session_index` | `session_id`, `attr_name`, `attr_value`; PK `(session_id, attr_name)` | FK -> ai_session ON DELETE CASCADE |
| `ai_session_event` | `seq bigint identity`, `id varchar(255) PK`, `session_id`, `"timestamp"`, `event_type varchar(64)`, `message_type varchar(20)`, `message_content text`, `payload text`, `synthetic boolean`, `metadata text` | FK -> ai_session ON DELETE CASCADE; indexes `(session_id, seq)`, `(session_id, event_type, seq)` |

On a Spring AI upgrade, diff the script and add a new migration if it changed.

### Vector store (V2__vector_store.sql)

One table per model profile, so vectors from different embedding models never mix. Columns follow the Spring AI pgvector docs. `gen_random_uuid()` is built into Postgres, so no `uuid-ossp` extension is needed.

```sql
CREATE TABLE vector_store_openai (
  id        uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  content   text,
  metadata  json,
  embedding vector(1536)            -- text-embedding-3-small
);
CREATE INDEX vector_store_openai_hnsw ON vector_store_openai USING hnsw (embedding vector_cosine_ops);

CREATE TABLE vector_store_ollama (
  id        uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  content   text,
  metadata  json,
  embedding vector(768)             -- assumed nomic-embed-text; confirmed in Phase 5
);
CREATE INDEX vector_store_ollama_hnsw ON vector_store_ollama USING hnsw (embedding vector_cosine_ops);
```

- The app selects its table with `spring.ai.vectorstore.pgvector.table-name` and `dimensions`, both set per profile. `schema-validation: true` fails fast if the table is missing.
- Why not Flyway placeholders: a versioned migration runs once per database, so a placeholder-driven table would exist only for the profile that ran first. A new model means a new migration that adds its table.
- Metadata per chunk: `{"source":"baggage.md","title":"Baggage","section":"Cabin baggage"}`. Re-ingest deletes `source == '<file>'` first (`VectorStore.delete(String filterExpression)`).

## 3. Seed data plan (booking V2__seed_demo_data.sql)

Dates are relative to the migration date: `((CURRENT_DATE + day_offset) + time 'HH:MM') AT TIME ZONE origin.time_zone`, and arrival = departure + block time. Flights are inserted from a `VALUES` list (flight number, origin, destination, day offset, local time, minutes). Fares are inserted with `INSERT ... SELECT` from flights cross-joined with the 3 fare classes and a per-route price list. The data drifts as days pass, so re-seed before a demo (`make reset`); see open question 3 in architecture.md.

**Airports (9):** AMS (hub, Europe/Amsterdam), LHR (Europe/London), CDG (Europe/Paris), FRA (Europe/Berlin), MAD (Europe/Madrid), FCO (Europe/Rome), CPH (Europe/Copenhagen), DUB (Europe/Dublin), JFK (America/New_York). Real airport codes, fictional carrier.

**Flights (32):**
| Flight | Route | Local dep | Block | Days (offset from today) | Count |
|---|---|---|---|---|---|
| AU101 | AMS-LHR | 08:30 | 75 min | 0..+7 | 8 |
| AU102 | LHR-AMS | 18:00 | 70 min | +1..+7 | 7 |
| AU201 | AMS-CDG | 09:15 | 80 min | 0, +1, +3, +5 | 4 |
| AU202 | CDG-AMS | 17:40 | 80 min | +1, +3, +5 | 3 |
| AU301 / AU302 | AMS-FRA / FRA-AMS | 07:50 / 19:10 | 70 min | +2, +4 | 4 |
| AU401 | AMS-MAD | 10:05 | 160 min | +6 | 1 |
| AU501 | AMS-FCO | 11:20 | 145 min | +8 | 1 |
| AU601 | AMS-CPH | 13:00 | 80 min | +10 | 1 |
| AU701 | AMS-DUB | 14:30 | 95 min | +12 | 1 |
| AU901 / AU902 | AMS-JFK / JFK-AMS | 12:00 / 18:30 | 500 / 435 min | +14 | 2 |

**Status demo cases:** AU101 today is `DELAYED` by 45 min; AU201 today is `CANCELLED`. The rest are `SCHEDULED`.

**Fares (per passenger, EUR; Saver / Flex / Business):** AMS-LHR 89 / 159 / 329; AMS-CDG 79 / 149 / 299; AMS-FRA 85 / 155 / 310; MAD and FCO 119 / 199 / 449; CPH and DUB 99 / 169 / 359; JFK 399 / 699 / 2190. Seats: Saver 6, Flex 8, Business 4.
**Inventory demo cases:** AU101 on day +2: Saver `seats_available = 0` (sold out). AU101 on day +3: Business `seats_available = 1` (2 passengers get `NOT_ENOUGH_SEATS`).

**Sample bookings** (fictional people, `example.com` emails; seats already decremented):
| Ref | Flight | Fare | Passengers | Email |
|---|---|---|---|---|
| K7Q2ZP | AU101 day +5 | ECONOMY_SAVER (non-refundable) | Jane Doe | jane.doe@example.com |
| P9X3LM | AU102 day +6 | ECONOMY_FLEX (refundable) | Jane Doe | jane.doe@example.com |
| R4T8WN | AU201 day +3 | ECONOMY_FLEX | John Roe, Mary Roe | john.roe@example.com |

These cover `get_booking`, `list_bookings_by_email` (Jane has two), cancel with refund 0 (K7Q2ZP) and cancel with a full refund (P9X3LM).
