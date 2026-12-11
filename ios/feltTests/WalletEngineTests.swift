import XCTest
@testable import felt

/// The BDK engine against an in-memory wallet: key derivation, receive
/// addresses, building payments and how transactions come out as rows. No
/// server is involved; nothing here touches the network.
final class WalletEngineTests: XCTestCase {
    private static let testMnemonic =
        "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about"
    private static let rates = FeeRates(fast: 5, normal: 2, slow: 1)

    private func makeEngine(network: BitcoinNetwork = .regtest) async throws -> WalletEngine {
        let engine = WalletEngine()
        _ = try await engine.open(
            mnemonic: Self.testMnemonic,
            network: network,
            storage: .inMemory,
            serverURL: "http://localhost:1"
        )
        return engine
    }

    /// A transaction with one made-up input paying `value` to `script`. It is
    /// only ever handed to the wallet as "seen on the network".
    private func transaction(paying value: UInt64, to script: Data, seed: UInt8) -> Data {
        var bytes = Data([0x02, 0x00, 0x00, 0x00])          // version 2
        bytes.append(0x01)                                   // one input
        bytes.append(Data(repeating: seed, count: 32))       // previous transaction
        bytes.append(contentsOf: [0x00, 0x00, 0x00, 0x00])   // previous output index
        bytes.append(0x00)                                   // empty script
        bytes.append(contentsOf: [0xff, 0xff, 0xff, 0xff])   // sequence
        bytes.append(0x01)                                   // one output
        withUnsafeBytes(of: value.littleEndian) { bytes.append(contentsOf: $0) }
        bytes.append(UInt8(script.count))
        bytes.append(script)
        bytes.append(contentsOf: [0x00, 0x00, 0x00, 0x00])   // lock time
        return bytes
    }

    /// Gives the wallet spendable coins: our own unconfirmed change counts as
    /// spendable, where an incoming payment would not.
    private func fund(_ engine: WalletEngine, sats: UInt64, seed: UInt8 = 1) async throws {
        let changeScript = try await engine.scriptForTesting(change: true, index: 0)
        try await engine.admitForTesting(
            transactionBytes: transaction(paying: sats, to: changeScript, seed: seed)
        )
    }

    /// Someone else's address: another seed's wallet.
    private func otherWalletAddress() async throws -> String {
        let other = WalletEngine()
        _ = try await other.open(
            mnemonic: "legal winner thank year wave sausage worth useful legal winner thank yellow",
            network: .regtest, storage: .inMemory, serverURL: "http://localhost:1"
        )
        return try await other.receiveAddress().address
    }

    // MARK: Keys and addresses

    func testBIP84FirstReceiveAddressOnMainnetMatchesTheKnownAnswer() async throws {
        let engine = try await makeEngine(network: .bitcoin)
        let address = try await engine.receiveAddress()
        XCTAssertEqual(address.address, "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu")
        XCTAssertEqual(address.index, 0)
    }

    func testOtherNetworksUseTheirOwnAddressPrefix() async throws {
        let signet = try await makeEngine(network: .signet).receiveAddress()
        XCTAssertTrue(signet.address.hasPrefix("tb1q"))
        let regtest = try await makeEngine(network: .regtest).receiveAddress()
        XCTAssertTrue(regtest.address.hasPrefix("bcrt1q"))
        // Coin type 1' off mainnet: the same seed gives another key there.
        XCTAssertFalse(regtest.address.hasSuffix("z306fyu"))
    }

    func testOpeningRejectsAnInvalidSeedPhrase() async {
        let engine = WalletEngine()
        do {
            _ = try await engine.open(
                mnemonic: "abandon abandon abandon", network: .regtest,
                storage: .inMemory, serverURL: "http://localhost:1"
            )
            XCTFail("An invalid seed phrase must not open a wallet")
        } catch {
            XCTAssertEqual(error as? WalletError, .invalidMnemonic)
        }
    }

    func testGeneratedSeedPhraseIsTwelveValidWords() async {
        let phrase = await WalletEngine().generateMnemonic()
        XCTAssertEqual(SeedPhrase.words(phrase).count, 12)
        XCTAssertTrue(SeedPhrase.isValid(phrase))
    }

