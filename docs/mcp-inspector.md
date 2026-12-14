# Testing the MCP server with the MCP Inspector

A manual test guide. It shows how to call the 8 tools of `booking-mcp-server` directly, without the model, and how to watch each call in the logs, in Grafana and in the database. The tool contract is [mcp-tools.md](mcp-tools.md); the seed data is in [db-schema.md](db-schema.md) section 3.

Independent demo project, not affiliated with any airline. Not production software.

## 1. What this is for

The Inspector is an MCP client. Here it replaces the assistant: you choose the tool and the arguments, and you see the raw result. Use it to check a rule on its own, to see what the model sees, or to reproduce a bug.

**Important difference.** The Inspector talks to the server directly. The assistant-side guards do not run:

| Rule | Where it lives | With the Inspector |
|---|---|---|
| Same-turn confirmation (`ConfirmationGuard`) | booking-assistant | Not applied: you can prepare and confirm in one minute, one after the other |
| Email must come from the user (`EmailGuard`) | booking-assistant | Not applied: any email is accepted |
| One retry on an I/O error, retry allow-list (`McpToolCallbacks`) | booking-assistant | Not applied: no retry |
| Single-use token, expiry (10 min), idempotent replay | server, `BookingService` | Applies |
| Departure more than 2 hours away, seats, refund rule | server, `FlightService` and `BookingService` | Applies |
| Two-fact lookup (reference + email, email + last name) | server, `BookingService` | Applies |
| Input validation (`VALIDATION_ERROR`) | server, `Inputs` and the services | Applies |

So a "yes" is not checked here. That is the point of ADR 0009: the server enforces the token, the assistant enforces who said yes and when.

**Prerequisites**

- The stack is running: `make up` (the MCP server is published on `127.0.0.1:8081` only).
- Node for the Inspector: 22.23.4 or newer 22, 24.22.1 or newer 24, or 26.12.1 or newer (Node 26.15 from `frontend/.nvmrc` works). `make up` itself does not need Node.
- `MCP_API_KEY` in `.env`.
- `jq` for the curl examples. A Postgres client for the DB checks: pgAdmin on http://localhost:5050 (no pgAdmin login; Postgres asks for `POSTGRES_PASSWORD`) or `docker compose exec postgres psql -U postgres -d airline` (with the Docker Desktop prefix below if your stack runs there).
- No OpenAI key is needed for any of this. Only `make reset` at the end uses it (for the ingest).

## 2. Start

```bash
make up
make inspector        # web UI, already connected; the key is read from .env and not printed
```

Open the URL in the banner. It is http://127.0.0.1:6274 with a random API token in the query string, so use the banner URL, not the bare address. The Inspector also uses port 6275 (its sandbox); free both if a start fails with a port clash. The Inspector version is `INSPECTOR_VERSION` (2.19.0).

Command line, no browser:

```bash
make mcp-tools                                   # the tool names
make mcp-call TOOL=search_flights ARGS="origin=DXB destination=LHR date=$(TZ=Asia/Dubai date -d tomorrow +%F)"   # any future date
make mcp-logs                                    # follow the server's tool-call lines (second terminal)
make mcp-smoke                                   # read-only checks of the running stack
```

`MCP_URL` (default `http://127.0.0.1:8081/mcp`) can be overridden: `make mcp-tools MCP_URL=...`. If the stack runs on Docker Desktop, prefix the compose commands (`make mcp-logs`, `docker compose exec postgres ...`) with `env -u DOCKER_HOST DOCKER_CONTEXT=desktop-linux` (see the README).

**Manual connection** (if you start the Inspector yourself with `npx @modelcontextprotocol/inspector@2.19.0`):

1. Transport: Streamable HTTP.
2. URL: `http://127.0.0.1:8081/mcp`
3. Custom header `X-API-Key` = the value of `MCP_API_KEY` in `.env`.
4. Connect, open Tools, list them.

**The 401 trap.** Without the header the server answers 401. The Inspector reads a 401 as "this server uses OAuth" and starts an OAuth flow (in the CLI without a terminal: `auth_required`, exit code 3). The server has no OAuth. The fix is the `X-API-Key` header, never a login.

