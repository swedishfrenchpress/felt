import SwiftUI

private func easeOutCubic(_ t: Double) -> Double {
    let clamped = min(max(t, 0), 1)
    let inv = 1 - clamped
    return 1 - inv * inv * inv
}

/// Proportional witness-footprint strip comparing SHRINCS stateful, Bitcoin L1 PQSB,
/// and SHRINCS stateless fallback with a smooth `TimelineView` wave on path switch.
struct ShrincsFootprintStrip: View {
    let activePath: ShrincsPath
    var confirmed = false

    @Environment(\.feltTheme) private var theme
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var waveStart: Date?
    @State private var animating = false
    @State private var waveRun = 0

    private struct Entry: Identifiable {
        let id: String
        let label: String
        let detail: String
        let cells: Int
        let isActive: Bool
        let accent: Color
    }

    private var entries: [Entry] {
        let statefulPath: ShrincsPath = activePath.isStateless ? .stateful(leaf: 1) : activePath
        return [
            Entry(
                id: "stateful",
                label: "SHRINCS stateful",
                detail: "\(statefulPath.signatureBytes.formatted()) B",
                cells: 4,
                isActive: !activePath.isStateless,
                accent: BlockstreamPalette.blue
            ),
            Entry(
                id: "pqsb",
                label: "Bitcoin L1 PQSB",
                detail: "\(1_060.formatted()) vB",
                cells: 4,
                isActive: false,
                accent: .primary
            ),
            Entry(
                id: "stateless",
                label: "SHRINCS stateless",
                detail: "\(5_777.formatted()) B",
                cells: 20,
                isActive: activePath.isStateless,
                accent: BlockstreamPalette.teal
            ),
        ]
    }

    var body: some View {
        TimelineView(.animation(paused: !animating)) { context in
            VStack(alignment: .leading, spacing: 14) {
                ForEach(entries) { entry in
                    VStack(alignment: .leading, spacing: 6) {
                        footprintHeader(for: entry)
                        Canvas { ctx, size in
                            let pitch: CGFloat = min(10, (size.width - 7) / CGFloat(max(entry.cells - 1, 1)))
                            let cell: CGFloat = min(7, pitch * 0.72)
                            let elapsed = waveStart.map { context.date.timeIntervalSince($0) } ?? .infinity
                            for i in 0..<entry.cells {
                                let baseRect = CGRect(x: CGFloat(i) * pitch, y: 1.5, width: cell, height: cell)
                                if entry.isActive {
                                    let u = easeOutCubic((elapsed - Double(i) * 0.008) / 0.18)
                                    let wave = elapsed < 0.28 ? sin(min(u, 1) * .pi) * 0.85 : 0
                                    let rect = baseRect.insetBy(dx: -CGFloat(wave), dy: -CGFloat(wave))
                                    let color = confirmed ? theme.found : entry.accent
                                    ctx.fill(theme.cell(in: rect), with: .color(color.opacity(0.25 + 0.75 * u)))
                                } else {
                                    ctx.fill(theme.cell(in: baseRect), with: .color(Color.primary.opacity(0.18)))
                                }
                            }
                        }
                        .frame(height: 10)
                        .frame(maxWidth: .infinity)
                    }
                    .accessibilityElement(children: .combine)
                }

                Text("Raw SHRINCS signature bytes vs. full PQSB transaction vB. On Liquid, Simplicity also adds the pruned program and execution-budget padding.")
                    .cashuText(.caption)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 2)
            }
        }
        .onChange(of: activePath.isStateless) { _, isStateless in
            guard !reduceMotion else { return }
            waveRun += 1
            let runID = waveRun
            waveStart = Date()
            animating = true
            let total: TimeInterval = isStateless ? 0.28 : 0.22
            Task { @MainActor in
                try? await Task.sleep(for: .seconds(total))
                guard waveRun == runID else { return }
                waveStart = nil
                animating = false
            }
        }
    }

    @ViewBuilder
    private func footprintHeader(for entry: Entry) -> some View {
        let label = Text(entry.label)
            .font(.subheadline.weight(entry.isActive ? .semibold : .regular))
            .foregroundStyle(entry.isActive ? .primary : .secondary)
            .fixedSize(horizontal: false, vertical: true)
        let detail = Text(entry.detail)
            .font(.subheadline)
            .monospacedDigit()
            .foregroundStyle(entry.isActive ? .primary : .secondary)
            .fixedSize(horizontal: false, vertical: true)

        if typeSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 2) {
                label
                detail
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .firstTextBaseline) {
                    label
                    Spacer(minLength: 8)
                    detail
                }
                VStack(alignment: .leading, spacing: 2) {
                    label
                    detail
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
    }
}
