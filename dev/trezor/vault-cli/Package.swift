// swift-tools-version: 5.9
import PackageDescription

let package = Package(
    name: "felt-vault-cli",
    platforms: [.macOS(.v13)],
    dependencies: [
        .package(path: "../../../ios/VaultKit"),
    ],
    targets: [
        .executableTarget(
            name: "felt-vault-cli",
            dependencies: ["VaultKit"],
            path: "Sources"
        ),
    ]
)
