# Contributing

This is an independent demo project, not affiliated with any airline. It is a reference project, not production software, and it is maintained on a best-effort basis. Issues and small pull requests are welcome; replies may be slow.

## Build and test

You need:

- JDK 21 (if your default `java` is older, set `JAVA_HOME`).
- A Docker engine with the compose plugin. Testcontainers starts `pgvector/pgvector:pg18` for the Java tests, and `make test` also runs a short nginx check in a container.
- Node from `frontend/.nvmrc` (26.15.0). With nvm, run `nvm use` in `frontend/` first; `make` does not load nvm.

Commands:

```
make test                  # ./mvnw verify, the frontend checks, and the nginx rate-limit check
./mvnw spotless:apply      # format the Java code (./mvnw verify fails on unformatted code)
make test-frontend         # frontend only: npm ci, lint, typecheck, tests, build
make up                    # build and start the whole stack; needs .env (cp .env.example .env)
```

The frontend commands, run inside `frontend/`: `npm run dev`, `npm run lint`, `npm run typecheck`, `npm test`, `npm run build`.

`make test` needs no OpenAI key: the tests use a stub model. `make eval` calls the real OpenAI API and costs money. It is opt-in and never needed for a pull request. CI runs `make test` and never `make eval`.

The README has the full quick start, including how to point the tools at the right Docker engine.

## Conventions

- Conventional commits (`feat:`, `fix:`, `docs:`, `chore:` ...).
- One small change per pull request.
- Package by feature (`flight`, `booking`, `chat` ...), not by layer.
- Constructor injection only. Records for DTOs. No Lombok, no MapStruct, no interface with a single implementation.
- Business rules live in services; controllers and MCP tools are thin adapters.
- Comments say why, not what.
- A design decision gets an ADR in `docs/adr/NNNN-title.md`.
- Exact versions in `package.json` (no `^` or `~`); commit `package-lock.json`.
- No secrets in git. Keep `.env.example` current when you add a setting.
- Fictional data only. Never use real airline names, logos or branding. The carrier is the fictional Oases Airlines.

## Pull requests

Fill in the pull request template. Say what changed, why, and how you tested it. Update the docs (and add an ADR when the change is a design decision) in the same pull request.

## Conduct and security

Be kind; see [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md). Report vulnerabilities privately, as described in [SECURITY.md](SECURITY.md), not in a public issue.
