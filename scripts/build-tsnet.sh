#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
TSNET_DIR="$ROOT_DIR/tsnet-android"
JNI_DIR="$ROOT_DIR/app/src/main/jniLibs"

find_go() {
  if [[ -n "${GO_BIN:-}" && -x "$GO_BIN" ]]; then echo "$GO_BIN"; return; fi
  if command -v go >/dev/null 2>&1; then command -v go; return; fi
  if [[ -x "$HOME/.local/go/bin/go" ]]; then echo "$HOME/.local/go/bin/go"; return; fi
  echo ""
}

find_ndk_bin() {
  if [[ -n "${NDK_BIN:-}" && -d "$NDK_BIN" ]]; then echo "$NDK_BIN"; return; fi
  local ndk_root="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
  if [[ -z "$ndk_root" ]]; then
    local sdk_root="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-$HOME/Library/Android/sdk}}"
    if [[ -d "$sdk_root/ndk" ]]; then
      ndk_root="$(ls -d "$sdk_root"/ndk/* 2>/dev/null | sort -V | tail -n 1 || true)"
    fi
  fi
  if [[ -n "$ndk_root" ]]; then
    local prebuilt
    prebuilt="$(ls -d "$ndk_root"/toolchains/llvm/prebuilt/*/bin 2>/dev/null | head -n 1 || true)"
    if [[ -n "$prebuilt" && -d "$prebuilt" ]]; then echo "$prebuilt"; return; fi
  fi
  echo ""
}

GO_BIN="$(find_go)"
NDK_BIN="$(find_ndk_bin)"
if [[ -z "$GO_BIN" ]]; then echo "ERROR: go binary not found in PATH or \$HOME/.local/go/bin/go" >&2; exit 1; fi
if [[ -z "$NDK_BIN" ]]; then echo "ERROR: Android NDK toolchain not found. Set ANDROID_NDK_HOME or NDK_BIN." >&2; exit 1; fi

mkdir -p "$JNI_DIR/arm64-v8a" "$JNI_DIR/x86_64"

cd "$TSNET_DIR"

echo "==> Running Go vet & unit tests..."
"$GO_BIN" vet ./...
"$GO_BIN" test -race ./...

echo "==> Building arm64-v8a/libyosei_tsnet.so..."
CGO_ENABLED=1 \
GOOS=android \
GOARCH=arm64 \
CC="$NDK_BIN/aarch64-linux-android29-clang" \
CXX="$NDK_BIN/aarch64-linux-android29-clang++" \
"$GO_BIN" build -buildmode=c-shared -trimpath -ldflags="-s -w -extldflags=-Wl,-z,max-page-size=16384" \
  -o "$JNI_DIR/arm64-v8a/libyosei_tsnet.so" .
rm -f "$JNI_DIR/arm64-v8a/libyosei_tsnet.h"

echo "==> Building x86_64/libyosei_tsnet.so..."
CGO_ENABLED=1 \
GOOS=android \
GOARCH=amd64 \
CC="$NDK_BIN/x86_64-linux-android29-clang" \
CXX="$NDK_BIN/x86_64-linux-android29-clang++" \
"$GO_BIN" build -buildmode=c-shared -trimpath -ldflags="-s -w -extldflags=-Wl,-z,max-page-size=16384" \
  -o "$JNI_DIR/x86_64/libyosei_tsnet.so" .
rm -f "$JNI_DIR/x86_64/libyosei_tsnet.h"

ls -lh "$JNI_DIR/arm64-v8a/libyosei_tsnet.so" "$JNI_DIR/x86_64/libyosei_tsnet.so"
echo "==> Done!"
