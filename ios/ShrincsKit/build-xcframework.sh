#!/usr/bin/env bash
# Builds ShrincsCore.xcframework from RustCore: the Simulator and iPhone
# libraries, and the Mac's for `swift test`. Run it once after cloning, and
# after every change to RustCore. The framework is not committed.
set -euo pipefail

cd "$(dirname "$0")/RustCore"

cargo build --release --target aarch64-apple-darwin
IPHONEOS_DEPLOYMENT_TARGET=18.0 cargo build --release --target aarch64-apple-ios-sim
IPHONEOS_DEPLOYMENT_TARGET=18.0 cargo build --release --target aarch64-apple-ios

rm -rf ../ShrincsCore.xcframework
xcodebuild -create-xcframework \
  -library target/aarch64-apple-ios-sim/release/libshrincs_core.a -headers include \
  -library target/aarch64-apple-ios/release/libshrincs_core.a -headers include \
  -library target/aarch64-apple-darwin/release/libshrincs_core.a -headers include \
  -output ../ShrincsCore.xcframework
