#!/usr/bin/env bash
# Builds, signs and publishes a release: ./release.sh 0.0.2 "What changed"
# The app shows the notes when it offers the update. Without any, they list the commits since the last release.
# Reads KEYSTORE_FILE and KEYSTORE_PASSWORD, or ~/.config/stratos/{release.jks,password}.
set -euo pipefail
cd "$(dirname "$0")"
version=${1:?Usage: ./release.sh VERSION [NOTES]}
[[ -z $(git status --porcelain) ]] || { echo "Commit or stash your changes first." >&2; exit 1; }
commit=$(git rev-parse HEAD)
repo=$(sed -n 's/^REPO=//p' android/backend.properties)
notes=${2:-}
if [[ -z $notes ]]; then
  last=$(gh release view --repo "$repo" --json targetCommitish -q .targetCommitish)
  notes=$(git log --format='- %s' "$last..HEAD")
fi

export VERSION_NAME=$version VERSION_CODE=$(git rev-list --count HEAD)
export KEYSTORE_FILE=${KEYSTORE_FILE:-$HOME/.config/stratos/release.jks}
export KEYSTORE_PASSWORD=${KEYSTORE_PASSWORD:-$(<"$HOME/.config/stratos/password")}
(cd android && ./gradlew --no-daemon :app:assembleRelease)

out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
cp android/app/build/outputs/apk/release/app-release.apk "$out/stratos.apk"
(cd "$out" && sha256sum stratos.apk > stratos.apk.sha256)
gh release create "v$version" "$out/stratos.apk" "$out/stratos.apk.sha256" \
  --repo "$repo" --target "$commit" --title "Stratos $version" --notes "$notes" --latest
