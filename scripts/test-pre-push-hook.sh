#!/usr/bin/env bash
# .githooks/pre-push: the public push path calls the personal-data pass and refuses what it refuses.
# Every push here goes from a fixture clone (core.hooksPath pointed at this repo's .githooks) to a LOCAL bare remote,
# under a temp HOME; nothing reaches a real remote, a real config or the owner's contacts set.
# Part A (a stand-in pass): a pass that is missing or not executable refuses, the default path is under HOME, a pass that
#   exits non-zero refuses, a pass that exits 0 lets the push through and is handed git's arguments and ref lines.
# Part B (the installed pass, end to end, under a fixture contacts set and allow list): a clean push goes through
#   (negative control); a planted contact name, and a planted phone number, are each refused and the remote tip does not
#   move; a missing contacts set refuses.
set -uo pipefail
R="$(cd "$(dirname "$0")/.." && pwd)"; H="$R/.githooks/pre-push"
pass=0; fail=0
ok()  { echo "PASS: $*"; pass=$((pass + 1)); }
bad() { echo "FAIL: $*"; fail=$((fail + 1)); }
mkdir -p "${XDG_RUNTIME_DIR:-$HOME/.cache}" || { echo "FAIL: base dir"; exit 1; }
T=$(mktemp -d "${XDG_RUNTIME_DIR:-$HOME/.cache}/test-pre-push-hook.XXXXXX") || { echo "FAIL: mktemp"; exit 1; }
trap 'rm -rf -- "$T"' EXIT
# The installed pass is found BEFORE HOME moves to the fixture (override: PD_PREPUSH_UNDER_TEST); it is only read.
REAL_PP=${PD_PREPUSH_UNDER_TEST:-$HOME/.claude/scripts/pd-prepush}
export HOME="$T/home" XDG_CONFIG_HOME="$T/home/.config" GIT_CONFIG_GLOBAL="$T/home/.gitconfig" GIT_CONFIG_SYSTEM=/dev/null GIT_CONFIG_NOSYSTEM=1 GIT_TERMINAL_PROMPT=0
unset PD_PREPUSH PD_SCAN PD_SCAN_CONTACTS PD_SCAN_ALLOW PD_PREPUSH_MODE_FILE
# git exports the repo variables to a hook; a caller's GIT_DIR must never steer the fixture's git calls (git's own list, plus two more)
unset $(git rev-parse --local-env-vars) GIT_NAMESPACE GIT_CEILING_DIRECTORIES
mkdir -p "$HOME"
git config --global user.name "Fixture Author"
git config --global user.email "fixture@example.com"
git config --global init.defaultBranch main

[ -x "$H" ] && ok "the hook is executable" || bad "the hook is not executable"

mk() {
  rm -rf -- "$T/remote.git" "$T/w"
  git init -q --bare "$T/remote.git" && git init -q "$T/w" \
    && git -C "$T/w" config core.hooksPath "$R/.githooks" && git -C "$T/w" remote add origin "$T/remote.git"
}
put() { printf '%s\n' "$2" > "$T/w/$1" && git -C "$T/w" add -- "$1" && git -C "$T/w" commit -qm "add $1"; }
push() { git -C "$T/w" push -q origin HEAD:refs/heads/main > "$T/out" 2>&1; }
tip() { git -C "$T/remote.git" rev-parse -q --verify refs/heads/main || echo none; }

# --- Part A: a stand-in pass ---
cat > "$T/stub" <<'STUB'
#!/usr/bin/env bash
{ echo "args:$#:$1:$2"; cat; } > "$STUB_LOG"
exit "${STUB_RC:-0}"
STUB
chmod +x "$T/stub"
export STUB_LOG="$T/stub.log"

mk; put a.txt "hello"
PD_PREPUSH="$T/nonexistent" push; r=$?
{ [ "$r" != 0 ] && [ "$(tip)" = none ] && grep -q "not installed" "$T/out"; } \
  && ok "a missing pass refuses the push" || bad "a missing pass: rc $r, tip $(tip)"
push; r=$?
{ [ "$r" != 0 ] && [ "$(tip)" = none ] && grep -q "$T/home/.claude/scripts/pd-prepush" "$T/out"; } \
  && ok "unset PD_PREPUSH looks under HOME and refuses when it is not there" || bad "default path: rc $r, tip $(tip)"
cp "$T/stub" "$T/stub-nox"; chmod -x "$T/stub-nox"
PD_PREPUSH="$T/stub-nox" push; r=$?
# The hook's own refusal, not a later exec failure ("Permission denied", rc 126): both stop the push, so only the message
# tells the executable check from an existence check (perturb M7).
{ [ "$r" != 0 ] && [ "$(tip)" = none ] && grep -q "not installed" "$T/out" && ! grep -q "Permission denied" "$T/out"; } \
  && ok "a pass that is not executable is refused by the hook itself" || bad "non-executable pass: rc $r: $(tail -n 2 "$T/out" | tr '\n' '|')"
STUB_RC=1 PD_PREPUSH="$T/stub" push; r=$?
{ [ "$r" != 0 ] && [ "$(tip)" = none ]; } && ok "a pass that exits 1 refuses the push" || bad "pass rc 1: push rc $r, tip $(tip)"
rm -f "$STUB_LOG"
STUB_RC=0 PD_PREPUSH="$T/stub" push; r=$?
head=$(git -C "$T/w" rev-parse HEAD)
{ [ "$r" = 0 ] && [ "$(tip)" = "$head" ]; } && ok "a pass that exits 0 lets the push through" || bad "pass rc 0: push rc $r"
{ grep -qx "args:2:origin:$T/remote.git" "$STUB_LOG" && grep -q "^HEAD $head refs/heads/main 0\{40\}$" "$STUB_LOG"; } \
  && ok "the pass gets git's remote name, URL and ref line" || bad "the pass got: $(tr '\n' '|' < "$STUB_LOG" 2>/dev/null)"

