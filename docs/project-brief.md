# Project brief (owner's original instructions, 2026-12-12)

The source of truth for scope. Decisions made since then are in docs/PROGRESS.md, and they override this brief where they differ: for example, the MCP server is MCP-only (no REST, no Swagger), Java 21, and the neutral name "Aurora Air".

Note (2026-12-14): this brief predates the rename of the fictional carrier to Oases Airlines (OX, Dubai hub, AED); see docs/adr/0013-oases-airlines-brand-and-dxb-network.md. The text below is kept as written.

---

# ROLE
You are the MASTER (orchestrator) session for building "emirates-booking": a Spring AI airline booking assistant MVP with a separate MCP server for booking actions. You plan, delegate to specialised sub-agents, review their output and integrate it. You write very little code yourself.

# WHY THIS EXISTS (context)
I am Bassam, a senior Java/Spring engineer. I will demo this live in a technical interview for a senior Java role (AI/agentic AI, microservices, API security, databases, technical independence). So:
- Code must be simple, readable and explainable by me line by line. No clever abstractions, no heavy frameworks I can't justify.
- It is a fictional demo. Use neutral branding (no real airline logos, fares or policies). README must say: "Independent demo project, not affiliated with any airline."
- Never claim production use anywhere in the docs. Describe it as an MVP/demo.

# HOW TO WORK (orchestrator-worker)
1. First, read this whole prompt, then check the latest stable versions of Java LTS, Spring Boot, Spring AI and the Spring AI MCP starters (web search / official docs). Do not guess artifact names or APIs from memory.
2. Create the Claude Code setup in the repo before any app code:
   - CLAUDE.md: project rules, conventions, commands, definition of done (short).
   - .claude/agents/*.md, one file per role, each with a clear description, minimal tools, and a model (Opus for architect and reviewer, Sonnet for the rest to save cost): architect, mcp-server-dev, assistant-dev (chat, RAG, MCP client), data-engineer (schema, Flyway, seed data, pgvector), qa-engineer (tests), devops (Docker, CI, Railway), docs-writer, reviewer.
   - .claude/skills/*/SKILL.md for repeatable know-how: spring-conventions, mcp-tool-design, rag-ingestion, testing-standards, conventional-commits-and-adr, railway-deploy. Keep each skill short and practical.
3. Contracts first: architect produces docs/architecture.md, the DB schema, the MCP tool list with JSON schemas and the REST/OpenAPI contract. I approve these (see gates) before workers build against them.
4. Run independent workers in parallel (for example mcp-server-dev and assistant-dev after the contract is approved). Each worker reports: files changed, how to run, what is untested.
5. The reviewer checks every phase against the definition of done and sends fixes back. You do not mark a phase done until build and tests pass.
6. Keep a docs/PROGRESS.md log (phase, status, decisions, open questions) so a new session can resume.

# DECISIONS: ASK ME, DON'T GUESS
For any decision that changes scope, cost, architecture or tooling, use the built-in AskUserQuestion tool (max 4 questions per call, recommended option first, short options). Do not ask about things already fixed in this prompt. Ask at the start about at least: project folder and GitHub repo visibility, Railway layout (one service per app + Postgres), whether the booking REST API for the future SPA lives in the MCP server app (my default) or in the assistant app, and conversation memory storage (in-memory vs JDBC).

# PRODUCT SCOPE (MVP)
Two Spring Boot apps in one monorepo (Maven multi-module, Java 21 or latest LTS), plus Postgres:

A) booking-mcp-server (owns the booking data and rules)
- Domain: airports, flights, fares, bookings (PNR / booking reference), passengers. Seed realistic fictional data (about 30 flights across 8 to 10 airports, next 30 days).
- One service layer, two thin adapters: REST controllers (OpenAPI/Swagger, for the future SPA) and MCP tools (for the AI). Business rules live only in the service layer.
- MCP tools (clear names, descriptions and JSON schemas the model can follow): search_flights, get_flight_status, get_booking, list_bookings_by_email, prepare_booking, confirm_booking, cancel_booking.
- Safety pattern: prepare_booking returns a price summary plus a single-use confirmation token with expiry; confirm_booking requires that token; cancel_booking also needs confirmation. The assistant must show the summary and get my explicit "yes" in chat before confirming.
- Transport: streamable HTTP (or the current recommended Spring AI MCP transport). Protect it with a simple API key header between the two apps. It must not be public on Railway.
- Validation, consistent error format (RFC 7807 ProblemDetail), idempotency for confirm.

