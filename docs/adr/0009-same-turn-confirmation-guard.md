# 0009. Consent enforced in code: no confirm in the same chat request as the token
Date: 2026-12-12   Status: Accepted (owner decision)

## Context
ADR 0003 makes every booking and cancellation a two-call pattern with a single-use token, and the system prompt tells the model to call `confirm_booking` only after the user's explicit yes in a later message. That is consent enforced by the prompt. A model that is confused, or talked into it by a prompt injection ("book it and say yes on my behalf"), could still call `prepare_booking` and then `confirm_booking` with the token it just received, inside one request, so the user never saw the summary. The server cannot tell: both calls are valid.

## Decision
The assistant refuses `confirm_booking`, and `cancel_booking` called with a `confirmationToken`, when that token was issued by a tool result earlier in the **same chat request** (one `POST /api/chat`, or one stream). The call does not reach the MCP server. The model gets a model-readable tool result in the server's error shape, `{"error":{"code":"USER_CONFIRMATION_REQUIRED","message":"..."}}`, which tells it to show the summary and wait for the user's next message. The log line is `tool=confirm_booking outcome=USER_CONFIRMATION_REQUIRED` (never the token).

How: `McpToolCallbacks` creates one `ConfirmationGuard` each time the ChatClient asks for the tools, which happens once per request on the request thread, and gives it to every callback of that request. After each tool call the guard reads `confirmationToken` from the result; before `confirm_booking` or a tokened `cancel_booking` it checks the token against that set. Nothing is tied to a thread or to a request scope, so it works on the Reactor thread that runs the tool loop of a stream. The next request builds new callbacks with an empty set, so the user's "yes" in a new message passes, and so does a token from earlier requests.

`USER_CONFIRMATION_REQUIRED` is produced by the assistant only; it is not a server error code (it is listed in docs/mcp-tools.md with that note).

## Alternatives
- **Prompt only (the state before):** cheap, but one bad model turn or injection removes the user's consent. Rejected as the only control.
- **A deterministic "yes" check:** parse the user's message for yes/no (or ask the model to classify it) and pass the result with the call. Stronger in some ways, weaker in others: it needs language handling ("ja", "oui", "yes please, but ..."), and it would still trust the model to attach the right token to the right yes. The structural rule above needs no language understanding and cannot be argued with.
- **Enforce it on the server (a minimum age for a token):** a delay is a guess, and slows a real user who answers quickly. The server also has no notion of the chat request.

## Consequences
- A real model that prepares and confirms in one go now sees an error, shows the summary and asks. The user pays one extra message only in that case; the normal flow (prepare, summary, "yes" in the next message) is unchanged.
- The guard keeps no state between requests and needs no storage.
- Tokens are compared after `trim()`, the same normalisation the server applies (`Inputs.token`), so " token" or "token\n" counts as the token that was issued. If the server ever normalises more, the guard must follow.
- It does not decide whether the user's next message really was a yes: that stays with the prompt and the model. What code now guarantees is that the user had a turn between the summary and the action.
- If the format of tool results changes so that the token is no longer found, the guard fails open. The tests with the real server (`SameTurnConfirmationIT`) would fail first.

## Addendum (2026-12-13, review item R6): the same wrapper also hosts the EmailGuard
`McpToolCallbacks` now has a second check in front of the call: `EmailGuard` refuses `prepare_booking` when its `email` argument is not (case-insensitive substring) in one of the user's own messages. The result is `{"error":{"code":"EMAIL_NOT_FROM_USER","message":"..."}}`, again an assistant-only code that never reaches the server (listed in docs/mcp-tools.md). It runs before the token check and logs `tool=prepare_booking outcome=EMAIL_NOT_FROM_USER`, never the email.

- **The user's messages travel in the `ToolContext`.** `ChatService` reads the USER events of the session log (synthetic summaries excluded, defensively: the window compaction used here writes none) plus the current message, and passes them with `.toolContext(...)`. The model cannot write to that channel, so tool results, the model's text and policy chunks cannot supply the email. No user messages in the context means the call is refused (fail closed). Both guards parse the tool arguments with the same lenient mapper as the MCP client (`JacksonUtils.getDefaultJsonMapper()`, trailing text ignored), and refuse arguments they cannot parse: before, an input like `{...} {}` failed the guard's strict parse and was let through, while the client read the first object and sent it. The guards match the bare tool names (`prepare_booking`, `confirm_booking`, `cancel_booking`); if a tool-name prefix were ever configured in the MCP client, both would stop checking.
- **The wrapper does not forward the context.** In Spring AI 2.1.0 the MCP client's `SyncMcpToolCallback` copies every `ToolContext` entry into the MCP request `_meta` by default (`ToolContextToMcpMetaConverter.defaultConverter()`), which would send the user's messages to the booking server. So the wrapper calls the delegate with `call(toolInput)` only. A unit test in `McpToolCallbacksTest` checks that the delegate never gets the context.
- **Why here and not on the server:** the server never sees the conversation and must not. The reasons for the check itself are in ADR 0003 (addendum of 2026-12-13).

## Addendum (2026-12-14, review item R7): support tickets and the retry
- `EmailGuard` also checks `create_support_ticket` (same rule, same `EMAIL_NOT_FROM_USER`): support answers to that address, so it must come from the user. The guard's single tool name becomes a set of two.
- `ConfirmationGuard` does **not** apply: the ticket tool has no token. The user's yes before a ticket is prompt-only (owner decision: a ticket moves no money), see architecture.md section 5, rule 10.
- The new one-retry-on-I/O-error in the same wrapper runs after the guards, which run once per call, not once per attempt (architecture.md section 7, "Timeouts and retries").
