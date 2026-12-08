import SwiftUI

private func easeOutCubic(_ t: Double) -> Double {
    let clamped = min(max(t, 0), 1)
    let inv = 1 - clamped
    return 1 - inv * inv * inv
}

/// The SHRINCS unbalanced tree drawn directly on the page canvas in felt's
/// rounded-square cell language (zero enclosing card box, matching `VaultGuardGrid`):
///
/// - Top: the single 32-byte public key root (`pk_root`).
/// - Left: the shallow stateful spine (unbalanced XMSS leaves `q = 1, 2, 3…`).
/// - Right: the stateless SPHINCS+ fallback subtree.
///
/// All transitions (appear stagger, branch switch pulse, leaf advance, and
/// confirmed bloom) run on a `TimelineView` clock that stops as soon as each
/// motion settles, and collapse immediately under Reduce Motion.
struct ShrincsTreeCanvas: View {
    let nextLeaf: Int
    let stateLost: Bool
    var confirmed = false

    @Environment(\.feltTheme) private var theme
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var appearedAt: Date?
    @State private var switchedAt: Date?
    @State private var confirmedAt: Date?
    @State private var animating = false
    @State private var clockRun = 0
    /// Live interpolated branch weight (`0` = stateful, `1` = stateless) captured at
    /// the exact instant of a toggle so rapid taps retarget mid-flight with zero jump.
    @State private var blendFrom: Double = 0
    @State private var blendTarget: Double = 0

    private static let visibleLeaves = 6
    private static let enterDuration: TimeInterval = 0.24
    private static let switchDuration: TimeInterval = 0.24
    private static let confirmDuration: TimeInterval = 0.28

    private var safeNextLeaf: Int { max(1, nextLeaf) }
    private var isExhausted: Bool { safeNextLeaf > ShrincsVaultState.maxStatefulLeaves }
    private var isStatelessActive: Bool { stateLost || isExhausted }

    private func currentBlend(at now: Date) -> Double {
        guard let switchedAt else { return blendTarget }
        let u = easeOutCubic(now.timeIntervalSince(switchedAt) / Self.switchDuration)
        return blendFrom + (blendTarget - blendFrom) * u
    }

