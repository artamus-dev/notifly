#!/usr/bin/env bash
# Download the classifier asset from the private kryoware/notifly-model release.
# Needs `gh` authenticated (or GH_TOKEN) with read access to that repo. Keep LF endings.
set -euo pipefail

VERSION=2026-10-17
SHA256=674d24677d9acdaf4161d457b5ab7e9e46634cc694d607f7e30f0c1e78e58c39
DIR="$(dirname "$0")/../shared/src/main/assets"

mkdir -p "$DIR"
gh release download "$VERSION" -R kryoware/notifly-model -p notification_model.json -D "$DIR" --clobber
echo "$SHA256  $DIR/notification_model.json" | sha256sum -c -
