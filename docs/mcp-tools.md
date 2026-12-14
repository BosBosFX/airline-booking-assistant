# MCP tools (booking-mcp-server)

The contract for the 8 tools. Names are fixed. Descriptions are written for the LLM and go verbatim into `@McpTool(description = ...)` and `@McpToolParam(description = ...)`. The first 7 were approved at Gate 0; `create_support_ticket` was added in review item R7 (owner decision, 2026-12-14).

- Endpoint: `POST /mcp`, protocol STATELESS (streamable HTTP without a session), header `X-API-Key` required.
- Implementation: `@McpTool` methods in `FlightTools` / `BookingTools` / `SupportTools` call the service through `ToolExecutor`, which maps results and errors and logs `tool`, `outcome` and `durationMs`.
- Formats: dates are ISO `yyyy-MM-dd` in the **origin airport's local date**. Times are ISO-8601 with the local offset of the airport they refer to (`2026-12-20T14:30:00+04:00` in Dubai). Airport codes are 3 letters and flight numbers look like `OX101` (`OX` + 1 to 4 digits, ADR 0013); both are upper-cased by the server. Money is `{"amount": 2150.00, "currency": "AED"}`. Every flight starts or ends in Dubai (DXB).
- The JSON schemas below are the intended contract. The schema the SDK generates from the Java parameters has the same names, types, required fields and enums, but **no** `pattern`, `format`, `minimum`, `minItems` or `maxLength` keywords; those limits are enforced in the services and return `VALIDATION_ERROR`. Dates are strings, so a malformed date also returns `VALIDATION_ERROR`. A missing required argument or an unknown enum value is rejected by the SDK before our code, as a plain-text error. The MCP contract test pins names, required params and descriptions.

## Common result format

Success: `CallToolResult` with `isError: false` and one text content holding the output JSON.
Error: `CallToolResult` with `isError: true` and one text content:

```json
{"error": {"code": "TOKEN_EXPIRED", "message": "The confirmation token has expired. Call the first step again to get a new summary and token."}}
```

Messages are short, contain no stack trace or internal ids, and tell the model the next step. Full JSON-RPC example:

```json
// request
{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"get_flight_status","arguments":{"flightNumber":"OX101","date":"2026-12-12"}}}
// response
{"jsonrpc":"2.0","id":7,"result":{"isError":false,"content":[{"type":"text","text":"{\"flightNumber\":\"OX101\",\"status\":\"DELAYED\", ...}"}]}}
```

The examples below show only `arguments` and the parsed `text`.

## The 8 tools at a glance

| Tool | Changes data | Needs | Assistant retries once on an I/O error |
|---|---|---|---|
| `search_flights` | no | origin, destination, date, optional passengers | yes |
| `get_flight_status` | no | flight number, date | yes |
| `get_booking` | no | reference + contact email | yes |
| `list_bookings_by_email` | no | contact email + a passenger's last name | yes |
| `prepare_booking` | no (issues a token) | flight, date, fare class, passengers, email | yes |
| `confirm_booking` | yes (books) | the token from `prepare_booking` | yes |
| `cancel_booking` | yes (cancels, on the second call) | reference + email, then the token | yes |
| `create_support_ticket` | yes (creates a ticket and an outbox row) | category, email, summary; optional name, booking reference | **no** |

The last column is assistant behaviour, not a server rule; see "Retry in the assistant" below.

## Try the tools

With the stack running (`make up`), use the MCP Inspector (`npx @modelcontextprotocol/inspector`): transport Streamable HTTP, URL `http://localhost:8081/mcp`, custom header `X-API-Key` set to `MCP_API_KEY` from `.env`. The same call with curl (the server is stateless, so no session is needed):

```bash
set -a; . ./.env; set +a
curl -sS http://localhost:8081/mcp \
  -H "X-API-Key: $MCP_API_KEY" \
  -H 'Content-Type: application/json' \
  -H 'Accept: application/json, text/event-stream' \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"get_booking","arguments":{"reference":"K7Q2ZP","email":"jane.doe@example.com"}}}'
```

The reply is plain JSON (the server is stateless, there is no event stream). The tool result is a JSON string inside it; to read it, pipe the reply through `| jq -r '.result.content[0].text' | jq`.

Demo data (created by the seed migration; dates are relative to the day the database was created, so the example dates in this file are only illustrative):

