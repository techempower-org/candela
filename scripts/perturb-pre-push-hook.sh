#!/usr/bin/env bash
# By hand, not under run.sh: one mutation per rule of .githooks/pre-push; each must turn scripts/test-pre-push-hook.sh red.
# Each mutant runs on a fresh copy (the hook and the suite) in a temp dir; the tree under test is never edited.
# A mutant whose text is not found is NOT APPLIED and tests nothing: it is reported as such, never as red.
set -uo pipefail
R="$(cd "$(dirname "$0")/.." && pwd)"
mkdir -p "${XDG_RUNTIME_DIR:-$HOME/.cache}" || { echo "FAIL: base dir"; exit 1; }
T=$(mktemp -d "${XDG_RUNTIME_DIR:-$HOME/.cache}/perturb-pre-push-hook.XXXXXX") || exit 1
trap 'rm -rf -- "$T"' EXIT
red=0; total=0; problems=0

run_copy() {   # $1 = dir holding the copy; prints the suite's rc
  bash "$1/scripts/test-pre-push-hook.sh" > "$1/out" 2>&1; echo $?
}
fresh() {
  rm -rf -- "$T/c"; mkdir -p "$T/c/scripts" "$T/c/.githooks"
  cp "$R/scripts/test-pre-push-hook.sh" "$T/c/scripts/" && cp "$R/.githooks/pre-push" "$T/c/.githooks/"
}

fresh
base=$(run_copy "$T/c")
if [ "$base" != 0 ]; then echo "BASELINE NOT GREEN (rc $base): no mutant result means anything"; tail -n 5 "$T/c/out"; exit 1; fi
echo "baseline green"

mut() {   # name, python-free literal swap: from, to
  local name=$1 from=$2 to=$3 f="$T/c/.githooks/pre-push"
  total=$((total + 1)); fresh
  if ! grep -qF -- "$from" "$f"; then echo "NOT APPLIED $name"; problems=$((problems + 1)); return; fi
  local body; body=$(<"$f"); printf '%s\n' "${body/"$from"/"$to"}" > "$f"; chmod +x "$f"
  local rc; rc=$(run_copy "$T/c")
  if [ "$rc" != 0 ]; then echo "RED $name ($(grep -c '^FAIL' "$T/c/out") FAIL lines)"; red=$((red + 1))
  else echo "SURVIVED $name"; problems=$((problems + 1)); fi
}

mut M1-missing-pass-allows   $'is not installed on this host; refusing the push" >&2\n  exit 1' $'is not installed on this host; refusing the push" >&2\n  exit 0'
mut M2-never-calls-pass      'exec "$P" "$@"'                  'exit 0'
mut M3-drops-args            'exec "$P" "$@"'                  'exec "$P"'
mut M4-pass-rc-ignored       'exec "$P" "$@"'                  '"$P" "$@"; exit 0'
mut M5-default-not-home      '$HOME/.claude/scripts/pd-prepush' '/usr/local/bin/pd-prepush'
mut M6-seam-ignored          '${PD_PREPUSH:-$HOME/.claude/scripts/pd-prepush}' '$HOME/.claude/scripts/pd-prepush'
mut M7-exists-not-exec       '[ ! -x "$P" ]'                   '[ ! -e "$P" ]'
mut M8-stdin-dropped         'exec "$P" "$@"'                  'exec "$P" "$@" </dev/null'
mut M9-empty-seam-falls-through 'if [ "${PD_PREPUSH+set}" = set ] && [ -z "$PD_PREPUSH" ]; then' 'if false; then'
mut M10-home-unset-not-refused  '[ -n "${HOME:-}" ] ||' 'true ||'
mut M12-home-empty-passes        '[ -n "${HOME:-}" ] ||' '[ -n "${HOME+x}" ] ||'
mut M11-delete-line-dropped     'exec "$P" "$@"'               'exec "$P" "$@" < <(sed "/^(delete)/d")'

echo "perturb-pre-push-hook: $red/$total RED, $problems not red"
[ "$problems" = 0 ] && [ "$red" = "$total" ]
