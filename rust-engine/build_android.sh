#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUT_JNI_LIBS="${SCRIPT_DIR}/../torrent-core/src/main/jniLibs"

if ! command -v cargo >/dev/null 2>&1; then
  echo "ERROR: cargo not found. Install Rust via https://rustup.rs" >&2
  exit 1
fi

if ! command -v cargo-ndk >/dev/null 2>&1; then
  echo "ERROR: cargo-ndk not found. Install with: cargo install cargo-ndk" >&2
  exit 1
fi

if [[ -z "${ANDROID_NDK_HOME:-}" && -z "${ANDROID_NDK_ROOT:-}" ]]; then
  echo "ERROR: ANDROID_NDK_HOME / ANDROID_NDK_ROOT is not set." >&2
  exit 1
fi

mkdir -p "${OUT_JNI_LIBS}"

cd "${SCRIPT_DIR}"
cargo ndk \
  -t arm64-v8a \
  -t armeabi-v7a \
  -t x86_64 \
  -t x86 \
  -p 24 \
  -o "${OUT_JNI_LIBS}" \
  build --release

echo "Built libirq_engine.so for arm64-v8a, armeabi-v7a, x86_64, x86 into ${OUT_JNI_LIBS}"
