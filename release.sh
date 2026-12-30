#!/usr/bin/env bash
# FILE: release.sh — bump the manifest version, build, tag, push and publish a GitHub release
# Usage: ./release.sh v1.1 [-m "release notes"]
#   v1.1 or 1.1: release tag (Android versionName becomes 1.1; versionCode increments)
#   -m TEXT: custom release notes (default: GitHub auto-generated notes)
set -euo pipefail

APP="$(cd "$(dirname "$0")" && pwd)"
cd "$APP"

usage() {
  sed -n '2,5p' "$0" | sed 's/^# \{0,1\}//' >&2
  exit 1
}

TAG=""
NOTES=""
while [ $# -gt 0 ]; do
  case "$1" in
    -m|--notes)
      [ $# -ge 2 ] || usage
      NOTES="$2"; shift 2 ;;
    -h|--help) usage ;;
    -*) echo "release.sh: unknown option $1" >&2; usage ;;
    *)
      [ -z "$TAG" ] || usage
      TAG="$1"; shift ;;
  esac
done
[ -n "$TAG" ] || usage
case "$TAG" in v*) ;; *) TAG="v$TAG" ;; esac
VER="${TAG#v}"
[[ "$VER" =~ ^[0-9]+\.[0-9]+(\.[0-9]+)?$ ]] \
  || { echo "release.sh: bad version '$TAG' (want e.g. v1.1 or v1.1.2)" >&2; exit 1; }

branch="$(git rev-parse --abbrev-ref HEAD)"
[ "$branch" = "main" ] || { echo "release.sh: must be on main (currently $branch)" >&2; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "release.sh: working tree is not clean" >&2; exit 1; }
git rev-parse -q --verify "refs/tags/$TAG" >/dev/null \
  && { echo "release.sh: tag $TAG already exists" >&2; exit 1; }
gh auth status >/dev/null 2>&1 \
  || { echo "release.sh: gh is not authenticated (run: gh auth login)" >&2; exit 1; }
gh release view "$TAG" >/dev/null 2>&1 \
  && { echo "release.sh: GitHub release $TAG already exists" >&2; exit 1; }
git fetch origin main --quiet
git merge-base --is-ancestor origin/main HEAD \
  || { echo "release.sh: main is behind origin/main; pull first" >&2; exit 1; }

# Bump AndroidManifest versionName/versionCode.
python3 - "$APP/AndroidManifest.xml" "$VER" <<'PY'
import re, sys
path, ver = sys.argv[1], sys.argv[2]
s = open(path).read()
if re.search(r'android:versionName="' + re.escape(ver) + r'"', s):
    print(f"manifest already at versionName {ver}")
    sys.exit(0)
m = re.search(r'android:versionCode="(\d+)"', s)
code = (int(m.group(1)) if m else 0) + 1
if m:
    s = re.sub(r'android:versionCode="\d+"', f'android:versionCode="{code}"', s, count=1)
else:
    s = s.replace('package="com.adil.pod"',
                  f'package="com.adil.pod"\n    android:versionCode="{code}"', 1)
if 'android:versionName="' in s:
    s = re.sub(r'android:versionName="[^"]*"', f'android:versionName="{ver}"', s, count=1)
else:
    s = s.replace(f'android:versionCode="{code}"',
                  f'android:versionCode="{code}"\n    android:versionName="{ver}"', 1)
open(path, "w").write(s)
print(f"manifest -> versionName {ver}, versionCode {code}")
PY

./build.sh
APK="$APP/build/pod.apk"
[ -f "$APK" ] || { echo "release.sh: build produced no APK" >&2; exit 1; }

if ! git diff --quiet -- AndroidManifest.xml; then
  git add AndroidManifest.xml
  git commit -q -m "chore: release $TAG"
fi
git tag -a "$TAG" -m "Release $TAG"
git push origin main
git push origin "$TAG"

if [ -n "$NOTES" ]; then
  gh release create "$TAG" "$APK" --title "$TAG" --notes "$NOTES"
else
  gh release create "$TAG" "$APK" --title "$TAG" --generate-notes
fi
echo "released $TAG: $(gh release view "$TAG" --json url -q .url)"
