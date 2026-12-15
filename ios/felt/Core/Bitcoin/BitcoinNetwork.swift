import BitcoinDevKit
import Foundation

/// The chain the wallet lives on: Bitcoin, or a test network whose coins are
/// worth nothing: Signet, SHRINCSnet or a local Regtest. Settings offers the
/// ones in `available`.
enum BitcoinNetwork: String, CaseIterable, Codable, Identifiable, Sendable {
    case bitcoin
    case signet
    case regtest
    /// A custom signet, run by a third party, where post-quantum soft-fork
    /// proposals are live: P2MR outputs (`tb1z`) checked with SHRINCS
    /// signatures. Its first block is Signet's, and its addresses are spelled
    /// like Signet's. Offered only in debug builds: its consensus code is
    /// unreviewed and the chain may be reset.
    case shrincsnet

    var id: String { rawValue }

    /// The name shown in the Network setting.
    var displayName: String {
        switch self {
        case .bitcoin: "Bitcoin"
        case .signet: "Signet"
        case .regtest: "Regtest"
        case .shrincsnet: "SHRINCSnet"
        }
    }

    /// A public signet: test coins, public servers and a faucet, and the
    /// test-network mark in every top bar.
    var isSignet: Bool {
        self == .signet || self == .shrincsnet
    }

    /// Whether felt's vault is offered. SHRINCSnet is for SHRINCS locks, which
    /// felt does not build yet, so it has no vault.
    var hasVault: Bool {
        self != .shrincsnet
    }

    var bdkNetwork: Network {
        switch self {
        case .bitcoin: .bitcoin
        case .signet, .shrincsnet: .signet
        case .regtest: .regtest
        }
    }

    /// About how often a block comes, on average: ten minutes, except on
    /// SHRINCSnet, whose signet is set to a block every two and a half.
    /// Countdowns, fee speeds and late payments are all counted in it.
    var blockInterval: TimeInterval {
        self == .shrincsnet ? 150 : 600
    }

    /// Whether the Server screen is offered. SHRINCSnet has one server, its
    /// own: Signet's servers share its first block, so felt could not tell a
    /// wrong one by its answers, and no one else runs one.
    var allowsCustomServer: Bool {
        self != .shrincsnet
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
        // The network's own explorer. It has no `/fee-estimates`; the
        // wallet falls back to its `/v1/fees/precise`.
        case .shrincsnet: "https://mempool.shrincsnet.com/api"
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
        case .regtest, .shrincsnet: nil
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
        case .shrincsnet:
            [PublicServer(name: "mempool.shrincsnet.com", url: "https://mempool.shrincsnet.com/api")]
        }
    }

    /// mempool.space for this network, or SHRINCSnet's own copy of it. A
    /// local Regtest has no public explorer.
    private var explorerBaseURL: String? {
        switch self {
        case .bitcoin: "https://mempool.space"
        case .signet: "https://mempool.space/signet"
        case .regtest: nil
        case .shrincsnet: "https://mempool.shrincsnet.com"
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
    /// the Mac as localhost. On a phone it could never connect. SHRINCSnet is
    /// in every debug build, on a phone too, and never in a release build.
    static var available: [BitcoinNetwork] {
        var networks: [BitcoinNetwork] = [.bitcoin, .signet]
        if offersSHRINCSnet { networks.append(.shrincsnet) }
        if offersRegtest { networks.append(.regtest) }
        return networks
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

    /// Whether this build offers SHRINCSnet. A wallet left on SHRINCSnet by a
    /// debug build opens on Bitcoin in a release build.
    static var offersSHRINCSnet: Bool {
        #if DEBUG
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
