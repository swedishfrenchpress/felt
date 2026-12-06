import SwiftUI

#if DEBUG
/// PROTOTYPE. Three answers to one question: what should an empty wallet show
/// about the vault, on the Wallet tab and on the vault's own screen, so the two
/// stop reading as two different apps? Nothing outside this folder uses these
/// views, apart from the debug row that opens them. Delete the folder once a
/// direction is chosen.
///
/// Each variant draws both screens. The picker flips the variant and keeps the
/// screen, so the same screen can be compared across all three.
struct EmptyStatesPrototype: View {
    static let names = ["Family", "Zero", "Path"]

    enum Screen { case wallet, vault }

    @AppStorage("prototype.emptyStates.variant") private var variant = 0
    @State private var screen: Screen = .wallet
    @EnvironmentObject private var navigationManager: NavigationManager

    var body: some View {
        Group {
            switch (variant, screen) {
            case (1, .wallet): ZeroWallet(openVault: openVault)
            case (1, .vault): ZeroVault(receive: receive)
            case (2, .wallet): PathWallet(openVault: openVault, receive: receive)
            case (2, .vault): PathVault(receive: receive)
            case (_, .wallet): FamilyWallet(openVault: openVault)
            case (_, .vault): FamilyVault(receive: receive)
            }
        }
        // A new variant is a new view: nothing carries over, nothing animates.
        .id("\(variant)-\(screen)")
        .navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(screen == .vault)
        .toolbar {
            if screen == .vault {
                ToolbarItem(placement: .topBarLeading) {
                    Button {
                        screen = .wallet
                    } label: {
                        Image(systemName: "chevron.left")
                            .font(.body.weight(.semibold))
                            .toolbarIconTapTarget()
                    }
                    .accessibilityLabel("Back")
                    .accessibilityIdentifier("proto-back")
                }
            }
            ToolbarItem(placement: .principal) {
                ProtoPicker(names: Self.names, selection: $variant)
            }
        }
    }

    private func openVault() { screen = .vault }
    private func receive() { navigationManager.selectedTab = .receive }
}

// MARK: - Shared pieces

/// The wallet's balance, where the Wallet tab puts it.
private struct ProtoBalance: View {
    var body: some View {
        AmountLockup(parts: AmountFormatter.satsParts(0, useBitcoinSymbol: false), role: .amountHero)
            .padding(.top, HeroAmountMetrics.topInset)
            .padding(.horizontal, HeroAmountMetrics.sideInset)
            .frame(maxWidth: .infinity)
    }
}

/// The app's empty state, with any picture: the same sizes and type as
/// `NativeEmptyState` at full screen.
private struct ProtoEmptyBlock: View {
    let asset: String
    let title: String
    let line: String

    var body: some View {
        VStack(spacing: 12) {
            Image(asset)
                .resizable()
                .interpolation(.high)
                .scaledToFit()
                .frame(width: 140, height: 140)
                .accessibilityHidden(true)
            VStack(spacing: 4) {
                Text(title)
                    .font(.title2.weight(.semibold))
                    .multilineTextAlignment(.center)
                Text(line)
                    .font(.body)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .padding(.horizontal, 32)
        .accessibilityElement(children: .combine)
    }
}

/// "What to know first": the three facts, on request.
private struct ProtoFactsLink: View {
    @State private var showsFacts = false

    var body: some View {
        Button("What to know first") { showsFacts = true }
            .buttonStyle(.plain)
            .font(.subheadline.weight(.medium))
            .underline()
            .foregroundStyle(.secondary)
            .accessibilityIdentifier("proto-facts")
            .sheet(isPresented: $showsFacts) {
                VStack(alignment: .leading, spacing: 24) {
                    Text("What to know first")
                        .font(.title2.weight(.semibold))
                    VaultFactList(facts: VaultFact.beforeFirstUse)
                }
                .padding(24)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                .presentationDetents([.medium])
                .presentationDragIndicator(.visible)
            }
    }
}

private struct ProtoReceiveButton: View {
    let action: () -> Void

    var body: some View {
        // Quiet on purpose: receiving is not this screen's main action.
        Button("Receive bitcoin", action: action)
            .flatSheetSecondaryButton()
            .padding(.horizontal, 24)
            .padding(.bottom, 8)
            .accessibilityIdentifier("proto-receive")
    }
}

// MARK: - 1. Family: both screens are the same kind of empty state

/// A chrome object, a title, one line. The vault gets its own object.
private struct FamilyWallet: View {
    let openVault: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            ProtoBalance()
            Spacer(minLength: 24)
            ProtoEmptyBlock(
                asset: "ArtworkBall", title: "No Activity Yet",
                line: "Your recent payments will show up here."
            )
            Spacer(minLength: 24)
            Button(action: openVault) {
                HStack(spacing: 14) {
                    Image("ArtworkPadlock")
                        .resizable()
                        .interpolation(.high)
                        .scaledToFit()
                        .frame(width: 44, height: 44)
                    VStack(alignment: .leading, spacing: 4) {
                        Text("Quantum vault")
                            .font(.body.weight(.medium))
                        Text("Empty")
                            .cashuText(.metadata)
                            .foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 8)
                    Image(systemName: "chevron.right")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(.tertiary)
                }
                .padding(.horizontal, 20)
                .padding(.vertical, 14)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("proto-vault-entry")
            .padding(.bottom, 8)
        }
    }
}

private struct FamilyVault: View {
    let receive: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            Spacer(minLength: 24)
            ProtoEmptyBlock(
                asset: "ArtworkPadlock", title: "Nothing in the Vault",
                line: "Bitcoin here is locked by hashes, not by a signature a quantum computer could forge."
            )
            ProtoFactsLink()
                .padding(.top, 16)
            Spacer(minLength: 24)
            Spacer(minLength: 24)
        }
        .frame(maxWidth: .infinity)
        .safeAreaInset(edge: .bottom) { ProtoReceiveButton(action: receive) }
        .navigationTitle("Quantum vault")
    }
}

