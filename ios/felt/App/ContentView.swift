import SwiftUI
import LocalAuthentication

struct ContentView: View {
    @EnvironmentObject var walletManager: WalletManager
    @EnvironmentObject var navigationManager: NavigationManager
    @ObservedObject private var appLock = AppLockManager.shared
    /// The onboarding→wallet handoff. Owned here — above the root gate —
    /// so the curtain survives the onboarding teardown it conceals.
    @StateObject private var handoff = OnboardingHandoffCoordinator()

    var body: some View {
        // ZStack (not Group) so the outgoing and incoming roots overlap and truly
        // cross-dissolve. The animation is value-scoped to `needsOnboarding` only,
        // so finishing onboarding/restore fades into the wallet, while the
        // cold-launch LoadingView → root swap stays instant for returning users.
        ZStack {
            if walletManager.isInitialized {
                if walletManager.needsOnboarding {
                    OnboardingView()
                        .transition(.opacity)
                } else {
                    MainTabView()
                        .transition(.opacity)
                }
            } else {
                LoadingView()
                    .transition(.opacity)
            }

            // The handoff curtain — onboarding's closing beat. While it
            // covers the screen the gate flips beneath it unseen.
            if let session = handoff.session {
                OnboardingHandoffOverlay(session: session, coordinator: handoff)
                    .zIndex(2)
            }
        }
        // Suppressed while a handoff session runs: the curtain is the
        // transition, and the root swap must be instant under its cover.
        // (`completeOnboarding` flips the flag with no `withAnimation`, so
        // this value-scoped modifier is the only animator of the swap.)
        .animation(
            handoff.session == nil ? .easeInOut(duration: 0.35) : nil,
            value: walletManager.needsOnboarding
        )
        .onChange(of: navigationManager.heldDeepLink) { deliverDeepLinkIfReady() }
        .onChange(of: walletManager.isRuntimeReady, initial: true) { deliverDeepLinkIfReady() }
        .onChange(of: walletManager.needsOnboarding) { oldNeedsOnboarding, newNeedsOnboarding in
            if !oldNeedsOnboarding && newNeedsOnboarding {
                navigationManager.clearPendingRequests()
            }
            deliverDeepLinkIfReady()
        }
        .onChange(of: appLock.isLocked) { deliverDeepLinkIfReady() }
        .environmentObject(handoff)
    }

    /// A `bitcoin:` link waits for an unlocked, ready wallet before it opens
    /// the Send tab. Nothing is dropped: it is delivered on the next change.
    private func deliverDeepLinkIfReady() {
        guard navigationManager.heldDeepLink != nil,
              walletManager.isRuntimeReady,
              !walletManager.needsOnboarding,
              !appLock.isLocked else { return }
        navigationManager.deliverHeldDeepLink(network: walletManager.network)
    }
}

struct LoadingView: View {
    var body: some View {
        VStack(spacing: 20) {
            ProgressView()
                .scaleEffect(1.5)
            Text("Loading Wallet...")
                .font(.headline)
                .foregroundStyle(.secondary)
        }
    }
}

/// The app's three tabs: Receive, the wallet, Send. Icons only; each carries
/// its name for VoiceOver.
struct MainTabView: View {
    @EnvironmentObject var walletManager: WalletManager
    @EnvironmentObject var navigationManager: NavigationManager

    var body: some View {
        TabView(selection: $navigationManager.selectedTab) {
            ReceiveView(isSelected: navigationManager.selectedTab == .receive)
                .tabItem {
                    Label("Receive", systemImage: "arrow.down")
                        .labelStyle(.iconOnly)
                }
                .accessibilityIdentifier("tab-receive")
                .tag(AppTab.receive)

            MainWalletView(isSelected: navigationManager.selectedTab == .wallet)
                .tabItem {
                    Label("Wallet", systemImage: "bitcoinsign")
                        .labelStyle(.iconOnly)
                }
                .accessibilityIdentifier("tab-wallet")
                .tag(AppTab.wallet)

            SendView(isSelected: navigationManager.selectedTab == .send)
                .tabItem {
                    Label("Send", systemImage: "arrow.up")
                        .labelStyle(.iconOnly)
                }
                .accessibilityIdentifier("tab-send")
                .tag(AppTab.send)
        }
    }
}

// MARK: - App Lock

/// Owns the biometric/passcode app-lock gate. A UI gate only — it never touches
/// the Keychain or the wallet's store, so funds can't be bricked by a failed unlock.
@MainActor
final class AppLockManager: ObservableObject {
    static let shared = AppLockManager()

    /// Drives the full-screen lock gate.
    @Published private(set) var isLocked: Bool
    /// True while a biometric/passcode evaluation is in flight.
    @Published private(set) var isAuthenticating = false
    /// Drives the app-switcher privacy cover, independent of `isLocked`.
    @Published private(set) var isObscured = false

