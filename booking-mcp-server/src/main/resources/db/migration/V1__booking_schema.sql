-- Schema `booking` (docs/db-schema.md section 1).
-- Table names are unqualified on purpose: Flyway (spring.flyway.schemas=booking) and the
-- app (SET search_path TO booking) both put them in schema `booking`.
-- Timestamps are timestamptz (instants); local times are computed with airport.time_zone.

CREATE TABLE airport (
    code         char(3)      PRIMARY KEY CHECK (code ~ '^[A-Z]{3}$'),
    name         varchar(100) NOT NULL,
    city         varchar(100) NOT NULL,
    country_code char(2)      NOT NULL,
    time_zone    varchar(64)  NOT NULL            -- IANA id, e.g. Europe/Amsterdam
);

CREATE TABLE flight (
    id            bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    flight_number varchar(6)  NOT NULL CHECK (flight_number ~ '^AU[0-9]{1,4}$'),
    origin        char(3)     NOT NULL REFERENCES airport (code),
    destination   char(3)     NOT NULL REFERENCES airport (code),
    departure_time timestamptz NOT NULL,
    arrival_time   timestamptz NOT NULL,
    status        varchar(16) NOT NULL DEFAULT 'SCHEDULED'
                  CHECK (status IN ('SCHEDULED', 'DELAYED', 'DEPARTED', 'ARRIVED', 'CANCELLED')),
    delay_minutes integer     NOT NULL DEFAULT 0 CHECK (delay_minutes >= 0),
    CHECK (origin <> destination),
    CHECK (arrival_time > departure_time),
    UNIQUE (flight_number, departure_time)
);

CREATE INDEX flight_route_departure_idx ON flight (origin, destination, departure_time);

-- One row per fare class of a flight; each class has its own seat inventory.
CREATE TABLE fare (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    flight_id       bigint        NOT NULL REFERENCES flight (id),
    fare_class      varchar(20)   NOT NULL
                    CHECK (fare_class IN ('ECONOMY_SAVER', 'ECONOMY_FLEX', 'BUSINESS')),
    price_amount    numeric(10,2) NOT NULL CHECK (price_amount > 0),   -- per passenger, taxes included
    currency        char(3)       NOT NULL DEFAULT 'EUR',
    refundable      boolean       NOT NULL,
    seats_total     integer       NOT NULL CHECK (seats_total >= 0),
    seats_available integer       NOT NULL,
    -- Second safety net behind the conditional UPDATE in confirm_booking: no overselling.
    CHECK (seats_available BETWEEN 0 AND seats_total),
    UNIQUE (flight_id, fare_class)
);

CREATE TABLE booking (
    id              bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    reference       char(6)       NOT NULL UNIQUE
                    CHECK (reference ~ '^[A-HJ-NP-Z2-9]{6}$'),          -- no 0/O/1/I
    fare_id         bigint        NOT NULL REFERENCES fare (id),        -- the flight comes via the fare
    contact_email   varchar(254)  NOT NULL CHECK (contact_email = lower(contact_email)),
    passenger_count smallint      NOT NULL CHECK (passenger_count BETWEEN 1 AND 6),
    total_amount    numeric(10,2) NOT NULL,                             -- the price quoted at prepare time
    currency        char(3)       NOT NULL,
    status          varchar(16)   NOT NULL CHECK (status IN ('CONFIRMED', 'CANCELLED')),
    refund_amount   numeric(10,2),                                      -- NULL until cancelled
    created_at      timestamptz   NOT NULL,
    cancelled_at    timestamptz,
    CHECK ((status = 'CANCELLED') = (cancelled_at IS NOT NULL))
);

CREATE INDEX booking_contact_email_idx ON booking (contact_email);

CREATE TABLE passenger (
    id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    booking_id bigint      NOT NULL REFERENCES booking (id) ON DELETE CASCADE,
    position   smallint    NOT NULL,                                    -- 1-based order
    first_name varchar(50) NOT NULL,
    last_name  varchar(50) NOT NULL,
    UNIQUE (booking_id, position)
);

-- Single-use tokens for the two-step book and cancel flows.
CREATE TABLE confirmation_token (
    token           varchar(64)   PRIMARY KEY,                          -- 32 random bytes, base64url
    action          varchar(10)   NOT NULL CHECK (action IN ('BOOK', 'CANCEL')),
    fare_id         bigint        REFERENCES fare (id),                 -- required for BOOK
    booking_id      bigint        REFERENCES booking (id),              -- CANCEL: target; BOOK: set when used
    contact_email   varchar(254),                                       -- BOOK only, lower-case
    passengers      jsonb,                                              -- BOOK only, a snapshot never queried
    passenger_count smallint,                                           -- BOOK only
    quoted_amount   numeric(10,2) NOT NULL,                             -- BOOK = total price, CANCEL = refund
    currency        char(3)       NOT NULL,
    created_at      timestamptz   NOT NULL,
    expires_at      timestamptz   NOT NULL,
    used_at         timestamptz,
    CHECK (action <> 'BOOK' OR (fare_id IS NOT NULL AND contact_email IS NOT NULL
                                AND passengers IS NOT NULL AND passenger_count IS NOT NULL)),
    CHECK (action <> 'CANCEL' OR booking_id IS NOT NULL),
    -- A used BOOK token always points to its booking, which makes confirm idempotent.
    CHECK (action <> 'BOOK' OR used_at IS NULL OR booking_id IS NOT NULL)
);
