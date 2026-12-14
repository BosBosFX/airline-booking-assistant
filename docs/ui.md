# UI contract (frontend/)

Status: contract for Phase 3b (ADR 0010). The SPA is a thin client of `POST /api/chat/stream` (docs/api/assistant-openapi.yaml). Every booking rule, including the two-step confirmation and the same-request guard (ADR 0009), stays on the server; the browser never re-implements or skips one.

**Revision 2026-12-14 (round U2, brand Oases Airlines).** Sections 1 to 12 keep the behaviour contract (API, streaming, parsing, quick replies, errors, debug, storage, accessibility rules, nginx, tests). The look, the page content and the widget design are redesigned in **section 13**, which wins over sections 1 to 12 wherever they disagree on appearance or copy. Places in sections 1 to 12 that changed are marked "Revised 2026-12-14". The brand is **Oases Airlines**; the airline code is `OX` (fictional, ADR 0013); the page itself shows no code.

## 1. Page

Revised 2026-12-14. One landing page for **Oases Airlines, a fictional airline with its hub in Dubai (DXB)**. Own colours, no real airline logo, livery, fare, slogan or policy. Visible on the page: the sentence "Independent demo project, not affiliated with any airline. All flights, prices and bookings are fictional." in the strip at the top and in the footer (one constant, `src/landing/disclaimer.ts`), and the same message in the "An independent demo" section in its own words (section 13.5; it says "It is not affiliated with any airline"). No booking form (it would need the deferred REST API, ADR 0007); every call to action opens the assistant widget, and some of them put a suggested text in its textarea without sending it (section 13.6).

Content, all static: a hero, six capability cards, a three-step "how booking works" strip, a destinations section driven by a data array, the demo notice and the footer. The exact sections and copy are in section 13.5. No external requests of any kind: the two typefaces are self-hosted files from our own origin (section 13.4), the pictures are SVG and CSS that we draw (section 13.9), and the CSP in section 10 (`default-src 'self'; img-src 'self' data:`) stays unchanged.

## 2. Components and files

| File | Role |
|---|---|
| `src/main.tsx`, `src/App.tsx` | Mount; `App` renders `LandingPage` and `AssistantWidget` |
| `src/landing/LandingPage.tsx` | Revised 2026-12-14. The static page: composes the section components below in the order of section 13.5. Takes `onAskAssistant(prefill?: string)` |
| `src/landing/{SkipLink,DemoStrip,SiteHeader,Hero,Capabilities,HowItWorks,Destinations,DemoNotice,SiteFooter}.tsx` + `.module.css` | Added 2026-12-14. One file per section of section 13.5 |
| `src/shared/Logo.tsx` | Added 2026-12-14. The Oases mark (`LogoMark`, inline SVG, section 13.9) and the wordmark; shared by the landing page (header, footer) and the widget (panel header), so it lives in `shared/`, not `landing/` |
| `src/shared/Chevron.tsx` | Added 2026-12-14. The SVG chevron (section 13.9) used on cards, starters, hero suggestions and text buttons |
| `src/shared/shared.module.css` | Added 2026-12-14. Classes used by both features: container, headings, page buttons, visually hidden |
| `src/assistant/SpeechIcon.tsx` | Added 2026-12-14. The speech icon of the bubble button (section 13.9) |
| `src/landing/capabilities.ts`, `destinations.ts`, `prefills.ts` | Added 2026-12-14. The page's data as plain typed arrays (section 13.5). The destination list is data, not layout: adding a city is one array entry |
| `src/landing/disclaimer.ts` | Added 2026-12-14. The one disclaimer sentence, shown in the strip and the footer |
| `src/styles/tokens.css`, `src/styles/fonts.css` | Added 2026-12-14. The design tokens (section 13.2) and the `@font-face` rules (section 13.4), imported by `global.css` |
| `public/favicon.svg`, `public/fonts/` | Added 2026-12-14. The favicon (the mark with literal hex colours) and the woff2 files plus the two OFL licence texts (section 13.4) |
| `src/assistant/AssistantWidget.tsx` | Bubble button bottom-right, the panel (open/close), header with title, debug toggle and "New conversation". Owns the draft text and the textarea ref (so a starter suggestion can fill and focus it) and the status announcement (section 9). Revised 2026-12-14: also takes a `prefill` prop (section 13.6, "Opening with a suggestion") |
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

The texts, fixed in `starters.ts`. Revised 2026-12-14 for the Oases network (Dubai hub); the first and third text depend on the U1 seed, so frontend-dev checks them against the U1 data contract before building (the rule in the last column):

| Text | What it shows | Why it works with the seed data |
|---|---|---|
| `Find flights from Dubai to London tomorrow` | `search_flights`, then the two-step booking with the Yes/No quick replies | OX101 DXB-LHR flies every day (ADR 0013, docs/db-schema.md section 3), and the system prompt turns a city into its airport (London is LHR). On a database seeded today, tomorrow's OX101 has free seats in all three fares. On a database seeded the day before, "tomorrow" is the seed's day +2, where the Economy Saver is sold out on purpose (a demo case), so the search shows Flex and Business only: run `make reset` before a demo. Before U1: the old text was `Find flights from Amsterdam to London tomorrow`. |
| `How many cabin bags can I bring?` | RAG answer with a source chip | Answered by `baggage.md`, section "Cabin baggage". The same question is used by `RetrievalIntegrationTest` and `ChatStreamSourcesIntegrationTest` (stub models); with the real embedding model, the close golden questions `cabin-bag-weight` and `business-cabin-bags` (rag-golden.yaml) keep their `baggage.md` chunk at the 0.42 threshold (eval-results.md: every answerable question kept). The wording does not depend on the network. This exact wording has not been run against the real model. |
| `Show my bookings. My email is jane.doe@example.com and my last name is Doe.` | `list_bookings_by_email` with both facts it requires | The demo account of the seed: `jane.doe@example.com`, last name Doe, has two bookings (K7Q2ZP and P9X3LM); the U1 seed keeps this account. The email and name are the fictional demo account, not user data. |

Like the rest of the seed, the dates age: run `make reset` before a demo. A starter is only a prompt; if the data has aged, the assistant says there are no flights, which is still a correct answer.

When they show: exactly when the message list is empty. That covers a fresh widget, the state after "New conversation", and a reload with a stored id; in the last case they appear below the "Continuing your previous conversation" note (section 8), and both stay until the first message. An empty list means no request is in flight (`newConversation()` aborts first), so the buttons are never shown while streaming. They disappear as soon as a message is in the list, and come back only when the list is empty again.

## 6. Errors

`ChatError = { title, detail, code?, correlationId?, errors?: {field, message}[] }`, built from a `ProblemDetail` (section 4, step 2, or an `error` event) or from the client-side texts above (no code). `ErrorNotice` shows: `detail` (or `title` when there is no detail), then `code` and `correlationId` in a small monospace line when present, and for `VALIDATION_ERROR` each `field: message`. Errors are always shown, not only in debug mode. No automatic retry: the user sends again.

The 429 `RATE_LIMITED` comes from nginx (section 10), not from the assistant, in the same problem format with `Content-Type: application/problem+json`, so step 2 of section 4 shows it like any other problem: the detail ("Too many requests from your network address. Please wait a few seconds and try again."), then `RATE_LIMITED` and the correlation id. That id is generated by nginx (`$request_id`): the request never reached the assistant, so the id is in none of its logs. The SPA does nothing special for it and does not read `Retry-After`. Revised 2026-12-14: the only special treatment is presentational. `ErrorNotice` picks a lead-in line and a colour variant from the code (section 13.7); there is no timer, no disabled Send button and no retry.