    var body: some View {
        VStack(spacing: 14) {
            TimelineView(.animation(paused: !animating)) { context in
                Canvas { ctx, size in
                    drawTree(in: &ctx, size: size, at: context.date)
                }
            }
            .frame(height: 162)
            .frame(maxWidth: 380)
            .frame(maxWidth: .infinity)

            legendRow
                .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.flip, value: isStatelessActive)
                .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.flip, value: confirmed)
        }
        .onAppear {
            let initial = isStatelessActive ? 1.0 : 0.0
            blendFrom = initial
            blendTarget = initial
            guard !reduceMotion else { return }
            appearedAt = Date()
            runClock(for: Self.enterDuration + 0.08) { appearedAt = nil }
        }
        .onChange(of: isStatelessActive) { old, new in
            let now = Date()
            let nextTarget = new ? 1.0 : 0.0
            guard !reduceMotion, old != new else {
                blendFrom = nextTarget
                blendTarget = nextTarget
                switchedAt = nil
                return
            }
            // Interruptible retarget: start from live interpolated value, never snap.
            blendFrom = currentBlend(at: now)
            blendTarget = nextTarget
            switchedAt = now
            runClock(for: Self.switchDuration + 0.06) {
                blendFrom = blendTarget
                switchedAt = nil
            }
        }
        .onChange(of: nextLeaf) { old, new in
            guard !reduceMotion, old != new else { return }
            let now = Date()
            blendFrom = currentBlend(at: now)
            blendTarget = isStatelessActive ? 1.0 : 0.0
            switchedAt = now
            runClock(for: Self.switchDuration + 0.06) {
                blendFrom = blendTarget
                switchedAt = nil
            }
        }
        .onChange(of: confirmed) { old, new in
            guard !reduceMotion, !old, new else { return }
            confirmedAt = Date()
            runClock(for: Self.confirmDuration + 0.06) { confirmedAt = nil }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(accessibilitySummary)
    }

    @ViewBuilder
    private var legendRow: some View {
        let statefulLabel = isExhausted
            ? "All 190 stateful leaves spent"
            : "Stateful spine · leaf \(safeNextLeaf) of \(ShrincsVaultState.maxStatefulLeaves)"
        let statefulItem = HStack(spacing: 6) {
            RoundedRectangle(cornerRadius: 2.5)
                .fill(isStatelessActive ? Color.primary.opacity(0.22) : (confirmed ? theme.found : BlockstreamPalette.blue))
                .frame(width: 8, height: 8)
            Text(statefulLabel)
                .cashuText(.caption)
                .monospacedDigit()
                .foregroundStyle(isStatelessActive ? .tertiary : .secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
        let statelessItem = HStack(spacing: 6) {
            RoundedRectangle(cornerRadius: 2.5)
                .fill(isStatelessActive ? (confirmed ? theme.found : BlockstreamPalette.teal) : Color.primary.opacity(0.22))
                .frame(width: 8, height: 8)
            Text("Stateless fallback")
                .cashuText(.caption)
                .foregroundStyle(isStatelessActive ? .primary : .tertiary)
                .fixedSize(horizontal: false, vertical: true)
        }

        if typeSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 6) {
                statefulItem
                statelessItem
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 12) {
                    statefulItem
                    Spacer(minLength: 8)
                    statelessItem
                }
                VStack(alignment: .leading, spacing: 6) {
                    statefulItem
                    statelessItem
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
    }

    private func runClock(for seconds: TimeInterval, then finish: @escaping () -> Void) {
        clockRun += 1
        let id = clockRun
        animating = true
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(seconds))
            guard clockRun == id else { return }
            finish()
            if appearedAt == nil && switchedAt == nil && confirmedAt == nil {
                animating = false
            }
        }
    }

    private var accessibilitySummary: String {
        if isExhausted {
            return "SHRINCS key tree: all 190 stateful leaves spent, using stateless fallback."
        }
        if stateLost {
            return "SHRINCS key tree using stateless fallback path, after seed restore."
        }
        return "SHRINCS key tree using stateful leaf \(safeNextLeaf) of \(ShrincsVaultState.maxStatefulLeaves)."
    }

    private func drawTree(in ctx: inout GraphicsContext, size: CGSize, at now: Date) {
        let enterP: Double = appearedAt.map { easeOutCubic(now.timeIntervalSince($0) / Self.enterDuration) } ?? 1
        let confirmP: Double = confirmed
            ? (confirmedAt.map { easeOutCubic(now.timeIntervalSince($0) / Self.confirmDuration) } ?? 1)
            : 0

        // Interruptible branch blend: 0 = stateful active, 1 = stateless active.
        let branchBlend = currentBlend(at: now)
        let sfWeight = 1.0 - branchBlend
        let slWeight = branchBlend

        // Traveling pulse wave (0 -> 1 down the newly selected branch) during a switch.
        let pulsePhase = switchedAt.map { min(max(now.timeIntervalSince($0) / Self.switchDuration, 0), 1) }

        let midX = size.width / 2
        let rootSize: CGFloat = 16 + CGFloat(confirmP * 1.5)
        let rootRect = CGRect(x: midX - rootSize / 2, y: 6, width: rootSize, height: rootSize)

        let sfColor: Color = confirmed ? theme.found : BlockstreamPalette.blue
        let slColor: Color = confirmed ? theme.found : BlockstreamPalette.teal
        let rootColor: Color = confirmed ? theme.found : (isStatelessActive ? BlockstreamPalette.teal : BlockstreamPalette.blue)

        let sfRoot = CGPoint(x: size.width * 0.26, y: 44)
        let slRoot = CGPoint(x: size.width * 0.76, y: 44)
        let subSize: CGFloat = 11

        // GPU-cheap radial gradient halo behind pk_root (zero per-frame offscreen blur).
        let haloCenter = CGPoint(x: rootRect.midX, y: rootRect.midY)
        let haloRadius: CGFloat = 22
        let haloRect = CGRect(x: haloCenter.x - haloRadius, y: haloCenter.y - haloRadius, width: haloRadius * 2, height: haloRadius * 2)
        ctx.fill(
            Path(ellipseIn: haloRect),
            with: .radialGradient(
                Gradient(colors: [rootColor.opacity((confirmed ? 0.34 : 0.18) * enterP), rootColor.opacity(0)]),
                center: haloCenter,
                startRadius: 2,
                endRadius: haloRadius
            )
        )

        // Top connectors from pk_root to sf_root & sl_root.
        let sfTopOpacity = (0.14 + 0.44 * sfWeight) * enterP
        let slTopOpacity = (0.14 + 0.44 * slWeight) * enterP
        drawElbow(
            in: &ctx,
            from: CGPoint(x: midX, y: rootRect.maxY + 2),
            to: CGPoint(x: sfRoot.x, y: sfRoot.y - subSize / 2 - 2),
            color: sfWeight > 0.5 ? sfColor.opacity(sfTopOpacity) : Color.primary.opacity(sfTopOpacity),
            width: 0.75 + CGFloat(0.65 * sfWeight)
        )
        drawElbow(
            in: &ctx,
            from: CGPoint(x: midX, y: rootRect.maxY + 2),
            to: CGPoint(x: slRoot.x, y: slRoot.y - subSize / 2 - 2),
            color: slWeight > 0.5 ? slColor.opacity(slTopOpacity) : Color.primary.opacity(slTopOpacity),
            width: 0.75 + CGFloat(0.65 * slWeight)
        )

        // Root cell.
        ctx.fill(
            confirmed ? theme.openCell(in: rootRect) : theme.cell(in: rootRect),
            with: .color(rootColor.opacity(enterP))
        )

        // Subtree root cells.
        let sfRect = CGRect(x: sfRoot.x - subSize / 2, y: sfRoot.y - subSize / 2, width: subSize, height: subSize)
        let slRect = CGRect(x: slRoot.x - subSize / 2, y: slRoot.y - subSize / 2, width: subSize, height: subSize)
        ctx.fill(
            theme.cell(in: sfRect),
            with: .color(sfWeight > 0.5 ? sfColor.opacity((0.25 + 0.65 * sfWeight) * enterP) : Color.primary.opacity((0.18 + 0.25 * sfWeight) * enterP))
        )
        ctx.fill(
            theme.cell(in: slRect),
            with: .color(slWeight > 0.5 ? slColor.opacity((0.25 + 0.65 * slWeight) * enterP) : Color.primary.opacity((0.18 + 0.25 * slWeight) * enterP))
        )

        // LEFT: Unbalanced XMSS spine staircase (adapts horizontal step on narrow 320pt screens).
        let cell: CGFloat = 10
        let stepY: CGFloat = 17
        let stepX: CGFloat = min(13, max(8, size.width * 0.038))
        let leafOffsetX: CGFloat = min(18, max(12, size.width * 0.055))
        let activeIndex: Int? = isExhausted ? nil : min(max(safeNextLeaf - 1, 0), Self.visibleLeaves - 1)

        var spineX = sfRoot.x
        var spineY = sfRoot.y + 18

        for idx in 0..<Self.visibleLeaves {
            let cellEnter = appearedAt.map {
                easeOutCubic((now.timeIntervalSince($0) - Double(idx) * 0.022) / 0.20)
            } ?? 1

            let leafCenter = CGPoint(x: spineX - leafOffsetX, y: spineY)
            let nextCenter = CGPoint(x: spineX + stepX, y: spineY + stepY)
            let isSpent = activeIndex.map { idx < $0 } ?? true
            let isCurrent = activeIndex == idx
            let onPath = activeIndex.map { idx <= $0 } ?? false

            let pathStrength = onPath ? sfWeight : 0
            let lineColor = pathStrength > 0.4
                ? sfColor.opacity((0.14 + 0.44 * pathStrength) * cellEnter)
                : Color.primary.opacity(0.14 * cellEnter)
            let lineWidth: CGFloat = 0.75 + CGFloat(0.6 * pathStrength)

            if idx == 0 {
                drawLine(in: &ctx, from: CGPoint(x: sfRoot.x, y: sfRect.maxY + 2), to: CGPoint(x: spineX, y: spineY - 7), color: lineColor, width: lineWidth)
            }
            let leafLineStrength = isCurrent ? sfWeight : 0
            drawLine(
                in: &ctx,
                from: CGPoint(x: spineX, y: spineY - 7),
                to: CGPoint(x: leafCenter.x, y: leafCenter.y - cell / 2 - 1),
                color: leafLineStrength > 0.4 ? sfColor.opacity((0.14 + 0.5 * leafLineStrength) * cellEnter) : Color.primary.opacity(0.14 * cellEnter),
                width: 0.75 + CGFloat(0.65 * leafLineStrength)
            )
            if idx < Self.visibleLeaves - 1 {
                let contStrength = (activeIndex.map { idx < $0 } ?? false) ? sfWeight : 0
                drawLine(
                    in: &ctx,
                    from: CGPoint(x: spineX, y: spineY - 7),
                    to: CGPoint(x: nextCenter.x, y: nextCenter.y - 7),
                    color: contStrength > 0.4 ? sfColor.opacity((0.14 + 0.42 * contStrength) * cellEnter) : Color.primary.opacity(0.14 * cellEnter),
                    width: 0.75 + CGFloat(0.55 * contStrength)
                )
            }

            let pulseBoost: Double = {
                guard let p = pulsePhase, !isStatelessActive else { return 0 }
                let target = Double(idx + 1) / Double(Self.visibleLeaves + 1)
                let dist = abs(p - target)
                return max(0, 1 - dist * 4.5)
            }()

            let leafRect = CGRect(x: leafCenter.x - cell / 2, y: leafCenter.y - cell / 2, width: cell, height: cell)
            if isCurrent && sfWeight > 0.15 {
                let grow = CGFloat(1.5 * sfWeight + pulseBoost * 1.2 + confirmP * 1.2)
                let grown = leafRect.insetBy(dx: -grow, dy: -grow)
                let fill = confirmed ? theme.found : sfColor
                ctx.fill(
                    confirmed ? theme.openCell(in: grown) : theme.cell(in: grown),
                    with: .color(fill.opacity((0.25 + 0.75 * sfWeight) * cellEnter))
                )
            } else if isSpent {
                ctx.stroke(theme.cell(in: leafRect), with: .color(Color.primary.opacity(0.22 * cellEnter)), lineWidth: 1)
            } else {
                let op = (0.12 + 0.14 * sfWeight + 0.25 * pulseBoost) * cellEnter
                ctx.fill(theme.cell(in: leafRect), with: .color(Color.primary.opacity(op)))
            }

            spineX = nextCenter.x
            spineY = nextCenter.y
        }

        // RIGHT: Stateless SPHINCS+ fallback parachute (5x4 dense cell cluster).
        let cols = 5
        let rows = 4
        let pCell: CGFloat = 8
        let pPitch: CGFloat = 12.5
        let gridW = CGFloat(cols - 1) * pPitch + pCell
        let gridStartX = slRoot.x - gridW / 2
        let gridStartY = slRoot.y + 22

        drawLine(
            in: &ctx,
            from: CGPoint(x: slRoot.x, y: slRect.maxY + 2),
            to: CGPoint(x: slRoot.x, y: gridStartY - 4),
            color: slWeight > 0.4 ? slColor.opacity((0.14 + 0.5 * slWeight) * enterP) : Color.primary.opacity(0.14 * enterP),
            width: 0.75 + CGFloat(0.65 * slWeight)
        )

        let highlighted: Set<Int> = [1, 3, 6, 9, 12, 14, 17, 18]
        for r in 0..<rows {
            for c in 0..<cols {
                let idx = r * cols + c
                let cellEnter = appearedAt.map {
                    easeOutCubic((now.timeIntervalSince($0) - Double(r * 2 + c) * 0.014) / 0.19)
                } ?? 1
                let pulseBoost: Double = {
                    guard let p = pulsePhase, isStatelessActive else { return 0 }
                    let target = Double(r + 1) / Double(rows + 1)
                    return max(0, 1 - abs(p - target) * 3.8)
                }()

                let rect = CGRect(
                    x: gridStartX + CGFloat(c) * pPitch,
                    y: gridStartY + CGFloat(r) * pPitch,
                    width: pCell,
                    height: pCell
                )
                let isSubset = highlighted.contains(idx)
                if isSubset && slWeight > 0.15 {
                    let grow = CGFloat(0.8 * slWeight + pulseBoost * 1.1 + confirmP * 0.9)
                    let grown = rect.insetBy(dx: -grow, dy: -grow)
                    ctx.fill(
                        confirmed ? theme.openCell(in: grown) : theme.cell(in: grown),
                        with: .color(slColor.opacity((0.2 + 0.8 * slWeight) * cellEnter))
                    )
                } else {
                    let op = (0.12 + 0.16 * slWeight + 0.22 * pulseBoost) * cellEnter
                    ctx.fill(theme.cell(in: rect), with: .color(Color.primary.opacity(op)))
                }
            }
        }
    }

    private func drawElbow(in ctx: inout GraphicsContext, from: CGPoint, to: CGPoint, color: Color, width: CGFloat) {
        var path = Path()
        let midY = (from.y + to.y) / 2
        path.move(to: from)
        path.addLine(to: CGPoint(x: from.x, y: midY))
        path.addLine(to: CGPoint(x: to.x, y: midY))
        path.addLine(to: to)
        ctx.stroke(path, with: .color(color), lineWidth: width)
    }

    private func drawLine(in ctx: inout GraphicsContext, from: CGPoint, to: CGPoint, color: Color, width: CGFloat) {
        var path = Path()
        path.move(to: from)
        path.addLine(to: to)
        ctx.stroke(path, with: .color(color), lineWidth: width)
    }
}

