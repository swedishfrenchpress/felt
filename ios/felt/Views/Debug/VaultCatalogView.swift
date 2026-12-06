import SwiftUI

#if DEBUG
/// The vault's screens with made-up states, for looking at them without a
/// vault: `SHOW_COMPONENT_CATALOG=vault-protected` and its siblings.
enum VaultCatalogPage: String {
    case row = "vault-row"
    case intro = "vault-intro"
    case movingIn = "vault-moving-in"
    case movingInLate = "vault-moving-in-late"
    case protected = "vault-protected"
    case guarding = "vault-guarding"
    case opening = "vault-opening"
    case sending = "vault-sending"
    case movingOut = "vault-moving-out"
    case movedOut = "vault-moved-out"
    case settled = "vault-settled"
    case demo = "vault-demo"
}

/// Made-up vault states on a made-up chain, shared by the catalogue and the demo.
enum VaultSamples {
    /// The newest block in the samples.
    static let tip: UInt32 = 978_929

    static func status(
        _ stage: VaultStatus.Stage, tip: UInt32 = tip, late: Bool = false, now: Date = Date()
    ) -> VaultStatus {
        let waiting = stage == .movingIn || stage == .movingOut
        var status = VaultStatus(
            stage: stage,
            payment: waiting
                ? VaultStatus.Payment(
                    id: "6fff3c1d0a2b4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5a59f",
                    sentAt: now.addingTimeInterval(late ? -26 * 60 : -4 * 60),
                    fee: stage == .movingIn ? 153 : 2_122, usualWait: 10 * 60
                )
                : nil,
            amount: 15_000,
            fee: 2_122,
            address: "bc1qk22h05n5y69jze40e8m8sventx4kqec7y9gtq568aezfzqqmvkzqjdvp9f",
            expectedTries: 14_484_520, forgeryBits: 72.09
        )
        switch stage {
        case .movingIn: break
        case .protected, .opening, .sending: status.inHeight = tip - 1
        case .movingOut: status.inHeight = tip - 2
        case .movedOut: status.inHeight = tip - 3; status.outHeight = tip
        }
        return status
    }
}

struct VaultCatalogView: View {
    let page: VaultCatalogPage

    private func vault(_ stage: VaultStatus.Stage, late: Bool = false) -> some View {
        VaultView(
            status: VaultSamples.status(stage, late: late), blocks: CatalogSamples.blocks(tip: VaultSamples.tip),
            explorerURL: URL(string: "https://mempool.space"),
            publicListURL: VaultExplainer.publicListURL,
            onMoveOut: {}, onCancel: {}, onDone: {}
        )
    }

    var body: some View {
        NavigationStack {
            switch page {
            case .row:
                ScrollView {
                    VStack(alignment: .leading, spacing: 0) {
                        SectionHeader(title: "Vault")
                            .padding(.horizontal, 4)
                            .padding(.top, 16)
                            .padding(.bottom, 14)
                        VaultRow(status: VaultSamples.status(.protected)) {}
                        SectionHeader(title: "Recent activity")
                            .padding(.horizontal, 4)
                            .padding(.top, 16)
                            .padding(.bottom, 14)
                        ForEach(CatalogSamples.rows.prefix(3)) { transaction in
                            TransactionRowView(transaction: transaction) {}
                        }
                    }
                    .padding(.horizontal, 16)
                }
            case .intro:
                VaultIntroView {}
            case .movingIn:
                vault(.movingIn)
            case .movingInLate:
                vault(.movingIn, late: true)
            case .protected:
                vault(.protected)
            case .guarding:
                // Five blocks after the vault's own: its block has left the strip.
                VaultView(
                    status: VaultSamples.status(.protected), blocks: CatalogSamples.blocks(tip: VaultSamples.tip + 4),
                    explorerURL: URL(string: "https://mempool.space"), publicListURL: VaultExplainer.publicListURL,
                    onMoveOut: {}, onCancel: {}, onDone: {}
                )
            case .opening:
                vault(.opening(tries: 3_204_518))
            case .sending:
                vault(.sending)
            case .movingOut:
                vault(.movingOut)
            case .movedOut:
                vault(.movedOut)
            case .settled:
                // Four blocks after the one that brought it back: the vault's
                // grid with its check.
                VaultView(
                    status: VaultSamples.status(.movedOut), blocks: CatalogSamples.blocks(tip: VaultSamples.tip + 4),
                    explorerURL: URL(string: "https://mempool.space"), publicListURL: VaultExplainer.publicListURL,
                    onMoveOut: {}, onCancel: {}, onDone: {}
                )
            case .demo:
                VaultPreviewView()
            }
        }
    }
}

/// The vault's screens to tap through on a phone before the real vault
/// exists: made-up amounts on a made-up clock and a made-up chain, where a
/// block comes three seconds after each payment. No bitcoin moves.
struct VaultPreviewView: View {
    @State private var status: VaultStatus?
    @State private var tip = VaultSamples.tip
    @State private var clock: Task<Void, Never>?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        Group {
            if let status {
                VaultView(
                    status: status, blocks: CatalogSamples.blocks(tip: tip),
                    onMoveOut: open, onCancel: cancel, onDone: finish
                )
            } else {
                VaultIntroView(onMoveIn: moveIn)
            }
        }
        .onDisappear { clock?.cancel() }
    }

    private func sample(_ stage: VaultStatus.Stage) -> VaultStatus {
        var sample = VaultSamples.status(stage, tip: tip)
        // In the demo the payment has only just gone out.
        if var payment = sample.payment {
            payment.sentAt = Date().addingTimeInterval(-60)
            sample.payment = payment
        }
        // Its blocks are the ones the demo mined.
        sample.inHeight = inHeight
        if stage == .movedOut { sample.outHeight = tip }
        return sample
    }

    @State private var inHeight: UInt32?

    /// A block arrives after three seconds.
    private func moveIn() {
        inHeight = nil
        status = sample(.movingIn)
        run {
            try await Task.sleep(for: .seconds(3))
            tip += 1
            inHeight = tip
            status = sample(.protected)
        }
    }

    /// The search counts for eight seconds, then the payment takes three more.
    private func open() {
        run {
            var tries: UInt64 = 0
            status = sample(.opening(tries: tries))
            for _ in 0..<32 {
                try await Task.sleep(for: .milliseconds(250))
                tries += 450_000 + UInt64.random(in: 0..<40_000)
                status = sample(.opening(tries: tries))
            }
            status = sample(.movingOut)
            try await Task.sleep(for: .seconds(4))
            tip += 1
            status = sample(.movedOut)
        }
    }

    private func cancel() {
        clock?.cancel()
        status = sample(.protected)
    }

    private func finish() {
        clock?.cancel()
        status = nil
        dismiss()
    }

    private func run(_ work: @escaping @MainActor () async throws -> Void) {
        clock?.cancel()
        clock = Task { @MainActor in try? await work() }
    }
}
#endif