    /// Active sensitive screens (such as seed display or restore) that require
    /// the app-switcher privacy cover even when App Lock is off.
    private var sensitiveScreens: Set<UUID> = []

    /// Monotonic time the app last resigned active; consumed on return.
    /// ContinuousClock advances across device sleep and ignores wall-clock edits.
    private var backgroundedAt: ContinuousClock.Instant?
    /// True if `appBecameActive()` fired while an auth evaluation was still
    /// unwinding, so the grace check runs as soon as `isAuthenticating` clears.
    private var pendingActiveCheck = false
    /// Time away shorter than this doesn't re-lock: five minutes, so a quick
    /// trip to another app never asks again.
    private let gracePeriod: Duration = .seconds(5 * 60)

    private let enabled: @MainActor () -> Bool
    private let available: @MainActor () -> Bool
    private let now: () -> ContinuousClock.Instant
    private let evaluation: ((String) async -> Bool)?
    private var isEnabled: Bool { enabled() }

    init(
        enabled: @escaping @MainActor () -> Bool = { SettingsManager.shared.appLockEnabled },
        available: @escaping @MainActor () -> Bool = { AppLockManager.canEvaluate() },
        now: @escaping () -> ContinuousClock.Instant = { ContinuousClock.now },
        evaluation: ((String) async -> Bool)? = nil
    ) {
        self.enabled = enabled
        self.available = available
        self.now = now
        self.evaluation = evaluation
        isLocked = enabled() && available()
    }

    /// Whether `deviceOwnerAuthentication` (biometrics OR passcode) is available.
    /// False only when no device passcode is set at all.
    static func canEvaluate() -> Bool {
        #if DEBUG
        if let outcome = authenticationFixture {
            return outcome != "unavailable"
        }
        #endif
        var error: NSError?
        let ok = LAContext().canEvaluatePolicy(.deviceOwnerAuthentication, error: &error)
        if !ok {
            AppLogger.security.warning("App lock unavailable: \(error?.localizedDescription ?? "unknown")")
        }
        return ok
    }

    /// Runs one biometric/passcode evaluation. Returns `true` on success.
    @discardableResult
    func authenticate(reason: String = "Unlock your wallet") async -> Bool {
        await authenticate(reason: reason, succeedWhenUnavailable: true)
    }

    /// Asked before a payment is sent, when App Lock and its sending switch
    /// are both on. With no passcode left on the phone it lets the payment
    /// through, as unlocking does.
    func authenticateToSend() async -> Bool {
        await authenticate(reason: "Confirm to send bitcoin", succeedWhenUnavailable: true)
    }

    /// Enabling a lock must require a successful device-owner challenge.
    /// Runtime unlocking may still recover when device authentication disappears.
    func authenticateForAppLockEnablement() async -> Bool {
        await authenticate(reason: "Confirm to enable App Lock", succeedWhenUnavailable: false)
    }

    #if DEBUG
    private static var authenticationFixture: String? {
        guard IntegrationTestConfig.shouldUseDeterministicUIRuntime else { return nil }
        return ProcessInfo.processInfo.environment["UITEST_AUTHENTICATION"]
    }
    #endif

