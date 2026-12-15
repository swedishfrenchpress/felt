import CryptoKit
import VaultKit
import XCTest
@testable import felt

/// Tests handling of persisted move-back fees in `VaultManager`:
/// - early-build records with an unspendable fee clear on refresh and move back,
/// - Signet records above the 5 sat/vB ceiling with no search progress reprice,
/// - paused searches keep their saved fee and checkpoint progress,
/// - built unbroadcast spends are never modified, and
/// - non-Signet spendable saved fees are left untouched.
final class VaultSavedFeeTests: XCTestCase {
    private let mnemonic = TestWallet.mnemonic
    private let vaultAmount: UInt64 = 15_915
    /// The fee an early build saved while Signet estimates were ~2,000 sat/vB.
    private let staleFee: UInt64 = 2_121_039

    private var directory: URL!
    private var suiteName: String!
    private var defaults: UserDefaults!
    private var keychain: KeychainService!
    private var servers: [FakeEsploraServer] = []

    override func setUpWithError() throws {
        let id = UUID().uuidString
        directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("felt-vault-fee-\(id)", isDirectory: true)
        suiteName = "felt-vault-fee-\(id)"
        defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        keychain = KeychainService(serviceName: "com.swedishfrenchpress.felt.tests.\(id)")
    }

    override func tearDownWithError() throws {
        for server in servers { server.stop() }
        servers.removeAll()
        try? keychain.deleteMnemonic()
        defaults.removePersistentDomain(forName: suiteName)
        try? FileManager.default.removeItem(at: directory)
    }

    private func makeServer(for network: BitcoinNetwork, feeEstimatesBody: String) throws -> FakeEsploraServer {
        let server: FakeEsploraServer
        switch network {
        case .signet, .shrincsnet:
            // SHRINCSnet is a signet: it shares Signet's first block.
            server = try FakeEsploraServer(genesisHash: FakeEsploraServer.signetGenesisHash)
        case .bitcoin:
            server = try FakeEsploraServer(genesisHash: FakeEsploraServer.bitcoinGenesisHash)
        case .regtest:
            server = try FakeEsploraServer()
        }
        server.answerFeeEstimates(body: feeEstimatesBody)
        servers.append(server)
        return server
    }

    /// A restored wallet whose first Level 80 vault holds one confirmed coin.
    @MainActor
    private func walletWithConfirmedVaultCoin(
        network: BitcoinNetwork = .regtest,
        amount: UInt64,
        feeEstimatesBody: String = #"{"1":1.0,"3":1.0,"6":1.0,"25":1.0,"144":1.0}"#
    ) async throws -> WalletManager {
        let server = try makeServer(for: network, feeEstimatesBody: feeEstimatesBody)
        let settings = SettingsStore(storage: InMemoryStorage())
        settings.network = network.rawValue
        settings.setServerURL(server.url, network: network)
        let wallet = WalletManager(
            engine: WalletEngine(),
            settingsStore: settings,
            defaults: defaults,
            keychainService: keychain,
            storeDirectory: directory
        )
        wallet.needsOnboarding = true
        try await wallet.restoreWallet(mnemonic: mnemonic)

        let vault = try XCTUnwrap(VaultManager.makeVault(mnemonic: mnemonic, network: network, index: 0))
        let change = try await wallet.engine.scriptForTesting(change: true, index: 0)
        let outputs: [(script: Data, value: UInt64)] = [(vault.scriptPubKey, amount), (change, 5_000)]
        let funding = TestWallet.transaction(outputs: outputs, seed: 91)
        server.add(
            transaction: funding, txid: TestWallet.txid(of: funding),
            outputs: outputs, indexedAt: change, confirmed: true
        )
        try await wallet.scanForFunds()
        wallet.needsOnboarding = false
        return wallet
    }

    private func recordKey(network: BitcoinNetwork) -> String {
        let tag = SHA256.hash(data: Data(("felt vault record|" + mnemonic).utf8))
            .prefix(8).map { String(format: "%02x", $0) }.joined()
        return "vault.v1.\(network.rawValue).\(tag)"
    }

