import BitcoinDevKit
import Foundation

/// The chain the wallet lives on. Release builds are Bitcoin mainnet only;
/// debug builds can switch to Signet or a local Regtest.
enum BitcoinNetwork: String, CaseIterable, Codable, Identifiable, Sendable {
    case bitcoin
    case signet
    case regtest

    var id: String { rawValue }

    /// The name shown in the debug Network setting.
    var displayName: String {
        switch self {
        case .bitcoin: "Bitcoin"
        case .signet: "Signet"
        case .regtest: "Regtest"
        }
    }

    var bdkNetwork: Network {
        switch self {
        case .bitcoin: .bitcoin
        case .signet: .signet
        case .regtest: .regtest
        }
    }

    /// Mainnet keys use coin type `0'`, every other network `1'`.
    var networkKind: NetworkKind {
        self == .bitcoin ? .main : .test
    }

    /// The Esplora server asked about this network's addresses when the user
    /// has not set their own.
    var defaultServerURL: String {
        switch self {
        case .bitcoin: "https://mempool.space/api"
        case .signet: "https://mempool.space/signet/api"
        case .regtest: "http://localhost:3000"
        }
    }

    /// mempool.space for this network. A local Regtest has no public explorer.
    private var explorerBaseURL: String? {
        switch self {
        case .bitcoin: "https://mempool.space"
        case .signet: "https://mempool.space/signet"
        case .regtest: nil
        }
    }

    func transactionExplorerURL(txid: String) -> URL? {
        explorerBaseURL.flatMap { URL(string: "\($0)/tx/\(txid)") }
    }

    /// One SQLite file per network, so switching never mixes chains.
    var databaseFilename: String { "wallet-\(rawValue).sqlite" }

    /// Networks a build may run on.
    static var available: [BitcoinNetwork] {
        #if DEBUG
        allCases
        #else
        [.bitcoin]
        #endif
    }
}

/// An opaque string (address, transaction ID) cut to its first 8 and last 6
/// characters. Never widened to fill a row: the cut is the same everywhere,
/// and a tap copies the whole value.
enum OpaqueString {
    static func middleTruncated(_ value: String, prefix: Int = 8, suffix: Int = 6) -> String {
        guard value.count > prefix + suffix + 1 else { return value }
        return "\(value.prefix(prefix))…\(value.suffix(suffix))"
    }
}
