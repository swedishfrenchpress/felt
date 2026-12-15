import SwiftUI

/// One step on a `RailAccordion`.
struct RailStep: Identifiable {
    enum Mark: Equatable {
        /// Still to come: a faint cell, a grey title, an empty line.
        case future
        /// Under way: four small cells lighting in turn.
        case running
        case done
        /// Did not pass: a red cell and a red line.
        case failed
    }

    /// Whose step it is, as a small mark before its line, in the line's grey.
    enum Credit {
        case espresso
        /// SHRINCSnet's own tools: its mark's cyan-blue cell.
        case shrincsnet
    }

    struct Action {
        let title: String
        let identifier: String
        var isBusy = false
        let run: () -> Void
    }

    let id: String
    var title: String
    var mark: Mark
    /// Done, it lights the found colour: the step that confirms the thing.
    var lights = false
    /// How long it has run, or took. Empty when not known.
    var time = ""
    /// When it happened, by the clock, small under the time: when a done
    /// step landed, or "since" when a running one began. Empty when not seen.
    var stamp = ""
    var line: String?
    var credit: Credit?
    /// Small cells beside the title that light as checks land.
    var ticks: (count: Int, lit: Int)?
    /// Said after the title by VoiceOver: where the step is.
    var spoken = ""
    /// A text button under the line, such as Look again.
    var action: Action?
}

/// felt's accordion for an explainer that something outside the app checks:
/// a rail of steps, drawn whole from the start, that fills in.
///
/// While the thing is under way the card is open and its steps fill in; once
/// it is settled the card folds to its title and one line, and a tap on the
/// title opens it again, with whatever else there is to read under the rail.
/// The surface (a brand's glow and tint) is the caller's. Espresso's check
/// is drawn with it (DESIGN.md, "Rail accordions").
struct RailAccordion<Surface: View, Extras: View>: View {
    let title: String
    /// Settled: the line under the title, and the card can fold.
    let settled: Bool
    let folded: Bool
    var settledLine: String?
    var settledPassed = true
    /// The running total on the right while not settled, if one is known.
    var total: ((Date) -> String)?
    /// Whether anything on the rail counts time, so it is redrawn each second.
    var ticking = false
    let steps: (Date) -> [RailStep]
    var footnote: String?
    var footnoteSpoken: String?
    var identifier: String
    let onToggle: () -> Void
    @ViewBuilder let surface: Surface
    @ViewBuilder let extras: Extras

