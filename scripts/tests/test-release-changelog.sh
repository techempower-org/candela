#!/usr/bin/env bash
# Tests scripts/check-release-changelog.sh and scripts/release-tag.sh: a tag with no CHANGELOG section is refused
# and nothing is tagged. Run from anywhere; exit 1 on the first failing case.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
tmp="$(mktemp -d)"; trap 'rm -rf "$tmp"' EXIT
fail() { echo "FAIL: $*" >&2; exit 1; }
mk() { # mk <dir> <changelog body file or NONE> <versionName>
  mkdir -p "$1/scripts" "$1/app"
  cp "$here/../check-release-changelog.sh" "$here/../release-tag.sh" "$1/scripts/"
  [[ "$2" == NONE ]] && printf '# Changelog\n\n## [Unreleased]\n\n## [1.0.0] -- 2026-01-01\n\nold.\n' > "$1/CHANGELOG.md" || cp "$2" "$1/CHANGELOG.md"
  printf 'android {\n  versionName = "%s"\n}\n' "$3" > "$1/app/build.gradle.kts"
  git -C "$1" init -q . && git -C "$1" add -A && git -C "$1" -c user.email=t@t -c user.name=t commit -qm init
}
# 1 no section: refused, no tag
mk "$tmp/a" NONE 1.0.1
if "$tmp/a/scripts/release-tag.sh" 1.0.1 2>/dev/null; then fail "tag with no CHANGELOG section was allowed"; fi
[[ -z "$(git -C "$tmp/a" tag)" ]] || fail "a tag was created despite the refusal"
# 2 empty section: refused
printf '# C\n\n## [1.0.1] -- 2026-12-09\n\n## [1.0.0] -- 2026-01-01\n\nold.\n' > "$tmp/empty.md"
mk "$tmp/b" "$tmp/empty.md" 1.0.1
if RELEASE_TAG_DRY=1 "$tmp/b/scripts/release-tag.sh" 1.0.1 2>/dev/null; then fail "an empty section was accepted"; fi
# 3 undated heading: refused
printf '# C\n\n## [1.0.1]\n\nstuff.\n' > "$tmp/nodate.md"
mk "$tmp/c" "$tmp/nodate.md" 1.0.1
if RELEASE_TAG_DRY=1 "$tmp/c/scripts/release-tag.sh" 1.0.1 2>/dev/null; then fail "an undated heading was accepted"; fi
# 4 section for another version only: refused (the 1.0.0 section must not satisfy 1.0.1)
mk "$tmp/d" NONE 1.0.1
if "$tmp/d/scripts/check-release-changelog.sh" 1.0.1 2>/dev/null; then fail "another version's section satisfied the gate"; fi
# 5 good section, matching versionName: dry run passes
printf '# C\n\n## [1.0.1] -- 2026-12-09\n\n### Fixed\n- a thing.\n\n## [1.0.0] -- 2026-01-01\n\nold.\n' > "$tmp/ok.md"
mk "$tmp/e" "$tmp/ok.md" 1.0.1
RELEASE_TAG_DRY=1 "$tmp/e/scripts/release-tag.sh" 1.0.1 >/dev/null || fail "a good release was refused"
# 6 versionName mismatch: refused
mk "$tmp/f" "$tmp/ok.md" 1.0.0
if RELEASE_TAG_DRY=1 "$tmp/f/scripts/release-tag.sh" 1.0.1 2>/dev/null; then fail "versionName mismatch was accepted"; fi
# 7 tag exists: refused
git -C "$tmp/e" tag v1.0.1
if RELEASE_TAG_DRY=1 "$tmp/e/scripts/release-tag.sh" 1.0.1 2>/dev/null; then fail "an existing tag was accepted"; fi
# 8 the real changelog has its latest released section
"$here/../check-release-changelog.sh" "$(sed -n 's/^ *versionName = "\(.*\)"/\1/p' "$here/../../app/build.gradle.kts" | head -1)" "$here/../../CHANGELOG.md" >/dev/null || fail "the real CHANGELOG lacks the current versionName section"
echo "PASS: release changelog gate (8 cases)"
