import Foundation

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
    /// The tries the search for the vault's spend takes on average, and the
    /// odds against someone else reusing its secrets, as a power of two.
    var expectedTries: Double = 0
    var forgeryBits: Double = 0

    /// What comes back to the wallet.
    var received: UInt64 { amount > fee ? amount - fee : 0 }

    /// The vault's own journey: moved in, protected, moved out.
    var lifeStop: Int {
        switch stage {
        case .movingIn: 0
        case .protected: 1
        case .opening, .sending, .movingOut: 2
        case .movedOut: 3
        }
    }
}
