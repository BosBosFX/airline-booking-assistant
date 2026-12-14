# Commands for the whole stack. `make help` lists them. Needs Docker with the compose plugin and a .env file.
#
# `make test` and `make eval` run ./mvnw, which needs JDK 21 and a Docker engine for Testcontainers.
# If your shell defaults differ, set them first:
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

# --- MCP Inspector tooling (docs/mcp-inspector.md) ---
# These targets talk to the MCP server of a running stack on this machine (default 127.0.0.1:8081). They run the
# MCP Inspector with npx, which downloads it on first use, so they need Node 22.23.4+, 24.22.1+ or 26.12.1+
# (Node 26 from frontend/.nvmrc is the documented path) and network access once. MCP_API_KEY is read from .env;
# the recipes never print it. The Inspector gets it as a command-line argument, so it is visible in `ps` on this machine.
# The URL and the pinned version can be overridden: make mcp-tools MCP_URL=http://other-host:8081/mcp
MCP_URL ?= http://127.0.0.1:8081/mcp
INSPECTOR_VERSION ?= 2.19.0
INSPECTOR := npx -y @modelcontextprotocol/inspector@$(INSPECTOR_VERSION)

# Shell snippet, not a target: sets $key from .env, or stops with a message. Reads the file with grep like `make ingest`.
READ_MCP_KEY = key=$$(grep '^MCP_API_KEY=' .env | cut -d= -f2-); test -n "$$key" || { echo "MCP_API_KEY is empty or missing in .env"; exit 1; }

# Printed when the Inspector CLI fails for a reason other than a tool error. It prints its own message on stderr.
MCP_FAILED = echo "The Inspector CLI exited with $$rc (3: the server answered 401, check MCP_API_KEY in .env; 4: the server is unreachable, is the stack up?)" >&2

.PHONY: inspector mcp-tools mcp-call mcp-logs mcp-smoke check-inspector-node

# The Inspector needs a newer Node than most of the project does (the engines field of its package.json).
check-inspector-node:
	@command -v node >/dev/null 2>&1 || { echo "Node is required for the MCP Inspector (found no node on the PATH). Run: cd frontend && nvm use && cd ..   then run make again from the repo root."; exit 1; }
	@node -e 'const [a, b, c] = process.versions.node.split(".").map(Number); const atLeast = (x, y, z) => a === x && (b > y || (b === y && c >= z)); process.exit(atLeast(22, 23, 4) || atLeast(24, 22, 1) || atLeast(26, 12, 1) || a > 26 ? 0 : 1)' \
	  || { echo "Node $$(node --version) is too old for the MCP Inspector (needs 22.23.4+, 24.22.1+ or 26.12.1+)."; echo "Run: cd frontend && nvm use && cd ..   (frontend/.nvmrc is Node 26), then run make again from the repo root."; exit 1; }

inspector: check-env check-inspector-node ## Open the MCP Inspector web UI connected to the MCP server (needs the stack; Ctrl+C to stop)
	@$(READ_MCP_KEY); \
	echo "Starting the MCP Inspector for $(MCP_URL). Open the URL that it prints below (it contains the access token)."; \
	$(INSPECTOR) --web --server-url $(MCP_URL) --transport http --header "X-API-Key: $$key"

mcp-tools: check-env check-inspector-node ## List the tools of the running MCP server, one name per line
	@$(READ_MCP_KEY); \
	out=$$($(INSPECTOR) --cli $(MCP_URL) --header "X-API-Key: $$key" --method tools/list); rc=$$?; \
	if [ $$rc -ne 0 ]; then $(MCP_FAILED); exit $$rc; fi; \
	printf '%s\n' "$$out" | node infra/mcp/format.mjs names

# The Inspector CLI exits 5 when the tool answers with isError but still prints the result on stdout, so 5 is shown, not failed.
mcp-call: check-env check-inspector-node ## Call one tool: make mcp-call TOOL=<name> ARGS='k=v k=v' (booking tools change data; a tool error exits 0)
	@test -n "$$TOOL" || { echo "Usage: make mcp-call TOOL=<name> ARGS='key=value key=value'  (tool names: make mcp-tools)"; exit 2; }; \
	$(READ_MCP_KEY); \
	set -f; set -- $$ARGS; if [ $$# -gt 0 ]; then set -- --tool-arg "$$@"; fi; \
	out=$$($(INSPECTOR) --cli $(MCP_URL) --header "X-API-Key: $$key" --method tools/call --tool-name "$$TOOL" "$$@"); rc=$$?; \
	if [ $$rc -ne 0 ] && [ $$rc -ne 5 ]; then $(MCP_FAILED); exit $$rc; fi; \
	printf '%s\n' "$$out" | node infra/mcp/format.mjs result

mcp-logs: ## Follow the tool calls in the MCP server log: time, tool, outcome, duration, traceId (Ctrl+C to leave)
	@$(COMPOSE) logs --follow --tail=50 --no-log-prefix booking-mcp-server | node infra/mcp/format.mjs logs

mcp-smoke: check-env check-inspector-node ## Read-only PASS/FAIL checks of the running MCP server (not part of make test or CI)
	@$(READ_MCP_KEY); \
	MCP_API_KEY="$$key" MCP_URL="$(MCP_URL)" INSPECTOR="$(INSPECTOR)" infra/mcp/smoke.sh
