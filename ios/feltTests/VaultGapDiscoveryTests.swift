import VaultKit
import XCTest
@testable import felt

/// Level 80 vault discovery across gaps (for example an index previously used
/// at a retired vault level or left empty).
final class VaultGapDiscoveryTests: XCTestCase {
    private let mnemonic = TestWallet.mnemonic

    private func vault(_ index: Int, network: BitcoinNetwork = .signet) throws -> Vault {
        try XCTUnwrap(VaultManager.makeVault(mnemonic: mnemonic, network: network, index: index))
    }

    private func coin(
        txid: String,
        amount: UInt64 = 20_000,
        isConfirmed: Bool = true,
        spentBy: String? = nil,
        isSpendConfirmed: Bool = false
    ) -> ScriptCoin {
        ScriptCoin(
            txid: txid, vout: 0, amount: amount,
            isConfirmed: isConfirmed, spentBy: spentBy, isSpendConfirmed: isSpendConfirmed
        )
    }

    func testScanForwardFindsActiveVaultPastGap() throws {
        let v0 = try vault(0)
        // Index 1 is intentionally absent at Level 80 (for example an unrelated P2WSH payment).
        let otherP2WSH = Data([0x00, 0x20] + [UInt8](repeating: 0xab, count: 32))
        let v2 = try vault(2)
        let v3 = try vault(3)

        let coins: [Data: ScriptCoin] = [
            v0.scriptPubKey: coin(txid: "fund0", spentBy: "spend0", isSpendConfirmed: true),
            otherP2WSH: coin(txid: "fund1_other", spentBy: "spend1_other", isSpendConfirmed: true),
            v2.scriptPubKey: coin(txid: "fund2", spentBy: "spend2", isSpendConfirmed: true),
            v3.scriptPubKey: coin(txid: "fund3", amount: 54_982, isConfirmed: true),
        ]

        let result = VaultManager.scanForward(from: 0, holdsResult: false, coinsByScript: coins) { index in
            VaultManager.makeVault(mnemonic: self.mnemonic, network: .signet, index: index)
        }

        XCTAssertEqual(result.passedOver.map(\.index), [0, 2])
        XCTAssertEqual(result.active?.index, 3)
        XCTAssertEqual(result.active?.coin.amount, 54_982)
        XCTAssertEqual(result.active?.vault.level, .level80)
        XCTAssertEqual(result.nextIndex, 3)
        XCTAssertFalse(result.exhaustedGap)
    }

    func testScanForwardAdvancesPastHighestSpentVaultAfterGap() throws {
        let v0 = try vault(0)
        let v2 = try vault(2)

        let coins: [Data: ScriptCoin] = [
            v0.scriptPubKey: coin(txid: "fund0", spentBy: "spend0", isSpendConfirmed: true),
            v2.scriptPubKey: coin(txid: "fund2", spentBy: "spend2", isSpendConfirmed: true),
        ]

        let result = VaultManager.scanForward(from: 0, holdsResult: false, coinsByScript: coins) { index in
            VaultManager.makeVault(mnemonic: self.mnemonic, network: .signet, index: index)
        }

        XCTAssertEqual(result.passedOver.map(\.index), [0, 2])
        XCTAssertNil(result.active)
        XCTAssertEqual(result.nextIndex, 3, "Next vault index must advance past the highest used index, never back into a gap")
        XCTAssertFalse(result.exhaustedGap)
    }

    func testScanForwardRespectsStopGapBoundary() throws {
        let atLastReachable = try vault(VaultManager.stopGap - 1)
        let reachableCoins: [Data: ScriptCoin] = [
            atLastReachable.scriptPubKey: coin(txid: "fund_reachable", amount: 30_000),
        ]
        let found = VaultManager.scanForward(from: 0, holdsResult: false, coinsByScript: reachableCoins) { index in
            VaultManager.makeVault(mnemonic: self.mnemonic, network: .signet, index: index)
        }
        XCTAssertEqual(found.active?.index, VaultManager.stopGap - 1)
        XCTAssertEqual(found.nextIndex, VaultManager.stopGap - 1)

        let beyondGap = try vault(VaultManager.stopGap)
        let unreachableCoins: [Data: ScriptCoin] = [
            beyondGap.scriptPubKey: coin(txid: "fund_beyond", amount: 30_000),
        ]
        let missed = VaultManager.scanForward(from: 0, holdsResult: false, coinsByScript: unreachableCoins) { index in
            VaultManager.makeVault(mnemonic: self.mnemonic, network: .signet, index: index)
        }
        XCTAssertNil(missed.active)
        XCTAssertEqual(missed.nextIndex, 0, "When nothing is found within stopGap, startIndex must remain unchanged")
        XCTAssertTrue(missed.exhaustedGap)
    }

