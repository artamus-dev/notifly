#!/usr/bin/env bash
# Download the classifier asset from the private kryoware/notifly-model release.
# Needs `gh` authenticated (or GH_TOKEN) with read access to that repo.
set -euo pipefail

VERSION=2026-10-07
SHA256=8bb674e3ca0e755149d078f02ab9035b32aed0a25607b2561e55a42c167d285f
DIR="$(dirname "$0")/../shared/src/main/assets"

mkdir -p "$DIR"
gh release download "$VERSION" -R kryoware/notifly-model -p notification_model.json -D "$DIR" --clobber
echo "$SHA256  $DIR/notification_model.json" | sha256sum -c -
