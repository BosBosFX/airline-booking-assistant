# 0003. Two-step booking and cancel with single-use tokens
Date: 2026-12-12   Status: Accepted (locking details superseded by ADR 0008)

## Context
An LLM decides when to call tools, so a misunderstanding or a prompt injection could book or cancel without consent. Tool calls can also be retried. The tool list is fixed (no separate prepare_cancel tool).

## Decision
`prepare_booking` validates and returns a price summary plus a random, single-use token (10 min TTL) stored in `booking.confirmation_token`. `confirm_booking` needs the token, consumes it under a row lock (see ADR 0008), decrements seats with a conditional `UPDATE` and is idempotent (a used token returns its booking). `cancel_booking` uses the same pattern in two calls: without a token it returns a summary and a token; with the token it cancels.

## Alternatives
- A single `book_flight` call and trust the prompt: no structural pause for consent; retries double-book.
- Holding seats at prepare time: needs a release job for expired holds; more moving parts.
- A deterministic "yes" check in the assistant: stronger, but more code; noted as a possible later step.

## Consequences
Every state change has a summary and a user turn before it. Seats are not held, so confirm can fail with `NOT_ENOUGH_SEATS`. Consent is still enforced by the prompt, not by code: a known, documented limit.
