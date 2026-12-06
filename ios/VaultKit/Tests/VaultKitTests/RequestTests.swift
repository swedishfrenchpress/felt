import XCTest
@testable import VaultKit

/// What `spend` refuses before it searches: requests that could not be
/// relayed, or that are not what a vault is for.
final class RequestTests: XCTestCase {
    private func vault() throws -> Vault { try Vault(entropy: testEntropy(61), level: .level64, network: .regtest) }

    private func funding(_ vault: Vault, amount: UInt64 = 50_000) throws -> VaultFunding {
        try VaultFunding(transaction: Data(fabricatedFunding(paying: Array(vault.scriptPubKey), amount: amount)), payingTo: vault)
    }

    private func error(_ vault: Vault, _ funding: VaultFunding, to destination: VaultDestination = .address(testDestination), fee: UInt64 = 2_200,
                       options: VaultSpendOptions = VaultSpendOptions()) async -> VaultError? {
        do {
            _ = try await vault.spend(funding: funding, to: destination, fee: fee, options: options)
            return nil
        } catch {
            return error as? VaultError
        }
    }

    func testEntropyMustBe32Bytes() {
        for count in [0, 16, 31, 33, 64] {
            XCTAssertThrowsError(try Vault(entropy: Data(count: count), level: .level72, network: .bitcoin)) {
                XCTAssertEqual($0 as? VaultError, .entropyMustBe32Bytes)
            }
        }
    }

    func testFundingIsReadFromTheTransaction() throws {
        let vault = try vault()
        let script = Array(vault.scriptPubKey)
        let raw = fabricatedFunding(paying: script, amount: 12_345)
        let funding = try VaultFunding(transaction: Data(raw), payingTo: vault)
        XCTAssertEqual(funding.amount, 12_345)
        XCTAssertEqual(funding.vout, 0)
        XCTAssertEqual(funding.txid, Array(Hash.sha256d(raw).reversed()).hex)

        XCTAssertThrowsError(try VaultFunding(transaction: Data(fabricatedFunding(paying: [0x00, 0x14] + [UInt8](repeating: 3, count: 20), amount: 1)), payingTo: vault)) {
            XCTAssertEqual($0 as? VaultError, .fundingDoesNotPayTheVault)
        }
        XCTAssertThrowsError(try VaultFunding(transaction: Data([1, 2, 3]), payingTo: vault)) {
            XCTAssertEqual($0 as? VaultError, .fundingNotUnderstood)
        }
        // Two outputs to the vault: only one could ever be released.
        var twice = Wire.uint32(2) + [0x01] + [UInt8](repeating: 7, count: 32) + Wire.uint32(0) + [0x00] + Wire.uint32(0xffff_ffff) + [0x02]
        twice += Wire.uint64(1_000) + Wire.slice(script) + Wire.uint64(2_000) + Wire.slice(script) + Wire.uint32(0)
        XCTAssertThrowsError(try VaultFunding(transaction: Data(twice), payingTo: vault)) {
            XCTAssertEqual($0 as? VaultError, .fundingPaysTheVaultTwice)
        }
        XCTAssertThrowsError(try VaultFunding(txid: "abc", vout: 0, amount: 1)) {
            XCTAssertEqual($0 as? VaultError, .fundingNotUnderstood)
        }
        // A real SegWit transaction, with witness data, is read too: the mainnet funding of the level 88 lock.
        let mainnet = try ParsedTransaction(try Fixtures.hex("mainnet-pins-88-funding.hex"))
        XCTAssertEqual(mainnet.txid, "0f48e4ae9a71dc1848fe33c69057a09d33b640bb22e38e91bcf74565cc14266a")
    }

    func testRequestsThatWouldNotRelayAreRefusedBeforeAnySearch() async throws {
        let vault = try vault()
        let funding = try funding(vault)
        let size = try vault.spendVirtualSize(to: .address(testDestination))
        XCTAssertEqual(size, 1_061)

        // The fee: below 1 sat/vB is refused, exactly 1 sat/vB is not.
        let low = await error(vault, funding, fee: UInt64(size) - 1)
        XCTAssertEqual(low, .feeTooLow(minimum: UInt64(size)))
        let zero = await error(vault, funding, fee: 0)
        XCTAssertEqual(zero, .feeTooLow(minimum: UInt64(size)))
        let enough = await error(vault, funding, fee: UInt64(size))
        XCTAssertNil(enough)
        // A lower rate is possible when asked for.
        let asked = await error(vault, funding, fee: 200, options: VaultSpendOptions(minimumFeeRate: 0.1))
        XCTAssertNil(asked)

        // The amount: nothing left, or only dust.
        let all = await error(vault, funding, fee: 50_000)
        XCTAssertEqual(all, .feeExceedsAmount)
        let more = await error(vault, funding, fee: 60_000)
        XCTAssertEqual(more, .feeExceedsAmount)
        let dust = await error(vault, funding, fee: 50_000 - 293)
        XCTAssertEqual(dust, .paymentTooSmall(minimum: 294))
        let justEnough = await error(vault, funding, fee: 50_000 - 294)
        XCTAssertNil(justEnough)
    }

    func testDestinationsAreChecked() async throws {
        let vault = try vault()
        let funding = try funding(vault)

        let mainnet = await error(vault, funding, to: .address("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4"))
        XCTAssertEqual(mainnet, .addressOnAnotherNetwork)
        let nonsense = await error(vault, funding, to: .address("hello"))
        XCTAssertEqual(nonsense, .addressNotUnderstood)
        let itself = await error(vault, funding, to: .address(vault.address))
        XCTAssertEqual(itself, .destinationIsTheVault)
        let bare = await error(vault, funding, to: .scriptPubKey(Data([0x51])))
        XCTAssertEqual(bare, .destinationNotStandard)
        let data = await error(vault, funding, to: .scriptPubKey(Data([0x6a, 0x01, 0x00])))
        XCTAssertEqual(data, .destinationNotStandard)

        // Every kind of address a wallet may show is accepted.
        let keyHash = [UInt8](repeating: 0x11, count: 20)
        let scriptHash = [UInt8](repeating: 0x22, count: 32)
        let scripts: [[UInt8]] = [
            [0x76, 0xa9, 0x14] + keyHash + [0x88, 0xac],
            [0xa9, 0x14] + keyHash + [0x87],
            [0x00, 0x14] + keyHash,
            [0x00, 0x20] + scriptHash,
            [0x51, 0x20] + scriptHash,
        ]
        for script in scripts {
            let spend = try await vault.spend(funding: funding, to: .scriptPubKey(Data(script)), fee: 2_200)
            XCTAssertEqual(try ParsedTransaction(Array(spend.rawTransaction)).outputs[0].script, script)
            XCTAssertLessThanOrEqual(spend.virtualSize, try vault.spendVirtualSize(to: .scriptPubKey(Data(script))))
        }
    }

    func testAVaultDoesNotPrintItsSecrets() throws {
        let vault = try vault()
        var dumped = ""
        dump(vault, to: &dumped)
        let texts = ["\(vault)", String(describing: vault), String(reflecting: vault), dumped]
        let secrets = vault.scalars.map(\.hex) + [vault.ordinarySecretKey.hex] + vault.openings.map(\.hex)
        for text in texts {
            XCTAssertTrue(text.contains(vault.address))
            for secret in secrets { XCTAssertFalse(text.contains(secret)) }
            XCTAssertFalse(text.contains("scalars"))
        }
    }
}
