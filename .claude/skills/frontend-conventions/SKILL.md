---
name: frontend-conventions
description: House rules for the React + TypeScript + Vite SPA in frontend/ - layout, components, SSE streaming, styling, tests, nginx. Use when writing or reviewing frontend code here.
---
# Frontend conventions

**Stack:** React + TypeScript (strict) + Vite, npm with a committed `package-lock.json`. Plain CSS with CSS modules, no UI kit. Vitest + React Testing Library. Versions are pinned after checking the npm registry (record them in the UI ADR).

**Layout (by feature, like the Java side):** `frontend/src/<feature>/` holds its components, hooks and types, for example `assistant/` (widget, message list, composer, source chips, quick replies, debug toggle) and `api/` (typed client for the assistant contract). Shared bits go in small folders (`styles/`, `test/`).

**Do**
- Function components and hooks only. Keep state local; lift it only when two components need it. No global state library.
- Type every API payload from docs/api/assistant-openapi.yaml by hand in `api/types.ts` (small, readable) rather than generating code.
- Stream with `fetch` + `ReadableStream` + `TextDecoder`, parse SSE events line by line, and support `AbortController`: Stop, New conversation or page unload cancels the stream; closing the widget only hides it (docs/ui.md).
- Show errors from the RFC 7807 body (`code`, `detail`, `correlationId`), not raw exceptions.
- Accessible by default: real buttons, labels, one hidden `role="status"` region for announcements (not `aria-live` on the message list, which would read every token; docs/ui.md), keyboard send (Enter) and focus management.
- Relative URLs only (`/api/...`). The dev server proxies `/api` to `localhost:8080` (Vite `server.proxy`); in Docker, nginx does.
- Comments say why, not what. Simple beats clever: the owner must explain every line in an interview.

**Don't**
- Re-implement booking rules, validation or the confirmation step in the browser.
- Use `EventSource`, put user text in a URL, or store messages in `localStorage` (only the conversation id).
- Use `dangerouslySetInnerHTML`, or render model text any way other than `MessageText` (react-markdown with the element allow-list and no links, docs/ui.md section 4). Adding a remark or rehype plugin also means adding `rehype-sanitize` (ADR 0010).
- Add a dependency without a reason the owner can say in one sentence.
- Log tokens, emails or names to the console.

**nginx:** serve `dist/` with an SPA fallback to `index.html`; proxy only `= /api/chat`, `= /api/chat/stream` and `= /api/health` to booking-assistant (admin ingest is never exposed), with `proxy_buffering off`, `proxy_http_version 1.1` and `proxy_read_timeout 130s` so SSE streams are not buffered or cut (docs/ui.md section 10). Run as non-root.

**Tests:** components and the SSE parser with a mocked `fetch` that streams scripted events (`token`, `sources`, `done`, `error`). No network, no real model, no browser E2E (owner decision).
