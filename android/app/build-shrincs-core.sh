#!/usr/bin/env bash
# Builds the SHRINCS signer (ios/ShrincsKit/RustCore, the same Rust the iPhone
# app links) as a shared library for Android, into src/main/jniLibs. The app
# calls it through JNA (Core/Shrincs/ShrincsEngine.kt). Without it the app
# still builds and runs; the Liquid vault says its signer is missing.
#
# Needs rustup with the Android targets and cargo-ndk:
#   rustup target add aarch64-linux-android x86_64-linux-android armv7-linux-androideabi
#   cargo install cargo-ndk
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
crate="$here/../../ios/ShrincsKit/RustCore"
out="$here/src/main/jniLibs"

if [[ -z "${ANDROID_NDK_HOME:-}" ]]; then
  sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
  ANDROID_NDK_HOME="$(ls -d "$sdk"/ndk/* 2>/dev/null | sort -V | tail -1)"
  export ANDROID_NDK_HOME
fi

cd "$crate"
for abi in arm64-v8a x86_64 armeabi-v7a; do
  case "$abi" in
    arm64-v8a) triple=aarch64-linux-android ;;
    x86_64) triple=x86_64-linux-android ;;
    armeabi-v7a) triple=armv7-linux-androideabi ;;
  esac
  # The crate is a static library for the iPhone; Android loads a shared one.
  cargo ndk -t "$abi" -P 26 rustc --release --lib --crate-type cdylib
  # Only the signer itself: cargo-ndk's own copy step would also take the
  # intermediate libraries the signer does not link against.
  mkdir -p "$out/$abi"
  cp "target/$triple/release/libshrincs_core.so" "$out/$abi/"
done
ls -la "$out"/*/libshrincs_core.so
