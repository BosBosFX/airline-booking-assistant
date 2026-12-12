---
name: rag-ingestion
description: How knowledge docs are written, chunked, embedded into pgvector and retrieved with citations in booking-assistant. Use when touching knowledge docs, ingestion, retrieval or the embedding config.
---
# RAG ingestion

**Docs:** `booking-assistant/src/main/resources/knowledge/*.md`. Fictional but realistic policies, one topic per file (baggage, fare-rules, booking-rules, refunds-and-cancellation, check-in, changes-and-name-corrections, special-assistance). Start with an H1 title and one intro paragraph, then H2 headings per sub-topic. **Each section is one paragraph or one bullet list**: `MarkdownDocumentReader` joins the paragraphs of a section without a space (a test fails on "word.Next"). Keep the facts consistent with the booking server (Saver non-refundable, Flex and Business fully refundable, 2 h cutoff, 1 to 6 passengers, 10 minute offer); `KnowledgeIngestionServiceTest` checks the main ones. Never copy a real airline's policies or wording.

**Pipeline:** MarkdownDocumentReader, then TokenTextSplitter (600 tokens, overlap 40, as in `KnowledgeIngestionService`), then add metadata, then `vectorStore.add`.
- Metadata on each chunk: `source` (file name), `title` (doc title), `section` (heading).
- Idempotent: delete existing chunks for a `source` before re-adding (filter expression on metadata), so re-running ingest never duplicates.
- Triggers: on startup when the table is empty, plus `POST /api/admin/ingest` (protected by an `X-Admin-Key` header).

**Retrieval:** `QuestionAnswerAdvisor` (decided in architecture.md) with `app.rag.top-k` 4 and `app.rag.similarity-threshold` 0.42 (tuned with `make eval`, see docs/rag.md), our template in `prompts/rag.st`. The prompt tells the model to say it does not know when the context is empty; it does not require an in-text citation, because the citation is the `sources` field. `sources` in the API response come from `QuestionAnswerAdvisor.RETRIEVED_DOCUMENTS`; the stream sends them as a final `sources` event (after the `token` events, before `done`). The threshold is tuned on our small question set and the OpenAI embedding model only: after changing documents, questions or the embedding model, run `make eval` and re-tune (docs/rag.md).

**Provider switch:** embedding dimensions differ (for example OpenAI text-embedding-3-small is 1536 and many Ollama embedding models are 768/1024). Dimension and table name come from config (`spring.ai.vectorstore.pgvector.dimensions`, `table-name`). Each profile uses its own table, so switching never mixes vectors. After switching: `make ingest`. See docs/rag.md.
