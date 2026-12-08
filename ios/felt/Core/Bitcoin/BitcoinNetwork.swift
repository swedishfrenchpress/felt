import BitcoinDevKit
import Foundation

/// The chain the wallet lives on: Bitcoin, or Signet or a local Regtest, whose
/// coins are worth nothing. Every build can switch between them in Settings.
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
        // Blockstream's server first: mempool.space turns away a wallet that
        // asks about many addresses at once, and from some networks it is slow
        // to connect to at all. It is the backup instead.
        case .bitcoin: "https://blockstream.info/api"
        case .signet: "https://mempool.space/signet/api"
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
        case .signet: "https://blockstream.info/signet/api"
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
            [PublicServer(name: "mempool.space", url: "https://mempool.space/signet/api"),
             PublicServer(name: "blockstream.info", url: "https://blockstream.info/signet/api")]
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

    /// The genesis block hash for this chain, used to verify servers without
    /// scanning the wallet's full checkpoint list.
    var genesisHash: String {
        switch self {
        case .bitcoin: "000000000019d6689c085ae165831e934ff763ae46a2a6c172b3f1b60a8ce26f"
        case .signet: "00000008819873e925422c1ff0f99f7cc9bbb232af63a077a480a3633bee1ef6"
        case .regtest: "0f9188f13cb7b2c71f2a335e3a4fc328bf5beb436012afca590b1a11466e2206"
        }
    }

    /// Standard Bitcoin P2P port for this chain.
    var defaultPeerPort: UInt16 {
        switch self {
        case .bitcoin: 8333
        case .signet: 38333
        case .regtest: 18444
        }
    }

    /// The default P2P node for Private sync when the user has not set one.
    /// Bitcoin and Signet use DNS discovery (`nil`); Regtest has no seeds and
    /// defaults to the local node.
    var defaultPeer: PeerAddress? {
        switch self {
        case .bitcoin, .signet: nil
        case .regtest: PeerAddress(host: "127.0.0.1", port: defaultPeerPort)
        }
    }

    /// The networks the Network setting offers: all of them, in every build.
    static var available: [BitcoinNetwork] { allCases }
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
