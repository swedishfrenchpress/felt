package com.swedishfrenchpress.felt.Core.Trezor

import java.security.MessageDigest
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork

/**
 * Deterministic SLIP-0011 (`CipherKeyValue`) parameters for a Trezor-backed
 * quantum vault.
 *
 * These values are part of the recovery specification and must stay identical
 * across Android and the macOS CLI (`dev/trezor/felt-trezor-vault.py`) so the
 * same Trezor seed always reproduces the same vault address.
 *
 * Because the BIP-32 path is hardened (`m/10016'/<coin>'/<index>'`), derivation
 * from the Trezor's master seed uses only symmetric/hash primitives
 * (HMAC-SHA512 + AES-256-CBC + HKDF-SHA256) with no elliptic-curve public key
 * exposed. Both `askOnEncrypt` and `askOnDecrypt` are true, which Trezor binds
 * into the HMAC input (`E1D1`) so a host cannot silently skip device
 * confirmation.
 */
object TrezorVaultSpec {
    private const val HARDENED: UInt = 0x80000000u

    /** Hardened purpose index dedicated to felt's Trezor quantum vaults. */
    const val PURPOSE: UInt = 10016u

    /** Domain prefix hashed into the 32-byte input value sent to CipherKeyValue. */
    const val VALUE_DOMAIN: String = "felt quantum vault trezor v1"

    /** SLIP-0044 coin type: 0' on Bitcoin mainnet, 1' on Signet and Regtest. */
    fun coinType(network: BitcoinNetwork): UInt = when (network) {
        BitcoinNetwork.Bitcoin -> 0u
        BitcoinNetwork.Signet, BitcoinNetwork.Regtest -> 1u
    }

    /** Hardened BIP-32 path `m/10016'/<coin>'/<index>'` encoded as uint32 words. */
    fun path(network: BitcoinNetwork, index: Int): List<UInt> {
        require(index >= 0) { "Vault index must be non-negative." }
        return listOf(
            HARDENED or PURPOSE,
            HARDENED or coinType(network),
            HARDENED or index.toUInt(),
        )
    }

    /**
     * Human-readable prompt label shown on the Trezor screen and bound into the
     * derived SLIP-0011 key.
     */
    fun displayKey(network: BitcoinNetwork, index: Int): String {
        require(index >= 0) { "Vault index must be non-negative." }
        return when (network) {
            BitcoinNetwork.Bitcoin -> "felt Quantum Vault #$index"
            BitcoinNetwork.Signet -> "felt Quantum Vault #$index (signet)"
            BitcoinNetwork.Regtest -> "felt Quantum Vault #$index (regtest)"
        }
    }

    /**
     * Fixed 32-byte (two AES blocks) domain value encrypted deterministically
     * by the Trezor to produce the vault's 32-byte entropy.
     */
    fun inputValue(network: BitcoinNetwork, index: Int): ByteArray {
        require(index >= 0) { "Vault index must be non-negative." }
        val preimage = "$VALUE_DOMAIN/${network.id}/$index".toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("SHA-256").digest(preimage)
    }
}
