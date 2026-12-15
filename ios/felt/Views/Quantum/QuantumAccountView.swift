import ShrincsKit
import SwiftUI
import UIKit

/// The quantum account on the Wallet tab, on SHRINCSnet only: one row in the
/// shape of the vault's row, which it stands in for.
struct QuantumAccountRow: View {
    @ObservedObject var account: QuantumAccountManager
    @ObservedObject var settings: SettingsManager = .shared
    let onSelect: () -> Void

    @ScaledMetric(relativeTo: .body) private var titleFloor: CGFloat = LedgerRowMetrics.titleFloor
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(\.feltFonts) private var fonts

    var body: some View {
        Button(action: onSelect) {
            HStack(spacing: LedgerRowMetrics.gap) {
                mark
                    .frame(width: LedgerRowMetrics.iconSize, height: LedgerRowMetrics.iconSize)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 4) {
                    Text("Quantum account")
                        .font(.body.weight(.medium))
                        .lineLimit(1)
                    Text(statusLine)
                        .lineLimit(1)
                        .feltText(.metadata)
                        .foregroundStyle(.secondary)
                }
                .frame(minWidth: titleFloor, maxWidth: .infinity, alignment: .leading)
                if total > 0 {
                    Group {
                        if settings.hideBalances {
                            HiddenDigitsText(role: .amountRow)
                        } else {
                            Text(AmountFormatter.sats(total, useBitcoinSymbol: settings.useBitcoinSymbol))
                        }
                    }
                    .feltText(.amountRow)
                    .frame(height: FeltTextRole.amountRow.lineHeight(at: typeSize, fonts: fonts))
                    .layoutPriority(1)
                }
            }
            .padding(.horizontal, 4)
            .padding(.vertical, 16)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(accessibilityLabel)
        .accessibilityHint("Opens the quantum account")
        .accessibilityIdentifier("wallet-quantum-row")
    }

    private var total: UInt64 { account.snapshot?.total ?? 0 }

    /// The vault row's marks: open and quiet while empty, filling while a
    /// payment waits for its block, solid ink while coins are locked.
    @ViewBuilder
    private var mark: some View {
        if let snapshot = account.snapshot, snapshot.pending > 0 {
            LedgerRowIcon(glyph: .locked, tone: .filling(0.5))
        } else if total > 0 {
            LedgerRowIcon(glyph: .locked, tone: .liveProtected)
        } else {
            EmptyVaultMark()
        }
    }

    private var statusLine: String {
        guard let snapshot = account.snapshot else { return "Locked by SHRINCS" }
        if snapshot.pending > 0 { return "Waiting for a block" }
        return snapshot.total > 0 ? "Locked by SHRINCS" : "Empty"
    }

    private var accessibilityLabel: String {
        guard total > 0 else { return "Quantum account, \(statusLine)" }
        let amount = settings.hideBalances
            ? "balance hidden"
            : AmountFormatter.sats(total, useBitcoinSymbol: settings.useBitcoinSymbol)
        return "Quantum account, \(amount), \(statusLine)"
    }
}

/// The quantum account: what it holds, its address, how its next signature
/// will be made, and its payments. Laid out as the vault's screen is: the
/// amount at the top, rows under it, and the one thing to do in the bar.
struct QuantumAccountScreen: View {
    @EnvironmentObject var walletManager: WalletManager
    @EnvironmentObject var navigationManager: NavigationManager
    @ObservedObject private var account = QuantumAccountManager.shared
    @ObservedObject private var settings = SettingsManager.shared
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize

