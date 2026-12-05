import SwiftUI

/// A Bitcoin address shown whole, never cut short.
///
/// The address is split into groups of four characters, and the groups
/// alternate between the primary and the secondary text colour, so the eye can
/// keep its place while checking it against another screen. Lines hold six
/// groups; when that is too wide (large text, a narrow screen) they hold
/// fewer. The lines are aligned with each other, and the block is as wide as
/// its longest line, so a caller can centre it.
struct GroupedAddressText: View {
    let address: String

    static let groupSize = 4
    /// Groups per line, widest first. The first that fits the width is used.
    static let groupsPerLineChoices = [6, 5, 4, 3]
    private static let narrowestGroupsPerLine = 2

    var body: some View {
        ViewThatFits(in: .horizontal) {
            ForEach(Self.groupsPerLineChoices, id: \.self) { count in
                block(groupsPerLine: count)
                    .fixedSize(horizontal: true, vertical: false)
            }
            block(groupsPerLine: Self.narrowestGroupsPerLine)
        }
    }

    private func block(groupsPerLine: Int) -> some View {
        let rows = Self.rows(of: address, groupsPerLine: groupsPerLine)
        return VStack(alignment: .leading, spacing: 6) {
            ForEach(rows.indices, id: \.self) { row in
                line(rows[row])
                    .cashuText(.monoDisplay)
            }
        }
    }

    private func line(_ groups: [Group]) -> Text {
        groups.enumerated().reduce(Text("")) { text, entry in
            let group = Text(entry.element.text)
                .foregroundStyle(entry.element.isEmphasized ? .primary : .secondary)
            return entry.offset == 0 ? group : text + Text(" ") + group
        }
    }

    struct Group: Equatable {
        let text: String
        /// Every other group is drawn in the primary colour.
        let isEmphasized: Bool
    }

    /// The address cut into groups of four; the last group holds what is left.
    static func groups(of address: String) -> [Group] {
        var groups: [Group] = []
        var rest = Substring(address)
        while !rest.isEmpty {
            groups.append(Group(text: String(rest.prefix(groupSize)), isEmphasized: groups.count.isMultiple(of: 2)))
            rest = rest.dropFirst(groupSize)
        }
        return groups
    }

    /// The groups laid out in lines of `groupsPerLine`.
    static func rows(of address: String, groupsPerLine: Int) -> [[Group]] {
        let all = groups(of: address)
        guard groupsPerLine > 0 else { return [all] }
        return stride(from: 0, to: all.count, by: groupsPerLine).map {
            Array(all[$0..<min($0 + groupsPerLine, all.count)])
        }
    }
}
