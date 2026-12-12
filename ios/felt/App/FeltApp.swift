import SwiftUI
import UIKit

/// Tracks whether the app actually entered `.background` before becoming
/// `.active`, so transient `.active -> .inactive -> .active` interruptions
/// (Face ID, Share Sheet, Control Center) do not fire a foreground sync.
struct SceneForegroundResumeGate {
    private(set) var needsForegroundResume = false

    mutating func handleTransition(from oldPhase: ScenePhase, to newPhase: ScenePhase) -> Bool {
        switch newPhase {
        case .background:
            needsForegroundResume = true
            return false
        case .active:
            let shouldResume = needsForegroundResume || oldPhase == .background
            needsForegroundResume = false
            return shouldResume
        case .inactive:
            if oldPhase == .background {
                needsForegroundResume = true
            }
            return false
        @unknown default:
            return false
        }
    }
}

/// Disables third-party keyboard extensions app-wide so seed entry and wallet
/// inputs always use the system keyboard.
final class FeltAppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        shouldAllowExtensionPointIdentifier extensionPointIdentifier: UIApplication.ExtensionPointIdentifier
    ) -> Bool {
        extensionPointIdentifier != .keyboard
    }
}

@main
struct FeltApp: App {
    @UIApplicationDelegateAdaptor(FeltAppDelegate.self) private var appDelegate
    @StateObject private var walletManager: WalletManager
    @StateObject private var navigationManager: NavigationManager
    @StateObject private var appLockManager: AppLockManager
    /// Assigned in `init`, after a test launch has reset the stored settings.
    @ObservedObject private var settings: SettingsManager
    @Environment(\.scenePhase) private var scenePhase
    @State private var foregroundResumeGate = SceneForegroundResumeGate()

    init() {
        // Give stdout/stderr a writable file before anything can call into
        // BDK. See AppLogger for why.
        AppLogger.redirectStandardStreamsIfNeeded()
        if IntegrationTestConfig.shouldDisableAnimations {
            UIView.setAnimationsEnabled(false)
        }
        #if DEBUG
        // A fresh UI-test wallet starts on Bitcoin with visible balances and
        // sat entry, even if an earlier test chose another network or cached
        // a fiat price. Reset before settings, the wallet or the lock manager
        // is created; persistence relaunches omit RESET_WALLET and keep the
        // saved settings.
        if IntegrationTestConfig.isEnabled && IntegrationTestConfig.shouldResetWallet {
            SettingsStore.shared.appLockEnabled = false
            SettingsStore.shared.hideBalances = false
            SettingsStore.shared.amountDisplayPrimary = AmountDisplayPrimary.sats.rawValue
            SettingsStore.shared.network = BitcoinNetwork.bitcoin.rawValue
        }
        #endif
        _settings = ObservedObject(wrappedValue: SettingsManager.shared)
        let walletManager = WalletManager()
        _walletManager = StateObject(wrappedValue: walletManager)
        // Before launch finishes, as iOS requires: the background sync that
        // finds a waiting payment in its block while felt is closed.
        PaymentNotifier.registerBackgroundRefresh(walletManager: walletManager)
        PaymentNotifier.shared.start()
        RemovedVaultData.clear()
        _navigationManager = StateObject(wrappedValue: NavigationManager(
            selectedTab: IntegrationTestConfig.initialTab.flatMap(AppTab.init(rawValue:)) ?? .wallet
        ))
        _appLockManager = StateObject(wrappedValue: AppLockManager.shared)
    }

    var body: some Scene {
        WindowGroup {
            Group {
                #if DEBUG
                if IntegrationTestConfig.shouldShowComponentCatalog {
                    ComponentCatalogView(
                        page: .init(rawValue: IntegrationTestConfig.componentCatalogPage)
                    )
                    .environmentObject(walletManager)
                    .environmentObject(navigationManager)
                } else if IntegrationTestConfig.usesSampleActivity {
                    root.modifier(SampleActivityPicker(walletManager: walletManager))
                } else {
                    root
                }
                #else
                root
                #endif
            }
            .preferredColorScheme(settings.appearance.colorScheme)
            .environment(\.feltTheme, settings.theme)
            .environment(\.walletNetwork, walletManager.network)
        }
    }

    /// The real app root. Extracted so the debug catalog can stand in for it
    /// without branching inside `some Scene`, where the opaque type won't unify.
    @ViewBuilder
    private var root: some View {
        ZStack {
            ContentView()
                .environmentObject(walletManager)
                .environmentObject(navigationManager)
                .environmentObject(appLockManager)
                .task {
                    await walletManager.initialize()
                    // Start price refresh deterministically on cold launch
                    // once initial wallet state is loaded; scenePhase
                    // resume is gated on returning from background.
                    _ = SettingsManager.shared
                    if scenePhase != .background,
                       !IntegrationTestConfig.isEnabled,
                       PriceService.shared.isEnabled {
                        PriceService.shared.startAutoRefresh()
                    }
                }
                .onOpenURL { url in
                    navigationManager.handleDeepLink(url: url)
                }
        }
        .background { AppLockWindowBridge(manager: appLockManager).frame(width: 0, height: 0) }
        .transaction { transaction in
            if IntegrationTestConfig.shouldDisableAnimations {
                transaction.disablesAnimations = true
            }
        }
        .onChange(of: scenePhase) { oldPhase, newPhase in
            let shouldResumeFromBackground = foregroundResumeGate.handleTransition(
                from: oldPhase,
                to: newPhase
            )
            switch newPhase {
            case .active:
                if !walletManager.isRuntimeReady {
                    Task { await walletManager.retryInitializeIfNeeded() }
                }
                guard shouldResumeFromBackground else { break }
                // Back in the foreground: sync now, and keep syncing.
                walletManager.startSyncing()
                if !IntegrationTestConfig.isEnabled && PriceService.shared.isEnabled {
                    PriceService.shared.startAutoRefresh()
                }
            case .inactive:
                break
            case .background:
                // Quiesce the timers so no fresh network request and wallet
                // write kicks off in the window before suspension.
                walletManager.stopSyncing()
                PriceService.shared.stopAutoRefresh()
                // A payment still waiting drops in as "on its way" as the
                // person leaves, and iOS is asked for time to look for its block.
                PaymentNotifier.shared.appDidLeave()
                PaymentNotifier.shared.scheduleRefresh()
            @unknown default:
                break
            }
        }
    }
}
