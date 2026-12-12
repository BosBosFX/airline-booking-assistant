# RAG: policy questions from the knowledge documents

Aurora Air is fictional, and so are the documents. The assistant answers policy questions (baggage, fares, check-in, refunds, changes, special assistance, booking rules) from them and says "I don't know" when they do not answer. Flights, prices and bookings never come from here: they come from the MCP tools.

## Pieces

| Piece | Where |
|---|---|
| Documents | `booking-assistant/src/main/resources/knowledge/*.md` (7 files) |
| Ingestion | `KnowledgeIngestionService`: `MarkdownDocumentReader` (one piece per heading), `TokenTextSplitter` (600 tokens), a `[Source: file - Title - Section]` header on each chunk, delete the file's old chunks, `vectorStore.add` |
| Store | `PgVectorStore`, table `assistant.${table-name}` created by Flyway (V2), HNSW, cosine |
| Retrieval | `QuestionAnswerAdvisor`, top 4 chunks with similarity at least 0.45, template `prompts/rag.st` |
| Answer rules | `prompts/system.st`, "Policies" (answer only from the policy context, cite the file, say you do not know) |
| API | `POST /api/chat` returns `sources` (file, title, section); `POST /api/admin/ingest` re-ingests |

## Running it

Start-up ingestion fills an empty table by itself (`app.knowledge.ingest-on-startup`, default true). To refresh after editing a document, or after switching provider:

```
curl -s -X POST http://localhost:8080/api/admin/ingest -H "X-Admin-Key: $ADMIN_API_KEY"
# {"documents":7,"chunks":42,"vectorTable":"vector_store_openai"}
```

Without `ADMIN_API_KEY` set the endpoint answers 401 to everyone. Running it twice gives the same chunk count: each file's old chunks are deleted first, in the same transaction.

## Switching provider (config only)

Each embedding model has its own table and size, so vectors are never mixed. The profile file sets `spring.ai.vectorstore.pgvector.table-name` and `dimensions` (openai: `vector_store_openai`, 1536; ollama in Phase 5: `vector_store_ollama`, 768). A wrong size or a missing table stops the start-up (`schema-validation: true`). After switching, the new table is empty, so the first start fills it, or run the ingest call above.

## Known limits

- `app.rag.similarity-threshold` (0.45) is the architecture's starting value and has not been tuned with the real model. If real questions get "I don't know", lower it first (for example 0.3) and look at `sources` in the response.
- Every user message makes one embedding call, also "yes". That is the cost of not deciding in code which messages are policy questions.
- A file removed from `knowledge/` keeps its old chunks until the table is cleared by hand (ingestion only replaces the files that exist).
