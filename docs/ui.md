# UI contract (frontend/)

Status: contract for Phase 3b (ADR 0010). The SPA is a thin client of `POST /api/chat/stream` (docs/api/assistant-openapi.yaml). Every booking rule, including the two-step confirmation and the same-request guard (ADR 0009), stays on the server; the browser never re-implements or skips one.

## 1. Page

One landing page for **Aurora Air (AU), a fictional airline**. Neutral look: own colours, no real airline logo, livery, fare or policy. Visible on the page (header strip and footer): "Independent demo project, not affiliated with any airline. All flights, prices and bookings are fictional." No booking form (it would need the deferred REST API, ADR 0007).

Content, all static: a hero with a button "Ask the assistant" (opens the widget), a short "What you can ask" list (search flights, baggage and fare rules, book with a confirmation step, cancel), and the fictional network as plain text (Amsterdam, London, Paris, Frankfurt, Madrid, Rome, Copenhagen, Dublin, New York, the seeded airports). No external fonts, images or scripts (system font stack; the CSP in section 7 allows only `'self'`).

## 2. Components and files

| File | Role |
|---|---|
| `src/main.tsx`, `src/App.tsx` | Mount; `App` renders `LandingPage` and `AssistantWidget` |
| `src/landing/LandingPage.tsx` | The static page (section 1) |
| `src/assistant/AssistantWidget.tsx` | Bubble button bottom-right, the panel (open/close), header with title, debug toggle and "New conversation" |
| `src/assistant/useChat.ts` | The only state owner: messages, status, `send(text)`, `stop()`, `newConversation()` |
| `src/assistant/MessageList.tsx`, `MessageItem.tsx` | Messages; an assistant message shows its text, `SourceChips`, `ErrorNotice` and (debug on) its correlation id |
| `src/assistant/SourceChips.tsx` | One chip per `sources` entry: `section` as the label, `source` (file) as secondary text, title attribute `title - section (source)` |
| `src/assistant/QuickReplies.tsx`, `quickReplies.ts` | The "Yes"/"No" buttons and the pure rule of section 5 |
| `src/assistant/Composer.tsx` | Textarea (`maxLength=2000`), Send button, Stop button while streaming |
| `src/assistant/ErrorNotice.tsx` | Renders a `ChatError` (section 6) |
| `src/assistant/conversationId.ts` | localStorage read/write (section 8) |
| `src/api/types.ts` | Hand-written types from the OpenAPI contract: `ChatRequest`, `SourceRef`, `ProblemDetail` |
| `src/api/sse.ts` | Pure SSE parser (section 4), no I/O |
| `src/api/chatStream.ts` | `fetch` + reader + parser; calls back `onToken`, `onSources`, `onDone`, `onError`; returns the correlation id |

Messages are `{ id, role: 'user' | 'assistant', text, status, sources, correlationId?, error? }`, kept in React state only. Assistant `status`: `streaming`, `done`, `error`, `aborted`.

## 3. States

The widget has one `status`:

| Status | Meaning | Composer | Quick replies |
|---|---|---|---|
| `idle` | Nothing in flight (also after done, error or abort) | Send enabled when the text is not blank | Shown if the rule in section 5 holds for the last message |
| `streaming` | A request is open | Send disabled (Enter does nothing), Stop shown | Hidden |

The last assistant message carries the outcome:
- `done`: the `done` event arrived. Text and chips are final.
- `error`: a problem before the stream (non-2xx), an `error` event, a network failure, or a stream that closed without `done` or `error`. The partial text stays; `ErrorNotice` is shown under it.
- `aborted`: the user pressed Stop or started a new conversation. The partial text stays, with the note "Stopped. An action that had already started (for example a booking) may still have completed; ask the assistant to check." This is true: the server finishes a running tool call and stores the turn even when the client leaves (ChatStreamAbortIntegrationTest).

Abort happens on Stop, on "New conversation", and when the page unloads. Closing the widget does **not** abort: it only hides the panel, and the reply is there when it opens again.

