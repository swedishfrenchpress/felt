package com.swedishfrenchpress.felt.vaultkit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Judged test 4: the model refuses bad spends. Each test starts from a good
 * spend the engine found, changes one thing, and expects a refusal.
 */
class RefusalTest {
    private class Good(val test: Case, val raw: ByteArray, val witness: List<ByteArray>) {
        val script: ByteArray get() = test.vault.scriptPubKey
        val layout: LockLayout get() = test.vault.layout
    }

    private companion object {
        val good: Good by lazy {
            val test = Case.make(VaultLevel.LEVEL_64, seed = 41)
            val spend = test.vault.spend(test.funding, test.destination, 2_200uL)
            val raw = spend.rawTransaction
            Good(test, raw, ParsedTransaction.parse(raw).inputs[0].witness)
        }
    }

    /** Where the items of a position sit in the witness: T, A, the opening, B, the index; the tag below T when pinned. */
    private class Items(val tag: Int?, val short: Int, val keyA: Int, val opening: Int, val keyB: Int, val index: Int)

    private fun itemsOf(position: Int, layout: LockLayout): Items {
        var at = 1
        for (later in layout.positions - 1 downTo position + 1) at += if (later < layout.pins) 6 else 5
        val tag = if (position < layout.pins) at else null
        if (tag != null) at += 1
        return Items(tag, at, at + 1, at + 2, at + 3, at + 4)
    }

    private fun refusal(witness: List<ByteArray>): ScriptModel.Refusal? =
        ScriptModel.check(replacingWitness(good.raw, witness), fundingScript = good.script, amount = good.test.funding.amount)

    private fun swapped(witness: List<ByteArray>, a: Int, b: Int): List<ByteArray> {
        val copy = witness.toMutableList()
        copy[a] = witness[b]
        copy[b] = witness[a]
        return copy
    }

    private fun replaced(witness: List<ByteArray>, at: Int, item: ByteArray): List<ByteArray> {
        val copy = witness.toMutableList()
        copy[at] = item
        return copy
    }

    private fun flipped(item: ByteArray, at: Int): ByteArray {
        val copy = item.copyOf()
        copy[at] = (copy[at].toInt() xor 1).toByte()
        return copy
    }

    private fun assertReleaseCheckRefuses(raw: ByteArray, message: String) {
        expectError<VaultError.CheckFailed>(message) { good.test.vault.check(raw, good.test.funding, good.test.destination, 2_200uL) }
    }

    @Test
    fun theGoodSpendPasses() {
        assertNull(refusal(good.witness))
        assertEquals(good.raw.toHex(), replacingWitness(good.raw, good.witness).toHex())
        good.test.vault.check(good.raw, good.test.funding, good.test.destination, 2_200uL)
        assertEquals(51, good.witness.size)
    }

    @Test
    fun aChangedAmountIsRefused() {
        for (delta in listOf(1uL, 2uL, 1_000uL)) {
            val changed = payingLess(good.raw, delta)
            val refusal = ScriptModel.check(changed, fundingScript = good.script, amount = 50_000uL)!!
            assertEquals("the first signature check of the first position", 1_818, refusal.offset)
            assertReleaseCheckRefuses(changed, "paying $delta less")
        }
        // The same bytes against a coin of another amount.
        assertNotNull(ScriptModel.check(good.raw, fundingScript = good.script, amount = 50_001uL))
    }

    @Test
    fun aChangedDestinationIsRefused() {
        val parsed = ParsedTransaction.parse(good.raw)
        val otherScript = flipped(parsed.outputs[0].script, parsed.outputs[0].script.size - 1)
        val moved = SpendTransaction(
            parsed.inputs[0].outPoint, parsed.inputs[0].sequence, parsed.outputs[0].value, otherScript, parsed.locktime,
        ).serialized(good.witness)
        val refusal = ScriptModel.check(moved, fundingScript = good.script, amount = 50_000uL)!!
        assertEquals(1_818, refusal.offset)
        assertReleaseCheckRefuses(moved, "another destination")

        // A changed nonce is another transaction too.
        val later = SpendTransaction(
            parsed.inputs[0].outPoint, parsed.inputs[0].sequence, parsed.outputs[0].value, parsed.outputs[0].script, parsed.locktime + 1u,
        ).serialized(good.witness)
        assertNotNull(ScriptModel.check(later, fundingScript = good.script, amount = 50_000uL))
        val otherSequence = SpendTransaction(
            parsed.inputs[0].outPoint, parsed.inputs[0].sequence + 1u, parsed.outputs[0].value, parsed.outputs[0].script, parsed.locktime,
        ).serialized(good.witness)
        assertNotNull(ScriptModel.check(otherSequence, fundingScript = good.script, amount = 50_000uL))
    }