Codes the UI can meet: `VALIDATION_ERROR` (400, also 415/406), `MODEL_UNAVAILABLE` (502, usually as an `error` event), `BOOKING_SERVICE_UNAVAILABLE` (503, before the stream or as an `error` event), `INTERNAL_ERROR` (500), `NOT_FOUND` (404), `RATE_LIMITED` (429, before the stream). Tool errors such as an expired token are not errors here: the model explains them in the reply.

## 7. Debug toggle

A checkbox "Show debug info" in the widget header, off by default, kept in React state only. When on, each assistant message shows `correlation id: <id>` (from the response header; for errors the `correlationId` of the problem, which is the same value). That is the id to grep in `make logs` on both apps. The client never logs message text, emails, names, tokens or references to the console.

## 8. localStorage

Exactly one key: `oases.conversationId`, a UUID (revised 2026-12-14: renamed from `aurora.conversationId` with the brand; an old key is simply ignored, so a browser that has it starts a new conversation).
- On start: read it; if missing or not a UUID (same pattern as the server), create one with `crypto.randomUUID()` and store it.
- "New conversation": abort a running stream, create and store a new UUID, clear the messages.
- Messages are never stored. After a reload the list is empty, but the server still has the conversation for this id (until it expires, 7 days after its first message; an hourly purge job deletes it, so after that the same id starts an empty conversation), so when the id came from storage the empty widget shows: "Continuing your previous conversation (earlier messages are not shown). Start a new conversation" (a button). The starter suggestions (section 5) show below this note.
- `crypto.randomUUID()` needs a secure context: `http://localhost`, `http://127.0.0.1` and HTTPS qualify.

## 9. Accessibility

- The bubble is a `<button>` with `aria-label="Open the Oases Airlines assistant"` (revised 2026-12-14; its visible text is "Assistant", which the name contains, WCAG 2.5.3), `aria-expanded` and `aria-controls` pointing at the panel. The panel is a non-modal dialog (`role="dialog"`, `aria-labelledby` its title), so the page stays usable.
- Opening moves focus to the textarea; Escape (inside the panel) closes it and returns focus to the bubble.
- Enter sends, Shift+Enter makes a new line. The textarea has a visible `<label>` (may be visually hidden) "Message".
- The message list is an `<ol aria-label="Conversation">` and is **not** a live region (it would read every token). One visually hidden `role="status"` element (`aria-live="polite"`) announces: "Assistant is replying" at start, the reply at `done`, the error detail at `error`, "Reply stopped" at abort.
- The reply is announced as the words the user sees, not the Markdown source (no "star star" for `**`). `MessageText` puts `data-message-text` on its wrapper element; after the render in which the last assistant message becomes `done`, `AssistantWidget` (in an effect) sets the status text to the `textContent` of the last `[data-message-text]` element in the list. Raw text is never announced.
- All controls are real buttons with visible focus outlines; colour contrast at least WCAG AA; animations off under `prefers-reduced-motion`.
- Revised 2026-12-14: the page and the widget meet WCAG 2.2 AA with the numbers, focus rules, keyboard paths and reduced-motion rules of section 13.10. Each message in the list gets a visually hidden speaker prefix ("You said: " or "Assistant said: ", outside the `data-message-text` element, so the announcement is unchanged).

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
- Added 2026-12-14 (landing page and redesign, section 13). Landing page: exactly one `h1`; the section headings are `h2` in the order of section 13.5; the exact disclaimer sentence appears in the strip and in the footer, and the demo notice says "It is not affiliated with any airline" in its own words; the destinations list renders one button per entry of `destinations.ts` (12 for the current data) and a destination button, a capability button and a hero chip each open the widget, put their prefill text in the textarea, focus it and call no `fetch`; "Ask the assistant" opens the widget and leaves the draft untouched; `LandingPage` rendered alone has no `form`, no `img` and no element with an `href` other than `#...` anchors; the skip link is the first focusable element. `ErrorNotice`: `errorLeadIn(code)` returns the lead-in of section 13.7 for `RATE_LIMITED`, `MODEL_UNAVAILABLE`, `BOOKING_SERVICE_UNAVAILABLE`, `VALIDATION_ERROR`, no code and any other code; a 429 problem shows the lead-in, the detail, then `RATE_LIMITED` and the correlation id. A user message has the hidden prefix "You said: " and the announcement text (`data-message-text`) does not contain "Assistant said:". `conversationId.ts` uses the key `oases.conversationId`.
- nginx config is not unit tested in Vitest. The rate limit has its own script, `frontend/nginx/test-rate-limit.sh` (`make test-nginx`): the real template in a container in front of a fake assistant. The rest of the config is checked by hand with `make up` (stream arrives token by token, `/api/admin/ingest` gives 404, the correlation id header is present, a reply with bold text and a list renders with no CSP error in the browser console) and noted as untested in the worker report.

## 13. Design: Oases Airlines (revision 2026-12-14, round U2)

Written by the ui-ux-designer; frontend-dev builds it. It replaces the look of the Aurora placeholder and wins over sections 1 to 12 on appearance and copy. It changes no API, streaming, parsing, quick-reply, storage or nginx rule. All colours, sizes and copy below are decisions; nothing is left to guess. The fictional 2-letter airline code is `OX` (ADR 0013); the page copy needs none (section 13.5), so it matters here only for flight numbers in chat examples.

### 13.1 Intent

Premium Gulf, warm (owner decision). In words the owner can say in an interview: deep navy and warm sand, one gold accent used sparingly, a lot of empty space, an elegant serif for headings and a clean sans for everything else, and motion that is only a short fade or lift. It does not look like any real airline: no red, no calligraphy, no falcon, oryx, palm or other animal or plant mark, no slogan, no photography. The brand mark is a gold sun over a dune line, drawn by us (section 13.9).

Rules that keep it simple: plain CSS with CSS modules, design tokens as CSS custom properties in one file (`src/styles/tokens.css`, imported by `global.css`), no UI kit, no icon font, no animation library, no new npm dependency. The only new files that are not code are two typefaces (section 13.4) and SVG drawings.

### 13.2 Design tokens

All tokens are CSS custom properties on `:root`. Components use the semantic names (second table), not the raw palette, so a colour change is one line.

**Palette** (raw values; ratios are in section 13.3)

| Token | Hex | Used for |
|---|---|---|
| `--sand-50` | `#FBF7F0` | Page background, widget body |
| `--sand-100` | `#F3EBDB` | Alternate section background, chips, notes, code background |
| `--sand-200` | `#E6D9BF` | Hairlines and card borders on light; secondary text on dark |
| `--sand-300` | `#CDBA94` | Decorative rules only (never text, never a control boundary) |
| `--white` | `#FFFFFF` | Cards, assistant message bubble, textarea |
| `--navy-900` | `#0B1F3A` | Hero, demo strip, footer, darkest surface |
| `--navy-800` | `#14305A` | Headings, primary buttons, user bubble, widget header, focus ring on light |
| `--navy-700` | `#25497F` | Illustration only (decorative, never text) |
| `--ink` | `#14213A` | Body text |
| `--muted` | `#4B5568` | Secondary text, placeholder, debug line |
| `--gold-300` | `#E3C27E` | Gold text, borders and focus ring on dark surfaces |
| `--gold-400` | `#D4A94F` | Gold fills: hero button, step numbers, bubble ring, logo sun |
| `--gold-500` | `#B88A2E` | Decorative gold border (warning notice edge) |
| `--gold-700` | `#7A5712` | Gold text and small icons on light surfaces |
| `--control-border` | `#707A8E` | Border of the textarea and other form controls |
| `--danger` | `#8A1F17` | Error text, Stop button |
| `--danger-bg` | `#FBE9E6` | Error notice background |
| `--warn-bg` | `#FBF1D9` | Rate-limit notice background (text is `--gold-700`) |

