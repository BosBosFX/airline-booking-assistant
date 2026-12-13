---
name: railway-deploy
description: How this repo deploys to Railway - services, variables, private networking, pgvector, health checks. Use for Phase 4 or deploy docs.
---
# Railway deploy

Phase 4 is postponed until the owner says go. Do not deploy or create paid resources before that. The per-IP rate limit (429 `RATE_LIMITED`) exists in the frontend nginx (architecture.md, "Rate limit (nginx)"). Before any public URL is shared, nginx must restore the real client IP behind Railway's edge proxy (`set_real_ip_from` for Railway's proxy range only, `real_ip_header`); without it every visitor shares one bucket. The assistant has no login and every chat message spends the OpenAI key. Compose binds both apps to 127.0.0.1 for the same reason.

- **Services:** `booking-assistant` (public domain), `booking-mcp-server` (no public domain; private network only), and Postgres. Each service builds from its own Dockerfile (set the root/Dockerfile path per service).
- **Private networking:** the assistant reaches the server at `http://booking-mcp-server.railway.internal:<PORT>`. The server must bind to `::` (IPv6), so set `server.address=::` or confirm the current Railway guidance.
- **Variables:** use reference variables (`${{Postgres.DATABASE_URL}}`-style) and do not copy values. One Postgres service with schemas `booking` and `assistant` and a separate DB user per app (created by an init script or documented SQL). Shared secret `MCP_API_KEY` is set on both services. `OPENAI_API_KEY` goes only on the assistant. JDBC URL format: Railway gives `postgresql://`; convert it to `jdbc:postgresql://` with separate user/password variables.
- **pgvector:** use a Postgres service that has the extension available, then `CREATE EXTENSION IF NOT EXISTS vector` in a Flyway migration. Check the current Railway docs or template.
- **Health checks:** `/actuator/health` on `booking-mcp-server` and `/api/health` on `booking-assistant` (its Actuator base path is `/api`). The server's API-key filter lets only `/actuator/health` through without the key.
- Verify all Railway specifics with the Railway docs or MCP (`search-docs`) at deploy time; they change. Ask before creating paid resources.