    @Test
    fun swappedOpeningsAreRefused() {
        val layout = good.layout

        // The openings of two positions exchanged, everything else in place:
        // each no longer matches the commitment its index picks.
        for ((a, b) in listOf(0 to 1, 2 to 6, 5 to 6, 7 to 8)) {
            val witness = swapped(good.witness, itemsOf(a, layout).opening, itemsOf(b, layout).opening)
            val refusal = refusal(witness)
            assertNotNull("positions $a and $b", refusal)
            assertTrue(refusal!!.reason, refusal.reason.contains("OP_EQUALVERIFY"))
            assertTrue("refused in the selections", refusal.offset!! < 1_782)
        }

        // A forger's better try: two positions without a pin exchange their
        // openings and the indexes are put right, so the selections pass. This
        // is one of the 120 arrangements. The signature checks then refuse it,
        // because each opening only fits the digests of its own position.
        val reading = SpendCheck.read(good.witness, layout, good.test.vault.commitments)!!
        val entries = reading.opened.toMutableList()
        entries[5] = reading.opened[6]
        entries[6] = reading.opened[5]
        val picks = PoolRule.picks(layout, entries)!!
        assertEquals(reading.tagged, picks.pinned)
        var witness = swapped(good.witness, itemsOf(5, layout).opening, itemsOf(6, layout).opening)
        for (position in 0 until layout.positions) {
            witness = replaced(witness, itemsOf(position, layout).index, Script.number(picks.indexes[position]))
        }
        val refusal = refusal(witness)!!
        assertTrue(refusal.reason, refusal.reason.contains("OP_CHECKSIGVERIFY"))
        assertTrue("refused in the signature blocks", refusal.offset!! >= 1_815)
    }

    @Test
    fun aWrongTagIsRefused() {
        val layout = good.layout
        val vault = good.test.vault
        val reading = SpendCheck.read(good.witness, layout, vault.commitments)!!

        for (pin in 0 until layout.pins) {
            val at = itemsOf(pin, layout).tag!!
            val untouched = (0 until 79).first { it !in reading.opened && it !in reading.tagged }
            val candidates = listOf(
                "the tag of the position's own opening" to Hash.sha256(vault.openings[reading.opened[pin]]),
                "the tag of another pin" to Hash.sha256(vault.openings[reading.tagged[(pin + 1) % layout.pins]]),
                "the tag of an entry the spend never touched" to Hash.sha256(vault.openings[untouched]),
                "the opening itself in place of its tag" to vault.openings[reading.tagged[pin]],
                "one bit changed" to flipped(good.witness[at], 0),
            )
            for ((name, tag) in candidates) {
                val refusal = refusal(replaced(good.witness, at, tag))
                assertNotNull("pin $pin: $name", refusal)
                assertTrue("pin $pin: $name: ${refusal!!.reason}", refusal.reason.contains("OP_EQUALVERIFY"))
            }
        }
        // Two tags exchanged.
        assertNotNull(refusal(swapped(good.witness, itemsOf(0, layout).tag!!, itemsOf(1, layout).tag!!)))
    }