**Semantic aliases** (what components use; `global.css` replaces the old `--ink`, `--muted`, `--navy`, `--accent`, `--accent-ink`, `--paper`, `--page`, `--line`, `--danger-bg`, `--danger-ink`)

| Alias | Value | Meaning |
|---|---|---|
| `--bg` | `var(--sand-50)` | Page |
| `--bg-alt` | `var(--sand-100)` | Alternate section |
| `--bg-dark` | `var(--navy-900)` | Dark surface |
| `--surface` | `var(--white)` | Card, bubble, input |
| `--text` | `var(--ink)` | Body text |
| `--text-muted` | `var(--muted)` | Secondary text |
| `--text-on-dark` | `var(--sand-50)` | Text on dark |
| `--text-on-dark-muted` | `var(--sand-200)` | Secondary text on dark |
| `--heading` | `var(--navy-800)` | Headings on light |
| `--accent-on-light` | `var(--gold-700)` | Gold text on light |
| `--accent-on-dark` | `var(--gold-300)` | Gold text on dark |
| `--primary` | `var(--navy-800)` | Primary button fill (light surfaces) |
| `--primary-hover` | `var(--navy-900)` | Primary button hover |
| `--primary-on-dark` | `var(--gold-400)` | Primary button fill on dark (hero) |
| `--primary-on-dark-hover` | `var(--gold-300)` | Its hover |
| `--line` | `var(--sand-200)` | Hairline, card border |
| `--focus` | `var(--navy-800)` | Focus ring on light; dark surfaces set it to `var(--gold-300)` |

**Typography** (families: section 13.4)

| Token | Value |
|---|---|
| `--font-serif` | `'Cormorant Garamond', Georgia, 'Times New Roman', serif` |
| `--font-sans` | `Inter, system-ui, -apple-system, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif` |
| `--font-mono` | `ui-monospace, SFMono-Regular, Menlo, Consolas, monospace` (system, no file) |

| Role | Family, weight | Size | Line height | Other |
|---|---|---|---|---|
| Display (`h1`) | serif 600 (accent word: serif 500 italic) | `clamp(2.5rem, 1.6rem + 4vw, 4.5rem)` | 1.05 | letter-spacing -0.01em, `max-width: 14em` |
| `h2` | serif 600 | `clamp(2rem, 1.5rem + 2vw, 3rem)` | 1.1 | |
| Card title (`h3`) | serif 600 | 1.5rem | 1.2 | never below 1.5rem: Cormorant is thin and small at small sizes |
| Lead | sans 400 | `clamp(1.0625rem, 1rem + 0.3vw, 1.25rem)` | 1.6 | `max-width: 40rem` |
| Body | sans 400 | 1rem | 1.6 | measure at most 65ch |
| Small | sans 400 | 0.875rem | 1.5 | |
| Caption, debug, chips | sans 400 (debug: mono) | 0.75rem | 1.4 | the smallest size on the site |
| Eyebrow | sans 600 | 0.8125rem | 1.3 | uppercase, letter-spacing 0.12em |
| Button | sans 600 | 1rem (small buttons 0.875rem) | 1.2 | |
| Widget message | sans 400 | 0.9375rem | 1.55 | textarea 1rem (below 16px iOS zooms the page on focus) |

**Spacing** (4px base, `rem`)

| Token | Value | Token | Value |
|---|---|---|---|
| `--space-1` | 0.25rem | `--space-6` | 2rem |
| `--space-2` | 0.5rem | `--space-7` | 3rem |
| `--space-3` | 0.75rem | `--space-8` | 4rem |
| `--space-4` | 1rem | `--space-9` | 6rem |
| `--space-5` | 1.5rem | `--space-10` | 8rem |

Layout tokens: `--container: 72rem` (content max width), `--gutter: clamp(1.25rem, 5vw, 2.5rem)` (side padding), `--section-pad: clamp(4rem, 3rem + 5vw, 8rem)` (top and bottom padding of a section), `--measure: 65ch`.

**Radius:** `--radius-sm: 0.375rem` (textarea, code, small notes), `--radius-md: 0.75rem` (cards, bubbles, notices), `--radius-lg: 1.25rem` (widget panel), `--radius-pill: 999px` (buttons, chips, bubble button).

**Shadow** (navy tinted, never pure black): `--shadow-sm: 0 1px 2px rgb(11 31 58 / 0.08)` (message bubbles), `--shadow-md: 0 8px 24px rgb(11 31 58 / 0.10)` (card hover), `--shadow-lg: 0 20px 48px rgb(11 31 58 / 0.25)` (widget panel and bubble).

**Motion:** `--dur-fast: 120ms` (colour, border, shadow on hover and focus), `--dur-base: 200ms` (panel opening, card lift), `--dur-slow: 400ms` (hero entrance), `--ease: cubic-bezier(0.2, 0.7, 0.2, 1)`. The reduced-motion rules are in section 13.10.

**Layering:** `--z-widget: 100` for the bubble and the panel. Nothing else on the page uses `z-index`.

### 13.3 Contrast (WCAG 2.2 AA)

Ratios use the WCAG relative-luminance formula. Required: 4.5:1 for text under 24px (or under 18.66px bold), 3:1 for large text, for the boundary of a control that is needed to find it, and for focus rings. No script was available in this session, so the numbers were computed by hand from the hex values; every pair has a margin of at least 0.9 over its threshold, but **frontend-dev re-checks the pairs below with a checker (for example the browser dev tools contrast line) before the PR and corrects any value that differs**.

*Text on light surfaces*

| Text on background | Where | Ratio | Needs |
|---|---|---|---|
| `--ink` on `--sand-50` | body | 15.03 | 4.5 |
| `--ink` on `--sand-100` | body on alternate sections, code | 13.54 | 4.5 |
| `--ink` on `--white` | cards, assistant bubble, starters | 16.05 | 4.5 |
| `--muted` on `--sand-50` | secondary text | 7.03 | 4.5 |
| `--muted` on `--sand-100` | chip file name, widget footer note | 6.33 | 4.5 |
| `--muted` on `--white` | placeholder, country, debug line, aborted note | 7.50 | 4.5 |
| `--navy-800` on `--sand-50` | headings, nav links, text buttons | 12.29 | 4.5 |
| `--navy-800` on `--sand-100` | chip text, note link | 11.07 | 4.5 |
| `--navy-800` on `--white` | card titles, secondary button | 13.12 | 4.5 |
| `--gold-700` on `--sand-50` | eyebrow, airport code | 6.15 | 4.5 |
| `--gold-700` on `--sand-100` | eyebrow on alternate section | 5.54 | 4.5 |
| `--gold-700` on `--white` | airport code on a card | 6.56 | 4.5 |
| `--gold-700` on `--warn-bg` | rate-limit notice | 5.84 | 4.5 |
| `--danger` on `--danger-bg` | error notice | 7.82 | 4.5 |
| `--danger` on `--white` | Stop button | 9.18 | 4.5 |

*Text on dark surfaces*

| Text on background | Where | Ratio | Needs |
|---|---|---|---|
| `--white` on `--navy-800` | user bubble, primary button, widget title | 13.12 | 4.5 |
| `--sand-50` on `--navy-800` | bubble button text | 12.29 | 4.5 |
| `--white` on `--navy-900` | primary button hover | 16.52 | 4.5 |
| `--sand-50` on `--navy-900` | hero heading, footer text | 15.47 | 4.5 |
| `--sand-200` on `--navy-900` | hero lead, strip, footer small text | 11.84 | 4.5 |
| `--sand-200` on `--navy-800` | widget header secondary text | 9.41 | 4.5 |
| `--gold-300` on `--navy-900` | eyebrow and accent word on dark | 9.66 | 4.5 |
| `--gold-300` on `--navy-800` | bubble button label | 7.68 | 4.5 |
| `--navy-900` on `--gold-400` | hero primary button, step numbers | 7.54 | 4.5 |
| `--navy-900` on `--gold-300` | hero primary button hover | 9.66 | 4.5 |
| Hero text over the dune lines (lines at 14% gold over `--navy-800`, the lightest hero colour): `--sand-50` / `--sand-200` / `--gold-300` | hero | 9.1 / 7.0 / 5.7 | 4.5 |

