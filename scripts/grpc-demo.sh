#!/usr/bin/env bash
# grpc-demo.sh: the integrity-service streaming demo, straight on gRPC (no court or evidence service needed).
#
# 1. lists the services (server reflection)
# 2. UploadChunks (client streaming): a file sent in 2 chunks, the SHA-256 comes back
# 3. VerifyHash with the right hash: match
# 4. ListAuditTrail (server streaming): the audit records
# 5. VerifyHash with a wrong hash: DATA_LOSS, the stored file is deleted, a MISMATCH is audited
# 6. VerifyHash again: NOT_FOUND (the file is gone), and the audit trail keeps the whole history
#
# Usage:  ./scripts/grpc-demo.sh        (stack running: docker compose up --build -d)
# Options (environment variables): COMPOSE_NETWORK (default custody-chain_sealed-net), TARGET (default integrity-service:9090)
# Needs Docker only: grpcurl runs from its own image. Run it in Git Bash or Linux.

set -euo pipefail

NETWORK="${COMPOSE_NETWORK:-custody-chain_sealed-net}"
TARGET="${TARGET:-integrity-service:9090}"
SERVICE=sealed.integrity.v1.IntegrityService

step() { printf '\n== %s\n' "$*"; }
die() { echo "error: $*" >&2; exit 1; }

command -v docker >/dev/null || die "docker is required"
command -v sha256sum >/dev/null || die "sha256sum is required"
command -v base64 >/dev/null || die "base64 is required"

grpc() { docker run --rm --network "$NETWORK" fullstorydev/grpcurl -plaintext "$@"; }

# the same file in two chunks: "hello " (offset 0) and "sealed" (offset 6)
ID="demo-$(date +%s)"
PART1="hello "
PART2="sealed"
SHA="$(printf '%s%s' "$PART1" "$PART2" | sha256sum | cut -d' ' -f1)"
B64_1="$(printf '%s' "$PART1" | base64 -w0)"
B64_2="$(printf '%s' "$PART2" | base64 -w0)"
WRONG="0000000000000000000000000000000000000000000000000000000000000000"

step "1. Services exposed by integrity-service (server reflection)"
grpc "$TARGET" list || die "integrity-service is not reachable on network $NETWORK (is the stack up? docker network ls)"

step "2. UploadChunks (client streaming): evidence $ID in 2 chunks"
echo "expected sha256: $SHA"
UPLOAD="$(grpc -d "{\"evidence_id\":\"$ID\",\"offset\":0,\"data\":\"$B64_1\"} {\"evidence_id\":\"$ID\",\"offset\":${#PART1},\"data\":\"$B64_2\"}" \
  "$TARGET" "$SERVICE/UploadChunks")"
echo "$UPLOAD"
echo "$UPLOAD" | grep -q "$SHA" || die "the returned sha256 is not the expected one"

step "3. VerifyHash with the right hash"
OK="$(grpc -d "{\"evidence_id\":\"$ID\",\"declared_sha256\":\"$SHA\"}" "$TARGET" "$SERVICE/VerifyHash")"
echo "$OK"
echo "$OK" | grep -q '"match": true' || die "expected match true"

step "4. ListAuditTrail (server streaming)"
grpc -d "{\"evidence_id\":\"$ID\"}" "$TARGET" "$SERVICE/ListAuditTrail"

step "5. VerifyHash with a WRONG hash: DATA_LOSS, the file is deleted"
BAD="$(grpc -d "{\"evidence_id\":\"$ID\",\"declared_sha256\":\"$WRONG\"}" "$TARGET" "$SERVICE/VerifyHash" 2>&1 || true)"
echo "$BAD" | head -4
echo "$BAD" | grep -q 'DataLoss' || die "expected DataLoss for a wrong hash"

step "6. VerifyHash again: the file is gone (NOT_FOUND). The audit trail keeps the history"
GONE="$(grpc -d "{\"evidence_id\":\"$ID\",\"declared_sha256\":\"$WRONG\"}" "$TARGET" "$SERVICE/VerifyHash" 2>&1 || true)"
echo "$GONE" | head -4
echo "$GONE" | grep -q 'NotFound' || die "expected NotFound after the mismatch"
TRAIL="$(grpc -d "{\"evidence_id\":\"$ID\"}" "$TARGET" "$SERVICE/ListAuditTrail")"
echo "$TRAIL"
for kind in UPLOADED VERIFIED MISMATCH; do
  echo "$TRAIL" | grep -q "\"$kind\"" || die "the audit trail has no $kind record"
done

printf '\nGRPC DEMO OK: upload, verify, mismatch and audit trail all behave as specified for %s.\n' "$ID"