    @Environment(\.feltTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            header
            if !folded {
                VStack(alignment: .leading, spacing: 0) {
                    rail
                    if let footnote {
                        Text(footnote)
                            .feltText(.metadata)
                            .foregroundStyle(.secondary)
                            .fixedSize(horizontal: false, vertical: true)
                            .padding(.top, 16)
                            .accessibilityLabel(footnoteSpoken ?? footnote)
                    }
                    if settled {
                        extras
                            .padding(.top, 14)
                    }
                }
                .padding(.horizontal, 16)
                .padding(.bottom, 18)
                .transition(.opacity)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background { surface }
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(identifier)
    }

    // MARK: - Header

    private var header: some View {
        Button {
            guard settled else { return }
            HapticFeedback.selection()
            onToggle()
        } label: {
            HStack(spacing: 12) {
                if settled {
                    theme.cell(in: CGRect(x: 0, y: 0, width: 12, height: 12))
                        .fill(settledPassed ? theme.found : Color.red)
                        .frame(width: 12, height: 12)
                        .frame(width: 22, height: 22)
                        .transition(.opacity.combined(with: .scale(scale: 0.9)))
                        .accessibilityHidden(true)
                }
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.body.weight(.medium))
                        .foregroundStyle(.primary)
                    if settled, let settledLine {
                        Text(settledLine)
                            .feltText(.metadata)
                            .monospacedDigit()
                            .foregroundStyle(settledPassed ? AnyShapeStyle(.secondary) : AnyShapeStyle(Color.red))
                            .fixedSize(horizontal: false, vertical: true)
                            .transition(.opacity)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                if settled {
                    Image(systemName: reduceMotion && !folded ? "chevron.up" : "chevron.down")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .rotationEffect(.degrees(!reduceMotion && !folded ? 180 : 0))
                        .transition(.opacity)
                        .accessibilityHidden(true)
                } else if let total {
                    TimelineView(.periodic(from: .now, by: 1)) { context in
                        Text(total(context.date))
                            .font(.subheadline)
                            .monospacedDigit()
                            .foregroundStyle(.secondary)
                    }
                    .transition(.opacity)
                    .accessibilityHidden(true)
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 14)
            .frame(minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(RailPressStyle(enabled: settled))
        .accessibilityElement(children: .combine)
        .accessibilityValue(settled ? (folded ? "Collapsed" : "Expanded") : "")
        .accessibilityHint(settled ? (folded ? "Shows each step" : "Hides the steps") : "")
        .accessibilityAddTraits(settled ? .isButton : [])
        .accessibilityIdentifier(identifier + "-header")
    }

    // MARK: - The rail

    private var rail: some View {
        TimelineView(.periodic(from: .now, by: ticking ? 1 : 3_600)) { context in
            let steps = steps(context.date)
            VStack(alignment: .leading, spacing: 0) {
                ForEach(Array(steps.enumerated()), id: \.element.id) { index, step in
                    row(step, isLast: index == steps.count - 1)
                }
            }
        }
        .padding(.top, 2)
    }

    private func row(_ step: RailStep, isLast: Bool) -> some View {
        HStack(alignment: .top, spacing: 12) {
            VStack(spacing: 0) {
                RailNode(mark: step.mark, lights: step.lights)
                    .frame(height: 20)
                if !isLast {
                    RailSegment(
                        filled: step.mark == .done || step.mark == .failed,
                        lights: step.lights && step.mark == .done
                    )
                    .padding(.top, 3)
                    .padding(.bottom, -1)
                }
            }
            .frame(width: 16)

            VStack(alignment: .leading, spacing: 2) {
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    Text(step.title)
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(step.mark == .future ? AnyShapeStyle(.tertiary) : AnyShapeStyle(.primary))
                        .fixedSize(horizontal: false, vertical: true)
                    if let ticks = step.ticks {
                        RailTicks(count: ticks.count, lit: ticks.lit)
                            .transition(.opacity)
                    }
                    Spacer(minLength: 8)
                    Text(step.time)
                        .font(.subheadline)
                        .monospacedDigit()
                        .foregroundStyle(.secondary)
                        .fixedSize()
                }
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    line(step)
                    if !step.stamp.isEmpty {
                        Spacer(minLength: 8)
                        Text(step.stamp)
                            .feltText(.caption)
                            .monospacedDigit()
                            .foregroundStyle(.tertiary)
                            .lineLimit(1)
                            .fixedSize()
                            .transition(.opacity)
                    }
                }
                if let action = step.action {
                    HStack(spacing: 10) {
                        Button(action.title, action: action.run)
                            .textLinkButton()
                            .disabled(action.isBusy)
                            .accessibilityIdentifier(action.identifier)
                        if action.isBusy {
                            RunningCells(reduceMotion: reduceMotion)
                                .accessibilityHidden(true)
                        }
                    }
                    .padding(.top, 2)
                }
            }
            .padding(.bottom, isLast ? 0 : 14)
        }
        .fixedSize(horizontal: false, vertical: true)
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: step.mark)
        .accessibilityElement(children: step.action == nil ? .ignore : .contain)
        .accessibilityLabel(step.title)
        .accessibilityValue(step.stamp.isEmpty ? step.spoken : step.spoken + ". " + step.stamp)
    }

    /// The step's line, credited: a maker's mark before it, drawn in the line's
    /// own grey. A step still to come keeps the line's height empty, so the
    /// rail's pitch never changes.
    private func line(_ step: RailStep) -> some View {
        HStack(spacing: 5) {
            if step.line != nil, let credit = step.credit {
                Group {
                    switch credit {
                    case .espresso: EspressoMark()
                    case .shrincsnet:
                        RoundedRectangle(cornerRadius: 11 * 0.28, style: .continuous)
                            .fill(SignetMark.shrincsnetColor)
                            .padding(1.5)
                    }
                }
                .frame(width: 11, height: 11)
                .accessibilityHidden(true)
            }
            Text(step.line ?? " ")
                .contentTransition(.opacity)
                .fixedSize(horizontal: false, vertical: true)
        }
        .feltText(.metadata)
        .monospacedDigit()
        .foregroundStyle(step.mark == .failed ? AnyShapeStyle(Color.red) : AnyShapeStyle(.secondary))
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: step.line)
    }
}

