#!/usr/bin/env bash
# Prints how many alpha testers the tracker in docs/alpha-testers.md lists, how
# many have opted in, and the day the closed test reached 12 opted-in testers,
# for the daily pass and the plan's feed:
#
#   testers=3 opted_in=2 since=
#
# Only the rows between the <!-- testers:start --> and <!-- testers:end -->
# markers count (the header and separator rows are skipped), so the field
# table and the post texts above the tracker can never inflate the number.
#
# `since` comes from the doc line that starts with "**Closed test at 12
# since:**": blank until the twelfth tester opts in, a YYYY-MM-DD date after,
# cleared again if the count drops under 12 (the 14 days must be unbroken).
# --json prints {"testers":3,"opted_in":2,"since":null} (a string when set).
# Exit 2 if the markers or the since line are missing, or the date is not
# YYYY-MM-DD. Test: scripts/tests/test-testers-count.sh.
set -euo pipefail

doc="$(cd "$(dirname "$0")/.." && pwd)/docs/alpha-testers.md"
[[ -n "${TESTERS_DOC:-}" ]] && doc="$TESTERS_DOC"

if ! grep -q '<!-- testers:start -->' "$doc" || ! grep -q '<!-- testers:end -->' "$doc"; then
  echo "testers-count: tracker markers missing in $doc" >&2
  exit 2
fi

since_label='**Closed test at 12 since:**'
since_re='^\*\*Closed test at 12 since:\*\*'   # the label at the start of a line; prose mentions elsewhere do not count
since_n="$(grep -c -- "$since_re" "$doc" || true)"
if [[ "$since_n" -eq 0 ]]; then
  echo "testers-count: '$since_label' line missing in $doc" >&2
  exit 2
elif [[ "$since_n" -gt 1 ]]; then
  echo "testers-count: '$since_label' appears $since_n times in $doc, want one" >&2
  exit 2
fi
since_line="$(grep -m1 -- "$since_re" "$doc")"
since="${since_line:${#since_label}}"
since="${since#"${since%%[![:space:]]*}"}"   # trim leading whitespace
since="${since%"${since##*[![:space:]]}"}"   # trim trailing whitespace
if [[ -n "$since" && ! "$since" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}$ ]]; then
  echo "testers-count: since must be blank or YYYY-MM-DD, got '$since' in $doc" >&2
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
  printf '{"testers":%d,"opted_in":%d,"since":%s}\n' "$testers" "$opted" "$since_json"
else
  printf 'testers=%d opted_in=%d since=%s\n' "$testers" "$opted" "$since"
fi
