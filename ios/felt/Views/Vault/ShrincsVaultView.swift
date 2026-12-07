import SwiftUI

/// Experimental Liquid SHRINCS vault screen built in felt's native design system:
/// hero balance, naked `TimelineView`-animated unbalanced tree, hairline path
/// toggle, live signature footprint, Blockstream Esplora verification card with
/// rotating cyan/teal glow + Statistics for nerds, and a pushed WOTS+C signing view.
struct ShrincsVaultView: View {
    @ObservedObject var controller: ShrincsVaultController
    @ObservedObject private var settings = SettingsManager.shared
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private var state: ShrincsVaultState { controller.state }

    var body: some View {
        let pushedAside = controller.showsSigning && !reduceMotion
        ZStack {
            content
                .visualEffect { view, proxy in
                    view.offset(x: pushedAside ? -proxy.size.width * 0.3 : 0)
                }
                .accessibilityHidden(controller.showsSigning)

            if controller.showsSigning, case .signing(let path) = state.stage {
                ShrincsChainAssemblyView(
                    path: path,
                    progress: controller.assemblyProgress,
                    isDone: controller.assemblyDone,
                    liveChainSteps: controller.chainSteps,
                    liveSigningMs: state.lastSigningMs
                )
                .transition(reduceMotion ? .opacity : .move(edge: .trailing))
                .zIndex(1)
            }
        }
        .softBottomBar {
            VStack(spacing: 12) {
                if let error = controller.errorMessage {
                    InlineNotice(message: error, severity: .error)
                        .accessibilityIdentifier("shrincs-notice")
                }
                action
                    .opaqueInBar()
                    .id(actionKey)
                    .transition(.opacity)
            }
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: actionKey)
            .frame(maxWidth: .infinity)
            .padding(.horizontal)
            .padding(.top, 8)
            .padding(.bottom, 16)
        }
        .navigationTitle(controller.showsSigning ? "Signing spend" : "Quantum vault")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                ZStack {
                    Text("Quantum vault").opacity(controller.showsSigning ? 0 : 1)
                    Text("Signing spend").opacity(controller.showsSigning ? 1 : 0)
                }
                .font(.headline)
                .lineLimit(1)
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(controller.showsSigning ? "Signing spend" : "Quantum vault")
                .accessibilityAddTraits(.isHeader)
            }
        }
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.searchPush, value: controller.showsSigning)
    }

    private var content: some View {
        ScrollView {
            VStack(spacing: 0) {
                if isEmptyOrLoading {
                    emptyHero
                } else {
                    activeHero
                }

                // Unbalanced tree directly on the system canvas (no stacked card box).
                ShrincsTreeCanvas(
                    nextLeaf: state.nextLeaf,
                    stateLost: state.stateLost,
                    confirmed: isConfirmed
                )
                .padding(.top, 26)
                .padding(.horizontal, 24)

                // Hairline-framed path switcher (zero nested card container).
                if case .protected = state.stage {
                    seedRestoreRow
                        .padding(.top, 20)
                        .padding(.horizontal, 20)
                }

                // Vault address & live spend receipt rows.
                if !state.address.isEmpty {
                    VStack(spacing: 0) {
                        PaymentMetadataRow(
                            label: "Vault address",
                            value: OpaqueString.middleTruncated(state.address),
                            layout: .history,
                            symbol: "doc.on.doc",
                            hint: "Copies the Liquid Testnet SHRINCS vault address"
                        ) {
                            UIPasteboard.general.string = state.address
                            HapticFeedback.notification(.success)
                            ConfirmationToast.show("Copied vault address")
                        }
                        if let txid = state.spendTxid, isBroadcastOrConfirmed {
                            liquidReceiptRows(txid: txid)
                        }
                    }
                    .padding(.top, 14)
                    .padding(.horizontal, 20)
                }

                // Checked by Blockstream card — sibling of `EspressoCheckSection`,
                // with Blockstream's rotating cyan/teal mark glow, 6 live Esplora
                // JSON checks, Statistics for nerds, and explorer + JSON API links.
                BlockstreamCheckSection(
                    state: controller.blockstreamCheck,
                    isLooking: controller.isLookingUpBlockstream,
                    onLookAgain: { Task { await controller.refreshBlockstreamCheck() } }
                )
                .padding(.top, 24)
                .padding(.horizontal, 20)

                // Signature footprint comparison with smooth TimelineView wave.
                VStack(alignment: .leading, spacing: 0) {
                    SectionHeader(title: "Signature footprint")
                        .padding(.bottom, 16)
                    ShrincsFootprintStrip(activePath: displayedPath, confirmed: isConfirmed)
                }
                .padding(.top, 28)
                .padding(.horizontal, 24)

                // Plain-words facts, honest about Liquid's federation tradeoff.
                VStack(alignment: .leading, spacing: 0) {
                    SectionHeader(title: "What to know")
                        .padding(.bottom, 18)
                    VaultFactList(facts: Self.facts)
                }
                .padding(.top, 28)
                .padding(.horizontal, 24)
            }
            .padding(.bottom, 24)
        }
        .refreshable {
            await controller.refresh()
            await controller.refreshBlockstreamCheck()
        }
        .scrollBounceBehavior(.basedOnSize)
        .accessibilityIdentifier("shrincs-vault-screen")
    }

    private var emptyHero: some View {
        VStack(spacing: 4) {
            Text("SHRINCS on Liquid")
                .font(.title2.weight(.semibold))
                .multilineTextAlignment(.center)
                .accessibilityAddTraits(.isHeader)
            Text(state.stage == .loading
                 ? "Deriving your SHRINCS key and compiling the Simplicity contract…"
                 : "Hash-based signatures verified by Simplicity on Liquid Testnet. Fast stateful spends, with a stateless fallback if you restore your seed.")
                .font(.body)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.top, 20)
        .padding(.horizontal, 28)
    }

    private var activeHero: some View {
        VStack(spacing: 0) {
            AmountLockup(
                parts: AmountFormatter.satsParts(state.amountSats, useBitcoinSymbol: settings.useBitcoinSymbol),
                role: .amountHero
            )
            .padding(.top, HeroAmountMetrics.topInset)
            .padding(.horizontal, HeroAmountMetrics.sideInset)

            Text(statusLine)
                .lineLimit(typeSize.isAccessibilitySize ? nil : 1)
                .minimumScaleFactor(0.5)
                .multilineTextAlignment(.center)
                .cashuText(.body)
                .monospacedDigit()
                .foregroundStyle(isConfirmed ? Color.green : .secondary)
                .padding(.top, 6)
                .padding(.horizontal, 24)
        }
    }

    /// Native hairline-separated row to flip between stateful spine & stateless seed-restore fallback.
    private var seedRestoreRow: some View {
        VStack(spacing: 0) {
            Rectangle()
                .fill(Color(.separator))
                .frame(height: 0.5)
            Button {
                controller.toggleSeedRestore()
            } label: {
                HStack(spacing: 12) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(state.stateLost ? "Seed restored · stateless fallback" : "Signing path · leaf \(state.nextLeaf)")
                            .font(.subheadline.weight(.medium))
                            .foregroundStyle(.primary)
                        Text(state.stateLost
                             ? "Tap to switch back to live stateful leaf \(state.nextLeaf)"
                             : "Tap to simulate restoring 12 words on a new phone")
                            .cashuText(.caption)
                            .foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 8)
                    Image(systemName: "arrow.triangle.2.circlepath")
                        .font(.footnote.weight(.medium))
                        .foregroundStyle(state.stateLost ? BlockstreamPalette.teal : BlockstreamPalette.blue)
                        .rotationEffect(.degrees(state.stateLost ? 180 : 0))
                        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.flip, value: state.stateLost)
                }
                .padding(.vertical, 12)
                .padding(.horizontal, 4)
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("shrincs-toggle-path")
            Rectangle()
                .fill(Color(.separator))
                .frame(height: 0.5)
        }
    }

    private func liquidReceiptRows(txid: String) -> some View {
        Group {
            PaymentMetadataRow(label: "Path", value: displayedPath.shortLabel, layout: .history)
            if let height = state.confirmedHeight, isConfirmed {
                PaymentMetadataRow(label: "Liquid block", value: height.formatted(), layout: .history)
            }
            PaymentMetadataRow(label: "Network fee", value: sats(state.feeSats), layout: .history)
            PaymentMetadataRow(
                label: "Transaction ID",
                value: OpaqueString.middleTruncated(txid),
                layout: .history,
                symbol: "doc.on.doc",
                hint: "Copies the transaction ID to clipboard"
            ) {
                UIPasteboard.general.string = txid
                HapticFeedback.notification(.success)
                ConfirmationToast.show("Copied transaction ID")
            }
            if let url = ShrincsVaultState.explorerURL(txid: txid) {
                PaymentExplorerLink(label: "View transaction in Blockstream Explorer", url: url, layout: .history)
            }
        }
    }

    @ViewBuilder
    private var action: some View {
        switch state.stage {
        case .loading:
            HStack(spacing: 8) {
                ProgressView().controlSize(.small)
                Text("Compiling Simplicity contract…")
                    .cashuText(.metadata)
                    .foregroundStyle(.secondary)
            }
            .padding(.vertical, 16)
        case .empty:
            Button(controller.isLive ? "Fund from Liquid Testnet faucet" : "Lock 100,000 sat (Testnet demo)") {
                controller.fundFromFaucet()
            }
            .flatSheetSecondaryButton()
            .accessibilityIdentifier("shrincs-move-in")
        case .funding:
            HStack(spacing: 8) {
                ProgressView().controlSize(.small)
                Text("Requesting tL-BTC from Liquid Testnet faucet…")
                    .cashuText(.metadata)
                    .foregroundStyle(.secondary)
            }
            .padding(.vertical, 16)
        case .protected:
            Button(state.stateLost ? "Preview stateless fallback" : "Sign & move back (leaf \(state.nextLeaf))") {
                controller.signAndMoveBack(reduceMotion: reduceMotion)
            }
            .flatSheetSecondaryButton()
            .accessibilityIdentifier("shrincs-sign")
        case .signing:
            Button("Cancel", role: .cancel) {
                controller.cancelSigning()
            }
            .flatSheetSecondaryButton()
            .accessibilityIdentifier("shrincs-cancel")
        case .confirming:
            HStack(spacing: 8) {
                ProgressView().controlSize(.small)
                Text("Waiting for a Liquid block…")
                    .cashuText(.metadata)
                    .foregroundStyle(.secondary)
            }
            .padding(.vertical, 16)
        case .confirmed:
            Button(controller.isLive ? "Done · Fund leaf \(state.nextLeaf)" : "Try next spend (leaf \(state.nextLeaf))") {
                controller.resetAfterConfirm()
            }
            .flatSheetSecondaryButton()
            .accessibilityIdentifier("shrincs-next")
        }
    }

    private var actionKey: Int {
        switch state.stage {
        case .loading: -1
        case .empty: 0
        case .funding: 1
        case .protected: state.stateLost ? 11 : 10
        case .signing: 2
        case .confirming: 3
        case .confirmed: 4
        }
    }

    private var isEmptyOrLoading: Bool {
        switch state.stage {
        case .loading, .empty, .funding: true
        default: false
        }
    }

    private var isConfirmed: Bool {
        if case .confirmed = state.stage { true } else { false }
    }

    private var isBroadcastOrConfirmed: Bool {
        switch state.stage {
        case .confirming, .confirmed: true
        default: false
        }
    }

    private var displayedPath: ShrincsPath {
        switch state.stage {
        case .signing(let path), .confirming(let path), .confirmed(let path):
            path
        case .loading, .empty, .funding, .protected:
            state.activePath
        }
    }

    private var statusLine: String {
        switch state.stage {
        case .loading, .empty, .funding:
            "Liquid Testnet"
        case .protected:
            "\(displayedPath.shortLabel) · verified on-device via Simplicity"
        case .signing:
            "Signing with SHA-256 hash chains"
        case .confirming:
            "Sent on Liquid Testnet · 1-minute block"
        case .confirmed:
            "\(sats(state.receivedSats)) back · confirmed on Liquid Testnet"
        }
    }

    private func sats(_ amount: UInt64) -> String {
        AmountFormatter.sats(amount, useBitcoinSymbol: settings.useBitcoinSymbol)
    }

    private static let facts: [VaultFact] = [
        VaultFact(
            mark: .text("190×"),
            title: "Reusable vault address",
            detail: "Unlike a single-use PQSB vault, one SHRINCS address supports up to 190 compact stateful spends along the shallow spine."
        ),
        VaultFact(
            mark: .symbol("arrow.triangle.branch"),
            title: "Two paths, one public key",
            detail: "Normal spends use the shallow stateful spine. If you restore your 12 words on a new phone and lose the counter, the stateless fallback still unlocks your coins."
        ),
        VaultFact(
            mark: .symbol("exclamationmark"),
            title: "Experimental · Liquid sidechain",
            detail: "SHRINCS signatures are verified live by Simplicity on Liquid Testnet, but Liquid's Bitcoin peg is still a federated multisig."
        ),
    ]
}
