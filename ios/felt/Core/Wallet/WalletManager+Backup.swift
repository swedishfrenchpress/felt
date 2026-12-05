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
        get { UserDefaults.standard.bool(forKey: StorageKeys.iCloudBackupEnabled) }
        set {
            UserDefaults.standard.set(newValue, forKey: StorageKeys.iCloudBackupEnabled)
            objectWillChange.send()
            if newValue {
                performICloudBackup()
            } else {
                clearICloudBackupData()
            }
        }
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
        let recovered = try await Task.detached(priority: .userInitiated) {
            try KeychainService().loadSynchronizableMnemonic()
        }.value
        guard let recovered else { throw WalletError.iCloudBackupMissing }
        try Task.checkCancellation()
        try await restoreWallet(mnemonic: recovered)
        // The backup this wallet came from stays on for it.
        UserDefaults.standard.set(true, forKey: StorageKeys.iCloudBackupEnabled)
        objectWillChange.send()
    }
}
