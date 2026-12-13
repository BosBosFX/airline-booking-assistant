# 0003. Two-step booking and cancel with single-use tokens
Date: 2026-12-12   Status: Accepted (locking details superseded by ADR 0008)

## Context
An LLM decides when to call tools, so a misunderstanding or a prompt injection could book or cancel without consent. Tool calls can also be retried. The tool list is fixed (no separate prepare_cancel tool).

## Decision
`prepare_booking` validates and returns a price summary plus a random, single-use token (10 min TTL) stored in `booking.confirmation_token`. `confirm_booking` needs the token, consumes it under a row lock (see ADR 0008), decrements seats with a conditional `UPDATE` and is idempotent (a used token returns its booking). `cancel_booking` uses the same pattern in two calls: without a token it returns a summary and a token; with the token it cancels.

## Alternatives
- A single `book_flight` call and trust the prompt: no structural pause for consent; retries double-book.
- Holding seats at prepare time: needs a release job for expired holds; more moving parts.
- A deterministic "yes" check in the assistant: more code and language handling; the structural same-request rule of ADR 0009 was chosen instead.

## Consequences
Every state change has a summary and a user turn before it. Seats are not held, so confirm can fail with `NOT_ENOUGH_SEATS`. Consent was first enforced by the prompt only, a known limit; ADR 0009 adds a code check in the assistant (a token issued in a chat request cannot be used in the same request), so the user always has a turn between the summary and the action.

## Addendum (2026-12-12): the summary shows the contact email
In a real-model evaluation the model once invented a contact email and prepared a booking with it. The owner chose not to add a code guard (a known limit: the server cannot tell a made-up address from a real one). Instead `prepare_booking` returns `summary.contactEmail` (validated and lower-cased), and the prompt tells the assistant to show it and ask the user to check it, so the user sees the address before saying yes. The cancel flow does not need it: the user supplies the email there to look the booking up.

Update (2026-12-13, review item R6): the owner reversed the "no code guard" choice above. `prepare_booking` is now also refused with `EMAIL_NOT_FROM_USER` when its email is not in one of the user's own messages (`EmailGuard`, ADR 0009 addendum). The summary still shows `contactEmail`, because the user still checks it before the yes.

## Note (2026-12-14, review item R7): support tickets do not use this pattern
`create_support_ticket` (the 8th tool; the tool list in the Context above was the Gate 0 list) creates a ticket in one call, with no token: a ticket moves no money and changes no booking, so the owner chose a prompt-enforced yes instead. The idempotency in this ADR is also why the assistant may retry `confirm_booking` and `cancel_booking` once on an I/O error, and why it never retries `create_support_ticket` (architecture.md section 7).

## Note (2026-12-13): old tokens are purged, so the replay window ends
Idempotency by token means a used token returns its booking (or its cancellation) again, also after it expired. That replay used to last forever, because nothing deleted tokens. A purge job (`TokenPurgeJob`, hourly) now deletes tokens, used or not, 24 hours after they expired (`app.tokens.purge.after`). From then on a repeat `confirm_booking` or `cancel_booking` with that token gets `TOKEN_INVALID`. Bookings are not touched. We keep the idempotency for 24 hours because that is far longer than any client retry; the cost is that a very late retry cannot recover the result and the user has to look the booking up with `get_booking`.
