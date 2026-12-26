#!/usr/bin/env bash
# Builds the F-Droid repository of the newest releases into <site>/fdroid/repo.
# The APKs are the release's own, so F-Droid and GitHub installs update each other.
# Needs fdroidserver, a JDK, apksigner, gh, FDROID_KEYSTORE (base64) and FDROID_KEY_PASSWORD.
set -euo pipefail
site=$(realpath "$1")
keep=3 # releases; GitHub Pages holds 1 GB

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
cp -r fdroid/. "$work"
(umask 077 && base64 -d <<< "$FDROID_KEYSTORE" > "$work/keystore.p12")
mkdir -p "$work/repo" "$work/metadata/app.neiro/en-US/changelogs"
# Its page there: the store texts and pictures in fastlane/
store=fastlane/metadata/android/en-US
cp -r "$store"/{title,short_description,full_description}.txt "$store/images" "$work/metadata/app.neiro/en-US/"
cp "$store/images/icon.png" "$work/icon.png"

echo 'Builds:' >> "$work/metadata/app.neiro.yml"
# Oldest first, as F-Droid's metadata has them
for tag in $(gh release list --exclude-drafts --exclude-pre-releases --limit "$keep" --json tagName -q '.[].tagName' | tac); do
  gh release download "$tag" --dir "$work/repo" --pattern 'neiro-*-v*.apk'
  apk="$work/repo/neiro-arm64-v8a-$tag.apk"
  code=$("${AAPT2:-$(ls "$ANDROID_HOME"/build-tools/*/aapt2 | tail -1)}" dump badging "$apk" | sed -n "s/^package:.* versionCode='\([0-9]*\)'.*/\1/p")
  # A build is only listed for its release notes; the APKs are the release's
  printf '  - versionName: %s\n    versionCode: %s\n    commit: %s\n' "${tag#v}" "$code" "$tag" >> "$work/metadata/app.neiro.yml"
  gh release view "$tag" --json body -q .body | sed '/<!-->/,$d; s/^### //; s/^- /• /' \
    > "$work/metadata/app.neiro/en-US/changelogs/$code.txt"
done
echo "CurrentVersionCode: $code" >> "$work/metadata/app.neiro.yml"
chmod 600 "$work/config.yml"

(cd "$work" && fdroid update --pretty)
rm -f "$work"/repo/index.html "$work"/repo/index.css "$work"/repo/index.png
rm -rf "$work"/repo/status
mkdir -p "$site/fdroid"
cp -r "$work/repo" "$site/fdroid/repo"
