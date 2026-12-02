#!/usr/bin/env bash
# benchmark.sh (P3): the same file sent by REST multipart and by gRPC client streaming.
#
#   REST  : POST /api/v1/admissions through the gateway (multipart: metadata + file), timed until the
#           202 answer. This is the full admission (SOAP check, REST create, gRPC upload, VerifyHash).
#   gRPC  : UploadChunks straight to integrity-service on port 9090, 64 KB chunks (client streaming).
#
# Each mode runs RUNS times (default 3); the table shows the median wall-clock time, the throughput and
# the peak memory of the receiving container (orchestrator-service for REST, integrity-service for
# gRPC), sampled with docker stats during the run. The table is printed and saved to
# report/benchmark-results.md for the report (section B4: no figure is written before the run).
#
# Caveat to quote in the report: grpcurl reads the chunks as JSON with base64 data, so the gRPC figure
# includes JSON decoding on the client and is a pessimistic value for gRPC.
#
# Usage:  ./scripts/benchmark.sh            (stack running: docker compose up --build)
# Options (environment variables): SIZE_MB (50), RUNS (3), MODE (all | rest | grpc),
#                                   GATEWAY_URL, COURT_URL, GRPC_TARGET
# Needs: curl, sha256sum, base64, split, docker; grpcurl for the gRPC mode. Git Bash or Linux.

set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."

GATEWAY="${GATEWAY_URL:-http://localhost:8080}"
COURT="${COURT_URL:-http://localhost:8081/ws}"
GRPC_TARGET="${GRPC_TARGET:-localhost:9090}"
SIZE_MB="${SIZE_MB:-50}"
RUNS="${RUNS:-3}"
MODE="${MODE:-all}"
CHUNK=65536
RESULTS="report/benchmark-results.md"

step() { printf '\n== %s\n' "$*"; }
die() { echo "error: $*" >&2; exit 1; }

for tool in curl sha256sum base64 split; do
  command -v "$tool" >/dev/null || die "$tool is required"
done
case "$MODE" in all|rest|grpc) ;; *) die "MODE must be all, rest or grpc" ;; esac
if [ "$MODE" != "rest" ]; then
  command -v grpcurl >/dev/null || die "grpcurl is required for the gRPC mode (or run MODE=rest)"
fi

TMP="$(mktemp -d)"
SAMPLER_PID=""
cleanup() {
  [ -n "$SAMPLER_PID" ] && kill "$SAMPLER_PID" 2>/dev/null || true
  rm -rf "$TMP"
}
trap cleanup EXIT

now_ms() { echo $(( $(date +%s%N) / 1000000 )); }

new_id() {
  if [ -r /proc/sys/kernel/random/uuid ]; then cat /proc/sys/kernel/random/uuid
  elif command -v uuidgen >/dev/null; then uuidgen | tr 'A-Z' 'a-z'
  else printf 'bench-%s-%s' "$(date +%s)" "$RANDOM"; fi
}

# ---- peak memory of a container, sampled every 0.5 s with docker stats ----
container_of() { docker compose ps -q "$1" 2>/dev/null | head -1; }

to_mib() { # "123.4MiB" / "1.2GiB" / "800KiB" -> MiB (integer)
  awk -v v="$1" 'BEGIN {
    n = v; sub(/[A-Za-z]+$/, "", n); u = v; sub(/^[0-9.]+/, "", u);
    f = (u == "GiB") ? 1024 : (u == "KiB" ? 1/1024 : (u == "B" ? 1/1048576 : 1));
    printf "%d", n * f + 0.5 }'
}

start_sampler() { # $1 = compose service
  local id
  id="$(container_of "$1")"
  : > "$TMP/mem.samples"
  [ -n "$id" ] || return 0
  ( while true; do
      docker stats --no-stream --format '{{.MemUsage}}' "$id" 2>/dev/null | awk '{print $1}' >> "$TMP/mem.samples"
      sleep 0.5
    done ) &
  SAMPLER_PID=$!
}

stop_sampler() { # prints the peak in MiB, or n/a
  [ -n "$SAMPLER_PID" ] && kill "$SAMPLER_PID" 2>/dev/null && wait "$SAMPLER_PID" 2>/dev/null || true
  SAMPLER_PID=""
  local peak=0 mib line
  while read -r line; do
    [ -n "$line" ] || continue
    mib="$(to_mib "$line")"
    [ "$mib" -gt "$peak" ] && peak="$mib"
  done < "$TMP/mem.samples"
  if [ "$peak" -gt 0 ]; then echo "$peak"; else echo "n/a"; fi
}

median() { sort -n | awk '{ a[NR] = $1 } END { if (NR == 0) { print "n/a" } else { print a[int((NR + 1) / 2)] } }'; }

# ---- the test file ----
step "Test file: $SIZE_MB MB of random data"
FILE="$TMP/evidence.img"
head -c $((SIZE_MB * 1024 * 1024)) /dev/urandom > "$FILE"
SHA="$(sha256sum "$FILE" | cut -d' ' -f1)"
echo "sha256: $SHA"

REST_TIMES=(); REST_MEM=(); GRPC_TIMES=(); GRPC_MEM=()

# ---- REST multipart through the gateway ----
issue_order() {
  local from until body resp
  from="$(date -u -d '1 day ago' +%F)"
  until="$(date -u -d '30 days' +%F)"
  body="<soapenv:Envelope xmlns:soapenv=\"http://schemas.xmlsoap.org/soap/envelope/\" xmlns:court=\"urn:sealed:court:v1\">
  <soapenv:Body><court:IssueSeizureOrderRequest>
    <court:issuer>Tribunal de Monastir</court:issuer><court:caseNumber>CASE-BENCH-$(date +%s)-$RANDOM</court:caseNumber>
    <court:validFrom>$from</court:validFrom><court:validUntil>$until</court:validUntil>
  </court:IssueSeizureOrderRequest></soapenv:Body></soapenv:Envelope>"
  resp="$(curl -sS -H 'Content-Type: text/xml; charset=utf-8' -d "$body" "$COURT")" || die "court-service is not reachable at $COURT"
  printf '%s' "$resp" | grep -oE '<([A-Za-z0-9_-]+:)?orderId>[^<]+' | head -1 | sed -E 's/<[^>]*>//'
}

