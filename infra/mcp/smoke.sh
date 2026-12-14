#!/usr/bin/env bash
# Read-only smoke test of the MCP server of a RUNNING stack, through the MCP Inspector CLI.
# Run it with `make mcp-smoke` (it passes the key and the URL). It is not part of `make test` or CI:
# it needs the running stack and Node. It never calls a tool that changes data (no prepare_booking,
# confirm_booking, cancel_booking or create_support_ticket).
#
# Needs in the environment: MCP_API_KEY. Optional: MCP_URL, INSPECTOR (the command that starts the CLI).
set -euo pipefail

: "${MCP_API_KEY:?MCP_API_KEY is empty: set it in .env}"
MCP_URL="${MCP_URL:-http://127.0.0.1:8081/mcp}"
INSPECTOR="${INSPECTOR:-npx -y @modelcontextprotocol/inspector@2.19.0}"
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
format="$here/format.mjs"
read -r -a inspector_cmd <<<"$INSPECTOR"

expected_tools="$(printf '%s\n' cancel_booking confirm_booking create_support_ticket get_booking \
  get_flight_status list_bookings_by_email prepare_booking search_flights | sort)"

# Tomorrow in Dubai: the flights' dates are airport-local, and the server rejects past dates.
# Node's Intl does the time zone, so this works the same on Linux and macOS (no GNU date).
tomorrow="$(node -e 'console.log(new Date(Date.now() + 864e5).toLocaleDateString("en-CA", { timeZone: "Asia/Dubai" }))')"

# The Inspector CLI prints the MCP result as JSON on stdout. The key is passed as an argument
# (visible in `ps` on this machine while the call runs); it is never printed.
call_tool() {
  local tool="$1"
  shift
  "${inspector_cmd[@]}" --cli "$MCP_URL" --header "X-API-Key: $MCP_API_KEY" \
    --method tools/call --tool-name "$tool" --tool-arg "$@"
}

failures=0
reason=""
run_check() {
  local name="$1"
  reason=""
  if "$2"; then
    echo "PASS  $name"
  else
    echo "FAIL  $name${reason:+: $reason}"
    failures=$((failures + 1))
  fi
}

check_tools_list() {
  local out names
  out="$("${inspector_cmd[@]}" --cli "$MCP_URL" --header "X-API-Key: $MCP_API_KEY" --method tools/list)" \
    || { reason="Inspector CLI failed (see its message above)"; return 1; }
  names="$(printf '%s' "$out" | node "$format" names | sort)" || { reason="unreadable tools/list reply"; return 1; }
  [ "$names" = "$expected_tools" ] || { reason="got: $(tr '\n' ' ' <<<"$names")"; return 1; }
}

check_no_key_is_401() {
  local code
  code="$(curl -sS -o /dev/null -w '%{http_code}' -X POST "$MCP_URL" \
    -H 'Content-Type: application/json' -H 'Accept: application/json, text/event-stream' \
    -d '{"jsonrpc":"2.0","id":1,"method":"tools/list"}')" || { reason="curl failed"; return 1; }
  [ "$code" = "401" ] || { reason="HTTP $code, expected 401"; return 1; }
}

check_search_flights() {
  local out
  out="$(call_tool search_flights origin=DXB destination=LHR "date=$tomorrow" | node "$format" body)" \
    || { reason="tool error or no result: $out"; return 1; }
  node -e 'const b = JSON.parse(process.argv[1]); process.exit(b.flights.some((f) => f.flightNumber === "OX101") ? 0 : 1)' "$out" \
    || { reason="OX101 not in the result for $tomorrow"; return 1; }
}

check_flight_status() {
  local out
  out="$(call_tool get_flight_status flightNumber=OX101 "date=$tomorrow" | node "$format" body)" \
    || { reason="tool error or no result: $out"; return 1; }
  node -e 'const b = JSON.parse(process.argv[1]); process.exit(typeof b.status === "string" ? 0 : 1)' "$out" \
    || { reason="no status in the result for $tomorrow"; return 1; }
}

# Seed booking K7Q2ZP (docs/db-schema.md section 3). get_booking only reads, even for a cancelled booking.
check_get_booking() {
  local out
  out="$(call_tool get_booking reference=K7Q2ZP email=jane.doe@example.com | node "$format" body)" \
    || { reason="tool error or no result: $out"; return 1; }
  node -e 'const b = JSON.parse(process.argv[1]); process.exit(b.reference === "K7Q2ZP" ? 0 : 1)' "$out" \
    || { reason="reference K7Q2ZP not in the result"; return 1; }
}

# A tool error is a normal result with isError true: `format.mjs body` prints it and exits 1.
check_airport_not_served() {
  local out status=0
  # The Inspector exits 5 and prints a summary on stderr for a tool error; that is expected here.
  out="$(call_tool search_flights origin=XXX destination=LHR "date=$tomorrow" 2>/dev/null | node "$format" body)" || status=$?
  [ -n "$out" ] || { reason="no result (transport or auth error)"; return 1; }
  [ "$status" -ne 0 ] || { reason="expected a tool error, got a result"; return 1; }
  node -e 'process.exit(JSON.parse(process.argv[1]).error?.code === "AIRPORT_NOT_SERVED" ? 0 : 1)' "$out" \
    || { reason="expected error code AIRPORT_NOT_SERVED, got: $out"; return 1; }
}

echo "MCP smoke test: $MCP_URL (flight date $tomorrow)"
run_check "tools/list returns the 8 tools" check_tools_list
run_check "request without X-API-Key gets HTTP 401" check_no_key_is_401
run_check "search_flights DXB-LHR returns OX101" check_search_flights
run_check "get_flight_status OX101 returns a status" check_flight_status
run_check "get_booking K7Q2ZP returns the booking" check_get_booking
run_check "search_flights XXX returns AIRPORT_NOT_SERVED" check_airport_not_served

if [ "$failures" -gt 0 ]; then
  echo "$failures check(s) failed"
  exit 1
fi
echo "All checks passed"
