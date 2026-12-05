#!/usr/bin/env bash
# Tests scripts/testers-count.sh against small fixture docs (TESTERS_DOC) and
# against the real docs/alpha-testers.md. Run from anywhere; exit 1 on the
# first failing case. CI: .github/workflows/testers-count-test.yml.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
script="$here/../testers-count.sh"
realdoc="$here/../../docs/alpha-testers.md"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

fail() { echo "FAIL: $*" >&2; exit 1; }

# fixture <file> <header-lines-file-or-NONE> [rows...]: the header lines sit
# under Status, where the four fixed label lines live in the real doc.
fixture() {
  local f="$1" header="$2"; shift 2
  {
    echo '# Alpha testers'
    echo
    echo '**Status** (Play Console): 15 listed, **6 have opted in**.'
    echo
    [[ "$header" == NONE ]] || cat "$header"
    echo
    echo '| Field | Value |'
    echo '|---|---|'
    echo '| decoy | yes |'
    echo
    echo '<!-- testers:start -->'
    echo '| Date joined | Tester | Opted in | Device |'
    echo '|---|---|---|---|'
    for r in "$@"; do echo "$r"; done
    echo '<!-- testers:end -->'
  } > "$f"
}
# expect_exit2 <doc> <what>
expect_exit2() {
  local rc=0
  TESTERS_DOC="$1" "$script" --json 2>/dev/null || rc=$?
  [[ "$rc" == 2 ]] || fail "$2: exit $rc, want 2"
}

printf '%s\n' '**Play Console listed:** 15' '**Play Console opted in:** 6' \
  '**Play Console read on:** 2026-12-04' '**Closed test at 12 since:**' > "$tmp/h-blank"
printf '%s\n' '**Play Console listed:** 15' '**Play Console opted in:** 12 ' \
  '**Play Console read on:** 2026-12-20' '**Closed test at 12 since:** 2026-12-20  ' > "$tmp/h-set"

# 1. Blank since line: since is null in JSON and empty in the plain line; console numbers pass through.
fixture "$tmp/blank.md" "$tmp/h-blank" \
  '| 2026-11-03 | T-001 | yes | Pixel 6 |' '| 2026-11-04 | T-002 | no | Moto G |'
out="$(TESTERS_DOC="$tmp/blank.md" "$script" --json)"
[[ "$out" == '{"testers":2,"opted_in":1,"console_listed":15,"console_opted_in":6,"console_read":"2026-12-04","since":null}' ]] \
  || fail "blank json: $out"
out="$(TESTERS_DOC="$tmp/blank.md" "$script")"
[[ "$out" == 'testers=2 opted_in=1 console_listed=15 console_opted_in=6 console_read=2026-12-04 since=' ]] \
  || fail "blank plain: $out"

# 2. Set since line (trailing spaces tolerated on every field): a date string in JSON.
fixture "$tmp/set.md" "$tmp/h-set" '| 2026-11-03 | T-001 | yes | Pixel 6 |'
out="$(TESTERS_DOC="$tmp/set.md" "$script" --json)"
[[ "$out" == '{"testers":1,"opted_in":1,"console_listed":15,"console_opted_in":12,"console_read":"2026-12-20","since":"2026-12-20"}' ]] \
  || fail "set json: $out"
out="$(TESTERS_DOC="$tmp/set.md" "$script")"
[[ "$out" == 'testers=1 opted_in=1 console_listed=15 console_opted_in=12 console_read=2026-12-20 since=2026-12-20' ]] \
  || fail "set plain: $out"
if command -v jq >/dev/null; then
  TESTERS_DOC="$tmp/set.md" "$script" --json \
    | jq -e '.since == "2026-12-20" and .console_opted_in == 12 and .console_listed == 15 and .console_read == "2026-12-20"' >/dev/null \
    || fail "set json does not parse"
fi

# 3. Malformed since value: exit 2.
sed 's/^\*\*Closed test at 12 since:\*\*$/**Closed test at 12 since:** soon/' "$tmp/h-blank" > "$tmp/h-bad-since"
fixture "$tmp/bad.md" "$tmp/h-bad-since"
expect_exit2 "$tmp/bad.md" "malformed since"

# 4. Missing since line: exit 2.
grep -v 'Closed test' "$tmp/h-blank" > "$tmp/h-no-since"
fixture "$tmp/none.md" "$tmp/h-no-since"
expect_exit2 "$tmp/none.md" "missing since line"

# 5. A prose mention of a label before the field does not count; the field still parses.
fixture "$tmp/prose.md" "$tmp/h-set"
sed -i '2a\
The line **Closed test at 12 since:** below is set by hand, like **Play Console opted in:** above it.' "$tmp/prose.md"
out="$(TESTERS_DOC="$tmp/prose.md" "$script" --json)"
[[ "$out" == '{"testers":0,"opted_in":0,"console_listed":15,"console_opted_in":12,"console_read":"2026-12-20","since":"2026-12-20"}' ]] \
  || fail "prose mention: $out"

# 6. Two since lines: exit 2 (which one would be the record?).
fixture "$tmp/dup.md" "$tmp/h-set"
printf '%s\n' '**Closed test at 12 since:**' >> "$tmp/dup.md"
expect_exit2 "$tmp/dup.md" "duplicate since line"

# 7. Console opted-in not a whole number: exit 2.
sed 's/^\*\*Play Console opted in:\*\* 6$/**Play Console opted in:** six/' "$tmp/h-blank" > "$tmp/h-bad-num"
fixture "$tmp/badnum.md" "$tmp/h-bad-num"
expect_exit2 "$tmp/badnum.md" "console opted in not a number"

# 8. Console read-on not a date: exit 2.
sed 's/^\*\*Play Console read on:\*\* 2026-12-04$/**Play Console read on:** yesterday/' "$tmp/h-blank" > "$tmp/h-bad-date"
fixture "$tmp/baddate.md" "$tmp/h-bad-date"
expect_exit2 "$tmp/baddate.md" "console read on not a date"

# 9. A Console line missing: exit 2.
grep -v 'Play Console listed' "$tmp/h-blank" > "$tmp/h-no-listed"
fixture "$tmp/nolisted.md" "$tmp/h-no-listed"
expect_exit2 "$tmp/nolisted.md" "missing console listed line"

# 10. The real doc parses: console numbers are integers, dates are dates, since is blank or a date.
out="$("$script" --json)"
[[ "$out" =~ ^\{\"testers\":[0-9]+,\"opted_in\":[0-9]+,\"console_listed\":[0-9]+,\"console_opted_in\":[0-9]+,\"console_read\":\"[0-9]{4}-[0-9]{2}-[0-9]{2}\",\"since\":(null|\"[0-9]{4}-[0-9]{2}-[0-9]{2}\")\}$ ]] \
  || fail "real doc ($realdoc): $out"

echo "ok: 10 cases"
