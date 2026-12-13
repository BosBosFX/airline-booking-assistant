# Demo commands. `make help` lists them. Needs Docker with the compose plugin and a .env file.
#
# `make test` and `make eval` run ./mvnw, which needs JDK 21 and a Docker engine for Testcontainers.
# If your shell defaults differ (the case on the author's laptop), set them first:
#   export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
#   export DOCKER_HOST=unix:///var/run/docker.sock
#
# `make test` also runs the frontend checks with `npm` from the PATH: Node 26 (frontend/.nvmrc),
# and the nginx rate-limit check (frontend/nginx/test-rate-limit.sh), which needs Docker and curl.
# With nvm, run `nvm use` in frontend/ in your shell first (make does not load nvm itself).
#
# `make up` and the other compose targets use whichever engine the docker CLI points to. On a
# machine with two engines (Docker Desktop and the system engine) they are separate: the stack can
# run on Docker Desktop (env -u DOCKER_HOST DOCKER_CONTEXT=desktop-linux make up) while the tests use the system engine.
# Use the same DOCKER_CONTEXT for `make logs`, `make down` and `make reset` as for `make up`:
# a stack started on one engine is not visible on the other.

COMPOSE := docker compose

.PHONY: help up down test test-frontend test-nginx eval logs ingest reset check-env check-node
.DEFAULT_GOAL := help

help: ## List the commands
	@grep -E '^[a-z-]+:.*## ' $(MAKEFILE_LIST) | awk -F':.*## ' '{printf "  make %-14s %s\n", $$1, $$2}'

check-env:
	@test -f .env || { echo "No .env file. Run: cp .env.example .env  (then fill in the values)"; exit 1; }

# Fails before the slow steps and says how to fix it. Keep in step with frontend/.nvmrc (26.15.0);
# npm ci (engine-strict) then enforces the exact minimum from package.json engines.
check-node:
	@v=$$(node --version 2>/dev/null); \
	case "$$v" in v26.*) ;; \
	  *) echo "Node 26 is required for the frontend checks (found: $${v:-no node on the PATH})."; \
	     echo "Run 'nvm use' in frontend/ (it reads frontend/.nvmrc), then run make again."; exit 1;; \
	esac

up: check-env ## Build the images and start everything; returns when all services are healthy
	$(COMPOSE) up --build --detach --wait
	@echo "Ready: UI http://localhost:3000, assistant API http://localhost:8080/api/health, MCP server http://127.0.0.1:8081/mcp (needs X-API-Key), Postgres localhost:5432, pgAdmin http://localhost:5050, Grafana http://localhost:3001"

down: ## Stop and remove the containers (the database volume is kept)
	$(COMPOSE) down

test: check-node ## Backend (./mvnw verify, no eval), the frontend checks, then the nginx rate-limit check
	./mvnw verify
	$(MAKE) test-frontend
	$(MAKE) test-nginx

test-frontend: check-node ## Frontend only: npm ci, lint, typecheck, tests, build
	cd frontend && npm ci && npm run lint && npm run typecheck && npm test && npm run build

test-nginx: ## nginx rate limit: the real config in a container in front of a fake assistant (needs Docker, no key, about 8 s)
	frontend/nginx/test-rate-limit.sh

eval: check-env ## Evaluate RAG answers and conversations with the real OpenAI model (costs money; see docs/evaluation.md)
	set -a; . ./.env; set +a; ./mvnw -pl booking-mcp-server,booking-assistant verify -Peval

logs: ## Follow the logs of all services (Ctrl+C to leave)
	$(COMPOSE) logs --follow --tail=100

ingest: check-env ## Re-load the knowledge documents into the vector store (needs a real OPENAI_API_KEY)
	@key=$$(grep '^ADMIN_API_KEY=' .env | cut -d= -f2-); \
	curl -sS -X POST -H "X-Admin-Key: $$key" -w '\nHTTP %{http_code}\n' http://localhost:8080/api/admin/ingest

reset: check-env ## Delete the database volume and start fresh (new 30-day seed, knowledge re-ingested)
	$(COMPOSE) down --volumes
	$(MAKE) up
