#!/bin/sh
# Shows whether the setup works, from what the batteries actually do (GET /api/v2/setup).
set -eu
cd "$(dirname "$0")/.."
token=$(sed -n 's/^API_TOKEN=//p' .env 2>/dev/null | tail -n 1)
port=$(sed -n 's/^API_PORT=//p' .env 2>/dev/null | tail -n 1)
set --
[ -z "$token" ] || set -- -H "Authorization: Bearer $token"
json=$(curl -fsS "$@" "http://localhost:${port:-8080}/api/v2/setup") || {
    echo "The server doesn't answer on port ${port:-8080}; see: docker compose logs venus-local" >&2
    exit 1
}
# One finding per line: state, title, what to do.
printf '%s\n' "$json" | sed 's/^\[{//; s/}\]$//; s/},{/\n/g' | while IFS= read -r finding; do
    state=$(printf '%s' "$finding" | sed -n 's/.*"state":"\([a-z]*\)".*/\1/p')
    title=$(printf '%s' "$finding" | sed -n 's/.*"title":"\([^"]*\)".*/\1/p')
    detail=$(printf '%s' "$finding" | sed -n 's/.*"detail":"\([^"]*\)".*/\1/p')
    case "$state" in ok) mark="  ok  " ;; warn) mark=" warn " ;; fail) mark=" FAIL " ;; *) mark="  --  " ;; esac
    printf '[%s] %s\n         %s\n' "$mark" "$title" "$detail"
done
