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
        /// The vault's spend is sent and waiting for a block.
        case movingOut
        /// The spend is in a block and the bitcoin is back in the wallet.
        case movedOut
    }

    var stage: Stage
    /// What the vault holds, in sat.
    var amount: UInt64
    /// What moving out costs, in sat. The vault's spend is about seven times
    /// the size of an ordinary payment.
    var fee: UInt64
    var address: String
    var movedIn: Date?

    /// What comes back to the wallet.
    var received: UInt64 { amount > fee ? amount - fee : 0 }

    /// The vault's own journey: moved in, protected, moved out.
    var lifeStop: Int {
        switch stage {
        case .movingIn: 0
        case .protected: 1
        case .opening, .movingOut: 2
        case .movedOut: 3
        }
    }

    /// The way out: searching, confirming, in the wallet.
    var openingStop: Int {
        switch stage {
        case .movingIn, .protected, .opening: 0
        case .movingOut: 1
        case .movedOut: 3
        }
    }
}
