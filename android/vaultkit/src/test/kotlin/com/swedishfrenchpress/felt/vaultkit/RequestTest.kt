package com.swedishfrenchpress.felt.vaultkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What `spend` refuses before it searches: requests that could not be
 * relayed, or that are not what a vault is for.
 */
class RequestTest {
    private fun vault() = Vault(testEntropy(61), VaultLevel.LEVEL_64, VaultNetwork.REGTEST)

    private fun funding(vault: Vault, amount: ULong = 50_000uL) =
        VaultFunding.fromTransaction(fabricatedFunding(vault.scriptPubKey, amount), vault)

    private val destination = VaultDestination.Address(TEST_DESTINATION)

    /**
     * A request can be asked about without a search: what `spend` would
     * refuse it with is thrown at once, and a good request passes, and is
     * the request `spend` then takes.
     */
    @Test
    fun aRequestIsRefusedWithoutASearch() {
        val vault = vault()
        val funding = funding(vault)
        vault.requireSpendable(funding, destination, 2_200uL)
        expectError<VaultError.FeeExceedsAmount> { vault.requireSpendable(funding, destination, 50_000uL) }
        expectError<VaultError.FeeExceedsAmount> { vault.requireSpendable(funding, destination, 60_000uL) }
        val small = expectError<VaultError.PaymentTooSmall> { vault.requireSpendable(funding, destination, 49_900uL) }
        assertEquals(294uL, small.minimum)
        val low = expectError<VaultError.FeeTooLow> { vault.requireSpendable(funding, destination, 500uL) }
        assertEquals(vault.spendVirtualSize(destination).toULong(), low.minimum)
        vault.requireSpendable(funding, destination, 500uL, VaultSpendOptions(minimumFeeRate = 0.25))
        expectError<VaultError.DestinationIsTheVault> { vault.requireSpendable(funding, VaultDestination.Address(vault.address), 2_200uL) }
        expectError<VaultError.AddressOnAnotherNetwork> {
            vault.requireSpendable(funding, VaultDestination.Address("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4"), 2_200uL)
        }
        // Each of these is what `spend` says too, before it searches.
        expectError<VaultError.FeeExceedsAmount> { vault.spend(funding, destination, 50_000uL) }
        expectError<VaultError.PaymentTooSmall> { vault.spend(funding, destination, 49_900uL) }
        expectError<VaultError.FeeTooLow> { vault.spend(funding, destination, 500uL) }
    }

    @Test
    fun entropyMustBe32Bytes() {
        for (count in listOf(0, 16, 31, 33, 64)) {
            expectError<VaultError.EntropyMustBe32Bytes>("$count bytes") { Vault(ByteArray(count), VaultLevel.LEVEL_72, VaultNetwork.BITCOIN) }
        }
    }

    @Test
    fun fundingIsReadFromTheTransaction() {
        val vault = vault()
        val script = vault.scriptPubKey
        val raw = fabricatedFunding(script, 12_345uL)
        val funding = VaultFunding.fromTransaction(raw, vault)
        assertEquals(12_345uL, funding.amount)
        assertEquals(0u, funding.vout)
        assertEquals(Hash.sha256d(raw).reversedArray().toHex(), funding.txid)
        assertEquals(funding, VaultFunding.of(funding.txid.uppercase(), 0u, 12_345uL))

        expectError<VaultError.FundingDoesNotPayTheVault> {
            VaultFunding.fromTransaction(fabricatedFunding(bytesOf(0x00, 0x14, ByteArray(20) { 3 }), 1uL), vault)
        }
        expectError<VaultError.FundingNotUnderstood> { VaultFunding.fromTransaction(byteArrayOf(1, 2, 3), vault) }
        // Two outputs to the vault: only one could ever be released.
        val twice = bytesOf(
            Wire.uint32(2u), 0x01, ByteArray(32) { 7 }, Wire.uint32(0u), 0x00, Wire.uint32(0xffff_ffffu), 0x02,
            Wire.uint64(1_000uL), Wire.slice(script), Wire.uint64(2_000uL), Wire.slice(script), Wire.uint32(0u),
        )
        expectError<VaultError.FundingPaysTheVaultTwice> { VaultFunding.fromTransaction(twice, vault) }
        // The vault's output among others is found by its script, wherever it stands.
        val third = bytesOf(
            Wire.uint32(2u), 0x01, ByteArray(32) { 7 }, Wire.uint32(0u), 0x00, Wire.uint32(0xffff_ffffu), 0x03,
            Wire.uint64(1_000uL), Wire.slice(bytesOf(0x00, 0x14, ByteArray(20) { 3 })),
            Wire.uint64(2_000uL), Wire.slice(bytesOf(0x51, 0x20, ByteArray(32) { 4 })),
            Wire.uint64(3_000uL), Wire.slice(script), Wire.uint32(0u),
        )
        assertEquals(2u, VaultFunding.fromTransaction(third, vault).vout)
        assertEquals(3_000uL, VaultFunding.fromTransaction(third, vault).amount)
        expectError<VaultError.FundingNotUnderstood> { VaultFunding.of("abc", 0u, 1uL) }
        expectError<VaultError.FundingNotUnderstood> { VaultFunding.of("zz".repeat(32), 0u, 1uL) }
        // A real SegWit transaction, with witness data, is read too: the mainnet funding of the level 88 lock.
        val mainnet = ParsedTransaction.parse(Fixtures.hexFile("mainnet-pins-88-funding.hex"))
        assertEquals("0f48e4ae9a71dc1848fe33c69057a09d33b640bb22e38e91bcf74565cc14266a", mainnet.txid)
    }