if [ "$MODE" != "grpc" ]; then
  step "REST multipart: POST $GATEWAY/api/v1/admissions ($RUNS runs)"
  TOKEN="$(./scripts/make-token.sh bench-investigator)"
  for run in $(seq 1 "$RUNS"); do
    ORDER_ID="$(issue_order)"
    [ -n "$ORDER_ID" ] || die "no orderId in the SOAP answer"
    META="{\"orderId\":\"$ORDER_ID\",\"description\":\"benchmark $SIZE_MB MB (run $run)\",\"declaredSha256\":\"$SHA\"}"
    start_sampler orchestrator-service
    t0="$(now_ms)"
    code="$(curl -sS -o "$TMP/rest.body" -w '%{http_code}' -X POST "$GATEWAY/api/v1/admissions" \
      -H "Authorization: Bearer $TOKEN" \
      -F "metadata=$META;type=application/json" -F "file=@$FILE")" || code="000"
    t1="$(now_ms)"
    mem="$(stop_sampler)"
    if [ "$code" != "202" ]; then
      cat "$TMP/rest.body"; echo
      die "REST run $run answered HTTP $code (expected 202)"
    fi
    echo "  run $run: $((t1 - t0)) ms, orchestrator peak ${mem} MiB"
    REST_TIMES+=("$((t1 - t0))"); REST_MEM+=("$mem")
  done
fi

# ---- gRPC client streaming straight to integrity-service ----
if [ "$MODE" != "rest" ]; then
  step "gRPC client streaming: UploadChunks on $GRPC_TARGET, 64 KB chunks ($RUNS runs)"
  echo "preparing the chunk stream (not timed)..."
  mkdir -p "$TMP/chunks"
  split -b "$CHUNK" -a 5 "$FILE" "$TMP/chunks/c"
  for c in "$TMP/chunks"/c*; do base64 < "$c" | tr -d '\n' > "$c.b64"; echo >> "$c.b64"; rm "$c"; done
  for run in $(seq 1 "$RUNS"); do
    ID="$(new_id)"
    offset=0
    : > "$TMP/stream.json"
    for c in "$TMP/chunks"/c*.b64; do
      printf '{"evidence_id":"%s","offset":%d,"data":"' "$ID" "$offset" >> "$TMP/stream.json"
      tr -d '\n' < "$c" >> "$TMP/stream.json"
      printf '"}\n' >> "$TMP/stream.json"
      offset=$((offset + CHUNK))
    done
    start_sampler integrity-service
    t0="$(now_ms)"
    if ! grpcurl -plaintext -max-time 120 -max-msg-sz 4194304 -d @ "$GRPC_TARGET" \
         sealed.integrity.v1.IntegrityService/UploadChunks < "$TMP/stream.json" > "$TMP/grpc.out" 2>&1; then
      stop_sampler >/dev/null
      cat "$TMP/grpc.out"
      die "gRPC run $run failed"
    fi
    t1="$(now_ms)"
    mem="$(stop_sampler)"
    grep -q "$SHA" "$TMP/grpc.out" || { cat "$TMP/grpc.out"; die "the hash returned by UploadChunks is not $SHA"; }
    echo "  run $run: $((t1 - t0)) ms, integrity-service peak ${mem} MiB (hash checked)"
    GRPC_TIMES+=("$((t1 - t0))"); GRPC_MEM+=("$mem")
  done
fi

# ---- table ----
row() { # $1 label, $2 receiving service, then the times array name and memory array name
  local label="$1" svc="$2" t m mbps
  local -n times="$3" mems="$4"
  t="$(printf '%s\n' "${times[@]}" | median)"
  m="$(printf '%s\n' "${mems[@]}" | grep -v 'n/a' | median)"
  mbps="$(awk -v s="$SIZE_MB" -v t="$t" 'BEGIN { printf "%.1f", s / (t / 1000) }')"
  echo "| $label | $t | $mbps | $m ($svc) | $(IFS=,; echo "${times[*]}") |"
}

step "Result (median of $RUNS runs)"
{
  echo "## Benchmark: ${SIZE_MB} MB file, REST multipart vs gRPC client streaming"
  echo
  echo "Measured on $(date -u +'%F %H:%M UTC') with scripts/benchmark.sh (median of $RUNS runs)."
  echo
  echo "| Transport | Time (ms) | Throughput (MB/s) | Peak memory (MiB) | All runs (ms) |"
  echo "|---|---|---|---|---|"
  [ "${#REST_TIMES[@]}" -gt 0 ] && row "REST multipart (full admission via gateway)" orchestrator-service REST_TIMES REST_MEM
  [ "${#GRPC_TIMES[@]}" -gt 0 ] && row "gRPC client streaming, 64 KB chunks (UploadChunks)" integrity-service GRPC_TIMES GRPC_MEM
  echo
  echo "REST includes the whole admission (SOAP, REST create, gRPC upload, VerifyHash, event)."
  echo "gRPC is sent with grpcurl, which decodes base64 JSON chunks on the client: a pessimistic value for gRPC."
} | tee "$TMP/table.md"
mkdir -p report
cp "$TMP/table.md" "$RESULTS"
echo
echo "Saved to $RESULTS"