// MARK: - 2. Zero: neither screen is an empty state, both are a balance

/// The wallet holds 0 sat and the vault holds 0 sat: the same screen twice,
/// with the amount in the same place. No picture, no special first-time page.
private struct ZeroWallet: View {
    let openVault: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            ProtoBalance()
            SectionHeader(title: "Vault")
                .padding(.horizontal, 4)
                .padding(.top, 40)
                .padding(.bottom, 14)
            Button(action: openVault) {
                HStack(spacing: 14) {
                    VaultMark()
                    Text("Quantum vault")
                        .font(.body.weight(.medium))
                    Spacer(minLength: 8)
                    Text(AmountFormatter.sats(0, useBitcoinSymbol: false))
                        .cashuText(.amountRow)
                        .foregroundStyle(.secondary)
                }
                .padding(.horizontal, 4)
                .padding(.vertical, 16)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("proto-vault-entry")
            SectionHeader(title: "Recent activity")
                .padding(.horizontal, 4)
                .padding(.top, 16)
                .padding(.bottom, 14)
            Text("No payments yet")
                .cashuText(.body)
                .foregroundStyle(.secondary)
                .padding(.horizontal, 4)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 16)
    }
}

private struct ZeroVault: View {
    let receive: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            ProtoBalance()
            Text("Empty")
                .cashuText(.body)
                .foregroundStyle(.secondary)
                .padding(.top, 6)
            StepTracker(labels: ["Moved in", "Protected", "Moved out"], current: -1)
                .padding(.top, 36)
                .padding(.horizontal, 24)
            ProtoFactsLink()
                .padding(.top, 32)
            Spacer(minLength: 0)
        }
        .safeAreaInset(edge: .bottom) { ProtoReceiveButton(action: receive) }
        .navigationTitle("Quantum vault")
    }
}

// MARK: - 3. Path: both screens show the same three steps

/// An empty wallet is the start of a short journey, and both screens show
/// where you are on it. One tracker, one button, the same on both.
private struct PathWallet: View {
    let openVault: () -> Void
    let receive: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            ProtoBalance()
            ProtoPath()
                .padding(.top, 44)
            Text("Receive some bitcoin, then try the quantum vault.")
                .cashuText(.body)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .padding(.top, 28)
                .padding(.horizontal, 32)
            Button("About the vault", action: openVault)
                .buttonStyle(.plain)
                .font(.subheadline.weight(.medium))
                .underline()
                .foregroundStyle(.secondary)
                .padding(.top, 14)
                .accessibilityIdentifier("proto-vault-entry")
            Spacer(minLength: 0)
        }
        .safeAreaInset(edge: .bottom) { ProtoReceiveButton(action: receive) }
    }
}

private struct PathVault: View {
    let receive: () -> Void

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                ProtoBalance()
                ProtoPath()
                    .padding(.top, 44)
                VaultFactList(facts: VaultFact.beforeFirstUse)
                    .padding(.top, 36)
                    .padding(.horizontal, 24)
            }
            .padding(.bottom, 24)
        }
        .scrollBounceBehavior(.basedOnSize)
        .safeAreaInset(edge: .bottom) { ProtoReceiveButton(action: receive) }
        .navigationTitle("Quantum vault")
    }
}

private struct ProtoPath: View {
    var body: some View {
        StepTracker(labels: ["Receive", "Move into vault", "Move back"], current: 0)
            .padding(.horizontal, 24)
    }
}
#endif
