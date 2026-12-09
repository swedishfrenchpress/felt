#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/RustCore"

cargo build --release --target aarch64-apple-darwin
IPHONEOS_DEPLOYMENT_TARGET=18.0 cargo build --release --target aarch64-apple-ios-sim

ARGS=(
  -library target/aarch64-apple-ios-sim/release/libshrincs_core.a -headers include
  -library target/aarch64-apple-darwin/release/libshrincs_core.a -headers include
)

if rustup target list --installed | grep -qx "aarch64-apple-ios"; then
  IPHONEOS_DEPLOYMENT_TARGET=18.0 cargo build --release --target aarch64-apple-ios
  ARGS+=(-library target/aarch64-apple-ios/release/libshrincs_core.a -headers include)
fi

rm -rf ../ShrincsCore.xcframework
xcodebuild -create-xcframework "${ARGS[@]}" -output ../ShrincsCore.xcframework
