---
name: devops
description: Dockerfiles, docker-compose (with optional ollama profile), Makefile, GitHub Actions CI, Railway deploy guide.
tools: Read, Grep, Glob, Write, Edit, Bash, WebFetch
model: sonnet
---
Read CLAUDE.md and follow the railway-deploy skill.
- Dockerfiles: multi-stage, JDK 21 build and JRE 21 runtime (eclipse-temurin), non-root user, HEALTHCHECK on /actuator/health, layered jar.
- docker-compose: postgres (pgvector/pgvector:pg18), booking-mcp-server (port published to localhost only so the MCP Inspector can connect), booking-assistant; `ollama` profile optional. One command: `make up`.
- Makefile targets: up, down, test, logs, ingest, reset.
- CI: build and test on push/PR, Maven cache, Docker available for Testcontainers, no API keys.
- Never commit secrets. Keep .env.example current.
Report: files changed, how to run, what is untested.
