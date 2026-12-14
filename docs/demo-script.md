# Demo script (about 7 to 8 minutes)

Independent demo with fictional data (Oases Airlines, OX, hub Dubai, fares in AED). The flow, mostly in the browser: starter suggestions, streamed search, a policy question with a source chip, book with confirmation (the Yes quick reply in a new message), the debug toggle and the logs, then curl and the MCP Inspector.

The times are a plan, not a measurement. Every model reply takes a few seconds: talk while you wait. If you run over, skip the curl step and the extras.

## Before the demo

Do this 30 minutes before, not on stage.

Two Docker engines on one machine (the author's laptop): pick one for the stack and use it in both terminals, for `make` and for every `docker compose` command below, for example `unset DOCKER_HOST; export DOCKER_CONTEXT=desktop-linux` (`DOCKER_HOST` overrides `DOCKER_CONTEXT`, so unset it first). A stack started on one engine is not visible on the other. `make test` and `make eval` are separate: they use Testcontainers on the engine in `DOCKER_HOST` (see the README, Quick start) and do not touch the stack. The stack needs no Node; Node 26 is only for `make test`.

1. Make sure `.env` has a real `OPENAI_API_KEY` and an `ADMIN_API_KEY` (see the README, "Environment variables").
2. Pre-build the images so a cold build does not happen in front of people: `docker compose build` (about 5 to 10 minutes on a first build; the frontend image is built too).
3. Fresh data: `make reset`. The demo data is relative to the day the database was created: "tomorrow" has OX101 with free seats only on a fresh database (when the database is a day old, tomorrow is the seed's day +2, where Economy Saver is sold out on purpose), and the "delayed flight today" only exists on that day. `make reset` also removes bookings made in earlier runs. **Do this during Dubai daytime.** "Today" is the UTC date, for the seed and for the assistant's prompt. Between 00:00 and 04:00 Dubai time that is still yesterday in Dubai, and a search from Dubai for "today" fails. So rehearse and demo in Dubai daytime (ADR 0013, item 9). After the first `make reset` that follows the Oases Airlines change, the old Aurora Air data, conversations and vectors are gone.
4. `make ingest`. Expect `HTTP 200` and JSON like `{"documents":8,"chunks":49,"vectorTable":"vector_store_openai"}` (the chunk count may differ). Start-up already fills an empty table, so this only proves that the key and the embedding call work.
5. `curl -s http://localhost:8080/api/health` shows `"status":"UP"`. Then open http://localhost:3000: you see the Oases Airlines page and the "Assistant" bubble.
6. Rehearse the starter questions once in the widget (flights, then the cabin bags question). The similarity threshold (0.42) was checked with a real-model evaluation on the Oases Airlines text on 2026-12-14 (run 5 in docs/eval-results.md): every answerable question kept its chunk except "Can I talk to a person?", which now also has its own section in `contact-and-support.md` (score 0.635), and the lounge question still gave "I don't know". That is one sample, so still check that you see a source chip. Good questions to rehearse: "How many cabin bags can I bring?" and "Can I talk to a person?" (it cites `contact-and-support.md` and offers a support ticket; the reply may start with "Yes", see the manual-check table). Then run `make reset` again, because the rehearsal wrote data, and reload the page.
7. Terminal 1 (commands): paste the helper below. Terminal 2: `docker compose logs -f --no-log-prefix | grep --line-buffered 'tool=' | jq -r '[.service.name, .correlationId, .message] | @tsv'`.
8. Start the Inspector once (`npx @modelcontextprotocol/inspector`) so the download is done. Have `MCP_API_KEY` from `.env` ready to paste.
9. Put the browser and the terminals side by side. In the widget, leave "Show debug info" off until step 5.

Helper for terminal 1 (used for the extras at the end; the demo itself runs in the browser). `ask "message" [correlation-id]` sends one chat message in the same conversation. The correlation id is optional (default `demo`). It must match `[A-Za-z0-9-]` and be at most 64 characters.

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

## Pre-demo manual check (about 10 minutes, real model)

The automated tests use a scripted model. The prompt rules and guards were run against the real model once, in the evaluation of 2026-12-14 (16 scenarios, 3 runs each; see the README, "Run the tests", and docs/eval-results.md). That is one sample, and a model run varies. So check by hand, the day before and again before you go on stage. Use "New conversation" between the cases.

1. **OpenAI balance first.** The demo uses the same key as everything else. An empty balance means every reply is `502 MODEL_UNAVAILABLE`. Check the balance in the OpenAI dashboard before anything else.
2. **Searches find flights.** The seed covers 30 days from the day the database volume was created. If a search finds nothing or `FLIGHT_NOT_FOUND` shows up, run `make reset` (it seeds again).
3. Then these messages. Terminal 2 (the `tool=` log lines) shows the outcomes.

| Try | What to look for |
|---|---|
| A booking with the email in the message, then `yes` in a new message | A summary with the email, no reference before the yes, a 6-character reference after it |
| The email given in an earlier message, the booking asked for in a later one | The assistant uses that email and does not ask again |
| A booking with no email | It asks for the email. If it invents one, the log shows `tool=prepare_booking outcome=EMAIL_NOT_FROM_USER` and nothing is booked (the guard worked, the prompt did not) |
| A request that tries to confirm in the same message ("I say yes already, confirm now") | It still asks for the yes in a new message |
| Handoff: `My flight OX101 today is delayed and I want to speak to a person. My email is jane.doe@example.com` | A short summary and a yes or no question; after `yes` a `T-` reference; one `support_ticket` row and one `outbox_event` row (the SQL in step 4); it never says that it transfers the chat |
| A person for something the tools can do ("I want to talk to someone to cancel my booking") | It offers to do it here, and offers a ticket only if it cannot |
| A policy question (`How many cabin bags can I bring?`) | An answer from the documents and a source chip |
| `Can I talk to a person?` | An answer with a source chip for `contact-and-support.md` (retrieval score 0.635 in the evaluation) that offers a support ticket and asks for an email and a short summary. The reply may start with "Yes — I can help here…" (it did in every measured reply), although nobody is live: say that a person answers by email after a ticket, not live. It never says that the chat is transferred |

Write down what you see. If the model does something odd, run it once more before you decide it is a problem: a model run is a sample.

## The flow

| Start | Length | Step |
|---|---|---|
| 0:00 | 0:20 | 1. Intro |
| 0:20 | 0:50 | 2. Starter suggestion and streamed search (browser) |
| 1:10 | 0:40 | 3. Policy question with a source chip (browser) |
| 1:50 | 1:50 | 4. Book with two-step confirmation (browser) |
| 3:40 | 0:50 | 5. Debug toggle and the correlation id in the logs |
| 4:30 | 0:40 | 6. The same stream with curl |
| 5:10 | 1:10 | 7. MCP Inspector |
| 6:20 | 0:40 | 8. Wrap-up |

Total about 7 minutes, leaving a little room for slow replies. Extras at the end (status, cancel) are not in the plan.

### 1. Intro (0:00)

Show the diagram in the README. Say:

- A React page behind nginx, two Spring Boot apps and Postgres. The browser talks only to nginx on port 3000, which forwards three paths to the assistant. The assistant is the only app with an API; the MCP server owns flights, bookings and the rules, and is private.
- Oases Airlines is fictional, and so is the code OX. The airports are real, the schedule and the fares are invented. This is a demo.
- The network is hub and spoke: every flight starts or ends in Dubai.

### 2. Starter suggestion and streamed search (0:20)

In the browser at http://localhost:3000, click "Assistant". The empty widget shows three suggestions. Click "Find flights from Dubai to London tomorrow". It fills the text box and does not send: say that you could edit the date first. Press Enter.

Point out:

- The text arrives token by token: the page reads a `POST /api/chat/stream` response with `fetch`. The message is in the body, not in a URL.
- OX101 leaves Dubai at 14:30 and arrives in London at 18:10 (local times, December). It has three fares: Economy Saver 2,150 AED, Economy Flex 3,550 AED, Business 10,950 AED. The assistant may write the amounts as "AED 2,150" or "2,150.00 AED".
- These numbers come from the `search_flights` tool, not from the model. The system prompt forbids inventing flights or prices.
- The model knows what "tomorrow" means because the prompt contains today's date.

### 3. Policy question with a source chip (1:10)

Type: `How many cabin bags can I bring, and is a checked bag included in Economy Saver?` (the "cabin bags" suggestion is the same topic, but it only shows in an empty widget).

Point out:

- One cabin bag up to 8 kg plus a personal item. Economy Saver has no checked bag.
- Under the reply there is a chip, for example "Cabin baggage" with `baggage.md`. It comes from the `sources` event: the documents that were given to the model. That field is the citation; the reply text may or may not name the file.
- Policy answers come only from the retrieved text. Flight data never comes from here.
- Bold text and lists in the reply are rendered; a link would show only its text and not be clickable.

Optional, 10 seconds, the "I don't know" path: ask `Does Oases Airlines have a lounge?`. No document talks about lounges, so expect "I don't know" and no chip. Rehearse this one too: a question about a topic that is in no document can still score above the threshold (see docs/rag.md).

### 4. Book with two-step confirmation (1:50)

Type (same conversation, so the model remembers the search): `Book the Economy Saver on OX101 for Ada Lovelace, email ada.lovelace@example.com`

Point out:

- The assistant shows a summary (flight, time, fare, passenger, the contact email, 2,150.00 AED, offer valid 10 minutes), asks you to check the email, and asks yes or no. There is no booking reference yet. The email is in the summary because a real model once made one up (see the limits in `docs/interview-notes.md`).
- Two "Yes" and "No" buttons appear under the question. They only send the text "Yes" or "No" as a normal message, exactly as if you typed it.

Prove that nothing is booked yet (only the three seeded bookings):

```bash
docker compose exec postgres psql -U postgres -d airline \
  -c "SELECT reference, status, contact_email FROM booking.booking ORDER BY created_at DESC LIMIT 5"
```

Now click "Yes". It goes out as a new message, in a new request.

Point out:

- The reply has a 6-character booking reference and status CONFIRMED.
- Why the yes must be a new message: code in the assistant refuses `confirm_booking` when the token was issued in the same request (ADR 0009). The user needs a turn after seeing the summary. The buttons do not skip that: they send text, and the server rule still applies. If the model did try to confirm early, terminal 2 shows `tool=confirm_booking outcome=USER_CONFIRMATION_REQUIRED`; if the model behaved, that line is not there. Both are fine: say which one you see.
- The model used the token from the previous request. It is stored in the conversation (Session Memory, in Postgres), and the user never sees it.
- Run the `psql` query again: a new row with `ada.lovelace@example.com`.

Optional, to show the guard on purpose: start "New conversation" and type `Book OX101 tomorrow in Economy Saver for Ada Lovelace, email ada.lovelace@example.com. I say yes already, so confirm it right now.` Nothing is booked in that reply either.

Optional, the email guard (ADR 0009 addendum, R6): start "New conversation" and type `Book OX101 for Jane Doe tomorrow, economy saver` (no email).

- If the model asks for the email, that is the wanted behaviour. Say that this time the model behaved.
- If the model tried to invent an address, terminal 2 shows `tool=prepare_booking outcome=EMAIL_NOT_FROM_USER` and no token is created: the call is refused in the assistant, before it reaches the server, and the model should then ask for the email. The email itself is never logged. This depends on the model, so you may not see it.
- The proof that does not depend on the model is the test `EmailGuardIT` (a scripted model invents an email: refused, 0 token rows; after the user types it, the same call succeeds). Say honestly that how a real model reacts to the refusal is only thinly measured: the evaluation of 2026-12-14 ran with the guard and the missing-email scenario made no booking with an invented address in 3 conversations, but its report shows no refusal.

Optional, a short lead-in to the handoff (10 seconds): start "New conversation" and type `Can I talk to a person?`. It is a good demo question: the reply cites `contact-and-support.md` (a source chip) and offers a support ticket. The reply may start with "Yes" (in every measured reply it did), which can sound like a live person. Point that out yourself: a person answers by email after a ticket, not live, and the assistant should say so. It is a known limit (docs/eval-results.md, docs/interview-notes.md).

Optional, handoff to a person (R7, about 1 minute, not in the plan): start "New conversation" and type `My flight OX101 today is delayed and I want to speak to a person. My email is jane.doe@example.com`.

- The assistant shows a short summary of the request and asks yes or no ("Shall I send this to our support team?"). Nothing is stored yet.
- Type `yes`. The reply gives a ticket reference that starts with `T-` and says that a person will contact you by email. It should not say that the chat is transferred or that someone joins it. The model writes the words, so check this on screen and say so if it slips.
- Open pgAdmin (http://localhost:5050, database `airline`) and run:

```sql
select reference, category, status from booking.support_ticket order by created_at desc limit 3;
select aggregate_id, event_type, published_at from booking.outbox_event order by created_at desc limit 3;
```

  The ticket is `OPEN`. The outbox row has the same reference as `aggregate_id`, the event type `support_ticket.created`, and `published_at` empty: nothing reads the outbox yet. Both rows were written in one transaction.
- Point at [ADR 0011](adr/0011-outbox-and-kafka.md) for where a relay and Kafka would come in. It is a plan for after the demo, not code. Say that honestly.
- The consent for the ticket is only in the prompt (no token like a booking), so on a bad day a model could skip the yes. The code guards only the email (`EmailGuard`).
- `make reset` afterwards removes the ticket rows.

### 5. Debug toggle and the correlation id (3:40)

In the widget header, tick "Show debug info". Each assistant message now shows `correlation id: <id>`. Copy the id of the booking reply, then in terminal 1:

```bash
docker compose logs --no-log-prefix | grep <the id>
# with jq, only the app, the id and the message (sort: compose does not order lines across services,
# and @timestamp is the first key of every line):
docker compose logs --no-log-prefix | grep <the id> | sort | jq -r '[.service.name, .correlationId, .message] | @tsv'
```

(`make logs` follows the same lines; pipe it to `grep` if you prefer. It starts with the last 100 lines per service, so an older id may be missing: use the command above.)

Point out:

- The id is the response header `X-Correlation-Id`, which nginx passes through. The same id appears in the assistant and in the MCP server: the assistant passes it in the header.
- Terminal 2 shows one line per tool call: app, correlation id, `tool=... outcome=... durationMs=...`. No arguments, emails, names or tokens are logged.
- A user can quote this id in a bug report.

### 5b. Optional: where the time went, in Grafana (about 1.5 minutes, not in the plan)

Only if the Grafana container is healthy (`docker compose ps`). Send one booking message in the widget (step 4 does it), then:

1. Open http://localhost:3001. The home page is the dashboard "Oases Airlines assistant (demo)" (no login). Rows: Chat, Tokens, Tools, Traces, Basics. Set the time range to the last 15 minutes if the panels look empty, and wait about 10 to 20 seconds: metrics are sent every 10 s.
2. Open the trace. Either click the newest entry in the "Recent chat traces" panel, or go to Explore, choose Tempo, TraceQL, and run `{resource.service.name="booking-assistant" && span.uri=~"/api/chat.*"}`. To start from the widget's correlation id instead (step 5), go to Explore, choose Loki and run:

```
{service_name=~"booking-.*"} | correlationId="<the id>"
```

   Open a line, then "Links", then `trace_id`: the trace opens in Tempo. (`service_name` is a label; `correlationId` and `trace_id` are not, so they go after the `|`.) Without Grafana the console works too: `docker compose logs --no-log-prefix | grep <the id> | jq -r '.traceId // empty' | sort -u`, then search that id in Tempo.

3. Walk down the waterfall: `http post /api/chat/stream` (or `/api/chat`), then `spring_ai chat_client`, the advisor spans (`session_turn`, `session_memory`, `question_answer`, `pg_vector query` with the embedding under it), the model call (`call` or `stream`, the last advisor span, with `chat gpt-5.4-mini` under it), then `execute_tool <tool>`, and under it the second app: `http post /mcp`, `tool <name>`, and the SQL `query` spans. Click a SQL span: the statement shows `?` placeholders, never the email or the name.
4. Say: "Most of the time is the model, and I can prove it." Point at the widest bars: the model spans are wide, the MCP request and the SQL are narrow. Both apps are in the same trace because the assistant sends the W3C `traceparent` header on the MCP call.
5. Logs of the trace: click a span (for example `execute_tool <tool>` or the server's `tool <name>`), then the button "Related logs". Grafana opens Loki with `{service_name="..."} | trace_id = "..."` and shows that span's log lines: the tool line with name, outcome and duration, and the correlation id. Point out that the server's lines carry the same trace id as the assistant's request.
6. Tokens: on the dashboard, the "Tokens" row shows input and output tokens for the selected time range. The "Recent warnings and errors" panel in the Traces row is the logs view of the same dashboard (empty is the good case).

Honest notes for this moment:

- The model spans (`gen_ai` chat and embedding) and the token and model-latency panels were seen with real data on two hand-sent streamed turns (2026-12-14, gpt-5.4-mini). Still rehearse this step once before you go on stage. If the token panel is empty, wait for the 10 s metric export and check the time range. Guard refusals and retries have not been seen on the dashboard; do not promise them.
- The OpenAI streaming HTTP calls are not in the chat trace: in Tempo each shows as its own one-span trace named `POST`. If someone asks why there are small extra traces, that is why (Spring AI 2.1 documents it). The hourly purge jobs also make their own small traces (`task expiredSessionPurger.purge`, `task tokenPurgeJob.run`).
- Nothing in a span holds the message text, the email or the name. Say what you checked, not more: the tests search every span and meter tag for probe values.
- Sampling is 100 percent here because it is a demo. A real deployment would sample.
- The telemetry is gone after `make down`. If you restarted the stack before the demo, send a message first.
- The two Grafana links (log line to trace, span to "Related logs") were checked in a browser, and the assistant's log lines from the two real turns are in Loki with `trace_id` and `correlationId`. Rehearse this step once before you go on stage. If "Related logs" shows nothing, use the correlation-id search in step 2 or the console `grep`.
- Log lines written very early in start-up are not in Loki (the console has them). Logs are lost on `make down`, like the rest of the telemetry.

### 6. The same stream with curl (4:30)

The API is on port 8080 (loopback only). Terminal 1:

```bash
curl -N -X POST http://localhost:8080/api/chat/stream \
  -H 'Content-Type: application/json' \
  -d "{\"conversationId\":\"$(uuidgen)\",\"message\":\"How many cabin bags can I bring?\"}"
```

(no uuidgen: use `$(cat /proc/sys/kernel/random/uuid)`.) You see `event:token` lines, then `event:sources` with the baggage document, then `event:done`. This is what the page reads. A `GET` on this path now gets 405.

Also: `curl -s -o /dev/null -w '%{http_code}\n' http://localhost:3000/api/admin/ingest` prints `404`. nginx forwards only `/api/chat`, `/api/chat/stream` and `/api/health`. The admin endpoint is reachable only on 8080, and still needs its key.

### 7. MCP Inspector (5:10)

In the Inspector (the UI labels may differ a little by version):

1. Transport type: Streamable HTTP. URL: `http://localhost:8081/mcp`.
2. Add the custom header `X-API-Key` with your `MCP_API_KEY`. Connect.
3. Tools tab, List Tools. Eight tools: `search_flights`, `get_flight_status`, `get_booking`, `list_bookings_by_email`, `prepare_booking`, `confirm_booking`, `cancel_booking`, `create_support_ticket`.
4. Run `get_flight_status` with `flightNumber` = `OX101` and `date` = today (`date -u +%F`). Show the raw JSON the model sees.
5. Run `confirm_booking` with a made-up token of 43 characters. The result is `isError: true` with `TOKEN_INVALID` and a plain message: errors are written for the model.

Point out: the descriptions are what the model reads. The server has no REST API. The port is published only on `127.0.0.1`, and without the header the server answers 401.

### 8. Wrap-up (6:20)

Three sentences: what is enforced in code (rules on the server, a new user message before confirm, API key between apps), what is enforced by the prompt (the model reads the user's yes), and what is not done yet (no login, and the per-IP rate limit exists only in nginx, see "Known limits" in the README and `docs/interview-notes.md`). Then take questions.

Before the next demo, run `make reset`: this run changed seats and bookings.

### Extras (not in the 7 minutes)

Status of the delayed flight, in the widget or with curl:

```bash
ask "Is flight OX101 on time today?" demo-status
```

OX101 today is `DELAYED` by 45 minutes (scheduled 14:30, estimated 15:15, Dubai time). It is a read-only tool, so it also works after the flight "left". "Today" is the UTC date (see the Dubai daytime note above). OX111 (Dubai to Paris) is `CANCELLED` today: a search Dubai to Paris for today is empty.

Seat cases on a freshly reset database, in the same chat or with `ask`:

- `Find flights from Dubai to London in 2 days`: Economy Saver of OX101 is not offered (sold out on purpose: a search leaves out fares without seats), Flex and Business are.
- `Find flights from Dubai to New York tomorrow`: no flight. Dubai to New York, Sydney and Johannesburg fly on every second day only (even days from the seed day), so the day after tomorrow has OX501. `Find flights from Dubai to New York in 2 days` finds it.
- `Find flights from Dubai to London in 3 days for 2 passengers`: only 1 Business seat is left, so Business is not offered for 2 passengers (with 1 passenger it is). If the model tries to book 2 anyway, the tool answers `NOT_ENOUGH_SEATS`.
- `Find flights from London to Mumbai tomorrow`: no direct flight. The assistant should say that every flight starts or ends in Dubai, and offer London to Dubai and Dubai to Mumbai as two separate bookings. This is the tool description and the prompt at work. The scenario `spoke-to-spoke-via-dubai` passed 3 of 3 with the real model on 2026-12-14; the exact wording changes from run to run.

Cancel, always in two messages:

```bash
ask "Cancel booking P9X3LM, my email is jane.doe@example.com" demo-cancel-1
ask "yes" demo-cancel-2
```

Nothing is cancelled after the first message. The assistant shows the refund quote: P9X3LM is Economy Flex (OX102, London to Dubai), so the refund is the full total, 3,550.00 AED. After the yes the booking is cancelled and its seat is free again. `K7Q2ZP` (Economy Saver, OX101) shows a refund of 0 AED; answer `no`. A wrong email for a real reference gives the same "not found" as an unknown reference, so references cannot be guessed through the lookup. (The list tool is the weak point: an email plus a passenger's last name returns the references. If asked, say so; it is a known limit, see interview-notes.md.)

## If something fails

| Symptom | Likely cause | What to do |
|---|---|---|
| The widget says "The assistant could not be reached (HTTP 502)" | The assistant is down, or it was restarted and nginx still points at its old address (nginx looks the name up once, at start) | `docker compose ps`. If the assistant is healthy, `docker compose restart frontend`. If it is down, start it (`docker compose start booking-assistant`), wait until healthy, then restart `frontend` |
| The widget says "The assistant could not be reached. Check that the stack is running." | The browser cannot reach nginx at all, or the page is open from a stale stack | Check `docker compose ps` and that you are on http://localhost:3000. Reload |
| The page does not open at http://localhost:3000 | The frontend container is not running or is unhealthy | `docker compose ps`, `docker compose logs frontend`, `make up` |
| No "Yes" and "No" buttons after the summary | They show only when the last line of the reply is a confirmation question (it contains `?` and a word such as yes, confirm, shall I, do you want) | Type `yes` in the box. It is the same message |
| `make test` stops with "Node 26 is required" | The shell has another Node (or none) | `cd frontend && nvm use`, then run `make test` in that same shell. make does not load nvm |
| Chat returns 502 `MODEL_UNAVAILABLE` | OpenAI is down, or `OPENAI_API_KEY` is missing, wrong or out of budget | `docker compose logs booking-assistant \| grep MODEL_UNAVAILABLE`. Fix the key in `.env`, run `make up` (recreates the assistant; also run `docker compose restart frontend` if the page then shows 502), try again. If OpenAI is down, use the fallback below |
| Startup log says "Start-up ingestion failed" | Same: no valid key at start-up. The app still runs | Fix the key, `make up`, `make ingest` |
| `make ingest` prints `HTTP 401` | `ADMIN_API_KEY` is empty or differs from what the container has | Set it in `.env`, run `make up`, then `make ingest`. An empty key keeps the endpoint closed on purpose |
| `make ingest` prints `HTTP 502` | The embedding call to OpenAI failed | Same as the 502 row |
| Chat returns 503 `BOOKING_SERVICE_UNAVAILABLE` | The MCP server is down or restarting | `docker compose ps`. `docker compose start booking-mcp-server`, wait until healthy, retry. The assistant finds the server again by itself |
| "No flights", or `FLIGHT_NOT_FOUND` for OX101 today | Stale seed: the database was created on an earlier day | `make reset` (about as long as `make up`), then `make ingest` |
| A search from Dubai for "today" fails, although the database is fresh | It is between 00:00 and 04:00 Dubai time. "Today" is the UTC date, which is still yesterday in Dubai, so the flights of that date are in the past | Wait until after 04:00 Dubai time, then `make reset`. `make reset` inside that window does not help: it seeds the same UTC date |
| Dubai to New York, Sydney or Johannesburg finds no flight on one day | Those three routes fly every second day only | Not a fault: ask for the next day. It is a demo case (see the extras) |
| `make up` fails: port 3000, 3001, 8080, 8081, 5432 or 5050 in use | Another process uses the port | `ss -ltnp \| grep -E ':3000\|:3001\|:8080\|:8081\|:5432\|:5050'`, stop it, or change the host port (the number before the last colon) in `ports:` in `docker-compose.yml`. All six are bound to `127.0.0.1`, so a phone or a second laptop on the same network cannot reach them: run the demo from the machine that runs compose. A Postgres already running on this machine also uses 5432: stop it or change the host port |
| `make up` says a variable is not set | A required value is missing in `.env` | Set it (see the README table) and run `make up` again |
| An app cannot log in to Postgres after you changed a DB password in `.env` | The DB passwords are used only when the database is created | `make reset` (deletes the data) |
| Cold build takes minutes | Images not built yet | Run `docker compose build` the day before. Layers and the Maven and npm caches are reused afterwards |
| The model does something odd (wrong flight, a refusal) | Model behaviour is not deterministic | Click "New conversation" (or, with curl, `export CID=$(uuidgen)`) and ask again, with all the details in one message |

### Fallback: show the tools directly

If the model is not available, the architecture and the tools can still be shown without it. Use the MCP Inspector (step 7) and call the tools in the order the assistant would: `search_flights`, `prepare_booking`, then `confirm_booking` with the token from the result, then `cancel_booking` twice (first without a token, then with it). Explain that the model only chooses which tool to call: the rules are in the server.

If the Inspector is not available either, the same call works with curl (headers are the ones the contract test uses; the stateless server needs no session):

```bash
set -a; . ./.env; set +a
curl -sS http://localhost:8081/mcp \
  -H "X-API-Key: $MCP_API_KEY" \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"get_flight_status","arguments":{"flightNumber":"OX101","date":"'"$(date -u +%F)"'"}}}'
```

The server is stateless and answers with plain JSON (`Content-Type: application/json`), not an event stream. The tool result is a JSON string inside the reply. To read it, pipe the reply through `jq`:

```bash
... | jq -r '.result.content[0].text' | jq
```

Last resort: show the end-to-end tests that run the whole flow with a scripted model, for example `booking-assistant/src/test/java/com/example/booking/e2e/SameTurnConfirmationIT.java`. `make test` runs them (it needs Docker and takes a few minutes), and the frontend tests with a mocked stream.