    @State private var confirmsMoveBack = false
    /// While the copy reading runs through the address, when it started.
    @State private var readingStart: Date?
    @State private var readingEndTask: Task<Void, Never>?

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                AmountLockup(
                    parts: settings.hideBalances
                        ? AmountFormatter.hiddenBalanceParts
                        : AmountFormatter.satsParts(total, useBitcoinSymbol: settings.useBitcoinSymbol),
                    role: .amountHero,
                    value: Double(total)
                )
                .padding(.top, HeroAmountMetrics.topInset)
                .padding(.horizontal, HeroAmountMetrics.sideInset)
                .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.valueRoll, value: total)
                .accessibilityIdentifier("quantum-balance")

                Text(line)
                    .lineLimit(typeSize.isAccessibilitySize ? nil : 1)
                    .minimumScaleFactor(0.5)
                    .multilineTextAlignment(.center)
                    .feltText(.body)
                    .monospacedDigit()
                    .foregroundStyle(.secondary)
                    .padding(.top, 6)
                    .padding(.horizontal, 24)
                    .contentTransition(.opacity)
                    .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.crossFade, value: line)

                addressSection
                    .padding(.top, 36)
                    .padding(.horizontal, 20)

                if let sent = account.lastSent {
                    sentSection(sent)
                        .padding(.top, 32)
                        .padding(.horizontal, 20)
                        .transition(reduceMotion ? .opacity : .opacity.combined(with: .offset(y: 8)))
                }

                signingSection
                    .padding(.top, 32)
                    .padding(.horizontal, 20)

                if let payments = account.snapshot?.payments, !payments.isEmpty {
                    paymentsSection(payments)
                        .padding(.top, 32)
                        .padding(.horizontal, 20)
                        .transition(.opacity)
                }
            }
            .padding(.bottom, 24)
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.reflow, value: account.lastSent?.txid)
            .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.arrival, value: account.snapshot?.payments.map(\.txid))
        }
        .scrollBounceBehavior(.basedOnSize)
        .accessibilityIdentifier("quantum-screen")
        .softBottomBar { bar }
        .screenTitle("Quantum account")
        .onAppear {
            account.attach(to: walletManager)
            account.startWatching()
            HapticFeedback.prepareCopyReading()
        }
        .onDisappear {
            account.stopWatching()
            readingEndTask?.cancel()
        }
        .sheet(isPresented: $confirmsMoveBack) {
            ActionConfirmationSheet(
                title: "Move back to your wallet?",
                message: "Everything in the quantum account goes back to your wallet, less the network fee. It is signed with SHRINCS.",
                actionLabel: "Move back"
            ) {
                Task { await account.moveBack() }
            }
        }
    }

    private var total: UInt64 { account.snapshot?.total ?? 0 }

    private func sats(_ value: UInt64) -> String {
        AmountFormatter.sats(value, useBitcoinSymbol: settings.useBitcoinSymbol)
    }

    /// What matters about the account right now, in one line.
    private var line: String {
        guard let snapshot = account.snapshot else {
            return account.errorMessage == nil ? "Looking at SHRINCSnet" : "Not reached yet"
        }
        if snapshot.pending > 0 { return "\(sats(snapshot.pending)) waiting for a block" }
        return snapshot.total > 0 ? "Locked by SHRINCS" : "Move bitcoin in from your wallet"
    }

    // MARK: - The bar

    /// One thing to do at a time, as on the vault: Move in while the account
    /// is empty, Move back once it holds anything, with moving more in a
    /// quiet link under it. Nothing is ever shown switched off.
    private var bar: some View {
        VStack(spacing: 12) {
            if let message = account.errorMessage {
                InlineNotice(message: message, severity: .error)
                    .opaqueTextInBar()
                    .transition(.opacity)
                    .accessibilityIdentifier("quantum-error")
            }
            if total > 0 {
                Button {
                    HapticFeedback.selection()
                    confirmsMoveBack = true
                } label: {
                    LoadingButtonLabel(title: "Move back to wallet", isLoading: account.isSending)
                }
                .flatSheetSecondaryButton()
                .opaqueInBar()
                .allowsHitTesting(!account.isSending)
                .accessibilityValue(account.isSending ? "In progress" : "")
                .accessibilityHint("Sends everything back to your wallet, signed with SHRINCS")
                .accessibilityIdentifier("quantum-move-back")

                Button("Move more in", action: moveIn)
                    .textLinkButton()
                    .accessibilityIdentifier("quantum-move-in")
            } else if account.address != nil {
                Button("Move in", action: moveIn)
                    .flatSheetSecondaryButton()
                    .opaqueInBar()
                    .accessibilityHint("Opens Send with the quantum account's address")
                    .accessibilityIdentifier("quantum-move-in")
            }
        }
        .padding(.horizontal, 20)
        .padding(.bottom, 12)
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.actionSwap, value: total > 0)
        .animation(reduceMotion ? FeltMotion.reducedFade : FeltMotion.settle, value: account.errorMessage)
    }

    private func moveIn() {
        guard let address = account.address else { return }
        HapticFeedback.selection()
        navigationManager.deliver(BitcoinRequest(address: address, amountSats: nil))
    }

    // MARK: - Sections

    private var addressSection: some View {
        VStack(alignment: .leading, spacing: 12) {
            SectionHeader(title: "Address")
            Button(action: copyAddress) {
                GroupedAddressText(address: account.address ?? Self.addressPlaceholder, readingStart: readingStart)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .opacity(account.address == nil ? 0 : 1)
                    .contentShape(Rectangle())
            }
            .buttonStyle(PressableButtonStyle())
            .disabled(account.address == nil)
            .accessibilityLabel("Address")
            .accessibilityValue(account.address ?? "")
            .accessibilityHint("Copies the address")
            .accessibilityIdentifier("quantum-address")
            Text("Pay-to-Merkle-Root: one leaf for SHRINCS, one for P-521. Tap to copy.")
                .feltText(.metadata)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    /// The same length as a real address, so nothing moves when it arrives.
    private static let addressPlaceholder = String(repeating: "x", count: 62)

    private func sentSection(_ sent: ShrincsSigned) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            SectionHeader(title: "Sent, signed with SHRINCS")
                .padding(.bottom, 4)
            PaymentMetadataRow(label: "Signature", value: Self.signatureKind(sent), layout: .history, symbol: nil)
            PaymentMetadataRow(label: "Size", value: "\(sent.vsize.formatted()) vB", layout: .history, symbol: nil)
            PaymentMetadataRow(label: "Network fee", value: sats(sent.fee), layout: .history, symbol: nil)
            PaymentMetadataRow(
                label: "Transaction ID", value: OpaqueString.middleTruncated(sent.txid), layout: .history,
                symbol: "doc.on.doc", hint: "Copies the transaction ID to clipboard"
            ) {
                UIPasteboard.general.string = sent.txid
                HapticFeedback.notification(.success)
                ConfirmationToast.show("Copied transaction ID")
            }
            if let url = BitcoinNetwork.shrincsnet.transactionExplorerURL(txid: sent.txid) {
                Link(destination: url) {
                    Text("View in the SHRINCSnet explorer")
                        .feltText(.body)
                        .foregroundStyle(.primary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.vertical, 14)
                        .contentShape(Rectangle())
                }
                .buttonStyle(PressableButtonStyle())
                .accessibilityIdentifier("quantum-explorer")
            }
        }
        .accessibilityIdentifier("quantum-sent")
    }

    /// "Stateful, 565 bytes" or, for two inputs, "2 stateless, 11,556 bytes".
    static func signatureKind(_ sent: ShrincsSigned) -> String {
        let kind = sent.signatures.allSatisfy { $0 == "stateful" } ? "Stateful" : "Stateless"
        let count = sent.signatures.count
        let prefix = count == 1 ? kind : "\(count) \(kind.lowercased())"
        return "\(prefix), \(sent.signatureBytes.formatted()) bytes"
    }

    private var signingSection: some View {
        VStack(alignment: .leading, spacing: 0) {
            SectionHeader(title: "Signing")
                .padding(.bottom, 4)
            PaymentMetadataRow(label: "Next signature", value: Self.nextSignature(account.signing), layout: .history, symbol: nil)
            PaymentMetadataRow(
                label: "Compact ones left", value: account.signing.map(Self.left) ?? "", layout: .history, symbol: nil
            )
            PaymentMetadataRow(label: "Network", value: "SHRINCSnet, test coins", layout: .history, symbol: nil)
        }
    }

    static func nextSignature(_ signing: ShrincsSigning?) -> String {
        guard let signing else { return "" }
        switch signing.kind {
        case .stateful: return "Compact, \(signing.nextSignatureBytes.formatted()) bytes"
        case .stateless: return "Stateless, \(signing.nextSignatureBytes.formatted()) bytes"
        case .exhausted: return "Stateless, all compact ones used"
        }
    }

    static func left(_ signing: ShrincsSigning) -> String {
        switch signing.kind {
        case .stateful: return "\(signing.statefulLeft) of 65"
        case .exhausted: return "None"
        // Words restored here may have signed on another phone: no counter.
        case .stateless: return "None for restored words"
        }
    }

    private func paymentsSection(_ payments: [ShrincsPayment]) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            SectionHeader(title: "Payments")
                .padding(.bottom, 4)
            ForEach(payments) { payment in
                QuantumPaymentRow(payment: payment, settings: settings)
            }
        }
    }

    // MARK: - Copy

    /// Receive's copy: the address reads through once, with its ticks.
    private func copyAddress() {
        guard let address = account.address else { return }
        UIPasteboard.general.string = address
        guard readingStart == nil else { return }
        guard !reduceMotion, !IntegrationTestConfig.shouldDisableAnimations else {
            HapticFeedback.impact(.light)
            return
        }
        let groups = GroupedAddressText.groups(of: address).count
        HapticFeedback.copyReading(groups: groups)
        readingStart = .now
        readingEndTask?.cancel()
        readingEndTask = Task { @MainActor in
            try? await Task.sleep(for: .seconds(FeltMotion.CopyReading.duration(groups: groups)))
            guard !Task.isCancelled else { return }
            readingStart = nil
        }
    }
}

