---
name: mcp-tool-design
description: How to design and implement MCP tools in booking-mcp-server so an LLM uses them correctly and safely. Use when adding or changing a tool.
---
# MCP tool design

1. **Names:** snake_case verb_noun (`search_flights`, `prepare_booking`). They never change after the contract is approved.
2. **Descriptions are written for the model.** Say when to use the tool, what it returns, what it must not be used for, and its preconditions. Example: "Confirms a booking prepared by prepare_booking. Call ONLY after the user explicitly said yes to the summary. Requires the confirmationToken."
3. **Inputs:** few, flat and typed. Use ISO dates (`2026-12-24`) and IATA-style 3-letter codes. Describe each param with `@McpToolParam(description=..., required=...)`. Never accept free-form JSON.
4. **Outputs:** small records with the fields the model needs to answer. Prices carry an amount and a currency. Never return other customers' data.
5. **Errors:** return a clear, model-readable error (code + message) that the model can relay. Do not leak stack traces.
6. **Safety:** state-changing actions are two-step. `prepare_*` returns a summary plus a single-use token with an expiry; `confirm_*` / `cancel_*` require the token. Confirm is idempotent: the same token returns the same booking.
7. **Thin adapter:** the tool method validates, calls the service and maps the result. No rules in the tool.
8. **Observability:** log tool name, duration and outcome (`ok` / error code). No arguments that carry PII.
9. **Contract test:** list the tools through an MCP client and assert names, required params and descriptions. That test catches accidental breaking changes.
