# Progress log

Resume here. Status: TODO, IN PROGRESS, GATE (waiting for owner), DONE.

| Phase | Status | Notes |
|---|---|---|
| 0 Setup, decisions, contracts | DONE | Contracts approved by owner 2026-12-12 |
| 1 MCP server (MCP tools + tests) | DONE | Reviewer PASS, 161 tests green. Owner paused at Gate 1 |
| 1b JPA refactor (owner review of Phase 1) | DONE | PR #1 merged (07caf40), 238 tests green |
| 2 Assistant (chat, MCP client, RAG, tests) | IN PROGRESS | Branch `phase-2-assistant`. 2a DONE (chat + SSE, Session Memory, MCP client, errors, CORS). 2b DONE (RAG: 7 knowledge docs, ingestion, QuestionAnswerAdvisor, sources, admin ingest, SSE correlation id). Next: reviewer re-check of the fix round, then PR / Gate 2 |
| 3 Docker Compose E2E, docs, demo script | TODO | GATE: owner runs demo locally. Includes: README with the curl documentation (chat, stream, ingest, health), a Makefile with `make up/down/test/logs/ingest/reset` (`make ingest` = `curl -X POST -H "X-Admin-Key: $ADMIN_API_KEY" .../api/admin/ingest`) |
| 4 GitHub Actions + Railway | TODO | |
| 5 Ollama profile | TODO | |

## Decisions
- 2026-12-12 Stack pinned after checking Maven Central: Spring Boot 4.2.0, Spring AI 2.1.0 (MCP SDK 2.2.0), pgvector/pgvector:pg18, Testcontainers 2.0.5. (Java 25 and springdoc were superseded by later decisions: Java 21, no Swagger.)
- 2026-12-12 Formatter: Spotless (google-java-format). One formatter only, no Checkstyle.
- 2026-12-12 MCP auth: a plain servlet filter checking an `X-API-Key` header with a constant-time compare, instead of the community mcp-server-security module (WIP). Easier to explain.