*Non-text (3:1)*

| Pair | Where | Ratio |
|---|---|---|
| Focus ring `--navy-800` on `--sand-50` / `--sand-100` / `--white` | all focus on light | 12.29 / 11.07 / 13.12 |
| Focus ring `--gold-300` on `--navy-900` / `--navy-800` | focus on dark (strip, hero, footer, widget header) | 9.66 / 7.68 |
| `--control-border` on `--white` / `--sand-50` | textarea border | 4.32 / 4.05 |
| `--navy-800` border on `--white` | "No" quick reply, secondary buttons | 13.12 |
| `--gold-400` on `--navy-900` | hero button fill, bubble ring | 7.54 |
| `--navy-800` bubble fill on `--sand-50` | bubble button edge on the page | 12.29 |
| `--gold-700` on `--white` | chevron on cards | 6.56 |

Not subject to a ratio, and not relied on: `--sand-200` and `--sand-300` hairlines and card borders (a card is not a control; its text and its button label identify it), the dune lines, the logo and the illustration (decorative, `aria-hidden`), disabled controls (exempt, shown at 55% opacity). Information is never carried by colour alone: an error notice and a rate-limit notice both start with a bold lead-in sentence (section 13.7); the user and assistant bubbles differ in side, shape and the hidden speaker prefix.

### 13.4 Fonts

| Use | Family | Licence | Files (latin subset, `font-display: swap`) |
|---|---|---|---|
| Headings, logo wordmark | **Cormorant Garamond** (Cormorant Project Authors, 2015) | SIL Open Font License 1.1, no Reserved Font Name (checked in github.com/google/fonts, `ofl/cormorantgaramond/OFL.txt`) | 500 normal, 600 normal, 500 italic |
| Everything else | **Inter** (The Inter Project Authors, 2020) | SIL Open Font License 1.1, no Reserved Font Name (checked in github.com/google/fonts, `ofl/inter/OFL.txt`) | 400, 500, 600 normal |

The OFL permits using, embedding and redistributing the fonts, also self-hosted, when each distributed copy carries the licence text. One sentence for the interview: two free, openly licensed typefaces served from our own origin, so there is no request to Google and the CSP stays `'self'`.

How to get the files (frontend-dev, once, then commit): the Fontsource project republishes the Google Fonts files unchanged as per-weight latin woff2, with this URL pattern (checked 2026-12-14, `api.fontsource.org`; versions Cormorant Garamond 5.3.1, Inter 5.3.2):

```
https://cdn.jsdelivr.net/fontsource/fonts/cormorant-garamond@5.3.1/latin-{500|600}-normal.woff2
https://cdn.jsdelivr.net/fontsource/fonts/cormorant-garamond@5.3.1/latin-500-italic.woff2
https://cdn.jsdelivr.net/fontsource/fonts/inter@5.3.2/latin-{400|500|600}-normal.woff2
https://raw.githubusercontent.com/google/fonts/main/ofl/cormorantgaramond/OFL.txt
https://raw.githubusercontent.com/google/fonts/main/ofl/inter/OFL.txt
```

Put them in `frontend/public/fonts/` (`cormorant-garamond-500.woff2`, `cormorant-garamond-600.woff2`, `cormorant-garamond-500-italic.woff2`, `inter-400.woff2`, `inter-500.woff2`, `inter-600.woff2`, `OFL-CormorantGaramond.txt`, `OFL-Inter.txt`). The Inter 400 file is about 23 KB; expect roughly 150 KB for all six, loaded in parallel and cached. In `src/styles/fonts.css` one `@font-face` per file, for example:

```css
@font-face {
  font-family: 'Inter';
  font-weight: 400;
  font-style: normal;
  font-display: swap;
  src: url('/fonts/inter-400.woff2') format('woff2');
  unicode-range: U+0000-00FF, U+0131, U+0152-0153, U+02BB-02BC, U+02C6, U+02DA, U+02DC, U+2000-206F, U+20AC, U+2122, U+2212;
}
```

The latin subset has no arrow glyph (U+2192): never type `→` in copy; use the SVG chevron (section 13.9). Add `<link rel="preload" as="font" type="font/woff2" crossorigin href="/fonts/cormorant-garamond-600.woff2">` and the same for `inter-400.woff2` in `index.html` (the two faces used above the fold). If a font fails to load, the fallback stacks above keep the page fully usable. **Fallback if the owner wants no font files at all:** delete the `@font-face` rules and the files; the stacks then use Georgia and the system sans, and nothing else changes.

### 13.5 Page: sections in order, with the exact copy

Semantic structure: first the skip link, then `<header>` (strip + site header), `<main id="main">` with the sections, `<footer>`. Heading levels: one `h1` (hero), `h2` per section, `h3` per card. `<html lang="en">`. Document title `Oases Airlines (fictional demo)`, meta description `Oases Airlines is a fictional airline: an independent demo project with an AI booking assistant.`, `<meta name="theme-color" content="#0B1F3A">`, favicon `public/favicon.svg` (the mark of section 13.9).

Backgrounds alternate so sections read as bands: strip and hero dark, assistant light, how-it-works alt, destinations light, demo notice alt, footer dark. All section content sits in a centred `--container` with `--gutter` padding; section padding is `--section-pad` top and bottom.

**0. Skip link.** First focusable element. Text: `Skip to main content`, target `#main`. Hidden off-screen until focused; then fixed at top-left, `--navy-800` fill, white text, `--radius-pill`, padding 0.75rem 1.25rem, gold-300 focus ring.

**1. Demo strip** (dark `--navy-900`, `--sand-200` text, 0.875rem, centred, padding 0.5rem `--gutter`, focus ring gold). Text, exactly: `Independent demo project, not affiliated with any airline. All flights, prices and bookings are fictional.` It scrolls with the page (not sticky).

**2. Site header** (light, padding 1rem `--gutter`, bottom hairline `--line`; flex, space between, wraps below 26rem).
- Left: `Logo`: the mark (2rem) and the wordmark, stacked: `Oases` (serif 600, 1.75rem, `--heading`) over `AIRLINES` (sans 600, 0.75rem, letter-spacing 0.24em, `--text-muted`, contrast 7.03). The wordmark is one link-less block: `<span>`, no link (there is only one page).
- Centre/right nav (`<nav aria-label="Page">`, hidden below 48rem): links `Assistant` (`#assistant`), `Destinations` (`#destinations`), `About the demo` (`#demo`); sans 500, 0.9375rem, `--text`; hover and focus: `--heading` with a 2px gold-700 underline offset 6px.
- Far right: button `Ask the assistant` (primary, small): opens the widget, no prefill.

