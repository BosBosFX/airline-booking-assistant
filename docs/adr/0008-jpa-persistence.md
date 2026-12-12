# 0008. Spring Data JPA for booking-mcp-server persistence
Date: 2026-12-12   Status: Accepted (replaces the `JdbcClient` choice in architecture.md section 6)

## Context
Phase 1 used `JdbcClient` with hand-written SQL and internal row records. The owner wants Spring Data JPA (Hibernate) because it is the industry default and is expected in interviews. Phase 1 also coupled the features: `booking.BookingRepository` built its SQL from `flight.FlightRepository`'s column list and row mapper, and `BookingServiceTest` mocked `FlightRepository`. Flyway V1/V2 are applied and must not change. The concurrency guarantees (no oversell, single-use tokens, one cancel) must stay.

## Decision
- `spring-boot-starter-data-jpa` (Hibernate 7.4 and Spring Data JPA 4.2, managed by Boot 4.2.0). Flyway still owns the schema: `spring.jpa.hibernate.ddl-auto=none`. `spring.jpa.open-in-view=false`.
- **Entities** replace the row records: `flight` has `Airport`, `Flight` and `Fare`; `booking` has `Booking`, `Passenger` and `ConfirmationToken`. Boot's snake_case naming gives the column names; `@Column` is used only where a name differs. The tool DTOs stay records. **Entities never leave the service layer**: services build records inside the transaction, so lazy loading never runs outside one.
- **Repositories** are package-private Spring Data interfaces. This is the accepted exception to "no interface with a single implementation", because we write no implementation.
- **Feature boundary**: dependencies go `booking -> flight` only, through `FlightService`. `booking` may hold flight entities (`Booking -> Fare`), but it cannot reach flight repositories because they are package-private. `BookingServiceTest` mocks `FlightService`.
- **Queries**: derived queries and JPQL. `@EntityGraph` or join fetch load booking -> fare -> flight -> airports in one query. Exception: the locked booking read in cancel loads them lazily afterwards. Native SQL is used only for the two "departs on this local date" lookups, because JPQL has no `AT TIME ZONE`.
- **Concurrency**:
  - Seats: one JPQL `@Modifying` conditional update (`... where id = :id and seatsAvailable >= :n`; 1 row = success). It runs without `clearAutomatically`, which would detach the locked token. The DB `CHECK` is the safety net.
  - Token: `@Lock(PESSIMISTIC_WRITE)` read (Postgres: `for no key update`).
  - Cancel: the confirming call reads the booking with `@Lock(PESSIMISTIC_WRITE)`, which replaces the conditional `UPDATE ... WHERE status='CONFIRMED'`. Lock order: booking, then token.
  - Reference: `existsByReference` (up to 3 tries), then persist. The `UNIQUE` constraint is the safety net.
  - Services are `@Transactional(readOnly = true)` at class level; write methods are `@Transactional`.

## Alternatives
- Keep `JdbcClient`: explicit SQL and no hidden behavior. The owner rejected it because JPA is the expected default.
- Spring Data JDBC: a middle ground, but less common and still a new set of rules to learn.
- Optimistic locking (`@Version`): needs a new column, a new migration and retry handling.
- `ddl-auto=validate`: the schema uses `char(n)`, `smallint` and `jsonb`, so the entities would need extra type hints. The Testcontainers tests catch drift instead.

## Consequences
- Less mapping code, but the persistence context adds rules that the owner must be able to explain:
  - A locked read must be the **first** load of that row in the transaction. Hibernate returns an entity that is already loaded without refreshing it, so a second cancel could see a stale `CONFIRMED`.
  - The bulk seat update bypasses loaded `Fare` objects, so their `seatsAvailable` is stale. `Fare` has no setters, so it is never dirty and never writes that stale value back.
  - Locked reads need a write transaction. Postgres rejects `FOR UPDATE` in a `READ ONLY` transaction.
  - `save()` on a token (assigned id) runs `merge`, which adds one `SELECT`. Accepted.
  - A check-then-insert race on the reference needs two equal random references (32^6 space) at the same moment and fails only that confirm. Accepted for a demo.
- The server `Clock` ticks at 1 microsecond (`Clock.tick(Clock.systemUTC(), 1 µs)`): `timestamptz` keeps microseconds, and without it the first confirm or cancel returned nanosecond instants that differed from the stored (and later read) values. Found by the reviewer; the same instant is now returned and stored.
- Hibernate SQL and bind-parameter logging stay off, because bind values contain emails and names.
- Schema drift between entities and migrations shows up in integration tests, not at startup.