- 2026-12-12 Owner decisions: private GitHub repo `airline-booking-assistant`; neutral naming (`com.example.booking`, fictional carrier Aurora Air / AU); local folder to be renamed by the owner after this session.
- 2026-12-12 booking-mcp-server is **MCP only**: no REST API, no Swagger. A REST/SPA adapter is deferred (ADR). Option noted: a BFF in the assistant calling the MCP tools keeps the server private.
- 2026-12-12 No Swagger anywhere. MCP Inspector shows the tools; curl examples document the assistant.
- 2026-12-12 Memory: Spring AI 2.1 Session Memory with a JDBC repository (ChatMemory is deprecated in 2.1).
- 2026-12-12 Railway: assistant (public), mcp-server (private), one Postgres with a schema per app.
- 2026-12-12 Java 21 (owner's choice) instead of 25; JDK 21 is already installed locally. Spring AI 2.1 and MCP SDK 2.2 are Java 17 bytecode.

- 2026-12-12 Gate 0: contracts approved. list_bookings_by_email needs email + passenger last name; seed covers 30 days and is re-seeded before demos; OpenAI budget cap now, per-IP rate limit in Phase 4.

- 2026-12-12 Workflow: one branch and PR per phase; reviewer agent + owner review before merge. Phase 1 was committed to main before this rule.
- 2026-12-12 Owner review of Phase 1: switch booking-mcp-server to Spring Data JPA (ADR 0008) and enforce the booking -> flight boundary (package-private repositories; booking uses FlightService only). Package by feature stays.

## Open questions
- (none; OQ-1 to OQ-3 resolved at Gate 0, see Decisions)

## Log
- 2026-12-12 Phase 0: wrote CLAUDE.md, 8 agents, 6 skills, this file.
- 2026-12-12 Phase 0: architect wrote docs/architecture.md, db-schema.md, mcp-tools.md, api/assistant-openapi.yaml, adr/0001-0007. Spring AI 2.1.0 APIs verified against the docs and the v2.1.0 source (see architecture.md, API notes).
- 2026-12-12 Gate 0 passed. Phase 1 started.
- 2026-12-12 Phase 1: data-engineer wrote V1 schema, V2 seed (32 flights, 9 airports, offsets 0..+30; demo bookings K7Q2ZP and P9X3LM for jane.doe@example.com / Doe, R4T8WN for john.roe@example.com / Roe) and infra/postgres/init/01-init.sql (verified by hand with psql on pg18).
- 2026-12-12 Phase 1: mcp-server-dev wrote the parent pom, Maven wrapper 3.9.16, Spotless and the server code; 96 unit tests green. Contract fixes: confirm locks the token row (FOR UPDATE) and marks it used at the end; the SDK-generated schemas have no pattern/format/min/max, so those limits are enforced in the services.
- 2026-12-12 Env note: Docker Desktop context is stopped; use DOCKER_HOST=unix:///var/run/docker.sock.
- 2026-12-12 Phase 1: qa-engineer added Testcontainers integration tests, concurrency tests (same-token race, last-seat race; a mutation check showed that removing FOR UPDATE breaks them) and an MCP contract test. 161 tests green, no production bug found.
- 2026-12-12 Phase 1: reviewer verdict FIX. Blocker: the Postgres error DETAIL put emails into logs (fix: logServerErrorDetail=false). Should-fix: max-passengers config vs the DB CHECK (made a constant 6), and doc drift. Nits: Inputs package, flight lookup LIMIT 1, search limit after filtering, unused validation starter, cancelResult factories, .env.example. Fixes sent to mcp-server-dev.
- 2026-12-12 Phase 1: all fixes applied. Reviewer re-check PASS (blocker re-tested on a running jar: no emails or names in the logs). Gate 1 presented to owner.
- 2026-12-12 Owner chose to pause at Gate 1 (folder rename to airline-booking-assistant planned). Resume: confirm with the owner, then start Phase 2.
- 2026-12-12 Phase 1b: architect wrote ADR 0008 and updated architecture.md, db-schema.md, the ADR 0003 note and the spring-conventions skill. mcp-server-dev did the JPA refactor (entities, package-private Spring Data repositories, locked booking read as first load in the confirming cancel). qa-engineer added the concurrent-cancel test (mutation check: removing the lock releases seats twice) and JPA mapping tests. Reviewer FIX: the first confirm/cancel returned nanosecond timestamps vs microseconds stored; fixed by ticking the Clock at 1 µs. Reviewer re-check PASS, 238 tests green.
- 2026-12-12 Phase 2a: assistant-dev built the booking-assistant module on `phase-2-assistant`: POST /api/chat, GET /api/chat/stream (SSE), /api/health, ProblemDetail errors with contract codes, correlation id filter, CORS, Session Memory (JDBC, compaction, 7 day TTL), MCP client over streamable HTTP with X-API-Key and X-Correlation-Id, tool call log line. 58 assistant tests (stub ChatModel, fake MCP server, Testcontainers) plus the 238 server tests, `./mvnw verify` green with no OpenAI key and no MCP server. Manual run against the real MCP server and a fake OpenAI endpoint: all 7 tools discovered, correlation id reaches the server, 503 when the server dies. Findings: the model needs today's date in the system prompt (added); streaming tool calls carry no correlation id (known limit); the OpenAI starter needs the image/moderation/audio models switched off; `initialized: false` so the assistant starts while the MCP server is down. Doc fixes in architecture.md (sections 5-9, 11) and assistant-openapi.yaml.
- 2026-12-12 Phase 2b: assistant-dev added RAG to booking-assistant: 7 fictional knowledge documents consistent with the booking server, `KnowledgeIngestionService` (MarkdownDocumentReader + TokenTextSplitter, `[Source: ...]` header per chunk, delete-then-add in one transaction), start-up ingestion when the table is empty, `POST /api/admin/ingest` behind `AdminKeyFilter` (fail closed), `QuestionAnswerAdvisor` with our own template, `sources` in ChatResponse, pgvector with `schema-validation` and table/dimensions per profile. Fixed the SSE correlation id limit from 2a (the tool wrapper restores the id captured on the request thread). 95 assistant tests; manual run against real pgvector as `assistant_app` worked. Not done: the 0.45 threshold is untuned (no OpenAI key here). New docs/rag.md.
- 2026-12-12 Phase 2 tests: qa-engineer added scripted E2E tests against the real booking-mcp-server (`*IT` in booking-assistant, run by failsafe: server jar as a child JVM, one pgvector container initialised by infra/postgres/init/01-init.sql, assistant as `assistant_app`, server as `booking_app`), Session Memory compaction tests, SSE client-abort tests, an open-tool-call recovery test. 102 assistant surefire tests + 19 `*IT` + 238 server tests, `./mvnw clean verify` green without OpenAI. Known gap: a prompt-injected model that calls confirm right after prepare in the same turn is not blocked (see architecture.md section 5), and no test pins it.
- 2026-12-12 Phase 2 review: reviewer verdict FIX. Blocker: `AdminKeyFilter` checked the raw URI, so `/api/%61dmin/ingest`, `/api/admin;x=1/ingest` and `/api;x/admin/ingest` reached the ingest controller without the key (502 from the embedding provider). Fixed by an MVC `AdminKeyInterceptor` on `/api/admin/**` (same matcher as the routing) that throws `AdminUnauthorizedException`; a RANDOM_PORT test sends the raw paths with java.net.http and asserts 401 and zero embedding calls; re-run against the built jar with no admin key: all four paths 401. Should-fix and nits: SSE log lines carry the correlation id, abort test waits for the stored events, `RealMcpServer.close()` destroys gracefully then forcibly, `./mvnw -pl booking-assistant -am verify` documented as the single-module command, `LoggingToolCallbackProvider` renamed `McpToolCallbacks` and it always sets the request id and restores the previous one, error `instance` no longer double-encoded, RAG template in architecture.md now points to `prompts/rag.st`. `env -u OPENAI_API_KEY ./mvnw clean verify` green: 238 server tests, 109 assistant unit/integration tests, 19 real-server ITs. Phase 3 now lists a README with the curl docs and a Makefile with `make ingest`.
