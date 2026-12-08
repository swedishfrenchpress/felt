import Foundation

/// Everything the wallet can fail at, in the words the user sees. Errors say
/// what broke and what to try next; none of them carry a raw library message.
enum WalletError: LocalizedError, Equatable {
    case notInitialized
    case invalidMnemonic
    /// Amount plus fee is more than can be spent.
    case insufficientFunds
    /// The output would be dust.
    case amountTooSmall
    /// The server gave no fee estimates to build with.
    case feesUnavailable
    case serverUnreachable
    /// No Bitcoin peer could be reached in Private mode.
    case networkUnreachable
    /// The server answered and refused the transaction.
    case broadcastRejected
    /// A Bitcoin peer rejected the transaction in Private mode.
    case networkBroadcastRejected
    /// The payment built for the review is gone; it has to be built again.
    case reviewExpired
    case signingFailed
    case address(BitcoinRequestError)
    case storage
    case iCloudBackupMissing

    var errorDescription: String? {
        switch self {
        case .notInitialized:
            "The wallet isn't ready yet. Try again in a moment."
        case .invalidMnemonic:
            "That's not a valid seed phrase."
        case .insufficientFunds:
            "Not enough bitcoin to cover the network fee"
        case .amountTooSmall:
            "Amount is too small to send"
        case .feesUnavailable:
            "Couldn't load network fees"
        case .serverUnreachable:
            "Couldn't reach the server. Check your connection and try again."
        case .networkUnreachable:
            "Couldn't reach the Bitcoin network. Check your connection and try again."
        case .broadcastRejected:
            "The server didn't accept this payment. Nothing was sent."
        case .networkBroadcastRejected:
            "The network didn't accept this payment. Nothing was sent."
        case .reviewExpired:
            "This review is out of date. Check it and send again."
        case .signingFailed:
            "The wallet couldn't sign this payment. Try again."
        case .address(let reason):
            reason.message
        case .storage:
            "Couldn't open the wallet's storage. Restart the app and try again."
        case .iCloudBackupMissing:
            "No iCloud backup found."
        }
    }
}

extension Error {
    /// The message to show for any error a wallet action throws.
    var userFacingWalletMessage: String {
        if let walletError = self as? WalletError {
            return walletError.errorDescription ?? "Something went wrong. Try again."
        }
        if self is KeychainError {
            return "Couldn't reach the device's secure storage. Unlock your device and try again."
        }
        return "Something went wrong. Try again."
    }
}
