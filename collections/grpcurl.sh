#!/usr/bin/env bash
# grpcurl.sh (P3): manual gRPC calls to integrity-service for the demonstration and the grader.
#
# Shows: server reflection (list, describe), UploadChunks (client streaming), VerifyHash (unary: match,
# then DATA_LOSS on a wrong hash), ListAuditTrail (server streaming) and the status codes.
#
# Usage:
#   ./collections/grpcurl.sh                          upload a small demo file, then verify and list it
#   ./collections/grpcurl.sh <evidenceId> <sha256>    VerifyHash + ListAuditTrail of an admitted item
#                                                     (for example the evidence id printed by demo.sh)
# Options (environment variables): GRPC_TARGET (default localhost:9090)
# Needs grpcurl (https://github.com/fullstorydev/grpcurl). Run it in Git Bash or Linux.
#
# WARNING: a VerifyHash with a wrong hash is a real mismatch: integrity-service deletes the stored file.
# The script only does it on its own demo file, never on an evidence id you pass.

set -uo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."

TARGET="${GRPC_TARGET:-localhost:9090}"
SERVICE="sealed.integrity.v1.IntegrityService"

step() { printf '\n== %s\n' "$*"; }
run() { printf '$ %s\n' "$*"; "$@"; local rc=$?; [ $rc -ne 0 ] && echo "(grpcurl exit code $rc: the status above is the answer)"; return 0; }
die() { echo "error: $*" >&2; exit 1; }

command -v grpcurl >/dev/null || die "grpcurl is required (https://github.com/fullstorydev/grpcurl/releases)"
command -v sha256sum >/dev/null || die "sha256sum is required"

new_id() {
  if [ -r /proc/sys/kernel/random/uuid ]; then cat /proc/sys/kernel/random/uuid
  elif command -v uuidgen >/dev/null; then uuidgen | tr 'A-Z' 'a-z'
  else printf 'grpcurl-demo-%s-%s' "$(date +%s)" "$RANDOM"; fi
}

step "1. Services exposed by integrity-service (server reflection, no .proto needed)"
grpcurl -plaintext "$TARGET" list || die "integrity-service is not reachable at $TARGET (docker compose up --build)"

step "2. Contract of IntegrityService"
run grpcurl -plaintext "$TARGET" describe "$SERVICE"
run grpcurl -plaintext "$TARGET" describe sealed.integrity.v1.Chunk

step "3. Health (grpc.health.v1)"
run grpcurl -plaintext -d '{"service":"sealed.integrity.v1.IntegrityService"}' "$TARGET" grpc.health.v1.Health/Check

if [ $# -ge 2 ]; then
  EVIDENCE_ID="$1"
  SHA="$2"
  step "4. VerifyHash of evidence $EVIDENCE_ID (unary, deadline 2 s)"
  run grpcurl -plaintext -max-time 2 -d "{\"evidence_id\":\"$EVIDENCE_ID\",\"declared_sha256\":\"$SHA\"}" \
    "$TARGET" "$SERVICE/VerifyHash"
  step "5. ListAuditTrail of evidence $EVIDENCE_ID (server streaming)"
  run grpcurl -plaintext -max-time 5 -d "{\"evidence_id\":\"$EVIDENCE_ID\"}" "$TARGET" "$SERVICE/ListAuditTrail"
  exit 0
fi

EVIDENCE_ID="$(new_id)"
CONTENT="SEALED grpcurl demo file $(date -u +%FT%TZ)"
SHA="$(printf '%s' "$CONTENT" | sha256sum | cut -d' ' -f1)"
WRONG_SHA="$(printf 'tampered %s' "$CONTENT" | sha256sum | cut -d' ' -f1)"

step "4. UploadChunks (client streaming): two chunks for evidence $EVIDENCE_ID"
echo "declared sha256: $SHA"
HALF=$(( ${#CONTENT} / 2 ))
B64_1="$(printf '%s' "${CONTENT:0:$HALF}" | base64 | tr -d '\n')"
B64_2="$(printf '%s' "${CONTENT:$HALF}" | base64 | tr -d '\n')"
printf '{"evidence_id":"%s","offset":0,"data":"%s"}\n{"evidence_id":"%s","offset":%d,"data":"%s"}\n' \
  "$EVIDENCE_ID" "$B64_1" "$EVIDENCE_ID" "$HALF" "$B64_2" \
  | run grpcurl -plaintext -max-time 10 -d @ "$TARGET" "$SERVICE/UploadChunks"

step "5. VerifyHash with the right hash (unary, deadline 2 s): match"
run grpcurl -plaintext -max-time 2 -d "{\"evidence_id\":\"$EVIDENCE_ID\",\"declared_sha256\":\"$SHA\"}" \
  "$TARGET" "$SERVICE/VerifyHash"

step "6. Status codes"
echo "-- invalid id and hash -> InvalidArgument"
run grpcurl -plaintext -max-time 2 -d '{"evidence_id":"../etc/passwd","declared_sha256":"1234"}' "$TARGET" "$SERVICE/VerifyHash"
echo "-- unknown evidence -> NotFound"
run grpcurl -plaintext -max-time 2 -d "{\"evidence_id\":\"$(new_id)\",\"declared_sha256\":\"$SHA\"}" "$TARGET" "$SERVICE/VerifyHash"
echo "-- wrong hash -> DataLoss (the stored demo file is deleted, MISMATCH is recorded)"
run grpcurl -plaintext -max-time 2 -d "{\"evidence_id\":\"$EVIDENCE_ID\",\"declared_sha256\":\"$WRONG_SHA\"}" \
  "$TARGET" "$SERVICE/VerifyHash"

step "7. ListAuditTrail (server streaming): UPLOADED, VERIFIED, MISMATCH"
run grpcurl -plaintext -max-time 5 -d "{\"evidence_id\":\"$EVIDENCE_ID\"}" "$TARGET" "$SERVICE/ListAuditTrail"
