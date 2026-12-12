# 0005. Conversation memory with Spring AI Session Memory (JDBC)
Date: 2026-12-12   Status: Accepted

## Context
The assistant needs multi-turn memory that survives restarts, and the confirmation token from a tool result must still be there when the user says "yes" in the next request. In Spring AI 2.1, `ChatMemory` and `MessageChatMemoryAdvisor` are deprecated (removal in 3.0).

## Decision
Use Session Memory: `spring-ai-starter-model-session-jdbc`, `SessionAdvisors.builder(sessionService)` with compaction (`TurnCountTrigger(20)`, keep the last 10 turns), and `.advisors(SessionAdvisors.session(conversationId))` per request. The client sends `conversationId` (a UUID). Flyway owns the three `ai_session*` tables (a copy of Spring AI's PostgreSQL script); `initialize-schema: never`; TTL 7 days.

## Alternatives
- Deprecated `MessageChatMemoryAdvisor` + JDBC repository: would need a migration before 3.0.
- Our own history table: more code, and we would have to store tool calls ourselves.
- In-memory: lost on restart and does not work with more than one instance.

## Consequences
Tool calls and results are stored, so tokens and personal data sit in the session log until the TTL removes them. A Spring AI upgrade can change the session schema, so diff the script on upgrade. A guessable conversationId would expose a session, so it must be a UUID.
