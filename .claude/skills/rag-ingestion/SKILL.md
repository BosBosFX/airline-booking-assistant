---
name: rag-ingestion
description: How knowledge docs are written, chunked, embedded into pgvector and retrieved with citations in booking-assistant. Use when touching knowledge docs, ingestion, retrieval or the embedding config.
---
# RAG ingestion

**Docs:** `booking-assistant/src/main/resources/knowledge/*.md`. Fictional but realistic policies, one topic per file (baggage, fare-rules, check-in, refunds, name-changes, special-assistance). Use H2 headings per sub-topic.

**Pipeline:** MarkdownDocumentReader, then TokenTextSplitter (about 400 to 800 tokens, small overlap), then add metadata, then `vectorStore.add`.
- Metadata on each chunk: `source` (file name), `title` (doc title), `section` (heading).
- Idempotent: delete existing chunks for a `source` before re-adding (filter expression on metadata), so re-running ingest never duplicates.
- Triggers: on startup when the table is empty, plus `POST /api/admin/ingest` (protected by an `X-Admin-Key` header).

**Retrieval:** a QuestionAnswerAdvisor or RetrievalAugmentationAdvisor with topK about 4 and a tuned similarity threshold. The prompt tells the model to cite `source`, and to say it does not know when the context is empty. Verify against the Spring AI 2.1 RAG docs.

**Provider switch:** embedding dimensions differ (for example OpenAI text-embedding-3-small is 1536 and many Ollama embedding models are 768/1024). Dimension and table name come from config (`spring.ai.vectorstore.pgvector.dimensions`, `table-name`). Each profile uses its own table, so switching never mixes vectors. After switching: `make ingest`. Document this in docs/rag.md.
