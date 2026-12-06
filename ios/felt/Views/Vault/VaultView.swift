import SwiftUI

/// The vault while it is in use, on one screen: the amount, one line about
/// it, the three stops of its one journey, and one button.
struct VaultView: View {
    let status: VaultStatus
    /// Why moving back did not go through, if it did not.
    var notice: String?
    /// Where the payment being waited on can be looked up.
    var explorerURL: URL?
    /// Espresso's public list of vault spends, where it applies (Bitcoin's main network).
    var publicListURL: URL?
    let onMoveOut: () -> Void
    let onCancel: () -> Void
    let onDone: () -> Void

    @ObservedObject private var settings = SettingsManager.shared

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                AmountLockup(
                    parts: AmountFormatter.satsParts(status.amount, useBitcoinSymbol: settings.useBitcoinSymbol),
                    role: .amountHero
                )
                .padding(.top, HeroAmountMetrics.topInset)
                .padding(.horizontal, HeroAmountMetrics.sideInset)

                Text(line)
                    .cashuText(.body)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                    .padding(.top, 6)
                    .padding(.horizontal, 24)

                StepTracker(labels: stops, current: status.lifeStop)
                    .padding(.top, 36)
                    .padding(.horizontal, 24)

                // Under everything else, so nothing above moves when these
                // come and go: the payment while a block is waited for, and
                // the one thing to do while the search runs.
                if let payment = status.payment {
                    paymentRows(payment)
                        .padding(.top, 20)
                        .padding(.horizontal, 20)
                } else {
                    Text("Keep felt open while your iPhone searches.")
                        .cashuText(.body)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.top, 32)
                        .padding(.horizontal, 24)
                        .opacity(isSearching ? 1 : 0)
                        .accessibilityHidden(!isSearching)
                }

                // What is going on, in plain words, for whoever wants it.
                VStack(alignment: .leading, spacing: 0) {
                    SectionHeader(title: "What is happening")
                        .padding(.bottom, 18)
                    VaultFactList(facts: VaultExplainer.facts(for: status, useBitcoinSymbol: settings.useBitcoinSymbol))
                }
                .padding(.top, 28)
                .padding(.horizontal, 24)
                .accessibilityIdentifier("vault-explainer")

                if let publicListURL {
                    VaultPublicList(
                        label: VaultExplainer.publicListLabel(hasSpend: status.spendID != nil),
                        url: publicListURL, note: VaultExplainer.publicListNote(for: status.stage)
                    )
                        .padding(.top, 28)
                        .padding(.horizontal, 20)
                }
            }
            .padding(.bottom, 24)
        }
        .scrollBounceBehavior(.basedOnSize)
        // Named before the button is added: on the whole screen it would
        // replace the button's own identifier.
        .accessibilityIdentifier("vault-screen")
        // The explanation runs on behind the button under the system's
        // soft scroll edge, as the details do on the payment screens.
        .softBottomBar {
            VStack(spacing: 12) {
                if let notice {
                    InlineNotice(message: notice, severity: .error)
                        .accessibilityIdentifier("vault-notice")
                }
                action
                    .opaqueInBar()
            }
            .frame(maxWidth: .infinity)
            .padding(.horizontal, 24)
            .padding(.top, 8)
            .padding(.bottom, 8)
        }
        .navigationTitle("Quantum vault")
        .navigationBarTitleDisplayMode(.inline)
    }

    /// The payment a block is waited for, as its receipt would show it: when
    /// it went out, when to expect it, what it paid, and where to look it up.
    private func paymentRows(_ payment: VaultStatus.Payment) -> some View {
        VStack(spacing: 0) {
            PaymentMetadataRow(
                label: "Sent", value: payment.sentAt.formatted(date: .omitted, time: .shortened), layout: .history
            )
            if let wait = payment.usualWait {
                // Looked at again every half minute, so "late" counts up by itself.
                TimelineView(.periodic(from: .now, by: 30)) { context in
                    let due = payment.sentAt.addingTimeInterval(wait)
                    let late = Int(context.date.timeIntervalSince(due) / 60)
                    PaymentDetailPair(label: "Expected by") {
                        Text(late >= 1 ? Self.lateText(minutes: late) : due.formatted(date: .omitted, time: .shortened))
                            .fontWeight(.regular)
                            .foregroundStyle(late >= 1 ? AnyShapeStyle(.orange) : AnyShapeStyle(.primary))
                    }
                    .paymentDetailRow(layout: .history)
                    .accessibilityElement(children: .combine)
                    .accessibilityIdentifier("vault-expected")
                }
            }
            if payment.fee > 0 {
                PaymentMetadataRow(label: "Network fee", value: sats(payment.fee), layout: .history)
            }
            PaymentMetadataRow(
                label: "Transaction ID", value: OpaqueString.middleTruncated(payment.id), layout: .history,
                symbol: "doc.on.doc", hint: "Copies the transaction ID to clipboard"
            ) {
                UIPasteboard.general.string = payment.id
                HapticFeedback.notification(.success)
                ConfirmationToast.show("Copied transaction ID")
            }
            .accessibilityIdentifier("vault-transaction-id")
            if let explorerURL {
                PaymentExplorerLink(label: "View transaction in block explorer", url: explorerURL, layout: .history)
                    .accessibilityIdentifier("vault-explorer")
            }
        }
    }

    /// "16 min late", "2 h late".
    static func lateText(minutes: Int) -> String {
        minutes < 90 ? "\(minutes) min late" : "\(minutes / 60) h late"
    }

    /// What matters about the vault right now, in one line.
    private var line: String {
        switch status.stage {
        case .movingIn:
            "Waiting for its first block"
        case .protected:
            status.fee > 0 ? "\(sats(status.fee)) to move back" : "Protected"
        case .opening(let tries):
            "\(AmountFormatter.sats(tries, useBitcoinSymbol: false, includeUnit: false)) tries"
        case .sending:
            VaultExplainer.sendingLine
        case .movingOut:
            status.fee > 0 ? "\(sats(status.received)) on its way to your wallet" : "On its way to your wallet"
        case .movedOut:
            status.fee > 0 ? "\(sats(status.received)) back in your wallet" : "Back in your wallet"
        }
    }

    /// A stop reads as under way while it is: "Moving in" until the payment
    /// is in a block, "Moved in" from then on.
    private var stops: [String] {
        [
            status.lifeStop == 0 ? "Moving in" : "Moved in",
            "Protected",
            status.lifeStop == 2 ? "Moving out" : "Moved out",
        ]
    }

    private var isSearching: Bool {
        if case .opening = status.stage { return true }
        return false
    }

    @ViewBuilder
    private var action: some View {
        switch status.stage {
        case .movingIn, .sending:
            // Nothing can be done until the payment in is in a block, or
            // while the spend is handed to the network, so no button is
            // shown switched off. The rows above say where it is.
            EmptyView()
        case .protected:
            // Every button here is the app's quiet filled one, as Send's
            // "Continue" and "Done" are: none of them shouts.
            Button("Move back to wallet", action: onMoveOut)
                .flatSheetSecondaryButton()
                .accessibilityIdentifier("vault-move-out")
        case .opening:
            Button("Cancel", role: .cancel, action: onCancel)
                .flatSheetSecondaryButton()
                .accessibilityIdentifier("vault-cancel")
        case .movingOut, .movedOut:
            Button("Done", action: onDone)
                .flatSheetSecondaryButton()
                .accessibilityIdentifier("vault-done")
        }
    }

    private func sats(_ amount: UInt64) -> String {
        AmountFormatter.sats(amount, useBitcoinSymbol: settings.useBitcoinSymbol)
    }
}

/// The way out of the app to a record of vault spends that is not ours:
/// Espresso's public explorer, with a line saying what it is.
struct VaultPublicList: View {
    var label = VaultExplainer.publicListLabel(hasSpend: false)
    let url: URL
    let note: String

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            SectionHeader(title: "See for yourself")
                .padding(.horizontal, 4)
                .padding(.bottom, 6)
            PaymentExplorerLink(label: label, url: url, layout: .history)
                .accessibilityIdentifier("vault-public-list")
            Text(note)
                .cashuText(.metadata)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, 4)
                .padding(.top, 2)
        }
    }
}
