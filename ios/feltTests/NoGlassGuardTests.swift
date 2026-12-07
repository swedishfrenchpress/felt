import XCTest

/// felt uses no Liquid Glass (DESIGN.md, The No-Glass Rule). These bans keep
/// glass from coming back through the app's own code. What iOS draws itself,
/// the tab bar and the back button, is out of the app's reach and not checked.
final class NoGlassGuardTests: XCTestCase {

    /// The app sources with comment lines dropped: prose may name glass, code
    /// may not.
    private func sources() throws -> [(path: String, code: String)] {
        let root = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()   // feltTests
            .deletingLastPathComponent()   // ios
            .appendingPathComponent("felt")
            .resolvingSymlinksInPath()

        try XCTSkipUnless(
            FileManager.default.fileExists(atPath: root.path),
            "Source tree not readable from the test host — source-scanning guards skipped"
        )

        guard let walker = FileManager.default.enumerator(
            at: root, includingPropertiesForKeys: nil
        ) else { return [] }

        return walker.compactMap { entry in
            guard let url = entry as? URL, url.pathExtension == "swift" else { return nil }
            let path = url.resolvingSymlinksInPath().path.replacingOccurrences(of: root.path + "/", with: "")
            guard let text = try? String(contentsOf: url, encoding: .utf8) else { return nil }
            let code = text
                .split(separator: "\n", omittingEmptySubsequences: false)
                .filter { !$0.drop(while: { $0 == " " || $0 == "\t" }).hasPrefix("//") }
                .joined(separator: "\n")
            return (path, code)
        }
    }

    /// **Ban.** No glass effect, glass container or glass button style.
    func testNoLiquidGlassInAppCode() throws {
        let pattern = #"\.glassEffect\(|GlassEffectContainer|glassEffectID|glassEffectUnion|\.buttonStyle\(\.glass|\.glassProminent"#
        let regex = try NSRegularExpression(pattern: pattern)
        let offenders = try sources()
            .filter { regex.numberOfMatches(in: $0.code, range: NSRange($0.code.startIndex..., in: $0.code)) > 0 }
            .map(\.path)
            .sorted()

        XCTAssertTrue(
            offenders.isEmpty,
            "Liquid Glass in app code. Use quietSurface(in:), inputSurface(in:) or capsuleButton(). Offenders: \(offenders)"
        )
    }

    /// **Ban.** Every toolbar item turns off iOS 26's shared glass background.
    func testEveryToolbarItemHidesItsSharedBackground() throws {
        let item = try NSRegularExpression(pattern: #"ToolbarItem(Group)?\("#)
        let hidden = try NSRegularExpression(pattern: #"\.withoutSharedBackground\(\)"#)
        var offenders: [String] = []
        for (path, code) in try sources() {
            let range = NSRange(code.startIndex..., in: code)
            let items = item.numberOfMatches(in: code, range: range)
            if items > hidden.numberOfMatches(in: code, range: range) {
                offenders.append(path)
            }
        }

        XCTAssertTrue(
            offenders.sorted().isEmpty,
            "A toolbar item without .withoutSharedBackground() sits on system glass. Offenders: \(offenders.sorted())"
        )
    }
}
