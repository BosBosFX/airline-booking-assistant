-- pgvector tables for Spring AI 2.1 PgVectorStore (one table per embedding model profile).
-- Layout from PgVectorStore.initializeSchema() at v2.1.0:
--   https://github.com/spring-projects/spring-ai/blob/v2.1.0/vector-stores/spring-ai-pgvector-store/src/main/java/org/springframework/ai/vectorstore/pgvector/PgVectorStore.java
--   columns id uuid PK, content text, metadata json, embedding public.vector(n);
--   index "USING hnsw (embedding public.vector_cosine_ops)" for COSINE_DISTANCE (the default distance).
-- We own the DDL instead (spring.ai.vectorstore.pgvector.initialize-schema is false), so the app
-- user needs no DDL rights at runtime and schema-validation: true fails fast if a table is missing.
--
-- The "vector" extension is NOT created here: it needs a superuser and is created once by
-- infra/postgres/init/01-init.sql (tests create it in their own init step). It lives in schema
-- public. The type and operator class are written as public.vector / public.vector_cosine_ops
-- because Flyway may run migrations with search_path set to "assistant" only. At runtime the
-- assistant's search_path includes public (see docs/db-schema.md section 0).
--
-- The id default is gen_random_uuid() (built into Postgres 13+), so uuid-ossp is not needed.
-- PgVectorStore always sends the id itself; the default only helps manual inserts.
--
-- Switching the embedding model to one with different dimensions (see docs/db-schema.md):
--   Never edit an applied migration (Flyway checksum). Add a NEW migration (V3__...) that creates
--   vector_store_<profile> with the new size and its HNSW index, in the same form as below, then set
--   spring.ai.vectorstore.pgvector.table-name and .dimensions to match and re-ingest (make ingest).
--   To re-create an existing table with another size, the new migration must DROP TABLE it first:
--   an embedding column cannot be re-typed to another size, so the vectors are re-ingested anyway.

-- OpenAI text-embedding-3-small: 1536 dimensions.
CREATE TABLE vector_store_openai (
    id        uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    content   text,
    metadata  json,
    embedding public.vector(1536)
);

CREATE INDEX vector_store_openai_hnsw
    ON vector_store_openai USING hnsw (embedding public.vector_cosine_ops);

-- Ollama: 768 dimensions assumed for nomic-embed-text, to be confirmed in Phase 5.
CREATE TABLE vector_store_ollama (
    id        uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    content   text,
    metadata  json,
    embedding public.vector(768)
);

CREATE INDEX vector_store_ollama_hnsw
    ON vector_store_ollama USING hnsw (embedding public.vector_cosine_ops);
