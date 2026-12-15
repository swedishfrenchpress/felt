// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "ShrincsKit",
    platforms: [
        .iOS(.v17),
        .macOS(.v14),
    ],
    products: [
        .library(name: "ShrincsKit", targets: ["ShrincsKit"]),
    ],
    targets: [
        // Built by build-xcframework.sh from RustCore; not committed.
        .binaryTarget(
            name: "CShrincsCore",
            path: "ShrincsCore.xcframework"
        ),
        .target(
            name: "ShrincsKit",
            dependencies: ["CShrincsCore"],
            linkerSettings: [.linkedFramework("Security"), .linkedFramework("SystemConfiguration")]
        ),
        .testTarget(
            name: "ShrincsKitTests",
            dependencies: ["ShrincsKit"]
        ),
    ]
)
