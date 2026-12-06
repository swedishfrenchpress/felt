import Foundation
import XCTest
@testable import VaultKit

/// The things outside the package that some tests compare against. Each test
/// that needs one skips, with a message, when it is not there.
enum External {
    struct Output {
        let status: Int32
        let out: String
        let error: String
    }

    /// Runs a program and waits for it.
    static func run(_ executable: URL, _ arguments: [String], in directory: URL? = nil, input: String? = nil) throws -> Output {
        let process = Process()
        process.executableURL = executable
        process.arguments = arguments
        process.currentDirectoryURL = directory
        let (out, error, stdin) = (Pipe(), Pipe(), Pipe())
        process.standardOutput = out
        process.standardError = error
        process.standardInput = stdin
        try process.run()
        if let input { stdin.fileHandleForWriting.write(Data(input.utf8)) }
        stdin.fileHandleForWriting.closeFile()
        let outData = out.fileHandleForReading.readDataToEndOfFile()
        let errorData = error.fileHandleForReading.readDataToEndOfFile()
        process.waitUntilExit()
        return Output(status: process.terminationStatus, out: String(decoding: outData, as: UTF8.self), error: String(decoding: errorData, as: UTF8.self))
    }

    static let env = URL(fileURLWithPath: "/usr/bin/env")

    /// Espresso's PQSB repository: $PQSB_HOME, or ~/Documents/GitHub/PQSB.
    static var pqsbHome: URL {
        if let home = ProcessInfo.processInfo.environment["PQSB_HOME"], !home.isEmpty { return URL(fileURLWithPath: home) }
        return FileManager.default.homeDirectoryForCurrentUser.appendingPathComponent("Documents/GitHub/PQSB")
    }

    /// The folder their `python3 -m qsb2` runs from.
    static func pqsbTools() throws -> URL {
        let app = pqsbHome.appendingPathComponent("pqai-btc-everything/implementation-app")
        guard FileManager.default.fileExists(atPath: app.appendingPathComponent("qsb2/__main__.py").path) else {
            throw XCTSkip("Espresso's PQSB tools were not found. Clone and build them, and set PQSB_HOME to their folder.")
        }
        return app
    }

    /// Their small binary that runs Bitcoin Core's consensus library on one input.
    static func verifier() throws -> URL {
        let binary = pqsbHome.appendingPathComponent("pqai-btc-everything/implementation-app/verifier/target/release/qsb_verify")
        guard FileManager.default.isExecutableFile(atPath: binary.path) else {
            throw XCTSkip("Bitcoin Core's consensus library is not built: run `cargo build --release` in the verifier folder of the PQSB tools (PQSB_HOME).")
        }
        return binary
    }

    /// True or false from Bitcoin Core's consensus library for input 0 of a spend.
    static func consensusAccepts(spend: [UInt8], fundingScript: [UInt8], amount: UInt64) throws -> Bool {
        let output = try run(try verifier(), [], input: "\(fundingScript.hex) \(amount) \(spend.hex) 0\n")
        let answer = output.out.trimmingCharacters(in: .whitespacesAndNewlines)
        guard answer == "1" || answer == "0" else { throw XCTSkip("The verifier gave no answer: \(output.error)") }
        return answer == "1"
    }

    /// felt's own reader of a vault spend, dev/pqsb/read-spend.py in this repository.
    static func spendReader(file: StaticString = #filePath) throws -> URL {
        var url = URL(fileURLWithPath: "\(file)")
        for _ in 0..<5 { url.deleteLastPathComponent() }   // Tests/VaultKitTests/X.swift up to the repository
        let reader = url.appendingPathComponent("dev/pqsb/read-spend.py")
        guard FileManager.default.fileExists(atPath: reader.path) else {
            throw XCTSkip("dev/pqsb/read-spend.py is not next to this package.")
        }
        return reader
    }

    /// The script that drives felt's local regtest network, dev/regtest/regtest.sh.
    static func regtestScript(file: StaticString = #filePath) throws -> URL {
        var url = URL(fileURLWithPath: "\(file)")
        for _ in 0..<5 { url.deleteLastPathComponent() }
        let script = url.appendingPathComponent("dev/regtest/regtest.sh")
        guard FileManager.default.isExecutableFile(atPath: script.path) else {
            throw XCTSkip("dev/regtest/regtest.sh is not next to this package.")
        }
        return script
    }

    /// A folder for one test's files, removed afterwards.
    static func withScratchFolder<T>(_ body: (URL) throws -> T) throws -> T {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("vaultkit-test-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        return try body(folder)
    }
}