| What | Value |
|---|---|
| Booking K7Q2ZP | jane.doe@example.com, passenger Jane Doe, OX101 DXB-LHR in 5 days, Economy Saver, 2,150.00 AED (refund 0) |
| Booking P9X3LM | jane.doe@example.com, passenger Jane Doe, OX102 LHR-DXB in 6 days, Economy Flex, 3,550.00 AED (full refund) |
| Booking R4T8WN | john.roe@example.com, passengers John and Mary Roe, OX111 DXB-CDG in 3 days, Economy Flex, 7,100.00 AED |
| OX101 today | `DELAYED`, 45 minutes |
| OX111 today | `CANCELLED` |
| OX101 in 2 days | Economy Saver is sold out |
| OX101 in 3 days | Business has 1 seat left |
| DXB-JFK, DXB-SYD, DXB-JNB | only on even days from the seed day (returns on odd days); every other route flies daily |

The full network, schedule and fares are in docs/db-schema.md section 3.

## Error codes

These codes are shared with the assistant's `ProblemDetail.code` where they overlap.

| Code | Meaning | Tools |
|---|---|---|
| `VALIDATION_ERROR` | Bad or missing input (format, range, past date, passenger count, same origin and destination). The message names the field. | all |
| `AIRPORT_NOT_SERVED` | Unknown airport code. The message lists the served codes. | search_flights |
| `FLIGHT_NOT_FOUND` | No flight with that number on that date. | get_flight_status, prepare_booking |
| `FLIGHT_NOT_BOOKABLE` | Flight cancelled, departed, or within the booking cutoff (2 h). | prepare_booking, confirm_booking |
| `NOT_ENOUGH_SEATS` | The fare class has fewer seats than passengers. | prepare_booking, confirm_booking |
| `BOOKING_NOT_FOUND` | No booking with that reference **and** email. The same answer for a wrong reference or a wrong email. | get_booking, cancel_booking |
| `TOKEN_INVALID` | Unknown token, a token for another action, or a token for another booking. Also a token that the purge job already deleted (24 hours after it expired), used or not. | confirm_booking, cancel_booking |
| `TOKEN_EXPIRED` | Token past its expiry and never used, and not yet purged (the purge deletes it 24 hours after expiry; then the code is `TOKEN_INVALID`). | confirm_booking, cancel_booking |
| `BOOKING_ALREADY_CANCELLED` | Cancel requested (without a token) on a cancelled booking. | cancel_booking |
| `CANCELLATION_NOT_ALLOWED` | Departure within the cutoff or already departed. | cancel_booking |
| `USER_CONFIRMATION_REQUIRED` | **Not a server code: the assistant returns it** (ADR 0009) when `confirm_booking`, or `cancel_booking` with a `confirmationToken`, uses a token that was issued earlier in the same chat request, or when its arguments cannot be read as JSON (then for `cancel_booking` even without a token). The call is not sent to the server. The message tells the model to show the summary and wait for the user's next message. | confirm_booking, cancel_booking |
| `EMAIL_NOT_FROM_USER` | **Not a server code: the assistant returns it** (ADR 0009 addendum) when `prepare_booking` or `create_support_ticket` is called with an `email` that is not (case-insensitive substring) in any of the user's own messages of the conversation, or when its arguments cannot be read as JSON. The call is not sent to the server, so no token or ticket is created. The message tells the model to ask the user for the email and never guess it. | prepare_booking, create_support_ticket |
| `INTERNAL_ERROR` | Unexpected failure. The message is generic and the details are in the server log with the correlation id. | all |

### Retry in the assistant (review item R7)

Not a server rule: this is what the assistant's tool wrapper (`McpToolCallbacks`) does. When a tool call fails with an I/O error (an `IOException` or `TimeoutException` in the cause chain, the existing `isConnectionFailure` check), the wrapper waits about 300 ms and calls the tool **once more**. If the second attempt also fails, the request ends with the same 503 `BOOKING_SERVICE_UNAVAILABLE` as before; the model never sees an I/O failure. A tool error that the server returns on purpose (`isError: true`, any code above) is never retried.

