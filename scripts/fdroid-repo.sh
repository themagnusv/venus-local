#!/bin/sh
# Builds the app's own F-Droid repository from release APKs and the store listing in fastlane/,
# signed with the repository key (not the app's signing key).
#
#   FDROID_KEYSTORE=<repo key .p12> FDROID_KEYSTORE_PASSWORD=<password> \
#     scripts/fdroid-repo.sh <apk-dir> <repo-url> <out-dir>
#
# Publish <out-dir>/repo at <repo-url>.
set -eu

apks=$(realpath "${1:?directory with release APKs}")
url=${2:?repository URL}
out=${3:?output directory}
: "${FDROID_KEYSTORE:?}" "${FDROID_KEYSTORE_PASSWORD:?}"
root=$(git rev-parse --show-toplevel)
app=dev.magnusv.venuslocal

mkdir -p "$out/repo" "$out/metadata/$app"
cp "$apks"/*.apk "$out/repo/"
cp -r "$root/fastlane/metadata/android/." "$out/metadata/$app/"
cp "$root/fastlane/metadata/android/en-US/images/icon.png" "$out/venus-local.png"
cp "$FDROID_KEYSTORE" "$out/keystore.p12"

cat > "$out/metadata/$app.yml" <<EOF
Categories:
  - Connectivity
  - System
License: AGPL-3.0-or-later
AuthorName: Magnus V
WebSite: https://github.com/themagnusv/venus-local
SourceCode: https://github.com/themagnusv/venus-local
IssueTracker: https://github.com/themagnusv/venus-local/issues
Changelog: https://github.com/themagnusv/venus-local/blob/HEAD/CHANGELOG.md
EOF

cat > "$out/config.yml" <<EOF
repo_url: $url
repo_name: Venus Local
repo_description: >-
  The Venus Local app, from its GitHub releases. Source: https://github.com/themagnusv/venus-local
repo_icon: venus-local.png
archive_older: 0
keystore: keystore.p12
repo_keyalias: venuslocal-repo
keystorepass: {env: FDROID_KEYSTORE_PASSWORD}
keypass: {env: FDROID_KEYSTORE_PASSWORD}
keydname: CN=Magnus V, O=Venus Local
EOF
chmod 600 "$out/config.yml"

cd "$out"
fdroid update --pretty
rm -f keystore.p12
# fdroid's landing page; the README has the link and the QR code.
rm -f repo/index.html repo/index.css repo/index.png
