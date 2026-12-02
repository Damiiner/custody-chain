#!/usr/bin/env bash
# demo.sh: the full SEALED demonstration, through the gateway.
#
# Issues a seizure order (SOAP), admits a laptop image (REST + gRPC through the orchestrator),
# polls the evidence status PENDING -> SEALED, then shows the ledger entries and verifies the chain.
#
# Usage:  ./scripts/demo.sh        (stack running: docker compose up --build)
# Options (environment variables): GATEWAY_URL, COURT_URL, IMAGE_MB
# Run it in Git Bash or Linux.

set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."

GATEWAY="${GATEWAY_URL:-http://localhost:8080}"
COURT="${COURT_URL:-http://localhost:8081/ws}"
IMAGE_MB="${IMAGE_MB:-5}"

step() { printf '\n== %s\n' "$*"; }
die() { echo "error: $*" >&2; exit 1; }

command -v curl >/dev/null || die "curl is required"
command -v sha256sum >/dev/null || die "sha256sum is required"

TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

step "0. Token for investigator inv-001 (the token itself is not printed)"
TOKEN="$(./scripts/make-token.sh inv-001)"
echo "token created"

step "1. Issue a seizure order at court-service (SOAP)"
FROM="$(date -u -d '1 day ago' +%F)"
UNTIL="$(date -u -d '30 days' +%F)"
SOAP_BODY="$(cat <<XML
<soapenv:Envelope xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/" xmlns:court="urn:sealed:court:v1">
  <soapenv:Body>
    <court:IssueSeizureOrderRequest>
      <court:issuer>Tribunal de Monastir</court:issuer>
      <court:caseNumber>CASE-DEMO-$(date -u +%s)</court:caseNumber>
      <court:validFrom>$FROM</court:validFrom>
      <court:validUntil>$UNTIL</court:validUntil>
    </court:IssueSeizureOrderRequest>
  </soapenv:Body>
</soapenv:Envelope>
XML
)"
SOAP_RESP="$(curl -sS -H 'Content-Type: text/xml; charset=utf-8' -d "$SOAP_BODY" "$COURT")" \
  || die "court-service is not reachable at $COURT"
ORDER_ID="$(printf '%s' "$SOAP_RESP" | grep -oE '<([A-Za-z0-9_-]+:)?orderId>[^<]+' | head -1 | sed -E 's/<[^>]*>//')"
if [ -z "$ORDER_ID" ]; then
  echo "$SOAP_RESP"
  die "no orderId found in the SOAP response"
fi
echo "order issued: $ORDER_ID (valid from $FROM until $UNTIL)"

step "2. Create a ${IMAGE_MB} MB laptop image and compute its SHA-256"
IMG="$TMP/laptop.img"
head -c $((IMAGE_MB * 1024 * 1024)) /dev/urandom > "$IMG"
SHA="$(sha256sum "$IMG" | cut -d' ' -f1)"
echo "declared sha256: $SHA"

step "3. Admit it through the gateway (REST + JWT), then SOAP + REST + gRPC behind it"
META="{\"orderId\":\"$ORDER_ID\",\"description\":\"Laptop disk image (demo)\",\"declaredSha256\":\"$SHA\"}"
CODE="$(curl -sS -o "$TMP/admission.body" -D "$TMP/admission.headers" -w '%{http_code}' \
  -X POST "$GATEWAY/api/v1/admissions" \
  -H "Authorization: Bearer $TOKEN" \
  -F "metadata=$META;type=application/json" \
  -F "file=@$IMG")" || die "gateway is not reachable at $GATEWAY"
echo "HTTP $CODE"
if [ "$CODE" != "202" ]; then
  cat "$TMP/admission.body"
  echo
  die "the admission was not accepted"
fi
LOCATION="$(grep -i '^location:' "$TMP/admission.headers" | tr -d '\r' | awk '{print $2}')"
EVIDENCE_ID="${LOCATION##*/}"
[ -n "$EVIDENCE_ID" ] || die "no Location header in the answer"
echo "evidence id: $EVIDENCE_ID"

step "4. Poll the evidence status (PENDING, then SEALED)"
STATUS=""
for attempt in $(seq 1 30); do
  BODY="$(curl -sS "$GATEWAY/api/v1/admissions/$EVIDENCE_ID" -H "Authorization: Bearer $TOKEN")"
  STATUS="$(printf '%s' "$BODY" | grep -oE '"status"[[:space:]]*:[[:space:]]*"[A-Z]+"' | head -1 | grep -oE '[A-Z]{4,}' | tail -1 || true)"
  echo "  attempt $attempt: ${STATUS:-unknown}"
  if [ "$STATUS" = "SEALED" ] || [ "$STATUS" = "REJECTED" ]; then
    break
  fi
  sleep 1
done
[ "$STATUS" = "SEALED" ] || die "the evidence ended as '${STATUS:-unknown}', expected SEALED"

step "5. Ledger entries (hash-chained)"
curl -sS "$GATEWAY/api/v1/ledger/entries" -H "Authorization: Bearer $TOKEN"
echo

step "6. Verify the whole ledger chain"
curl -sS "$GATEWAY/api/v1/ledger/verify" -H "Authorization: Bearer $TOKEN"
echo

if command -v grpcurl >/dev/null; then
  step "7. gRPC services exposed by integrity-service (server reflection)"
  grpcurl -plaintext localhost:9090 list || echo "(integrity-service gRPC port not reachable)"
fi

printf '\nDEMO OK: evidence %s is SEALED and recorded in the ledger.\n' "$EVIDENCE_ID"