- Retried: the 7 tools from Gate 0. The read tools change nothing. A second `prepare_booking` (or first-call `cancel_booking`) only issues a second token, which holds no seats and expires after 10 minutes. `confirm_booking` and `cancel_booking` with a token are idempotent by token, and the server locks the token row (`ConfirmationTokenRepository.findForUpdateByToken`, `PESSIMISTIC_WRITE`), so a retry that overlaps a first attempt still running waits for it and returns the same booking or cancellation.
- **Not retried: `create_support_ticket`.** It is not idempotent: if the first attempt reached the server and only the answer was lost, a retry would create a second ticket.
- The guards (`EmailGuard`, `ConfirmationGuard`) run once, before the first attempt; a retry does not run them again.
- The wrapper's log line gets `retry=1` when a second attempt ran (details in architecture.md section 7, "Timeouts and retries").

## 1. search_flights

Annotations: `readOnlyHint=true, idempotentHint=true, openWorldHint=false`.

**Description:** "Searches Oases Airlines flights from an origin to a destination airport on one date. Origin and destination are 3-letter airport codes, not city codes or names: map the city the user names to its airport. Every Oases Airlines flight starts or ends in Dubai (DXB): there is no flight between two other airports, so for such a trip offer to search the two flights via DXB, which are two separate bookings. Returns up to 10 flights, ordered by departure time, with the fare classes that still have enough seats for the given number of passengers, and the price per passenger and in total. Use this before prepare_booking. Use it for availability and prices, not for the live status of a flight (use get_flight_status). Returns an empty list when nothing is available; do not invent flights."

(Changed in U1, ADR 0013: the carrier name and the sentence about Dubai. A search between two spokes, for example LHR to BOM, still returns `{"flights": []}`; no new error code.)

```json
{
  "type": "object",
  "properties": {
    "origin":      {"type": "string", "pattern": "^[A-Za-z]{3}$", "description": "Origin airport code, 3 letters, e.g. DXB. City codes such as LON or PAR are not accepted; use the city's airport (London is LHR)."},
    "destination": {"type": "string", "pattern": "^[A-Za-z]{3}$", "description": "Destination airport code, 3 letters, e.g. LHR. City codes such as LON or PAR are not accepted; use the city's airport (London is LHR)."},
    "date":        {"type": "string", "format": "date", "description": "Departure date in the origin's local time, yyyy-MM-dd. Not in the past."},
    "passengers":  {"type": "integer", "minimum": 1, "maximum": 6, "description": "Number of passengers, 1 to 6. Default 1."}
  },
  "required": ["origin", "destination", "date"]
}
```

Example arguments: `{"origin":"DXB","destination":"LHR","date":"2026-12-20","passengers":1}`. Codes are upper-cased by the server, so `"dxb"` works too. `passengers` can be left out (1). Output:
```json
{
  "origin": "DXB", "destination": "LHR", "date": "2026-12-20", "passengers": 1,
  "flights": [
    {
      "flightNumber": "OX101",
      "departureTime": "2026-12-20T14:30:00+04:00",
      "arrivalTime": "2026-12-20T18:10:00Z",
      "durationMinutes": 460,
      "status": "SCHEDULED",
      "fares": [
        {"fareClass": "ECONOMY_SAVER", "refundable": false, "seatsAvailable": 6,
         "pricePerPassenger": {"amount": 2150.00, "currency": "AED"}, "totalPrice": {"amount": 2150.00, "currency": "AED"}},
        {"fareClass": "ECONOMY_FLEX", "refundable": true, "seatsAvailable": 8,
         "pricePerPassenger": {"amount": 3550.00, "currency": "AED"}, "totalPrice": {"amount": 3550.00, "currency": "AED"}}
      ]
    }
  ]
}
```
Rules: flights that are cancelled or within the cutoff are excluded, and so are fares with `seatsAvailable < passengers`. Errors: `VALIDATION_ERROR`, `AIRPORT_NOT_SERVED`.

Example error, `{"origin":"XXX","destination":"LHR","date":"2026-12-20"}`:
```json
{"error": {"code": "AIRPORT_NOT_SERVED", "message": "Airport XXX is not served by Oases Airlines. Served airports: BKK, BOM, CAI, CDG, DEL, DXB, FRA, JFK, JNB, LHR, RUH, SIN, SYD."}}
```

## 2. get_flight_status

Annotations: `readOnlyHint=true, idempotentHint=true, openWorldHint=false`.

