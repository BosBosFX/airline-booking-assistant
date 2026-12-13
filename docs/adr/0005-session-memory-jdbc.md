# 0005. Conversation memory with Spring AI Session Memory (JDBC)
Date: 2026-12-12   Status: Accepted

## Context
The assistant needs multi-turn memory that survives restarts, and the confirmation token from a tool result must still be there when the user says "yes" in the next request. In Spring AI 2.1, `ChatMemory` and `MessageChatMemoryAdvisor` are deprecated (removal in 3.0).

## Decision
Use Session Memory: `spring-ai-starter-model-session-jdbc`, `SessionAdvisors.builder(sessionService)` with compaction (`TurnCountTrigger(20)`, keep the last 10 turns), and `.advisors(SessionAdvisors.session(conversationId))` per request. The client sends `conversationId` (a UUID). Flyway owns the three `ai_session*` tables (a copy of Spring AI's PostgreSQL script); `initialize-schema: never`; `time-to-live` 7 days, deleted by our own purge job (see the note below).

## Alternatives
- Deprecated `MessageChatMemoryAdvisor` + JDBC repository: would need a migration before 3.0.
- Our own history table: more code, and we would have to store tool calls ourselves.
- In-memory: lost on restart and does not work with more than one instance.

## Consequences
Tool calls and results are stored, so tokens and personal data sit in the session log until the purge job deletes the expired session (see the note below). A Spring AI upgrade can change the session schema, so diff the script on upgrade. A guessable conversationId would expose a session, so it must be a UUID.

## Note (2026-12-13): the time-to-live needs a purge job
This ADR first said the 7-day TTL removes the data. It does not: Spring AI 2.1 only stores `expires_at`, has no scheduler, and does not check the expiry when it loads a session. `ExpiredSessionPurger` in the assistant now calls `SessionService.deleteExpiredSessions` for the first time 1 minute after start and then one hour after each run ends (`app.session.purge.interval`, switch `app.session.purge.enabled`). Events and index rows go with the session (`ON DELETE CASCADE`). Consequences: an expired session can still be replayed for up to one interval (a test pins it); the expiry is fixed at 7 days after the first message and is not extended; after the purge the same conversation id starts an empty conversation; a purge in the middle of a turn can fail that one request.
