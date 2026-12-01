#!/usr/bin/env bash
# Exemples d'appels REST via la gateway (port 8080). Prérequis : stack lancée + scripts/make-token.sh (P4).
set -euo pipefail
GW=${GATEWAY:-http://localhost:8080}
TOKEN=${TOKEN:-$(./scripts/make-token.sh inv-1)}
AUTH=(-H "Authorization: Bearer $TOKEN")
JSON=(-H "Content-Type: application/json")
HASH=$(printf 'a%.0s' $(seq 1 64))

echo "== 1. 401 sans token";          curl -s -o /dev/null -w "%{http_code}\n" "$GW/api/v1/evidence"
echo "== 2. 400 hash invalide";       curl -s -w "\n%{http_code}\n" "${AUTH[@]}" "${JSON[@]}" -X POST "$GW/api/v1/evidence" \
      -d '{"orderId":"o1","description":"laptop","declaredSha256":"xyz"}'
echo "== 3. 201 + Location";          curl -si "${AUTH[@]}" "${JSON[@]}" -X POST "$GW/api/v1/evidence" \
      -d "{\"orderId\":\"o1\",\"description\":\"laptop\",\"declaredSha256\":\"$HASH\"}" | tee /tmp/evidence.out | head -n 12
ID=$(grep -o '"id":"[^"]*"' /tmp/evidence.out | head -1 | cut -d'"' -f4)
echo "== 4. GET";                    curl -s "${AUTH[@]}" "$GW/api/v1/evidence/$ID"; echo
echo "== 5. 404";                    curl -s -w "\n%{http_code}\n" "${AUTH[@]}" "$GW/api/v1/evidence/00000000-0000-0000-0000-000000000000"
echo "== 6. 409 transfert sur PENDING"; curl -s -w "\n%{http_code}\n" "${AUTH[@]}" "${JSON[@]}" -X POST "$GW/api/v1/evidence/$ID/transfers" \
      -d '{"fromHolder":"inv-1","toHolder":"inv-2"}'
echo "== 7. PATCH description";       curl -s "${AUTH[@]}" "${JSON[@]}" -X PATCH "$GW/api/v1/evidence/$ID" -d '{"description":"laptop Dell"}'; echo
echo "== 8. DELETE (PENDING)";        curl -s -o /dev/null -w "%{http_code}\n" "${AUTH[@]}" -X DELETE "$GW/api/v1/evidence/$ID"
