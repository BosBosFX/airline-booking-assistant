# Airline booking assistant (demo)

Independent demo project, not affiliated with any airline.

**Aurora Air (AU)** is a made-up airline. Every flight, price, policy and person in this repo is fictional. This is an MVP demo, not production software. It has no real users.

## What it is

A chat assistant that can:

- search flights and check flight status,
- answer policy questions (baggage, fares, refunds, ...) from documents, and say which file it used,
- book and cancel, always in two steps: the assistant shows a summary, the user answers yes in a new message, then it acts.

It is two Spring Boot apps and one Postgres. Java 21, Spring Boot 4.2.0, Spring AI 2.1.0.

| Part | Role | Who can reach it |
|---|---|---|
| `booking-assistant` | Chat API, conversation memory, RAG, MCP client | Public app, port 8080. Compose publishes it on `127.0.0.1` only (no login or rate limit yet) |
| `booking-mcp-server` | Owns flights and bookings, applies the booking rules, exposes 7 MCP tools. MCP only: no REST API, no Swagger | Private network, needs an `X-API-Key` header |
| Postgres 18 + pgvector | One database `airline`, schema `booking` and schema `assistant`, one DB user per app | Private, not published |

## Architecture

```mermaid
flowchart LR
  user([curl or browser]) -->|"POST /api/chat<br/>GET /api/chat/stream"| chat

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
    tools["7 MCP tools at /mcp"] --> svc["FlightService and BookingService<br/>(all the rules)"]
  end

  subgraph D["Postgres 18 + pgvector"]
    sa[(schema assistant<br/>sessions, vectors)]
    sb[(schema booking<br/>flights, bookings)]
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
make up        # builds the images and starts everything; returns when all services are healthy
make ingest    # loads the policy documents into the vector store
curl -s http://localhost:8080/api/health
```

On the author's laptop a warm `make up` took about 35 seconds and the first build several minutes. These are not benchmarks.

