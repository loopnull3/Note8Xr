#!/usr/bin/env bash
# Fetches third-party sources/assets that are pinned in scripts/deps.env but
# not committed to the repository:
#   - Google Cardboard SDK source (Apache 2.0) -> third_party/cardboard
#   - MediaPipe hand landmarker model           -> app/src/main/assets/models
# Safe to run repeatedly; does nothing when the pinned versions are present.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=deps.env
source "$ROOT/scripts/deps.env"

CB_DIR="$ROOT/third_party/cardboard"
CB_STAMP="$CB_DIR/.note8vr-fetched-$CARDBOARD_TAG"

if [[ ! -f "$CB_STAMP" ]]; then
  echo ">> Fetching Cardboard SDK $CARDBOARD_TAG"
  rm -rf "$CB_DIR"
  mkdir -p "$ROOT/third_party"
  if ! git -c advice.detachedHead=false clone --quiet --depth 1 --branch "$CARDBOARD_TAG" "$CARDBOARD_REPO" "$CB_DIR"; then
    echo "!! Could not clone $CARDBOARD_REPO at $CARDBOARD_TAG. Recent tags:" >&2
    git ls-remote --tags --refs "$CARDBOARD_REPO" | awk -F/ '{print $3}' | sort -V | tail -15 >&2 || true
    exit 1
  fi
  # Apply local patches (if any) needed to build the SDK inside this project.
  shopt -s nullglob
  for p in "$ROOT"/patches/cardboard/*.patch; do
    echo ">> Applying $(basename "$p")"
    git -C "$CB_DIR" apply --whitespace=nowarn "$p"
  done
  shopt -u nullglob
  touch "$CB_STAMP"
else
  echo ">> Cardboard SDK $CARDBOARD_TAG already present"
fi

# The protobuf Gradle plugin compiles protos from src/main/proto of the module.
mkdir -p "$ROOT/cardboard/src/main/proto"
cp "$CB_DIR"/proto/*.proto "$ROOT/cardboard/src/main/proto/"

MODEL_DIR="$ROOT/app/src/main/assets/models"
MODEL="$MODEL_DIR/hand_landmarker.task"
if [[ ! -s "$MODEL" ]]; then
  echo ">> Fetching hand landmarker model"
  mkdir -p "$MODEL_DIR"
  curl -fsSL --retry 4 --retry-delay 3 -o "$MODEL.tmp" "$HAND_MODEL_URL"
  mv "$MODEL.tmp" "$MODEL"
fi
echo ">> Dependencies ready"
