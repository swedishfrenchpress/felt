import SwiftUI
import VaultKit

/// One thing to know before using the vault: a small mark, a title and a line.
struct VaultFact: Identifiable {
    enum Mark {
        case text(String)
        case symbol(String)
    }

    var slot: String? = nil
    let mark: Mark
    let title: String
    let detail: String

    var id: String { slot ?? title }

    /// What a person has to know before the first time, in the order it
    /// matters to them, tailored to the chosen security level.
    static func beforeFirstUse(level: VaultLevel) -> [VaultFact] {
        switch level {
        case .level80:
            [
                VaultFact(
                    slot: "fee",
                    mark: .text("7×"),
                    title: "Moving back costs more",
                    detail: "About seven ordinary payments' worth of network fee. Same at every level."
                ),
                VaultFact(
                    slot: "time",
                    mark: .symbol("clock"),
                    title: "Moving back takes minutes",
                    detail: "Your iPhone tries about 3.7 billion transactions on average until nine of the vault's 79 secrets fit. You can pause and resume."
                ),
                VaultFact(
                    slot: "level",
                    mark: .symbol("exclamationmark"),
                    title: "Experimental · Level 80",
                    detail: "Espresso's default: 256× harder to forge per try (1 in 2⁸⁰) while your spend waits for a block. Still new and unaudited — only use an amount you could lose."
                ),
            ]
        case .level64, .level72:
            [
                VaultFact(
                    slot: "fee",
                    mark: .text("7×"),
                    title: "Moving back costs more",
                    detail: "About seven ordinary payments' worth of network fee. Same at every level."
                ),
                VaultFact(
                    slot: "time",
                    mark: .symbol("clock"),
                    title: "Moving back takes seconds",
                    detail: "Your iPhone tries about 14.5 million transactions on average until nine of the vault's 79 secrets fit."
                ),
                VaultFact(
                    slot: "level",
                    mark: .symbol("exclamationmark"),
                    title: "Experimental · Level 72",
                    detail: "New and unaudited, and lighter than Espresso's default (1 in 2⁷² per try while your spend waits for a block), so opening takes seconds. Only use an amount you could lose."
                ),
            ]
        }
    }

    /// Default facts for level 72.
    static let beforeFirstUse: [VaultFact] = beforeFirstUse(level: .level72)
}

/// The facts as rows, in the shape of the Wallet tab's activity rows.
struct VaultFactList: View {
    let facts: [VaultFact]

    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            ForEach(facts) { fact in
                HStack(alignment: .top, spacing: 14) {
                    VaultMark(mark: fact.mark)
                    VStack(alignment: .leading, spacing: 3) {
                        Text(fact.title)
                            .font(.body.weight(.medium))
                            .contentTransition(.opacity)
                        Text(fact.detail)
                            .cashuText(.metadata)
                            .foregroundStyle(.secondary)
                            .fixedSize(horizontal: false, vertical: true)
                            .contentTransition(.opacity)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .accessibilityElement(children: .combine)
            }
        }
    }
}

/// The round mark that leads a vault row, sized like a transaction's icon.
struct VaultMark: View {
    var mark: VaultFact.Mark = .symbol("lock")
    var size: CGFloat = 36

    var body: some View {
        Group {
            switch mark {
            case .text(let text):
                Text(text)
                    .font(.footnote.weight(.semibold))
                    .monospacedDigit()
            case .symbol(let name):
                Image(systemName: name)
                    .font(size > 40 ? .title2.weight(.medium) : .body.weight(.medium))
            }
        }
        .foregroundStyle(.secondary)
        .frame(width: size, height: size)
        .background(Color(.secondarySystemFill), in: Circle())
        .accessibilityHidden(true)
    }
}