/// Pushed over the SHRINCS vault while signing (counterpart to `VaultSearchView`):
/// drives the 64 WOTS+C hash chains (`W = 4`) on a smooth `TimelineView` clock
/// with exponential ease-out per-cell rises, Merkle fold convergence, and a
/// `theme.found` green bloom on `pk_root` once BitMachine verification passes.
struct ShrincsChainAssemblyView: View {
    let path: ShrincsPath
    let progress: Double
    let isDone: Bool
    /// Real 64 WOTS+C digit lengths from `ShrincsEngine.spend`, when available.
    var liveChainSteps: [Int]? = nil
    var liveSigningMs: UInt64? = nil

    @Environment(\.feltTheme) private var theme
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var startedAt = Date()
    @State private var doneAt: Date?
    @State private var animating = true

    private static let fallbackChainSteps: [Int] = [
        3, 2, 1, 3, 2, 3, 2, 1, 3, 2, 2, 3, 1, 3, 2, 2,
        2, 3, 2, 1, 3, 2, 3, 2, 2, 3, 1, 2, 3, 2, 3, 1,
        3, 1, 2, 3, 2, 2, 3, 2, 1, 3, 2, 3, 2, 2, 1, 3,
        2, 3, 2, 2, 3, 1, 2, 3, 2, 2, 3, 2, 1, 3, 2, 2,
    ]

