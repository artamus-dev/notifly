#!/usr/bin/env bash
# Download the classifier asset from the private kryoware/notifly-model release.
# Needs `gh` authenticated (or GH_TOKEN) with read access to that repo.
set -euo pipefail

VERSION=2026-10-02
SHA256=4ef6471113ea53282510ebf4b0dadc11fac539323f92d615e0667f6c3dd494eb
DIR="$(dirname "$0")/../shared/src/main/assets"

mkdir -p "$DIR"
gh release download "$VERSION" -R kryoware/notifly-model -p notification_model.json -D "$DIR" --clobber
echo "$SHA256  $DIR/notification_model.json" | sha256sum -c -
