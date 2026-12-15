import Foundation
import VaultKit

/// One use of a vault, as the wallet's payments show it: the payment that
/// moved bitcoin in, and the vault's spend that moved it back, once there is
/// one. Kept for every vault the wallet has used, so their payments read as
/// moves to and from the vault and never as payments with someone else.
struct VaultTrip: Codable, Equatable, Sendable {
    /// The payment into the vault.
    var fundingID: String
    /// The vault's spend, from the moment the phone found it.
    var spendID: String?
    /// What the vault held, in sat.
    var held: UInt64
    var level: VaultLevel
}

/// Which half of a trip one of the wallet's payments is.
///
/// Neither half is a payment with anyone else, so neither is "received" or
/// "sent": the amount carries no sign and is never green, and a move back
/// plays no arrival (DESIGN.md, Vault moves).
enum VaultMove: Equatable, Sendable {
    /// Bitcoin moved from the wallet into the vault.
    case into(VaultTrip)
    /// The vault's spend, moving the bitcoin back to the wallet.
    case outOf(VaultTrip)

    var trip: VaultTrip {
        switch self {
        case .into(let trip), .outOf(let trip): trip
        }
    }

    var isInto: Bool {
        if case .into = self { return true }
        return false
    }

    /// The other half's transaction ID: the spend for the move in, once there
    /// is one, and the payment in for the move out.
    var otherID: String? {
        switch self {
        case .into(let trip): trip.spendID
        case .outOf(let trip): trip.fundingID
        }
    }

    /// Every trip's two halves, by transaction ID.
    static func index(_ trips: [VaultTrip]) -> [String: VaultMove] {
        var moves: [String: VaultMove] = [:]
        for trip in trips {
            moves[trip.fundingID] = .into(trip)
            if let spend = trip.spendID { moves[spend] = .outOf(trip) }
        }
        return moves
    }

    /// The trips with this one merged in: a trip is known by its payment in,
    /// and learns its spend later. Returns nil when nothing changed.
    static func noting(_ trip: VaultTrip, in trips: [VaultTrip]) -> [VaultTrip]? {
        var trips = trips
        if let at = trips.firstIndex(where: { $0.fundingID == trip.fundingID }) {
            var merged = trips[at]
            merged.spendID = trip.spendID ?? merged.spendID
            merged.held = trip.held
            merged.level = trip.level
            guard merged != trips[at] else { return nil }
            trips[at] = merged
        } else {
            trips.append(trip)
        }
        return trips
    }
}

extension WalletTransaction {
    /// The row and receipt title, for a payment that may be a vault move.
    /// One source, so a row, the receipt it opens and History's search read
    /// the same.
    func displayTitle(vaultMove: VaultMove?, quantumMove: QuantumMove? = nil) -> String {
        switch (vaultMove, quantumMove) {
        case (.into?, _): status == .pending ? "Moving into vault" : "Moved into vault"
        case (.outOf?, _): status == .pending ? "Moving out of vault" : "Moved out of vault"
        case (nil, .into?): status == .pending ? "Moving into quantum" : "Moved into quantum"
        case (nil, .outOf?): status == .pending ? "Moving out of quantum" : "Moved out of quantum"
        case (nil, nil): displayTitle
        }
    }
}