    @Test
    fun aWrongLengthIsRefused() {
        val layout = good.layout
        // The blocks start at byte 1815; each is 15 bytes, and the length check is its tenth byte.
        for (position in 0 until layout.positions) {
            val at = itemsOf(position, layout).short
            assertEquals(layout.lengths[position], good.witness[at].size)
            for (change in listOf("a byte less", "a byte more")) {
                val short = if (change == "a byte less") good.witness[at].copyOf(good.witness[at].size - 1) else good.witness[at] + byteArrayOf(0x01)
                val refusal = refusal(replaced(good.witness, at, short))
                assertNotNull("position $position, $change", refusal)
                assertTrue(refusal!!.reason, refusal.reason.contains("OP_EQUALVERIFY"))
                assertEquals("the length check of position $position", 1_815 + 15 * position + 9, refusal.offset)
            }
        }
        // A short signature of the right length but another t does not verify.
        val at = itemsOf(3, layout).short
        val refusal = refusal(replaced(good.witness, at, flipped(good.witness[at], good.witness[at].size - 2)))!!
        assertTrue(refusal.reason, refusal.reason.contains("OP_CHECKSIGVERIFY"))
    }

    @Test
    fun otherDamageIsRefused() {
        val layout = good.layout

        // An index moved by one, at a pinned and at an unpinned position.
        for (position in listOf(1, 7)) {
            val at = itemsOf(position, layout).index
            val value = if (good.witness[at].isEmpty()) 0 else good.witness[at].u(0)
            assertNotNull("index of position $position", refusal(replaced(good.witness, at, Script.number(if (value == 0) 1 else value - 1))))
        }
        // The two keys of a position exchanged.
        assertNotNull(refusal(swapped(good.witness, itemsOf(4, layout).keyA, itemsOf(4, layout).keyB)))
        // The ordinary signature of another transaction.
        val last = refusal(replaced(good.witness, 0, flipped(good.witness[0], 10)))!!
        assertTrue(last.reason, last.reason.contains("OP_CHECKSIG"))
        // An item too many, and an item too few.
        assertNotNull(refusal(listOf(byteArrayOf(0x01)) + good.witness))
        assertNotNull(refusal(good.witness.drop(1)))
        // A witness item larger than nodes relay.
        assertEquals("a witness item is too large to relay", refusal(listOf(ByteArray(81) { 1 }) + good.witness)?.reason)
        // Another script.
        val otherScript = replaced(good.witness, good.witness.size - 1, flipped(good.witness.last(), 0))
        assertEquals("the witness script does not hash to the output's program", refusal(otherScript)?.reason)
        // Bytes left over, and a transaction cut short.
        assertNotNull(ScriptModel.check(good.raw + byteArrayOf(0), fundingScript = good.script, amount = 50_000uL))
        assertNotNull(ScriptModel.check(good.raw.copyOf(good.raw.size - 1), fundingScript = good.script, amount = 50_000uL))
        assertNotNull(ScriptModel.check(ByteArray(0), fundingScript = good.script, amount = 50_000uL))
        // An output that is not a P2WSH output, and an input that is not there.
        assertNotNull(ScriptModel.check(good.raw, fundingScript = bytesOf(0x00, 0x14, ByteArray(20)), amount = 50_000uL))
        assertNotNull(ScriptModel.check(good.raw, input = 1, fundingScript = good.script, amount = 50_000uL))
    }

    /** Signatures that are right in mathematics but that nodes do not relay are refused too. */
    @Test
    fun signaturesNodesDoNotRelayAreRefused() {
        val layout = good.layout
        // The first position's opening with the other s: the same signature for the curve, a high s for Bitcoin.
        val at = itemsOf(0, layout).short
        val parsed = SignatureEncoding.parse(good.witness[at])!!
        val high = SignatureEncoding.encode(parsed.r, Scalar.negate(parsed.s))
        assertNotNull(refusal(replaced(good.witness, at, high)))
        // The ordinary signature with a high s keeps every length the script checks, so only the rule on s refuses it.
        val ordinary = SignatureEncoding.parse(good.witness[0])!!
        val refusal = refusal(replaced(good.witness, 0, SignatureEncoding.encode(ordinary.r, Scalar.negate(ordinary.s))))!!
        assertEquals("OP_CHECKSIG: the signature has a high s", refusal.reason)
        // Another hash type.
        val other = refusal(replaced(good.witness, 0, SignatureEncoding.encode(ordinary.r, ordinary.s, hashType = 0x81)))!!
        assertEquals("OP_CHECKSIG: the signature is not SIGHASH_ALL", other.reason)
    }

