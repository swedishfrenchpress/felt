import SwiftUI

// MARK: - Settings Manager

@MainActor
class SettingsManager: ObservableObject {
    static let shared = SettingsManager()
    private let settingsStore: SettingsStore

    static let supportedFiatCurrencies: [String] = [
        "USD", "EUR", "AUD", "BRL", "CAD", "CHF", "CNY", "CZK", "DKK", "GBP",
        "HKD", "HUF", "ILS", "INR", "JPY", "KRW", "MXN", "NZD", "NOK", "PLN",
        "RUB", "SEK", "SGD", "THB", "TRY", "ZAR"
    ]

    // MARK: - Published Settings

    @Published var useBitcoinSymbol: Bool {
        didSet { settingsStore.useBitcoinSymbol = useBitcoinSymbol }
    }

    @Published var showFiatBalance: Bool {
        didSet {
            settingsStore.showFiatBalance = showFiatBalance
            guard showFiatBalance != oldValue else { return }
            // Enable/disable price service based on this setting
            PriceService.shared.isEnabled = showFiatBalance
        }
    }

    @Published var bitcoinPriceCurrency: String {
        didSet {
            settingsStore.bitcoinPriceCurrency = bitcoinPriceCurrency
            guard bitcoinPriceCurrency != oldValue else { return }
            PriceService.shared.currencyCode = bitcoinPriceCurrency
        }
    }

    @Published var amountDisplayPrimary: AmountDisplayPrimary {
        didSet {
            settingsStore.amountDisplayPrimary = amountDisplayPrimary.rawValue
        }
    }

    /// Home and history-row amount ordering. Payment entry keeps [amountDisplayPrimary].
    @Published var homeBalancePrimary: AmountDisplayPrimary {
        didSet {
            settingsStore.homeBalancePrimary = homeBalancePrimary.rawValue
        }
    }

    /// The private step of the home balance cycle: masks the home balance, the
    /// vault row, and the Recent and History row amounts. Detail screens and
    /// pay flows still show amounts.
    @Published var hideBalances: Bool {
        didSet {
            settingsStore.hideBalances = hideBalances
        }
    }

    @Published var appLockEnabled: Bool {
        didSet {
            settingsStore.appLockEnabled = appLockEnabled
            guard appLockEnabled != oldValue else { return }
            AppLockManager.shared.setEnabled(appLockEnabled)
        }
    }

    /// With App Lock on, ask for Face ID or the passcode before a payment is
    /// sent. Vault moves never ask.
    @Published var lockBeforeSending: Bool {
        didSet { settingsStore.lockBeforeSending = lockBeforeSending }
    }

    /// Whether felt posts its notifications (Settings, Notifications).
    @Published var notificationsEnabled: Bool {
        didSet { settingsStore.notificationsEnabled = notificationsEnabled }
    }

    /// Light, dark, or whatever the system is set to.
    @Published var appearance: AppAppearance {
        didSet { settingsStore.appearance = appearance.rawValue }
    }

    /// How the app draws its pictures: glass blocks, or tulips. The app icon
    /// is chosen apart from it, in Settings, App Icon.
    @Published var theme: AppTheme {
        didSet { settingsStore.theme = theme.rawValue }
    }

    // MARK: - Initialization

    init(settingsStore: SettingsStore = .shared) {
        self.settingsStore = settingsStore
        self.useBitcoinSymbol = settingsStore.useBitcoinSymbol
        self.showFiatBalance = settingsStore.showFiatBalance
        self.bitcoinPriceCurrency = settingsStore.bitcoinPriceCurrency
        self.amountDisplayPrimary = AmountDisplayPrimary(rawValue: settingsStore.amountDisplayPrimary) ?? .fiat
        self.homeBalancePrimary = AmountDisplayPrimary(rawValue: settingsStore.homeBalancePrimary) ?? .sats
        self.hideBalances = settingsStore.hideBalances
        self.appLockEnabled = settingsStore.appLockEnabled
        self.lockBeforeSending = settingsStore.lockBeforeSending
        self.notificationsEnabled = settingsStore.notificationsEnabled
        self.appearance = AppAppearance(rawValue: settingsStore.appearance) ?? .system
        self.theme = IntegrationTestConfig.theme ?? AppTheme(rawValue: settingsStore.theme) ?? .blocks

        let priceService = PriceService.shared
        if !priceService.isEnabled, priceService.currencyCode != bitcoinPriceCurrency {
            priceService.currencyCode = bitcoinPriceCurrency
        }
        if !showFiatBalance, priceService.isEnabled {
            priceService.isEnabled = false
        }
    }

    /// Writes a home balance step. Callers wrap this in their animation so the
    /// primary and hidden changes land in one transaction.
    func applyHomeBalanceStep(_ step: HomeBalanceStep) {
        let target = HomeBalanceCycle.settings(for: step, keeping: homeBalancePrimary)
        if homeBalancePrimary != target.primary { homeBalancePrimary = target.primary }
        if hideBalances != target.hidden { hideBalances = target.hidden }
    }

    // MARK: - Formatting Helpers

    func formatAmount(_ sats: UInt64) -> String {
        AmountFormatter.sats(sats, useBitcoinSymbol: useBitcoinSymbol)
    }

    func formatAmountShort(_ sats: UInt64) -> String {
        // Delegate to the canonical formatter so grouping ("2,500") is
        // consistent app-wide. includeUnit:false preserves the original
        // contract (symbol-or-nothing, never a " sat" suffix) — callers that
        // append `unitSuffix` themselves must not get a second unit here.
        AmountFormatter.sats(sats, useBitcoinSymbol: useBitcoinSymbol, includeUnit: false)
    }
}

enum AmountDisplayPrimary: String, Codable {
    case fiat
    case sats

    mutating func toggle() {
        self = (self == .fiat) ? .sats : .fiat
    }
}

/// The Theme setting: how the app draws its pictures. Blocks is felt's own
/// look; Tulip draws every block as a tulip (DESIGN.md, the Tulip look).
enum AppTheme: String, CaseIterable, Identifiable {
    case blocks
    case tulip

    var id: String { rawValue }

    var title: String {
        switch self {
        case .blocks: "Blocks"
        case .tulip: "Tulip"
        }
    }

    /// One line under its name on the Theme page.
    var summary: String {
        switch self {
        case .blocks: "Tick tock, next block…"
        case .tulip: "Buds that bloom when your bitcoin lands."
        }
    }
}

/// Appearance: light, dark, or whatever the system is set to.
enum AppAppearance: String, CaseIterable, Identifiable {
    case system
    case light
    case dark

    var id: String { rawValue }

    var title: String {
        switch self {
        case .system: "System"
        case .light: "Light"
        case .dark: "Dark"
        }
    }

    /// nil follows the system.
    var colorScheme: ColorScheme? {
        switch self {
        case .system: nil
        case .light: .light
        case .dark: .dark
        }
    }

    var userInterfaceStyle: UIUserInterfaceStyle {
        switch self {
        case .system: .unspecified
        case .light: .light
        case .dark: .dark
        }
    }
}