**Keep the key out of the catalog.** The Inspector keeps saved servers in `~/.mcp-inspector/mcp.json`, and headers saved in an entry are stored there as plain text. Do not save the server with its key. If you did, the key is in that file: remove the entry or rotate `MCP_API_KEY`. The make targets pass the key per run.

## 3. Watch a call

Open a second terminal and run `make mcp-logs`. Each tool call writes one line from the logger `ToolExecutor`: `tool=search_flights outcome=ok durationMs=24`, with `correlationId` and `traceId`. `outcome` is `ok` or the error code (`TOKEN_EXPIRED`, `VALIDATION_ERROR`, ...). The line never contains arguments, emails or tokens.

Two cases write no `tool=` line: a 401 (rejected by the API-key filter before any tool) and a missing required argument or an unknown enum value (rejected by the MCP SDK before our code, as a plain-text error).

**Grafana** (http://localhost:3001, no login), dashboard "Oases Airlines assistant (demo)":

- Row Tools, panel "Server tool calls by tool and outcome, selected time range": the count per tool and outcome. Set the time range to cover your test, for example the last 15 minutes. The panel uses `increase()`, which needs two samples of a series, so the first calls of a tool/outcome pair after a server start can be missing. For exact totals, open Explore, choose Prometheus and query `sum by (tool, outcome) (mcp_tool_calls_seconds_count{service_name="booking-mcp-server"})`.
- To open the trace of one call, copy the `traceId` from the log line. In Explore choose Tempo and paste it as a trace id. Without a trace id, search `{ resource.service.name = "booking-mcp-server" }`. The panel "Recent chat traces" shows chat requests only, not Inspector calls. The trace has the HTTP request, the tool span and the SQL queries.
- The same lines are in Loki: `{service_name="booking-mcp-server"} | trace_id="<traceId>"`.

**pgAdmin** (http://localhost:5050): open the server "Oases Airlines (airline)", schema `booking`. Tables to watch (all in schema `booking`): `booking` (so `booking.booking`), `passenger`, `fare` (column `seats_available`), `confirmation_token` (`used_at`, `expires_at`), `support_ticket`, `outbox_event`.

## 4. Scenarios

Shell setup once per terminal. Dates are the origin's local date, so Dubai time:

```bash
TOMORROW=$(TZ=Asia/Dubai date -d tomorrow +%F)     # macOS: TZ=Asia/Dubai date -v+1d +%F
YESTERDAY=$(TZ=Asia/Dubai date -d yesterday +%F)   # macOS: TZ=Asia/Dubai date -v-1d +%F
```

"Today" from Dubai is often empty in the afternoon (a flight must leave more than 2 hours from now), so searches use tomorrow. The flights to JFK, SYD and JNB fly every other day only.

Each scenario shows the `make mcp-call` line and the values for the web form (Tools tab, choose the tool, fill the fields, Run). The seed data (bookings K7Q2ZP, P9X3LM, R4T8WN; OX101 delayed and OX111 cancelled on the seed day) is dated from the day the database was created. If it has aged, run `make reset`. To find the seed day: `select min((departure_time at time zone 'Asia/Dubai')::date) from booking.flight;`

### (a) search_flights

```bash
make mcp-call TOOL=search_flights ARGS="origin=DXB destination=LHR date=$TOMORROW"
make mcp-call TOOL=search_flights ARGS="origin=LHR destination=BOM date=$TOMORROW"
```

Form: `origin` DXB, `destination` LHR, `date` `<tomorrow>`; `passengers` can stay empty (1).

Expect: OX101 with three fares in AED (Saver 2,150.00, Flex 3,550.00, Business 10,950.00 per passenger). The second call has no route (two spokes, every flight starts or ends in DXB) and returns `{"flights": []}`, not an error. Check: log `tool=search_flights outcome=ok` for both.

### (b) get_flight_status

```bash
make mcp-call TOOL=get_flight_status ARGS="flightNumber=OX101 date=$TOMORROW"
make mcp-call TOOL=get_flight_status ARGS="flightNumber=OX999 date=$TOMORROW"
```

Form: `flightNumber` OX101, `date` `<tomorrow>`.

Expect: status `SCHEDULED`, delay 0. On the seed day OX101 is `DELAYED` (45 minutes) and OX111 is `CANCELLED`: use that date to see them. OX999 gives `FLIGHT_NOT_FOUND`.

### (c) get_booking and list_bookings_by_email

```bash
make mcp-call TOOL=get_booking ARGS="reference=K7Q2ZP email=jane.doe@example.com"
make mcp-call TOOL=get_booking ARGS="reference=K7Q2ZP email=someone.else@example.com"
make mcp-call TOOL=list_bookings_by_email ARGS="email=jane.doe@example.com lastName=Doe"
make mcp-call TOOL=list_bookings_by_email ARGS="email=jane.doe@example.com lastName=Smith"
```

Form: `reference` K7Q2ZP, `email` jane.doe@example.com; then `email` and `lastName`.

Expect: the first call returns booking K7Q2ZP (OX101, Economy Saver, 2,150.00 AED, passenger Jane Doe). The second returns `BOOKING_NOT_FOUND`: the same answer for a wrong email or a wrong reference. The list returns K7Q2ZP and P9X3LM. A wrong last name returns `{"bookings": []}`, no error, so the answer does not say whether the email exists. Both facts are needed on purpose; the server does not limit attempts (architecture.md, Known limits).

### (d) Two-step booking

The curl helper is used here because `passengers` is an array. Load the key once:

```bash
set -a; . ./.env; set +a
mcp() { curl -sS http://127.0.0.1:8081/mcp -H "X-API-Key: $MCP_API_KEY" \
  -H 'Content-Type: application/json' -H 'Accept: application/json, text/event-stream' \
  -d "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"$1\",\"arguments\":$2}}" \
  | jq -r '.result.content[0].text'; }
```

Step 1. Nothing is booked and no seat is held:

```bash
mcp prepare_booking "{\"flightNumber\":\"OX101\",\"date\":\"$TOMORROW\",\"fareClass\":\"ECONOMY_SAVER\",\"passengers\":[{\"firstName\":\"Ada\",\"lastName\":\"Lovelace\"}],\"email\":\"ada.lovelace@example.com\"}"
```

Form: `flightNumber` OX101, `date` `<tomorrow>`, `fareClass` ECONOMY_SAVER, `email` ada.lovelace@example.com, `passengers` `[{"firstName":"Ada","lastName":"Lovelace"}]` (as JSON).

Expect: a summary and a `confirmationToken` (43 characters, expires in 10 minutes). Check: a new row in `confirmation_token` with `used_at` empty; `fare.seats_available` unchanged.

Step 2. Copy the token and confirm:

```bash
TOKEN=<confirmationToken>
mcp confirm_booking "{\"confirmationToken\":\"$TOKEN\"}"
```

Form: `confirmationToken` = the token.

Expect: a new booking reference with status `CONFIRMED`. Check: a row in `booking` and `passenger`; the token has `used_at` and `booking_id`; `seats_available` of OX101 Saver is one lower.

Repeat step 2 with the same token. By design `confirm_booking` is idempotent: it returns the same booking and the same reference, no second booking and no second seat taken, also after the token has expired. Only after the purge job deleted the token (24 hours after it expired) the same call returns `TOKEN_INVALID`.

Unknown token (any 20 to 64 characters): `mcp confirm_booking '{"confirmationToken":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}'` returns `TOKEN_INVALID`.

Expired token: wait 10 minutes after a prepare, or set the expiry by hand in pgAdmin (as `postgres`):

```sql
update booking.confirmation_token set expires_at = now() - interval '1 minute' where token = '<token>';
```

Then confirm: `TOKEN_EXPIRED`. This works for an unused token. A used token still replays its booking after expiry (above).

### (e) Two-step cancel and the refund rule

```bash
make mcp-call TOOL=cancel_booking ARGS="reference=K7Q2ZP email=jane.doe@example.com"
make mcp-call TOOL=cancel_booking ARGS="reference=K7Q2ZP email=jane.doe@example.com confirmationToken=<token>"
```

Form: first `reference` and `email` only; second the same plus `confirmationToken`.

Expect: the first call cancels nothing. It returns `stage: CONFIRMATION_REQUIRED`, the refund and a token. K7Q2ZP is Economy Saver, so the refund is 0.00 AED. The second call returns `stage: CANCELLED`. Check: `booking.status` is `CANCELLED` with `cancelled_at` and `refund_amount`; the seat is back in `fare.seats_available`.

Repeat with P9X3LM (Economy Flex): the refund is the full 3,550.00 AED. Business is also refunded in full.

More to try: the first call again on a cancelled booking returns `BOOKING_ALREADY_CANCELLED`; the second call again with the same token returns the same `CANCELLED` result (idempotent); a token from another booking returns `TOKEN_INVALID`. A booking whose flight leaves in less than 2 hours, or has departed, returns `CANCELLATION_NOT_ALLOWED`.

### (f) create_support_ticket

```bash
make mcp-call TOOL=create_support_ticket ARGS="category=COMPLAINT email=ada.lovelace@example.com summary=Test_ticket_from_the_Inspector"
```

Form: `category` COMPLAINT (one of HUMAN_REQUEST, COMPLAINT, SPECIAL_ASSISTANCE, REFUND_DISPUTE, OTHER), `email`, `summary` (1 to 1000 characters); `name` and `bookingReference` are optional.

Expect: `ticketReference` like `T-4KX9QP` and status `OPEN`. Check:

```sql
select reference, category, status, booking_reference from booking.support_ticket order by created_at desc limit 3;
select aggregate_id, event_type, published_at from booking.outbox_event order by created_at desc limit 3;
```

One ticket row and one `support_ticket.created` outbox row, written in one transaction. `published_at` stays empty: nothing reads the outbox yet. The log line has no email, summary or reference. Running it twice creates two tickets (by design, no duplicate check).

### (g) Error cases

```bash
make mcp-call TOOL=search_flights ARGS="origin=XXX destination=LHR date=$TOMORROW"           # AIRPORT_NOT_SERVED
make mcp-call TOOL=search_flights ARGS="origin=DXB destination=LHR date=$YESTERDAY"          # VALIDATION_ERROR, date must not be in the past
make mcp-call TOOL=search_flights ARGS="origin=DXB destination=LHR date=$TOMORROW passengers=7"   # VALIDATION_ERROR, 1 to 6
make mcp-call TOOL=get_booking ARGS="reference=K7Q2ZP email=wrong@example.com"               # BOOKING_NOT_FOUND
make mcp-call TOOL=create_support_ticket ARGS="category=BOGUS email=a@example.com summary=x" # rejected by the SDK
```

Expect: `AIRPORT_NOT_SERVED` lists the 13 served codes. For each server error the result has `isError: true` and `{"error": {"code": ..., "message": ...}}`, and the log line shows the code as `outcome`. With `make mcp-call`, a tool error first shows one line from the Inspector itself on stderr, `{"error":{"code":"tool_is_error",...}}` (exit 5, which the target treats as success). The server's code is in the JSON printed below it. The last call is refused by the MCP SDK for the unknown enum value, as plain text, and writes no `tool=` line. A wrong last name is not an error (see c). Also try `NOT_ENOUGH_SEATS`: prepare `OX101` Economy Saver two days after the seed day (sold out), or Business with 2 passengers three days after (one seat left).

## 5. Clean up

Scenarios (d) to (f) change data: new bookings, cancelled seed bookings, tickets, outbox rows and used tokens. To restore the seed:

```bash
make reset      # deletes the database volume, re-seeds, ingests the documents again (needs OPENAI_API_KEY)
```

`make reset` also deletes the assistant's conversations. For a quick check that changes nothing, run `make mcp-smoke`: 8 tools listed, 401 without the key, a search for tomorrow finds OX101, a flight status, a seed booking lookup and `AIRPORT_NOT_SERVED` for XXX. It is not part of `make test` or CI.
