import Foundation
import VaultKit

/// What the quantum vault is doing, as the screens draw it.
///
/// One vault at a time, and each is used once: everything moves in together
/// and out together. felt makes a new vault for the next time.
struct VaultStatus: Equatable {
    enum Stage: Equatable {
        /// The payment in is sent and waiting for a block.
        case movingIn
        /// The payment in is in a block: the bitcoin sits behind the vault's script.
        case protected
        /// The phone is looking for the one transaction that opens the vault.
        case opening(tries: UInt64)
        /// The spend is found and kept, and is being handed to the network.
        /// Not yet on its way: it may never leave the phone.
        case sending
        /// The vault's spend is sent and waiting for a block.
        case movingOut
        /// The spend is in a block and the bitcoin is back in the wallet.
        case movedOut
    }

    /// The payment the vault is waiting on a block for: the one moving bitcoin
    /// in, or the vault's own spend moving it back.
    struct Payment: Equatable {
        /// Its transaction ID.
        var id: String
        var sentAt: Date
        /// What it paid in network fees, in sat. Zero when not known.
        var fee: UInt64
        /// How long a payment at that fee usually waits for its block, when
        /// it can be told from the fees others are paying.
        var usualWait: TimeInterval?
    }

    var stage: Stage
    /// Set while the vault waits on a block.
    var payment: Payment?
    /// The transaction that opened the vault, once there is one.
    var spendID: String?
    /// What the vault holds, in sat.
    var amount: UInt64
    /// What moving out costs, in sat. The vault's spend is about seven times
    /// the size of an ordinary payment.
    var fee: UInt64
    var address: String
    /// The vault's PQSB security level, fixed when the vault was funded.
    var level: VaultLevel = .level72
    /// The tries the search for the vault's spend takes on average, and the
    /// odds against someone else reusing its secrets, as a power of two.
    var expectedTries: Double = 0
    var forgeryBits: Double = 0
    /// Tries already searched and saved in a checkpoint for a paused unlock.
    var pausedTries: UInt64?
    /// The height of the block that took the bitcoin in, once there is one.
    var inHeight: UInt32?
    /// The height of the block that took the vault's spend, once there is one.
    var outHeight: UInt32?

    /// What comes back to the wallet.
    var received: UInt64 { amount > fee ? amount - fee : 0 }

    /// The vault as the block confirmation card tells it.
    var confirmationStory: BlockConfirmation.Story {
        let stage: BlockConfirmation.Vault.Stage
        var tries: UInt64 = 0
        switch self.stage {
        case .movingIn: stage = .movingIn
        case .protected: stage = .protected
        case .opening(let count): stage = .searching; tries = count
        case .sending: stage = .sending
        case .movingOut: stage = .movingOut
        case .movedOut: stage = .movedOut
        }
        return .vault(BlockConfirmation.Vault(
            stage: stage, sentAt: payment?.sentAt, expectedWait: payment?.usualWait,
            inHeight: inHeight, outHeight: outHeight, tries: tries, expectedTries: expectedTries,
            amount: self.stage == .movingOut || self.stage == .sending ? received : amount
        ))
    }
}

/// The search for the vault's spend as its screen draws it: the pieces each
/// search thread has gone through, one thread for each of the phone's cores,
/// and the thread that found the spend once it is in hand.
struct VaultSearchBoard: Equatable {
    /// Tries in one piece: VaultKit cuts the search into pieces of 2^18.
    static let pieceSize: UInt64 = 1 << 18

    /// One search, from the moment it starts: its screen opens on a new one.
    var id = UUID()
    /// The vault's level: level 72 uses 6-core lanes, level 80 uses the two-tier board.
    var level: VaultLevel = .level72
    /// Average tries for this level (256 × 14.5M at level 80).
    var expectedTries: Double = VaultLevel.level72.expectedTries
    /// Pieces gone through in vain in this run, by thread.
    var lanes: [Int]
    /// Tries completed in this run.
    var tries: UInt64 = 0
    /// Tries already completed before this run (from a saved checkpoint).
    var resumedFrom: UInt64 = 0
    /// Seconds elapsed in this run.
    var elapsed: TimeInterval = 0
    /// Seconds elapsed in earlier runs before pausing.
    var priorElapsed: TimeInterval = 0
    /// Live measured speed in this run, in tries per second.
    var triesPerSecond: Double = 0
    /// The thread whose piece held the spend. Set only once the spend is found and checked.
    var foundBy: Int?

    var isFound: Bool { foundBy != nil }
    var totalTries: UInt64 { resumedFrom + tries }
    var totalElapsed: TimeInterval { priorElapsed + elapsed }

    /// A search about to start on every core.
    static func starting(
        level: VaultLevel = .level72,
        resumedFrom: UInt64 = 0,
        priorElapsed: TimeInterval = 0,
        threads: Int = ProcessInfo.processInfo.activeProcessorCount
    ) -> VaultSearchBoard {
        VaultSearchBoard(
            level: level,
            expectedTries: level.expectedTries,
            lanes: Array(repeating: 0, count: max(1, threads)),
            resumedFrom: resumedFrom,
            priorElapsed: priorElapsed
        )
    }
}
