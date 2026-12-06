import SwiftUI

#if DEBUG
/// The vault's screens with made-up states, for looking at them without a
/// vault: `SHOW_COMPONENT_CATALOG=vault-protected` and its siblings.
enum VaultCatalogPage: String {
    case row = "vault-row"
    case intro = "vault-intro"
    case movingIn = "vault-moving-in"
    case protected = "vault-protected"
    case opening = "vault-opening"
    case sending = "vault-sending"
    case movingOut = "vault-moving-out"
    case movedOut = "vault-moved-out"
    case demo = "vault-demo"
}

struct VaultCatalogView: View {
    let page: VaultCatalogPage

    private func sample(_ stage: VaultStatus.Stage) -> VaultStatus {
        VaultStatus(
            stage: stage,
            payment: stage == .movingIn || stage == .movingOut
                ? VaultStatus.Payment(
                    id: "6fff3c1d0a2b4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5a59f",
                    sentAt: Date().addingTimeInterval(stage == .movingIn ? -26 * 60 : -2 * 60),
                    fee: stage == .movingIn ? 153 : 2_122, usualWait: 10 * 60
                )
                : nil,
            amount: 15_000,
            fee: 2_122,
            address: "bc1qk22h05n5y69jze40e8m8sventx4kqec7y9gtq568aezfzqqmvkzqjdvp9f",
            expectedTries: 14_484_520, forgeryBits: 72.09
        )
    }

    private func vault(_ stage: VaultStatus.Stage) -> some View {
        VaultView(
            status: sample(stage), explorerURL: URL(string: "https://mempool.space"),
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
                        VaultRow(status: sample(.protected)) {}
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
            case .protected:
                vault(.protected)
            case .opening:
                vault(.opening(tries: 1_204_518_400))
            case .sending:
                vault(.sending)
            case .movingOut:
                vault(.movingOut)
            case .movedOut:
                vault(.movedOut)
            case .demo:
                VaultPreviewView()
            }
        }
    }
}

/// The vault's screens to tap through on a phone before the real vault
/// exists: made-up amounts on a made-up clock. No bitcoin moves.
struct VaultPreviewView: View {
    @State private var status: VaultStatus?
    @State private var clock: Task<Void, Never>?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        Group {
            if let status {
                VaultView(status: status, onMoveOut: open, onCancel: cancel, onDone: finish)
            } else {
                VaultIntroView(onMoveIn: moveIn)
            }
        }
        .onDisappear { clock?.cancel() }
    }

    private func sample(_ stage: VaultStatus.Stage) -> VaultStatus {
        VaultStatus(
            stage: stage,
            payment: stage == .movingIn || stage == .movingOut
                ? VaultStatus.Payment(
                    id: "6fff3c1d0a2b4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5a59f",
                    sentAt: Date().addingTimeInterval(stage == .movingIn ? -26 * 60 : -2 * 60),
                    fee: stage == .movingIn ? 153 : 2_122, usualWait: 10 * 60
                )
                : nil,
            amount: 15_000,
            fee: 2_122,
            address: "bc1qk22h05n5y69jze40e8m8sventx4kqec7y9gtq568aezfzqqmvkzqjdvp9f",
            expectedTries: 14_484_520, forgeryBits: 72.09
        )
    }

    /// A block arrives after three seconds.
    private func moveIn() {
        status = sample(.movingIn)
        run {
            try await Task.sleep(for: .seconds(3))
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
                tries += 6_250_000 + UInt64.random(in: 0..<400_000)
                status = sample(.opening(tries: tries))
            }
            status = sample(.movingOut)
            try await Task.sleep(for: .seconds(3))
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
