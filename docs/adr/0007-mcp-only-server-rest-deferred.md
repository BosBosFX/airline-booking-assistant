# 0007. MCP-only server; a REST API is deferred
Date: 2026-12-12   Status: Accepted

## Context
A web UI or other clients might later want non-chat screens (search form, "my booking"). Adding REST to the MCP server now would double the API surface and tests and push toward making the server public.

## Decision
`booking-mcp-server` exposes only MCP tools (no controllers, no Swagger). The service layer stays independent of MCP, so another adapter can be added later without touching the rules. When REST is needed, the preferred option is a small BFF in `booking-assistant` (`/api/flights`, ...) that calls the same MCP tools through the existing `McpSyncClient`.

## Alternatives
- REST adapter on the server: a direct and fast path, but the server would need a public domain or a gateway, CORS, a second auth scheme and a second contract.
- REST now "just in case": more code and tests with no current user.

## Consequences
For now the MCP Inspector is the only way to call tools directly. A future BFF keeps one public app and one private server, at the cost of one extra hop and of mapping MCP tool results to REST DTOs.