**Description:** "Gets the current status of one Oases Airlines flight on a date: scheduled and estimated departure and arrival times, delay in minutes, and status (SCHEDULED, DELAYED, DEPARTED, ARRIVED, CANCELLED). Use it when the user asks whether a flight is on time. It does not need a booking."

```json
{
  "type": "object",
  "properties": {
    "flightNumber": {"type": "string", "pattern": "^[Oo][Xx][0-9]{1,4}$", "description": "Flight number, e.g. OX101."},
    "date":         {"type": "string", "format": "date", "description": "Departure date in the origin's local time, yyyy-MM-dd."}
  },
  "required": ["flightNumber", "date"]
}
```

A flight number that does not match the pattern (for example the old `AU101`) is a `VALIDATION_ERROR` with the message `flightNumber must look like OX101`.

Example: `{"flightNumber":"OX101","date":"2026-12-12"}` returns
```json
{"flightNumber": "OX101", "origin": "DXB", "destination": "LHR", "status": "DELAYED", "delayMinutes": 45,
 "scheduledDeparture": "2026-12-12T14:30:00+04:00", "estimatedDeparture": "2026-12-12T15:15:00+04:00",
 "scheduledArrival": "2026-12-12T18:10:00Z", "estimatedArrival": "2026-12-12T18:55:00Z"}
```
Errors: `VALIDATION_ERROR`, `FLIGHT_NOT_FOUND`.

Example error, `{"flightNumber":"OX999","date":"2026-12-12"}`:
```json
{"error": {"code": "FLIGHT_NOT_FOUND", "message": "No flight OX999 on 2026-12-12. Check the flight number and date."}}
```

## 3. get_booking

Annotations: `readOnlyHint=true, idempotentHint=true, openWorldHint=false`.

**Description:** "Gets one booking. Requires both the 6-character booking reference and the contact email used when booking; if either does not match, the result is BOOKING_NOT_FOUND. Ask the user for both; never guess them. Returns flight, fare, passengers, status, total price and refund (if cancelled)."

```json
{
  "type": "object",
  "properties": {
    "reference": {"type": "string", "pattern": "^[A-Za-z0-9]{6}$", "description": "Booking reference, 6 characters, e.g. K7Q2ZP."},
    "email":     {"type": "string", "format": "email", "maxLength": 254, "description": "Contact email of the booking."}
  },
  "required": ["reference", "email"]
}
```

Example arguments: `{"reference":"K7Q2ZP","email":"jane.doe@example.com"}`. The reference is upper-cased and the email lower-cased by the server. Output (the **Booking** shape, also returned by confirm_booking):
```json
{
  "reference": "K7Q2ZP", "status": "CONFIRMED",
  "flight": {"flightNumber": "OX101", "origin": "DXB", "destination": "LHR",
             "departureTime": "2026-12-17T14:30:00+04:00", "arrivalTime": "2026-12-17T18:10:00Z", "status": "SCHEDULED"},
  "fareClass": "ECONOMY_SAVER", "refundable": false,
  "passengers": [{"firstName": "Jane", "lastName": "Doe"}],
  "totalPrice": {"amount": 2150.00, "currency": "AED"},
  "refundAmount": null,
  "createdAt": "2026-12-12T09:00:00Z"
}
```
Errors: `VALIDATION_ERROR`, `BOOKING_NOT_FOUND`.

Example error (right reference, wrong email: the answer is the same for a wrong reference), `{"reference":"K7Q2ZP","email":"someone.else@example.com"}`:
```json
{"error": {"code": "BOOKING_NOT_FOUND", "message": "No booking found for this reference and email. Ask the user to check both."}}
```

## 4. list_bookings_by_email

Owner decision (2026-12-12): email **and** the last name of a passenger on the booking are both required (two-fact proof). This is a demo-level rule, not authentication: whoever knows a customer's email and a passenger's last name gets the references, and with a reference and the email can call `get_booking` and `cancel_booking`. The server limits no attempts. See "Known limits" in architecture.md.

Annotations: `readOnlyHint=true, idempotentHint=true, openWorldHint=false`.

**Description:** "Lists the bookings made with a contact email where one of the passengers has the given last name. Both are required; ask the user for them. Returns references, flights and status only, no passenger details; use get_booking for details. Returns an empty list when nothing matches; do not say whether the email exists."

