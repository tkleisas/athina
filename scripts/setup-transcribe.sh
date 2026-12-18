#!/usr/bin/env bash
# Clones the pinned transcribe.cpp source needed to build the Cohere STT JNI wrapper.
#   scripts/setup-transcribe.sh
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$ROOT_DIR/engines/transcribe.cpp"
URL="https://github.com/handy-computer/transcribe.cpp.git"
COMMIT="fcdf11ce393741db1bf7a84c9d3b6d74c6684866"

if [ -d "$DEST/.git" ]; then
  echo "transcribe.cpp already present at $DEST"
  git -C "$DEST" rev-parse --short HEAD
  echo "Expected pinned commit: ${COMMIT:0:7} (ATHINA expects release 0.6.0; checkout $COMMIT if needed)"
  exit 0
fi

if [ -e "$DEST" ] && [ -n "$(ls -A "$DEST" 2>/dev/null || true)" ]; then
  echo "Directory $DEST exists but is not a git checkout; move it away first." >&2
  exit 1
fi

mkdir -p "$ROOT_DIR/engines"
git clone "$URL" "$DEST"
git -C "$DEST" checkout "$COMMIT"
echo "transcribe.cpp ready at $DEST (${COMMIT:0:7})"