    @Test
    fun theReleaseCheckRefusesAGoodSpendOfAnotherPlan() {
        val vault = good.test.vault
        val funding = good.test.funding
        // Checked against another fee, destination or coin, the same good bytes are refused.
        expectError<VaultError.CheckFailed> { vault.check(good.raw, funding, good.test.destination, 2_201uL) }
        expectError<VaultError.CheckFailed> {
            vault.check(good.raw, funding, VaultDestination.Address("bcrt1qrp33g0q5c5txsp9arysrx4k6zdkfs4nce4xj0gdcccefvpysxf3qzf4jry"), 2_200uL)
        }
        val otherCoin = VaultFunding.of("ab".repeat(32), 0u, 50_000uL)
        expectError<VaultError.CheckFailed> { vault.check(good.raw, otherCoin, good.test.destination, 2_200uL) }
        val otherOutput = VaultFunding.of(funding.txid, 1u, 50_000uL)
        expectError<VaultError.CheckFailed> { vault.check(good.raw, otherOutput, good.test.destination, 2_200uL) }
        // A fee rate the spend does not reach.
        expectError<VaultError.FeeTooLow> { vault.check(good.raw, funding, good.test.destination, 2_200uL, VaultSpendOptions(minimumFeeRate = 3.0)) }
        // And by another vault.
        val other = Vault(testEntropy(99), VaultLevel.LEVEL_64, VaultNetwork.REGTEST)
        expectError<VaultError.CheckFailed> { other.check(good.raw, funding, good.test.destination, 2_200uL) }
    }

    /**
     * A spend that leaves a forger more than 120 arrangements passes the
     * script, as it would pass on the network, and is still never released.
     * The iPhone engine met five such transactions in the vaults of
     * fixtures/swift-hits.json; here they are built in full and shown to the checks.
     */
    @Test
    fun aSpendThatLeavesMoreArrangementsPassesTheScriptButNotTheReleaseCheck() {
        var built = 0
        for (hitVault in SwiftHitTest.all()) {
            for (hit in hitVault.hits.filter { it.string("what") == "tooManyArrangements" }) {
                val test = hitVault.case
                val plan = test.plan
                val vault = test.vault
                val layout = vault.layout
                val what = "seed ${hitVault.seed}, nonce ${hit.int("nonce")}"
                val locktime = SpendTransaction.FIRST_LOCKTIME + hit.int("nonce").toUInt()
                val digests = plan.digests(0u, locktime)
                val fits = (0 until layout.positions).map { plan.fit(it, digests[it], digests[it + 1])!! }
                val picks = PoolRule.picks(layout, fits.map { it.entry })!!
                val witness = ArrayList<ByteArray>()
                val ordinary = Curve.sign(digests[layout.positions], vault.ordinarySecretKey)!!
                witness.add(SignatureEncoding.encode(ordinary.first, ordinary.second))
                for (position in layout.positions - 1 downTo 0) {
                    val fit = fits[position]
                    val s = vault.scalars[fit.entry]
                    val parity = if (fit.sign == 1) FixedPoint.yParity else 1 - FixedPoint.yParity
                    if (position < layout.pins) witness.add(Hash.sha256(vault.openings[picks.pinned[position]]))
                    witness.add(SignatureEncoding.encode(FixedPoint.r, fit.t))
                    witness.add(Curve.recover(FixedPoint.r, s, digests[position], parity)!!)
                    witness.add(vault.openings[fit.entry])
                    witness.add(Curve.recover(FixedPoint.r, s, digests[position + 1], 1 - parity)!!)
                    witness.add(Script.number(picks.indexes[position]))
                }
                witness.add(vault.script)
                val raw = plan.transaction(0u, locktime).serialized(witness)

                assertNull("$what: the script is satisfied", ScriptModel.check(raw, fundingScript = vault.scriptPubKey, amount = test.funding.amount))
                val refused = expectError<VaultError.CheckFailed>(what) { vault.check(raw, test.funding, test.destination, 2_200uL) }
                assertTrue(refused.reason, refused.reason.contains("the spend would leave ${hit.int("arrangements")} arrangements, more than 120"))
                built += 1
            }
        }
        assertEquals(5, built)
    }
}
