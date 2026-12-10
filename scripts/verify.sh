#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
FAST_MODE=false
if [[ "${1:-}" == "--fast" ]]; then
  FAST_MODE=true
fi

# Locate Gradle (PATH -> wrapper -> local cached Gradle 9.4.1)
find_gradle() {
  if [[ -x "$ROOT_DIR/gradlew" ]]; then
    echo "$ROOT_DIR/gradlew"
    return
  fi
  if command -v gradle >/dev/null 2>&1; then
    command -v gradle
    return
  fi
  local cached
  cached="$(find "$HOME/.gradle/wrapper/dists" -maxdepth 6 -type f -name gradle 2>/dev/null | head -n 1 || true)"
  if [[ -n "$cached" && -x "$cached" ]]; then
    echo "$cached"
    return
  fi
  echo ""
}

# Locate Go
find_go() {
  if command -v go >/dev/null 2>&1; then
    command -v go
    return
  fi
  if [[ -x "$HOME/.local/go/bin/go" ]]; then
    echo "$HOME/.local/go/bin/go"
    return
  fi
  echo ""
}

GRADLE_BIN="$(find_gradle)"
GO_BIN="$(find_go)"

if [[ -z "$GRADLE_BIN" ]]; then
  echo "ERROR: Gradle binary not found in PATH or ~/.gradle/wrapper/dists." >&2
  exit 1
fi

echo "==> [1/5] Running static project invariant checks..."
python3 "$ROOT_DIR/scripts/check-invariants.py"

echo "==> [2/5] Running Android JVM unit tests..."
(cd "$ROOT_DIR" && "$GRADLE_BIN" testDebugUnitTest verifyProjectInvariants)

if [[ -n "$GO_BIN" ]]; then
  echo "==> [3/5] Running Go tsnet-android vet & race tests..."
  (cd "$ROOT_DIR/tsnet-android" && "$GO_BIN" vet ./... && "$GO_BIN" test -race -v ./...)
else
  echo "==> [3/5] WARNING: Go not installed; skipping tsnet-android tests." >&2
fi

if [[ "$FAST_MODE" == "true" ]]; then
  echo "==> Fast verification PASSED."
  exit 0
fi

echo "==> [4/5] Running Android Lint..."
(cd "$ROOT_DIR" && "$GRADLE_BIN" lintDebug)

echo "==> [5/5] Building Debug APK..."
(cd "$ROOT_DIR" && "$GRADLE_BIN" assembleDebug)

echo "==> Full verification PASSED."