**3. Hero** (`id` none; dark; background `linear-gradient(160deg, var(--navy-900) 0%, var(--navy-900) 55%, var(--navy-800) 100%)` plus the dune lines of section 13.9 as a top-to-bottom fading `::before`; padding `clamp(4rem, 8vw, 7rem)` top and bottom; focus ring gold). Two columns from 64rem (text 7/12, drawing 5/12), one column below (drawing hidden below 64rem).
- Eyebrow (`--accent-on-dark`): `A fictional airline based in Dubai`
- `h1`: `Your journey, in a conversation.` The word `conversation` is wrapped in `<em>` styled serif 500 italic, colour `--gold-300`. Rest `--text-on-dark`.
- Lead (`--text-on-dark-muted`): `Ask the Oases assistant to find a flight, book it, manage a booking or check a flight status. It never books or cancels anything until you say yes.`
- Buttons: primary `Ask the assistant` (gold fill, `--navy-900` text; opens the widget, no prefill) and secondary `See destinations` (outline 2px `--sand-200`, `--sand-50` text, transparent; link to `#destinations`, so it is an `<a>`, styled like the button).
- Under the buttons, a label `Or start with` (0.875rem, `--text-on-dark-muted`) and three suggestion buttons (pill, 1px `--sand-200` border, `--sand-50` text, 0.875rem, min-height 2.5rem, each followed by the SVG chevron in `--gold-300`, like the starters) with the labels and prefills of the table in 13.6: `Find a flight`, `Baggage allowance`, `Contact support`.
- Entrance: the text block fades up once (section 13.10).

**4. What the assistant can do** (`id="assistant"`, light `--bg`).
- Eyebrow (`--accent-on-light`): `The assistant`
- `h2`: `What the assistant can do`
- Lead: `Everything happens in the chat. There is no booking form and no account to create.`
- Six cards in a grid (data: `capabilities.ts`, an array of `{ id, title, text, action, prefill }`). Card: `--surface`, 1px `--line`, `--radius-md`, padding 1.75rem, a 2.5rem by 3px `--gold-400` bar above the title, `h3` title, text (body, `--text`), and at the bottom a text button (sans 600, 0.9375rem, `--heading`, `min-height: 2.75rem`, followed by the chevron in `--gold-700`; underline on hover). The cards are not clickable as a whole; only the button is.

| `id` | `h3` title | Text | Button label (`action`) | Prefill text put in the widget |
|---|---|---|---|---|
| `search` | Search flights | Tell the assistant where and when you want to fly. It searches Oases flights and shows departure times, fare options and prices in AED. | Find a flight | `Find flights from Dubai to London tomorrow` |
| `book` | Book in two steps | The assistant shows a summary with the total price, then waits for your explicit yes before it books. Say no, or change anything, and nothing is booked. | Start a booking | `I would like to book a flight.` |
| `manage` | Manage your booking | Look up a booking with its reference and contact email, or list your bookings with your email and a passenger's last name. To cancel, you first see your refund, and nothing is cancelled until you say yes. | Manage a booking | `I would like to look at my booking.` |
| `status` | Check a flight status | Ask whether a flight is on time, delayed or cancelled. You only need the flight number and the date; no booking is required. | Check a flight | `What is the status of my flight?` |
| `policies` | Get answers from our policies | Ask about baggage, fares, check-in, changes, refunds or special assistance. Answers come from our policy documents, and the sources are shown under each answer. | Ask about baggage | `How many cabin bags can I bring?` |
| `support` | Reach a person | If you would like a person, the assistant can create a support ticket for you. It shows you a short summary and asks before it sends it. The support team replies by email; nobody joins the chat. | Contact support | `I need help from a person.` |

