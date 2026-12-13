# UI contract (frontend/)

Status: contract for Phase 3b (ADR 0010). The SPA is a thin client of `POST /api/chat/stream` (docs/api/assistant-openapi.yaml). Every booking rule, including the two-step confirmation and the same-request guard (ADR 0009), stays on the server; the browser never re-implements or skips one.

## 1. Page

One landing page for **Aurora Air (AU), a fictional airline**. Neutral look: own colours, no real airline logo, livery, fare or policy. Visible on the page (header strip and footer): "Independent demo project, not affiliated with any airline. All flights, prices and bookings are fictional." No booking form (it would need the deferred REST API, ADR 0007).

Content, all static: a hero with a button "Ask the assistant" (opens the widget), a short "What you can ask" list (search flights, baggage and fare rules, book with a confirmation step, cancel), and the fictional network as plain text (Amsterdam, London, Paris, Frankfurt, Madrid, Rome, Copenhagen, Dublin, New York, the seeded airports). No external fonts, images or scripts (system font stack; the CSP in section 10 allows only `'self'`).

## 2. Components and files

| File | Role |
|---|---|
| `src/main.tsx`, `src/App.tsx` | Mount; `App` renders `LandingPage` and `AssistantWidget` |
| `src/landing/LandingPage.tsx` | The static page (section 1) |
| `src/assistant/AssistantWidget.tsx` | Bubble button bottom-right, the panel (open/close), header with title, debug toggle and "New conversation". Owns the draft text and the textarea ref (so a starter suggestion can fill and focus it) and the status announcement (section 9) |
| `src/assistant/useChat.ts` | The only owner of chat state: messages, status, `send(text)`, `stop()`, `newConversation()` |
| `src/assistant/MessageList.tsx`, `MessageItem.tsx` | Messages; a user message shows its text as typed; an assistant message shows `MessageText`, `SourceChips`, `ErrorNotice` and (debug on) its correlation id |
| `src/assistant/MessageText.tsx` | Renders an assistant message's text as the small Markdown subset of section 4; the only file that imports `react-markdown` |
| `src/assistant/SourceChips.tsx` | One chip per `sources` entry: `section` as the label, `source` (file) as secondary text, title attribute `title - section (source)` |
| `src/assistant/QuickReplies.tsx`, `quickReplies.ts` | The "Yes"/"No" buttons and the pure rule of section 5 |
| `src/assistant/StarterSuggestions.tsx`, `starters.ts` | The starter buttons of the empty widget and their fixed texts (section 5) |
| `src/assistant/Composer.tsx` | Controlled textarea (`maxLength=2000`; value and setter from `AssistantWidget`), Send button, Stop button while streaming |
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

### Rendering the text

User messages are shown as typed: plain text with `white-space: pre-wrap`, no Markdown.

Assistant text is untrusted model output. `MessageText` renders it as a small Markdown subset with `react-markdown` (owner answer OQ-3b-4, ADR 0010):

```tsx
import Markdown from 'react-markdown';

// The allow-list is the sanitiser: nothing outside it becomes an element.
const ALLOWED = ['p', 'strong', 'em', 'ul', 'ol', 'li', 'code', 'pre', 'br'];

<Markdown allowedElements={ALLOWED} unwrapDisallowed>{text}</Markdown>
```