/// The clock times on a rail: to the second, since its early steps land
/// seconds apart, with the date in front when it is not today.
enum RailStamp {
    static func text(_ date: Date, withDate: Bool) -> String {
        withDate
            ? date.formatted(.dateTime.day().month(.abbreviated).hour().minute().second())
            : date.formatted(.dateTime.hour().minute().second())
    }

    /// Stamps a rail's steps: the first one that has a time carries the date
    /// too when the move was not today, so the rest can be read from it.
    static func stamps(_ moments: [(date: Date, since: Bool)?]) -> [String] {
        let first = moments.compactMap { $0 }.first
        let needsDate = first.map { !Calendar.current.isDateInToday($0.date) } ?? false
        var dated = false
        return moments.map { moment in
            guard let moment else { return "" }
            let withDate = needsDate && !dated
            dated = true
            let time = text(moment.date, withDate: withDate)
            return moment.since ? "since \(time)" : time
        }
    }

    /// "done at 15:55", or "done 9 Dec at 15:55" another day.
    static func doneAt(_ date: Date) -> String {
        let time = date.formatted(.dateTime.hour().minute())
        guard !Calendar.current.isDateInToday(date) else { return "done at \(time)" }
        return "done \(date.formatted(.dateTime.day().month(.abbreviated))) at \(time)"
    }
}

/// A list of checks under a settled rail, each a small cell and its words:
/// lit for passed, red for not, faint for not yet checked. Not an icon in a
/// circle.
struct RailCheckList: View {
    struct Item: Identifiable {
        let id: String
        let title: String
        let detail: String?
        /// Nil: not checked yet.
        let passed: Bool?
    }

    let items: [Item]
    @Environment(\.feltTheme) private var theme

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            ForEach(items) { item in
                HStack(alignment: .firstTextBaseline, spacing: 12) {
                    theme.cell(in: CGRect(x: 0, y: 0, width: 8, height: 8))
                        .fill(fill(item.passed))
                        .frame(width: 8, height: 8)
                        .frame(width: 16)
                        .alignmentGuide(.firstTextBaseline) { $0[.bottom] - 1 }
                    VStack(alignment: .leading, spacing: 2) {
                        Text(item.title)
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(item.passed == nil ? AnyShapeStyle(.secondary) : AnyShapeStyle(.primary))
                        if let detail = item.detail {
                            Text(detail)
                                .feltText(.metadata)
                                .foregroundStyle(.secondary)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                }
                .accessibilityElement(children: .combine)
                .accessibilityValue(item.passed.map { $0 ? "Passed" : "Did not pass" } ?? "Not checked yet")
            }
        }
    }

    private func fill(_ passed: Bool?) -> Color {
        switch passed {
        case .some(true): Color.primary.opacity(0.82)
        case .some(false): .red
        case .none: Color.primary.opacity(0.12)
        }
    }
}

// MARK: - The rail's parts

/// A step's cell on the rail.
private struct RailNode: View {
    let mark: RailStep.Mark
    let lights: Bool

