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
    /// While the copy reading runs, when it started: each group lights in turn,
    /// a soft fill behind it and its ink at full strength, then settles back.
    var readingStart: Date? = nil
    /// The mono role the address is set in: the display size under a code,
    /// a smaller one where it sits beside the recipient's mark on the Send tab.
    var role: CashuTextRole = .monoDisplay

    static let groupSize = 4
    /// Groups per line, widest first. The first that fits the width is used.
    static let groupsPerLineChoices = [6, 5, 4, 3]
    private static let narrowestGroupsPerLine = 2

    var body: some View {
        // The clock runs only while the address is being read.
        TimelineView(.animation(paused: readingStart == nil)) { context in
            let elapsed = readingStart.map { context.date.timeIntervalSince($0) }
            ViewThatFits(in: .horizontal) {
                ForEach(Self.groupsPerLineChoices, id: \.self) { count in
                    block(groupsPerLine: count, elapsed: elapsed)
                        .fixedSize(horizontal: true, vertical: false)
                }
                block(groupsPerLine: Self.narrowestGroupsPerLine, elapsed: elapsed)
            }
        }
    }

    private func block(groupsPerLine: Int, elapsed: TimeInterval?) -> some View {
        let rows = Self.rows(of: address, groupsPerLine: groupsPerLine)
        return VStack(alignment: .leading, spacing: 6) {
            ForEach(rows.indices, id: \.self) { row in
                let lifts = rows[row].indices.map { position in
                    elapsed.map {
                        FeltMotion.CopyReading.groupLift(at: $0, group: row * groupsPerLine + position)
                    } ?? 0
                }
                line(rows[row], lifts: lifts)
                    .cashuText(role)
                    .background(alignment: .topLeading) {
                        if lifts.contains(where: { $0 > 0 }) {
                            highlights(rows[row], lifts: lifts)
                        }
                    }
            }
        }
    }

    private func line(_ groups: [Group], lifts: [Double]) -> Text {
        groups.enumerated().reduce(Text("")) { text, entry in
            let lift = lifts[entry.offset]
            // A quiet group comes up to full ink while it is read.
            let style: AnyShapeStyle = entry.element.isEmphasized
                ? AnyShapeStyle(.primary)
                : lift > 0 ? AnyShapeStyle(Color.primary.opacity(0.6 + 0.4 * lift)) : AnyShapeStyle(.secondary)
            let group = Text(entry.element.text).foregroundStyle(style)
            return entry.offset == 0 ? group : text + Text(" ") + group
        }
    }

    /// The soft fill behind each group being read. The address is monospaced,
    /// so a group's place on its line is its character count times the line's
    /// width per character.
    private func highlights(_ groups: [Group], lifts: [Double]) -> some View {
        let characters = groups.reduce(0) { $0 + $1.text.count } + max(groups.count - 1, 0)
        return GeometryReader { proxy in
            let advance = proxy.size.width / CGFloat(max(characters, 1))
            ForEach(groups.indices, id: \.self) { position in
                RoundedRectangle(cornerRadius: 6, style: .continuous)
                    .fill(Color(.tertiarySystemFill).opacity(lifts[position]))
                    .frame(width: CGFloat(groups[position].text.count) * advance + 8, height: proxy.size.height + 2)
                    .offset(x: CGFloat(position * (Self.groupSize + 1)) * advance - 4, y: -1)
            }
        }
        .accessibilityHidden(true)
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
