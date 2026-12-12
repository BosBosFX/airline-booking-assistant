# 0006. Static API key between assistant and MCP server
Date: 2026-12-12   Status: Accepted

## Context
Spring AI MCP HTTP transports are unauthenticated by default. The MCP server is on Railway's private network only, but defence in depth and the MCP Inspector demo both need a simple credential. The auth must be explainable line by line.

## Decision
A plain servlet filter on the server requires `X-API-Key` on every path except `/actuator/health`, compares it in constant time (`MessageDigest.isEqual`) and returns 401 otherwise. The assistant adds the header with a `McpSyncHttpClientRequestCustomizer` bean, which the MCP client auto-configuration applies to every streamable-HTTP request. The same customizer adds `X-Correlation-Id`. The key comes from the env var `MCP_API_KEY`.

## Alternatives
- The MCP Security module (`mcpServerApiKey()` with Spring Security): marked WIP in the docs, bcrypt per request, more concepts.
- OAuth2 client credentials: right for multiple clients, far too heavy for one caller.
- Network isolation only: one misconfigured public domain would expose booking actions.

## Consequences
There is one shared secret to rotate by hand (both services restart). There are no per-caller identities or scopes. The `Origin` header is not validated, which is acceptable because the server is never public.
