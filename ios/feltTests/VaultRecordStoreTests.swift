import XCTest
@testable import felt

final class VaultRecordStoreTests: XCTestCase {
    private var directory: URL!
    private var suiteName: String!
    private var defaults: UserDefaults!

    override func setUpWithError() throws {
        let id = UUID().uuidString
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("felt-vault-store-\(id)", isDirectory: true)
        suiteName = "felt-vault-store-\(id)"
        defaults = UserDefaults(suiteName: suiteName)
    }

    override func tearDownWithError() throws {
        try? FileManager.default.removeItem(at: directory)
        defaults.removePersistentDomain(forName: suiteName)
    }

    func testWritesRecordsIntoBackupExcludedDirectory() throws {
        let store = VaultRecordStore(directory: directory, legacyDefaults: defaults)
        let payload = Data(#"{"index":1}"#.utf8)
        try store.write(payload, key: "vault.v1.bitcoin.deadbeef")

        XCTAssertEqual(store.read(key: "vault.v1.bitcoin.deadbeef"), payload)

        let dirValues = try directory.resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(dirValues.isExcludedFromBackup, true)

        let fileURL = directory.appendingPathComponent("vault.v1.bitcoin.deadbeef.json")
        let fileValues = try fileURL.resourceValues(forKeys: [.isExcludedFromBackupKey])
        XCTAssertEqual(fileValues.isExcludedFromBackup, true)
    }

    func testMigratesLegacyUserDefaultsAndRemovesOldKey() {
        let store = VaultRecordStore(directory: directory, legacyDefaults: defaults)
        let key = "vault.v1.bitcoin.abcd1234"
        let legacyData = Data(#"{"index":2}"#.utf8)
        defaults.set(legacyData, forKey: key)

        let read = store.read(key: key)
        XCTAssertEqual(read, legacyData)
        XCTAssertNil(defaults.data(forKey: key), "Legacy UserDefaults entry should be removed after migration")
        XCTAssertEqual(store.read(key: key), legacyData, "Subsequent reads come from backup-excluded file")
    }

    func testClearAllRemovesFilesAndLegacyKeys() throws {
        let store = VaultRecordStore(directory: directory, legacyDefaults: defaults)
        try store.write(Data("record".utf8), key: "vault.v1.bitcoin.1111")
        defaults.set(Data("legacy".utf8), forKey: "vault.v1.signet.2222")
        defaults.set(Data("trips".utf8), forKey: "vault.trips.v1.bitcoin.1111")
        defaults.set("keep", forKey: "unrelated.setting")

        store.clearAll()

        XCTAssertFalse(FileManager.default.fileExists(atPath: directory.path))
        XCTAssertNil(defaults.data(forKey: "vault.v1.signet.2222"))
        XCTAssertNil(defaults.data(forKey: "vault.trips.v1.bitcoin.1111"))
        XCTAssertEqual(defaults.string(forKey: "unrelated.setting"), "keep")
    }

    func testWriteThrowsWhenStorageLocationCannotBeCreated() throws {
        // Place a regular file where the store expects a directory.
        try Data("blocker".utf8).write(to: directory)
        let store = VaultRecordStore(directory: directory, legacyDefaults: defaults)
        XCTAssertThrowsError(try store.write(Data("payload".utf8), key: "vault.v1.bitcoin.fail"))
    }
}
