#!/usr/bin/env bash
# tamper-demo.sh: shows that the ledger detects a tampered entry.
#
# 1. makes sure the ledger has a few entries (runs demo.sh if it does not)
# 2. verifies the chain: valid
# 3. edits the payload of one entry directly in the ledger database (the attack)
# 4. verifies again: the chain is broken, at exactly the edited entry
# 5. restores the payload so the demo can be run again
#
# Usage:  ./scripts/tamper-demo.sh        (stack running: docker compose up --build)
# Options (environment variables): GATEWAY_URL, LEDGER_DB_SERVICE, LEDGER_DB_USER, LEDGER_DB_NAME, KEEP_TAMPERED=1
# Run it in Git Bash or Linux.

set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."

GATEWAY="${GATEWAY_URL:-http://localhost:8080}"
DB_SERVICE="${LEDGER_DB_SERVICE:-ledger-db}"
DB_USER="${LEDGER_DB_USER:-sealed}"
DB_NAME="${LEDGER_DB_NAME:-ledgerdb}"
MARK=' TAMPERED'

step() { printf '\n== %s\n' "$*"; }
die() { echo "error: $*" >&2; exit 1; }

command -v curl >/dev/null || die "curl is required"
command -v docker >/dev/null || die "docker is required"

TOKEN="$(./scripts/make-token.sh inv-001)"

api() { curl -sS "$GATEWAY$1" -H "Authorization: Bearer $TOKEN"; }

sql() {
  docker compose exec -T "$DB_SERVICE" psql -U "$DB_USER" -d "$DB_NAME" -v ON_ERROR_STOP=1 -tA -c "$1"
}

json_bool() { printf '%s' "$1" | grep -oE "\"$2\"[[:space:]]*:[[:space:]]*(true|false)" | head -1 | grep -oE '(true|false)$' || true; }
json_num() { printf '%s' "$1" | grep -oE "\"$2\"[[:space:]]*:[[:space:]]*[0-9]+" | head -1 | grep -oE '[0-9]+$' || true; }

TAMPERED_INDEX=""
restore() {
  if [ -n "$TAMPERED_INDEX" ] && [ "${KEEP_TAMPERED:-0}" != "1" ]; then
    echo
    echo "restoring entry $TAMPERED_INDEX ..."
    sql "UPDATE ledger_entries SET payload = regexp_replace(payload, ' TAMPERED\$', '') WHERE entry_index = $TAMPERED_INDEX;" >/dev/null \
      && echo "entry $TAMPERED_INDEX restored" \
      || echo "could not restore entry $TAMPERED_INDEX: run  UPDATE ledger_entries SET payload = regexp_replace(payload, ' TAMPERED\$', '') WHERE entry_index = $TAMPERED_INDEX;"
    TAMPERED_INDEX=""
  fi
}
trap restore EXIT

step "1. Ledger entries (need at least 3 to show a clear break)"
VERIFY="$(api /api/v1/ledger/verify)" || die "gateway is not reachable at $GATEWAY"
COUNT="$(json_num "$VERIFY" entries)"
echo "entries in the ledger: ${COUNT:-unknown}"
if [ -z "$COUNT" ] || [ "$COUNT" -lt 3 ]; then
  echo "not enough entries, running demo.sh first"
  ./scripts/demo.sh >/dev/null || die "demo.sh failed, run it on its own to see why"
fi

step "2. Verify the untouched chain"
VERIFY="$(api /api/v1/ledger/verify)"
echo "$VERIFY"
[ "$(json_bool "$VERIFY" valid)" = "true" ] || die "the chain is already broken before the attack. Reset the stack: docker compose down -v, then run demo.sh"

step "3. The attack: edit one entry directly in the database"
ENTRIES="$(api /api/v1/ledger/entries)"
# every entry index, in order; the attack targets the second one (never the last)
INDEXES="$(printf '%s' "$ENTRIES" | grep -oE '"index"[[:space:]]*:[[:space:]]*[0-9]+' | grep -oE '[0-9]+$')"
TARGET="$(printf '%s\n' "$INDEXES" | sed -n '2p')"
[[ "$TARGET" =~ ^[0-9]+$ ]] || die "could not read an entry index from the ledger"
echo "target: entry $TARGET"
echo "before: $(sql "SELECT left(payload, 80) FROM ledger_entries WHERE entry_index = $TARGET;")"
TAMPERED_INDEX="$TARGET"
sql "UPDATE ledger_entries SET payload = payload || '$MARK' WHERE entry_index = $TARGET;" >/dev/null
echo "after:  $(sql "SELECT right(payload, 40) FROM ledger_entries WHERE entry_index = $TARGET;")"

step "4. Verify again: the ledger must notice"
VERIFY="$(api /api/v1/ledger/verify)"
echo "$VERIFY"
VALID="$(json_bool "$VERIFY" valid)"
BROKEN="$(json_num "$VERIFY" firstBrokenIndex)"
[ "$VALID" = "false" ] || die "the tampering was NOT detected (valid=${VALID:-unknown})"
[ "$BROKEN" = "$TARGET" ] || die "the chain broke at entry '${BROKEN:-unknown}', expected exactly $TARGET"

printf '\nTAMPER DEMO OK: the edit of entry %s was detected, the chain is broken at exactly that entry.\n' "$TARGET"
