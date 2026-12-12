# 0010. A separate SPA behind nginx, and a POST stream
Date: 2026-12-12   Status: Accepted (owner decisions, Phase 3b)

## Context
The owner wants to test and demo the assistant in a browser, not only with curl. The brief left the UI out of the MVP but asked for an API that "a light SPA (chat widget ...) can be added next" to. The browser has two problems with today's API: `GET /api/chat/stream?message=...` puts the user's text in the URL (access logs, browser history), and a page on another origin needs CORS. The booking REST API is still deferred (ADR 0007), so the page cannot have a booking form.

## Decision
- **A separate SPA** in a top-level `frontend/` folder (not a Maven module): React + TypeScript (strict) + Vite, plain CSS modules, no UI kit, Vitest + React Testing Library, no browser E2E test. One landing page for the fictional Aurora Air with the assistant as a floating widget. Contract: docs/ui.md.
- **Same origin through nginx.** A frontend container (official `nginx` image, run as the non-root `nginx` user) serves the built files and proxies only `/api/chat`, `/api/chat/stream` and `/api/health` to booking-assistant on the private network. The browser sees one origin, so no CORS. Compose publishes it on `127.0.0.1:3000`. The assistant stays on `127.0.0.1:8080` for curl, `make ingest`, the demo script and the Vite dev proxy.
- **`POST /api/chat/stream`** replaces the GET. It takes the JSON body of `POST /api/chat` and answers `text/event-stream` with the same events (`token`, `sources`, `done`, `error`). The GET is removed: one code path. The browser reads it with `fetch` and a stream reader (not `EventSource`, which only does GET).
- **Build:** `frontend/` is its own npm project (exact versions, committed `package-lock.json`). Maven stays Java-only. `make test` runs `./mvnw verify` and then the frontend lint, typecheck and tests; `make up` also builds the frontend image.

## Pinned versions (checked on registry.npmjs.org, nodejs.org, nginx.org and Docker Hub, 2026-12-12)
| Item | Version | Note |
|---|---|---|
| react, react-dom | 19.3.1 | |
| typescript | 6.0.3 | `latest` is 7.0.2, but typescript-eslint 8.75.0 supports `>=4.8.4 <6.1.0`; 6.0.3 is the last 6.0.x |
| vite | 8.4.2 | engines `^20.19.0 \|\| >=22.12.0` |
| @vitejs/plugin-react | 6.3.1 | peer `vite ^8.0.0` |
| vitest | 5.1.2 | peer `vite ^6.4.0 \|\| ^7 \|\| ^8`; engines `^22.12.0 \|\| ^24 \|\| >=26` |
| jsdom | 31.2.0 | optional peer of vitest, needed for `environment: 'jsdom'` |
| @testing-library/react | 16.3.3 | peers react 19, `@testing-library/dom ^10` |
| @testing-library/dom | 10.4.2 | must be installed explicitly (peer of RTL 16) |
| @testing-library/jest-dom | 8.0.0 | `import '@testing-library/jest-dom/vitest'`; peer `vitest >=5 <6` |
| @testing-library/user-event | 14.6.15 | real typing and keys (Enter, Escape) for the keyboard tests |
| eslint, @eslint/js | 10.17.0, 10.0.1 | flat config with `defineConfig` from `eslint/config` |
| typescript-eslint | 8.75.0 | peer `eslint ^8.57 \|\| ^9 \|\| ^10` |
| eslint-plugin-react-hooks | 7.1.1 | `reactHooks.configs.flat.recommended` |
| @types/react, @types/react-dom | 19.3.3, 19.3.0 | |
| Node (build image and local) | `node:26.15.0-alpine` | Node 26 "Lithium" is the latest LTS (nodejs.org); jsdom 31 needs `^22.22.2 \|\| ^24.15.0 \|\| >=26` |
| nginx (runtime image) | `nginx:1.30.9-alpine` | 1.30.9 is nginx stable (nginx.org); the tag was pushed 2026-12-10 |

Not added: `globals` (only `.ts/.tsx` are linted, and typescript-eslint turns off `no-undef` there), `@types/node` (no Node API in our code), Prettier (see open questions in PROGRESS.md).

## Alternatives
- **Static widget inside booking-assistant** (`src/main/resources/static`): no second container, but no TypeScript build or tests without a Maven frontend plugin, and UI changes would rebuild the Java image.
- **htmx or server-rendered pages:** less JavaScript, but streaming tokens, source chips and the debug view would need server templates in a REST-and-AI app; the owner chose a real SPA.
- **SPA on its own origin with CORS:** works with today's `CorsConfig`, but needs a preflight per POST, an exposed-headers rule for `X-Correlation-Id`, and two public apps on Railway.
- **frontend-maven-plugin** (Node run by Maven): one build command, but Maven downloads Node, `./mvnw verify` gets slower for Java work, and the build is harder to explain.
- **`nginxinc/nginx-unprivileged` image:** already non-root, but its newest stable tag was 1.30.6 (2026-10-19), three patch releases behind nginx stable; the official image needs two config lines (pid file and temp paths in `/tmp`) to run as non-root.
- **Keep GET for curl and add POST for the browser:** two code paths and tests for the same thing; curl does POST just as well (`curl -N -X POST ... -d`).

## Consequences
- The message no longer appears in a URL anywhere, which removes the "message in the URL" known limit (architecture.md section 4). Clients that used the GET must switch (README, demo script, tests).
- A third container and a second toolchain (Node + npm) to keep current. `make test` needs Node 26 locally.
- nginx must not buffer SSE: `proxy_buffering off`, HTTP/1.1 upstream, a read timeout longer than the assistant's 120 s async timeout (docs/ui.md).
- Phase 4 (Railway): only the frontend gets a public domain, and booking-assistant can become private. The per-IP rate limit then has to see the client IP behind two proxies: either nginx `limit_req` (with the real IP from Railway's edge header) or the assistant reading `X-Forwarded-For` set by nginx. To be decided in Phase 4. The admin ingest is not proxied, so on Railway it needs another way in (start-up ingestion already covers an empty table).
- `CorsConfig` is no longer needed by our own page; it stays, off by default (open question in PROGRESS.md).
