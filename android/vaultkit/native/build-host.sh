#!/bin/sh
# Builds the native search kernel for this computer's JVM, so the tests can
# run it: build/native/libvaultkit.dylib on a Mac, libvaultkit.so on Linux.
# Needs a C compiler and a JDK. The tests find the library on their own, and
# skip the native kernel's tests, with a message, when it is not there.
set -eu

here=$(cd "$(dirname "$0")" && pwd)
solver="$here/../../../ios/VaultKit/Sources/CVaultSolver"
out="$here/../build/native"
mkdir -p "$out"

java_home=${JAVA_HOME:-$(java -XshowSettings:properties -version 2>&1 | sed -n 's/^ *java\.home = //p')}

case "$(uname -s)" in
    Darwin) system=darwin; library=libvaultkit.dylib ;;
    *) system=linux; library=libvaultkit.so ;;
esac

# Apple's compiler has the SHA-256 instructions on by default; others are told.
flags=""
case "$(uname -s) $(uname -m)" in
    "Linux aarch64" | "Linux arm64") flags="-march=armv8-a+crypto" ;;
esac

# shellcheck disable=SC2086
${CC:-cc} -O3 -fPIC -shared -fvisibility=hidden -Wall -Wextra $flags \
    -I"$java_home/include" -I"$java_home/include/$system" -I"$solver/include" -I"$solver" \
    "$here/vaultkit_jni.c" "$solver/search.c" "$solver/sha256.c" \
    -o "$out/$library"

echo "built build/native/$library"