## 4. Streaming and SSE parsing

Request (the only API call the SPA makes):

```
POST /api/chat/stream
Content-Type: application/json
Accept: text/event-stream
{"conversationId":"<uuid from localStorage>","message":"<text as typed>"}
```

with an `AbortController` signal. No `X-Correlation-Id` is sent; the server makes one.

Response handling:
1. `fetch` rejects with `AbortError`: status `aborted`. Any other rejection: error "The assistant could not be reached. Check that the stack is running." (no code).
2. `!response.ok`: if `Content-Type` contains `json`, parse the body as `ProblemDetail`; otherwise (for example nginx's own HTML 502 page when the assistant is down) use "The assistant could not be reached (HTTP <status>)." Status `error`.
3. `response.ok`: read `X-Correlation-Id` from the response headers and store it on the assistant message, then read `response.body` with `getReader()` and a `TextDecoder` (`decode(chunk, { stream: true })`).

Parsing rules (`api/sse.ts`, following the SSE format of the WHATWG HTML spec, restricted to what the server sends):
- Keep a buffer; split it into lines on `\n` (drop a trailing `\r`). The last, incomplete line stays in the buffer for the next chunk. A network chunk can end in the middle of a line or of a multi-byte character, which is why both the buffer and `stream: true` are needed.
- A line `event:<name>` sets the event name (strip one leading space).
- A line `data:<value>` appends `<value>` to the data, after removing **exactly one** leading space if present. Several `data` lines in one event are joined with `\n` (a token that contains a newline arrives that way).
- A line starting with `:` is a comment: ignore. Other fields (`id`, `retry`) are ignored.
- An empty line dispatches the event (name defaults to `message`) and resets name and data. Nothing is dispatched for an empty data with no event name.
- Spring writes `event:token` (no space) and `data: <text>` (one space), so ` up to` arrives as `data:  up to` and must come out as ` up to`. Tokens are raw text, never JSON-parsed.

Events:

| Event | Data | Client action |
|---|---|---|
| `token` | raw text | append to the message text |
| `sources` | JSON array of `{source,title,section}` | set the chips (an empty array shows none) |
| `done` | JSON `{"conversationId": ...}` | status `done` |
| `error` | JSON `ProblemDetail` | status `error` with that problem |
| anything else | - | ignore (forward compatible) |

When the body ends without `done` or `error`, the message gets status `error` with "The connection closed before the reply was complete." (no code).

Message text is rendered as plain text with `white-space: pre-wrap`. No Markdown rendering and never `dangerouslySetInnerHTML`: model output is untrusted, and plain text needs no sanitiser. Markdown signs (`**`) therefore show as typed (open question in PROGRESS.md).

## 5. Quick replies ("Yes" / "No")

Rule (a pure function `showQuickReplies(message)` in `quickReplies.ts`, unit tested):

Show the two buttons under an assistant message when **all** hold:
1. it is the last message in the list and the widget is `idle`;
2. its status is `done`;
3. its **last non-empty line**, lowercased, contains `?` and at least one of: `yes`, `confirm`, `shall i`, `do you want`, `would you like me to`, `go ahead`.

That matches the confirmation questions the system prompt asks for ("Is the email correct, and shall I book it? (yes/no)", "Cancel anyway? (yes/no)", "Do you want me to cancel it?") and not open questions like "Which flight would you like?". A false positive is harmless: a button only sends the text **"Yes"** or **"No"** as a normal user message through `send()`, exactly as if typed, so the server-side guard and the model's own check still apply. The rule never looks at prices, tokens, references or tool results (the browser does not see tool calls). After a click the buttons disappear (a new message is last) and focus goes back to the textarea.

## 6. Errors

`ChatError = { title, detail, code?, correlationId?, errors?: {field, message}[] }`, built from a `ProblemDetail` (section 4, step 2, or an `error` event) or from the client-side texts above (no code). `ErrorNotice` shows: `detail` (or `title` when there is no detail), then `code` and `correlationId` in a small monospace line when present, and for `VALIDATION_ERROR` each `field: message`. Errors are always shown, not only in debug mode. No automatic retry: the user sends again.

Codes the UI can meet: `VALIDATION_ERROR` (400, also 415/406), `MODEL_UNAVAILABLE` (502, usually as an `error` event), `BOOKING_SERVICE_UNAVAILABLE` (503, before the stream or as an `error` event), `INTERNAL_ERROR` (500), `NOT_FOUND` (404). Tool errors such as an expired token are not errors here: the model explains them in the reply.

## 7. Debug toggle

A checkbox "Show debug info" in the widget header, off by default, kept in React state only. When on, each assistant message shows `correlation id: <id>` (from the response header; for errors the `correlationId` of the problem, which is the same value). That is the id to grep in `make logs` on both apps. The client never logs message text, emails, names, tokens or references to the console.

## 8. localStorage

Exactly one key: `aurora.conversationId`, a UUID.
- On start: read it; if missing or not a UUID (same pattern as the server), create one with `crypto.randomUUID()` and store it.
- "New conversation": abort a running stream, create and store a new UUID, clear the messages.
- Messages are never stored. After a reload the list is empty, but the server still has the conversation for this id (7 days), so when the id came from storage the empty widget shows: "Continuing your previous conversation (earlier messages are not shown). Start a new conversation" (a button).
- `crypto.randomUUID()` needs a secure context: `http://localhost`, `http://127.0.0.1` and HTTPS qualify.

## 9. Accessibility

- The bubble is a `<button>` with `aria-label="Open the Aurora Air assistant"`, `aria-expanded` and `aria-controls` pointing at the panel. The panel is a non-modal dialog (`role="dialog"`, `aria-labelledby` its title), so the page stays usable.
- Opening moves focus to the textarea; Escape (inside the panel) closes it and returns focus to the bubble.
- Enter sends, Shift+Enter makes a new line. The textarea has a visible `<label>` (may be visually hidden) "Message".
- The message list is an `<ol aria-label="Conversation">` and is **not** a live region (it would read every token). One visually hidden `role="status"` element (`aria-live="polite"`) announces: "Assistant is replying" at start, the full reply text at `done`, the error detail at `error`, "Reply stopped" at abort.
- All controls are real buttons with visible focus outlines; colour contrast at least WCAG AA; animations off under `prefers-reduced-motion`.

## 10. nginx (frontend container)

Image `nginx:1.30.9-alpine`, run as the non-root `nginx` user, listening on 8080. Files: `frontend/nginx/nginx.conf` (main) and `frontend/nginx/templates/default.conf.template` (the server block). The image's entrypoint runs `envsubst` on `/etc/nginx/templates/*.template` into `/etc/nginx/conf.d/`; set `NGINX_ENVSUBST_FILTER=^ASSISTANT_URL$` so only that variable is replaced (nginx's own `$uri`, `$host` stay). The Dockerfile deletes the image's `conf.d/default.conf` (it listens on 80, which a non-root user cannot bind) and gives the `nginx` user write access to `/etc/nginx/conf.d`.

