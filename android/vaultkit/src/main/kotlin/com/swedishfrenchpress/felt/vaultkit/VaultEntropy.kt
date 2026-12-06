package com.swedishfrenchpress.felt.vaultkit

/**
 * The app's part of the derivation: the 32 bytes a wallet's vault is made
 * from. Version 1; never change it, or the words stop bringing old vaults
 * back, and stop giving the same vault on Android and on iPhone.
 *
 *     entropy = HKDF-SHA256(key  = the 12 words, lowercased and single-spaced, as UTF-8,
 *                           salt = "felt quantum vault v1",
 *                           info = "<network>/<index>",          32 bytes)
 *
 * with network `bitcoin`, `signet` or `regtest`, and index the vault's
 * number, counted from 0, in decimal. It is the same as
 * `VaultManager.entropy(mnemonic:network:index:)` of the iPhone app.
 */
object VaultEntropy {
    private const val SALT = "felt quantum vault v1"

    /**
     * The entropy of the wallet's vault number `index` on `network`.
     *
     * The phrase is normalized first, as the iPhone app normalizes it before
     * it stores it, so the same words give the same bytes however they were
     * typed. The result is a secret: it is the vault.
     */
    fun fromWords(mnemonic: String, network: VaultNetwork, index: Int): ByteArray {
        require(index >= 0) { "vaults are numbered from 0" }
        val words = normalize(mnemonic).toByteArray(Charsets.UTF_8)
        val key = Hash.hkdfExtract(salt = SALT.toByteArray(Charsets.UTF_8), inputKeyMaterial = words)
        return Hash.hkdfExpand(key, "${network.id}/$index".toByteArray(Charsets.UTF_8), 32)
    }

    /**
     * Lowercased, single-spaced words: what the iPhone app's
     * `SeedPhrase.normalize` gives. The words of a seed phrase are plain
     * ASCII letters, for which the two platforms lowercase alike.
     */
    fun normalize(phrase: String): String {
        val words = ArrayList<String>()
        val word = StringBuilder()
        for (character in phrase.lowercase()) {
            if (character.isWhitespace()) {
                if (word.isNotEmpty()) words.add(word.toString())
                word.setLength(0)
            } else {
                word.append(character)
            }
        }
        if (word.isNotEmpty()) words.add(word.toString())
        return words.joinToString(" ")
    }
}
