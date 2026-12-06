# The native search kernel for Android: libvaultkit.so.
#
# The app builds it by naming this file in its own build:
#
#     android { externalNativeBuild { cmake { path = file("../vaultkit/native/CMakeLists.txt") } } }
#
# The kernel itself is the iPhone engine's C code, used in place, not copied.
cmake_minimum_required(VERSION 3.22.1)
project(vaultkit C)

set(SOLVER ${CMAKE_CURRENT_SOURCE_DIR}/../../../ios/VaultKit/Sources/CVaultSolver)

add_library(vaultkit SHARED
    vaultkit_jni.c
    ${SOLVER}/search.c
    ${SOLVER}/sha256.c)

target_include_directories(vaultkit PRIVATE ${SOLVER}/include ${SOLVER})
target_compile_options(vaultkit PRIVATE -O3 -fvisibility=hidden -Wall -Wextra)

# On 64-bit ARM the kernel is compiled with the SHA-256 instructions. It asks
# the processor whether it has them before it uses one (vaultkit_jni.c).
if(CMAKE_SYSTEM_PROCESSOR MATCHES "aarch64|arm64")
    target_compile_options(vaultkit PRIVATE -march=armv8-a+crypto)
endif()

# Phones with 16 KB memory pages load only libraries laid out for them.
if(ANDROID)
    target_link_options(vaultkit PRIVATE -Wl,-z,max-page-size=16384)
endif()