- react-markdown parses the text into a tree and builds React elements from it. There is no HTML string, and `dangerouslySetInnerHTML` is never used anywhere in the SPA.
- Only the allowed elements are created. Any other element (heading, link, image, blockquote, rule) is replaced by its children (`unwrapDisallowed`): its text stays, the tag goes. An element with no children, such as an image, disappears.
- **Links are not rendered as links.** `[text](url)` shows only `text`: no anchor, no URL, nothing to click. The assistant has no reason to send links (all data is fictional), and a clickable model-written URL would be a phishing path.
- **Raw HTML is shown as literal text.** react-markdown turns HTML in the Markdown into a text node by default, so `<script>` or `<img onerror=...>` appears as typed and never becomes an element. `skipHtml` is not set: it would drop such text, and also drop harmless text the model may write in angle brackets, such as `<email address>`.
- No `remarkPlugins`, `rehypePlugins` or `components`, and the default `urlTransform`. Without `remark-gfm` there are no tables, strikethrough or autolinks; they stay as plain text.
- Paragraphs keep the model's single line breaks (`white-space: pre-line` on `p` only, in `MessageText.module.css`). CommonMark would join those lines into one, and the model often writes one fact per line. Not on `li`: `white-space` is inherited and react-markdown leaves newline text nodes between the children of an `li`, so `pre-line` there showed blank lines around and inside nested lists (list items are written one per line anyway).
- The text is rendered as it streams: each `token` event re-renders the message from the whole text so far. An unfinished `**bold` shows its `**` until the closing pair arrives. Re-parsing a reply of a few KB per token is cheap; no throttling.
- `message.text` stays the raw text as streamed (the Markdown source). Only the display is rendered; the quick-reply rule (section 5) reads the raw text.

The CSP (section 10) is unchanged: react-markdown is bundled into `/assets/`, creates elements through React, and loads nothing external. The manual check with `make up` confirms that a reply with bold text and a list causes no CSP error in the browser console.

## 5. Quick replies and starter suggestions

### Quick replies ("Yes" / "No")

Rule (`showQuickReplies(messages, status)` in `quickReplies.ts`, unit tested; it calls the exported pure function `isConfirmationQuestion(text)` for condition 3):

Show the two buttons under an assistant message when **all** hold:
1. it is the last message in the list and the widget `status` is `idle`;
2. its status is `done`;
3. `isConfirmationQuestion(text)`: its **last non-empty line**, lowercased, contains `?` and at least one of: `yes`, `confirm`, `shall i`, `do you want`, `would you like me to`, `go ahead`.

That matches the confirmation questions the system prompt asks for ("Is the email correct, and shall I book it? (yes/no)", "Cancel anyway? (yes/no)", "Do you want me to cancel it?") and not open questions like "Which flight would you like?". A false positive is harmless: a button only sends the text **"Yes"** or **"No"** as a normal user message through `send()`, exactly as if typed, so the server-side guard and the model's own check still apply. The rule never looks at prices, tokens, references or tool results (the browser does not see tool calls). After a click the buttons disappear (a new message is last) and focus goes back to the textarea.

The rule reads the raw `message.text` (the Markdown source), not the rendered output. Markdown signs do not get in the way: `**Shall I book it?** (yes/no)` lowercased still contains `?` and `shall i`. The rule does not strip them.

### Starter suggestions (empty widget)

When the message list is empty, the widget shows three suggestions under the heading "Try asking" (owner answer OQ-3b-5). Each is a real `<button type="button">` whose label is the full text below, in a `<ul>`. A click **replaces** the textarea's text with that text and moves focus to the textarea, with the cursor at the end. It never sends: the user can edit (for example the date) and then presses Send or Enter.

The texts, fixed in `starters.ts`:

| Text | What it shows | Why it works with the seed data |
|---|---|---|
| `Find flights from Amsterdam to London tomorrow` | `search_flights`, then the two-step booking with the Yes/No quick replies | AU101 AMS-LHR flies on day offsets 0, 1, 2, 3, 5, 7, ... (V2 seed), so "tomorrow" has a flight while the database is up to two days old (when it is one day old, tomorrow's Economy Saver is sold out, which is itself a demo case). The `search_flights` description makes the model search LHR for London (docs/eval-results.md, run 3: happy-path-booking 3/3). |
| `How many cabin bags can I bring?` | RAG answer with a source chip | Answered by `baggage.md`, section "Cabin baggage" (one cabin bag up to 8 kg plus a personal item; two for Business). The same question is used by `RetrievalIntegrationTest` and `ChatStreamSourcesIntegrationTest` (stub models); with the real embedding model, the close golden questions `cabin-bag-weight` and `business-cabin-bags` (rag-golden.yaml) keep their `baggage.md` chunk at the 0.42 threshold (eval-results.md: every answerable question kept). This exact wording has not been run against the real model. |
| `Show my bookings. My email is jane.doe@example.com and my last name is Doe.` | `list_bookings_by_email` with both facts it requires | Seed bookings K7Q2ZP (AU101, day +5) and P9X3LM (AU102, day +6) belong to jane.doe@example.com with passenger Jane Doe. The email and name are the fictional demo account, not user data. |

Like the rest of the seed, the dates age: run `make reset` before a demo. A starter is only a prompt; if the data has aged, the assistant says there are no flights, which is still a correct answer.

When they show: exactly when the message list is empty. That covers a fresh widget, the state after "New conversation", and a reload with a stored id; in the last case they appear below the "Continuing your previous conversation" note (section 8), and both stay until the first message. An empty list means no request is in flight (`newConversation()` aborts first), so the buttons are never shown while streaming. They disappear as soon as a message is in the list, and come back only when the list is empty again.

## 6. Errors

`ChatError = { title, detail, code?, correlationId?, errors?: {field, message}[] }`, built from a `ProblemDetail` (section 4, step 2, or an `error` event) or from the client-side texts above (no code). `ErrorNotice` shows: `detail` (or `title` when there is no detail), then `code` and `correlationId` in a small monospace line when present, and for `VALIDATION_ERROR` each `field: message`. Errors are always shown, not only in debug mode. No automatic retry: the user sends again.

The 429 `RATE_LIMITED` comes from nginx (section 10), not from the assistant, in the same problem format with `Content-Type: application/problem+json`, so step 2 of section 4 shows it like any other problem: the detail ("Too many requests from your network address. Please wait a few seconds and try again."), then `RATE_LIMITED` and the correlation id. That id is generated by nginx (`$request_id`): the request never reached the assistant, so the id is in none of its logs. The SPA does nothing special for it and does not read `Retry-After`.

Codes the UI can meet: `VALIDATION_ERROR` (400, also 415/406), `MODEL_UNAVAILABLE` (502, usually as an `error` event), `BOOKING_SERVICE_UNAVAILABLE` (503, before the stream or as an `error` event), `INTERNAL_ERROR` (500), `NOT_FOUND` (404), `RATE_LIMITED` (429, before the stream). Tool errors such as an expired token are not errors here: the model explains them in the reply.

## 7. Debug toggle

A checkbox "Show debug info" in the widget header, off by default, kept in React state only. When on, each assistant message shows `correlation id: <id>` (from the response header; for errors the `correlationId` of the problem, which is the same value). That is the id to grep in `make logs` on both apps. The client never logs message text, emails, names, tokens or references to the console.

## 8. localStorage

Exactly one key: `aurora.conversationId`, a UUID.
- On start: read it; if missing or not a UUID (same pattern as the server), create one with `crypto.randomUUID()` and store it.
- "New conversation": abort a running stream, create and store a new UUID, clear the messages.
- Messages are never stored. After a reload the list is empty, but the server still has the conversation for this id (until it expires, 7 days after its first message; an hourly purge job deletes it, so after that the same id starts an empty conversation), so when the id came from storage the empty widget shows: "Continuing your previous conversation (earlier messages are not shown). Start a new conversation" (a button). The starter suggestions (section 5) show below this note.
- `crypto.randomUUID()` needs a secure context: `http://localhost`, `http://127.0.0.1` and HTTPS qualify.

## 9. Accessibility

- The bubble is a `<button>` with `aria-label="Open the Aurora Air assistant"`, `aria-expanded` and `aria-controls` pointing at the panel. The panel is a non-modal dialog (`role="dialog"`, `aria-labelledby` its title), so the page stays usable.
- Opening moves focus to the textarea; Escape (inside the panel) closes it and returns focus to the bubble.
- Enter sends, Shift+Enter makes a new line. The textarea has a visible `<label>` (may be visually hidden) "Message".
- The message list is an `<ol aria-label="Conversation">` and is **not** a live region (it would read every token). One visually hidden `role="status"` element (`aria-live="polite"`) announces: "Assistant is replying" at start, the reply at `done`, the error detail at `error`, "Reply stopped" at abort.
- The reply is announced as the words the user sees, not the Markdown source (no "star star" for `**`). `MessageText` puts `data-message-text` on its wrapper element; after the render in which the last assistant message becomes `done`, `AssistantWidget` (in an effect) sets the status text to the `textContent` of the last `[data-message-text]` element in the list. Raw text is never announced.
- All controls are real buttons with visible focus outlines; colour contrast at least WCAG AA; animations off under `prefers-reduced-motion`.

## 10. nginx (frontend container)

Image `nginx:1.30.9-alpine`, run as the non-root `nginx` user, listening on 8080. Files: `frontend/nginx/nginx.conf` (main) and `frontend/nginx/templates/default.conf.template` (the server block). The image's entrypoint runs `envsubst` on `/etc/nginx/templates/*.template` into `/etc/nginx/conf.d/`; set `NGINX_ENVSUBST_FILTER=^ASSISTANT_URL$` so only that variable is replaced (nginx's own `$uri`, `$host` stay). The Dockerfile deletes the image's `conf.d/default.conf` (it listens on 80, which a non-root user cannot bind) and gives the `nginx` user write access to `/etc/nginx/conf.d`.