    private func makeRecordStore() -> VaultRecordStore {
        VaultRecordStore(
            directory: directory.appendingPathComponent("vault", isDirectory: true),
            legacyDefaults: defaults
        )
    }

    private func plantLegacyRecord(json: String, network: BitcoinNetwork) {
        defaults.set(Data(json.utf8), forKey: recordKey(network: network))
    }

    private func readStoredRecordJSON(network: BitcoinNetwork) throws -> [String: Any] {
        let data = try XCTUnwrap(makeRecordStore().read(key: recordKey(network: network)))
        return try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
    }

    @MainActor
    private func openVault(_ wallet: WalletManager) async throws -> VaultManager {
        let manager = VaultManager(recordStore: makeRecordStore())
        manager.attach(to: wallet)
        await manager.refresh()
        try await eventually("the vault shows its coin as protected", timeout: 30) {
            manager.status?.stage == .protected
        }
        return manager
    }

    /// An early-build record with an unspendable saved fee clears on refresh
    /// (so the screen shows the fresh fee immediately) and moves back cleanly
    /// while reusing the already-saved destination address.
    @MainActor
    func testEarlyRecordWithUnspendableFeeClearsOnRefreshAndMovesBack() async throws {
        let wallet = try await walletWithConfirmedVaultCoin(network: .regtest, amount: vaultAmount)
        let destination = try await wallet.engine.receiveAddress(pinnedIndex: 3).address
        plantLegacyRecord(
            json: #"{"index":0,"destination":"\#(destination)","fee":\#(staleFee)}"#,
            network: .regtest
        )

        let vault = try await openVault(wallet)
        let status = try XCTUnwrap(vault.status)
        XCTAssertEqual(status.stage, .protected)
        XCTAssertEqual(status.amount, vaultAmount)
        XCTAssertLessThan(status.fee, vaultAmount, "Refresh must replace the unspendable saved fee")
        XCTAssertGreaterThan(status.fee, 0)

        let expectedFee = status.fee
        vault.moveBack()
        try await eventually("the search starts", timeout: 60) {
            if case .opening = vault.status?.stage { return true }
            return vault.errorMessage != nil
        }
        XCTAssertNil(vault.errorMessage)
        XCTAssertEqual(vault.status?.fee, expectedFee)
        vault.cancelSearch()
        try await eventually("the search stops", timeout: 30) { !vault.isPreparingMoveBack }

        let stored = try readStoredRecordJSON(network: .regtest)
        XCTAssertEqual(stored["destination"] as? String, destination, "Repricing should reuse the saved destination")
        XCTAssertEqual((stored["fee"] as? NSNumber)?.uint64Value, expectedFee)
    }

    /// On Signet, a saved fee above the 5 sat/vB cap with no search progress
    /// clears even when the vault holds enough coins to pay it, and reprices
    /// under the cap.
    @MainActor
    func testSignetOverCapFeeWithNoCheckpointRepricesUnderCap() async throws {
        let largeAmount: UInt64 = 5_000_000
        let wallet = try await walletWithConfirmedVaultCoin(
            network: .signet,
            amount: largeAmount,
            feeEstimatesBody: #"{"1":1999.0,"3":1999.0,"6":1999.0,"25":1999.0,"144":1.0}"#
        )
        let destination = try await wallet.engine.receiveAddress(pinnedIndex: 3).address
        plantLegacyRecord(
            json: #"{"index":0,"destination":"\#(destination)","fee":\#(staleFee)}"#,
            network: .signet
        )

        let vault = try await openVault(wallet)
        let status = try XCTUnwrap(vault.status)
        XCTAssertEqual(status.stage, .protected)
        // 1,061 vB * 5 sat/vB Signet cap = 5,305 sat
        XCTAssertEqual(status.fee, 5_305, "Signet over-cap saved fee should reprice under the 5 sat/vB ceiling")

        vault.moveBack()
        try await eventually("the search starts", timeout: 60) {
            if case .opening = vault.status?.stage { return true }
            return vault.errorMessage != nil
        }
        XCTAssertNil(vault.errorMessage)
        XCTAssertEqual(vault.status?.fee, 5_305)
        vault.cancelSearch()
        try await eventually("the search stops", timeout: 30) { !vault.isPreparingMoveBack }

        let stored = try readStoredRecordJSON(network: .signet)
        XCTAssertEqual(stored["destination"] as? String, destination)
        XCTAssertEqual((stored["fee"] as? NSNumber)?.uint64Value, 5_305)
    }