    private func authenticate(reason: String, succeedWhenUnavailable: Bool) async -> Bool {
        guard !isAuthenticating else { return false }
        isAuthenticating = true
        defer {
            isAuthenticating = false
            if pendingActiveCheck {
                pendingActiveCheck = false
                appBecameActive()
            }
        }

        if let evaluation {
            let success = await evaluation(reason)
            if success { unlock() }
            return success
        }

        #if DEBUG
        if let outcome = Self.authenticationFixture {
            let success = outcome == "allow" || (outcome == "unavailable" && succeedWhenUnavailable)
            if success { unlock() }
            return success
        }
        #endif

        // A fresh context per evaluation is mandatory: reusing one short-circuits
        // auth and caches stale enrollment / biometryType.
        let context = LAContext()
        context.localizedFallbackTitle = ""

        var policyError: NSError?
        guard context.canEvaluatePolicy(.deviceOwnerAuthentication, error: &policyError) else {
            // Runtime recovery can allow access without a passcode, but a new
            // App Lock must never be enabled without a successful challenge.
            AppLogger.security.warning("Device-owner authentication unavailable: \(policyError?.localizedDescription ?? "unknown")")
            if succeedWhenUnavailable { unlock() }
            return succeedWhenUnavailable
        }

        do {
            let success = try await context.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: reason)
            if success { unlock() }
            return success
        } catch {
            // User cancelled / failed → stay locked; the lock view offers a retry.
            AppLogger.security.info("Authentication not completed")
            return false
        }
    }

    private func unlock() {
        isLocked = false
        isObscured = false
        backgroundedAt = nil
    }

    /// Marks whether a sensitive screen (such as seed display or entry) is
    /// visible so the privacy cover protects app-switcher snapshots even when
    /// App Lock is off.
    func setSensitiveScreen(_ id: UUID, active: Bool) {
        if active {
            sensitiveScreens.insert(id)
        } else {
            sensitiveScreens.remove(id)
            if !isEnabled, sensitiveScreens.isEmpty, !isLocked {
                isObscured = false
            }
        }
    }

    // MARK: Scene phase

    /// Call on `.inactive`. Raises the privacy cover and starts the grace
    /// clock. Ignored while we're driving our own auth sheet.
    func appResignedActive() {
        guard !isAuthenticating else { return }
        if isEnabled {
            if backgroundedAt == nil { backgroundedAt = now() }
            isObscured = true
        } else if !sensitiveScreens.isEmpty {
            isObscured = true
        }
    }

    /// Call on `UIScene.didEnterBackgroundNotification`. Always records the
    /// background timestamp and raises the privacy cover even while a biometric
    /// prompt is in flight, so backgrounding mid-Face ID cannot bypass the
    /// grace clock or leak balances/seed words into the app-switcher snapshot.
    func appEnteredBackground() {
        if isEnabled {
            if backgroundedAt == nil { backgroundedAt = now() }
            isObscured = true
        } else if !sensitiveScreens.isEmpty {
            isObscured = true
        }
    }

    /// Call on `.active`. Locks if the grace window elapsed; otherwise drops the
    /// cover. Deferred while our own auth sheet is unwinding.
    func appBecameActive() {
        guard !isAuthenticating else {
            pendingActiveCheck = true
            return
        }
        guard isEnabled else {
            isObscured = false
            return
        }
        if isLocked { isObscured = true; return }

        if let backgroundedAt {
            let elapsed = backgroundedAt.duration(to: now())
            if elapsed < .zero || elapsed >= gracePeriod {
                isLocked = true
                isObscured = true
            } else {
                isObscured = false
            }
        } else {
            isObscured = false
        }
        backgroundedAt = nil
    }

    /// Called when the Settings toggle flips. Disabling clears any active gate.
    func setEnabled(_ enabled: Bool) {
        if !enabled { unlock() }
    }
}

/// Full-screen gate shown while the wallet is locked. Auto-prompts once on
/// appear and offers a manual retry if the user cancels.
struct AppLockView: View {
    @EnvironmentObject private var appLock: AppLockManager
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var didPrompt = false

    var body: some View {
        ZStack {
            Color(.systemBackground).ignoresSafeArea()

            VStack(spacing: 16) {
                Spacer()

                Image(systemName: Self.biometryGlyph)
                    .font(.system(size: 44, weight: .regular))
                    .foregroundStyle(.secondary)
                    .symbolEffect(.pulse, options: .repeating, isActive: appLock.isAuthenticating && !reduceMotion)

                Text("Wallet Locked")
                    .font(.title3.weight(.semibold))

                Text("Authenticate to continue.")
                    .font(.callout)
                    .foregroundStyle(.secondary)

                Spacer()

                Button(action: { Task { await appLock.authenticate() } }) {
                    Text("Unlock")
                }
                .capsuleButton()
                .disabled(appLock.isAuthenticating)
                .opacity(appLock.isAuthenticating ? 0.5 : 1)
                .padding(.horizontal)
                .padding(.bottom, 32)
            }
        }
        .transition(.opacity)
        .task {
            guard !didPrompt else { return }
            didPrompt = true
            await appLock.authenticate()
        }
    }

    private static var biometryGlyph: String {
        let context = LAContext()
        _ = context.canEvaluatePolicy(.deviceOwnerAuthentication, error: nil)
        switch context.biometryType {
        case .faceID: return "faceid"
        case .touchID: return "touchid"
        default: return "lock.fill"
        }
    }
}

/// Opaque cover painted while the app is inactive/backgrounded, so balances
/// don't leak into the app-switcher snapshot.
struct PrivacyCoverView: View {
    var body: some View {
        ZStack {
            Color(.systemBackground).ignoresSafeArea()
            Image(systemName: "lock.fill")
                .font(.system(size: 40, weight: .regular))
                .foregroundStyle(.tertiary)
        }
        .accessibilityLabel("Wallet hidden")
    }
}

private struct SensitiveScreenPrivacyModifier: ViewModifier {
    @State private var token = UUID()

    func body(content: Content) -> some View {
        content
            .onAppear { AppLockManager.shared.setSensitiveScreen(token, active: true) }
            .onDisappear { AppLockManager.shared.setSensitiveScreen(token, active: false) }
    }
}

extension View {
    /// Protects this screen in app-switcher snapshots even when App Lock is off.
    func sensitiveScreenPrivacy() -> some View {
        modifier(SensitiveScreenPrivacyModifier())
    }
}

#Preview {
    ContentView()
        .environmentObject(WalletManager())
        .environmentObject(NavigationManager())
}
