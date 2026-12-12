# 0004. Model provider chosen by Spring profile
Date: 2026-12-12   Status: Accepted

## Context
The demo runs on OpenAI now and should run on a local Ollama later, and CI must never call OpenAI. Embedding models have different dimensions, so their vectors must never be mixed.

## Decision
Spring profiles `openai` (default via `spring.profiles.default`) and `ollama`. Each profile sets `spring.ai.model.chat`, `spring.ai.model.embedding`, the model names, and `spring.ai.vectorstore.pgvector.table-name` / `dimensions` (its own table). Tests set both model selectors to `none` and register stub `ChatModel` / `EmbeddingModel` beans.

## Alternatives
- One shared vector table with re-ingest on every switch: easy to corrupt with mixed dimensions.
- Provider chosen in code (`@ConditionalOnProperty` beans): more code than the built-in `spring.ai.model.*` selectors.

## Consequences
Switching provider means a profile change plus `make ingest`. Each new embedding model needs a Flyway migration for its table. Tool-calling quality differs by model and is checked again in Phase 5. The default chat model is `gpt-5.4-mini` (the model the evaluation ran with; `gpt-5-mini` is not available to every key), and `OPENAI_CHAT_MODEL` overrides it. Only the opt-in `make eval` suite (docs/evaluation.md) talks to the real provider outside a running app; it is not part of the default build or of CI.
