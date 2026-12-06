import SwiftUI

/// One thing to know before using the vault: a small mark, a title and a line.
struct VaultFact: Identifiable {
    enum Mark {
        case text(String)
        case symbol(String)
    }

    let mark: Mark
    let title: String
    let detail: String

    var id: String { title }

    /// What a person has to know before the first time, in the order it
    /// matters to them.
    static let beforeFirstUse: [VaultFact] = [
        VaultFact(
            mark: .text("1×"),
            title: "Each vault is used once",
            detail: "Everything moves in together and out together. felt makes a new vault each time."
        ),
        VaultFact(
            mark: .text("7×"),
            title: "Moving out costs more",
            detail: "About seven ordinary payments' worth of network fee."
        ),
        VaultFact(
            mark: .symbol("clock"),
            title: "Moving out takes a few minutes",
            detail: "Your iPhone searches for the one transaction that opens the vault."
        ),
        VaultFact(
            mark: .symbol("exclamationmark"),
            title: "Experimental",
            detail: "New and unaudited. Only use an amount you could lose."
        ),
    ]
}

/// The facts as rows, in the shape of the Wallet tab's activity rows.
struct VaultFactList: View {
    let facts: [VaultFact]

    var body: some View {
        VStack(alignment: .leading, spacing: 22) {
            ForEach(facts) { fact in
                HStack(alignment: .top, spacing: 14) {
                    VaultMark(mark: fact.mark)
                    VStack(alignment: .leading, spacing: 3) {
                        Text(fact.title)
                            .font(.body.weight(.medium))
                        Text(fact.detail)
                            .cashuText(.callout)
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
