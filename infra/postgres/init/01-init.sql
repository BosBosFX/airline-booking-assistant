-- One-time init, run by the postgres image (docker-entrypoint-initdb.d) as the superuser,
-- against the database named in POSTGRES_DB (airline). Runs only on an empty data directory.
--
-- Passwords are read from the container environment with psql's \getenv (psql 15+), so no
-- secret is in git and no shell wrapper is needed. Set BOOKING_DB_PASSWORD and
-- ASSISTANT_DB_PASSWORD on the postgres container (compose does this from .env).
-- On Railway, run this file by hand with psql and the same two variables exported.

\getenv booking_pw BOOKING_DB_PASSWORD
\getenv assistant_pw ASSISTANT_DB_PASSWORD

-- Fail closed: stop if a password variable is not set, instead of creating a role without one.
\if :{?booking_pw}
\else
  DO $$ BEGIN RAISE EXCEPTION 'BOOKING_DB_PASSWORD is not set'; END $$;
\endif
\if :{?assistant_pw}
\else
  DO $$ BEGIN RAISE EXCEPTION 'ASSISTANT_DB_PASSWORD is not set'; END $$;
\endif

-- Needs superuser. Lives in schema public; the assistant puts public on its search_path.
CREATE EXTENSION IF NOT EXISTS vector;

CREATE ROLE booking_app   LOGIN PASSWORD :'booking_pw';
CREATE ROLE assistant_app LOGIN PASSWORD :'assistant_pw';

-- Each app owns its schema and creates its tables (Flyway) there.
CREATE SCHEMA booking   AUTHORIZATION booking_app;
CREATE SCHEMA assistant AUTHORIZATION assistant_app;

-- No cross-access: each schema is closed to PUBLIC and to the other app's role.
REVOKE ALL ON SCHEMA booking   FROM PUBLIC;
REVOKE ALL ON SCHEMA assistant FROM PUBLIC;
REVOKE ALL ON SCHEMA booking   FROM assistant_app;
REVOKE ALL ON SCHEMA assistant FROM booking_app;
