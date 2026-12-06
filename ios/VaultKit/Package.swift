// swift-tools-version: 5.9
import PackageDescription

// VaultKit: the engine for felt's quantum vault (a PQSB SegWit lock with pins).
// It makes a vault, searches for its one spend on the CPU, and checks that
// spend against a model of the script before handing it back. No networking,
// no storage, no logging. See README.md.
let package = Package(
    name: "VaultKit",
    platforms: [
        .iOS(.v16),
        .macOS(.v13),
    ],
    products: [
        .library(name: "VaultKit", targets: ["VaultKit"]),
    ],
    targets: [
        // bitcoin-core/secp256k1 v0.8.0, unchanged files (MIT). See
        // Sources/CSecp256k1/VENDORED.md for what was taken and how to check it.
        .target(
            name: "CSecp256k1",
            path: "Sources/CSecp256k1",
            exclude: ["COPYING", "VENDORED.md"],
            sources: [
                "src/secp256k1.c",
                "src/precomputed_ecmult.c",
                "src/precomputed_ecmult_gen.c",
            ],
            publicHeadersPath: "include",
            cSettings: [
                .define("ENABLE_MODULE_RECOVERY"),
                // The library's own warnings about 64-to-32-bit conversions; its files are kept unchanged.
                .unsafeFlags(["-Wno-shorten-64-to-32"]),
            ]
        ),
        // The search's inner loop, in C: SHA-256 from cached midstates with the
        // ARM SHA-256 instructions, and a portable fallback.
        .target(
            name: "CVaultSolver",
            path: "Sources/CVaultSolver",
            publicHeadersPath: "include",
            cSettings: [
                // A debug build of the app would otherwise search about ten
                // times slower than a release build.
                .unsafeFlags(["-O3"], .when(configuration: .debug)),
            ]
        ),
        .target(
            name: "VaultKit",
            dependencies: ["CSecp256k1", "CVaultSolver"],
            path: "Sources/VaultKit"
        ),
        .testTarget(
            name: "VaultKitTests",
            dependencies: ["VaultKit", "CVaultSolver"],
            path: "Tests/VaultKitTests",
            resources: [.copy("Fixtures")]
        ),
    ]
)
