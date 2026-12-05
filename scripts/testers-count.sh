#!/usr/bin/env bash
# Prints the alpha-test numbers the daily pass and the plan's feed read from
# docs/alpha-testers.md:
#
#   testers=3 opted_in=2 console_listed=15 console_opted_in=6 console_read=2026-12-04 since=
#
# testers / opted_in count the tracker rows between <!-- testers:start --> and
# <!-- testers:end --> (header and separator rows skipped), so the field table
# and the post texts above the tracker can never inflate the number.
#
# The console_* values and since come from four fixed lines under Status,
# each a bold label at the start of a line followed by the value:
#   **Play Console listed:** 15          how many the Console testers list holds
#   **Play Console opted in:** 6         how many have opted in
#   **Play Console read on:** 2026-12-04 the day the Console was read
#   **Closed test at 12 since:**         blank until the twelfth tester opts in,
#                                        YYYY-MM-DD after, cleared under 12
# The plan needs the Console numbers (the tracker rows may stay empty).
# --json prints {"testers":3,"opted_in":2,"console_listed":15,"console_opted_in":6,
# "console_read":"2026-12-04","since":null} (since a string when set).
# Exit 2 if the markers are missing, a label line is missing or duplicated,
# a console number is not an integer, or a date is not YYYY-MM-DD.
# Test: scripts/tests/test-testers-count.sh.
set -euo pipefail

doc="$(cd "$(dirname "$0")/.." && pwd)/docs/alpha-testers.md"
[[ -n "${TESTERS_DOC:-}" ]] && doc="$TESTERS_DOC"

if ! grep -q '<!-- testers:start -->' "$doc" || ! grep -q '<!-- testers:end -->' "$doc"; then
  echo "testers-count: tracker markers missing in $doc" >&2
  exit 2
fi

# field <label> : prints the value after the one line that starts with
# "**<label>:**", trimmed; exit 2 if that line is missing or appears twice.
field() {
  local label="**$1:**" re="^\*\*$1:\*\*" n line value
  n="$(grep -c -- "$re" "$doc" || true)"
  if [[ "$n" -eq 0 ]]; then
    echo "testers-count: '$label' line missing in $doc" >&2
    exit 2
  elif [[ "$n" -gt 1 ]]; then
    echo "testers-count: '$label' appears $n times in $doc, want one" >&2
    exit 2
  fi
  line="$(grep -m1 -- "$re" "$doc")"
  value="${line:${#label}}"
  value="${value#"${value%%[![:space:]]*}"}"   # trim leading whitespace
  value="${value%"${value##*[![:space:]]}"}"   # trim trailing whitespace
  printf '%s' "$value"
}

console_listed="$(field 'Play Console listed')"
console_opted_in="$(field 'Play Console opted in')"
console_read="$(field 'Play Console read on')"
since="$(field 'Closed test at 12 since')"

for pair in "Play Console listed=$console_listed" "Play Console opted in=$console_opted_in"; do
  if [[ ! "${pair#*=}" =~ ^[0-9]+$ ]]; then
    echo "testers-count: '${pair%%=*}' must be a whole number, got '${pair#*=}' in $doc" >&2
    exit 2
  fi
done
if [[ ! "$console_read" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}$ ]]; then
  echo "testers-count: 'Play Console read on' must be YYYY-MM-DD, got '$console_read' in $doc" >&2
  exit 2
fi
if [[ -n "$since" && ! "$since" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}$ ]]; then
  echo "testers-count: 'Closed test at 12 since' must be blank or YYYY-MM-DD, got '$since' in $doc" >&2
  exit 2
fi

rows="$(awk '
  /<!-- testers:start -->/ { inside = 1; next }
  /<!-- testers:end -->/   { inside = 0 }
  inside && /^\|/ && !/^\|[ -]*\|/ && !/^\| *Date joined/ { print }
' "$doc")"

testers=0
opted=0
if [[ -n "$rows" ]]; then
  testers="$(printf '%s\n' "$rows" | grep -c .)"
  # Third column: Opted in (yes/no).
  opted="$(printf '%s\n' "$rows" | awk -F'|' 'tolower($4) ~ /^ *yes *$/' | grep -c . || true)"
fi

if [[ "${1:-}" == "--json" ]]; then
  if [[ -n "$since" ]]; then since_json="\"$since\""; else since_json=null; fi
  printf '{"testers":%d,"opted_in":%d,"console_listed":%d,"console_opted_in":%d,"console_read":"%s","since":%s}\n' \
    "$testers" "$opted" "$console_listed" "$console_opted_in" "$console_read" "$since_json"
else
  printf 'testers=%d opted_in=%d console_listed=%d console_opted_in=%d console_read=%s since=%s\n' \
    "$testers" "$opted" "$console_listed" "$console_opted_in" "$console_read" "$since"
fi
