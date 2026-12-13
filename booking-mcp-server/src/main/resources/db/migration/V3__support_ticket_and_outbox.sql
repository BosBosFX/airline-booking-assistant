-- Support tickets and a generic transactional outbox (docs/db-schema.md, review item R7).
-- Table names are unqualified on purpose, like V1: Flyway and the app both use schema `booking`.

CREATE TABLE support_ticket (
    id                bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    reference         char(8)       NOT NULL UNIQUE
                      CHECK (reference ~ '^T-[A-HJ-NP-Z2-9]{6}$'),     -- same alphabet as booking.reference
    category          varchar(20)   NOT NULL
                      CHECK (category IN ('HUMAN_REQUEST', 'COMPLAINT', 'SPECIAL_ASSISTANCE',
                                          'REFUND_DISPUTE', 'OTHER')),
    contact_email     varchar(254)  NOT NULL CHECK (contact_email = lower(contact_email)),
    name              varchar(100),
    -- No foreign key: the reference is not checked and may be wrong. A ticket is a request, not
    -- an authorisation.
    booking_reference varchar(20),
    summary           varchar(1000) NOT NULL CHECK (summary <> ''),
    status            varchar(16)   NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN')),
    created_at        timestamptz   NOT NULL
);

-- Written in the same transaction as the business change; nothing reads it before Phase K
-- (ADR 0011), so published_at, attempts and last_error stay at their defaults for now.
CREATE TABLE outbox_event (
    id             uuid         PRIMARY KEY DEFAULT gen_random_uuid(),  -- the event id consumers deduplicate on
    aggregate_type varchar(50)  NOT NULL,
    aggregate_id   varchar(64)  NOT NULL,
    event_type     varchar(100) NOT NULL,
    event_version  integer      NOT NULL CHECK (event_version >= 1),
    payload        jsonb        NOT NULL,
    created_at     timestamptz  NOT NULL,
    published_at   timestamptz,
    attempts       integer      NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    last_error     text
);

-- For the future relay's "oldest unpublished first"; published rows leave the index.
CREATE INDEX outbox_event_unpublished_idx ON outbox_event (created_at) WHERE published_at IS NULL;
