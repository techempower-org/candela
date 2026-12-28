#!/usr/bin/env bash
# The hook suite builds its scratch dir under ${XDG_RUNTIME_DIR:-$HOME/.cache}. Under a fresh HOME with no .cache and
# XDG_RUNTIME_DIR unset it must still run and pass: it makes that base first. The pass is read from the real home, never written.
set -uo pipefail
R="$(cd "$(dirname "$0")/.." && pwd)"
REAL_PP=${PD_PREPUSH_UNDER_TEST:-$HOME/.claude/scripts/pd-prepush}
BASE=${XDG_RUNTIME_DIR:-$HOME/.cache}
mkdir -p "$BASE" || { echo "FAIL: base dir"; exit 1; }
T=$(mktemp -d "$BASE/test-pre-push-hook-fresh-home.XXXXXX") || { echo "FAIL: mktemp"; exit 1; }
trap 'rm -rf -- "$T"' EXIT
mkdir -p "$T/fresh"
env -u XDG_RUNTIME_DIR -u PD_PREPUSH PD_PREPUSH_UNDER_TEST="$REAL_PP" HOME="$T/fresh" bash "$R/scripts/test-pre-push-hook.sh" > "$T/out" 2>&1; rc=$?
if [ "$rc" = 0 ] && grep -q ', 0 failed' "$T/out"; then
  echo "PASS: the hook suite runs under a fresh HOME with no .cache and XDG_RUNTIME_DIR unset"
  echo "test-pre-push-hook-fresh-home: 1 passed, 0 failed"; exit 0
fi
echo "FAIL: the hook suite under a fresh HOME (rc $rc): $(grep -E '^FAIL' "$T/out" | head -n 2 | tr '\n' '|')"
echo "test-pre-push-hook-fresh-home: 0 passed, 1 failed"; exit 1
