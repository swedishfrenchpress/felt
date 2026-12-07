import SwiftUI

/// The vault while it is in use, on one screen: the amount, one line about
/// it, the block confirmation card for the stage it is at, and one button.
struct VaultView: View {
    let status: VaultStatus
    /// The newest blocks on the chain, for the card.
    var blocks: [ChainBlock] = []
    /// Why moving back did not go through, if it did not.
    var notice: String?
    /// Where the payment being waited on can be looked up.
    var explorerURL: URL?
    /// Espresso's public list of vault spends, where it applies (Bitcoin's main network).
    var publicListURL: URL?
    /// What Espresso's list says about the vault's spend, from the moment its
    /// bitcoin moves back out. Takes the place of the link to their list.
    var espresso: EspressoChecks.State?
    var isLookingUpEspresso = false
    var onLookAgain: () -> Void = {}
    let onMoveOut: () -> Void
    let onCancel: () -> Void
    let onDone: () -> Void

    @ObservedObject private var settings = SettingsManager.shared
    @Environment(\.dynamicTypeSize) private var typeSize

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
                    // Inside `cashuText`: a role applies its own line limit
                    // and scale next to the text, which would win over ones
                    // added after. One line, so the card under it holds its
                    // place from stage to stage; a long amount shrinks rather
                    // than being cut. The largest text sizes wrap instead.
                    .lineLimit(typeSize.isAccessibilitySize ? nil : 1)
                    .minimumScaleFactor(0.5)
                    .multilineTextAlignment(.center)
                    .cashuText(.body)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                    .padding(.top, 6)
                    .padding(.horizontal, 24)

                // Each stage says itself here: the payment waiting beside the
                // newest blocks, the vault's block locked in the chain, the
                // search, and the spend landing. One height for all of them.
                BlockConfirmationCard(story: status.confirmationStory, blocks: blocks)
                    .padding(.top, 28)
                    .padding(.horizontal, 20)

                // Under everything else, so nothing above moves when these
                // come and go: the payment while a block is waited for.
                if let payment = status.payment {
                    paymentRows(payment)
                        .padding(.top, 20)
                        .padding(.horizontal, 20)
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

                if let espresso {
                    EspressoCheckSection(state: espresso, isLooking: isLookingUpEspresso, onLookAgain: onLookAgain)
                        .padding(.top, 28)
                        .padding(.horizontal, 20)
                } else if let publicListURL {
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
            // Where the Receive and Send tabs put theirs: the page's own
            // inset at the sides, 16 points above the bottom.
            .padding(.horizontal)
            .padding(.top, 8)
            .padding(.bottom, 16)
        }
        .navigationTitle("Quantum vault")
        .navigationBarTitleDisplayMode(.inline)
    }

    /// The payment a block is waited for, as its receipt would show it: when
    /// it went out, when to expect it, what it paid, and where to look it up.
    private func paymentRows(_ payment: VaultStatus.Payment) -> some View {
        VStack(spacing: 0) {
            PaymentMetadataRow(label: "Sent", value: Self.sentText(payment.sentAt), layout: .history)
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

    /// What matters about the vault right now, in one line.
    private var line: String {
        switch status.stage {
        case .movingIn:
            "On its way into the vault"
        case .protected, .opening:
            // The tries are counted in the card.
            status.fee > 0 ? "\(sats(status.fee)) to move back" : "Protected"
        case .sending:
            VaultExplainer.sendingLine
        case .movingOut:
            status.fee > 0 ? "\(sats(status.received)) on its way to your wallet" : "On its way to your wallet"
        case .movedOut:
            status.fee > 0 ? "\(sats(status.received)) back in your wallet" : "Back in your wallet"
        }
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

    /// The time alone today; with its day once it is not today, so a payment
    /// waiting since the day before never reads as sent this morning.
    static func sentText(_ sentAt: Date, now: Date = Date()) -> String {
        Calendar.current.isDate(sentAt, inSameDayAs: now)
            ? sentAt.formatted(date: .omitted, time: .shortened)
            : BlockConfirmation.settledDate(sentAt, now: now)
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
