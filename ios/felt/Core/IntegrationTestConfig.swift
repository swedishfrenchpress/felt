import Foundation

/// Launch-environment switches for UI tests, screenshots and command-line
/// launches into a known state. Read once per launch; none has any effect
/// unless its variable is set.
///
///     CI_INTEGRATION_TEST=1        quiet, deterministic runtime (no timers, fixed price, no camera)
///     RESET_WALLET=1               wipe the wallet first (needs CI_INTEGRATION_TEST)
///     UITEST_SEED_WALLET=1         skip onboarding with a wallet from UITEST_SEED_MNEMONIC
///     UITEST_SEED_MNEMONIC=...     the seed for the above (default: the all-"abandon" test seed)
///     UITEST_SEED_SCAN=1           full-scan the seeded wallet for its coins on launch
///     UITEST_NETWORK=signet        bitcoin, signet, shrincsnet or regtest (debug builds)
///     UITEST_SERVER_URL=http://…   the Esplora server for that network
///     UITEST_LIVE_SYNC=1           keep syncing with the server under CI_INTEGRATION_TEST
///     UITEST_SAMPLE_ACTIVITY=1     show a made-up balance and history (never synced over);
///                                  also worst, empty, one or huge, to try to break the screens
///     UITEST_INITIAL_TAB=send      receive, wallet or send
///     UITEST_DISABLE_ANIMATIONS=1  no animations, no continuous redraws
///     UITEST_THEME=tulip           blocks or tulip, whatever Settings has saved
///     SHOW_COMPONENT_CATALOG=page  replace the app with a debug catalog page
///     CATALOG_DATA=worst           the catalog's data: demo, worst, empty, one or many;
///                                  a picker at the bottom flips it (see CatalogData)
struct IntegrationTestConfig {
    private static var environment: [String: String] { ProcessInfo.processInfo.environment }

    /// The app is hosting the unit tests, which run inside it and share its
    /// files. The SHRINCS counters, which a test reaches through a wallet it
    /// deletes, are then kept in `unitTestFolder`, so no test deletes the
    /// app's own.
    static let isHostingUnitTests: Bool = {
        #if DEBUG
        return ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil
        #else
        return false
        #endif
    }()

    /// Where that state lives while the unit tests run.
    static let unitTestFolder = FileManager.default.temporaryDirectory
        .appendingPathComponent("felt-unit-tests-\(UUID().uuidString)", isDirectory: true)

    /// Whether we're running in integration test mode
    static var isEnabled: Bool {
        #if DEBUG
        return environment["CI_INTEGRATION_TEST"] == "1"
        #else
        return false
        #endif
    }

    /// Whether to reset wallet state for fresh test runs
    static var shouldResetWallet: Bool {
        #if DEBUG
        return environment["RESET_WALLET"] == "1"
        #else
        return false
        #endif
    }

    /// UI tests need a quiescent process. Timers, the price feed and
    /// animations make XCTest wait for unrelated work and add network flakiness.
    static var shouldUseDeterministicUIRuntime: Bool {
        isEnabled
    }

    /// Whether the wallet talks to its Esplora server. Off under UI tests so a
    /// journey never waits on the network, unless a test asks for it.
    static var shouldSyncWithServer: Bool {
        #if DEBUG
        guard !usesSampleActivity else { return false }
        return !isEnabled || environment["UITEST_LIVE_SYNC"] == "1"
        #else
        return true
        #endif
    }

    static var shouldDisableAnimations: Bool {
        #if DEBUG
        return environment["UITEST_DISABLE_ANIMATIONS"] == "1"
        #else
        return false
        #endif
    }

    /// Whether to skip onboarding and start from a wallet with a known seed.
    /// This keeps feature tests fast while the onboarding tests still exercise
    /// the real setup flow.
    static var shouldSeedWallet: Bool {
        #if DEBUG
        return environment["UITEST_SEED_WALLET"] == "1"
        #else
        return false
        #endif
    }

    /// Deterministic test-only mnemonic. Never use this wallet for real funds.
    static var seedMnemonic: String {
        #if DEBUG
        return environment["UITEST_SEED_MNEMONIC"]
            ?? "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
        #else
        return ""
        #endif
    }

    /// Whether the seeded wallet looks for its coins on launch, as a restore
    /// does. Needs a reachable server.
    static var shouldScanSeededWallet: Bool {
        #if DEBUG
        return environment["UITEST_SEED_SCAN"] == "1"
        #else
        return false
        #endif
    }

    /// Which made-up balance and history the seeded wallet shows, so screens
    /// can be looked at without any coins. `1` (or `demo`) is the kind data
    /// the screens were built against; the others are for trying to break
    /// them: `worst` is the largest and most awkward values a real wallet can
    /// hold, `empty` and `one` are a wallet with nothing and with a single
    /// satoshi, and `huge` is fifteen hundred transactions. The wallet
    /// underneath is still empty, and it is not synced while this is on.
    enum SampleActivity: String {
        case demo, worst, empty, one, huge
    }

    static var sampleActivity: SampleActivity? {
        #if DEBUG
        guard let value = environment["UITEST_SAMPLE_ACTIVITY"]?.lowercased(), !value.isEmpty else { return nil }
        return value == "1" ? .demo : SampleActivity(rawValue: value)
        #else
        return nil
        #endif
    }

    static var usesSampleActivity: Bool { sampleActivity != nil }

    /// The network to launch on, overriding the stored choice.
    static var network: BitcoinNetwork? {
        #if DEBUG
        return environment["UITEST_NETWORK"].flatMap { BitcoinNetwork(rawValue: $0.lowercased()) }
        #else
        return nil
        #endif
    }

    /// The Esplora server to launch against, overriding the stored choice.
    static var serverURL: String? {
        #if DEBUG
        return environment["UITEST_SERVER_URL"].flatMap { $0.isEmpty ? nil : $0 }
        #else
        return nil
        #endif
    }

    /// The tab to open on: "receive", "wallet" or "send".
    static var initialTab: String? {
        #if DEBUG
        return environment["UITEST_INITIAL_TAB"]?.lowercased()
        #else
        return nil
        #endif
    }

    /// Replaces the app root with the debug component catalog. The catalog
    /// itself is `#if DEBUG`, so this never resolves in Release. The value
    /// names the page; anything unknown falls back to the first.
    /// UITEST_THEME=tulip draws the app in that theme, whatever is saved.
    static var theme: AppTheme? {
        #if DEBUG
        return environment["UITEST_THEME"].flatMap { AppTheme(rawValue: $0.lowercased()) }
        #else
        return nil
        #endif
    }

    static var componentCatalogPage: String? {
        #if DEBUG
        return environment["SHOW_COMPONENT_CATALOG"].flatMap { $0.isEmpty ? nil : $0 }
        #else
        return nil
        #endif
    }

    static var shouldShowComponentCatalog: Bool {
        componentCatalogPage != nil
    }
}
