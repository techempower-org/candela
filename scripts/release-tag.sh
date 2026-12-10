#!/usr/bin/env bash
# release-tag.sh <version>: the one way to tag a release. Refuses (nothing tagged, nothing pushed) unless
# app/build.gradle.kts versionName equals <version> and CHANGELOG.md has its dated section. Run on main after the
# version-bump PR has merged and your checkout is at that commit. RELEASE_TAG_DRY=1 checks and stops.
set -euo pipefail
v="${1:?usage: release-tag.sh <version>}"
root="$(cd "$(dirname "$0")/.." && pwd)"
"$root/scripts/check-release-changelog.sh" "$v" "$root/CHANGELOG.md"
name="$(sed -n 's/^ *versionName = "\(.*\)"/\1/p' "$root/app/build.gradle.kts" | head -1)"
[[ "$name" == "$v" ]] || { echo "release gate: app/build.gradle.kts versionName is '$name', not $v" >&2; exit 1; }
git -C "$root" rev-parse -q --verify "refs/tags/v$v" >/dev/null && { echo "release gate: tag v$v already exists, and a published tag is never rewritten" >&2; exit 1; }
[[ "${RELEASE_TAG_DRY:-}" == 1 ]] && { echo "release gate: dry run ok for v$v"; exit 0; }
git -C "$root" tag -a "v$v" -m "v$v"
git -C "$root" push origin "v$v"