    func testReceiveAddressStaysTheSameUntilItIsUsed() async throws {
        let engine = try await makeEngine()
        let first = try await engine.receiveAddress()
        let again = try await engine.receiveAddress()
        XCTAssertEqual(first, again)
    }

    func testUseNewAddressRevealsTheNextOneAndStopsAtTheGap() async throws {
        let engine = try await makeEngine()
        var current = try await engine.receiveAddress()
        XCTAssertTrue(current.canUseNewAddress)

        // One address is revealed already; nineteen more reach the gap of 20.
        for expectedIndex in 1..<UInt32(WalletEngine.stopGap) {
            current = try await engine.revealNewAddress()
            XCTAssertEqual(current.index, expectedIndex)
        }
        XCTAssertFalse(current.canUseNewAddress, "20 unused addresses is the limit")

        // Asking again changes nothing: the wallet never runs past the gap.
        let refused = try await engine.revealNewAddress()
        XCTAssertFalse(refused.canUseNewAddress)
        let pinned = try await engine.receiveAddress(pinnedIndex: current.index)
        XCTAssertEqual(pinned.index, current.index, "The address the user asked for stays shown")
    }

    func testPaymentToTheShownAddressMovesReceiveToTheNextAddress() async throws {
        let engine = try await makeEngine()
        let first = try await engine.receiveAddress()
        let script = try await engine.scriptForTesting(change: false, index: first.index)
        try await engine.admitForTesting(transactionBytes: transaction(paying: 5_000, to: script, seed: 7))

        let next = try await engine.receiveAddress(pinnedIndex: first.index)
        XCTAssertEqual(next.index, first.index + 1, "A used address is never handed out again")
    }

