#!/usr/bin/env bash
# Builds ShrincsCore.xcframework from RustCore: the iPhone library, the
# Simulator's (Apple silicon and Intel), and the Mac's for `swift test`. Run
# it once after cloning, and after every change to RustCore. The framework is
# not committed, so a Mac that archives felt needs Rust and this run first.
set -euo pipefail

cd "$(dirname "$0")/RustCore"

MACOSX_DEPLOYMENT_TARGET=14.0 cargo build --release --target aarch64-apple-darwin
IPHONEOS_DEPLOYMENT_TARGET=18.0 cargo build --release --target aarch64-apple-ios-sim
IPHONEOS_DEPLOYMENT_TARGET=18.0 cargo build --release --target x86_64-apple-ios
IPHONEOS_DEPLOYMENT_TARGET=18.0 cargo build --release --target aarch64-apple-ios

# The library carries its own copies of code that BDK's library carries too
# (secp256k1, ring), under the same names. Left visible, the app's linker
# keeps whichever copy it meets first for both, and which one that is depends
# on the order the libraries are linked in. So each library is sealed: joined
# into one object in which only the two functions Swift calls can be seen
# from outside. The wallet's own BDK then never runs code built here, and
# this never runs BDK's.
seal() { # <target> <sdk> <arch> <platform> <oldest system>
  local dir="target/$1/release"
  rm -rf "$dir/sealed"
  mkdir -p "$dir/sealed"
  xcrun --sdk "$2" ld -r -arch "$3" \
    -platform_version "$4" "$5" "$(xcrun --sdk "$2" --show-sdk-version)" \
    -all_load "$dir/libshrincs_core.a" \
    -exported_symbol _shrincs_call -exported_symbol _shrincs_free \
    -o "$dir/sealed/shrincs_core.o"
  xcrun libtool -static -o "$dir/sealed/libshrincs_core.a" "$dir/sealed/shrincs_core.o"
  # Only those two may be left visible. nm reads the symbols alone and skips
  # the compiler's embedded data, which can be newer than Xcode understands.
  local seen
  seen="$(xcrun nm -gU --no-llvm-bc "$dir/sealed/libshrincs_core.a" | awk 'NF >= 3 { print $NF }' | sort | tr '\n' ' ')"
  if [ "$seen" != "_shrincs_call _shrincs_free " ]; then
    echo "error: $1 still shows: $seen" >&2
    exit 1
  fi
}

seal aarch64-apple-darwin macosx arm64 macos 14.0
seal aarch64-apple-ios-sim iphonesimulator arm64 ios-simulator 18.0
seal x86_64-apple-ios iphonesimulator x86_64 ios-simulator 18.0
seal aarch64-apple-ios iphoneos arm64 ios 18.0

rm -rf target/simulator
mkdir -p target/simulator
xcrun lipo -create \
  target/aarch64-apple-ios-sim/release/sealed/libshrincs_core.a \
  target/x86_64-apple-ios/release/sealed/libshrincs_core.a \
  -output target/simulator/libshrincs_core.a

rm -rf ../ShrincsCore.xcframework
xcodebuild -create-xcframework \
  -library target/simulator/libshrincs_core.a -headers include \
  -library target/aarch64-apple-ios/release/sealed/libshrincs_core.a -headers include \
  -library target/aarch64-apple-darwin/release/sealed/libshrincs_core.a -headers include \
  -output ../ShrincsCore.xcframework