# an empty PD_PREPUSH is a mistake, not "use the default": the hook refuses and says so (r2)
PD_PREPUSH="" push; r=$?
{ [ "$r" != 0 ] && grep -q "PD_PREPUSH is set but empty" "$T/out"; } \
  && ok "an empty PD_PREPUSH refuses and says it is empty" || bad "empty PD_PREPUSH: rc $r: $(tail -n 2 "$T/out" | tr '\n' '|')"
# HOME unset: the default path cannot be built, the hook refuses in its own words
HOME_SAVE=$HOME; unset HOME
git -C "$T/w" push -q origin HEAD:refs/heads/main > "$T/out" 2>&1; r=$?
export HOME=$HOME_SAVE
{ [ "$r" != 0 ] && grep -q "HOME is not set or empty" "$T/out"; } \
  && ok "HOME unset refuses and says so" || bad "HOME unset: rc $r: $(tail -n 2 "$T/out" | tr '\n' '|')"
# HOME set but EMPTY refuses too (r3: a check that only tests for "unset" lets it through to a path under /)
HOME= git -C "$T/w" push -q origin HEAD:refs/heads/main > "$T/out" 2>&1; r=$?
{ [ "$r" != 0 ] && grep -q "HOME is not set or empty" "$T/out"; } \
  && ok "HOME set but empty refuses and says so" || bad "HOME empty: rc $r: $(tail -n 2 "$T/out" | tr '\n' '|')"
# stdin on a DELETE line reaches the pass byte for byte (the new-branch line alone does not pin that)
PD_PREPUSH="$T/stub" git -C "$T/w" push -q origin HEAD:refs/heads/side > /dev/null 2>&1 || true
side=$(git -C "$T/remote.git" rev-parse -q --verify refs/heads/side || echo none)
rm -f "$STUB_LOG"
STUB_RC=0 PD_PREPUSH="$T/stub" git -C "$T/w" push -q origin :refs/heads/side > "$T/out" 2>&1; r=$?
{ [ "$r" = 0 ] && grep -qx "(delete) 0\{40\} refs/heads/side $side" "$STUB_LOG"; } \
  && ok "a delete line reaches the pass exactly: (delete), the zero id, the ref, the old id" || bad "delete line: rc $r, the pass got: $(tr '\n' '|' < "$STUB_LOG" 2>/dev/null)"

# --- Part B: the installed pass, end to end ---
if [ ! -x "$REAL_PP" ] || [ ! -x "$(dirname "$REAL_PP")/pd-scan" ]; then
  bad "the installed pass is missing ($REAL_PP and pd-scan beside it): part B cannot run"
else
  SCAN="$(dirname "$REAL_PP")/pd-scan"
  mkdir -p "$T/fx"
  # A made-up contact: the fixture contacts set holds only its hash.
  printf '%s\n' "Zebulon Quartzfield" | "$SCAN" --hash-names > "$T/fx/contacts.sha256"
  printf '@example.com\tfixture author\n' > "$T/fx/allow.txt"
  # Block mode, named outright: a pass that reads a per-host mode file only refuses where that file says "block".
  printf 'block\n' > "$T/fx/mode"
  export PD_PREPUSH="$REAL_PP" PD_SCAN_CONTACTS="$T/fx/contacts.sha256" PD_SCAN_ALLOW="$T/fx/allow.txt" PD_PREPUSH_MODE_FILE="$T/fx/mode"

  mk; put notes.txt "release notes: nothing personal here"
  push; r=$?
  { [ "$r" = 0 ] && [ "$(tip)" = "$(git -C "$T/w" rev-parse HEAD)" ]; } \
    && ok "negative control: a clean push goes through" || bad "clean push refused (rc $r): $(tail -n 3 "$T/out" | tr '\n' '|')"
  before=$(tip)

  put people.txt "met Zebulon Quartzfield about the release"
  push; r=$?
  { [ "$r" != 0 ] && [ "$(tip)" = "$before" ] && grep -q "contact-name" "$T/out"; } \
    && ok "a planted contact name is refused and the remote does not move" || bad "planted name: rc $r, tip moved? $(tip)"
  git -C "$T/w" reset -q --hard HEAD~1

  # The number is built at run time so this file holds no phone-shaped text of its own.
  put call.txt "call back on 415-$((800 + 67))-$((5000 + 309))"
  push; r=$?
  { [ "$r" != 0 ] && [ "$(tip)" = "$before" ] && grep -q "phone" "$T/out"; } \
    && ok "a planted phone number is refused" || bad "planted phone: rc $r"
  git -C "$T/w" reset -q --hard HEAD~1

  put more.txt "another clean line"
  PD_SCAN_CONTACTS="$T/fx/missing.sha256" push; r=$?
  { [ "$r" != 0 ] && [ "$(tip)" = "$before" ]; } \
    && ok "a missing contacts set refuses (no contacts, no push)" || bad "missing contacts set: rc $r"
fi

echo "test-pre-push-hook: $pass passed, $fail failed"
[ "$fail" = 0 ]
