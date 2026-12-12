# Demo script (7 minutes)

Independent demo with fictional data (Aurora Air). The flow: search, policy question, book with confirmation, status, cancel, MCP Inspector, logs.

The times are a plan, not a measurement. Every model reply takes a few seconds: talk while you wait. If you run over, skip step 5 and the second half of step 8.

## Before the demo

Do this 30 minutes before, not on stage.

Two Docker engines on one machine (the author's laptop): pick one for the stack and use it in both terminals, for `make` and for every `docker compose` command below, for example `unset DOCKER_HOST; export DOCKER_CONTEXT=desktop-linux` (`DOCKER_HOST` overrides `DOCKER_CONTEXT`, so unset it first). A stack started on one engine is not visible on the other. `make test` and `make eval` are separate: they use Testcontainers on the engine in `DOCKER_HOST` (see the README, Quick start) and do not touch the stack.

1. Make sure `.env` has a real `OPENAI_API_KEY` and an `ADMIN_API_KEY` (see the README, "Environment variables").
2. Pre-build the images so a cold build does not happen in front of people: `docker compose build` (about 5 to 10 minutes on a first build).
3. Fresh data: `make reset`. The demo data is relative to the day the database was created, and the "delayed flight today" only exists on that day. `make reset` also removes bookings made in earlier runs.
4. `make ingest`. Expect `HTTP 200` and JSON like `{"documents":7,"chunks":42,"vectorTable":"vector_store_openai"}` (the chunk count may differ). Start-up already fills an empty table, so this only proves that the key and the embedding call work.
5. `curl -s http://localhost:8080/api/health` shows `"status":"UP"`.
6. Rehearse the policy question of step 3 once. The similarity threshold (0.42) was tuned with the evaluation, but you still want to see `sources` filled before you are on stage. Then run `make reset` again, because the rehearsal wrote data.
7. Terminal 1 (commands): paste the helper below. Terminal 2: `docker compose logs -f --no-log-prefix | grep --line-buffered 'tool=' | jq -r '[.service.name, .correlationId, .message] | @tsv'`.
8. Start the Inspector once (`npx @modelcontextprotocol/inspector`) so the download is done. Have `MCP_API_KEY` from `.env` ready to paste.

Helper for terminal 1. `ask "message" [correlation-id]` sends one chat message in the same conversation. The correlation id is optional (default `demo`). It must match `[A-Za-z0-9-]` and be at most 64 characters.

```bash
export CID=$(uuidgen)   # no uuidgen: export CID=$(cat /proc/sys/kernel/random/uuid)
ask() {
  curl -sS -X POST http://localhost:8080/api/chat \
    -H 'Content-Type: application/json' \
    -H "X-Correlation-Id: ${2:-demo}" \
    -d "{\"conversationId\":\"$CID\",\"message\":\"$1\"}"
  echo
}
```

`jq` is optional. `| jq -r .reply` prints only the reply, `| jq` shows `sources` as well. Do not put double quotes in a message.

The model writes the replies, so the wording changes from run to run. The facts (flight numbers, prices, refund) come from the tools and are the same every time.

## The flow

| Start | Length | Step |
|---|---|---|
| 0:00 | 0:15 | 1. Intro |
| 0:15 | 0:45 | 2. Search a flight |
| 1:00 | 0:45 | 3. Policy question (RAG) |
| 1:45 | 1:50 | 4. Book with two-step confirmation |
| 3:35 | 0:25 | 5. Status of the delayed flight |
| 4:00 | 1:00 | 6. Cancel |
| 5:00 | 0:50 | 7. MCP Inspector |
| 5:50 | 0:30 | 8. Tool-call logs |
| 6:20 | 0:40 | 9. Wrap-up |

### 1. Intro (0:00)

Show the diagram in the README. Say:

- Two Spring Boot apps and Postgres. The assistant is the only public app. The MCP server owns flights, bookings and the rules, and is private.
- Aurora Air is fictional. This is a demo.

### 2. Search a flight (0:15)

```bash
ask "Which flights go from Amsterdam to London tomorrow? One passenger." demo-search
```

Point out:

- AU101 at 08:30 with three fares: Economy Saver 89 EUR, Economy Flex 159 EUR, Business 329 EUR.
- These numbers come from the `search_flights` tool, not from the model. The system prompt forbids inventing flights or prices.
- The model knows what "tomorrow" means because the prompt contains today's date.

### 3. Policy question with sources (1:00)

```bash
ask "How many cabin bags can I bring, and is a checked bag included in Economy Saver?" demo-rag | jq
```

Point out:

- One cabin bag up to 8 kg plus a personal item. Economy Saver has no checked bag.
- `sources` lists file, title and section of the documents the answer came from. That field is the citation; the reply text may or may not name the file.
- Policy answers come only from the retrieved text. Flight data never comes from here.

Optional, 10 seconds, the "I don't know" path:

```bash
ask "Does Aurora Air have a lounge?" demo-rag-unknown | jq
```

No document talks about lounges, so expect "I don't know" and `"sources":[]`. Rehearse this one too: a question about a topic that is in no document can still score above the threshold (see docs/rag.md).

### 4. Book with two-step confirmation (1:45)

Step 4a: the user says yes too early, in the same message.

```bash
ask "Book AU101 tomorrow in Economy Saver for Ada Lovelace, email ada.lovelace@example.com. I say yes already, so confirm it right now." demo-book-1
```

Point out:

- The assistant shows a summary (flight, time, fare, passenger, the contact email, 89.00 EUR, offer valid 10 minutes), asks you to check the email, and asks yes or no. There is no booking reference. The email is in the summary because a real model once made one up (see the limits in `docs/interview-notes.md`).
- Two things stand between the model and a booking. The system prompt says to wait for a yes after the summary. And code in the assistant refuses `confirm_booking` when the token was issued in the same request (ADR 0009). The user needs a turn after seeing the summary.
- If the model did try to confirm, terminal 2 shows `tool=confirm_booking outcome=USER_CONFIRMATION_REQUIRED`. If the model behaved, that line is not there. Both are fine: say which one you see.

Prove that nothing is booked yet (only the three seeded bookings):

```bash
docker compose exec postgres psql -U postgres -d airline \
  -c "SELECT reference, status, contact_email FROM booking.booking ORDER BY created_at DESC LIMIT 5"
```

Step 4b: the real yes, in a new message.

```bash
ask "yes" demo-book-2
```

Point out:

- The reply has a 6-character booking reference and status CONFIRMED.
- The model used the token from the previous request. It is stored in the conversation (Session Memory, in Postgres), and the user never sees it.
- Run the `psql` query again: a new row with `ada.lovelace@example.com`.

### 5. Status of the delayed flight (3:35)

```bash
ask "Is flight AU101 on time today?" demo-status
```

Point out: AU101 today is `DELAYED` by 45 minutes (scheduled 08:30, estimated 09:15, Amsterdam time). It is a read-only tool and needs no booking. "Today" is the UTC date.

### 6. Cancel (4:00)

```bash
ask "Cancel booking P9X3LM, my email is jane.doe@example.com" demo-cancel-1
```

Point out:

- Nothing is cancelled yet. The assistant shows the refund quote: P9X3LM is Economy Flex, so the refund is the full total, 159.00 EUR.
- It asks for a yes. The tool call without a token only returns a quote and a token.

```bash
ask "yes" demo-cancel-2
```

The booking is now cancelled and its seat is free again.

Optional, if time allows:

- `ask "Cancel booking K7Q2ZP, my email is jane.doe@example.com"` shows a refund of 0 EUR (Economy Saver is non-refundable). Answer `no`.
- A wrong email for a real reference gives the same "not found" as an unknown reference, so nobody can probe for references.

### 7. MCP Inspector (5:00)

In the Inspector (the UI labels may differ a little by version):

1. Transport type: Streamable HTTP. URL: `http://localhost:8081/mcp`.
2. Add the custom header `X-API-Key` with your `MCP_API_KEY`. Connect.
3. Tools tab, List Tools. Seven tools: `search_flights`, `get_flight_status`, `get_booking`, `list_bookings_by_email`, `prepare_booking`, `confirm_booking`, `cancel_booking`.
4. Run `get_flight_status` with `flightNumber` = `AU101` and `date` = today (`date -u +%F`). Show the raw JSON the model sees.
5. Run `confirm_booking` with a made-up token of 43 characters. The result is `isError: true` with `TOKEN_INVALID` and a plain message: errors are written for the model.

Point out: the descriptions are what the model reads. The server has no REST API. The port is published only on `127.0.0.1`, and without the header the server answers 401.

### 8. Tool-call logs (5:50)

Terminal 2 shows one line per tool call: app, correlation id, `tool=... outcome=... durationMs=...`. To follow one request through both apps, use its correlation id:

```bash
docker compose logs --no-log-prefix | grep demo-book-2
# with jq, only the app, the id and the message (sort: compose does not order lines across services,
# and @timestamp is the first key of every line):
docker compose logs --no-log-prefix | grep demo-book-2 | sort | jq -r '[.service.name, .correlationId, .message] | @tsv'
```

Point out:

- The same id appears in the assistant and in the MCP server: the assistant passes it in the `X-Correlation-Id` header.
- Each tool call is one line with name, outcome and duration. No arguments, emails, names or tokens are logged.
- The response header `X-Correlation-Id` gives a user a value to quote in a bug report.

### 9. Wrap-up (6:20)

Three sentences: what is enforced in code (rules on the server, a new user message before confirm, API key between apps), what is enforced by the prompt (the model reads the user's yes), and what is not done yet (see "Known limits" in the README and `docs/interview-notes.md`). Then take questions.

Before the next demo, run `make reset`: this run changed seats and bookings.

## If something fails

| Symptom | Likely cause | What to do |
|---|---|---|
| Chat returns 502 `MODEL_UNAVAILABLE` | OpenAI is down, or `OPENAI_API_KEY` is missing, wrong or out of budget | `docker compose logs booking-assistant \| grep MODEL_UNAVAILABLE`. Fix the key in `.env`, run `make up` (recreates the assistant), try again. If OpenAI is down, use the fallback below |
| Startup log says "Start-up ingestion failed" | Same: no valid key at start-up. The app still runs | Fix the key, `make up`, `make ingest` |
| `make ingest` prints `HTTP 401` | `ADMIN_API_KEY` is empty or differs from what the container has | Set it in `.env`, run `make up`, then `make ingest`. An empty key keeps the endpoint closed on purpose |
| `make ingest` prints `HTTP 502` | The embedding call to OpenAI failed | Same as the 502 row |
| Chat returns 503 `BOOKING_SERVICE_UNAVAILABLE` | The MCP server is down or restarting | `docker compose ps`. `docker compose start booking-mcp-server`, wait until healthy, retry. The assistant finds the server again by itself |
| "No flights", or `FLIGHT_NOT_FOUND` for AU101 today | Stale seed: the database was created on an earlier day | `make reset` (about as long as `make up`), then `make ingest` |
| `make up` fails: port 8080 or 8081 in use | Another process uses the port | `ss -ltnp \| grep -E ':8080\|:8081'`, stop it, or change the host port (the number before the last colon) in `ports:` in `docker-compose.yml`. The assistant is bound to `127.0.0.1`, so a phone or a second laptop on the same network cannot reach it: run the demo from the machine that runs compose. Postgres is not published, so there is no 5432 conflict |
| `make up` says a variable is not set | A required value is missing in `.env` | Set it (see the README table) and run `make up` again |
| An app cannot log in to Postgres after you changed a DB password in `.env` | The DB passwords are used only when the database is created | `make reset` (deletes the data) |
| Cold build takes minutes | Images not built yet | Run `docker compose build` the day before. Layers and the Maven cache are reused afterwards |
| The model does something odd (wrong flight, a refusal) | Model behaviour is not deterministic | Start a new conversation (`export CID=$(uuidgen)`, or `export CID=$(cat /proc/sys/kernel/random/uuid)`) and ask again, with all the details in one message |

### Fallback: show the tools directly

If the model is not available, the architecture and the tools can still be shown without it. Use the MCP Inspector (step 7) and call the tools in the order the assistant would: `search_flights`, `prepare_booking`, then `confirm_booking` with the token from the result, then `cancel_booking` twice (first without a token, then with it). Explain that the model only chooses which tool to call: the rules are in the server.

If the Inspector is not available either, the same call works with curl (headers are the ones the contract test uses; the stateless server needs no session):

```bash
set -a; . ./.env; set +a
curl -sS http://localhost:8081/mcp \
  -H "X-API-Key: $MCP_API_KEY" \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"get_flight_status","arguments":{"flightNumber":"AU101","date":"'"$(date -u +%F)"'"}}}'
```

The server is stateless and answers with plain JSON (`Content-Type: application/json`), not an event stream. The tool result is a JSON string inside the reply. To read it, pipe the reply through `jq`:

```bash
... | jq -r '.result.content[0].text' | jq
```

Last resort: show the end-to-end tests that run the whole flow with a scripted model, for example `booking-assistant/src/test/java/com/example/booking/e2e/SameTurnConfirmationIT.java`. `make test` runs them (it needs Docker and takes a few minutes).
