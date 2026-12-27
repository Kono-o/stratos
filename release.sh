#!/usr/bin/env bash
# Builds, signs and publishes a release: ./release.sh 0.2.0
# Reads KEYSTORE_FILE and KEYSTORE_PASSWORD, or ~/.config/stratos/{release.jks,password}.
set -euo pipefail
cd "$(dirname "$0")"
version=${1:?Usage: ./release.sh VERSION}
[[ -z $(git status --porcelain) ]] || { echo "Commit or stash your changes first." >&2; exit 1; }
commit=$(git rev-parse HEAD)

export VERSION_NAME=$version VERSION_CODE=$(git rev-list --count HEAD)
export KEYSTORE_FILE=${KEYSTORE_FILE:-$HOME/.config/stratos/release.jks}
export KEYSTORE_PASSWORD=${KEYSTORE_PASSWORD:-$(<"$HOME/.config/stratos/password")}
(cd android && ./gradlew --no-daemon :app:assembleRelease)

out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
cp android/app/build/outputs/apk/release/app-release.apk "$out/stratos.apk"
(cd "$out" && sha256sum stratos.apk > stratos.apk.sha256)
gh release create "v$version" "$out/stratos.apk" "$out/stratos.apk.sha256" \
  --repo "$(sed -n 's/^REPO=//p' android/backend.properties)" --target "$commit" --title "Stratos $version" --generate-notes
