#!/usr/bin/env bash
set -euo pipefail

# Build KiteTorrent Rust core for Android (16 KB aligned, stripped)
# and regenerate UniFFI Kotlin bindings from the unstripped host library.

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CORE_DIR="${ROOT_DIR}/core"
JNI_OUT="${ROOT_DIR}/android/app/src/main/jniLibs"
KT_OUT="${ROOT_DIR}/android/app/src/main/java"

if ! command -v cargo-ndk >/dev/null 2>&1; then
  echo "ERROR: cargo-ndk is not installed. Run: cargo install cargo-ndk" >&2
  exit 1
fi

export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-${HOME}/Android/Sdk/ndk/27.2.12479018}"

echo "==> 1/3 Building stripped Android native libraries (arm64-v8a, x86_64)..."
cd "${CORE_DIR}"
RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384" \
  cargo ndk -t arm64-v8a -t x86_64 -o "${JNI_OUT}" build --release

echo "==> 2/3 Building unstripped host library for UniFFI metadata..."
cargo build --lib

echo "==> 3/3 Generating UniFFI Kotlin bindings..."
cargo run --features bindgen-cli --bin uniffi-bindgen -- \
  generate --library target/debug/libkitetorrent_core.so \
  --language kotlin --no-format --out-dir "${KT_OUT}"

echo "==> Done."
echo "    Native libs : ${JNI_OUT}"
echo "    Kotlin FFI  : ${KT_OUT}/uniffi/kitetorrent_core/kitetorrent_core.kt"
