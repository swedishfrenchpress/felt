import ShrincsKit
import SwiftUI
import UIKit

/// The quantum account on the Wallet tab, on SHRINCSnet only: one row in the
/// shape of an activity row.
struct QuantumAccountRow: View {
    @ObservedObject var account: QuantumAccountManager
    @ObservedObject var settings: SettingsManager = .shared
    let onSelect: () -> Void

    var body: some View {
        Button(action: onSelect) {
            HStack(spacing: LedgerRowMetrics.gap) {
                LedgerRowIcon(glyph: .locked, tone: total > 0 ? .liveProtected : .quiet)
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
                .frame(maxWidth: .infinity, alignment: .leading)
                if total > 0 {
                    Group {
                        if settings.hideBalances {
                            HiddenDigitsText(role: .amountRow)
                        } else {
                            Text(AmountFormatter.sats(total, useBitcoinSymbol: settings.useBitcoinSymbol))
                        }
                    }
                    .feltText(.amountRow)
                    .layoutPriority(1)
                }
            }
            .padding(.horizontal, 4)
            .padding(.vertical, 16)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityHint("Opens the quantum account")
        .accessibilityIdentifier("wallet-quantum-row")
    }

    private var total: UInt64 { account.snapshot?.total ?? 0 }

    private var statusLine: String {
        guard let snapshot = account.snapshot else { return "Locked by SHRINCS" }
        if snapshot.pending > 0 { return "Waiting for a block" }
        return snapshot.total > 0 ? "Locked by SHRINCS" : "Empty"
    }
}

/// The quantum account: what it holds, its address, how its next signature
/// will be made, and the two ways coins move: in, with an ordinary payment
/// from the wallet, and back, signed with SHRINCS.
struct QuantumAccountScreen: View {
    @EnvironmentObject var walletManager: WalletManager
    @EnvironmentObject var navigationManager: NavigationManager
    @ObservedObject private var account = QuantumAccountManager.shared
    @ObservedObject private var settings = SettingsManager.shared

