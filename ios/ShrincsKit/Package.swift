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
        .binaryTarget(
            name: "CShrincsCore",
            path: "ShrincsCore.xcframework"
        ),
        .target(
            name: "ShrincsKit",
            dependencies: ["CShrincsCore"]
        ),
        .testTarget(
            name: "ShrincsKitTests",
            dependencies: ["ShrincsKit"]
        ),
    ]
)
