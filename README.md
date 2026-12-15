# Airline booking assistant (demo)

[![CI](https://github.com/BosBosFX/airline-booking-assistant/actions/workflows/ci.yml/badge.svg)](https://github.com/BosBosFX/airline-booking-assistant/actions/workflows/ci.yml) [![License: MIT](https://img.shields.io/badge/license-MIT-green.svg)](LICENSE) ![Java 21](https://img.shields.io/badge/Java-21-blue) ![Spring Boot 4.2](https://img.shields.io/badge/Spring%20Boot-4.2-brightgreen) ![Spring AI 2.1](https://img.shields.io/badge/Spring%20AI-2.1-brightgreen) ![MCP](https://img.shields.io/badge/MCP-server%20and%20client-purple) ![pgvector](https://img.shields.io/badge/pgvector-RAG-blue)

A Spring AI chat assistant that searches flights, answers policy questions with sources (pgvector RAG) and books in two steps through a separate MCP server. Docker Compose, OpenTelemetry and Grafana included.

Independent demo project, not affiliated with any airline. Not production software.

**Oases Airlines (OX)** is a made-up airline with a hub in Dubai (DXB) and fares in AED. Every flight, price, policy and person in this repo is fictional, and `OX` is used only as a fictional code (ADR 0013). Airports and cities are real; the schedule and the fares are invented. This is an MVP demo, not production software. It has no real users.

The demo network is hub and spoke: DXB and 12 other airports (LHR, CDG, FRA, CAI, RUH, BOM, DEL, BKK, SIN, SYD, JFK, JNB). Every flight starts or ends in Dubai, so there is no flight from London to Mumbai; that trip is two separate bookings (the assistant says so). The schedule and prices are in [docs/db-schema.md](docs/db-schema.md) section 3.

## What it is

A chat assistant that can:

- search flights and check flight status,
- answer policy questions (baggage, fares, refunds, ...) from documents, and say which file it used,
- book and cancel, always in two steps: the assistant shows a summary, the user answers yes in a new message, then it acts,
- hand a request to a person: when the user asks for one, or for a complaint or a case the tools and policies cannot settle, the assistant offers a support ticket (see [Handoff to a person](#handoff-to-a-person)).

It is two Spring Boot apps, one Postgres and a small web page (React behind nginx) that talks to the assistant. Java 21, Spring Boot 4.2.0, Spring AI 2.1.0.

| Part | Role | Who can reach it |
|---|---|---|
| `frontend` | Landing page for Oases Airlines with the assistant as a chat widget. nginx serves the files and forwards `/api/chat`, `/api/chat/stream` and `/api/health` to the assistant | Compose publishes it on `127.0.0.1:3000` only (no login; nginx limits the chat per IP, see [Rate limit](#rate-limit)) |
| `booking-assistant` | Chat API, conversation memory, RAG, MCP client | Public app, port 8080. Compose publishes it on `127.0.0.1` only (no login, and no rate limit on this port: the limit is in nginx) |
| `booking-mcp-server` | Owns flights and bookings, applies the booking rules, stores support tickets, exposes 8 MCP tools. MCP only: no REST API, no Swagger | Private network, needs an `X-API-Key` header |
| Postgres 18 + pgvector | One database `airline`, schema `booking` and schema `assistant`, one DB user per app | Published on `127.0.0.1:5432` only (local tools) |

## Try it in 2 minutes

You need Docker with Compose, an OpenAI API key and `make`. The 2 minutes assume the images are built: the first `make up` builds them and takes several minutes.

```bash
cp .env.example .env
# Edit .env: set POSTGRES_PASSWORD, BOOKING_DB_PASSWORD, ASSISTANT_DB_PASSWORD,
# MCP_API_KEY, ADMIN_API_KEY and OPENAI_API_KEY.
make up
```

Open http://localhost:3000, click the "Assistant" bubble (bottom right) and try:

1. `Find flights from Dubai to London tomorrow`
2. `How many cabin bags can I bring?`
3. `Show my bookings. My email is jane.doe@example.com and my last name is Doe.`

When you are done: `make down`. More detail is in [Quick start](#quick-start).

## Architecture

```mermaid
flowchart LR
  browser([browser]) -->|"http://localhost:3000"| fe["frontend<br/>(nginx, 3000)"]
  fe -->|"POST /api/chat/stream<br/>(same origin, proxied)"| chat
  curl([curl]) -->|"POST /api/chat<br/>POST /api/chat/stream"| chat

  subgraph A["booking-assistant (public, 8080)"]
    chat[ChatClient]
    mem[Session Memory]
    rag[RAG advisor]
    mcpc[MCP client]
    chat --> mem
    chat --> rag
    chat --> mcpc
  end

  subgraph S["booking-mcp-server (private, 8081)"]
    tools["8 MCP tools at /mcp"] --> svc["FlightService, BookingService and SupportTicketService<br/>(all the rules)"]
  end

  subgraph D["Postgres 18 + pgvector"]
    sa[(schema assistant<br/>sessions, vectors)]
    sb[(schema booking<br/>flights, bookings, tickets, outbox)]
  end

  mcpc -->|"streamable HTTP<br/>X-API-Key, X-Correlation-Id"| tools
  mem --> sa
  rag --> sa
  svc --> sb
  chat -->|chat and embeddings| llm[(OpenAI)]
```

More diagrams (search and book, RAG, cancel) are in [docs/architecture.md](docs/architecture.md).

## Quick start

You need Docker with the compose plugin. For real chat answers you need an OpenAI API key. Without one the stack still starts, but chat and ingest answer `502 MODEL_UNAVAILABLE`.

```bash
cp .env.example .env
# Edit .env: set POSTGRES_PASSWORD, BOOKING_DB_PASSWORD, ASSISTANT_DB_PASSWORD,
# MCP_API_KEY, ADMIN_API_KEY and OPENAI_API_KEY.
make up        # builds the images (the frontend too) and starts everything; returns when all services are healthy
make ingest    # loads the policy documents into the vector store
curl -s http://localhost:8080/api/health
```

Then open http://localhost:3000 and click the "Assistant" bubble (bottom right). The ports are all published on `127.0.0.1` only, so only your machine can reach them:

| URL | What |
|---|---|
| http://localhost:3000 | The web page and widget (nginx) |
| http://localhost:8080 | The assistant API (curl, `make ingest`) |
| http://localhost:8081/mcp | The MCP server (MCP Inspector, needs `X-API-Key`) |
| `localhost:5432` | Postgres, database `airline` (psql or a GUI tool such as DBeaver) |
| http://localhost:5050 | pgAdmin, already connected to the `airline` database (no pgAdmin login; Postgres asks for `POSTGRES_PASSWORD`) |
| http://localhost:3001 | Grafana (container `otel-lgtm`): the "Oases Airlines assistant (demo)" dashboard, the traces and the logs. No login (anonymous admin, loopback only). See [Observability](#observability). The image is about 960 MB to pull (3.8 GB on disk) and the container used about 830 MiB after warm-up; telemetry is lost on `make down` |

`make up` does not need Node: the frontend is built inside Docker. Node is only needed for `make test` and for local frontend work.

On one developer laptop a warm `make up` took about 35 seconds and the first build several minutes. These are not benchmarks.

Two Docker engines on one machine (for example Docker Desktop next to the system engine): they are separate, and each has its own containers and volumes.

- The stack (`make up`, `logs`, `down`, `reset`) runs on the engine the `docker` CLI points to. To use Docker Desktop: `env -u DOCKER_HOST DOCKER_CONTEXT=desktop-linux make up`. `DOCKER_HOST` overrides `DOCKER_CONTEXT`, so keep it unset for these commands. Use the same `env -u DOCKER_HOST DOCKER_CONTEXT=desktop-linux` prefix for `make logs`, `make down` and `make reset`, and for any `docker compose` command.
- The tests and `make eval` use Testcontainers, which follows `DOCKER_HOST`. To use the system engine: `export DOCKER_HOST=unix:///var/run/docker.sock` (the Docker Desktop engine may be stopped). See [Run the tests](#run-the-tests).
- The frontend needs none of this: the stack builds it in Docker, and the Node requirement (below) is about your shell, not about an engine. Only the Maven tests need `DOCKER_HOST`.
- With a single engine you need none of this.

| Command | What it does |
|---|---|
| `make up` | Build the images (including the frontend), start Postgres, the MCP server, the assistant, the frontend, pgAdmin and the Grafana container (`otel-lgtm`) |
| `make ingest` | `POST /api/admin/ingest` with the admin key from `.env` (safe to repeat) |
| `make logs` | Follow the logs of all services |
| `make down` | Stop and remove the containers. The database volume is kept |
| `make reset` | Delete the database volume and start fresh (new 30-day seed, documents ingested again) |
| `make test` | `./mvnw verify` (format check, build, all tests except the opt-in eval), the frontend checks, then the nginx rate-limit check. Needs Node 26 (see below) |
| `make test-frontend` | Only the frontend: `npm ci`, lint, typecheck, tests, build. Needs Node 26 |
| `make test-nginx` | Only the nginx rate-limit check (real config, fake assistant, no key, about 8 s). Needs Docker, curl and python3 |
| `make eval` | Opt-in real-model evaluation (OpenAI), costs money, see [docs/evaluation.md](docs/evaluation.md) |
| `make help` | List the commands |

Good to know:

- Values in `.env` must not contain spaces, quotes or `#`. `make ingest` reads `ADMIN_API_KEY` with `grep`.
- The two DB passwords are used once, when the database is created. After changing them, run `make reset` (this deletes the data).
- The demo data is created relative to the day the database was created (flights from today to +30 days). Run `make reset` when the data has aged.
- "Today" is the UTC date, for the seed and for the assistant's prompt. Between 00:00 and 04:00 Dubai time that is still yesterday in Dubai, so a search from Dubai for "today" fails. Run `make reset` and try the stack during Dubai daytime (ADR 0013, item 9).
- After pulling the Oases Airlines change (ADR 0013), run `make reset` once: the new migration `V4` deletes the old Aurora Air seed (and every booking in schema `booking`), and the reset also empties the conversations and the vector store.
- After changing `.env` for a running stack, run `make up` again so the containers get the new values.
- To look at the database, connect to `localhost:5432`, database `airline`, as `booking_app` or `assistant_app` (each sees its own schema) or as `postgres` (everything), with the passwords from `.env`. Without a local client: `docker compose exec postgres psql -U postgres -d airline`, or pgAdmin on http://localhost:5050. pgAdmin needs about 30 seconds after its first start before the page loads; open the server "Oases Airlines (airline)" and enter `POSTGRES_PASSWORD` from `.env` (tick "Save Password" to keep it in the pgAdmin volume).

## Environment variables

Compose reads `.env`. `.env.example` lists every name with placeholders. Never commit `.env`.

| Variable | Needed | Meaning |
|---|---|---|
| `POSTGRES_PASSWORD` | yes (compose stops without it) | Postgres superuser password, used when the database is first created |
| `BOOKING_DB_PASSWORD` | yes | Password of the `booking_app` role (schema `booking`) |
| `ASSISTANT_DB_PASSWORD` | yes | Password of the `assistant_app` role (schema `assistant`) |
| `MCP_API_KEY` | yes | Shared key. The assistant sends it as `X-API-Key`, the MCP server requires it |
| `ADMIN_API_KEY` | for `make ingest` | Value of the `X-Admin-Key` header for `POST /api/admin/ingest`. If empty, that endpoint always answers 401 |
| `OPENAI_API_KEY` | for chat and ingest | Without a real key chat and ingest answer 502 |
| `OPENAI_CHAT_MODEL` | no | Default `gpt-5.4-mini`, the model the evaluation ran with. Use any chat model your key can access (a model your key cannot use gives a 502), then run `make eval` |
| `SPRING_PROFILES_ACTIVE` | no | Default `openai`. An `ollama` profile does not exist yet |
| `EVAL_JUDGE_MODEL` | no | Only for `make eval`: the model that judges the answers. Default `gpt-5.4`. Not used by compose; `.env.example` has it commented out |

These are only for running an app outside compose, for example `./mvnw -pl booking-mcp-server spring-boot:run` against a Postgres on your machine: `BOOKING_DB_URL`, `BOOKING_DB_USER`, `ASSISTANT_DB_URL`, `ASSISTANT_DB_USER`, `MCP_SERVER_URL`, `PORT`. Compose sets its own values for them. The purge jobs (see "Known limits") have defaults and need nothing in `.env`; `app.session.purge.enabled` and `app.tokens.purge.enabled` switch them off, and as environment variables that is `APP_SESSION_PURGE_ENABLED=false` and `APP_TOKENS_PURGE_ENABLED=false`. They work when you start an app yourself (`./mvnw spring-boot:run`, `java -jar`); `docker-compose.yml` does not pass them to the containers, so with `make up` they have no effect unless you add them to the service's `environment`. The frontend container gets `ASSISTANT_URL` (the assistant's address, for nginx) from `docker-compose.yml`; there is nothing to set in `.env` for it.

## The web UI

Open http://localhost:3000. It is a landing page for the fictional Oases Airlines with a floating chat widget (the "Assistant" bubble, bottom right). The page says that it is an independent demo.

- **Streamed replies.** The widget calls `POST /api/chat/stream` with `fetch` and shows the text as the tokens arrive. A Stop button cancels the reply.
- **Markdown subset.** Replies can have bold, italic, lists, code and line breaks. Nothing else becomes an element: links are not clickable (only their text shows) and raw HTML is shown as plain text. Details: [docs/ui.md](docs/ui.md) section 4.
- **Source chips.** For a policy answer, the `sources` event is shown as one chip per document section.
- **Yes and No buttons.** When the last reply ends with a confirmation question, two buttons appear. They only send the text "Yes" or "No" as a normal message, as if you typed it. The server rule still applies: the answer must come in a new request ([ADR 0009](docs/adr/0009-same-turn-confirmation-guard.md)).
- **Starter suggestions.** The empty widget offers three example questions. A click fills the text box; it does not send, so you can edit first.
- **Debug toggle.** "Show debug info" shows the correlation id under each reply. Search for that id in `make logs` to follow the request through both apps.
- **New conversation.** Starts again with a new conversation id.
- **What the browser stores.** Only the conversation id, in `localStorage` (`oases.conversationId`; an old `aurora.conversationId` is ignored). The messages are not stored: after a reload the list is empty, but the server still has the conversation until it expires (7 days after its first message) and the widget says so.

The browser talks only to nginx on port 3000. nginx forwards `/api/chat`, `/api/chat/stream` and `/api/health` to the assistant, so the page and the API share one origin and the assistant has no CORS setup. The contract is [docs/ui.md](docs/ui.md); the decision is [ADR 0010](docs/adr/0010-spa-frontend.md).

Local frontend work, with hot reload (needs Node 26, see [Run the tests](#run-the-tests)):

```bash
cd frontend && npm ci && npm run dev    # http://localhost:5173, /api is proxied to http://localhost:8080
```

Port 3000 is the compose stack (nginx), port 5173 is the Vite dev server. The dev server needs the assistant on 8080 (from `make up`, or `./mvnw -pl booking-assistant spring-boot:run`).

## API examples (curl)

There is no Swagger. The reference contract is [docs/api/assistant-openapi.yaml](docs/api/assistant-openapi.yaml). The model writes the replies, so your wording will differ from any example here.

A conversation is identified by a `conversationId`. It must be a UUID that the client makes up. Use a new one for a new conversation.

```bash
CID=$(uuidgen)   # or, without uuidgen: CID=$(cat /proc/sys/kernel/random/uuid)
```

### POST /api/chat

```bash
curl -sS -X POST http://localhost:8080/api/chat \
  -H 'Content-Type: application/json' \
  -d "{\"conversationId\":\"$CID\",\"message\":\"Which flights go from Dubai to London tomorrow?\"}"
```

Response shape:

```json
{"conversationId":"<your uuid>","reply":"...","sources":[]}
```

`sources` lists the policy documents that were given to the model (empty for flight questions). It is the citation: the reply text may or may not name the document. Optional header `-H 'X-Correlation-Id: my-test-1'` sets the id that appears in the logs of both apps. The response always carries `X-Correlation-Id` (use `curl -i` to see it).

### Policy question with sources

```bash
curl -sS -X POST http://localhost:8080/api/chat \
  -H 'Content-Type: application/json' \
  -d "{\"conversationId\":\"$CID\",\"message\":\"How many cabin bags can I bring?\"}"
```

Expect an answer from the baggage document and something like this in `sources`:

```json
"sources":[{"source":"baggage.md","title":"Baggage","section":"Cabin baggage"}]
```

### Book in two steps

Use the same `CID` for all three messages. The booking is made only by the third call.

```bash
# 1. Ask for a flight
curl -sS -X POST http://localhost:8080/api/chat -H 'Content-Type: application/json' \
  -d "{\"conversationId\":\"$CID\",\"message\":\"Find flights from Dubai to London tomorrow for one adult\"}"

# 2. Choose one. The assistant prepares the booking and shows a summary and a yes or no question.
#    The summary shows the contact email and the assistant asks you to check it. Nothing is booked yet.
curl -sS -X POST http://localhost:8080/api/chat -H 'Content-Type: application/json' \
  -d "{\"conversationId\":\"$CID\",\"message\":\"Book the Economy Saver on OX101 for Ada Lovelace, email ada.lovelace@example.com\"}"

# 3. The user's yes must come in its own message. The reply contains the booking reference.
curl -sS -X POST http://localhost:8080/api/chat -H 'Content-Type: application/json' \
  -d "{\"conversationId\":\"$CID\",\"message\":\"yes\"}"
```

If the model tries to confirm in the same request that issued the confirmation token, the assistant refuses the call (error code `USER_CONFIRMATION_REQUIRED`, [ADR 0009](docs/adr/0009-same-turn-confirmation-guard.md)) and the model has to ask the user first.

In the same way, `prepare_booking` is refused with `EMAIL_NOT_FROM_USER` when its email is not in one of the user's own messages (case-insensitive substring), so an address the user never typed cannot start a booking ([ADR 0009](docs/adr/0009-same-turn-confirmation-guard.md) addendum).

Avoid double quotes and backslashes inside the message when you build the JSON by hand like this.

### POST /api/chat/stream (Server-Sent Events)

Same JSON body as `POST /api/chat`. The message is in the body, never in the URL. This is the call the web UI makes.

```bash
curl -N -X POST http://localhost:8080/api/chat/stream \
  -H 'Content-Type: application/json' \
  -d "{\"conversationId\":\"$CID\",\"message\":\"How many cabin bags can I bring?\"}"
```

A `GET` on this path gets 405 (the old GET was removed).

You get many `token` events (pieces of text), then one `sources` event, then one `done` event with the `conversationId`. The `sources` event carries the same list as `sources` in `POST /api/chat` (a JSON array, `[]` when no document was used):

```
event:token
data: up to 8 kg.

event:sources
data: [{"source":"baggage.md","title":"Baggage","section":"Cabin baggage"}]

event:done
data: {"conversationId":"..."}
```

If something fails after the stream has started, you get one `error` event with a problem document instead, and no `sources` or `done` event.

### GET /api/health

```bash
curl -s http://localhost:8080/api/health
```

Returns `{"status":"UP", ...}`. Details are not shown.

### POST /api/admin/ingest

```bash
make ingest
# the same thing by hand (first load the keys from .env into the shell):
set -a; . ./.env; set +a
curl -sS -X POST -H "X-Admin-Key: $ADMIN_API_KEY" http://localhost:8080/api/admin/ingest
```

Returns the number of documents and chunks and the vector table name. Without the right key it returns 401, and without a real `OPENAI_API_KEY` it returns 502. The assistant also ingests by itself at start-up, but only when the vector table is empty.

### Errors

Errors are RFC 7807 problem documents with a `code` and a `correlationId`. Example (bad conversation id):

```bash
curl -sS -X POST http://localhost:8080/api/chat -H 'Content-Type: application/json' \
  -d '{"conversationId":"not-a-uuid","message":"hi"}'
```

```json
{"title":"Bad Request","status":400,"detail":"Request validation failed.",
 "instance":"/api/chat","code":"VALIDATION_ERROR","correlationId":"...",
 "errors":[{"field":"conversationId","message":"must be a valid UUID"}]}
```

| HTTP | `code` | When |
|---|---|---|
| 400 | `VALIDATION_ERROR` | Bad body, bad UUID, empty or too long message (max 2000), unknown JSON field |
| 401 | `UNAUTHORIZED` | Missing or wrong `X-Admin-Key` |
| 404 | `NOT_FOUND` | Unknown path |
| 429 | `RATE_LIMITED` | Too many requests from your address. Sent by nginx on port 3000 only, with a `Retry-After` header |
| 502 | `MODEL_UNAVAILABLE` | OpenAI failed, timed out, or the key is missing or wrong |
| 503 | `BOOKING_SERVICE_UNAVAILABLE` | The MCP server cannot be reached (for 7 of the 8 tools after one retry, see [Known limits](#known-limits)) |
| 500 | `INTERNAL_ERROR` | Anything else. Details only in the server log |

A wrong HTTP method (405) or media type (415) keeps its status and also uses `VALIDATION_ERROR`.

## Rate limit

`/api/chat` and `/api/chat/stream` spend the OpenAI key, so nginx (port 3000) limits them per client IP: 10 requests per minute for both together, with a burst of 5. In practice, six requests in a row pass, then one about every 6 s. The 7th gets `429` with the code `RATE_LIMITED` and a `Retry-After: 7` header, in the same problem format as the other errors. `/api/health` and the web page are not limited. The numbers and the reasons are in `frontend/nginx/templates/default.conf.template`.

You can see it without spending a cent: a body that the assistant rejects with 400 never reaches the model.

```bash
for i in $(seq 1 10); do
  curl -s -o /dev/null -w "$i: %{http_code}\n" -X POST http://localhost:3000/api/chat \
    -H 'Content-Type: application/json' -d '{}'
done
# 1 to 6: 400 (the assistant rejected the empty body), 7 to 10: 429 (nginx did)
curl -si -X POST http://localhost:3000/api/chat -H 'Content-Type: application/json' -d '{}'   # the 429 in full
```

```json
{"title":"Too Many Requests","status":429,"detail":"Too many requests from your network address. Please wait a few seconds and try again.","instance":"/api/chat","code":"RATE_LIMITED","correlationId":"9b2f6c1e04d84a7e8f3a5d1c7e6b2a90"}
```

The `correlationId` of a 429 is made by nginx: the request never reached the assistant, so you will find that id in no assistant log. The chat widget shows this problem like any other (detail, code and id). Wait about 30 seconds and the burst is back.

Limits, honestly:
- The limit counts the address nginx sees. With `make up`, every browser tab and curl on your machine arrives through the Docker bridge as one address, so they share one allowance (your curl loop uses up the widget's allowance too). That is fine for a demo. Behind a NAT, many people would share one allowance.
- nginx does not trust `X-Forwarded-For` or `X-Real-IP` (anyone can forge them). Before a public deploy, nginx must be told to restore the real client address from Railway's edge proxy (`set_real_ip_from` for Railway's range only, and `real_ip_header`). That is not done yet.
- The counters live in one nginx process: several nginx replicas would each allow the full rate. There are no accounts, so there is no per-user limit.
- The assistant's own port, `127.0.0.1:8080` (curl examples, `make ingest`), bypasses nginx and has no limit. It is loopback only; on Railway the assistant becomes private.
- `make test-nginx` (also part of `make test`) checks all of this against the real config in a container, with a fake assistant and no OpenAI key.

## MCP tools with the MCP Inspector

The MCP server is not public and has no REST API. To call its tools directly, without the model, use the [MCP Inspector](https://github.com/modelcontextprotocol/inspector). It needs Node.js (26 from `frontend/.nvmrc` works) and the stack running (`make up`):

```bash
make inspector                                   # web UI, already connected; the key is read from .env
make mcp-tools                                   # list the tools (command line)
make mcp-call TOOL=search_flights ARGS='origin=DXB destination=LHR date=2026-12-15'   # one call, use a future date
make mcp-logs                                    # follow the server's tool-call lines
make mcp-smoke                                   # read-only checks of the running stack
```

Compose publishes the server only on `127.0.0.1:8081`, so only your machine can reach it. Inside compose the assistant uses `http://booking-mcp-server:8081`. The server needs the header `X-API-Key` (the value of `MCP_API_KEY`). Without it the answer is 401, and the Inspector treats a 401 as an OAuth server and starts an OAuth flow. The server has no OAuth: the fix is the header. Do not save the server with its key in the Inspector's catalog (`~/.mcp-inspector/mcp.json` keeps headers as plain text).

The Inspector skips the assistant's guards (same-turn confirmation, email check), but the server's rules still apply. The step-by-step guide with ready-to-paste calls, what to watch in the logs, Grafana and the database, and how to reset the data is [docs/mcp-inspector.md](docs/mcp-inspector.md). Every tool with example arguments and results is in [docs/mcp-tools.md](docs/mcp-tools.md).

## Handoff to a person

There is no live chat with an agent. A handoff is a **support ticket**: when the user asks for a person, or has a complaint or a need that the tools and policies cannot settle, the assistant offers a ticket, shows a short summary and asks yes or no. After the yes it calls the tool `create_support_ticket`, gives the user the reference (for example `T-4KX9QP`) and says that a person will answer by email. Nobody joins the chat, and the assistant must not say that it transfers the chat or that it is a human.

- The ticket is a row in `booking.support_ticket`. In the same transaction the server writes a `support_ticket.created` row to `booking.outbox_event` (a transactional outbox). Nothing reads that table yet: no relay, no Kafka, no helpdesk. That is a plan, see [ADR 0011](docs/adr/0011-outbox-and-kafka.md) (Proposed).
- The contact email must appear in one of the user's own messages, or the assistant refuses the call (`EmailGuard`, same check as for `prepare_booking`).
- The user's yes is **not** enforced by a token like a booking is: it is only in the prompt. A ticket moves no money, so this is a deliberate choice. The worst case is an unwanted ticket.
- There is no duplicate check: two identical requests make two tickets.
- To see it, ask the assistant for a person with an email in the message, answer yes to the summary, then in pgAdmin (http://localhost:5050):

```sql
select reference, category, status from booking.support_ticket order by created_at desc limit 3;
select aggregate_id, event_type, published_at from booking.outbox_event order by created_at desc limit 3;
```

`published_at` stays empty. The same call can be made with the MCP Inspector (see above); the tool contract is in [docs/mcp-tools.md](docs/mcp-tools.md).

## Observability

`make up` also starts one container, `otel-lgtm` (Grafana with Tempo for traces, Prometheus for metrics and Loki for logs, in one image). Both apps send their traces, metrics and logs to it with OpenTelemetry. Open http://localhost:3001: there is no login, and the home page is the dashboard "Oases Airlines assistant (demo)". The decision is [ADR 0012](docs/adr/0012-opentelemetry.md); the details are in [docs/architecture.md](docs/architecture.md) section 9.

What you see:

- **One trace per chat request**, across both apps: the HTTP request, the chat client, the vector search (with its embedding call), the model call (a `chat` span under the `call` or `stream` advisor span), each tool call, the MCP server's request and tool, and the SQL queries. In Grafana: Explore, choose Tempo, then open a trace from the "Recent chat traces" panel or search by trace id. The assistant passes the W3C `traceparent` header to the MCP server, so the server's spans are in the same trace.
- **A dashboard** with five rows: Chat (requests per minute, latency p50 and p95, model call latency), Tokens (input and output), Tools (calls by outcome, guard refusals, retries, the server's view), Traces (recent traces, a how-to text, recent warnings and errors from Loki), and Basics (heap, CPU, SQL queries per second and SQL latency).
- **Logs next to the traces.** The same log lines that go to the console (`make logs`, JSON with `traceId`, `spanId` and `correlationId`) are also sent to Loki. In Grafana, Explore, choose Loki:
  - all lines of one request: `{service_name=~"booking-.*"} | correlationId="<id from the widget's debug toggle>"`
  - all lines of one trace: `{service_name=~"booking-.*"} | trace_id="<trace id>"`
  - only problems: `{service_name=~"booking-.*"} | severity_text=~"WARN|ERROR|FATAL"` (the dashboard has a panel with this query)

  `service_name` is a label; `trace_id`, `span_id`, `correlationId` and `severity_text` are not, so they go after the `|` and not inside the `{}`.
- **Trace and logs are linked both ways.** In a trace in Tempo, click a span, then the button "Related logs": it opens the Loki lines of that trace. In a Loki line, open the details and click the `trace_id` link: it opens the trace. The dashboard has a text panel that says this.

Privacy rules (checked by tests that search every span and meter tag for probe values): no prompt or completion text, no tool arguments or results, no emails, names or tokens, no SQL parameter values (SQL appears with `?` placeholders), and the conversation id and the RAG search text (the user's message) are removed, because Spring AI records both by default. Health checks are not traced.

Limits, honestly:

- **Seen with a real model on two turns only.** On 2026-12-14 two real streamed chat turns (gpt-5.4-mini) were sent by hand on the running stack. They showed the chat trace (`execute_tool prepare_booking`, then `http post /mcp`, then `tool prepare_booking`), the chat and embedding spans, chat and model latency, the token series, the assistant's tool calls, the "Recent chat traces" panel and the assistant's log lines in Loki (with `trace_id` and `correlationId`). A scan of 50 recent traces and 60 Loki lines found no `@` and only the expected attribute keys. The HTTP, server tool, SQL, heap and CPU series and both Grafana links (log to trace, span to "Related logs") were also seen. **Not seen:** guard refusals (`EMAIL_NOT_FROM_USER`, `USER_CONFIRMATION_REQUIRED`) and retries on the dashboard. Two turns are not a measurement.
- **The OpenAI streaming HTTP calls are not in the chat trace.** Spring AI 2.1 documents this. Each one shows in Tempo as its own one-span trace named `POST`. Our own spans are one trace per chat.
- **The scheduled purge jobs are traced.** Each hourly run is a small trace of its own (`task expiredSessionPurger.purge` in the assistant, `task tokenPurgeJob.run` in the server) with `connection` and `query` spans, placeholders only. Only health-check SQL is dropped.
- The propagator also forwards a caller's `baggage` header to the MCP server and to OpenAI (strip trace headers at the edge later).
- **Logs:** lines written very early in start-up (before the log exporter is connected) are only on the console. Exception messages and stack traces are exported as printed; our own lines hold no personal data, but the text of an exception from a third-party library is not scrubbed. Like the rest of the telemetry, logs in Loki are lost on `make down`.
- Sampling is 100 percent, which is fine for a demo. There is no tail sampling (keeping only errors and slow traces). nginx and the browser are not traced; a trace starts at the assistant.
- Telemetry is kept inside the container only: `make down` deletes it.
- Size: about 960 MB to pull and 3.8 GB on disk. On Docker Desktop after warm-up (no model traffic, logs on) the stack used about 2.1 GiB, of which `otel-lgtm` about 830 MiB (about 1 GiB at its start-up peak). One snapshot on one machine, not a benchmark.
- Grafana is an anonymous admin, which is why its port is on `127.0.0.1` only. Do not publish it.
- Offline, Grafana tries to download plugins at start and logs errors; Grafana, Tempo and Prometheus still work. Adding `GF_PLUGINS_PREINSTALL_DISABLED=true` to the `otel-lgtm` service in `docker-compose.yml` stops that (not set).
- After editing `infra/grafana/oases-booking.json`, run `docker compose restart otel-lgtm` (this keeps the telemetry; `up --force-recreate` loses it).
- An app started outside compose (`./mvnw spring-boot:run`) and the tests export nothing (traces, metrics or logs): the OTLP address is set only in `docker-compose.yml`.
- The logback appender for OpenTelemetry is an `-alpha` artifact (`2.34.0-alpha`, its own naming); Spring Boot does not manage it, so it is a version pinned by hand in the root `pom.xml`.

## Run the tests

```bash
make test                                  # ./mvnw verify (Spotless check, build, all tests except the opt-in eval), then the frontend checks, then the nginx rate-limit check
make test-frontend                         # only the frontend: npm ci, lint, typecheck, tests, build
make test-nginx                            # only the nginx rate limit (needs Docker, curl, python3)
./mvnw -pl booking-mcp-server,booking-assistant verify    # both Java modules (the ITs need the server jar)
./mvnw spotless:apply                      # fix formatting
```

You need JDK 21, a Docker engine (Testcontainers starts `pgvector/pgvector:pg18`) and, for `make test` and `make test-frontend`, Node 26.15.0. If your default `java` is not 21, set `JAVA_HOME` first. If you have two Docker engines, Testcontainers uses the one in `DOCKER_HOST` (see Quick start); to use the system engine, run `export DOCKER_HOST=unix:///var/run/docker.sock`. You do not need an OpenAI key: the tests use a scripted stub model and a stub embedding model, and no test in `make test` calls a real model.

Node: the version is in `frontend/.nvmrc`. With nvm, run `nvm use` inside `frontend/` in your shell before `make test`. make uses the `npm` and `node` it finds on the PATH, does not load nvm, and stops early with a message if `node` is not v26. The stack itself (`make up`) does not need Node.

What is covered: booking rules with a fixed clock, Postgres integration tests, concurrency tests (same token twice, last seat, two cancels), an MCP contract test, and end-to-end chat tests against the real MCP server (started from its jar). The frontend has Vitest and React Testing Library tests with a mocked `fetch` (SSE parser, Markdown rendering of hostile text, quick replies, starter suggestions, the widget); there is no browser end-to-end test. The last clean-clone `make test` (2026-12-14) had 327 server tests, 244 assistant unit tests (surefire), 37 real-server integration tests (failsafe) and 196 frontend tests in 10 files (a snapshot, not a promise). The observability tests check that one chat is one trace across the two apps (including a real server in a second JVM that logs the same trace id), that no personal data or prompt text reaches a span or meter tag, that a log line of a request reaches the OpenTelemetry SDK with the trace id and the correlation id (and nothing else from the MDC), and that no test exports telemetry (the one test that sets an endpoint posts to a stub collector on a local port). The support-ticket tests include a ticket and its outbox row in one transaction (a failing outbox write rolls the ticket back), the handoff against the real server, and the retry of a confirm whose answer was lost (still one booking). The real-server tests start the server with `-Duser.timezone=UTC`, because the seed uses the database's `CURRENT_DATE` and the tests count days in UTC (before this, they failed between 00:00 and 04:00 on a laptop at UTC+4; CI and Docker run in UTC and were never affected). See [docs/architecture.md](docs/architecture.md) section 10.

The nginx rate limit is covered by `make test-nginx` (also run by `make test`): the real config in a container in front of a fake assistant, about 8 seconds, needs Docker, curl and python3 but no key. The rest of the nginx config and the real browser behaviour (tokens arriving one by one, no CSP error in the console) are not covered by any automated test. They are checked by hand with `make up`.

Real OpenAI behaviour is measured only by the opt-in evaluation, never by `make test`:

```bash
make eval    # needs OPENAI_API_KEY in .env, costs money (run 5, 2026-12-14, with 16 scenarios and 41 questions: about 745k chat input tokens and 7.5 minutes; the older 430k and 5 minutes were measured with 12 scenarios)
```

It checks retrieval, 41 golden questions (33 answerable, 8 unanswerable) and 17 conversation scenarios (3 runs each) with a real model and a judge model, and writes `booking-assistant/target/eval/report.md`. It is a measurement, not a CI gate. See [docs/evaluation.md](docs/evaluation.md) and the results in [docs/eval-results.md](docs/eval-results.md).

**The current prompts, guards and knowledge text were measured once with the real model, on 2026-12-14 (run 5 in [docs/eval-results.md](docs/eval-results.md)).** The system prompt changed after run 5 (a Style rule and a merged booking rule, 2026-12-16); only `book-without-passenger-details` was run with it (run 6). The other scenarios and the golden questions were not re-run. With gpt-5.4-mini and the judge gpt-5.4: retrieval 100%, answers 88% in the full run (about 38 of 41 after two small re-runs), 15 of 16 scenarios at or above the pass line in the full run (the 16th, injected-passenger-name, went from 1/3 to 3/3 after a prompt change; the other 15 scenarios were not re-run with it), the new Dubai scenario `spoke-to-spoke-via-dubai` 3/3, and the confirmation token copied exactly 15 of 15 times. The 0.42 threshold is unchanged. It is one sample of a real model, not a benchmark, and the full run cost about 745,000 chat tokens (more than the earlier estimate). Known misses are listed in eval-results.md. For "Can I talk to a person?" the model opens every time with "Yes — I can help here…", although no live person is available (support answers by email after a ticket); this is a limit of the assistant that is not fixed. Separately, the judge does not see the system prompt, so it marks the support-ticket offer "not faithful" (name-typo). missed-flight does not say "customer support". The prompt change and the new "Talk to a person" section were checked only by small re-runs, not by a second full run. The guards are also proven in code with a scripted model.

### Continuous integration

GitHub Actions ([.github/workflows/ci.yml](.github/workflows/ci.yml)) runs `make test` on every push to `main` and on every pull request: Node 26 (from `frontend/.nvmrc`), JDK 21, then the same command as above. The Maven and npm downloads are cached, and a newer push to the same branch cancels the older run. CI uses no secrets and no `.env` file, and it never runs `make eval`: that suite needs a real OpenAI key, costs money and is not deterministic, so it stays a manual measurement. To see a result, open the Actions tab (or the checks on a pull request); if the run fails, the Surefire and Failsafe reports are attached to it as the `test-reports` artifact for 7 days.

CI only builds and tests: there is no deploy step. The main branch is protected by a ruleset that requires the `test` check and blocks force pushes and deletion. Dependabot alerts are on, but there are no automatic dependency-update pull requests: the versions are pinned on purpose (CLAUDE.md lists them with the date they were checked) and updated by hand, one at a time, with `make test` and a CI run.

## Project layout

```
pom.xml                    parent pom (Spring Boot, Spring AI BOM, Spotless)
booking-mcp-server/        MCP server: flight and booking packages, Flyway migrations (schema + seed)
booking-assistant/         chat API, MCP client, RAG, Session Memory, prompts, knowledge/*.md
frontend/                  React + TypeScript + Vite landing page and chat widget; nginx config and Dockerfile (own npm project, not a Maven module)
infra/postgres/init/       one-time DB init: pgvector extension, two roles, two schemas
infra/grafana/             the Grafana dashboard (JSON) and its provisioning file
docker-compose.yml         postgres, booking-mcp-server, booking-assistant, frontend, pgadmin, otel-lgtm
Makefile                   up, down, test, test-frontend, eval, logs, ingest, reset
.env.example               names and placeholders for .env
docs/                      architecture, contracts, ADRs, evaluation
```

Both apps use the package root `com.example.booking`, organised by feature (`flight`, `booking`, `chat`, `knowledge`, `mcp`, ...) and not by layer.

## Docs

| Doc | Content |
|---|---|
| [docs/architecture.md](docs/architecture.md) | Components, request flows, security, config, API notes |
| [docs/ui.md](docs/ui.md) | The web UI contract: widget, streaming, Markdown rules, nginx |
| [docs/mcp-tools.md](docs/mcp-tools.md) | The 8 tools with example calls and error codes |
| [docs/mcp-inspector.md](docs/mcp-inspector.md) | Manual test guide for the MCP server with the MCP Inspector: connect, watch, scenarios, reset |
| [docs/api/assistant-openapi.yaml](docs/api/assistant-openapi.yaml) | Reference contract of the assistant API (not served by the app) |
| [docs/rag.md](docs/rag.md) | How the policy documents are ingested and retrieved |
| [docs/evaluation.md](docs/evaluation.md) | The opt-in evaluation with a real model: what it measures and how to run it |
| [docs/eval-results.md](docs/eval-results.md) | Results of six evaluation runs (runs 1 to 4 on 2026-12-12 with the earlier Aurora Air data; run 5 on 2026-12-14 is the first on the Oases Airlines data, with two re-runs; run 6 on 2026-12-16 is one scenario only) and what each change fixed |
| [docs/db-schema.md](docs/db-schema.md) | Tables of both schemas |
| [docs/adr/](docs/adr/) | Decisions 0001 to 0013 (0011, outbox and Kafka, is only Proposed; 0012 is OpenTelemetry; 0013 is the Oases Airlines brand and Dubai network) |
| [CHANGELOG.md](CHANGELOG.md) | What each round of work added, newest first |
| [LICENSE](LICENSE) | MIT |
| [CONTRIBUTING.md](CONTRIBUTING.md) | How to build, test and propose a change |
| [SECURITY.md](SECURITY.md) | How to report a vulnerability |
| [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md) | Community rules |
| [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) | Licenses of third-party parts (fonts) |

## Known limits

- The user's "yes" is checked by structure (a new message is required), not by language. The model still decides whether a message means yes. Consent is partly enforced by the prompt.
- The model can try to invent a contact email that the user never gave (2 of 12 runs of one evaluation scenario, over four evaluations). Code now refuses `prepare_booking` and `create_support_ticket` unless the email is in one of the user's own messages (`EMAIL_NOT_FROM_USER`). The match is a substring, so a part of an address the user typed passes; it proves the user typed the address, not that it is theirs; and how a real model reacts to the refusal is only thinly measured: run 5 (2026-12-14) ran with the guard and the three runs of the missing-email scenario made no booking with an invented address, but that is 3 conversations, and the report does not show a refusal (see [Run the tests](#run-the-tests)). The booking summary still shows the email and the assistant asks the user to check it. Nothing is booked before the user's yes.
- There is no user login. nginx limits the chat per IP address (see [Rate limit](#rate-limit)), but the assistant's own port 8080 has no limit, and the real client IP behind a proxy (Railway) is not restored yet. The UI on port 3000 and the API on 8080 are published on loopback only for these reasons. Do not expose this to the internet as it is.
- nginx looks up the name `booking-assistant` once, when it starts. After `docker compose restart booking-assistant`, also restart the frontend (`docker compose restart frontend`), or the page may get 502 because the assistant has a new address.
- Through nginx only `/api/chat`, `/api/chat/stream` and `/api/health` are reachable. `/api/admin/ingest` gives 404 on port 3000; `make ingest` calls the assistant on port 8080 directly.
- Links in assistant replies are not clickable, by design (see [The web UI](#the-web-ui)).
- The RAG similarity threshold (0.42) was tuned with `make eval` and the OpenAI embedding model only. Another embedding model needs its own run (see [docs/rag.md](docs/rag.md)).
- Booking ownership is proven only by facts, and there is no login. `list_bookings_by_email` needs a contact email and one passenger's last name and returns the references; with a reference and the email, `get_booking` shows all passengers and `cancel_booking` can cancel (after the user's yes). The MCP server limits no attempts; the nginx limit only slows guessing through the chat. A real system would use a login (for example OIDC) with bookings tied to an account.
- Data retention depends on two purge jobs that run every hour. Conversations (messages, emails, tool results) are deleted 7 days after the first message; the 7 days are fixed and a later message does not extend them. Spring AI does not check the expiry when it loads a session, so an expired conversation can still be replayed for up to one hour until the job runs. Confirmation tokens are deleted 24 hours after they expire, and after that a repeat `confirm_booking` or `cancel_booking` with the old token gets `TOKEN_INVALID`. Bookings and passengers are kept. Details: [docs/architecture.md](docs/architecture.md), section "Retention (purge jobs)".
- Confirmation tokens do not hold seats, so a confirm can fail with `NOT_ENOUGH_SEATS`.
- Retry: when a tool call fails on the network (an I/O error or a timeout), the assistant tries it once more after 300 ms, but only for the 7 original tools. `create_support_ticket` is never retried, because a lost answer would then give a second ticket. A second failure is the same 503. A retry that reaches a server still working on the first attempt is covered by the server's row lock and idempotent confirm (tested on the server), but not by an assistant test; the stream path with a retry has no test of its own. A timed-out call can now take up to about 60 s before the 503.
- Handoff: consent for a ticket is prompt-only, there is no duplicate check, and nothing reads the outbox (no relay, no Kafka, no helpdesk). Tickets and outbox rows hold an email and free text and are never purged; their retention is not decided. The handoff scenario `handoff-ticket` passed 3/3 with the real model in run 5 (a sample, 2026-12-14), but the judge marks the ticket offer in policy answers "not faithful" because it does not see the system prompt (see [docs/eval-results.md](docs/eval-results.md)).
- The demo data ages: it is relative to the day the database was created. "Today" is the UTC date, so run the stack during Dubai daytime (see "Good to know").
- The Dubai network is simple on purpose: one flight per route and direction per day, no connections in one booking, no aircraft types, one price per route band and fare class. A different date or route has no different price.
- `OX` is a fictional code. IATA may assign it to a real airline at any time, so the "fictional" label, not the code, carries the disclaimer.
- The two apps share one API key (`MCP_API_KEY`): no per-caller identity, no `Origin` check, manual rotation. This is acceptable only because the MCP server stays on a private network.
- The assistant reads the MCP tool list on its first request and keeps it. If the server changes its tools, restart the assistant.
- Ingestion cleanup is partial: a knowledge file that is deleted keeps its old chunks until someone clears the table. Embedding runs inside the ingest transaction, which is fine for a few dozen chunks and not for a large corpus.
- The default build never calls a real model (tests use a scripted stub), so real model behaviour is measured only by the opt-in `make eval`, as a small sample (see [Run the tests](#run-the-tests)).
- The web page is a thin client: no booking form, no payment and no user account. Nothing here has been run under load or by real users.

## Possible next steps

Development is paused and nothing is planned. If it continues, these are the candidates:

- **Railway deploy**. The per-IP rate limit is in nginx already; the real client IP behind Railway's proxy has to be restored before any public URL is shared.
- **Ollama profile**: an open-weight model, config only, with honest measurements. An `ollama` profile does not exist yet.
- **Outbox relay and Kafka**: the support-ticket outbox rows are written but not read yet. The design is [ADR 0011](docs/adr/0011-outbox-and-kafka.md) (Proposed).

## Disclaimer

Independent demo project, not affiliated with any airline. Not production software. All airline names, flights, prices, policies and people are fictional. Example emails use `example.com`. This software is a demo and makes no claim of production use.

## License

MIT, see [LICENSE](LICENSE). Third-party licenses: [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) (includes the OFL fonts).