Rules:
- Main config: `pid /tmp/nginx.pid;` and every `*_temp_path` under `/tmp` (the official image's documented way to run non-root); no `user` directive; `server_tokens off`.
- `location /` serves `/usr/share/nginx/html` with `try_files $uri /index.html`. `index.html` gets `expires -1` (no cache, so a new build shows at once); `/assets/` (hashed file names) gets `expires 1y`. Use `expires`, not `add_header`, in locations: an `add_header` in a location drops the server-level security headers.
- Security headers at server level, `always`: `Content-Security-Policy: default-src 'self'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'self'; form-action 'self'`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`.
- Proxy only the public endpoints, as exact matches: `location = /api/chat`, `location = /api/chat/stream`, `location = /api/health`. Any other `/api/` path returns 404 from nginx. `/api/admin/ingest` is not reachable through the frontend (the admin key stays the real control on the assistant).
- In each proxied location: `proxy_pass ${ASSISTANT_URL};` (no URI part, so the request path goes upstream unchanged and matches the `instance` in ProblemDetails), `proxy_http_version 1.1;`, `proxy_set_header Connection "";`, `proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;`, `proxy_set_header X-Forwarded-Proto $scheme;`.
- For the stream (`/api/chat/stream`) also: `proxy_buffering off;` (each event reaches the browser at once), `proxy_cache off;`, `proxy_read_timeout 130s;` (the time between two reads from the assistant; longer than the assistant's `spring.mvc.async.request-timeout: 120s`, so the assistant, not the proxy, ends a stream that is too slow; a tool loop can be silent for a while). gzip stays off (the default).
- Headers: nginx passes upstream response headers through by default (it hides only `Date`, `Server`, `X-Pad`, `X-Accel-*`), so `X-Correlation-Id` reaches the browser; same origin, so JavaScript can read it with no `Access-Control-Expose-Headers`. A client's `X-Correlation-Id` request header is also passed upstream unchanged.
- Access log: the default format logs the request line (`POST /api/chat/stream HTTP/1.1`), never the body, so no message text is logged.
- When the assistant is down, nginx answers 502 with its own HTML page; the SPA handles a non-JSON error body (section 4).
- Healthcheck: `wget -q --spider http://127.0.0.1:8080/` (busybox), so the frontend's health does not depend on the assistant.

Compose: service `frontend`, build context `./frontend`, `ASSISTANT_URL=http://booking-assistant:8080`, ports `127.0.0.1:3000:8080`, `depends_on: booking-assistant: condition: service_healthy`. Port 3000 because Vite's dev server uses 5173: the stack and `npm run dev` can run at the same time and each URL means one thing.

## 11. Dev setup

```
cd frontend
npm ci
npm run dev        # http://localhost:5173, /api proxied to http://localhost:8080
```

`vite.config.ts`: `server: { port: 5173, strictPort: true, proxy: { '/api': 'http://localhost:8080' } }` (Vite 8's `server.proxy`, built on http-proxy-3). The assistant runs either from `make up` (published on 127.0.0.1:8080) or with `./mvnw -pl booking-assistant spring-boot:run`. The dev proxy forwards every `/api` path; only nginx restricts them.

Scripts in `package.json`: `dev` (`vite`), `build` (`vite build`), `lint` (`eslint .`), `typecheck` (`tsc --noEmit`), `test` (`vitest run`). Exact versions (`.npmrc` with `save-exact=true`), `package-lock.json` committed, `"engines": { "node": "^26.15.0" }` and `.nvmrc` `26.15.0`. `tsconfig.json`: `strict: true`, `noUncheckedIndexedAccess: true`, `jsx: react-jsx`, `moduleResolution: bundler`.

## 12. Tests (Vitest + React Testing Library, jsdom, no network, no real model)

- `sse.ts`: chunk boundaries inside a line and inside a UTF-8 character, one-space stripping (`data:  up to` -> ` up to`), multi-line data joined with `\n`, comments and unknown events ignored, `\r\n` line ends.
- `quickReplies.ts`: the examples in section 5 (positive and negative), and no buttons while streaming, after an error or on an older message.
- `conversationId.ts`: created when missing or invalid, reused when valid, replaced by "New conversation".
- Widget with a mocked `fetch` that returns a `Response` whose body is a `ReadableStream` of scripted events: tokens appear in order; chips from `sources`; `done` shows quick replies when the rule holds; clicking "Yes" posts `{"conversationId": <same id>, "message": "Yes"}`; an `error` event and a 503 problem before the stream show detail, code and correlation id; a non-JSON 502 shows the generic text; Stop leaves the partial text with the aborted note; "New conversation" clears the list and changes the stored id; the debug toggle shows the header's correlation id; Enter sends, Shift+Enter does not, Escape closes and focuses the bubble; the request body never appears in a URL.
- nginx config is not unit tested; it is checked by hand with `make up` (stream arrives token by token, `/api/admin/ingest` gives 404, the correlation id header is present) and noted as untested in the worker report.
