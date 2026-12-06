package com.swedishfrenchpress.felt.vaultkit

/**
 * The way out: a vault written in the lock-file format of Espresso's PQSB
 * tools, so that their `python3 -m qsb2 p2wsh spend FILE ...` can spend a
 * VaultKit vault if this engine's own search ever cannot.
 *
 * The format is JSON with eight fields, learned from files their tool wrote:
 *
 *     lock      "p2wsh-pins"
 *     network   "main", "signet" or "regtest"
 *     limits    the length of T at each position, for example [56, 59, 59, ...]
 *     pins      how many of the first positions are pinned
 *     scalars   the secret scalars, 64 hex digits each, the pool's top first
 *     key       the ordinary secret key, 64 hex digits
 *     script    the witness script as hex
 *     spent_by  null, or the id of the spend their tool built
 *
 * The text is written out by hand, character for character as the iPhone
 * engine writes it, so the two give the same file for the same vault.
 */
internal object LockFile {
    fun export(vault: Vault): ByteArray {
        val text = StringBuilder()
        text.append("{\n")
        text.append("  \"lock\": \"p2wsh-pins\",\n")
        text.append("  \"network\": \"${vault.network.lockFileName}\",\n")
        text.append("  \"limits\": [${vault.layout.lengths.joinToString(", ")}],\n")
        text.append("  \"pins\": ${vault.layout.pins},\n")
        text.append("  \"scalars\": [\n")
        text.append(vault.scalars.joinToString(",\n") { "    \"${it.toHex64()}\"" })
        text.append("\n  ],\n")
        text.append("  \"key\": \"${vault.ordinarySecretKey.toHex()}\",\n")
        text.append("  \"script\": \"${vault.script.toHex()}\",\n")
        text.append("  \"spent_by\": null\n")
        text.append("}\n")
        return text.toString().toByteArray(Charsets.UTF_8)
    }
}