    func testReserveReceiveAddressUsesDedicatedUsedAddressAndRespectsGapLimit() async throws {
        let dir = FileManager.default.temporaryDirectory
            .appendingPathComponent("felt-reserve-\(UUID().uuidString)", isDirectory: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        let store = dir.appendingPathComponent("wallet.sqlite")

        let engine = WalletEngine()
        _ = try await engine.open(
            mnemonic: Self.testMnemonic, network: .regtest, storage: .sqlite(store), serverURL: "http://localhost:1"
        )
        let receive0 = try await engine.receiveAddress()
        XCTAssertEqual(receive0.index, 0)

        // Reserving reveals index 1 and marks it used, leaving index 0 for Receive.
        let reserved = try await engine.reserveReceiveAddress()
        XCTAssertEqual(reserved.index, 1)
        XCTAssertNotEqual(receive0.address, reserved.address)
        let stillZero = try await engine.receiveAddress()
        XCTAssertEqual(stillZero.index, 0)

        // Survives closing and reopening once VaultManager re-marks its saved
        // destination (BDK only persists used state from transactions in store).
        await engine.close()
        _ = try await engine.open(
            mnemonic: Self.testMnemonic, network: .regtest, storage: .sqlite(store), serverURL: "http://localhost:1"
        )
        try await engine.markReceiveAddressUsed(reserved.address)
        let reopened = try await engine.receiveAddress()
        XCTAssertEqual(reopened.index, 0)

        // Once index 0 is paid, Receive skips past reserved index 1 to index 2.
        let script0 = try await engine.scriptForTesting(change: false, index: 0)
        try await engine.admitForTesting(transactionBytes: transaction(paying: 10_000, to: script0, seed: 11))
        let afterPay0 = try await engine.receiveAddress()
        XCTAssertEqual(afterPay0.index, 2)

        // When 20 revealed addresses are already unused, reserve claims the lowest
        // unused one (index 2) rather than widening the gap past 20.
        for _ in 1..<WalletEngine.stopGap {
            _ = try await engine.revealNewAddress()
        }
        let claimed = try await engine.reserveReceiveAddress()
        XCTAssertEqual(claimed.index, 2)
        let afterClaim = try await engine.receiveAddress()
        XCTAssertEqual(afterClaim.index, 3)
    }

    // MARK: Balance and rows

    func testIncomingPaymentIsPendingAndNotInTheBalanceUntilItConfirms() async throws {
        let engine = try await makeEngine()
        let address = try await engine.receiveAddress()
        let script = try await engine.scriptForTesting(change: false, index: address.index)
        try await engine.admitForTesting(transactionBytes: transaction(paying: 50_000, to: script, seed: 2))

        let snapshot = try await engine.snapshot()
        XCTAssertEqual(snapshot.balance, 0, "An incoming payment is not spendable before its first confirmation")
        let row = try XCTUnwrap(snapshot.transactions.first)
        XCTAssertEqual(row.type, .incoming)
        XCTAssertEqual(row.status, .pending)
        XCTAssertEqual(row.amount, 50_000)
        XCTAssertEqual(row.address, address.address)
        XCTAssertEqual(row.displayTitle, "Receiving Bitcoin")
    }

    func testOwnUnconfirmedChangeIsSpendable() async throws {
        let engine = try await makeEngine()
        try await fund(engine, sats: 100_000)
        let snapshot = try await engine.snapshot()
        XCTAssertEqual(snapshot.balance, 100_000)
    }

    // MARK: Building payments

    func testPreparedPaymentCarriesItsExactFeeForEachSpeed() async throws {
        let engine = try await makeEngine()
        try await fund(engine, sats: 100_000)
        let destination = try await makeEngine(network: .regtest).revealNewAddress().address

        let prepared = await engine.prepare(address: destination, amount: .exact(20_000), rates: Self.rates)
        let fast = try XCTUnwrap(try? prepared[.fast]?.get())
        let normal = try XCTUnwrap(try? prepared[.normal]?.get())
        let slow = try XCTUnwrap(try? prepared[.slow]?.get())

        for send in [fast, normal, slow] {
            XCTAssertEqual(send.amount, 20_000)
            XCTAssertEqual(send.address, destination)
            XCTAssertEqual(send.total, 20_000 + send.fee)
            XCTAssertGreaterThan(send.fee, 0)
        }
        XCTAssertGreaterThan(fast.fee, normal.fee)
        XCTAssertGreaterThan(normal.fee, slow.fee)
    }

    /// Every review builds a payment per fee speed, and only one of them is
    /// ever sent. If each build took a change address of its own, reviews that
    /// were closed again would leave a run of unused change addresses, and a
    /// later restore, which stops after 20 unused in a row, could miss change.
    func testReviewingAPaymentOverAndOverUsesOneChangeAddress() async throws {
        let engine = try await makeEngine()
        try await fund(engine, sats: 100_000)
        let destination = try await otherWalletAddress()
        let before = try await engine.revealedChangeAddressCountForTesting()

        for _ in 0..<8 {
            let prepared = await engine.prepare(address: destination, amount: .exact(20_000), rates: Self.rates)
            XCTAssertNotNil(try? prepared[.normal]?.get())
        }

        let after = try await engine.revealedChangeAddressCountForTesting()
        XCTAssertEqual(after, before + 1, "All 24 builds share the one next change address")
    }

    func testAmountPlusFeeOverTheBalanceIsInsufficientFunds() async throws {
        let engine = try await makeEngine()
        try await fund(engine, sats: 10_000)
        let destination = try await engine.receiveAddress().address

        let prepared = await engine.prepare(address: destination, amount: .exact(10_000), rates: Self.rates)
        for speed in FeeSpeed.allCases {
            guard case .failure(let error) = prepared[speed] else {
                return XCTFail("The whole balance leaves nothing for the fee at \(speed)")
            }
            XCTAssertEqual(error, .insufficientFunds)
            XCTAssertEqual(error.userFacingWalletMessage, "Not enough bitcoin to cover the network fee")
        }
    }

    func testAnEmptyWalletCannotCoverAnyPayment() async throws {
        let engine = try await makeEngine()
        let destination = try await engine.receiveAddress().address
        let prepared = await engine.prepare(address: destination, amount: .exact(1_000), rates: Self.rates)
        guard case .failure(let error) = prepared[.normal] else { return XCTFail("Nothing to spend") }
        XCTAssertEqual(error, .insufficientFunds)
    }

    func testIncomingUnconfirmedCoinsAreNotSpent() async throws {
        let engine = try await makeEngine()
        let address = try await engine.receiveAddress()
        let script = try await engine.scriptForTesting(change: false, index: address.index)
        try await engine.admitForTesting(transactionBytes: transaction(paying: 80_000, to: script, seed: 3))

        // The balance is zero, so neither an amount nor Max may reach for it.
        let exact = await engine.prepare(address: address.address, amount: .exact(10_000), rates: Self.rates)
        guard case .failure(let exactError) = exact[.slow] else { return XCTFail("Pending coins were spent") }
        XCTAssertEqual(exactError, .insufficientFunds)
        let max = await engine.prepare(address: address.address, amount: .max, rates: Self.rates)
        guard case .failure = max[.slow] else { return XCTFail("Max spent pending coins") }
    }

    func testDustAmountIsTooSmallToSend() async throws {
        let engine = try await makeEngine()
        try await fund(engine, sats: 100_000)
        let destination = try await engine.receiveAddress().address

        let prepared = await engine.prepare(address: destination, amount: .exact(100), rates: Self.rates)
        guard case .failure(let error) = prepared[.normal] else { return XCTFail("100 sat is dust") }
        XCTAssertEqual(error, .amountTooSmall)
        XCTAssertEqual(error.userFacingWalletMessage, "Amount is too small to send")
    }

    func testMaxTooSmallForTheFeeSaysTheFeeCannotBeCovered() async throws {
        let engine = try await makeEngine()
        try await fund(engine, sats: 700)
        let destination = try await makeEngine().revealNewAddress().address

        // At 5 sat/vB the fee leaves less than the smallest payment there is.
        let prepared = await engine.prepare(address: destination, amount: .max, rates: Self.rates)
        guard case .failure(let error) = prepared[.fast] else { return XCTFail("700 sat less the fee is dust") }
        XCTAssertEqual(error, .insufficientFunds)
        XCTAssertEqual(error.userFacingWalletMessage, "Not enough bitcoin to cover the network fee")
    }

    func testMaxSendsEverythingSpendableLessTheFee() async throws {
        let engine = try await makeEngine()
        try await fund(engine, sats: 100_000)
        let destination = try await makeEngine().revealNewAddress().address

        let prepared = await engine.prepare(address: destination, amount: .max, rates: Self.rates)
        let fast = try XCTUnwrap(try? prepared[.fast]?.get())
        let slow = try XCTUnwrap(try? prepared[.slow]?.get())
        XCTAssertEqual(fast.total, 100_000, "Max leaves nothing behind")
        XCTAssertEqual(slow.total, 100_000)
        XCTAssertEqual(fast.amount, 100_000 - fast.fee)
        XCTAssertGreaterThan(slow.amount, fast.amount, "A slower speed leaves more for the recipient")
    }

    func testAddressForAnotherNetworkIsRefused() async throws {
        let engine = try await makeEngine(network: .regtest)
        try await fund(engine, sats: 100_000)
        let prepared = await engine.prepare(
            address: "bc1qcr8te4kr609gcawutmrza0j4xv80jy8z306fyu",
            amount: .exact(20_000),
            rates: Self.rates
        )
        guard case .failure(let error) = prepared[.normal] else { return XCTFail("Wrong network") }
        XCTAssertEqual(error, .address(.wrongNetwork(address: .mainnet, wallet: .regtest)))
    }

    // MARK: Sent payments

    func testSentPaymentJoinsTheWalletAtOnce() async throws {
        let engine = try await makeEngine()
        try await fund(engine, sats: 100_000)
        let destination = try await otherWalletAddress()

        let prepared = await engine.prepare(address: destination, amount: .exact(30_000), rates: Self.rates)
        let send = try XCTUnwrap(try? prepared[.normal]?.get())
        try await engine.admitPreparedForTesting(id: send.id)

        let snapshot = try await engine.snapshot()
        XCTAssertEqual(snapshot.balance, 100_000 - 30_000 - send.fee, "Change stays spendable")
        let row = try XCTUnwrap(snapshot.transactions.first { $0.id == send.txid })
        XCTAssertEqual(row.type, .outgoing)
        XCTAssertFalse(row.isSelfTransfer)
        XCTAssertEqual(row.status, .pending)
        XCTAssertEqual(row.amount, 30_000)
        XCTAssertEqual(row.fee, send.fee)
        XCTAssertEqual(row.address, destination)
        XCTAssertEqual(row.displayTitle, "Bitcoin sent")
    }

    /// A payment the server accepted can be missing from its answers for a few
    /// seconds. A sync in that window must not hand the coins back.
    func testASyncThatMissesAJustSentPaymentDoesNotDropIt() async throws {
        let engine = try await makeEngine()
        try await fund(engine, sats: 100_000)
        let destination = try await otherWalletAddress()
        let prepared = await engine.prepare(address: destination, amount: .exact(30_000), rates: Self.rates)
        let send = try XCTUnwrap(try? prepared[.normal]?.get())
        try await engine.admitPreparedForTesting(id: send.id)

        try await engine.evictForTesting(txid: send.txid)

        let snapshot = try await engine.snapshot()
        XCTAssertNotNil(snapshot.transactions.first { $0.id == send.txid }, "The payment keeps its row")
        XCTAssertEqual(snapshot.balance, 100_000 - 30_000 - send.fee, "Its coins stay spent")
    }

    /// Once the server has had time to list a payment and still does not, the
    /// payment never arrived: its coins are the wallet's again.
    func testAPaymentTheServerStillLacksAfterTwoMinutesIsDropped() async throws {
        let engine = try await makeEngine()
        try await fund(engine, sats: 100_000)
        let destination = try await otherWalletAddress()
        let prepared = await engine.prepare(address: destination, amount: .exact(30_000), rates: Self.rates)
        let send = try XCTUnwrap(try? prepared[.normal]?.get())
        try await engine.admitPreparedForTesting(id: send.id)

        try await engine.evictForTesting(txid: send.txid, now: Date().addingTimeInterval(180))

        let snapshot = try await engine.snapshot()
        XCTAssertNil(snapshot.transactions.first { $0.id == send.txid })
        XCTAssertEqual(snapshot.balance, 100_000)
    }

    func testPaymentToOurOwnAddressIsSentToYourself() async throws {
        let engine = try await makeEngine()
        try await fund(engine, sats: 100_000)
        let own = try await engine.receiveAddress().address

        let prepared = await engine.prepare(address: own, amount: .exact(40_000), rates: Self.rates)
        let send = try XCTUnwrap(try? prepared[.normal]?.get())
        try await engine.admitPreparedForTesting(id: send.id)

        let snapshot = try await engine.snapshot()
        let row = try XCTUnwrap(snapshot.transactions.first { $0.id == send.txid })
        XCTAssertTrue(row.isSelfTransfer)
        XCTAssertEqual(row.displayTitle, "Sent to yourself")
        XCTAssertEqual(row.amount, 40_000)
        XCTAssertEqual(row.fee, send.fee)
        XCTAssertEqual(row.address, own)
    }

    func testAPreparedPaymentCanOnlyBeUsedOnce() async throws {
        let engine = try await makeEngine()
        try await fund(engine, sats: 100_000)
        let destination = try await engine.receiveAddress().address
        let prepared = await engine.prepare(address: destination, amount: .exact(20_000), rates: Self.rates)
        let normal = try XCTUnwrap(try? prepared[.normal]?.get())
        let fast = try XCTUnwrap(try? prepared[.fast]?.get())

        try await engine.admitPreparedForTesting(id: normal.id)

        // Sending one speed drops the others built beside it, and itself.
        for id in [normal.id, fast.id] {
            do {
                _ = try await engine.broadcast(id: id)
                XCTFail("A payment that was already sent went out again")
            } catch {
                XCTAssertEqual(error as? WalletError, .reviewExpired)
            }
        }
    }
}
