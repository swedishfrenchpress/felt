import Foundation

/// Persists quantum vault state in a backup-excluded directory inside
/// Application Support so vault records and unbroadcast spends never travel
/// into unencrypted device/iCloud backups and are wiped cleanly on wallet delete.
///
/// Legacy records stored in `UserDefaults` are migrated on first read and
/// removed from `UserDefaults`.
struct VaultRecordStore {
    let directory: URL
    let legacyDefaults: UserDefaults

    static var defaultDirectory: URL {
        WalletManager.defaultStoreDirectory.appendingPathComponent("vault", isDirectory: true)
    }

    init(
        directory: URL = VaultRecordStore.defaultDirectory,
        legacyDefaults: UserDefaults = .standard
    ) {
        self.directory = directory
        self.legacyDefaults = legacyDefaults
    }

    func read(key: String) -> Data? {
        let url = fileURL(for: key)
        if let data = try? Data(contentsOf: url) {
            return data
        }
        // One-time migration from legacy UserDefaults storage.
        if let legacy = legacyDefaults.data(forKey: key) {
            if (try? write(legacy, key: key)) != nil {
                legacyDefaults.removeObject(forKey: key)
            }
            return legacy
        }
        return nil
    }

    func write(_ data: Data, key: String) throws {
        do {
            try ensureBackupExcludedDirectory()
            var url = fileURL(for: key)
            try data.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try? url.setResourceValues(values)
        } catch {
            AppLogger.wallet.error("Failed to persist vault record")
            throw error
        }
    }

    func clearAll() {
        try? FileManager.default.removeItem(at: directory)
        for key in legacyDefaults.dictionaryRepresentation().keys
        where key.hasPrefix("vault.v1.")
            || key.hasPrefix("vault.trips.v1.")
            || key.hasPrefix(StorageKeys.walletDataPrefix + "espresso.") {
            legacyDefaults.removeObject(forKey: key)
        }
    }

    private func fileURL(for key: String) -> URL {
        let safeName = key.map { ($0.isASCII && ($0.isLetter || $0.isNumber || $0 == "." || $0 == "-" || $0 == "_")) ? $0 : "_" }
        return directory.appendingPathComponent(String(safeName) + ".json", isDirectory: false)
    }

    private func ensureBackupExcludedDirectory() throws {
        var dir = directory
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? dir.setResourceValues(values)
    }
}
