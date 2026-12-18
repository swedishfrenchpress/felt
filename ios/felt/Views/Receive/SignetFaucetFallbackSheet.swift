import SafariServices
import SwiftUI
import UIKit

/// Fallback faucets offered when felt's Signet faucet cannot dispense coins
/// right now. Tapping either row copies the user's Signet address and opens
/// the faucet in an in-app browser so they return directly to Receive.
struct SignetFaucetFallbackSheet: View {
    let reason: SignetFaucetError
    let address: String
    let onRetry: () -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    @State private var contentHeight: CGFloat = 0
    @State private var activeRowID: String?
    @State private var openTask: Task<Void, Never>?
    @State private var browserURL: IdentifiableURL?

    private struct FallbackFaucet: Identifiable {
        let id: String
        let name: String
        let host: String
        let url: URL
    }

    private static let fallbacks: [FallbackFaucet] = [
        FallbackFaucet(
            id: "bitcoinsignetfaucet",
            name: "The Signet Faucet",
            host: "bitcoinsignetfaucet.com",
            url: URL(string: "https://bitcoinsignetfaucet.com/")!
        ),
        FallbackFaucet(
            id: "bublina",
            name: "Bublina Signet Faucet",
            host: "signet257.bublina.eu.org",
            url: URL(string: "https://signet257.bublina.eu.org/")!
        ),
    ]

    private var title: String {
        switch reason {
        case .empty:
            "Faucet is empty"
        case .busy:
            "Waiting for a block"
        case .unreachable, .invalidAddress, .rateLimited, .refused:
            "Faucet unavailable"
        }
    }

    private var message: String {
        switch reason {
        case .empty:
            "felt's Signet faucet has no test bitcoin left right now. Tap another faucet below to copy your address and open it."
        case .busy:
            "felt's Signet faucet is waiting for the next block. Tap another faucet below to copy your address and open it."
        case .unreachable, .invalidAddress, .rateLimited, .refused:
            "felt's Signet faucet didn't respond. Tap another faucet below to copy your address and open it."
        }
    }

    var body: some View {
        ScrollView {
            VStack(spacing: 20) {
                VStack(spacing: 8) {
                    Text(title)
                        .font(.title2.weight(.semibold))
                        .multilineTextAlignment(.center)
                        .accessibilityAddTraits(.isHeader)

                    Text(message)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .fixedSize(horizontal: false, vertical: true)
                }

                VStack(spacing: 0) {
                    ForEach(Self.fallbacks) { faucet in
                        if faucet.id != Self.fallbacks.first?.id {
                            Rectangle()
                                .fill(Color(.separator))
                                .frame(height: 0.5)
                                .padding(.leading, 16)
                        }
                        faucetRow(faucet)
                    }
                }
                .quietSurface(in: RoundedRectangle(cornerRadius: 14, style: .continuous), interactive: true)
                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))

                VStack(spacing: 8) {
                    Button("Try Again") {
                        HapticFeedback.selection()
                        dismiss()
                        onRetry()
                    }
                    .flatSheetSecondaryButton()
                    .accessibilityIdentifier("receive-faucet-fallback-retry")

                    Button("Check faucet status") {
                        HapticFeedback.selection()
                        browserURL = IdentifiableURL(url: SignetFaucetClient.shared.baseURL)
                    }
                    .textLinkButton()
                    .accessibilityIdentifier("receive-faucet-status-link")
                }
            }
            .padding(.horizontal, 24)
            .padding(.vertical, 20)
            .contentFitMeasured { contentHeight = $0 }
        }
        .scrollBounceBehavior(.basedOnSize)
        .contentFitDetent(contentHeight, estimate: 380, navigationBar: false)
        .presentationDragIndicator(.visible)
        .compactBottomSheetSurface()
        .accessibilityIdentifier("receive-faucet-fallback-sheet")
        .onDisappear {
            openTask?.cancel()
            openTask = nil
        }
        .sheet(item: $browserURL) { target in
            SafariSheet(url: target.url)
                .ignoresSafeArea()
        }
    }

    private func faucetRow(_ faucet: FallbackFaucet) -> some View {
        let isCopied = activeRowID == faucet.id
        return Button {
            copyAndOpen(faucet)
        } label: {
            HStack(spacing: 12) {
                ZStack(alignment: .leading) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(faucet.name)
                            .font(.body.weight(.semibold))
                            .foregroundStyle(.primary)
                        Text(faucet.host)
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                    .blur(radius: isCopied && !reduceMotion ? 2 : 0)
                    .opacity(isCopied ? 0 : 1)
                    .animation(labelAnimation(leaving: isCopied), value: isCopied)

                    VStack(alignment: .leading, spacing: 2) {
                        Text("Address copied")
                            .font(.body.weight(.semibold))
                            .foregroundStyle(.primary)
                        Text("Opening \(faucet.host)")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                    .blur(radius: !isCopied && !reduceMotion ? 2 : 0)
                    .opacity(isCopied ? 1 : 0)
                    .animation(labelAnimation(leaving: !isCopied), value: isCopied)
                }

                Spacer(minLength: 8)

                Image(systemName: "arrow.up.right")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.secondary)
                    .accessibilityHidden(true)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 14)
            .contentShape(Rectangle())
        }
        .buttonStyle(PressableButtonStyle())
        .accessibilityLabel(faucet.name)
        .accessibilityHint("Copies your Signet address and opens \(faucet.host)")
        .accessibilityIdentifier("receive-faucet-fallback-\(faucet.id)")
    }

    private func labelAnimation(leaving: Bool) -> Animation {
        if reduceMotion { return FeltMotion.reducedFade }
        return leaving ? FeltMotion.labelOut : FeltMotion.labelIn
    }

    private func copyAndOpen(_ faucet: FallbackFaucet) {
        UIPasteboard.general.string = address
        HapticFeedback.impact(.light)
        activeRowID = faucet.id
        openTask?.cancel()

        if reduceMotion {
            browserURL = IdentifiableURL(url: faucet.url)
            activeRowID = nil
            return
        }

        openTask = Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(160))
            guard !Task.isCancelled else { return }
            browserURL = IdentifiableURL(url: faucet.url)
            try? await Task.sleep(for: .milliseconds(400))
            guard !Task.isCancelled else { return }
            activeRowID = nil
        }
    }
}

private struct IdentifiableURL: Identifiable {
    let url: URL
    var id: String { url.absoluteString }
}

private struct SafariSheet: UIViewControllerRepresentable {
    let url: URL

    func makeUIViewController(context: Context) -> SFSafariViewController {
        SFSafariViewController(url: url)
    }

    func updateUIViewController(_ uiViewController: SFSafariViewController, context: Context) {}
}