/// One payment into or out of the account, in the shape of an activity row.
/// Every one is a move between the wallet and its own account, so, as with
/// the vault, none is green: settled ones in ink, waiting ones muted.
private struct QuantumPaymentRow: View {
    let payment: ShrincsPayment
    @ObservedObject var settings: SettingsManager

    var body: some View {
        HStack(spacing: LedgerRowMetrics.gap) {
            LedgerRowIcon(glyph: payment.net >= 0 ? .locked : .unlocked)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 4) {
                Text(payment.net >= 0 ? "Moved in" : "Moved out")
                    .font(.body.weight(.medium))
                    .lineLimit(1)
                Text(subtitle)
                    .feltText(.metadata)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Group {
                if settings.hideBalances {
                    HiddenDigitsText(role: .amountRow)
                } else {
                    Text(AmountFormatter.sats(payment.net.magnitude, useBitcoinSymbol: settings.useBitcoinSymbol))
                }
            }
            .feltText(.amountRow)
            .foregroundStyle(payment.height == nil ? .secondary : .primary)
        }
        .padding(.horizontal, 4)
        .padding(.vertical, 16)
        .accessibilityElement(children: .combine)
    }

    private var subtitle: String {
        guard payment.height != nil, let time = payment.time else { return "Waiting for a block" }
        return TransactionRowView.formatRelativeDates(Date(timeIntervalSince1970: TimeInterval(time))).full
    }
}