    /// A paused search with a spendable saved fee keeps its fee and checkpoint
    /// progress intact (even on Signet above the cap, so active progress is never lost).
    @MainActor
    func testPausedSearchPreservesSavedFeeAndCheckpoint() async throws {
        let amount: UInt64 = 50_000
        let savedFee: UInt64 = 20_000
        let savedTries: UInt64 = 1_048_576
        let wallet = try await walletWithConfirmedVaultCoin(network: .signet, amount: amount)
        let destination = try await wallet.engine.receiveAddress(pinnedIndex: 3).address
        let fakeRequest = Data(repeating: 0xab, count: 32).base64EncodedString()
        plantLegacyRecord(
            json: """
            {"index":0,"destination":"\(destination)","fee":\(savedFee),\
            "checkpoint":{"tries":\(savedTries),"request":"\(fakeRequest)"},"elapsedBeforePause":42}
            """,
            network: .signet
        )

        let vault = try await openVault(wallet)
        let status = try XCTUnwrap(vault.status)
        XCTAssertEqual(status.stage, .protected)
        XCTAssertEqual(status.fee, savedFee)
        XCTAssertEqual(status.pausedTries, savedTries)

        let stored = try readStoredRecordJSON(network: .signet)
        XCTAssertEqual((stored["fee"] as? NSNumber)?.uint64Value, savedFee)
        let checkpoint = try XCTUnwrap(stored["checkpoint"] as? [String: Any])
        XCTAssertEqual((checkpoint["tries"] as? NSNumber)?.uint64Value, savedTries)
    }

    /// A record with a built but unbroadcast spend (`spendHex`) is never
    /// cleared or modified, preserving the one-spend rule.
    @MainActor
    func testBuiltUnbroadcastSpendIsNeverModified() async throws {
        let wallet = try await walletWithConfirmedVaultCoin(network: .regtest, amount: vaultAmount)
        let destination = try await wallet.engine.receiveAddress(pinnedIndex: 3).address
        let keptHex = "deadbeef"
        let keptID = String(repeating: "aa", count: 32)
        plantLegacyRecord(
            json: """
            {"index":0,"destination":"\(destination)","fee":\(staleFee),\
            "spendHex":"\(keptHex)","spendID":"\(keptID)"}
            """,
            network: .regtest
        )

        let vault = try await openVault(wallet)
        let status = try XCTUnwrap(vault.status)
        XCTAssertEqual(status.stage, .protected)
        XCTAssertEqual(status.fee, staleFee)

        let stored = try readStoredRecordJSON(network: .regtest)
        XCTAssertEqual(stored["spendHex"] as? String, keptHex)
        XCTAssertEqual(stored["spendID"] as? String, keptID)
        XCTAssertEqual((stored["fee"] as? NSNumber)?.uint64Value, staleFee)
    }

    /// Outside Signet, a spendable saved fee above 5 sat/vB is preserved even
    /// without a checkpoint.
    @MainActor
    func testNonSignetSpendableSavedFeeIsPreserved() async throws {
        let amount: UInt64 = 50_000
        let savedFee: UInt64 = 20_000
        let wallet = try await walletWithConfirmedVaultCoin(network: .regtest, amount: amount)
        let destination = try await wallet.engine.receiveAddress(pinnedIndex: 3).address
        plantLegacyRecord(
            json: #"{"index":0,"destination":"\#(destination)","fee":\#(savedFee)}"#,
            network: .regtest
        )

        let vault = try await openVault(wallet)
        let status = try XCTUnwrap(vault.status)
        XCTAssertEqual(status.stage, .protected)
        XCTAssertEqual(status.fee, savedFee)

        let stored = try readStoredRecordJSON(network: .regtest)
        XCTAssertEqual((stored["fee"] as? NSNumber)?.uint64Value, savedFee)
    }
}