    func testScanForwardStopsEarlyOnceAllCoinsAreMatched() throws {
        let v0 = try vault(0)
        let coins: [Data: ScriptCoin] = [
            v0.scriptPubKey: coin(txid: "fund0", spentBy: "spend0", isSpendConfirmed: true),
        ]
        var derivedIndices: [Int] = []
        let result = VaultManager.scanForward(from: 0, holdsResult: false, coinsByScript: coins) { index in
            derivedIndices.append(index)
            return VaultManager.makeVault(mnemonic: self.mnemonic, network: .signet, index: index)
        }

        XCTAssertEqual(result.passedOver.map(\.index), [0])
        XCTAssertNil(result.active)
        XCTAssertEqual(result.nextIndex, 1)
        XCTAssertEqual(derivedIndices, [0], "Must stop immediately once no unexplained P2WSH coins remain")
    }

    func testScanForwardHoldsConfirmedSpendOnlyAtStartIndex() throws {
        let v0 = try vault(0)
        let coins: [Data: ScriptCoin] = [
            v0.scriptPubKey: coin(txid: "fund0", spentBy: "spend0", isSpendConfirmed: true),
        ]
        let held = VaultManager.scanForward(from: 0, holdsResult: true, coinsByScript: coins) { index in
            VaultManager.makeVault(mnemonic: self.mnemonic, network: .signet, index: index)
        }
        XCTAssertEqual(held.active?.index, 0)
        XCTAssertEqual(held.nextIndex, 0)
        XCTAssertTrue(held.passedOver.isEmpty)
    }

    @MainActor
    func testRestoreFindsActiveLevel80VaultPastGapEndToEnd() async throws {
        let id = UUID().uuidString
        let directory = FileManager.default.temporaryDirectory
            .appendingPathComponent("felt-vault-gap-\(id)", isDirectory: true)
        let suiteName = "felt-vault-gap-\(id)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        let keychain = KeychainService(serviceName: "com.swedishfrenchpress.felt.tests.\(id)")
        let server = try FakeEsploraServer()
        defer {
            server.stop()
            try? keychain.deleteMnemonic()
            defaults.removePersistentDomain(forName: suiteName)
            try? FileManager.default.removeItem(at: directory)
        }

        let settings = SettingsStore(storage: InMemoryStorage())
        settings.network = BitcoinNetwork.regtest.rawValue
        settings.setServerURL(server.url, network: .regtest)
        let wallet = WalletManager(
            engine: WalletEngine(),
            settingsStore: settings,
            defaults: defaults,
            keychainService: keychain,
            storeDirectory: directory
        )
        wallet.needsOnboarding = true
        try await wallet.restoreWallet(mnemonic: mnemonic)

        // Indices 0 and 1 have no Level 80 funding (for example an unrelated P2WSH output exists);
        // index 2 holds active Level 80 funds.
        let unrelatedP2WSH = Data([0x00, 0x20] + [UInt8](repeating: 0xcd, count: 32))
        let activeV2 = try XCTUnwrap(VaultManager.makeVault(mnemonic: mnemonic, network: .regtest, index: 2))

        let change0 = try await wallet.engine.scriptForTesting(change: true, index: 0)
        let change1 = try await wallet.engine.scriptForTesting(change: true, index: 1)

        let unrelatedTx = TestWallet.transaction(
            outputs: [(unrelatedP2WSH, 16_000), (change0, 5_000)],
            seed: 71
        )
        server.add(
            transaction: unrelatedTx,
            txid: TestWallet.txid(of: unrelatedTx),
            outputs: [(unrelatedP2WSH, 16_000), (change0, 5_000)],
            indexedAt: change0
        )

        let activeFundingTx = TestWallet.transaction(
            outputs: [(activeV2.scriptPubKey, 54_982), (change1, 5_000)],
            seed: 80
        )
        server.add(
            transaction: activeFundingTx,
            txid: TestWallet.txid(of: activeFundingTx),
            outputs: [(activeV2.scriptPubKey, 54_982), (change1, 5_000)],
            indexedAt: change1
        )

        try await wallet.scanForFunds()

        let store = VaultRecordStore(
            directory: directory.appendingPathComponent("vault", isDirectory: true),
            legacyDefaults: defaults
        )
        let vaultManager = VaultManager(recordStore: store)
        let vaultSats = await vaultManager.refreshForRestore(wallet: wallet)

        XCTAssertEqual(vaultSats, 54_982)
        XCTAssertEqual(vaultManager.status?.address, activeV2.address)
        XCTAssertEqual(vaultManager.status?.level, .level80)
        XCTAssertEqual(vaultManager.status?.amount, 54_982)
        // Only the Level 80 funding transaction should be indexed as a vault move.
        XCTAssertNotNil(vaultManager.moves[TestWallet.txid(of: activeFundingTx)])
        XCTAssertNil(vaultManager.moves[TestWallet.txid(of: unrelatedTx)])
    }

    func testPreferredCoinPrefersUnspentOverSpentRegardlessOfOrder() {
        let spent = coin(txid: "aaa", amount: 50_000, isConfirmed: true, spentBy: "spend0", isSpendConfirmed: true)
        let unspent = coin(txid: "bbb", amount: 25_000, isConfirmed: true)

        XCTAssertEqual(WalletEngine.preferredCoin(spent, unspent), unspent)
        XCTAssertEqual(WalletEngine.preferredCoin(unspent, spent), unspent)
    }
}
