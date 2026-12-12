# Progress log

Resume here. Status: TODO, IN PROGRESS, GATE (waiting for owner), DONE.

| Phase | Status | Notes |
|---|---|---|
| 0 Setup, decisions, contracts | GATE | Contracts drafted (architecture, db-schema, mcp-tools, OpenAPI, ADR 0001-0007). Waiting for owner review and the open questions |
| 1 MCP server (MCP tools + tests) | TODO | |
| 2 Assistant (chat, MCP client, RAG, tests) | TODO | |
| 3 Docker Compose E2E, docs, demo script | TODO | GATE: owner runs demo locally |
| 4 GitHub Actions + Railway | TODO | |
| 5 Ollama profile | TODO | |

## Decisions
- 2026-12-12 Stack pinned after checking Maven Central: Java 25 LTS, Spring Boot 4.2.0, Spring AI 2.1.0 (MCP SDK 2.2.0), pgvector/pgvector:pg18, springdoc 3.2.1, Testcontainers 2.0.5.
- 2026-12-12 Formatter: Spotless (google-java-format). One formatter only, no Checkstyle.
- 2026-12-12 MCP auth: a plain servlet filter checking an `X-API-Key` header with a constant-time compare, instead of the community mcp-server-security module (WIP). Easier to explain.

- 2026-12-12 Owner decisions: private GitHub repo `airline-booking-assistant`; neutral naming (`com.example.booking`, fictional carrier Aurora Air / AU); local folder to be renamed by the owner after this session.
- 2026-12-12 booking-mcp-server is **MCP only**: no REST API, no Swagger. A REST/SPA adapter is deferred (ADR). Option noted: a BFF in the assistant calling the MCP tools keeps the server private.
- 2026-12-12 No Swagger anywhere. MCP Inspector shows the tools; curl examples document the assistant.
- 2026-12-12 Memory: Spring AI 2.1 Session Memory with a JDBC repository (ChatMemory is deprecated in 2.1).
- 2026-12-12 Railway: assistant (public), mcp-server (private), one Postgres with a schema per app.
- 2026-12-12 Java 21 (owner's choice) instead of 25; JDK 21 is already installed locally. Spring AI 2.1 and MCP SDK 2.2 are Java 17 bytecode.

## Open questions
- OQ-1 `list_bookings_by_email` enumeration: recommended email + passenger last name (docs/architecture.md section 12).
- OQ-2 Cost/abuse of public /api/chat: recommended OpenAI budget cap now, per-IP limit in Phase 4.
- OQ-3 Seed dates drift: recommended re-seed before each demo.

## Log
- 2026-12-12 Phase 0: wrote CLAUDE.md, 8 agents, 6 skills, this file.
- 2026-12-12 Phase 0: architect wrote docs/architecture.md, db-schema.md, mcp-tools.md, api/assistant-openapi.yaml, adr/0001-0007. Spring AI 2.1.0 APIs verified against the docs and the v2.1.0 source (see architecture.md, API notes).
