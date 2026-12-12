-- Runs once as the container's superuser, before Flyway. In production infra/postgres/init/01-init.sql
-- does this; the assistant's own user is not allowed to create extensions.
CREATE EXTENSION IF NOT EXISTS vector;
