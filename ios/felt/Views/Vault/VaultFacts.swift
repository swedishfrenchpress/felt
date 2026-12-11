import SwiftUI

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
    /// matters to them.
    static let beforeFirstUse: [VaultFact] = [
        VaultFact(
            slot: "fee",
            mark: .text("7×"),
            title: "Moving back costs more",
            detail: "About seven ordinary payments' worth of network fee."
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
            title: "Experimental (Level 80)",
            detail: "Espresso's default: 1 in 2⁸⁰ per try while your spend waits for a block. Still new and unaudited, so only use an amount you could lose."
        ),
    ]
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
                        Text(fact.detail)
                            .cashuText(.metadata)
                            .foregroundStyle(.secondary)
                            .fixedSize(horizontal: false, vertical: true)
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