    private var activeChainSteps: [Int] {
        if let live = liveChainSteps, live.count == 64 { return live }
        return Self.fallbackChainSteps
    }

    private var displayMs: Int {
        if let live = liveSigningMs { return Int(live) }
        return path.signingDurationMs
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                ZStack(alignment: .topLeading) {
                    sentence(lead: path.isStateless ? "Stateless fallback. " : "Sixty-four chains. ", rest: assemblingCopy)
                        .opacity(isDone ? 0 : 1)
                        .blur(radius: isDone && !reduceMotion ? 2 : 0)
                        .accessibilityHidden(isDone)
                    sentence(lead: doneLead, rest: doneCopy)
                        .opacity(isDone ? 1 : 0)
                        .blur(radius: isDone || reduceMotion ? 0 : 2)
                        .accessibilityHidden(!isDone)
                }
                .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: isDone)
                .padding(.top, 12)

                TimelineView(.animation(paused: reduceMotion || !animating)) { context in
                    Canvas { ctx, size in
                        drawChains(in: &ctx, size: size, at: context.date)
                    }
                }
                .frame(height: path.isStateless ? 188 : 138)
                .frame(maxWidth: .infinity)
                .padding(.top, 28)
                .accessibilityHidden(true)

                Text(path.isStateless
                     ? "FORS subsets and two XMSS layers collapse into the same 32-byte public key root."
                     : "Each cell is one of 64 SHA-256 chains. All 64 fold into leaf \(leafNumber) and climb to the root.")
                    .cashuText(.metadata)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.top, 16)

                metricsRow
                    .monospacedDigit()
                    .padding(.top, 20)
                    .accessibilityElement(children: .combine)
            }
            .padding(.horizontal, 24)
            .padding(.bottom, 24)
        }
        .scrollBounceBehavior(.basedOnSize)
        .background(Color(.systemBackground).ignoresSafeArea())
        .onAppear {
            startedAt = Date()
            animating = !reduceMotion
        }
        .onChange(of: isDone) { _, done in
            guard done else { return }
            doneAt = Date()
            guard !reduceMotion else {
                animating = false
                return
            }
            Task { @MainActor in
                try? await Task.sleep(for: .seconds(0.65))
                if !Task.isCancelled { animating = false }
            }
        }
        .accessibilityIdentifier("shrincs-signing")
    }

    private var leafNumber: Int {
        if case .stateful(let leaf) = path { leaf } else { 0 }
    }

    private func sentence(lead: String, rest: String) -> some View {
        (Text(lead).foregroundStyle(.primary) + Text(rest).foregroundStyle(.secondary))
            .cashuText(.title)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var assemblingCopy: String {
        path.isStateless
            ? "Local leaf state is missing, so your iPhone signs with the stateless SPHINCS+ subtree."
            : "Your iPhone walks 64 short SHA-256 chains and prunes the unused fallback from the Simplicity program."
    }

    @ViewBuilder
    private var metricsRow: some View {
        let leading = Text(isDone ? "\(path.signatureBytes.formatted()) bytes" : "64 chains · W = 4")
            .cashuText(.bodyEmphasis)
            .fixedSize(horizontal: false, vertical: true)
        let trailing = Text(formattedDuration)
            .cashuText(.body)
            .foregroundStyle(.secondary)
            .fixedSize(horizontal: false, vertical: true)

        if typeSize.isAccessibilitySize {
            VStack(alignment: .leading, spacing: 4) {
                leading
                trailing
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .firstTextBaseline) {
                    leading
                    Spacer(minLength: 12)
                    trailing
                }
                VStack(alignment: .leading, spacing: 4) {
                    leading
                    trailing
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
    }

    private func formatMs(_ ms: Int) -> String {
        if ms == 0 { return "< 1 ms" }
        if ms >= 10_000 {
            let secs = Double(ms) / 1_000.0
            return "\(secs.formatted(.number.precision(.fractionLength(2)))) s"
        }
        return "\(ms.formatted()) ms"
    }

    private var formattedDuration: String {
        let shown = Int((Double(displayMs) * (isDone ? 1 : max(progress, 0.08))).rounded())
        if isDone { return formatMs(displayMs) }
        return formatMs(max(shown, displayMs > 0 ? 1 : 0))
    }

    private var doneLead: String {
        let dur = displayMs == 0 ? "under 1 ms" : formatMs(displayMs)
        return "Signed in \(dur). "
    }

    private var doneCopy: String {
        "Verified on the Simplicity BitMachine. Sending to Liquid."
    }

    private func drawChains(in ctx: inout GraphicsContext, size: CGSize, at now: Date) {
        let elapsed = reduceMotion ? 1.5 : now.timeIntervalSince(startedAt)
        let bloomP: Double = isDone
            ? (doneAt.map { reduceMotion ? 1 : easeOutCubic(now.timeIntervalSince($0) / 0.42) } ?? 1)
            : 0
        // Smooth continuous sweep combining real clock with controller progress.
        let sweep = isDone ? 1.0 : min(1.0, max(progress, easeOutCubic(elapsed / (path.isStateless ? 1.15 : 0.85))))

        let cols = 16
        let cell: CGFloat = 10
        let pitchX = (size.width - cell) / CGFloat(cols - 1)
        let pitchY: CGFloat = 16
        var top: CGFloat = 0

        if path.isStateless {
            let forsP = min(sweep / 0.38, 1.0)
            for c in 0..<cols {
                let u = easeOutCubic((forsP - Double(c) * 0.03) / 0.28)
                let rect = CGRect(x: CGFloat(c) * pitchX, y: top, width: cell, height: cell)
                let subset = c % 3 == 0
                if isDone && subset {
                    let grown = rect.insetBy(dx: -CGFloat(1.2 * bloomP), dy: -CGFloat(1.2 * bloomP))
                    ctx.fill(theme.openCell(in: grown), with: .color(theme.found.opacity(0.35 + 0.65 * bloomP)))
                } else {
                    let baseColor: Color = subset ? BlockstreamPalette.teal : .primary
                    let op = 0.1 + u * (subset ? 0.78 : 0.25)
                    ctx.fill(theme.cell(in: rect), with: .color(baseColor.opacity(op)))
                }
            }
            top += 34
        }

        let chainStart = path.isStateless ? 0.22 : 0.0
        let chainP = min(max((sweep - chainStart) / (1.0 - chainStart), 0), 1)

        for r in 0..<4 {
            for c in 0..<cols {
                let idx = r * cols + c
                let delay = (Double(c) * 0.025 + Double(r) * 0.045)
                let u = easeOutCubic((chainP - delay) / 0.28)
                let rect = CGRect(x: CGFloat(c) * pitchX, y: top + CGFloat(r) * pitchY, width: cell, height: cell)
                let steps = activeChainSteps[idx]

                if isDone {
                    let highlight = steps == 3
                    let grow = highlight ? CGFloat(1.35 * bloomP) : 0
                    let targetRect = rect.insetBy(dx: -grow, dy: -grow)
                    let color = highlight ? theme.found : theme.found.opacity(0.38 + 0.12 * Double(steps))
                    ctx.fill(highlight ? theme.openCell(in: targetRect) : theme.cell(in: targetRect), with: .color(color))
                } else {
                    let lift = sin(min(u, 1) * .pi) * 0.9
                    let grown = rect.insetBy(dx: -CGFloat(lift), dy: -CGFloat(lift))
                    let activeColor: Color = steps == 3 ? BlockstreamPalette.blue : .primary
                    let intensity = 0.1 + u * (0.22 + Double(steps) * 0.22)
                    ctx.fill(theme.cell(in: grown), with: .color(activeColor.opacity(intensity)))
                }
            }
        }

        // Bottom Merkle fold bar: sweeps inward to pk_root, then blooms green.
        let barY = top + 4 * pitchY + 24
        let midX = size.width / 2
        let rootSize: CGFloat = 12 + CGFloat(4 * bloomP)
        let rootRect = CGRect(x: midX - rootSize / 2, y: barY - rootSize / 2, width: rootSize, height: rootSize)

        var track = Path()
        track.move(to: CGPoint(x: 0, y: barY))
        track.addLine(to: CGPoint(x: size.width, y: barY))
        ctx.stroke(track, with: .color(Color.primary.opacity(0.1)), lineWidth: 0.5)

        // Converging fold highlight from edges to center.
        let span = (size.width / 2) * CGFloat(sweep)
        var fold = Path()
        fold.move(to: CGPoint(x: midX - span, y: barY))
        fold.addLine(to: CGPoint(x: midX + span, y: barY))
        let foldColor: Color = isDone ? theme.found : BlockstreamPalette.blue
        ctx.stroke(fold, with: .color(foldColor.opacity(isDone ? 0.55 : 0.45)), lineWidth: 1.25)

        if isDone && bloomP > 0 {
            let haloCenter = CGPoint(x: rootRect.midX, y: rootRect.midY)
            let haloRadius: CGFloat = 20
            let haloRect = CGRect(x: haloCenter.x - haloRadius, y: haloCenter.y - haloRadius, width: haloRadius * 2, height: haloRadius * 2)
            ctx.fill(
                Path(ellipseIn: haloRect),
                with: .radialGradient(
                    Gradient(colors: [theme.found.opacity(0.38 * bloomP), theme.found.opacity(0)]),
                    center: haloCenter,
                    startRadius: 2,
                    endRadius: haloRadius
                )
            )
        }

        ctx.fill(
            isDone ? theme.openCell(in: rootRect) : theme.cell(in: rootRect),
            with: .color(isDone ? theme.found : BlockstreamPalette.blue.opacity(0.25 + 0.7 * sweep))
        )
    }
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
                label: "Bitcoin L1 · PQSB",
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
