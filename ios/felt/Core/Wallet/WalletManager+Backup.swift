import Foundation

struct ICloudBackupInfo: Sendable {
    /// When the seed was last written to iCloud Keychain.
    let timestamp: Date?
}

/// Result of a `performICloudBackup()` attempt, so the UI can report the truth
/// instead of an unconditional "Backed up".
enum ICloudBackupOutcome: Equatable {
    case success
    case unavailable
    case noSeed
    case failed(String)
}

extension WalletManager {
    // MARK: - iCloud backup

    /// The optional cloud backup of the seed phrase: a copy in iCloud
    /// Keychain, end-to-end encrypted. Off by default.
    var iCloudBackupEnabled: Bool {
        get { defaults.bool(forKey: StorageKeys.iCloudBackupEnabled) }
        set {
            defaults.set(newValue, forKey: StorageKeys.iCloudBackupEnabled)
            objectWillChange.send()
            if newValue {
                performICloudBackup()
            } else {
                clearICloudBackupData()
            }
        }
    }

    /// Enables iCloud backup for the active wallet and performs one backup attempt.
    @discardableResult
    func enableICloudBackup() -> ICloudBackupOutcome {
        defaults.set(true, forKey: StorageKeys.iCloudBackupEnabled)
        objectWillChange.send()
        return performICloudBackup()
    }

    /// True when iCloud Keychain already holds a seed belonging to a different wallet.
    func hasDifferentICloudBackup() -> Bool {
        guard let current = mnemonic,
              let stored = try? keychainService.loadSynchronizableMnemonic() else { return false }
        return SeedPhrase.normalize(stored) != SeedPhrase.normalize(current)
    }

    var lastICloudBackupDate: Date? {
        keychainService.loadSynchronizableBackupDate()
    }

    func iCloudAvailable() -> Bool {
        FileManager.default.ubiquityIdentityToken != nil
    }

    /// Looks for a seed in iCloud Keychain. The keychain query blocks its
    /// thread, so it runs away from the main actor and cannot stall the
    /// crossfade into the restore screen.
    nonisolated static func detectICloudBackupOffMain() async -> ICloudBackupInfo? {
        await Task.detached(priority: .userInitiated) {
            let keychain = KeychainService()
            guard keychain.hasSynchronizableMnemonic() else { return nil }
            return ICloudBackupInfo(timestamp: keychain.loadSynchronizableBackupDate())
        }.value
    }

    @discardableResult
    func performICloudBackup() -> ICloudBackupOutcome {
        guard iCloudBackupEnabled, iCloudAvailable() else { return .unavailable }
        guard let currentMnemonic = mnemonic else { return .noSeed }
        do {
            try keychainService.saveSynchronizableMnemonic(currentMnemonic)
            try keychainService.saveSynchronizableBackupDate(Date())
            objectWillChange.send()
            return .success
        } catch {
            AppLogger.wallet.error("iCloud backup failed")
            return .failed(error.userFacingWalletMessage)
        }
    }

    func clearICloudBackupData() {
        try? keychainService.deleteSynchronizableMnemonic()
        try? keychainService.deleteSynchronizableBackupDate()
        objectWillChange.send()
    }

    /// Installs the wallet whose seed is in iCloud Keychain. Its coins are
    /// not known until `scanForFunds()` has run.
    func restoreFromICloudBackup() async throws {
        let keychain = keychainService
        let recovered = try await Task.detached(priority: .userInitiated) {
            try keychain.loadSynchronizableMnemonic()
        }.value
        guard let recovered else { throw WalletError.iCloudBackupMissing }
        try Task.checkCancellation()
        try await restoreWallet(mnemonic: recovered)
        // The backup this wallet came from stays on for it.
        defaults.set(true, forKey: StorageKeys.iCloudBackupEnabled)
        objectWillChange.send()
    }
}