Rules:
- Main config: `pid /tmp/nginx.pid;` and every `*_temp_path` under `/tmp` (the official image's documented way to run non-root); no `user` directive; `server_tokens off`.
- `location /` serves `/usr/share/nginx/html` with `try_files $uri /index.html`. `index.html` gets `expires -1` (no cache, so a new build shows at once); `/assets/` (hashed file names) gets `expires 1y`. Use `expires`, not `add_header`, in locations: an `add_header` in a location drops the server-level security headers.
- Security headers at server level, `always`: `Content-Security-Policy: default-src 'self'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'self'; form-action 'self'`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`.
- Proxy only the public endpoints, as exact matches: `location = /api/chat`, `location = /api/chat/stream`, `location = /api/health`. Any other `/api/` path returns 404 from nginx. `/api/admin/ingest` is not reachable through the frontend (the admin key stays the real control on the assistant). nginx picks the location on the normalised path but forwards the original request path (there is no URI part in `proxy_pass`), so for example `/api/./chat` reaches the assistant as typed. Anything nginx normalises to `/api/chat` is normalised the same way by the assistant's Tomcat, or rejected by it, and the admin key on the assistant is the real control for `/api/admin/**`. So "any other `/api/` path returns 404" means any path that does not normalise to one of the three; the 404 is a convenience, not the security boundary.
- In each proxied location: `proxy_pass ${ASSISTANT_URL};` (no URI part, so the request path goes upstream unchanged and matches the `instance` in ProblemDetails), `proxy_http_version 1.1;`, `proxy_set_header Connection "";`, `proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;`, `proxy_set_header X-Forwarded-Proto $scheme;`, `proxy_connect_timeout 5s;` (when the assistant container has just gone away, the default 60 s left the first request hanging in the Phase 3b smoke test; a connect on the private network takes milliseconds).
- `/api/chat` also has `proxy_read_timeout 130s;` (same as the stream): the default 60 s is shorter than one model call with its retry, so nginx would answer 504 while the assistant went on. See docs/architecture.md, "Timeouts and retries".
- For the stream (`/api/chat/stream`) also: `proxy_buffering off;` (each event reaches the browser at once), `proxy_cache off;`, `proxy_read_timeout 130s;` (the time between two reads from the assistant; longer than the assistant's `spring.mvc.async.request-timeout: 120s`, so the assistant, not the proxy, ends a stream that is too slow; a tool loop can be silent for a while). gzip stays off (the default).
- Headers: nginx passes upstream response headers through by default (it hides only `Date`, `Server`, `X-Pad`, `X-Accel-*`), so `X-Correlation-Id` reaches the browser; same origin, so JavaScript can read it with no `Access-Control-Expose-Headers`. A client's `X-Correlation-Id` request header is also passed upstream unchanged.
- Rate limit: `limit_req_zone $binary_remote_addr zone=chat:10m rate=10r/m;` above the `server` block (the template is included in the `http` context, where that directive is allowed) and `limit_req zone=chat burst=5 nodelay;` in `location = /api/chat` and `location = /api/chat/stream`, so both share one allowance per client address: six requests in a row pass, then one about every 6 s. `/api/health` and the static files are not limited. `limit_req_status 429;` and `error_page 429 @rate_limited;` at server level; the named location `@rate_limited` returns the fixed problem body (`title`, `status`, `detail`, `instance`, `code: RATE_LIMITED`, `correlationId`) with `default_type application/problem+json`, `Retry-After: 7`, `X-Correlation-Id: $request_id`, and repeats the three security headers (an `add_header` in a location drops the server-level ones). The key is the address nginx sees; `X-Forwarded-For` is not trusted. Locally everything on the host reaches nginx through the Docker bridge, so all clients share one bucket. Behind Railway's edge proxy (Phase 4) the real client IP must first be restored with `set_real_ip_from` (Railway's proxy range only) and `real_ip_header`; decided then. Checked by `frontend/nginx/test-rate-limit.sh` (`make test-nginx`, also part of `make test`).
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
- `quickReplies.ts`: `isConfirmationQuestion(text)` on the examples in section 5 (positive and negative) and `showQuickReplies(messages, status)`, a confirmation question wrapped in `**` still matches, and no buttons while streaming, after an error or on an older message.
- `MessageText`: `**bold**` renders a `strong` element and a `- a` / `- b` list renders `ul` with two `li`; a fenced block renders `pre` > `code`; a heading `### Title` shows its text with no `h3`. Hostile model text never becomes a live element: for `<script>alert(1)</script>`, `<img src=x onerror="alert(1)">` and `[click](javascript:alert(1))`, the rendered container has no `script`, `img` or `a` element and no element with an `on*` or `href` attribute; the first two appear as literal text, the link as its text `click` only. `![x](https://example.com/x.png)` creates no `img`. A user message containing `**x**` shows the `**` as typed.
- Starter suggestions: the empty widget shows the three buttons with the exact texts of section 5, also below the "Continuing your previous conversation" note; a click puts the text in the textarea, focuses it and calls no `fetch`; after a message is sent they are gone; after "New conversation" they are back.
- `conversationId.ts`: created when missing or invalid, reused when valid, replaced by "New conversation".
- Widget with a mocked `fetch` that returns a `Response` whose body is a `ReadableStream` of scripted events: tokens appear in order; chips from `sources`; `done` shows quick replies when the rule holds; clicking "Yes" posts `{"conversationId": <same id>, "message": "Yes"}`; an `error` event and a 503 problem before the stream show detail, code and correlation id; a non-JSON 502 shows the generic text; Stop leaves the partial text with the aborted note; "New conversation" clears the list and changes the stored id; the debug toggle shows the header's correlation id; Enter sends, Shift+Enter does not, Escape closes and focuses the bubble; the request body never appears in a URL; streamed tokens `**Saver**` and ` fare` end as a `strong` element followed by text; at `done` the status region holds the rendered words (`Saver fare`), not `**`.
- nginx config is not unit tested in Vitest. The rate limit has its own script, `frontend/nginx/test-rate-limit.sh` (`make test-nginx`): the real template in a container in front of a fake assistant. The rest of the config is checked by hand with `make up` (stream arrives token by token, `/api/admin/ingest` gives 404, the correlation id header is present, a reply with bold text and a list renders with no CSP error in the browser console) and noted as untested in the worker report.
