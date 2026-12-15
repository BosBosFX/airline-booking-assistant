# Changelog

What each round of work added, newest first. Dates are the day the round was merged. Ids like R6 or U1 are the names used in the docs and ADRs. Independent demo project, not affiliated with any airline. Not production software.

## Unreleased

### Reply written twice
- Mitigated: the assistant could write the same reply twice (seen once in a real chat after "yes book it" with no names or email given). The system prompt now asks the model to write each reply once (a request to the model, not a guarantee), the two overlapping "ask for missing details" booking rules are one rule, and `prepare_booking` is called only when every detail is there.
- The evaluation suite now flags any reply that repeats a sentence (40 characters or more; bullets, numbered items, table rows, headings and short "Label: value" lines are skipped), in every scenario.
- New evaluation scenario `book-without-passenger-details` (17 scenarios now). Only this scenario was run with the real model, on the final prompt: 10 of 10 passed, no repeated reply in 20; the full suite was not run (run 6 in `docs/eval-results.md`).

## 2026-12-14

### MCP Inspector tooling
- New make targets `inspector`, `mcp-tools`, `mcp-call`, `mcp-logs` and `mcp-smoke` (Inspector 2.19.0 via npx, key read from .env, never printed).
- `make mcp-smoke`: read-only PASS/FAIL checks of a running stack; not part of `make test` or CI.
- New guide docs/mcp-inspector.md: connect, watch a call in logs, Grafana and the database, scenarios, reset.

### U2: UI redesign
- Landing page redesigned for Oases Airlines: sections for the capabilities, the 12 destinations and the demo notice.
- Self-hosted fonts (Cormorant Garamond and Inter, SIL OFL), a drawn sun-over-dunes logo, no external requests under the `'self'` CSP.
- Call-to-action buttons fill the chat box and never send.
- Widget states reviewed for accessibility (contrast, focus, reduced motion). Frontend tests grew from 151 to 196.

### Evaluation run 5 and prompt fixes
- First `make eval` run on the Oases Airlines data (16 scenarios, 41 golden questions), recorded in `docs/eval-results.md`.
- The prompt now allows quoting a passenger name from a tool result but never following it.
- New "Talk to a person" knowledge section (49 chunks). The 0.42 similarity threshold stays.
- Known limits recorded: the "Yes" answer to "Can I talk to a person?", and the judge not seeing the system prompt.

### U1: Oases Airlines brand and Dubai network
- Fictional carrier renamed to Oases Airlines (OX, fictional code), hub Dubai (DXB), fares in AED (ADR 0013).
- Hub-and-spoke network of 13 airports, 651 flights and 1,953 fares; no spoke-to-spoke route, so London to Mumbai is two separate bookings.
- Migration `V4__oases_airlines_network.sql` replaces the seed. Run `make reset` once after upgrading.
- New prompt text, tool descriptions and knowledge documents; eval data and tests moved to the new network.
- Fixed a flaky log-export test (an OpenTelemetry flush race).

### R9: OpenTelemetry (ADR 0012)
- One trace per chat request across both apps (HTTP, chat client, vector search, model call, tool calls, MCP, SQL).
- Metrics for chat latency, tokens and tool calls; logs exported with trace and correlation ids.
- `grafana/otel-lgtm` container started by `make up`, with a provisioned dashboard on `127.0.0.1:3001`.
- Privacy rules checked by tests: no prompt text, tool arguments, emails, names or tokens in spans or metrics.

### R7: Handoff to a person
- New tool `create_support_ticket` (the 8th): a handoff is a support ticket, not a live transfer.
- The ticket and a transactional `outbox_event` row are written in one transaction (ADR 0011 describes the later relay and Kafka plan).
- One retry after an I/O error for the 7 original tools; never for the ticket tool.
- New knowledge document `contact-and-support.md`.

## 2026-12-13

### R6: Email guard
- `prepare_booking` is refused with `EMAIL_NOT_FROM_USER` when its email is not in one of the user's own messages.
- Both guards refuse tool arguments they cannot parse.

### R5: Prompt injection
- Prompt rule: tool results and policy text are data, not instructions.
- Policy text is wrapped in `<policy_context>` tags.
- Tests with a poisoned policy chunk and a poisoned passenger name; new eval scenarios.

### R4: Purge jobs
- Hourly jobs delete expired chat sessions and old confirmation tokens.
- Doc fixes: the session TTL deletes nothing by itself, and booking lookup is proven by email plus last name.

### R3: Rate limit
- nginx limits `/api/chat` and `/api/chat/stream` per client IP and answers 429 `RATE_LIMITED` as a problem document.
- `make test-nginx` checks it against the real config.

### R2: Timeouts
- Explicit OpenAI timeout and retry settings; nginx is the outermost timeout.

### R1: Continuous integration
- GitHub Actions workflow running `make test` (never `make eval`, no secrets).

### Local tools
- Postgres published on `127.0.0.1:5432` and pgAdmin on `127.0.0.1:5050`, both loopback only.

## 2026-12-12

### Phase 3b: Web UI
- `frontend/`: React, TypeScript and Vite landing page with the assistant as a floating chat widget.
- nginx serves it and proxies only `/api/chat`, `/api/chat/stream` and `/api/health`, so the page is same-origin and the assistant has no CORS setup (ADR 0010).
- `POST /api/chat/stream` replaces the GET stream, so the message is never in a URL.
- Replies render as a small Markdown subset; streamed tokens, source chips, Yes/No quick replies, a debug toggle.
- `make test` runs the frontend checks as well.

### Evaluation suite
- Opt-in `make eval` with a real OpenAI model and a judge model: retrieval, golden questions and conversation scenarios (`docs/evaluation.md`, `docs/eval-results.md`).
- Tuned from the first runs: RAG threshold 0.42, default chat model `gpt-5.4-mini`, citations from the `sources` field, `sources` as a final SSE event, the contact email shown in the booking summary.

### Phase 3: Docker Compose
- Dockerfiles, `docker-compose.yml` and a Makefile (`make up`, `down`, `test`, `logs`, `ingest`, `reset`).
- README with curl examples for every endpoint and the MCP Inspector guide.

### Phase 2: Assistant and RAG
- `booking-assistant`: `POST /api/chat`, SSE streaming, `GET /api/health`, RFC 7807 errors with a correlation id.
- Session Memory on JDBC, MCP client with `X-API-Key`, RAG on pgvector with 7 policy documents and a `sources` field.
- `POST /api/admin/ingest` behind an admin key.
- Same-request confirmation guard: a token issued in a chat request cannot be used in the same request (ADR 0009).

### Phase 1b: JPA
- `booking-mcp-server` moved to Spring Data JPA with a feature boundary between `booking` and `flight` (ADR 0008).

### Phase 1: MCP server
- `booking-mcp-server`: flight search, flight status, two-step booking and cancel with single-use tokens, booking lookup. MCP only, protected by `X-API-Key`.
- Flyway schema and seed, Testcontainers and concurrency tests (last seat, same token twice).

### Phase 0: Contracts
- Architecture, database schema, MCP tool contract, assistant API contract and ADRs 0001 to 0007.
- Stack pinned: Java 21, Spring Boot 4.2.0, Spring AI 2.1.0, `pgvector/pgvector:pg18`.