    @Test
    fun requestsThatWouldNotRelayAreRefusedBeforeAnySearch() {
        val vault = vault()
        val funding = funding(vault)
        val size = vault.spendVirtualSize(destination)
        assertEquals(1_061, size)

        // The fee: below 1 sat/vB is refused, exactly 1 sat/vB is not.
        assertEquals(size.toULong(), expectError<VaultError.FeeTooLow> { vault.spend(funding, destination, size.toULong() - 1uL) }.minimum)
        assertEquals(size.toULong(), expectError<VaultError.FeeTooLow> { vault.spend(funding, destination, 0uL) }.minimum)
        vault.spend(funding, destination, size.toULong())
        // A lower rate is possible when asked for.
        vault.spend(funding, destination, 200uL, VaultSpendOptions(minimumFeeRate = 0.1))
        // A rate that is no rate is refused where the options are made.
        for (rate in listOf(-1.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            try {
                VaultSpendOptions(minimumFeeRate = rate)
                org.junit.Assert.fail("a fee rate of $rate")
            } catch (expected: IllegalArgumentException) {
            }
        }

        // The amount: nothing left, or only dust.
        expectError<VaultError.FeeExceedsAmount> { vault.spend(funding, destination, 50_000uL) }
        expectError<VaultError.FeeExceedsAmount> { vault.spend(funding, destination, 60_000uL) }
        assertEquals(294uL, expectError<VaultError.PaymentTooSmall> { vault.spend(funding, destination, 50_000uL - 293uL) }.minimum)
        vault.spend(funding, destination, 50_000uL - 294uL)
    }

    @Test
    fun destinationsAreChecked() {
        val vault = vault()
        val funding = funding(vault)

        expectError<VaultError.AddressOnAnotherNetwork> { vault.spend(funding, VaultDestination.Address("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4"), 2_200uL) }
        expectError<VaultError.AddressNotUnderstood> { vault.spend(funding, VaultDestination.Address("hello"), 2_200uL) }
        expectError<VaultError.DestinationIsTheVault> { vault.spend(funding, VaultDestination.Address(vault.address), 2_200uL) }
        expectError<VaultError.DestinationNotStandard> { vault.spend(funding, VaultDestination.ScriptPubKey(byteArrayOf(0x51)), 2_200uL) }
        expectError<VaultError.DestinationNotStandard> { vault.spend(funding, VaultDestination.ScriptPubKey(byteArrayOf(0x6a, 0x01, 0x00)), 2_200uL) }
        expectError<VaultError.DestinationNotStandard> { vault.spendVirtualSize(VaultDestination.ScriptPubKey(byteArrayOf(0x51))) }
        expectError<VaultError.AddressOnAnotherNetwork> { vault.spendVirtualSize(VaultDestination.Address("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4")) }

        // Every kind of address a wallet may show is accepted.
        val keyHash = ByteArray(20) { 0x11 }
        val scriptHash = ByteArray(32) { 0x22 }
        val scripts = listOf(
            bytesOf(0x76, 0xa9, 0x14, keyHash, 0x88, 0xac),
            bytesOf(0xa9, 0x14, keyHash, 0x87),
            bytesOf(0x00, 0x14, keyHash),
            bytesOf(0x00, 0x20, scriptHash),
            bytesOf(0x51, 0x20, scriptHash),
        )
        for (script in scripts) {
            val spend = vault.spend(funding, VaultDestination.ScriptPubKey(script), 2_200uL)
            assertEquals(script.toHex(), ParsedTransaction.parse(spend.rawTransaction).outputs[0].script.toHex())
            assertTrue(spend.virtualSize <= vault.spendVirtualSize(VaultDestination.ScriptPubKey(script)))
            assertTrue(spend.virtualSize >= vault.spendVirtualSize(VaultDestination.ScriptPubKey(script)) - 1)
        }
    }

    @Test
    fun aVaultDoesNotPrintItsSecrets() {
        val vault = vault()
        val texts = listOf("$vault", vault.toString(), listOf(vault).toString())
        val secrets = vault.scalars.map { it.toHex64() } + listOf(vault.ordinarySecretKey.toHex()) + vault.openings.map { it.toHex() }
        for (text in texts) {
            assertTrue(text.contains(vault.address))
            for (secret in secrets) assertFalse(text.contains(secret))
            assertFalse(text.contains("scalars"))
        }
        // What the vault hands out is a copy: changing it changes nothing in the vault.
        val script = vault.witnessScript
        script[0] = (script[0].toInt() xor 1).toByte()
        assertFalse(script.contentEquals(vault.witnessScript))
    }

    @Test
    fun aCheckpointSurvivesBeingStored() {
        val plan = Case.make(VaultLevel.LEVEL_64, seed = 62).plan
        val checkpoint = VaultSearchCheckpoint(1uL shl 40, plan.requestFingerprint)
        val stored = checkpoint.encode()
        assertEquals(checkpoint, VaultSearchCheckpoint.decode(stored))
        assertEquals(checkpoint.hashCode(), VaultSearchCheckpoint.decode(stored)!!.hashCode())
        for (bad in listOf("", "12", "12:", "x:" + "00".repeat(32), "12:" + "00".repeat(31), "-1:" + "00".repeat(32), "1:2:3")) {
            assertEquals(bad, null, VaultSearchCheckpoint.decode(bad))
        }
    }
}
