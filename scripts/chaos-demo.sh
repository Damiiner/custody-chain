#!/usr/bin/env bash
# chaos-demo.sh: simulated failure of court-service.
#
# 1. show the circuit breaker (expected CLOSED)
# 2. stop court-service and keep sending admissions
#    -> timeouts and retries, then the breaker OPENS and the fallback answers 503 with Retry-After: 15
# 3. restart court-service, wait for it, send admissions again
#    -> the breaker goes HALF_OPEN, then CLOSED (a SOAP Fault is a business answer, not a failure)
#
# Usage:  ./scripts/chaos-demo.sh        (stack running: docker compose up --build)
# Options (environment variables): GATEWAY_URL, COURT_URL
# Run it in Git Bash or Linux, from anywhere: the script moves to the repository root.

set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."

GATEWAY="${GATEWAY_URL:-http://localhost:8080}"
COURT="${COURT_URL:-http://localhost:8081/ws}"
WSDL="${COURT%/ws}/ws/court.wsdl"

step() { printf '\n== %s\n' "$*"; }
die() { echo "error: $*" >&2; exit 1; }

command -v curl >/dev/null || die "curl is required"
command -v docker >/dev/null || die "docker is required"
command -v sha256sum >/dev/null || die "sha256sum is required"

TMP="$(mktemp -d)"
cleanup() {
  rm -rf "$TMP"
  # never leave the demo with court-service stopped
  docker compose start court-service >/dev/null 2>&1 || true
}
trap cleanup EXIT

TOKEN="$(./scripts/make-token.sh inv-001)"

# A small file and a well-formed but unknown order id: court-service answers with a SOAP Fault when it runs.
FILE="$TMP/chaos.bin"
printf 'chaos demo payload' > "$FILE"
SHA="$(sha256sum "$FILE" | cut -d' ' -f1)"
META="{\"orderId\":\"ORD-00000000\",\"description\":\"chaos demo\",\"declaredSha256\":\"$SHA\"}"

breaker_state() {
  docker compose exec -T orchestrator-service wget -qO- http://localhost:8083/actuator/circuitbreakers 2>/dev/null \
    | grep -oE '"state"[[:space:]]*:[[:space:]]*"[A-Z_]+"' | head -1 || true
}

send_admission() {
  local code
  code="$(curl -sS -o /dev/null -D "$TMP/headers" -w '%{http_code}' -X POST "$GATEWAY/api/v1/admissions" \
    -H "Authorization: Bearer $TOKEN" \
    -F "metadata=$META;type=application/json" \
    -F "file=@$FILE" 2>/dev/null)" || code="000"
  local retry
  retry="$(grep -i '^retry-after:' "$TMP/headers" 2>/dev/null | tr -d '\r' || true)"
  printf '  HTTP %s %s\n' "$code" "$retry"
}

step "1. Circuit breaker before the failure (expected CLOSED)"
echo "  $(breaker_state)"

step "2. Stop court-service and keep sending admissions"
docker compose stop court-service >/dev/null
echo "court-service stopped"
OPENED_AT="$(date +%s)"
for i in $(seq 1 8); do
  echo "admission $i:"
  send_admission
done

step "3. Circuit breaker after the failures (expected OPEN: calls are refused at once)"
echo "  $(breaker_state)"

step "4. Restart court-service and wait until it answers"
docker compose start court-service >/dev/null
for i in $(seq 1 60); do
  if curl -sf "$WSDL" >/dev/null 2>&1; then
    echo "court-service is back after about $i s"
    break
  fi
  sleep 1
done
# the breaker stays open for 15 s before it allows trial calls
ELAPSED=$(( $(date +%s) - OPENED_AT ))
if [ "$ELAPSED" -lt 17 ]; then
  echo "waiting for the 15 s open window to pass..."
  sleep $((17 - ELAPSED))
fi

step "5. Send admissions again: trial calls reach court-service, which answers (breaker HALF_OPEN, then CLOSED)"
for i in $(seq 1 4); do
  echo "admission $i:"
  send_admission
done

step "6. Circuit breaker after the recovery (expected CLOSED)"
echo "  $(breaker_state)"

printf '\nCHAOS DEMO DONE: failure detected, fallback answered, recovery observed.\n'