```json
{
  "type": "object",
  "properties": {
    "email":    {"type": "string", "format": "email", "maxLength": 254, "description": "Contact email used when booking."},
    "lastName": {"type": "string", "minLength": 1, "maxLength": 50, "description": "Last name of a passenger on the booking (case-insensitive)."}
  },
  "required": ["email", "lastName"]
}
```

Example: `{"email":"jane.doe@example.com","lastName":"Doe"}` returns
```json
{"bookings": [
  {"reference": "K7Q2ZP", "status": "CONFIRMED", "flightNumber": "OX101", "origin": "DXB", "destination": "LHR", "departureTime": "2026-12-17T14:30:00+04:00"},
  {"reference": "P9X3LM", "status": "CONFIRMED", "flightNumber": "OX102", "origin": "LHR", "destination": "DXB", "departureTime": "2026-12-18T20:30:00Z"}
]}
```
Rules: at most 20 bookings, ordered by departure. A wrong email and a wrong last name both give `{"bookings": []}`. Errors: `VALIDATION_ERROR`.

Example error, `{"email":"not-an-email","lastName":"Doe"}`:
```json
{"error": {"code": "VALIDATION_ERROR", "message": "email must be a valid email address"}}
```

## 5. prepare_booking

Annotations: `readOnlyHint=false, destructiveHint=false, idempotentHint=false, openWorldHint=false`.

**Description:** "Step 1 of 2 to book a flight. Every parameter is required: before calling it, ask the user for any missing detail (passenger names, contact email, fare class, date); never guess or leave one out. Checks the flight, fare class and seats, and returns a price summary plus a single-use confirmationToken that expires in 10 minutes. It does NOT book and does NOT hold seats. After calling it, show the summary to the user (flight, times, fare, passengers, contact email, total price), ask them to check the email, and ask for an explicit yes. Only after the user says yes, call confirm_booking with the token. If the user changes anything, call prepare_booking again."

```json
{
  "type": "object",
  "properties": {
    "flightNumber": {"type": "string", "pattern": "^[Oo][Xx][0-9]{1,4}$", "description": "Flight number from search_flights, e.g. OX101."},
    "date":         {"type": "string", "format": "date", "description": "Departure date (origin local), yyyy-MM-dd."},
    "fareClass":    {"type": "string", "enum": ["ECONOMY_SAVER", "ECONOMY_FLEX", "BUSINESS"], "description": "Fare class chosen by the user."},
    "passengers":   {"type": "array", "minItems": 1, "maxItems": 6, "description": "Passengers as on their passports.",
                     "items": {"type": "object",
                               "properties": {"firstName": {"type": "string", "minLength": 1, "maxLength": 50},
                                              "lastName":  {"type": "string", "minLength": 1, "maxLength": 50}},
                               "required": ["firstName", "lastName"]}},
    "email":        {"type": "string", "format": "email", "maxLength": 254, "description": "Contact email for the booking."}
  },
  "required": ["flightNumber", "date", "fareClass", "passengers", "email"]
}
```
Names must match `^\p{L}[\p{L} '\-]{0,49}$`.

Example arguments: `{"flightNumber":"OX101","date":"2026-12-20","fareClass":"ECONOMY_SAVER","passengers":[{"firstName":"Jane","lastName":"Doe"}],"email":"Jane.Doe@example.com"}` returns
```json
{
  "confirmationToken": "q3J9xW0b5mVfT1cK8rYpLzA2sDhE7uNiG4oQ6tXwB1M",
  "expiresAt": "2026-12-12T10:25:00Z",
  "summary": {
    "flightNumber": "OX101", "origin": "DXB", "destination": "LHR",
    "departureTime": "2026-12-20T14:30:00+04:00", "arrivalTime": "2026-12-20T18:10:00Z",
    "fareClass": "ECONOMY_SAVER", "refundable": false,
    "passengers": [{"firstName": "Jane", "lastName": "Doe"}],
    "contactEmail": "jane.doe@example.com",
    "pricePerPassenger": {"amount": 2150.00, "currency": "AED"},
    "totalPrice": {"amount": 2150.00, "currency": "AED"}
  },
  "nextStep": "Show this summary to the user, ask the user to check the contact email, and ask for an explicit yes. Then call confirm_booking with confirmationToken."
}
```
`summary.contactEmail` is the validated, lower-cased email (the example input `Jane.Doe@example.com` comes back as `jane.doe@example.com`). It is in the summary so the user sees which address the booking will use and can catch one the model made up (ADR 0003). It is not logged.

