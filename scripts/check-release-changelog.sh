#!/usr/bin/env bash
# check-release-changelog.sh <version> [changelog]: exit 0 only when CHANGELOG.md has a dated, non-empty
# "## [<version>] -- YYYY-MM-DD" section. The Play upload (tools/play-upload release_notes) reads that section
# and fails the tag run without it (v1.17.2, 2026-12-09: RUNBOOK step 2 skipped). Used by scripts/release-tag.sh
# before it creates the tag, and by the tag workflow as its first step.
set -euo pipefail
v="${1:?usage: check-release-changelog.sh <version> [changelog]}"
f="${2:-$(cd "$(dirname "$0")/.." && pwd)/CHANGELOG.md}"
[[ "$v" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "release gate: version '$v' is not x.y.z" >&2; exit 2; }
[[ -f "$f" ]] || { echo "release gate: no $f" >&2; exit 1; }
body="$(awk -v h="## [$v]" 'index($0,h)==1 {on=1; if ($0 !~ /^## \[[^]]+\] -- [0-9]{4}-[0-9]{2}-[0-9]{2}/) bad=1; next} on && /^## \[/ {exit} on {print} END {if (bad) exit 3}' "$f")" || rc=$?
if [[ "${rc:-0}" == 3 ]]; then echo "release gate: the CHANGELOG heading for $v has no date (want: ## [$v] -- YYYY-MM-DD)" >&2; exit 1; fi
[[ -n "$(printf '%s' "$body" | tr -d '[:space:]')" ]] || { echo "release gate: CHANGELOG.md has no section (or an empty one) for $v: add it before tagging (RUNBOOK step 2)" >&2; exit 1; }
echo "release gate: CHANGELOG section for $v present"
