#!/usr/bin/env bash
# The checks every change must pass, on a Mac or on GitHub: the same file runs
# in both places. Unit tests only. The UI tests and the regtest network stay
# separate, because they need a simulator to themselves or Docker.
#
#   scripts/check.sh            everything
#   scripts/check.sh ios        the iPhone app and the vault's Swift engine
#   scripts/check.sh android    the Android app and the vault's Kotlin engine
#
# IOS_DEST picks another simulator, for when parallel work is using the default:
#   IOS_DEST='platform=iOS Simulator,id=<udid>' scripts/check.sh ios
set -euo pipefail
cd "$(dirname "$0")/.."

what="${1:-all}"
case "$what" in
  all | ios | android) ;;
  *) echo "usage: scripts/check.sh [ios|android]" >&2; exit 64 ;;
esac

step() { printf '\n== %s\n' "$*"; }

# The app links SHRINCSnet's Rust engine, which is built, not committed. Build
# it when it is missing or when its sources differ from the ones it came from.
build_shrincs_core() {
  local kit=ios/ShrincsKit
  local stamp=$kit/ShrincsCore.xcframework/.sources
  local now
  now="$(cat $kit/build-xcframework.sh $kit/RustCore/Cargo.toml $kit/RustCore/Cargo.lock \
    $kit/RustCore/src/*.rs $kit/RustCore/include/* | shasum -a 256 | cut -d' ' -f1)"
  if [ "$(cat "$stamp" 2>/dev/null || true)" = "$now" ]; then return; fi
  step "SHRINCS engine"
  $kit/build-xcframework.sh
  echo "$now" > "$stamp"
}

check_ios() {
  build_shrincs_core
  step "iPhone app"
  (cd ios && xcodebuild test -project felt.xcodeproj -scheme felt \
    -destination "${IOS_DEST:-platform=iOS Simulator,name=iPhone 17 Pro}" \
    -derivedDataPath DerivedData \
    -only-testing:feltTests -quiet)
  step "Vault engine, Swift"
  (cd ios/VaultKit && VAULTKIT_NO_REGTEST=1 swift test)
}

check_android() {
  step "Android app"
  (cd android && ./gradlew --no-daemon :app:testDebugUnitTest)
  step "Vault engine, Kotlin"
  (cd android/vaultkit && ./gradlew --no-daemon test)
}

if [ "$what" != android ]; then check_ios; fi
if [ "$what" != ios ]; then check_android; fi
step "All checks passed: $what"