The assistant also refuses this tool when `email` is not in one of the user's own messages: the model gets `EMAIL_NOT_FROM_USER` and the call never reaches the server (see the error table). That check is in the assistant only; calling the server directly (curl, MCP Inspector) is not affected.

Errors: `VALIDATION_ERROR`, `FLIGHT_NOT_FOUND`, `FLIGHT_NOT_BOOKABLE`, `NOT_ENOUGH_SEATS`.

Example error (OX101 two days from the seed day has no Economy Saver seats left):
```json
{"error": {"code": "NOT_ENOUGH_SEATS", "message": "There are not enough seats left in this fare class for all passengers. Search again for other options."}}
```

## 6. confirm_booking

Annotations: `readOnlyHint=false, destructiveHint=false, idempotentHint=true, openWorldHint=false`.

**Description:** "Step 2 of 2: creates the booking prepared by prepare_booking. Call ONLY after the user explicitly said yes to the summary in their latest message. Requires the confirmationToken from prepare_booking; never invent or alter it. Idempotent: calling it again with the same token returns the same booking. If the token expired, call prepare_booking again and ask the user again."

```json
{
  "type": "object",
  "properties": {
    "confirmationToken": {"type": "string", "minLength": 20, "maxLength": 64, "description": "Token returned by prepare_booking."}
  },
  "required": ["confirmationToken"]
}
```
Example arguments (the token from the `prepare_booking` example above; leading and trailing spaces are ignored): `{"confirmationToken":"q3J9xW0b5mVfT1cK8rYpLzA2sDhE7uNiG4oQ6tXwB1M"}` returns
```json
{
  "reference": "H7K3NQ", "status": "CONFIRMED",
  "flight": {"flightNumber": "OX101", "origin": "DXB", "destination": "LHR",
             "departureTime": "2026-12-20T14:30:00+04:00", "arrivalTime": "2026-12-20T18:10:00Z", "status": "SCHEDULED"},
  "fareClass": "ECONOMY_SAVER", "refundable": false,
  "passengers": [{"firstName": "Jane", "lastName": "Doe"}],
  "totalPrice": {"amount": 2150.00, "currency": "AED"},
  "refundAmount": null,
  "createdAt": "2026-12-12T10:16:42Z"
}
```
Calling it again with the same token returns the same booking and the same reference, also after the token's expiry time.

Output: the **Booking** shape (see get_booking) with `status: "CONFIRMED"` and a new `reference`. Idempotent: a repeat with the same, used token returns the same booking, also after the token expired. The purge job deletes tokens 24 hours after they expire (used or not), so a repeat after that gets `TOKEN_INVALID`; the booking itself is kept (use `get_booking`). Errors: `VALIDATION_ERROR`, `TOKEN_INVALID`, `TOKEN_EXPIRED`, `NOT_ENOUGH_SEATS` (sold out since prepare; the token stays unused), `FLIGHT_NOT_BOOKABLE`.

Example error, an unknown token (any 20 to 64 character string):
```json
{"error": {"code": "TOKEN_INVALID", "message": "The confirmation token is not valid for this action. Start again from the first step."}}
```

The assistant refuses this tool, and `cancel_booking` with a token, when the token was issued in the same chat request. The model then gets `USER_CONFIRMATION_REQUIRED` and the call never reaches the server (see the error table).

## 7. cancel_booking (two calls)

Annotations: `readOnlyHint=false, destructiveHint=true, idempotentHint=true, openWorldHint=false`.

**Description:** "Cancels a booking in two calls. First call with reference and email only: nothing is cancelled; it returns the refund amount and a confirmationToken. Show the refund to the user and ask for an explicit yes. Only after the user says yes, call again with the same reference, email and the confirmationToken to cancel. Saver fares are non-refundable (refund 0). Calling again with the same token returns the same result."

```json
{
  "type": "object",
  "properties": {
    "reference":         {"type": "string", "pattern": "^[A-Za-z0-9]{6}$", "description": "Booking reference."},
    "email":             {"type": "string", "format": "email", "maxLength": 254, "description": "Contact email of the booking."},
    "confirmationToken": {"type": "string", "maxLength": 64, "description": "Leave empty on the first call. On the second call, the token from the first call, after the user said yes."}
  },
  "required": ["reference", "email"]
}
```

