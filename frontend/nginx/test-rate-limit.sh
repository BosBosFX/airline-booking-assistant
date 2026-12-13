#!/usr/bin/env bash
# Checks the per-IP rate limit of the frontend's nginx (docs/architecture.md section 4).
# Runs the real default.conf.template and nginx.conf in the same nginx image the Dockerfile uses,
# as the non-root user, in front of a fake assistant that always answers 200. No OpenAI key, no
# assistant, no SPA build. Needs Docker, curl and python3. Takes about 8 seconds.
# What it does not cover: the static files and the SPA (the Dockerfile's other stage).
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
dockerfile="$here/../Dockerfile"
# Read from the Dockerfile so the test cannot drift from the image that is shipped.
image=$(sed -n 's/^FROM \(nginx:[^ ]*\).*/\1/p' "$dockerfile")
filter=$(sed -n 's/^ENV NGINX_ENVSUBST_FILTER=//p' "$dockerfile")
[ -n "$image" ] && [ -n "$filter" ] || { echo "Could not read the nginx image or the filter from $dockerfile"; exit 1; }

id=$$
net=rl-test-net-$id
fake=rl-test-fake-$id
fe=rl-test-frontend-$id
work=$(mktemp -d)

cleanup() {
  docker rm -f "$fe" "$fake" >/dev/null 2>&1 || true
  docker network rm "$net" >/dev/null 2>&1 || true
  rm -rf "$work"
}
trap cleanup EXIT

failures=0
check() { # check "what" "expected" "actual"
  if [ "$2" = "$3" ]; then echo "  ok    $1"; else echo "  FAIL  $1 (expected '$2', got '$3')"; failures=$((failures + 1)); fi
}
status() { curl -s -o /dev/null -w '%{http_code}' "$@"; }

# The fake assistant: any path answers 200.
cat > "$work/fake.conf" <<'EOF'
server {
  listen 8080;
  default_type application/json;
  location / { return 200 '{"fake":true}'; }
}
EOF

docker network create "$net" >/dev/null
docker run -d --name "$fake" --network "$net" -v "$work/fake.conf:/etc/nginx/conf.d/default.conf:ro" "$image" >/dev/null

# Same as the Dockerfile: user nginx, a writable conf.d for the generated file (a tmpfs here, so
# the image's own default.conf is out of the way too), the filter and ASSISTANT_URL.
docker run -d --name "$fe" --network "$net" --user nginx \
  --tmpfs /etc/nginx/conf.d:rw,uid=101,gid=101 \
  -v "$here/nginx.conf:/etc/nginx/nginx.conf:ro" \
  -v "$here/templates:/etc/nginx/templates:ro" \
  -e "NGINX_ENVSUBST_FILTER=$filter" -e "ASSISTANT_URL=http://$fake:8080" \
  -p 127.0.0.1::8080 "$image" >/dev/null
base="http://127.0.0.1:$(docker port "$fe" 8080/tcp | head -n1 | sed 's/.*://')"

# /api/health is never limited, so waiting on it does not use up the chat allowance.
for _ in $(seq 1 30); do
  [ "$(status "$base/api/health")" = 200 ] && break
  sleep 0.5
done

echo "Config"
if docker exec "$fe" nginx -t 2>"$work/nginx-t.txt"; then
  echo "  ok    nginx -t on the rendered config"
else
  echo "  FAIL  nginx -t"; cat "$work/nginx-t.txt"; failures=$((failures + 1))
fi

chat() { # chat <path>: one POST, prints the status code
  status -X POST -H 'Content-Type: application/json' -d '{}' "$base$1"
}

echo "Health is never limited"
codes=$(for _ in $(seq 1 20); do status "$base/api/health"; echo; done | sort -u | tr -d '\n')
check "20 quick GET /api/health" 200 "$codes"

echo "Six requests in a row pass (1 + burst 5), shared by both endpoints"
codes=$( { for _ in 1 2 3; do chat /api/chat; echo; chat /api/chat/stream; echo; done; } | sort -u | tr -d '\n')
check "3 x /api/chat and 3 x /api/chat/stream" 200 "$codes"

echo "The seventh is rejected, on either endpoint"
check "POST /api/chat" 429 "$(chat /api/chat)"
check "POST /api/chat/stream" 429 "$(chat /api/chat/stream)"

echo "The 429 follows the problem contract"
curl -s -i -X POST -H 'Content-Type: application/json' -d '{}' "$base/api/chat" > "$work/429.txt"
tr -d '\r' < "$work/429.txt" > "$work/429-lf.txt"
header() { # header <name> <file>: the value of one header, or empty
  { grep -i "^$1:" "$2" || true; } | head -n1 | cut -d: -f2- | sed 's/^ *//'
}
# The 429 repeats the three security headers by hand, so compare them with the ones on a normal
# page (GET /, not limited): the two copies cannot drift apart without this test failing.
curl -s -i "$base/" | tr -d '\r' > "$work/page-lf.txt"

check "status line" 429 "$(head -n1 "$work/429-lf.txt" | cut -d' ' -f2)"
check "Content-Type" "application/problem+json" "$(header Content-Type "$work/429-lf.txt")"
check "Retry-After" 7 "$(header Retry-After "$work/429-lf.txt")"
for name in Content-Security-Policy X-Content-Type-Options Referrer-Policy; do
  page=$(header "$name" "$work/page-lf.txt")
  check "$name is on GET /" 1 "$([ -n "$page" ] && echo 1 || echo 0)"
  check "$name on the 429 is identical to GET /" "$page" "$(header "$name" "$work/429-lf.txt")"
done
header_id=$(header X-Correlation-Id "$work/429-lf.txt")
check "X-Correlation-Id is 32 hex characters" 1 "$(printf '%s' "$header_id" | grep -c -E '^[0-9a-f]{32}$')"
# The body is the part after the first empty line. python3 also proves that it is valid JSON.
sed '1,/^$/d' "$work/429-lf.txt" > "$work/body.json"
fields=$(python3 -I - "$work/body.json" "$header_id" <<'EOF'
import json, sys
body = json.load(open(sys.argv[1]))
print(body["title"], body["status"], body["code"], body["instance"],
      body["correlationId"] == sys.argv[2], bool(body["detail"]))
EOF
) || fields="not the expected JSON"
check "JSON body" "Too Many Requests 429 RATE_LIMITED /api/chat True True" "$fields"

# limit_req_log_level warn: the error_log (level notice) shows the rejections.
# The logs go to a file first: with "docker logs | grep -q", grep stops at the first match and,
# under pipefail, the closed pipe could make the pipeline fail.
docker logs "$fe" > "$work/log.txt" 2>&1
check "rejections are logged" 1 "$(grep -q '\[warn\].*limiting requests' "$work/log.txt" && echo 1 || echo 0)"

echo "Health still works while chat is limited"
check "GET /api/health" 200 "$(status "$base/api/health")"

echo "Retry-After is honest: after 7 s (its value) one request passes again"
sleep 7
check "POST /api/chat" 200 "$(chat /api/chat)"

echo
if [ "$failures" -eq 0 ]; then echo "Rate limit test: all checks passed"; else echo "Rate limit test: $failures check(s) FAILED"; exit 1; fi