    @State private var confirmsMoveBack = false
    @State private var didCopy = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                balance
                addressBlock
                actions
                if let sent = account.lastSent { sentNote(sent) }
                facts
                if let payments = account.snapshot?.payments, !payments.isEmpty {
                    paymentsList(payments)
                }
            }
            .padding(.horizontal, 20)
            .padding(.top, 16)
            // Clear of the floating tab bar.
            .padding(.bottom, 120)
        }
        .refreshable { await account.refresh() }
        .screenTitle("Quantum account")
        .onAppear {
            account.attach(to: walletManager)
            account.startWatching()
        }
        .onDisappear { account.stopWatching() }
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

    // MARK: - Parts

    private var balance: some View {
        VStack(alignment: .leading, spacing: 6) {
            Group {
                if settings.hideBalances {
                    HiddenDigitsText(role: .amountRow)
                } else {
                    Text(AmountFormatter.sats(total, useBitcoinSymbol: settings.useBitcoinSymbol))
                }
            }
            .font(.system(.largeTitle, design: .default).weight(.semibold))
            .contentTransition(.numericText())
            .accessibilityIdentifier("quantum-balance")
            Text(balanceNote)
                .font(.subheadline)
                .foregroundStyle(.secondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var balanceNote: String {
        guard let snapshot = account.snapshot else {
            return account.isRefreshing ? "Looking at SHRINCSnet" : "Not looked at yet"
        }
        if snapshot.pending > 0 {
            let pending = AmountFormatter.sats(snapshot.pending, useBitcoinSymbol: settings.useBitcoinSymbol)
            return "\(pending) waiting for a block"
        }
        return snapshot.total > 0 ? "In a block, locked by SHRINCS" : "Move bitcoin in from your wallet"
    }

    private var addressBlock: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("Address")
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.secondary)
            Button(action: copyAddress) {
                GroupedAddressText(address: account.address ?? "tb1z")
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .redacted(reason: account.address == nil ? .placeholder : [])
            }
            .buttonStyle(.plain)
            .disabled(account.address == nil)
            .accessibilityLabel(didCopy ? "Address copied" : "Copy address")
            .accessibilityIdentifier("quantum-address")
            Text(didCopy ? "Copied" : "A Pay-to-Merkle-Root address: one leaf for SHRINCS, one for P-521. Tap to copy.")
                .font(.footnote)
                .foregroundStyle(.secondary)
                .animation(FeltMotion.flip, value: didCopy)
        }
    }

    private var actions: some View {
        VStack(spacing: 12) {
            if let message = account.errorMessage {
                InlineNotice(message: message, severity: .error)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityIdentifier("quantum-error")
            }
            Button("Move in") {
                guard let address = account.address else { return }
                HapticFeedback.selection()
                navigationManager.deliver(BitcoinRequest(address: address, amountSats: nil))
            }
            .flatSheetSecondaryButton()
            .disabled(account.address == nil)
            .accessibilityHint("Opens Send with the quantum account's address")
            .accessibilityIdentifier("quantum-move-in")

            Button {
                HapticFeedback.selection()
                confirmsMoveBack = true
            } label: {
                LoadingButtonLabel(title: "Move back", isLoading: account.isSending)
            }
            .flatSheetSecondaryButton()
            .disabled(total == 0 || account.isSending)
            .accessibilityHint("Sends everything back to your wallet, signed with SHRINCS")
            .accessibilityIdentifier("quantum-move-back")
        }
    }

    private func sentNote(_ sent: ShrincsSigned) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("Sent, signed with SHRINCS")
                .font(.body.weight(.semibold))
            Text(Self.signatureSummary(sent))
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
            if let url = BitcoinNetwork.shrincsnet.transactionExplorerURL(txid: sent.txid) {
                Link("View on the SHRINCSnet explorer", destination: url)
                    .font(.subheadline)
                    .foregroundStyle(.primary)
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("quantum-sent")
    }

    static func signatureSummary(_ sent: ShrincsSigned) -> String {
        let kind = sent.signatures.allSatisfy { $0 == "stateful" } ? "stateful" : "stateless"
        let inputs = sent.signatures.count == 1 ? "1 input" : "\(sent.signatures.count) inputs"
        return "\(inputs), \(kind), \(sent.signatureBytes.formatted()) bytes of signature. "
            + "\(sent.vsize.formatted()) vB, fee \(sent.fee.formatted()) sat."
    }

    private var facts: some View {
        VStack(alignment: .leading, spacing: 12) {
            fact("Next signature", Self.nextSignature(account.signing))
            fact("Compact signatures left", account.signing.map(Self.left) ?? "")
            fact("Network", "SHRINCSnet, test coins")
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
        case .stateless: return "None on this phone (restored words)"
        }
    }

    private func fact(_ label: String, _ value: String) -> some View {
        HStack(alignment: .firstTextBaseline) {
            Text(label).foregroundStyle(.secondary)
            Spacer(minLength: 16)
            Text(value).multilineTextAlignment(.trailing)
        }
        .font(.subheadline)
        .accessibilityElement(children: .combine)
    }

    private func paymentsList(_ payments: [ShrincsPayment]) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            Text("Payments")
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.secondary)
                .padding(.bottom, 6)
            ForEach(payments) { payment in
                HStack(spacing: LedgerRowMetrics.gap) {
                    LedgerRowIcon(glyph: payment.net >= 0 ? .incoming : .outgoing)
                        .accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(payment.net >= 0 ? "Moved in" : "Moved out")
                            .font(.body.weight(.medium))
                        Text(payment.height.map { "In block \(BlockConfirmation.height($0))" } ?? "Waiting for a block")
                            .feltText(.metadata)
                            .foregroundStyle(.secondary)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    Text(AmountFormatter.sats(payment.net.magnitude, useBitcoinSymbol: settings.useBitcoinSymbol))
                        .feltText(.amountRow)
                        .foregroundStyle(payment.net >= 0 ? .primary : .secondary)
                }
                .padding(.vertical, 12)
                .accessibilityElement(children: .combine)
            }
        }
    }

    private func copyAddress() {
        guard let address = account.address else { return }
        UIPasteboard.general.string = address
        HapticFeedback.impact(.light)
        didCopy = true
        Task {
            try? await Task.sleep(for: .seconds(1.6))
            didCopy = false
        }
    }
}
