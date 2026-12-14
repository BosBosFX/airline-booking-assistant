# Airline booking assistant (MVP demo)

Independent demo project, not affiliated with any airline. Fictional data, neutral branding, never described as production software.

Two Spring Boot apps in one Maven multi-module repo, a frontend SPA, plus Postgres:
- `booking-mcp-server`: owns booking data and rules. **MCP only** (no REST API, no Swagger): one service layer plus thin `@McpTool` adapters. Private network only; protected by an `X-API-Key` header.
- `booking-assistant`: Spring AI ChatClient, Session Memory (JDBC), RAG on pgvector, MCP client. The only public backend app: `POST /api/chat`, `POST /api/chat/stream` (SSE, same JSON body), `GET /api/health`. No Swagger; endpoints are documented with curl in the README, and MCP tools are shown with the MCP Inspector.
- `frontend/`: React + TypeScript + Vite SPA (own npm project, not a Maven module): a landing page for the fictional carrier with the assistant as a floating widget. An nginx container serves it and proxies only `/api/chat`, `/api/chat/stream` and `/api/health` to booking-assistant (same origin, no CORS). Contract: docs/ui.md, ADR 0010.
- One Postgres with schema per app (`booking`, `assistant`) and a separate DB user per app.
- Package root `com.example.booking`. Fictional carrier **Oases Airlines (OX, fictional code)**, hub Dubai (DXB), fares in AED. Repo name `airline-booking-assistant`.

The owner must be able to explain every line in a live interview. **Simple beats clever.**

## Pinned stack (verified on Maven Central, 2026-12-12)
| Item | Version |
|---|---|
| Java | 21 (owner's choice; local JDK at /usr/lib/jvm/java-21-openjdk-amd64; Spring AI 2.1 / MCP SDK 2.2 are Java 17 bytecode) |
| Spring Boot | 4.2.0 (Jackson 3, modular starters, e.g. `spring-boot-starter-flyway`, `spring-boot-starter-webmvc`) |
| Spring AI BOM | 2.1.0 (built against Boot 4.2.0; MCP Java SDK 2.2.0) |
| Testcontainers | 2.0.5 (managed by Boot) |
| Spotless Maven plugin | 3.12.0 |
| Postgres image | `pgvector/pgvector:pg18` |

Verified Spring AI 2.1 facts (do not use older names from memory):
- MCP server: `spring-ai-starter-mcp-server-webmvc`, `spring.ai.mcp.server.protocol` = STREAMABLE | STATELESS (SSE is deprecated; MODERN is the 2026-07-28 spec, too new for us). Endpoint `/mcp`. Tools via `@McpTool` / `@McpToolParam`.
- MCP client: `spring-ai-starter-mcp-client`, `spring.ai.mcp.client.streamable-http.connections.<name>.url`. Tools reach ChatClient through the auto-configured `ToolCallbackProvider`. MCP transports are unauthenticated by default, so we add our own API-key check.
- RAG: `QuestionAnswerAdvisor` is in `spring-ai-vector-store-advisor` (renamed in 2.0). `RetrievalAugmentationAdvisor` is in `spring-ai-rag`.
- Memory: `ChatMemory` / `MessageChatMemoryAdvisor` are **deprecated in 2.1**. We use Session Memory with JDBC (`spring-ai-starter-model-session-jdbc`, `spring-ai-session-advisor`). Read https://docs.spring.io/spring-ai/reference/api/session.html before coding it.
- pgvector: `spring.ai.vectorstore.pgvector.initialize-schema` defaults to false; `dimensions` and `table-name` must be set from config.
- OpenAI starter uses `openai-java`; option keys dropped the `.options` segment. Check the docs before writing them.
When unsure, read https://docs.spring.io/spring-ai/reference/ for the version in use. Do not guess.

## Pinned frontend stack (verified on the npm registry, nodejs.org, nginx.org, 2026-12-12; full list in ADR 0010)
| Item | Version |
|---|---|
| Node | 26.15.0 (LTS; `.nvmrc`, build image `node:26.15.0-alpine`) |
| React | 19.3.1 |
| TypeScript | 6.0.3 (not 7: typescript-eslint 8.75.0 supports `<6.1.0`) |
| Vite / Vitest | 8.4.2 / 5.1.2 |
| ESLint / typescript-eslint | 10.17.0 / 8.75.0 |
| nginx | `nginx:1.30.9-alpine`, run as non-root |

Exact versions only (`save-exact`), `package-lock.json` committed. Frontend rules: the frontend-conventions skill.

## Conventions
- Package by feature (`flight`, `booking`, `chat`, `knowledge`, ...), not by layer.
- Constructor injection only. Records for DTOs. No Lombok, no MapStruct, no interface with a single implementation.
- Business rules live only in services. Controllers and MCP tools are thin adapters that call the service.
- Errors: the assistant's REST API uses RFC 7807 `ProblemDetail`. MCP tools return a model-readable error (`code` + `message`) using the same error codes.
- Config via `application.yml` plus environment variables. Secrets never go in git; keep `.env.example` current.
- Flyway migrations. Each app has its own schema and owns its tables; no shared tables.
- Logs: a correlation id in MDC, and tool calls logged as name, duration and outcome. Never log PII (emails, names, tokens).
- Comments explain the why, never the what.
- Conventional commits, one small commit per task. ADRs go in `docs/adr/NNNN-title.md`.

## Commands
```
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64   # system default java is 17
export DOCKER_HOST=unix:///var/run/docker.sock        # for tests and eval (Testcontainers). The active Docker Desktop context is often stopped; the system engine works. The compose stack may run on Docker Desktop instead: env -u DOCKER_HOST DOCKER_CONTEXT=desktop-linux make up (DOCKER_HOST overrides DOCKER_CONTEXT; see README)
./mvnw verify                          # format check + build + all tests except the opt-in eval (needs Docker for Testcontainers)
./mvnw spotless:apply                  # format
./mvnw -pl booking-mcp-server spring-boot:run
cd frontend && npm ci && npm run dev   # http://localhost:5173, /api proxied to the assistant on :8080
cd frontend && npm run lint && npm run typecheck && npm test && npm run build
make test                              # ./mvnw verify + the frontend lint, typecheck, tests and build
make up | down | test | logs | ingest | reset   # make up: UI on http://localhost:3000, assistant on :8080
make eval                              # opt-in real-model evaluation: needs OPENAI_API_KEY in .env, costs money (~430k chat tokens, ~5 min), judge gpt-5.4; see docs/evaluation.md
```

## Resuming in a new session
When the owner says "continue" (or similar): read docs/project-brief.md (original scope), then docs/PROGRESS.md (decisions that override the brief, the current phase, what's next), then act as the master orchestrator from the current phase. Check `git status` and `git log` for uncommitted or partial worker output first. Owner decisions recorded in PROGRESS.md are final; do not re-ask them.

## Workflow (orchestrator + workers)
- The master session plans, delegates to `.claude/agents/*` and integrates. Workers build against approved contracts in `docs/` only.
- Phases and gates are tracked in `docs/PROGRESS.md`. Update it at the end of every task.
- Every worker reports: files changed, how to run, what is untested.

## Definition of done (every phase)
`make test` is green (`./mvnw verify` plus the frontend checks); it runs from a clean clone with the documented commands; docs are updated; no secrets are committed; the reviewer signs off; PROGRESS.md is updated.
