package com.swedishfrenchpress.felt.vaultkit

import java.math.BigInteger

/**
 * A quantum vault: a P2WSH output locked by 79 hash commitments, spent once
 * by opening nine of them.
 *
 * The object holds the vault's secrets in memory. It never prints them:
 * `toString` shows the address only. Keep the 32 bytes of entropy somewhere
 * safe (the Keystore) and make the vault again when needed; the same
 * entropy, level and network always give the same vault, on Android and on
 * iPhone.
 *
 * A vault is for one payment in and one spend out. Never fund it twice, and
 * never build a second, different spend: each spend shows nine openings, and
 * the security bound is for one.
 */
class Vault internal constructor(
    scalars: List<BigInteger>,
    ordinaryKey: ByteArray,
    internal val layout: LockLayout,
    val level: VaultLevel,
    val network: VaultNetwork,
) {
    /** The secret scalars in pool order: `scalars[k]` belongs to the entry at place k. */
    internal val scalars: List<BigInteger>

    /** Each entry's opening: the signature (r, s) with SIGHASH_ALL, 60 bytes. */
    internal val openings: List<ByteArray>

    /** Each entry's commitment: HASH160 of its opening. */
    internal val commitments: List<ByteArray>
    internal val ordinarySecretKey: ByteArray
    internal val ordinaryPublicKey: ByteArray
    internal val script: ByteArray

    init {
        if (!Derivation.keepsSetupRule(scalars, layout)) throw VaultError.SecretsBreakTheSetupRule()
        val publicKey = (if (ordinaryKey.size == 32) Curve.publicKey(ordinaryKey) else null)
            ?: throw VaultError.SecretsBreakTheSetupRule()
        this.scalars = scalars.toList()
        this.openings = scalars.map { SignatureEncoding.encode(FixedPoint.r, it) }
        this.commitments = openings.map { Hash.hash160(it) }
        this.ordinarySecretKey = ordinaryKey.copyOf()
        this.ordinaryPublicKey = publicKey
        this.script = LockScript.build(layout, commitments, publicKey)
    }

    /**
     * Makes the vault of these 32 bytes of entropy.
     *
     * Use fresh entropy for every vault. Two vaults must never share entropy.
     */
    constructor(entropy: ByteArray, level: VaultLevel, network: VaultNetwork) : this(derive(entropy, level, network), level, network)

    private constructor(secrets: Derivation.Secrets, level: VaultLevel, network: VaultNetwork) :
        this(secrets.scalars, secrets.ordinaryKey, level.layout, level, network)

    /** The witness script: 1,985 bytes. Public once the vault is spent. */
    val witnessScript: ByteArray get() = script.copyOf()

    /** The scriptPubKey of the vault's output: OP_0 and the SHA-256 of the witness script. */
    val scriptPubKey: ByteArray get() = LockScript.scriptPubKey(script)

    /** The address to fund, once. It looks like any other `bc1q` address, only longer. */
    val address: String = Address.segwit(network.addressPrefix, 0, Hash.sha256(script))

    /** Shows no secret. */
    override fun toString(): String = "Vault(level ${level.bits}, ${network.id}, $address)"

    /**
     * Finds, assembles and checks the vault's spend.
     *
     * The search tries transactions that differ only in a nonce (the
     * locktime, then the input's sequence number) until one is found in
     * which nine of the vault's secrets fit. It runs on every core and takes
     * about `level.expectedTries` tries on average; the number varies a lot
     * from one search to the next.
     *
     * The spend is checked against a model of the script before it is
     * returned. Broadcast it once, and never build another one with a
     * different destination or fee for the same vault: a second spend shows
     * nine more openings. Asking again with the same funding, destination
     * and fee is safe: it gives the same transaction, byte for byte, and the
     * same one the iPhone engine gives.
     *
     * The call blocks until the search is over, so never make it on the main
     * thread. To stop the search, interrupt the calling thread: the call then
     * throws InterruptedException once every search thread has ended. From a
     * coroutine, `runInterruptible(Dispatchers.Default) { vault.spend(...) }`
     * does exactly that when the coroutine is cancelled.
     *
     * @param funding the coin in the vault.
     * @param destination where the whole amount, less the fee, is paid.
     * @param fee the fee in satoshis. A spend is about 1,060 virtual bytes.
     * @param progress called about ten times a second from a search thread
     *   while the search runs, and once more, from the calling thread, when
     *   it ends with a spend. Keep it short.
     */
    @Throws(InterruptedException::class)
    fun spend(
        funding: VaultFunding,
        destination: VaultDestination,
        fee: ULong,
        options: VaultSpendOptions = VaultSpendOptions(),
        progress: ((VaultSearchProgress) -> Unit)? = null,
    ): VaultSpend {
        val plan = SpendPlan(this, funding, destination, fee, options)
        if (Thread.interrupted()) throw InterruptedException("the search was cancelled before it started")
        return Search(plan, options.threads, resumeFrom = options.resumeFrom, progress = progress).run()
    }

    /**
     * Says, without searching, whether `spend` would take this request: it
     * throws what `spend` refuses a request with before its search starts (a
     * fee as large as the amount, a payment too small to relay, a fee below
     * the lowest rate, a destination it cannot pay), and otherwise does
     * nothing.
     *
     * For the app that stores a request before its first search, as the
     * rules ask: a request the engine refuses was never searched, so no
     * spend exists for it, and it must not be stored as the vault's one
     * request. Ask here first.
     */
    fun requireSpendable(
        funding: VaultFunding,
        destination: VaultDestination,
        fee: ULong,
        options: VaultSpendOptions = VaultSpendOptions(),
    ) {
        SpendPlan(this, funding, destination, fee, options)
    }

    /**
     * Checks a raw spend of this vault the way `spend` checks its own result
     * before returning it: the script is run on the witness with real
     * signature verification, the relay limits are applied, and the
     * transaction must spend exactly this coin, pay exactly this destination
     * the amount less the fee, and leave a forger the fewest arrangements.
     * Throws `VaultError.CheckFailed` with the reason when it does not pass.
     */
    fun check(
        rawTransaction: ByteArray,
        funding: VaultFunding,
        destination: VaultDestination,
        fee: ULong,
        options: VaultSpendOptions = VaultSpendOptions(),
    ) {
        val plan = SpendPlan(this, funding, destination, fee, options)
        SpendCheck.check(rawTransaction, plan)
    }

    /**
     * The size of a spend to this destination in virtual bytes, to turn a
     * fee rate into a fee: about 1,060 for a `bc1q` address. The spend found
     * is this size or one virtual byte smaller.
     */
    fun spendVirtualSize(destination: VaultDestination): Int {
        val script = when (destination) {
            is VaultDestination.Address -> Address.scriptPubKey(destination.address, network)
            is VaultDestination.ScriptPubKey -> destination.script
        }
        if (OutputKind.of(script) == null) throw VaultError.DestinationNotStandard()
        val funding = VaultFunding.of("00".repeat(32), 0u, 2_100_000_000_000_000uL)
        val plan = SpendPlan(this, funding, VaultDestination.ScriptPubKey(script), 1_000_000uL, VaultSpendOptions(minimumFeeRate = 0.0))
        return plan.largestVirtualSize
    }

    /**
     * This vault as a lock file of Espresso's PQSB tools: the way out. Their
     * `python3 -m qsb2 p2wsh spend FILE ...` can spend the vault on a
     * computer if this engine's own search ever cannot.
     *
     * The file holds every secret of the vault in plain text. Whoever has
     * it can spend the vault. Show or write it only when the owner asks for
     * it, and never log it.
     */
    fun exportLockFile(): ByteArray = LockFile.export(this)

    companion object {
        private fun derive(entropy: ByteArray, level: VaultLevel, network: VaultNetwork): Derivation.Secrets {
            if (entropy.size != 32) throw VaultError.EntropyMustBe32Bytes()
            return Derivation.derive(entropy, level.layout, level, network)
        }

        /**
         * True when the search runs on the processor's SHA-256 instructions:
         * the native kernel is packed with the app and the processor has
         * them. False means the kernel written in Kotlin, which is correct
         * everywhere and several times slower. The system property
         * `vaultkit.kernel`, set to `kotlin`, keeps the search on the Kotlin
         * kernel, to compare the two on a device.
         */
        val usesHardwareSha256: Boolean get() = Kernels.best === NativeKernel

        /**
         * How fast this device searches, in tries per second: the real search
         * runs on every core for about `seconds`, on a throwaway vault, and its
         * tries are counted. `level.expectedTries` divided by the answer is the
         * average time a search of that level takes here while the device stays
         * cool. Blocks for that long; not for the main thread.
         */
        fun measureSearchSpeed(seconds: Double = 2.0, threads: Int? = null): Double {
            val vault = Vault(ByteArray(32) { 0x5a }, VaultLevel.LEVEL_80, VaultNetwork.REGTEST)
            val funding = VaultFunding.of("5a".repeat(32), 0u, 100_000uL)
            val destination = VaultDestination.ScriptPubKey(bytesOf(0x00, 0x14, ByteArray(20) { 0x5a }))
            val plan = SpendPlan(vault, funding, destination, 2_000uL, VaultSpendOptions())
            val search = Search(plan, threads, measuring = true, progress = null)
            val runner = Thread({
                try {
                    search.run()
                } catch (e: InterruptedException) {
                    // How a measurement ends.
                } catch (e: VaultError) {
                    // Every nonce tried: not in a few seconds.
                }
            }, "VaultKit measurement")
            runner.isDaemon = true
            runner.start()
            var interrupted = false
            try {
                Thread.sleep((maxOf(0.1, seconds) * 1000).toLong())
            } catch (e: InterruptedException) {
                interrupted = true
            }
            search.cancel()
            while (true) {
                try {
                    runner.join()
                    break
                } catch (e: InterruptedException) {
                    interrupted = true
                }
            }
            if (interrupted) Thread.currentThread().interrupt()
            val elapsed = search.secondsRun
            return if (elapsed > 0) search.triesMade.toDouble() / elapsed else 0.0
        }
    }
}