Truth check (every claim exists in the backend today; frontend-dev does not add claims): `search` is `search_flights` (docs/mcp-tools.md section 1; prices are AED after U1); `book` is `prepare_booking` then `confirm_booking` with the token and the same-request guard (ADR 0003 and 0009); `manage` is `get_booking`, `list_bookings_by_email` (email plus a passenger's last name) and `cancel_booking` with the refund shown on the first call; `status` is `get_flight_status` (flight number and date, no booking); `policies` is RAG over the 8 knowledge documents with the `sources` event (baggage, booking rules, changes and name corrections, check-in, contact and support, fare rules, refunds and cancellation, special assistance); `support` is `create_support_ticket` (R7: a ticket, not a live transfer, summary shown and consent asked by the prompt). Not on the page, because not built: login or accounts, payments or card entry, loyalty or miles, seat selection, online check-in, a live human chat, changing a booking's flight.

**5. How booking works** (`id="how"`, `--bg-alt`).
- Eyebrow: `How it works`
- `h2`: `Nothing happens without your yes`
- Lead: `Booking and cancelling both work in two steps, and the booking system itself checks them.`
- Ordered list `<ol>` of three steps, a row from 48rem, stacked below. Each step: a 2.75rem circle with `--gold-400` fill, number in serif 600 1.5rem `--navy-900`; `h3`; text.

| Step | `h3` | Text |
|---|---|---|
| 1 | Tell it what you need | Say where and when you want to fly, or which booking to change. The assistant asks for any detail it is missing. |
| 2 | Review the summary | You see the flight, fare, passengers, contact email and total price in AED, or the refund you would get. |
| 3 | Say yes | Only your explicit yes books or cancels. Answer with the Yes and No buttons, or type it. |

**6. Destinations** (`id="destinations"`, `--bg`).
- Eyebrow: `Destinations`
- `h2`: `From Dubai to {n} cities` where `{n}` is `destinations.length` (12 today).
- Lead: `Oases Airlines flies from its hub at Dubai International Airport (DXB). Choose a city to ask the assistant about flights.`
- Grid of cards, one per entry of `destinations.ts` (`{ city, country, airport }`, in this order; the architect's U1 contract has the final list, and the section needs no layout change when it changes):

| city | country | airport |
|---|---|---|
| London | United Kingdom | LHR |
| Paris | France | CDG |
| Frankfurt | Germany | FRA |
| Cairo | Egypt | CAI |
| Riyadh | Saudi Arabia | RUH |
| Mumbai | India | BOM |
| Delhi | India | DEL |
| Bangkok | Thailand | BKK |
| Singapore | Singapore | SIN |
| Sydney | Australia | SYD |
| New York | United States | JFK |
| Johannesburg | South Africa | JNB |

- Card = one `<button type="button">` inside an `<li>` (the whole card is the target): `--surface`, 1px `--line`, `--radius-md`, padding 1.25rem, left-aligned. Inside: city (`h3`-sized serif 600 1.5rem `--heading`; the button contains a `<span>`, not a heading, because a button's content is not a heading), country (0.875rem `--text-muted`), airport code (sans 600, 0.8125rem, letter-spacing 0.12em, `--accent-on-light`), and at the bottom `Ask about flights` (sans 600, 0.875rem, `--heading`) with the chevron. Its prefill: `Find flights from Dubai to {city}` (no date: the assistant asks for it, so the card is true whatever the schedule is). Accessible name is the visible text, for example "London United Kingdom LHR Ask about flights".
- Hover and focus: border `--gold-400`, `--shadow-md`; on hover (motion allowed) a 2px lift. The list is `<ul>`; the grid has no fixed height.
- Footnote under the grid (0.875rem, `--text-muted`): `Cities and airports are real. Schedules, aircraft and fares are invented.`

**7. About the demo** (`id="demo"`, `--bg-alt`). A narrow column (`max-width: 44rem`) with a 4px `--gold-400` rule on the left.
- `h2`: `An independent demo`
- Text: `Oases Airlines is a fictional airline made for a software demo. It is not affiliated with any airline, and its flights, fares, bookings and support tickets are invented. Airports and cities are real. The assistant is an AI language model and can make mistakes, so please do not enter real personal information: use made-up names and email addresses.`

**8. Footer** (dark `--navy-900`; padding `--space-8` top and bottom; two rows, focus ring gold).
- Row 1: the logo (dark variant: sun `--gold-300`, dune `--sand-200`, wordmark `--sand-50`, `AIRLINES` `--sand-200`).
- Row 2: the disclaimer sentence exactly as in the strip (`--sand-50`, 0.875rem), then `Fictional demo. No real booking can be made.` and `Fonts: Cormorant Garamond and Inter, under the SIL Open Font License.` (`--sand-200`, 0.75rem).

### 13.6 Calls to action and "Opening with a suggestion"

`LandingPage` takes `onAskAssistant(prefill?: string)`. Every call to action calls it: without an argument for the plain `Ask the assistant` buttons (header and hero), with the prefill text for a hero suggestion, a capability button and a destination card.

| Hero suggestion label | Prefill |
|---|---|
| Find a flight | `Find flights from Dubai to London tomorrow` |
| Baggage allowance | `How many cabin bags can I bring?` |
| Contact support | `I need help from a person.` |

Behaviour (the existing starter rule of section 5, applied to the page): the widget opens; if there is a prefill the textarea text is **replaced** by it, nothing is sent, focus goes to the textarea with the cursor at the end, so the user can edit and press Send. Without a prefill the draft is left as it is and focus goes to the textarea (existing). It works when the widget is already open (the page stays usable, the panel is non-modal) and when a reply is streaming (the draft is only text; Send stays disabled until the reply ends). It never calls `send()`.

Wiring as built: `App` keeps `open` and `prefill: Prefill | null`, where `Prefill = { id: number; text?: string }` (exported from `AssistantWidget.tsx`). `onAskAssistant(text?)` sets `open` true and always sets `prefill` to `{ id: previous id + 1, text }`, so every call to action is a new request and the same text works twice in a row. `AssistantWidget` takes `prefill` as a prop and keeps the last applied id in state; when `prefill.id` differs it adjusts its draft **during render** (`setDraft(prefill.text)`, only if `text` is defined), which is React's documented pattern for adjusting state when a prop changes. It is not an effect that calls `fillDraft`, because the lint rule `react-hooks/set-state-in-effect` forbids setting state in an effect. A separate effect keyed on the prefill id (and on whether it has text) then focuses the textarea and, when there was text, puts the cursor at its end; the textarea already holds the text then, because the draft was set during render. `text` is optional on purpose: the plain `Ask the assistant` buttons refocus the textarea when the panel is already open (the effect on `open` only runs when the panel opens) and leave the draft alone. `fillDraft` with `flushSync` stays for the in-panel starters. The fixed `starters.ts` texts of section 5 (inside the widget) and these page prefills are separate constants on purpose: the first two should stay equal to the first two starters.

### 13.7 Widget design and states

The widget keeps every behaviour of sections 3 to 9. This section is its look and copy.

**Bubble button (closed state).** Fixed `right: 1.25rem; bottom: calc(1.25rem + env(safe-area-inset-bottom))`, `z-index: var(--z-widget)`. A pill: `--navy-800` fill, a 2px `--gold-400` ring, `--shadow-lg`, height 3.5rem, padding 0 1.25rem, an inline SVG speech icon (1.25rem, `--gold-300`, `aria-hidden`) and the text `Assistant` (sans 600, 1rem, `--sand-50`). `aria-label="Open the Oases Airlines assistant"`, `aria-expanded`, `aria-controls`. Hover: fill `--navy-900`. The bubble stays visible while the panel is open (it is the focus target after Escape and it toggles the panel). It is on screen at every width.

**Panel (open).** Fixed `right: 1.25rem; bottom: calc(5.5rem + env(safe-area-inset-bottom))`, `width: min(26rem, calc(100vw - 2rem))`, `height: min(38rem, calc(100dvh - 7rem))`, `--surface`/`--bg` body, 1px `--line`, `--radius-lg`, `--shadow-lg`, `overflow: hidden`, flex column. `role="dialog"`, non-modal. Opening plays the 200ms fade-up of section 13.10 (CSS animation on the element, because `hidden` toggles `display`).

Parts, top to bottom:
1. **Header** (`--navy-800`, gold focus ring, bottom border 2px `--gold-400`, padding 0.75rem 1rem). Row 1: the mark (1.5rem, dark variant), title `h2` `Oases assistant` (serif 600, 1.375rem, `--white`), `Close` button on the right. Row 2 (0.8125rem): checkbox `Show debug info` on the left, button `New conversation` on the right. Header buttons: transparent, 1px `--sand-200` border, `--sand-50` text, `--radius-pill`, padding 0.25rem 0.75rem, min-height 2.25rem; hover fill `rgb(255 255 255 / 0.12)`. The checkbox uses `accent-color: var(--gold-400)` and a 1.125rem box.
2. **Body** (scrolls; `--bg`; padding 1rem; the message list, or the empty state; quick replies at the end; auto-scroll to the end as now).
3. **Status line** (visually hidden `role="status"`, as now).
4. **Composer** (`--surface`, top 1px `--line`, padding 0.75rem 1rem): textarea (1rem, `--surface`, 1px `--control-border`, `--radius-sm`, padding 0.5rem 0.75rem, `rows=2`, `max-height: 10rem`; focus: the global 3px ring and the border becomes `--navy-800`), then Send (primary pill: `--navy-800`, white text, min-height 2.5rem, padding 0 1.5rem; `border: 2px solid transparent` so it stays visible in forced-colours mode) and, only while streaming, Stop (`--surface`, `--danger` text, 1.5px `--danger` border) to its left.
5. **Footer note** (always visible, `--bg-alt`, padding 0.5rem 1rem, 0.75rem, `--text-muted`, centred): `Fictional demo. The assistant is an AI and can make mistakes. Please do not enter real personal information.`

**Messages.** `<ol aria-label="Conversation">`, gap 0.75rem. Each item starts with the visually hidden speaker prefix (section 9).
- User: right, `--navy-800` fill, white text, `--radius-md` with the bottom-right corner 0.25rem, max width 85%, padding 0.625rem 0.875rem, `white-space: pre-wrap`, `overflow-wrap: anywhere`.
- Assistant: left, `--surface`, 1px `--line`, `--shadow-sm`, `--radius-md` with the bottom-left corner 0.25rem, max width 92%, padding 0.625rem 0.875rem, text `--text` at 0.9375rem/1.55. Markdown inside (section 4): `p` margin 0 0 0.5rem (last none), `ul`/`ol` padding-left 1.25rem, `strong` weight 600, inline `code` and `pre` on `--bg-alt` with `--radius-sm` and `--font-mono` at 0.875em, `pre` scrolls horizontally.

**States, with exact copy** (existing strings are kept):

| State | What the user sees |
|---|---|
| Closed | Only the bubble button. A running reply continues; it is there on opening. |
| Open, empty | Body: line `How can I help?` (serif 600, 1.5rem, `--heading`, a `<p>`, not a heading), then `Ask about flights, bookings, flight status or our policies. This is a fictional demo, so please use made-up names and emails.` (`--text`), then the starters. Starters: `h3` `Try asking` (eyebrow style), a `<ul>` of three buttons, each full width, `--surface`, 1px `--sand-300` border (decoration only: the text and the chevron identify the button), `--radius-md`, padding 0.75rem 1rem, text `--text`, 0.9375rem, left aligned, the chevron `--gold-700` at the right; hover/focus: border `--gold-400`. Texts: section 5. |
| Open, empty, restored id | Between the intro and the starters, a note (`--bg-alt`, `--radius-md`, padding 0.75rem 1rem, 0.875rem): `Continuing your previous conversation (earlier messages are not shown).` and the button `Start a new conversation` styled as a text link (`--heading`, underlined). |
| Waiting for the first token | User bubble, then an assistant bubble with `Working on it` and three dots that pulse in turn (`aria-hidden`; the status line says "Assistant is replying"). Stop shown, Send disabled. |
| Streaming | The assistant bubble grows as tokens arrive; no cursor, no per-token animation. Stop shown, Send disabled, quick replies hidden. |
| Done, with sources | Under the text a row: label `Sources` (0.75rem, uppercase, letter-spacing 0.08em, `--text-muted`), then one chip per source: `--bg-alt`, 1px `--line`, `--radius-pill`, padding 0.125rem 0.625rem, 0.75rem, section in `--heading` weight 500, file name in `--text-muted`; the `title` attribute stays; chips are not focusable (they are not controls). `<ul aria-label="Sources">` stays. |
| Done, quick replies | After a confirmation question (rule of section 5), under the last message: `Yes` (primary pill) and `No` (outline pill, 2px `--navy-800` border, `--navy-800` text), min-height 2.5rem, gap 0.5rem. They send exactly `Yes` / `No` and return focus to the textarea. |
| Error (any problem except rate limit) | Under the partial text, an error notice (`--danger-bg`, `--danger` text, 4px left border `--danger`, `--radius-md`, padding 0.625rem 0.875rem): bold lead-in line, then the detail, then (0.75rem, `--font-mono`, wraps anywhere) the code and the correlation id, and for `VALIDATION_ERROR` the `field: message` list. Always shown, also with debug off. |
| Rate limited (429, `RATE_LIMITED`) | Same layout as an error, in the warning colours: `--warn-bg`, `--gold-700` text, 4px left border `--gold-500`. Lead-in `Too many requests`. Detail: the server's text, "Too many requests from your network address. Please wait a few seconds and try again." Then `RATE_LIMITED` and the correlation id. The user message stays in the list; Send is enabled again at once (no timer, nothing hidden). |
| Stopped (aborted) | The partial text, then the note (0.8125rem italic, `--text-muted`, 3px left border `--sand-300`, padding-left 0.5rem): `Stopped. An action that had already started (for example a booking) may still have completed; ask the assistant to check.` |
| Debug on | Each assistant message ends with `correlation id: <id>` (`--font-mono`, 0.75rem, `--text-muted`, wraps anywhere). Header checkbox checked. Nothing else changes. |
| Closed, reply finished | Nothing extra is required. Optional, not needed for sign-off: a 0.75rem `--gold-400` dot at the bubble's top-right corner with the hidden text `New reply`, cleared when the panel opens. |

**ErrorNotice lead-ins** (a pure function `errorLeadIn(code?: string): string` in `ErrorNotice.tsx`, unit tested; the notice variant is `warning` when the code is `RATE_LIMITED`, else `danger`):

| Code | Lead-in (bold, first line) |
|---|---|
| `RATE_LIMITED` | Too many requests |
| `MODEL_UNAVAILABLE`, `BOOKING_SERVICE_UNAVAILABLE` | The assistant is unavailable |
| none (network failure, closed connection, nginx HTML 502) | Connection problem |
| `VALIDATION_ERROR` | Please check your message |
| anything else (`INTERNAL_ERROR`, `NOT_FOUND`, unknown) | Something went wrong |

The detail line and the status-line announcement are unchanged (the announcement is still the detail, without the lead-in).

**Focus order in the panel:** only buttons, the checkbox and the textarea are focusable inside the panel. Tab order is the DOM order: Close, Show debug info, New conversation, then the body (starters or quick replies), then the textarea, Stop, Send.

### 13.8 Responsive

Mobile first. Breakpoints are fixed pixel values in `@media (min-width: ...)` (custom properties cannot be used in media queries): **40rem (640px)**, **48rem (768px)**, **64rem (1024px)**. Test widths: 320, 390, 768, 1024, 1440. No horizontal scrolling at 320px (reflow, WCAG 1.4.10): long words wrap (`overflow-wrap: anywhere` in messages and the debug line).

| Part | below 40rem | 40rem to 63.99rem | 64rem and up |
|---|---|---|---|
| Site header | Logo and `Ask the assistant` button; may wrap to two rows below 26rem; no nav links | nav links appear from 48rem | all three |
| Hero | one column; no drawing; h1 `2.5rem` | one column; no drawing | two columns, drawing on the right |
| Capability cards | 1 column | 2 columns from 48rem | 3 columns |
| How-it-works steps | stacked | row of 3 from 48rem | row of 3 |
| Destination cards | 2 columns (1 column below 22rem) | 3 columns from 48rem | 4 columns |
| Demo notice | full width | `max-width: 44rem` | `max-width: 44rem` |
| Widget panel | `right: 0.5rem`, `width: calc(100vw - 1rem)`; bubble `right: 0.75rem` | 26rem wide, `right: 1.25rem` | same |

Container padding is `--gutter` everywhere. Touch targets: page buttons are at least 2.75rem (44px) high, widget buttons at least 2.5rem (40px), and the small panel header buttons 2.25rem (36px); nothing is below the 24px minimum of WCAG 2.2 (2.5.8). Page zoom to 200% and text-only zoom must not clip: use `rem`, `min-height`, never fixed heights on text containers.

### 13.9 Pictures: pure CSS and SVG that we draw

No stock photography (owner decision; also nothing to license or to look like a real airline). Everything below is our own drawing, inline SVG or a small `.svg` file, `aria-hidden="true"` and `focusable="false"` where inline, and allowed by the CSP (`img-src 'self' data:`, and Vite inlines small SVG files as `data:` URLs). One sentence for the interview: shapes we draw ourselves cost no licence, no request and no accessibility work, and a sun over dunes is generic enough to resemble no airline mark.

In the inline SVGs below, set colours through CSS classes in the module file (`.sun { fill: var(--logo-sun); }`, `.dune { stroke: var(--logo-dune); }`) rather than `var()` inside a presentation attribute, which older engines ignore; the attributes shown are the geometry.

1. **Mark** (`shared/Logo.tsx`, also `public/favicon.svg`): a gold sun over two dune curves, 32 by 32. Starting point, frontend-dev may refine the curves but not the idea:
   ```svg
   <svg viewBox="0 0 32 32" width="32" height="32" aria-hidden="true" focusable="false">
     <circle cx="16" cy="12" r="6" fill="var(--logo-sun)"/>
     <path d="M2 25C9 17 15 19 19 23C22 26 27 25 30 21" fill="none" stroke="var(--logo-dune)" stroke-width="2.5" stroke-linecap="round"/>
     <path d="M2 30C10 25 18 28 30 27" fill="none" stroke="var(--logo-dune)" stroke-width="2.5" stroke-linecap="round" opacity="0.6"/>
   </svg>
   ```
   On light: `--logo-sun: var(--gold-400)`, `--logo-dune: var(--navy-800)`. On dark: `--logo-sun: var(--gold-300)`, `--logo-dune: var(--sand-200)`. The favicon file uses literal hex values (`#D4A94F`, `#14305A`) on a transparent background, because a standalone SVG cannot read the page's custom properties.
2. **Dune lines** (hero background): `src/landing/dunes.svg`, a tile of three wavy lines that repeats sideways without a seam:
   ```svg
   <svg xmlns="http://www.w3.org/2000/svg" width="240" height="72" viewBox="0 0 240 72" fill="none" stroke="#E3C27E" stroke-opacity="0.14" stroke-width="1">
     <path d="M0 12C40-4 80-4 120 12S200 28 240 12"/>
     <path d="M0 36C40 20 80 20 120 36S200 52 240 36"/>
     <path d="M0 60C40 44 80 44 120 60S200 76 240 60"/>
   </svg>
   ```
   Used as `background-image` with `background-repeat: repeat` and `background-size: 240px 72px` on the hero's `::before`, masked with `mask-image: linear-gradient(to bottom, #000 0%, transparent 85%)` so it fades out. The contrast ratios of text over it are in section 13.3.
3. **Hero drawing** (from 64rem, inline SVG `viewBox="0 0 480 360"`, max width 30rem): a `--gold-400` circle (sun) partly behind two filled dune shapes in `--navy-800` and `--navy-700`, with a 2px `--gold-300` line along the first crest. Starting point:
   ```svg
   <circle cx="300" cy="150" r="84" fill="var(--gold-400)"/>
   <path d="M0 360V250C80 210 160 215 240 250S400 290 480 235V360Z" fill="var(--navy-800)"/>
   <path d="M0 250C80 210 160 215 240 250S400 290 480 235" fill="none" stroke="var(--gold-300)" stroke-width="2"/>
   <path d="M0 360V292C100 258 190 270 280 298S410 330 480 292V360Z" fill="var(--navy-700)"/>
   ```
4. **Chevron** (`shared/Chevron.tsx`, used on capability and destination cards, the starters, the hero suggestion pills and text buttons): a 0.75rem right-pointing `<path d="M3 1l5 5-5 5" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round"/>` in a 12 by 12 viewBox. It replaces any arrow character (section 13.4).
5. **Speech icon** for the bubble button: a rounded rectangle with a small tail, 20 by 20, `stroke: currentColor`, drawn by frontend-dev in the same style as the chevron.

No map is drawn: the destinations are cards from data, so there is no geography to get wrong and nothing to keep in sync with a picture.

### 13.10 Accessibility, focus, keyboard, motion

**Focus.** One rule in `global.css`: `:focus-visible { outline: 3px solid var(--focus); outline-offset: 3px; }` with `--focus: var(--navy-800)` on `:root`. Dark surfaces (strip, hero, footer, widget header) set `--focus: var(--gold-300)` on their own class, and the custom property cascades to every child. Never `outline: none` without a replacement. Inside the widget panel (which clips with `overflow: hidden`) the offset is `2px` and controls keep at least 4px of padding from the panel edge so the ring is not cut off. Ratios: section 13.3.

**Keyboard paths.**
- Page: `Tab` order is skip link, header nav links, header button, hero buttons and suggestions, capability buttons (card order), destination buttons, then the widget bubble (last, as it is last in the DOM). `Enter` and `Space` activate buttons; `Enter` activates anchor links. The skip link moves focus to `#main` (give `<main id="main" tabIndex={-1}>`).
- Any call to action: opens the panel and moves focus to the textarea (prefill, if any, already in it). `Escape` inside the panel closes it and puts focus on the bubble (existing rule, unchanged: not back on the call to action).
- Inside the panel: `Enter` sends, `Shift+Enter` newline, `Esc` closes. The order is in section 13.7.
- No keyboard trap anywhere: the panel is non-modal and nothing else is hidden or `inert`.

**Announcements.** Only the existing single visually hidden `role="status"` region in the widget; no other live region on the page; the message list is not live. The hero, capability and destination buttons do not announce anything themselves; opening the panel moves focus into it, which is the cue.

**Structure.** Landmarks: `header`, `nav aria-label="Page"`, `main`, `footer`; each section has `aria-labelledby` pointing at its `h2`. Headings never skip a level (`h1`, `h2`, `h3`). The destination and capability lists are real lists. The page has one language (`en`).

**Reduced motion.** `global.css` keeps the rule that sets `animation: none` and `transition: none` under `prefers-reduced-motion: reduce`. Design every animation so that "none" is the correct static result:
- Hero entrance: `@keyframes rise { from { opacity: 0; transform: translateY(12px); } }` (only a `from`, no `to`), `animation: rise var(--dur-slow) var(--ease) both`, children staggered by 80ms with `animation-delay`. Never set `opacity: 0` on the element itself, or it would stay invisible when animations are off.
- Panel opening: the same `rise` with 8px and `--dur-base`, on the panel.
- Card lift: `transform: translateY(-2px)` only inside `@media (prefers-reduced-motion: no-preference)`; the border and shadow change stays.
- Working dots: three `0.5rem` circles at full opacity by default, `animation: pulse 1.2s infinite` lowers the opacity of one at a time; with animation off they show as three static dots.
- Smooth scrolling: `html { scroll-behavior: smooth; }` only inside `no-preference`.
- Subtle only: nothing moves more than 12px, nothing loops except the dots, nothing flashes (WCAG 2.3.1).

**Other.** `color-scheme: light` on `:root` (no dark theme in this round). Filled buttons have `border: 2px solid transparent` and text buttons have a transparent border so they stay visible in Windows forced-colours mode. Page text can be resized to 200% without loss. `lang`, document title and the skip link are set as in 13.5. Images: none, so no alt text is needed; the SVGs are `aria-hidden` and decorative.

### 13.11 What frontend-dev must know before building

1. **Order.** Wait for the U1 data contract for three things: the final destination list (`destinations.ts`), the demo account and a daily route for the three starters (section 5), and the airline code if any text needs it (the page copy does not). Everything else can start now.
2. **Behaviour is unchanged.** Do not touch `useChat`, `chatStream`, `sse`, `MessageText`'s allow-list, the quick-reply rule or the nginx config. New code is CSS, the landing components, the `prefill` prop, `errorLeadIn`, the hidden speaker prefix and the `Sources` label.
3. **Rename.** `aurora.conversationId` to `oases.conversationId`; `package.json` name `oases-airlines-frontend` and its description; every "Aurora Air" string in `src`, `index.html` and the tests; the widget title, bubble `aria-label` and header copy as in 13.7.
4. **Tokens first.** Create `tokens.css` (13.2) and `fonts.css` (13.4), import them from `global.css`, and replace the old variable names in the existing `.module.css` files. Do not leave both sets.
5. **Fonts.** Download, commit and licence as in 13.4. After `make up`, check in the browser network tab that fonts come from `/fonts/` with `Content-Type: font/woff2` and that nothing external is requested. The nginx config needs no change (`default-src 'self'` covers fonts; `/fonts/` falls under `location /`, so it gets no long cache; leave that as it is).
6. **No new npm dependency.** Not for icons, not for animation, not for fonts (no `@fontsource` package: the files are committed instead, which keeps `package-lock.json` unchanged).
7. **Re-check the contrast table** (13.3) with a tool before the PR; the numbers were computed by hand.
8. **Check by hand with `make up`** and say in the worker report what was only checked this way: the page at 320, 390, 768, 1024 and 1440 px; keyboard only through the whole page and the widget; 200% zoom; reduced motion on (hero and panel appear at once, nothing is invisible); Windows high-contrast or the browser's forced-colours emulation; a 429 (send eight messages quickly) shows the warning notice; the browser console shows no CSP error.
9. **Content is a promise.** Do not add copy for a feature that is not in the truth check of 13.5. If a capability changes (a new tool), the designer updates this section first.

### 13.12 Open questions for the owner

1. **Typefaces.** Cormorant Garamond plus Inter, six committed files (about 150 KB). OK, or should the page use no font files (Georgia and the system sans only, zero assets, less distinctive)?
2. **Airline code on the page.** The design shows no 2-letter code anywhere (the brand is the name Oases Airlines). Flight numbers with the code only appear in chat. Do you want the code in the footer (for example "Airline code OX, fictional")?
3. **Arabic.** The page is English only. An Arabic version needs right-to-left layout and an Arabic typeface; it is out of this round. Wanted later?
4. **Repository link.** The demo notice has no link to the source code because the repository is private. Add one when it becomes public?
5. **Unread dot** on the bubble when a reply finishes while the panel is closed (13.7, optional). Build it, or leave it out?
6. **Hero and starter text "tomorrow".** It needs a Dubai-London flight every day in the U1 seed. If the architect cannot guarantee that, the text drops "tomorrow" and the assistant asks for the date. Your preference?
7. **Logo.** A sun over two dune curves. It is generic and drawn by us, but nobody can prove it resembles no existing mark; do you accept it, or should the brand be a wordmark only?
