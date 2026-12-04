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

fixture() {  # fixture <file> <since-line-or-NONE> [rows...]
  local f="$1" since="$2"; shift 2
  {
    echo '# Alpha testers'
    echo
    echo '**Status** (Play Console): 15 listed, **6 have opted in**.'
    echo
    [[ "$since" == NONE ]] || echo "$since"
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

# 1. Blank since line: since is null in JSON and empty in the plain line.
fixture "$tmp/blank.md" '**Closed test at 12 since:**' \
  '| 2026-11-03 | T-001 | yes | Pixel 6 |' '| 2026-11-04 | T-002 | no | Moto G |'
out="$(TESTERS_DOC="$tmp/blank.md" "$script" --json)"
[[ "$out" == '{"testers":2,"opted_in":1,"since":null}' ]] || fail "blank json: $out"
out="$(TESTERS_DOC="$tmp/blank.md" "$script")"
[[ "$out" == 'testers=2 opted_in=1 since=' ]] || fail "blank plain: $out"

# 2. Set since line (trailing spaces tolerated): a date string in JSON.
fixture "$tmp/set.md" '**Closed test at 12 since:** 2026-12-20  ' \
  '| 2026-11-03 | T-001 | yes | Pixel 6 |'
out="$(TESTERS_DOC="$tmp/set.md" "$script" --json)"
[[ "$out" == '{"testers":1,"opted_in":1,"since":"2026-12-20"}' ]] || fail "set json: $out"
out="$(TESTERS_DOC="$tmp/set.md" "$script")"
[[ "$out" == 'testers=1 opted_in=1 since=2026-12-20' ]] || fail "set plain: $out"
if command -v jq >/dev/null; then
  TESTERS_DOC="$tmp/set.md" "$script" --json | jq -e '.since == "2026-12-20" and .opted_in == 1' >/dev/null \
    || fail "set json does not parse"
fi

# 3. Malformed since value: exit 2.
fixture "$tmp/bad.md" '**Closed test at 12 since:** soon'
if TESTERS_DOC="$tmp/bad.md" "$script" --json 2>/dev/null; then fail "malformed since accepted"; fi
rc=0; TESTERS_DOC="$tmp/bad.md" "$script" --json 2>/dev/null || rc=$?
[[ "$rc" == 2 ]] || fail "malformed since: exit $rc, want 2"

# 4. Missing since line: exit 2.
fixture "$tmp/none.md" NONE
rc=0; TESTERS_DOC="$tmp/none.md" "$script" --json 2>/dev/null || rc=$?
[[ "$rc" == 2 ]] || fail "missing since line: exit $rc, want 2"

# 5. A prose mention of the label before the field does not count; the field still parses.
fixture "$tmp/prose.md" '**Closed test at 12 since:** 2026-12-20'
sed -i '2a\
The line **Closed test at 12 since:** below is set by hand.' "$tmp/prose.md"
out="$(TESTERS_DOC="$tmp/prose.md" "$script" --json)"
[[ "$out" == '{"testers":0,"opted_in":0,"since":"2026-12-20"}' ]] || fail "prose mention: $out"

# 6. Two since lines: exit 2 (which one would be the record?).
fixture "$tmp/dup.md" '**Closed test at 12 since:** 2026-12-20'
printf '%s\n' '**Closed test at 12 since:**' >> "$tmp/dup.md"
rc=0; TESTERS_DOC="$tmp/dup.md" "$script" --json 2>/dev/null || rc=$?
[[ "$rc" == 2 ]] || fail "duplicate since line: exit $rc, want 2"

# 7. The real doc parses, and its since is blank or a date.
out="$("$script" --json)"
[[ "$out" =~ ^\{\"testers\":[0-9]+,\"opted_in\":[0-9]+,\"since\":(null|\"[0-9]{4}-[0-9]{2}-[0-9]{2}\")\}$ ]] \
  || fail "real doc ($realdoc): $out"

echo "ok: 7 cases"
