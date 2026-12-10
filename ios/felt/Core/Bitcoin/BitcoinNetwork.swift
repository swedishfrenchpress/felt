import BitcoinDevKit
import Foundation

/// The chain the wallet lives on: Bitcoin, or Signet or a local Regtest, whose
/// coins are worth nothing. Settings offers the ones in `available`.
enum BitcoinNetwork: String, CaseIterable, Codable, Identifiable, Sendable {
    case bitcoin
    case signet
    case regtest

    var id: String { rawValue }

    /// The name shown in the Network setting.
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
        // Blockstream's server first, on both public networks: mempool.space
        // turns away a wallet that asks about many addresses at once, and
        // from some networks it is slow to connect to at all. It is the
        // backup instead. Measured on Signet in December 2026: of 40 address
        // lookups sent four at a time, mempool.space refused three, left
        // three unanswered and took 39 s; blockstream.info answered all 40
        // in 8 s.
        case .bitcoin: "https://blockstream.info/api"
        case .signet: "https://blockstream.info/signet/api"
        case .regtest: "http://localhost:3000"
        }
    }

    /// Asked in the default server's place when that one does not answer, so
    /// one company's bad evening does not leave the wallet blind. Only a
    /// wallet on the default server uses it: a server someone chose for
    /// themselves is never swapped for another.
    var backupServerURL: String? {
        switch self {
        case .bitcoin: "https://mempool.space/api"
        case .signet: "https://mempool.space/signet/api"
        case .regtest: nil
        }
    }

    /// The public servers the Server screen offers by name, the default first.
    var publicServers: [PublicServer] {
        switch self {
        case .bitcoin:
            [PublicServer(name: "blockstream.info", url: "https://blockstream.info/api"),
             PublicServer(name: "mempool.space", url: "https://mempool.space/api")]
        case .signet:
            [PublicServer(name: "blockstream.info", url: "https://blockstream.info/signet/api"),
             PublicServer(name: "mempool.space", url: "https://mempool.space/signet/api")]
        case .regtest:
            []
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

    /// The networks the Network setting offers. Bitcoin and Signet are in
    /// every build. Regtest is only in a debug build running in the Simulator:
    /// its server runs on the developer's Mac, and only the Simulator reaches
    /// the Mac as localhost. On a phone it could never connect.
    static var available: [BitcoinNetwork] {
        offersRegtest ? allCases : [.bitcoin, .signet]
    }

    /// Whether this build offers Regtest. A wallet left on Regtest by an
    /// earlier build opens on Bitcoin in one that does not.
    static var offersRegtest: Bool {
        #if DEBUG && targetEnvironment(simulator)
        true
        #else
        false
        #endif
    }
}

/// A public Esplora server, as the Server screen names it.
struct PublicServer: Equatable, Identifiable {
    let name: String
    let url: String
    var id: String { url }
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
