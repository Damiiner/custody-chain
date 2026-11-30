#!/usr/bin/env bash
# make-token.sh: sign an HS256 JWT for the SEALED api-gateway.
#
# Usage:  scripts/make-token.sh <investigator-id> [ttl-seconds]
# Output: ONLY the token on stdout (so it can be used as TOKEN=$(scripts/make-token.sh inv-001)).
#         Errors go to stderr with exit code 1.
#
# The secret is read from the JWT_SECRET environment variable first,
# otherwise from the git-ignored .env file at the repository root.
# The secret is used as the raw text bytes (no base64 decoding); the gateway must do the same.

set -euo pipefail

usage() {
  echo "Usage: $0 <investigator-id> [ttl-seconds]" >&2
  exit 1
}

[ $# -ge 1 ] && [ $# -le 2 ] || usage

SUB="$1"
TTL="${2:-3600}"

# Validate the inputs: the id goes inside a JSON string, so keep it to safe characters.
[[ "$SUB" =~ ^[A-Za-z0-9._-]{1,64}$ ]] || {
  echo "error: investigator id must match [A-Za-z0-9._-]{1,64}" >&2
  exit 1
}
[[ "$TTL" =~ ^[0-9]+$ ]] || {
  echo "error: ttl must be a number of seconds" >&2
  exit 1
}

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# Find the secret: environment variable first, otherwise the local .env file.
SECRET="${JWT_SECRET:-}"
if [ -z "$SECRET" ] && [ -f "$ROOT/.env" ]; then
  # tr -d '\r' removes the Windows line ending that PowerShell may have written.
  SECRET="$(grep -m1 '^JWT_SECRET=' "$ROOT/.env" | cut -d= -f2- | tr -d '\r' || true)"
fi

[ -n "$SECRET" ] || {
  echo "error: JWT_SECRET not found (set the variable or put it in .env)" >&2
  exit 1
}
[ "${#SECRET}" -ge 32 ] || {
  echo "error: JWT_SECRET must be at least 32 bytes" >&2
  exit 1
}
case "$SECRET" in
  change-me*)
    echo "error: JWT_SECRET is still the placeholder, generate a real one" >&2
    exit 1
    ;;
esac

# base64url = base64 with + and / replaced by - and _, and without the = padding.
b64url() {
  openssl base64 -A | tr '+/' '-_' | tr -d '='
}

NOW="$(date +%s)"
EXP=$((NOW + TTL))

HEADER='{"alg":"HS256","typ":"JWT"}'
PAYLOAD="$(printf '{"sub":"%s","iat":%s,"exp":%s}' "$SUB" "$NOW" "$EXP")"

H="$(printf '%s' "$HEADER" | b64url)"
P="$(printf '%s' "$PAYLOAD" | b64url)"

# Signature = HMAC-SHA256(secret, "<header>.<payload>"), base64url encoded.
SIG="$(printf '%s' "$H.$P" | openssl dgst -sha256 -hmac "$SECRET" -binary | b64url)"

printf '%s.%s.%s\n' "$H" "$P" "$SIG"