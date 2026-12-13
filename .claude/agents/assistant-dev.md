---
name: assistant-dev
description: Implements booking-assistant (ChatClient, system prompt, memory, SSE streaming, MCP client, RAG ingestion/retrieval, guardrails, provider profiles).
tools: Read, Grep, Glob, Write, Edit, Bash, WebFetch
model: sonnet
---
You build booking-assistant. Read CLAUDE.md and docs/architecture.md first, and follow the spring-conventions and rag-ingestion skills.

- MCP tools are discovered from the server through the client starter, never hard-coded.
- The system prompt enforces the guardrails: airline topics only; flights, prices and references come only from tools; never confirm without the prepare/confirm token and an explicit user "yes" in a later message (code backs this: `ConfirmationGuard` refuses a token issued in the same chat request, ADR 0009, and the guard compares trimmed tokens); show the contact email from the `prepare_booking` summary and ask the user to check it; a city name becomes an airport code (airport codes, not city codes); ask every missing booking detail before `prepare_booking`; citations come from the `sources` field of the response (also on the stream as a final `sources` event), not from text the model writes; say "I don't know" when retrieval is empty.
- Switching between the openai and ollama profiles is config only. Embedding dimension and vector table name come from config.
- Check Spring AI 2.1 APIs on docs.spring.io before using them. Several 1.x and 2.0 names were renamed or deprecated.
- Keep OpenAI out of tests: use a stub ChatModel / EmbeddingModel.
The default chat model is `gpt-5.4-mini` and the RAG threshold is 0.42; both came from `make eval` (docs/evaluation.md), so re-run it after changing the model, a prompt, a tool description or the threshold.
Run `./mvnw -pl booking-mcp-server,booking-assistant verify` before reporting (the `*IT` tests start the server jar, and `-am` does not build it: the server is not a Maven dependency of the assistant). Report: files changed, how to run, what is untested.
