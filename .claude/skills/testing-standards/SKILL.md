---
name: testing-standards
description: What and how to test in this repo - unit, Testcontainers integration, MCP contract, stub-model E2E. Use when writing or reviewing tests.
---
# Testing standards

- **Unit** (JUnit 5 + AssertJ, plain `new`, no Spring context): service rules such as seat availability, token expiry (fixed `Clock`), token reuse, idempotent confirm, cancel rules, reference + email check.
- **Integration** (`@SpringBootTest` + Testcontainers `pgvector/pgvector:pg18` via `@ServiceConnection`): Flyway migrations apply, repositories work, and the assistant's REST endpoints return the right status and ProblemDetail body.
- **MCP contract:** start the server on a random port, connect a real MCP client, assert the tool names, required params and that a happy-path call works. Include the API key, and assert that a missing key returns 401.
- **E2E chat:** the assistant with a scripted stub `ChatModel` (returns predetermined tool calls and text) and a stub `EmbeddingModel`. Covers search, booking with confirm and the RAG "don't know" path. No network and no OpenAI.
- Names say behaviour: `confirmWithExpiredTokenIsRejected()`.
- No sleeps; use Clock or Awaitility. No `@Disabled` without an issue reference in a code comment.
- **Real-server ITs** (`*IT`, failsafe): the assistant with the stub model against the real server jar and one Testcontainers pgvector container (`-pl booking-mcp-server,booking-assistant verify` builds the jar first; `-am` does not, the server is not a Maven dependency).
- Docker engines: Testcontainers uses `DOCKER_HOST` (for example the system engine when Docker Desktop is also installed and its engine is stopped). The compose stack is separate and may run on Docker Desktop.
- **Frontend:** Vitest + React Testing Library in jsdom with a mocked streaming `fetch`: no network and no real model. Run by `make test` and `make test-frontend` (the latter is `npm ci`, lint, typecheck, test and `npm run build`). The nginx config has no automated test; it is checked by hand with `make up`.
- `./mvnw verify` runs every Maven test except the opt-in `eval`-tagged suite (real OpenAI, `make eval`, docs/evaluation.md); Docker must be available. No test in the default build calls a real LLM.