    @Environment(\.feltTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        ZStack {
            theme.cell(in: CGRect(x: 0, y: 0, width: 10, height: 10))
                .fill(fill)
                .frame(width: 10, height: 10)
                .opacity(mark == .running ? 0 : 1)
            if mark == .running {
                RunningCells(reduceMotion: reduceMotion)
                    .transition(.opacity)
            }
        }
        .frame(width: 10, height: 10)
        .animation(FeltMotion.crossFade, value: mark)
        .accessibilityHidden(true)
    }

    private var fill: Color {
        switch mark {
        case .future, .running: Color.primary.opacity(0.12)
        case .done: lights ? theme.found : Color.primary.opacity(0.82)
        case .failed: .red
        }
    }
}

/// Four small cells lighting in turn, round the square: the mark for
/// something under way, in the vault's own cell language, not a spinner.
/// Drawn only when a cell changes, a quarter of a second apart; five times
/// slower under Reduce Motion.
struct RunningCells: View {
    let reduceMotion: Bool
    @Environment(\.feltTheme) private var theme

    private static let order = [0, 1, 3, 2]

    var body: some View {
        let beat = reduceMotion ? 1.2 : 0.24
        TimelineView(.periodic(from: .now, by: beat)) { context in
            let tick = Int(max(0, context.date.timeIntervalSinceReferenceDate / beat))
            let lit = Self.order[tick % 4]
            VStack(spacing: 2) {
                ForEach(0..<2, id: \.self) { row in
                    HStack(spacing: 2) {
                        ForEach(0..<2, id: \.self) { column in
                            theme.cell(in: CGRect(x: 0, y: 0, width: 4, height: 4))
                                .fill(Color.primary.opacity(row * 2 + column == lit ? 0.78 : 0.16))
                                .frame(width: 4, height: 4)
                        }
                    }
                }
            }
        }
        .frame(width: 10, height: 10)
    }
}

/// The stretch of rail under a step, filled from the top once the step is done.
private struct RailSegment: View {
    let filled: Bool
    let lights: Bool
    @Environment(\.feltTheme) private var theme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        RoundedRectangle(cornerRadius: 1)
            .fill(Color.primary.opacity(0.1))
            .overlay(alignment: .top) {
                RoundedRectangle(cornerRadius: 1)
                    .fill(lights ? theme.found.opacity(0.7) : Color.primary.opacity(0.5))
                    .scaleEffect(x: 1, y: filled || reduceMotion ? 1 : 0.001, anchor: .top)
                    .opacity(filled ? 1 : 0)
            }
            .frame(width: 2)
            .frame(maxHeight: .infinity)
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.railFill, value: filled)
            .accessibilityHidden(true)
    }
}

/// Small cells beside a step's title, lighting as its checks land.
private struct RailTicks: View {
    let count: Int
    let lit: Int
    @Environment(\.feltTheme) private var theme

    var body: some View {
        HStack(spacing: 3) {
            ForEach(0..<count, id: \.self) { index in
                theme.cell(in: CGRect(x: 0, y: 0, width: 6, height: 6))
                    .fill(Color.primary.opacity(index < lit ? 0.82 : 0.12))
                    .frame(width: 6, height: 6)
            }
        }
        .accessibilityHidden(true)
    }
}

/// The header's press: a dim while held, and nothing before the card can open.
private struct RailPressStyle: ButtonStyle {
    let enabled: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .opacity(enabled && configuration.isPressed ? 0.6 : 1)
            .animation(reduceMotion ? nil : FeltMotion.press(isPressed: configuration.isPressed), value: configuration.isPressed)
    }
}

/// A plain-text link under a settled rail: primary ink, no underline, a full
/// row to tap.
struct RailLink: View {
    let title: String
    let url: URL
    var hint: String?
    var identifier: String

    var body: some View {
        Link(destination: url) {
            Text(title)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.primary)
                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                .contentShape(Rectangle())
        }
        .buttonStyle(RailPressStyle(enabled: true))
        .accessibilityHint(hint ?? "")
        .accessibilityIdentifier(identifier)
    }
}