First call, `{"reference":"K7Q2ZP","email":"jane.doe@example.com"}`:
```json
{
  "stage": "CONFIRMATION_REQUIRED",
  "reference": "K7Q2ZP",
  "flightNumber": "OX101", "departureTime": "2026-12-17T14:30:00+04:00",
  "fareClass": "ECONOMY_SAVER", "refundable": false,
  "refundAmount": {"amount": 0.00, "currency": "AED"},
  "confirmationToken": "Zp8YtR2mQ4vN6xK1cB3hJ5wL7sD9fG0aE2iU4oT6yWq",
  "expiresAt": "2026-12-12T10:30:00Z",
  "nextStep": "Show the refund amount and ask for an explicit yes. Then call cancel_booking again with confirmationToken."
}
```
Second call, the same arguments plus `"confirmationToken":"Zp8Yt..."`:
```json
{"stage": "CANCELLED", "reference": "K7Q2ZP", "flightNumber": "OX101", "departureTime": "2026-12-17T14:30:00+04:00",
 "fareClass": "ECONOMY_SAVER", "refundable": false, "refundAmount": {"amount": 0.00, "currency": "AED"},
 "cancelledAt": "2026-12-12T10:21:30Z", "confirmationToken": null, "expiresAt": null, "nextStep": null}
```
Rules: refund = total if the fare is refundable, else 0. The token is bound to this booking and the CANCEL action. A token call on an already cancelled booking with the same, used token returns the `CANCELLED` result again (idempotent), also after the token expired. After the purge job has deleted the token (24 hours after it expired) the same repeat gets `TOKEN_INVALID`. Errors: `VALIDATION_ERROR`, `BOOKING_NOT_FOUND`, `BOOKING_ALREADY_CANCELLED` (first call only), `CANCELLATION_NOT_ALLOWED`, `TOKEN_INVALID`, `TOKEN_EXPIRED`.

Example error, the first call (no token) on a booking that is already cancelled (for example K7Q2ZP after you cancelled it), `{"reference":"K7Q2ZP","email":"jane.doe@example.com"}`:
```json
{"error": {"code": "BOOKING_ALREADY_CANCELLED", "message": "This booking is already cancelled."}}
```

Why one tool with two calls: the tool list was fixed at Gate 0, and it mirrors prepare/confirm (summary, yes, action with a token) without a separate `prepare_cancel` tool. (The list changed once since, by owner decision: `create_support_ticket` in R7.)

## 8. create_support_ticket

Added in review item R7 (owner decision, 2026-12-14). A **handoff is a ticket, not a live transfer**: the tool stores the request, and a person from the (fictional) support team answers by email later. Nobody joins the chat. Implementation: `SupportTools` (package `support`) calls `SupportTicketService.createTicket`, which inserts the `support_ticket` row and an `outbox_event` row in one transaction (docs/db-schema.md, V3).

Annotations: `readOnlyHint=false, destructiveHint=false, idempotentHint=false, openWorldHint=false`.

**Description:** "Creates a support ticket so that a person from the Oases Airlines support team contacts the user by email. It does not transfer the chat: nobody joins this conversation, and you must never say that you are transferring the user or that you are a human. Use it when the user asks for a human, for a complaint, a special assistance or medical need, a refund dispute, or anything the other tools and the policies cannot settle, or after two failed attempts at the same task. Never use it for something the other tools can do (search, flight status, booking lookups, booking, cancelling). If the user asks for a person for something the tools can do, say you can do it here; offer the ticket only if they still want a person. Before calling it: get the contact email from the user (never guess it), write a short summary of the request from the user's words, show the summary to the user and ask whether to send it. Call it only after the user explicitly said yes in a later message. Never put card numbers, passwords or other secrets in the summary. Calling it twice creates two tickets. After it succeeds, give the user the ticket reference and say that a person will contact them by email; do not promise an outcome."

