#!/usr/bin/env bash
# Publie une nouvelle version d'Island sur GitHub Releases.
# Usage : ./publish.sh 1.3 "Notes de version"
set -euo pipefail
VER="$1"; NOTES="${2:-}"
CODE=$(grep -oP 'versionCode = \K[0-9]+' app/build.gradle.kts)
sed -i "s/versionCode = $CODE/versionCode = $((CODE+1))/; s/versionName = \".*\"/versionName = \"$VER\"/" app/build.gradle.kts
./gradlew assembleRelease -q
cp app/build/outputs/apk/release/app-release.apk "Island-v$VER.apk"
gh release create "v$VER" "Island-v$VER.apk" --repo EROS-99/island-android --title "Island v$VER" --notes "$NOTES"
