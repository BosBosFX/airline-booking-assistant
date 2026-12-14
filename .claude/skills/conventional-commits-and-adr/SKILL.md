---
name: conventional-commits-and-adr
description: Commit message format and ADR template for this repo. Use when committing or recording an architecture decision.
---
# Commits
`<type>(<scope>): <imperative summary>`. Types: feat, fix, test, docs, refactor, build, ci, chore. Scopes: mcp-server, assistant, data, infra, docs.
One task per commit. Never commit `.env`, keys or generated secrets. Example: `feat(mcp-server): add prepare_booking tool with expiring token`.

# ADR (docs/adr/NNNN-kebab-title.md)
```
# NNNN. Title
Date: YYYY-MM-DD   Status: Accepted
## Context      (2-4 sentences: the problem and constraints)
## Decision     (what we chose)
## Alternatives (each one line, and why not)
## Consequences (trade-offs, what gets harder)
```
Keep ADRs short (about one page; a design for a later phase may need two). Existing: 0001 to 0012 in docs/adr/ (separate MCP server, pgvector, two-step booking, model profiles, session memory, API-key auth, MCP-only server, JPA, same-turn confirmation guard, SPA frontend, outbox and Kafka (proposed), OpenTelemetry). The next one is 0013. A later change to an ADR goes in an "Addendum" section with a date (as in ADR 0003), not in a new file, unless the decision is replaced.
