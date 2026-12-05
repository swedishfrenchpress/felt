import Foundation

/// What the home balance shows. Tapping it steps through bitcoin, fiat,
/// hidden, skipping fiat when there is no fiat line to show.
enum HomeBalanceStep: Equatable {
    case bitcoin
    case fiat
    case hidden
}

enum HomeBalanceCycle {
    static let hiddenLabel = "Balance hidden"

    /// The step on screen. Fiat comes from the effective primary, not the
    /// stored preference, so a price that drops out reads as the bitcoin step
    /// and the next tap hides rather than landing on a fiat line that isn't
    /// there.
    static func current(isHidden: Bool, effectivePrimary: AmountDisplayPrimary) -> HomeBalanceStep {
        if isHidden { return .hidden }
        return effectivePrimary == .fiat ? .fiat : .bitcoin
    }

    static func next(after step: HomeBalanceStep, hasFiat: Bool) -> HomeBalanceStep {
        switch step {
        case .bitcoin: hasFiat ? .fiat : .hidden
        case .fiat: .hidden
        case .hidden: .bitcoin
        }
    }

    /// The settings a step writes. Hiding keeps the stored primary; showing
    /// again always lands on bitcoin.
    static func settings(
        for step: HomeBalanceStep,
        keeping primary: AmountDisplayPrimary
    ) -> (primary: AmountDisplayPrimary, hidden: Bool) {
        switch step {
        case .bitcoin: (.sats, false)
        case .fiat: (.fiat, false)
        case .hidden: (primary, true)
        }
    }

    /// What the next tap does, phrased for "Double tap to …" and the named
    /// accessibility action.
    static func actionPhrase(for next: HomeBalanceStep, fiatText: String?) -> String {
        switch next {
        case .hidden: "hide balance"
        case .fiat: "make \(fiatText ?? "fiat") primary"
        case .bitcoin: "show balance in bitcoin"
        }
    }
}