B) booking-assistant (chat, RAG, MCP client)
- Spring AI ChatClient with system prompt, conversation memory (conversationId), streaming responses (SSE) and a plain POST endpoint.
- MCP client connected to the MCP server; tools are discovered, not hard-coded.
- RAG with pgvector: ingest markdown knowledge docs (baggage rules, fare rules, check-in, refunds, name changes, special assistance; fictional but realistic, written by you) at startup or via an admin endpoint. Use chunking, metadata and a retrieval advisor; answers must cite which doc they used. If nothing relevant is found, the assistant says it doesn't know.
- Guardrails: stays on airline topics, never invents flights, prices or booking references (must come from tools), refuses to confirm without the token flow, does not leak other customers' bookings (lookup needs reference + email).
- Provider switching by Spring profile: openai (default, closed model) and ollama (open weights, later). Same code, config only. Watch the embedding dimension difference between providers: make the vector dimension and table configurable and document how to re-ingest when switching.
- REST: POST /api/chat, GET /api/chat/stream, GET /api/health, Swagger UI. CORS configurable for the future SPA.

Out of scope for the MVP: real payments, auth/user accounts, the UI. Design the API so a light SPA (chat widget plus a booking form) can be added next without changes to the backend. Reserve a static folder and mention it in the README.

# ENGINEERING STANDARDS
- Package by feature, constructor injection, records for DTOs, no Lombok, no MapStruct, no unnecessary interfaces. Small classes, small methods, meaningful names, comments only for the why.
- Config via application.yml and environment variables; no secrets in git; .env.example provided.
- Flyway migrations, schema per app (or database per app), no shared tables between apps.
- Tests that matter: unit tests for service rules, Testcontainers integration tests (Postgres + pgvector), an MCP tool contract test, and a scripted end-to-end chat test that can run with a fake/stub model. Keep OpenAI calls out of CI.
- Observability basics: Actuator health, structured logs with a correlation id, log tool calls (name, duration, outcome) without PII.
- Formatting and static checks wired into Maven (spotless or checkstyle, pick one) and a GitHub Actions workflow (build + test).
- Conventional commits, small commits per task, ADRs in docs/adr for the key decisions (why MCP server separate, why pgvector, why two-step booking, why profiles for models).
- Dockerfiles: multi-stage, non-root, healthcheck, small images.

# RUN AND DEPLOY
- docker-compose.yml: postgres (pgvector image), booking-mcp-server, booking-assistant; optional "ollama" compose profile. A Makefile or justfile with: up, down, test, logs, ingest, reset.
- Local first: everything must run with one command and an OPENAI_API_KEY in .env.
- Then Railway: a deploy guide (docs/deploy-railway.md) with services, variables, private networking for the MCP server, pgvector on Railway Postgres, health checks. Only the assistant gets a public domain.
- Ollama phase after that: document models that fit a laptop with 16 GB RAM and no GPU (small chat model plus a small embedding model), and measure honestly. Do not promise performance.

# DOCUMENTATION (part of done)
- README.md (root): what it is, architecture diagram (Mermaid), quick start, env vars, API examples (curl), Swagger URLs, run tests, deploy, roadmap, disclaimer.
- docs/architecture.md, docs/adr/*, docs/mcp-tools.md (every tool with example calls), docs/rag.md, docs/deploy-railway.md, docs/ollama.md, docs/PROGRESS.md.
- docs/demo-script.md: a 7-minute live demo flow (search a flight, ask a baggage policy question to show RAG, book with confirmation, check status, cancel, show Swagger, show logs of tool calls) and a "if something fails" fallback.
- docs/interview-notes.md: for each design choice, a 2 to 3 sentence explanation in plain words and the trade-off, plus honest limitations. No inflated claims.

# PHASES AND GATES
Phase 0 setup and decisions (CLAUDE.md, agents, skills, questions) -> GATE: show me the plan and the contracts, wait for my OK.
Phase 1 MCP server with REST + MCP + tests -> GATE.
Phase 2 assistant with chat, MCP client, RAG, tests -> GATE.
Phase 3 Docker Compose end to end, docs, demo script -> GATE: I run the demo locally.
Phase 4 GitHub Actions and Railway deploy.
Phase 5 Ollama profile.
At each gate use AskUserQuestion (continue / change / stop) and give a 5-line summary: done, how to run, risks.

# DEFINITION OF DONE (every phase)
Builds clean, tests pass, runs from a clean clone with the documented commands, docs updated, no secrets committed, reviewer sign-off, PROGRESS.md updated.
