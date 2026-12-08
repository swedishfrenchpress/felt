import Foundation

final class SettingsStore {
    static let shared = SettingsStore()

    private let storage: StorageProtocol

    init(storage: StorageProtocol = UserDefaultsStorage()) {
        self.storage = storage
    }

    var useBitcoinSymbol: Bool {
        get { bool(StorageKeys.useBitcoinSymbol, default: false) }
        set { set(newValue, forKey: StorageKeys.useBitcoinSymbol) }
    }

    var showFiatBalance: Bool {
        get { bool(StorageKeys.showFiatBalance, default: false) }
        set { set(newValue, forKey: StorageKeys.showFiatBalance) }
    }

    var bitcoinPriceCurrency: String {
        get { value(StorageKeys.bitcoinPriceCurrency) ?? "USD" }
        set { set(newValue, forKey: StorageKeys.bitcoinPriceCurrency) }
    }

    var amountDisplayPrimary: String {
        get { value(StorageKeys.amountDisplayPrimary) ?? "fiat" }
        set { set(newValue, forKey: StorageKeys.amountDisplayPrimary) }
    }

    var homeBalancePrimary: String {
        get { value(StorageKeys.homeBalancePrimary) ?? "sats" }
        set { set(newValue, forKey: StorageKeys.homeBalancePrimary) }
    }

    /// Private mode for the home balance, vault row, History rows and Recent
    /// rows. A device preference like `homeBalancePrimary`, so wallet resets
    /// keep it.
    var hideBalances: Bool {
        get { bool(StorageKeys.hideBalances, default: false) }
        set { set(newValue, forKey: StorageKeys.hideBalances) }
    }

    var appLockEnabled: Bool {
        get { bool(StorageKeys.appLockEnabled, default: false) }
        set { set(newValue, forKey: StorageKeys.appLockEnabled) }
    }

    /// "system", "light" or "dark".
    var appearance: String {
        get { value(StorageKeys.appearance) ?? "system" }
        set { set(newValue, forKey: StorageKeys.appearance) }
    }

    /// "blocks" or "tulip".
    var theme: String {
        get { value(StorageKeys.theme) ?? AppTheme.blocks.rawValue }
        set { set(newValue, forKey: StorageKeys.theme) }
    }

    /// The chain the wallet runs on: Bitcoin until another is chosen in
    /// Settings.
    var network: String {
        get { value(StorageKeys.network) ?? BitcoinNetwork.bitcoin.rawValue }
        set { set(newValue, forKey: StorageKeys.network) }
    }

    /// The user's own Esplora server for a network; nil means the default.
    func serverURL(network: BitcoinNetwork) -> String? {
        value(StorageKeys.serverURL(network: network.rawValue))
    }

    func setServerURL(_ url: String?, network: BitcoinNetwork) {
        setOptional(url, forKey: StorageKeys.serverURL(network: network.rawValue))
    }

    /// Sync mode chosen for `network` (defaults to `.server`).
    func syncBackendMode(network: BitcoinNetwork) -> SyncBackendMode {
        guard let raw: String = value(StorageKeys.syncBackend(network: network.rawValue)),
              let mode = SyncBackendMode(rawValue: raw) else {
            return .server
        }
        return mode
    }

    func setSyncBackendMode(_ mode: SyncBackendMode, network: BitcoinNetwork) {
        set(mode.rawValue, forKey: StorageKeys.syncBackend(network: network.rawValue))
    }

    /// Optional custom Bitcoin peer (`host:port`) for Private sync on `network`.
    func peerAddress(network: BitcoinNetwork) -> String? {
        value(StorageKeys.peerAddress(network: network.rawValue))
    }

    func setPeerAddress(_ peer: String?, network: BitcoinNetwork) {
        setOptional(peer, forKey: StorageKeys.peerAddress(network: network.rawValue))
    }

    /// Resolved `SyncBackend` for `network` from stored mode + custom peer.
    func syncBackend(network: BitcoinNetwork) -> SyncBackend {
        switch syncBackendMode(network: network) {
        case .server:
            return .server
        case .peers:
            let parsed = peerAddress(network: network)
                .flatMap { PeerAddress.parse($0, defaultPort: network.defaultPeerPort) }
            return .peers(parsed)
        }
    }

    var priceEnabled: Bool {
        get { bool(StorageKeys.priceEnabled, default: false) }
        set { set(newValue, forKey: StorageKeys.priceEnabled) }
    }

    var priceCurrencyCode: String {
        get { value(StorageKeys.priceCurrencyCode) ?? "USD" }
        set { set(newValue, forKey: StorageKeys.priceCurrencyCode) }
    }

    func cachedPrice(currency: String) -> Double? {
        value(StorageKeys.cachedBTCPrice(currency: currency))
    }

    func setCachedPrice(_ price: Double, currency: String) {
        set(price, forKey: StorageKeys.cachedBTCPrice(currency: currency))
    }

    func cachedPriceDate(currency: String) -> Date? {
        value(StorageKeys.cachedBTCPriceDate(currency: currency))
    }

    func setCachedPriceDate(_ date: Date, currency: String) {
        set(date, forKey: StorageKeys.cachedBTCPriceDate(currency: currency))
    }

    private func bool(_ key: String, default defaultValue: Bool) -> Bool {
        value(key) ?? defaultValue
    }

    private func value<T: Codable>(_ key: String) -> T? {
        try? storage.get(forKey: key)
    }

    private func set<T: Codable>(_ value: T, forKey key: String) {
        storage.saveValue(value, forKey: key)
    }

    private func setOptional<T: Codable>(_ value: T?, forKey key: String) {
        storage.saveOptionalValue(value, forKey: key)
    }
}
