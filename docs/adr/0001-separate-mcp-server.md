# 0001. Separate MCP server for booking data and rules
Date: 2026-12-12   Status: Accepted

## Context
The assistant needs flight search, booking and cancel actions. Booking rules (seats, tokens, idempotency) must be testable without an LLM. The demo should show MCP as a real boundary, not only in-process `@Tool` methods.

## Decision
Two Spring Boot apps. `booking-mcp-server` owns the `booking` schema and all booking rules (one service layer) and exposes them as MCP tools (7 at Gate 0; 8 since R7, which added `create_support_ticket`). `booking-assistant` owns chat, memory and RAG, and reaches booking data only through its MCP client.

## Alternatives
- One app with local `@Tool` methods: simpler to run, but there is no protocol boundary to show and the rules get mixed with chat code.
- Server with REST, assistant calls REST: a second contract to keep in sync, and the MCP Inspector demo is lost.

## Consequences
Two deployables, two DB users and an API key between them. The tool contract (`docs/mcp-tools.md`) becomes the integration point and needs a contract test. Any MCP client (the Inspector, other agents) can use the same tools.
