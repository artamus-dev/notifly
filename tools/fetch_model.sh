#!/usr/bin/env bash
# Download the classifier asset from the private kryoware/notifly-model release.
# Needs `gh` authenticated (or GH_TOKEN) with read access to that repo.
set -euo pipefail

VERSION=2026-10-07
SHA256=c2f3c6dd6c038baed4f62fad41c51efd5cd388d3f2498138b54647949d1d4d21
DIR="$(dirname "$0")/../shared/src/main/assets"

mkdir -p "$DIR"
gh release download "$VERSION" -R kryoware/notifly-model -p notification_model.json -D "$DIR" --clobber
echo "$SHA256  $DIR/notification_model.json" | sha256sum -c -
