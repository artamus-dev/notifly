#!/usr/bin/env bash
# Download the classifier asset from the private kryoware/notifly-model release.
# Needs `gh` authenticated (or GH_TOKEN) with read access to that repo. Keep LF endings.
set -euo pipefail

VERSION=2026-10-18
SHA256=05ae3dc8ca5ab97d0ef81ba884de8ac77e063690f5ae35554343c764ba92cadc
DIR="$(dirname "$0")/../shared/src/main/assets"

mkdir -p "$DIR"
gh release download "$VERSION" -R kryoware/notifly-model -p notification_model.json -D "$DIR" --clobber
echo "$SHA256  $DIR/notification_model.json" | sha256sum -c -