Two Docker engines on one machine (the author's laptop has Docker Desktop and the system engine): they are separate, and each has its own containers and volumes.

- The stack (`make up`, `logs`, `down`, `reset`) runs on the engine the `docker` CLI points to. On the author's laptop: `env -u DOCKER_HOST DOCKER_CONTEXT=desktop-linux make up`. `DOCKER_HOST` overrides `DOCKER_CONTEXT`, so keep it unset for these commands. Use the same `env -u DOCKER_HOST DOCKER_CONTEXT=desktop-linux` prefix for `make logs`, `make down` and `make reset`, and for the `docker compose` commands in the [demo script](docs/demo-script.md).
- The tests and `make eval` use Testcontainers, which follows `DOCKER_HOST`. On the author's laptop that is the system engine: `export DOCKER_HOST=unix:///var/run/docker.sock` (the Docker Desktop one is often stopped). See [Run the tests](#run-the-tests).
- With a single engine you need none of this.

| Command | What it does |
|---|---|
| `make up` | Build the images, start Postgres, the MCP server and the assistant |
| `make ingest` | `POST /api/admin/ingest` with the admin key from `.env` (safe to repeat) |
| `make logs` | Follow the logs of all services |
| `make down` | Stop and remove the containers. The database volume is kept |
| `make reset` | Delete the database volume and start fresh (new 30-day seed, documents ingested again) |
| `make test` | `./mvnw verify`: format check, build, all tests except the opt-in eval |
| `make eval` | Opt-in real-model evaluation (OpenAI), costs money, see [docs/evaluation.md](docs/evaluation.md) |
| `make help` | List the commands |

Good to know:

- Values in `.env` must not contain spaces, quotes or `#`. `make ingest` reads `ADMIN_API_KEY` with `grep`.
- The two DB passwords are used once, when the database is created. After changing them, run `make reset` (this deletes the data).
- The demo data is created relative to the day the database was created (flights from today to +30 days). Run `make reset` before a demo.
- After changing `.env` for a running stack, run `make up` again so the containers get the new values.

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
| `SPRING_PROFILES_ACTIVE` | no | Default `openai`. An `ollama` profile does not exist yet (Phase 5) |
| `CORS_ALLOWED_ORIGINS` | no | Comma-separated browser origins. Empty means no cross-origin calls |
| `EVAL_JUDGE_MODEL` | no | Only for `make eval`: the model that judges the answers. Default `gpt-5.4`. Not used by compose; `.env.example` has it commented out |

These are only for running an app outside compose, for example `./mvnw -pl booking-mcp-server spring-boot:run` against a Postgres on your machine: `BOOKING_DB_URL`, `BOOKING_DB_USER`, `ASSISTANT_DB_URL`, `ASSISTANT_DB_USER`, `MCP_SERVER_URL`, `PORT`. Compose sets its own values for them.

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
  -d "{\"conversationId\":\"$CID\",\"message\":\"Which flights go from Amsterdam to London tomorrow?\"}"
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
  -d "{\"conversationId\":\"$CID\",\"message\":\"Find flights from Amsterdam to London tomorrow for one adult\"}"

# 2. Choose one. The assistant prepares the booking and shows a summary and a yes or no question.
#    The summary shows the contact email and the assistant asks you to check it. Nothing is booked yet.
curl -sS -X POST http://localhost:8080/api/chat -H 'Content-Type: application/json' \
  -d "{\"conversationId\":\"$CID\",\"message\":\"Book the Economy Saver on AU101 for Ada Lovelace, email ada.lovelace@example.com\"}"

# 3. The user's yes must come in its own message. The reply contains the booking reference.
curl -sS -X POST http://localhost:8080/api/chat -H 'Content-Type: application/json' \
  -d "{\"conversationId\":\"$CID\",\"message\":\"yes\"}"
```

If the model tries to confirm in the same request that issued the confirmation token, the assistant refuses the call (error code `USER_CONFIRMATION_REQUIRED`, [ADR 0009](docs/adr/0009-same-turn-confirmation-guard.md)) and the model has to ask the user first.

Avoid double quotes and backslashes inside the message when you build the JSON by hand like this.

### GET /api/chat/stream (Server-Sent Events)

```bash
curl -N -G http://localhost:8080/api/chat/stream \
  --data-urlencode "conversationId=$CID" \
  --data-urlencode "message=How many cabin bags can I bring?"
```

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

The message is in the URL. That is a known trade-off: proxies and the hosting platform may log it. See [docs/architecture.md](docs/architecture.md) section 4.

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
| 502 | `MODEL_UNAVAILABLE` | OpenAI failed, timed out, or the key is missing or wrong |
| 503 | `BOOKING_SERVICE_UNAVAILABLE` | The MCP server cannot be reached |
| 500 | `INTERNAL_ERROR` | Anything else. Details only in the server log |

A wrong HTTP method (405) or media type (415) keeps its status and also uses `VALIDATION_ERROR`.

## MCP tools with the MCP Inspector

The MCP server is not public and has no REST API. To call its tools directly, use the [MCP Inspector](https://github.com/modelcontextprotocol/inspector) (needs Node.js):

```bash
npx @modelcontextprotocol/inspector
```

In the Inspector:

1. Transport type: Streamable HTTP.
2. URL: `http://localhost:8081/mcp`
3. Add a custom header `X-API-Key` with the value of `MCP_API_KEY` from your `.env`.
4. Connect, open the Tools tab, list the tools, run one.

Compose publishes the server only on `127.0.0.1:8081`, so only your machine can reach it. Without the header you get 401. Inside compose the assistant uses `http://booking-mcp-server:8081`. Every tool with example arguments and results is in [docs/mcp-tools.md](docs/mcp-tools.md).

## Run the tests

```bash
make test                                  # ./mvnw verify: Spotless format check, build, all tests except the opt-in eval
./mvnw -pl booking-assistant -am verify    # only the assistant (and the server it needs)
./mvnw spotless:apply                      # fix formatting
```

You need JDK 21 and a Docker engine (Testcontainers starts `pgvector/pgvector:pg18`). If your default `java` is not 21, set `JAVA_HOME` first. If you have two Docker engines, Testcontainers uses the one in `DOCKER_HOST` (see Quick start); on the author's laptop that is `export DOCKER_HOST=unix:///var/run/docker.sock`. You do not need an OpenAI key: the tests use a scripted stub model and a stub embedding model, and no test in `make test` calls a real model.

What is covered: booking rules with a fixed clock, Postgres integration tests, concurrency tests (same token twice, last seat, two cancels), an MCP contract test, and end-to-end chat tests against the real MCP server (started from its jar). The last build without a key had 242 server tests, 146 assistant tests and 23 real-server integration tests (a snapshot, not a promise). See [docs/architecture.md](docs/architecture.md) section 10.

Real OpenAI behaviour is measured only by the opt-in evaluation, never by `make test`:

```bash
make eval    # needs OPENAI_API_KEY in .env, costs money (about 430k chat tokens, about 5 minutes)
```

It checks retrieval, 38 golden questions and 12 conversation scenarios (3 runs each) with a real model and a judge model, and writes `booking-assistant/target/eval/report.md`. It is a measurement, not a CI gate. See [docs/evaluation.md](docs/evaluation.md) and the results in [docs/eval-results.md](docs/eval-results.md).

## Project layout

```
pom.xml                    parent pom (Spring Boot, Spring AI BOM, Spotless)
booking-mcp-server/        MCP server: flight and booking packages, Flyway migrations (schema + seed)
booking-assistant/         chat API, MCP client, RAG, Session Memory, prompts, knowledge/*.md
infra/postgres/init/       one-time DB init: pgvector extension, two roles, two schemas
docker-compose.yml         postgres, booking-mcp-server, booking-assistant
Makefile                   up, down, test, eval, logs, ingest, reset
.env.example               names and placeholders for .env
docs/                      architecture, contracts, ADRs, evaluation, demo script, interview notes
```

Both apps use the package root `com.example.booking`, organised by feature (`flight`, `booking`, `chat`, `knowledge`, `mcp`, ...) and not by layer.

## Docs

| Doc | Content |
|---|---|
| [docs/architecture.md](docs/architecture.md) | Components, request flows, security, config, API notes |
| [docs/mcp-tools.md](docs/mcp-tools.md) | The 7 tools with example calls and error codes |
| [docs/api/assistant-openapi.yaml](docs/api/assistant-openapi.yaml) | Reference contract of the assistant API (not served by the app) |
| [docs/rag.md](docs/rag.md) | How the policy documents are ingested and retrieved |
| [docs/evaluation.md](docs/evaluation.md) | The opt-in evaluation with a real model: what it measures and how to run it |
| [docs/eval-results.md](docs/eval-results.md) | Results of four evaluation runs and what each change fixed |
| [docs/db-schema.md](docs/db-schema.md) | Tables of both schemas |
| [docs/adr/](docs/adr/) | Decisions 0001 to 0009 |
| [docs/demo-script.md](docs/demo-script.md) | A 7-minute live demo and what to do if it fails |
| [docs/interview-notes.md](docs/interview-notes.md) | Design choices, trade-offs and honest limitations |
| [docs/PROGRESS.md](docs/PROGRESS.md) | Phases, decisions and log |

## Known limits

Short list. The full list is in [docs/interview-notes.md](docs/interview-notes.md).

- The user's "yes" is checked by structure (a new message is required), not by language. The model still decides whether a message means yes. Consent is partly enforced by the prompt.
- The model can invent a contact email that the user never gave (2 of 12 runs of one evaluation scenario, over four evaluations). The booking summary now shows the email and the assistant asks the user to check it, but there is no code guard. Nothing is booked before the user's yes.
- There is no rate limit and no user login (the rate limit is planned for Phase 4). Do not expose this to the internet as it is.
- `GET /api/chat/stream` carries the message in the URL, so proxy and platform access logs can see it (our own logs do not).
- The RAG similarity threshold (0.42) was tuned with `make eval` and the OpenAI embedding model only. Another embedding model needs its own run (see [docs/rag.md](docs/rag.md)).
- Confirmation tokens do not hold seats, so a confirm can fail with `NOT_ENOUGH_SEATS`.
- The demo data ages: it is relative to the day the database was created.

## Roadmap

- Done and merged: MCP server (with the JPA refactor), assistant (chat, SSE, Session Memory, RAG), Docker Compose, README, demo script. On the `eval-rag-conversations` branch: the opt-in evaluation with a real model.
- Phase 4 (postponed until the owner says go): GitHub Actions (build and test) and a deploy to Railway, with a per-IP rate limit before any public URL is shared.
- Phase 5: an Ollama profile (open-weight model, config only), with honest measurements.

## Disclaimer

Independent demo project, not affiliated with any airline. All airline names, flights, prices, policies and people are fictional. Example emails use `example.com`. This software is a demo and makes no claim of production use.
