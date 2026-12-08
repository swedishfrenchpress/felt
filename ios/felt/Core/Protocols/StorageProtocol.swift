import Foundation

// MARK: - Storage Protocol

/// Protocol for persistent storage operations.
/// Abstracts storage implementation to allow for different backends (UserDefaults, SQLite, Keychain, etc.)
protocol StorageProtocol {
    /// Store a value for a key
    func set<T: Codable>(_ value: T, forKey key: String) throws
    
    /// Retrieve a value for a key
    func get<T: Codable>(forKey key: String) throws -> T?
    
    /// Remove a value for a key
    func remove(forKey key: String) throws
    
    /// Check if a key exists
    func exists(forKey key: String) -> Bool
    
    /// Get all keys with a given prefix
    func keys(withPrefix prefix: String) -> [String]
}

// MARK: - Secure Storage Protocol

/// Protocol for secure storage (Keychain)
protocol SecureStorageProtocol {
    /// Store a secret securely
    func saveSecret(_ secret: String, forKey key: String) throws
    
    /// Retrieve a secret
    func loadSecret(forKey key: String) throws -> String?
    
    /// Delete a secret
    func deleteSecret(forKey key: String) throws
    
    /// Check if a secret exists
    func hasSecret(forKey key: String) -> Bool
}

// MARK: - UserDefaults Storage Implementation

/// Storage implementation using UserDefaults
final class UserDefaultsStorage: StorageProtocol {
    private let defaults: UserDefaults
    private let encoder = JSONEncoder()
    private let decoder = JSONDecoder()
    
    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }
    
    func set<T: Codable>(_ value: T, forKey key: String) throws {
        let data = try encoder.encode(value)
        defaults.set(data, forKey: key)
    }
    
    func get<T: Codable>(forKey key: String) throws -> T? {
        if let data = defaults.data(forKey: key) {
            return try decoder.decode(T.self, from: data)
        }

        // Legacy compatibility for values previously written directly to UserDefaults.
        return defaults.object(forKey: key) as? T
    }
    
    func remove(forKey key: String) throws {
        defaults.removeObject(forKey: key)
    }
    
    func exists(forKey key: String) -> Bool {
        defaults.object(forKey: key) != nil
    }
    
    func keys(withPrefix prefix: String) -> [String] {
        defaults.dictionaryRepresentation().keys.filter { $0.hasPrefix(prefix) }
    }
}

// MARK: - Storage Keys

/// Centralized storage key definitions
enum StorageKeys {
    static let walletDataPrefix = "wallet."

    // Wallet
    /// Written `false` when a wallet is installed and `true` only once
    /// onboarding is fully passed, so a seed alone never activates a wallet.
    static let onboardingCompleted = "wallet.onboardingCompleted"
    /// The Receive address the user asked for with "Use new address".
    static let pinnedReceiveIndex = "wallet.pinnedReceiveIndex"

    /// Set while a network's store still needs its first full scan (a restored
    /// seed, or a store that had to be made again).
    static func needsFullScan(network: String) -> String {
        "wallet.needsFullScan.\(network)"
    }

    /// When this wallet's seed was created by felt (nil for restored seeds).
    /// Cleared automatically with `walletDataPrefix` on wallet delete.
    static let bornAt = "wallet.bornAt"

    /// Last time Private sync reached the tip on `network`. Cleared on delete.
    static func lastTipAt(network: String) -> String {
        "wallet.lastTipAt.\(network)"
    }

    // Settings
    static let useBitcoinSymbol = "settings.useBitcoinSymbol"
    static let showFiatBalance = "settings.showFiatBalance"
    static let bitcoinPriceCurrency = "settings.bitcoinPriceCurrency"
    static let amountDisplayPrimary = "settings.amountDisplayPrimary"
    static let homeBalancePrimary = "settings.homeBalancePrimary"
    static let hideBalances = "settings.hideBalances"
    static let appLockEnabled = "settings.appLockEnabled"
    static let appearance = "settings.appearance"
    static let theme = "settings.theme"
    static let network = "settings.network"
    static let iCloudBackupEnabled = "settings.iCloudBackupEnabled"

    /// The Esplora server chosen for a network; absent means the default.
    static func serverURL(network: String) -> String {
        "settings.serverURL.\(network)"
    }

    /// The sync backend chosen for a network ("server" or "peers"); absent
    /// means Server. Survives wallet delete like `serverURL`.
    static func syncBackend(network: String) -> String {
        "settings.syncBackend.\(network)"
    }

    /// Optional custom Bitcoin peer (`host:port`) for Private sync on a network.
    static func peerAddress(network: String) -> String {
        "settings.peer.\(network)"
    }

    // Price
    static let priceEnabled = "price.enabled"
    static let priceCurrencyCode = "price.currencyCode"

    static func cachedBTCPrice(currency: String) -> String {
        "price.cachedBTC.\(currency.uppercased())"
    }

    static func cachedBTCPriceDate(currency: String) -> String {
        "price.cachedBTCDate.\(currency.uppercased())"
    }

    // Keychain (Secure Storage)
    enum Secure {
        static let mnemonic = "wallet_mnemonic"
    }
}


extension StorageProtocol {
    func saveValue<T: Codable>(_ value: T, forKey key: String) {
        do { try set(value, forKey: key) }
        catch { AppLogger.wallet.error("Failed to save \(key): \(error)") }
    }

    func saveOptionalValue<T: Codable>(_ value: T?, forKey key: String) {
        do {
            if let value { try set(value, forKey: key) }
            else { try remove(forKey: key) }
        } catch { AppLogger.wallet.error("Failed to update \(key): \(error)") }
    }
}
