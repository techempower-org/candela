#!/usr/bin/env bash
# Two isolation checks on the hook suite and its mutant runner (review of the hook PRs):
#  (A) the mutant runner makes its scratch base dir, so under a fresh HOME with XDG_RUNTIME_DIR unset it still reaches its baseline;
#  (B) the suite never writes the file GIT_CONFIG_GLOBAL points at: a caller that exports it keeps its own git config.
# The installed pass is only read from the real home.
set -uo pipefail
# this script's own git calls must not follow an inherited GIT_DIR either (git's own list, plus two more)
unset $(git rev-parse --local-env-vars) GIT_NAMESPACE GIT_CEILING_DIRECTORIES
R="$(cd "$(dirname "$0")/.." && pwd)"
REAL_PP=${PD_PREPUSH_UNDER_TEST:-$HOME/.claude/scripts/pd-prepush}
BASE=${XDG_RUNTIME_DIR:-$HOME/.cache}
mkdir -p "$BASE" || { echo "FAIL: base dir"; exit 1; }
T=$(mktemp -d "$BASE/test-pre-push-hook-isolation.XXXXXX") || { echo "FAIL: mktemp"; exit 1; }
trap 'rm -rf -- "$T"' EXIT
pass=0; fail=0
ok()  { echo "PASS: $*"; pass=$((pass + 1)); }
bad() { echo "FAIL: $*"; fail=$((fail + 1)); }
# (B) a caller's GIT_CONFIG_GLOBAL file keeps its bytes
mkdir -p "$T/home-b"
printf '[user]\n\tname = Real Owner\n\temail = owner@example.invalid\n[init]\n\tdefaultBranch = trunk\n' > "$T/gitconfig"
cp "$T/gitconfig" "$T/gitconfig.orig"
env -u XDG_RUNTIME_DIR -u PD_PREPUSH PD_PREPUSH_UNDER_TEST="$REAL_PP" GIT_CONFIG_GLOBAL="$T/gitconfig" HOME="$T/home-b" bash "$R/scripts/test-pre-push-hook.sh" > "$T/out-b" 2>&1; rc=$?
if [ "$rc" = 0 ] && cmp -s "$T/gitconfig" "$T/gitconfig.orig"; then ok "the suite leaves the GIT_CONFIG_GLOBAL file as it was"
else bad "the suite changed the GIT_CONFIG_GLOBAL file or failed (rc $rc): $(diff "$T/gitconfig.orig" "$T/gitconfig" 2>&1 | head -n 3 | tr '\n' '|')"; fi
# (A) the runner reaches its baseline under a fresh HOME with no .cache
mkdir -p "$T/home-a"
setsid env -u XDG_RUNTIME_DIR -u PD_PREPUSH PD_PREPUSH_UNDER_TEST="$REAL_PP" HOME="$T/home-a" bash "$R/scripts/perturb-pre-push-hook.sh" > "$T/out-a" 2>&1 < /dev/null &
pid=$!
for _ in $(seq 1 150); do grep -q '^baseline' "$T/out-a" && break; kill -0 "$pid" 2>/dev/null || break; sleep 1; done
kill -TERM -- "-$pid" 2>/dev/null; wait "$pid" 2>/dev/null
if grep -q '^baseline green' "$T/out-a"; then ok "the mutant runner reaches a green baseline under a fresh HOME"
else bad "the mutant runner under a fresh HOME: $(head -n 2 "$T/out-a" | tr '\n' '|')"; fi
# (C) inherited GIT_DIR / GIT_WORK_TREE / GIT_INDEX_FILE (git exports them to a hook) never reach the fixture's git calls: each
# run gets a fresh canary repo and a fresh HOME, and the canary must keep its HEAD, refs, config, index, tree and status
canary_run() {
  local label=$1; shift
  rm -rf -- "$T/canary" "$T/home-c"; mkdir -p "$T/home-c" "$T/canary"
  git -C "$T/canary" init -q -b main
  git -C "$T/canary" config user.name Canary
  git -C "$T/canary" config user.email canary@example.invalid
  echo one > "$T/canary/f"
  git -C "$T/canary" add f
  git -C "$T/canary" commit -q -m canary
  snap() { { cat "$T/canary/.git/HEAD" "$T/canary/.git/config"; git --git-dir="$T/canary/.git" for-each-ref; git --git-dir="$T/canary/.git" rev-list --all --count; git -C "$T/canary" ls-files -s; cat "$T/canary/f"; git -C "$T/canary" status --porcelain; } 2>&1; }
  snap > "$T/canary.before"
  env -u XDG_RUNTIME_DIR -u PD_PREPUSH PD_PREPUSH_UNDER_TEST="$REAL_PP" HOME="$T/home-c" "$@" bash "$R/scripts/test-pre-push-hook.sh" > "$T/out-c" 2>&1; rc=$?
  snap > "$T/canary.after"
  if cmp -s "$T/canary.before" "$T/canary.after"; then
    if [ "$rc" = 0 ]; then ok "the suite leaves the canary untouched ($label)"; else bad "the suite failed (rc $rc) with the canary untouched ($label)"; fi
  else bad "canary CHANGED ($label, rc $rc): $(diff "$T/canary.before" "$T/canary.after" 2>&1 | head -n 4 | tr '\n' '|')"; fi
}
canary_run "GIT_DIR, GIT_WORK_TREE and GIT_INDEX_FILE" GIT_DIR="$T/canary/.git" GIT_WORK_TREE="$T/canary" GIT_INDEX_FILE="$T/canary/.git/index"
canary_run "GIT_DIR alone" GIT_DIR="$T/canary/.git"
canary_run "GIT_INDEX_FILE alone" GIT_INDEX_FILE="$T/canary/.git/index"
# (D) this script's own git calls (the canary setup above) ignore an inherited GIT_DIR too: run it once more with GIT_DIR at a decoy
if [ -z "${PD_ISO_INNER:-}" ]; then
  mkdir -p "$T/decoy"
  git -C "$T/decoy" init -q -b main
  git -C "$T/decoy" config user.name Decoy
  git -C "$T/decoy" config user.email decoy@example.invalid
  echo d > "$T/decoy/f"; git -C "$T/decoy" add f; git -C "$T/decoy" commit -q -m decoy
  dsnap() { { cat "$T/decoy/.git/HEAD" "$T/decoy/.git/config"; git --git-dir="$T/decoy/.git" for-each-ref; git --git-dir="$T/decoy/.git" rev-list --all --count; git -C "$T/decoy" ls-files -s; git -C "$T/decoy" status --porcelain; } 2>&1; }
  dsnap > "$T/decoy.before"
  env PD_ISO_INNER=1 GIT_DIR="$T/decoy/.git" GIT_WORK_TREE="$T/decoy" HOME="$T/home-b" PD_PREPUSH_UNDER_TEST="$REAL_PP" bash "$0" > "$T/out-d" 2>&1; rc=$?
  dsnap > "$T/decoy.after"
  if cmp -s "$T/decoy.before" "$T/decoy.after" && [ "$rc" = 0 ]; then ok "this script leaves a repo named by GIT_DIR untouched"
  else bad "decoy CHANGED or the inner run failed (rc $rc): $(diff "$T/decoy.before" "$T/decoy.after" 2>&1 | head -n 4 | tr '\n' '|')"; fi
fi
echo "test-pre-push-hook-isolation: $pass passed, $fail failed"
[ "$fail" = 0 ]
