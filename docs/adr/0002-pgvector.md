# 0002. pgvector in the existing Postgres for RAG
Date: 2026-12-12   Status: Accepted

## Context
RAG needs a vector store for about seven short policy docs. We already run Postgres for bookings and memory, and the demo must stay cheap and easy to run locally and on Railway.

## Decision
Use pgvector (image `pgvector/pgvector:pg18`) with Spring AI's `PgVectorStore`, in the `assistant` schema. One table per embedding profile (`vector_store_openai` 1536 dims, `vector_store_ollama` 768 dims), created by Flyway, HNSW index, cosine distance. The table name and dimensions come from config.

## Alternatives
- A dedicated vector DB (Qdrant, Chroma): one more service to run and explain, for a few dozen chunks.
- An in-memory `SimpleVectorStore`: lost on restart and not how a real app would work.

## Consequences
One database to back up and operate. The `vector` extension must be created once by a superuser (init script). Switching the embedding model means re-ingesting into that profile's table.
