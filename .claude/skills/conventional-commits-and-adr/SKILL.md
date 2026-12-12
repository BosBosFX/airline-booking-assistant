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
Keep ADRs under one page. Planned: separate MCP server, pgvector, two-step booking, model profiles, memory store, API-key auth.
