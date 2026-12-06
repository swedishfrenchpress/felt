import Foundation

/// A block on the chain, as the confirmation view shows it: its height and
/// when it was mined. Nothing else about it is shown.
struct ChainBlock: Equatable, Sendable, Identifiable {
    let height: UInt32
    /// The time its miner put in it. Good to the minute, which is all it is
    /// shown to.
    let time: Date

    var id: UInt32 { height }

    /// Reads an Esplora server's answer to `GET /blocks`: the newest blocks,
    /// newest first. Anything else in each entry is ignored. The answer is
    /// put in height order, newest first, whatever order it came in.
    static func decodeEsploraBlocks(_ data: Data) throws -> [ChainBlock] {
        struct Entry: Decodable {
            let height: UInt32
            let timestamp: TimeInterval
        }
        let entries = try JSONDecoder().decode([Entry].self, from: data)
        var seen = Set<UInt32>()
        return entries
            .filter { seen.insert($0.height).inserted }
            .map { ChainBlock(height: $0.height, time: Date(timeIntervalSince1970: $0.timestamp)) }
            .sorted { $0.height > $1.height }
    }
}