```json
{
  "type": "object",
  "properties": {
    "category":         {"type": "string", "enum": ["HUMAN_REQUEST", "COMPLAINT", "SPECIAL_ASSISTANCE", "REFUND_DISPUTE", "OTHER"],
                         "description": "Kind of request: HUMAN_REQUEST (the user asks for a person), COMPLAINT, SPECIAL_ASSISTANCE (wheelchair, medical or other help), REFUND_DISPUTE (the user disagrees with a refund), OTHER."},
    "email":            {"type": "string", "format": "email", "maxLength": 254, "description": "Contact email exactly as the user wrote it in this conversation. Support answers to this address."},
    "summary":          {"type": "string", "minLength": 1, "maxLength": 1000, "description": "The request in the user's words, as shown to the user and agreed by them. No card numbers or passwords."},
    "name":             {"type": "string", "maxLength": 100, "description": "Optional. The user's name, if they gave it."},
    "bookingReference": {"type": "string", "maxLength": 20, "description": "Optional. A booking reference the user mentioned, as written. It is not checked."}
  },
  "required": ["category", "email", "summary"]
}
```

`category` is a Java enum parameter (`TicketCategory`), like `fareClass`: an unknown value is rejected by the SDK before our code (see the note at the top). `name` and `bookingReference` are `@McpToolParam(required = false)`.

Validation (in the service, `VALIDATION_ERROR`; values are trimmed first):
- `email`: `Inputs.email` (the same check as the booking tools), stored lower-case.
- `summary`: 1 to 1000 characters.
- `name`: optional, at most 100 characters, free text (no letters-only pattern: a contact name is not a passport name). Blank means none.
- `bookingReference`: optional, at most 20 characters, **stored as written** (trimmed, not upper-cased), with no format check and **not checked against the email or the booking table**. A ticket is a request, not an authorisation: staff verify identity before they act, and a typo must not block someone who needs help. The tool never reads booking data, so it reveals nothing about the reference.

Example arguments (after the user said yes to the summary): `{"category":"SPECIAL_ASSISTANCE","email":"jane.doe@example.com","summary":"Jane needs a wheelchair from check-in to the gate for her flight OX101 on 2026-12-17.","name":"Jane Doe","bookingReference":"K7Q2ZP"}` returns
```json
{
  "ticketReference": "T-4KX9QP",
  "status": "OPEN",
  "nextStep": "Tell the user the ticket reference and that a person from the Oases Airlines support team will contact them by email. Do not say that the chat is being transferred or that a person will join it, and do not promise an outcome."
}
```

- `ticketReference`: `T-` plus 6 characters from the booking reference alphabet (no 0, O, 1 or I), drawn by the same `TokenGenerator.newReference()` (`SecureRandom`). The hyphen means it can never be mistaken for a booking reference: `get_booking` and `cancel_booking` reject it with `VALIDATION_ERROR` (`^[A-Za-z0-9]{6}$`). Uniqueness: `existsByReference` with up to 3 draws, `UNIQUE` as the safety net, the same pattern as bookings.
- `status`: always `OPEN` (the only status for now).
- `nextStep`: a fixed text, like the other tools' `nextStep`.
- The email and the summary are not echoed back (the user just agreed to them; the privacy rule says not to repeat the email without need).

Errors: `VALIDATION_ERROR` (and `INTERNAL_ERROR`, as for every tool). No new server codes. In the assistant, `EMAIL_NOT_FROM_USER` also applies (see below).

Example error, `{"category":"COMPLAINT","email":"jane.doe@example.com","summary":"   "}`:
```json
{"error": {"code": "VALIDATION_ERROR", "message": "summary is required"}}
```

**Consent is prompt-enforced (owner decision).** There is no token and no `ConfirmationGuard` check: a ticket moves no money and changes no booking, so the two-step token pattern of ADR 0003 is not used. The description and the system prompt (architecture.md section 5, rule 10) tell the model to show the summary and wait for an explicit yes in a later message. Code does not stop a model that calls the tool in the same turn; the worst case is an unwanted ticket, which staff close.

**What the assistant adds around this tool:**
- `EmailGuard` (ADR 0009 addendum) applies to it as to `prepare_booking`: the `email` must appear in one of the user's own messages, otherwise `EMAIL_NOT_FROM_USER` and no call to the server. (`EmailGuard` checks the set `prepare_booking`, `create_support_ticket`.)
- **No retry.** The assistant's one retry on an I/O error does not apply (see "Retry in the assistant"). An I/O error on this tool ends the request with 503, and the outcome is unknown: the ticket may or may not exist. If the user asks again, a second ticket can be created; staff merge duplicates.

**Logging.** The tool log line is the usual `tool=create_support_ticket outcome=ok durationMs=...`. Never the email, name, summary, booking reference or ticket reference.
