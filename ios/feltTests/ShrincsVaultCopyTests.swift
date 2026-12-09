import XCTest

/// The Liquid vault's words follow felt's copy rules: no arrows and no
/// middle dots between words. Some of its copy shows only on Liquid's main
/// network, which no test walks, so the sources are read instead.
final class ShrincsVaultCopyTests: XCTestCase {
    private let forbidden: [Character] = ["→", "←", "↔", "↗", "↘", "⇄", "·"]

    func testTheVaultsCopyHasNoArrowsOrMiddleDots() throws {
        let vault = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()   // feltTests
            .deletingLastPathComponent()   // ios
            .appendingPathComponent("felt/Views/Vault")
        try XCTSkipUnless(FileManager.default.fileExists(atPath: vault.path), "Sources not readable from the test host")
        let files = try FileManager.default.contentsOfDirectory(atPath: vault.path)
            .filter { $0.hasPrefix("Shrincs") && $0.hasSuffix(".swift") }
        XCTAssertFalse(files.isEmpty)
        for file in files {
            let text = try String(contentsOf: vault.appendingPathComponent(file), encoding: .utf8)
            for (number, line) in text.split(separator: "\n", omittingEmptySubsequences: false).enumerated() {
                // Copy is what sits in string literals; comments may say anything.
                guard !line.trimmingCharacters(in: .whitespaces).hasPrefix("//") else { continue }
                let quoted = line.split(separator: "\"", omittingEmptySubsequences: false)
                    .enumerated().filter { $0.offset % 2 == 1 }.map(\.element)
                for literal in quoted where literal.contains(where: forbidden.contains) {
                    XCTFail("\(file):\(number + 1) puts an arrow or a middle dot in copy: \(literal)")
                }
            }
        }
    }
}
