#!/usr/bin/env bash
# Download the classifier asset from the private artamus-dev/notifly-model release.
# Needs `gh` authenticated (or GH_TOKEN) with read access to that repo. Keep LF endings.
set -euo pipefail

VERSION=2026-10-20
SHA256=82f53e07e98cd3e4f24ddbe6dd9945449e67c268704dafd2b197e4ced8cf67f4
DIR="$(dirname "$0")/../shared/src/main/assets"

mkdir -p "$DIR"
gh release download "$VERSION" -R artamus-dev/notifly-model -p notification_model.json -D "$DIR" --clobber
echo "$SHA256  $DIR/notification_model.json" | sha256sum -c -
