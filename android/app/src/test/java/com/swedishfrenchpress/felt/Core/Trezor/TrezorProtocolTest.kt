package com.swedishfrenchpress.felt.Core.Trezor

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork
import com.swedishfrenchpress.felt.vaultkit.Vault
import com.swedishfrenchpress.felt.vaultkit.VaultLevel
import com.swedishfrenchpress.felt.vaultkit.VaultNetwork

class TrezorProtocolTest {

    @Test
    fun crossPlatformAddressMatchesMacSwiftCli() {
        val mockEntropy = MessageDigest.getInstance("SHA-256")
            .digest("felt-trezor-self-test-entropy".toByteArray(Charsets.UTF_8))
        val vault = Vault(mockEntropy, VaultLevel.LEVEL_64, VaultNetwork.REGTEST)
        assertEquals(
            "bcrt1qur233xwxt9mkyu89s9dl47tcwqqgwe6ezdyhxm7d4yrg8ja0m3csr5lrz6",
            vault.address,
        )
    }

    @Test
    fun vaultSpecMatchesSharedVectors() {
        assertEquals(
            listOf(0x80002720u, 0x80000000u, 0x80000000u),
            TrezorVaultSpec.path(BitcoinNetwork.Bitcoin, 0),
        )
        assertEquals(
            listOf(0x80002720u, 0x80000001u, 0x80000003u),
            TrezorVaultSpec.path(BitcoinNetwork.Regtest, 3),
        )
        assertEquals("felt Quantum Vault #0", TrezorVaultSpec.displayKey(BitcoinNetwork.Bitcoin, 0))
        assertEquals("felt Quantum Vault #2 (signet)", TrezorVaultSpec.displayKey(BitcoinNetwork.Signet, 2))
        assertEquals("felt Quantum Vault #0 (regtest)", TrezorVaultSpec.displayKey(BitcoinNetwork.Regtest, 0))

        val expectedValue = MessageDigest.getInstance("SHA-256")
            .digest("felt quantum vault trezor v1/regtest/0".toByteArray(Charsets.UTF_8))
        assertArrayEquals(expectedValue, TrezorVaultSpec.inputValue(BitcoinNetwork.Regtest, 0))
        assertEquals(32, expectedValue.size)
    }

    @Test
    fun codecV1FramesSingleAndMultiPacketMessages() {
        val small = byteArrayOf(1, 2, 3, 4, 5)
        val smallPackets = TrezorCodecV1.encodePackets(TrezorProtobuf.MSG_INITIALIZE, small)
        assertEquals(1, smallPackets.size)
        assertEquals(64, smallPackets[0].size)
        val smallIter = smallPackets.iterator()
        val decodedSmall = TrezorCodecV1.readMessage { smallIter.next() }
        assertEquals(TrezorProtobuf.MSG_INITIALIZE, decodedSmall.type)
        assertArrayEquals(small, decodedSmall.payload)

        // 130 bytes spans 3 packets: 55 + 63 + 12
        val large = ByteArray(130) { (it * 7 + 13).toByte() }
        val largePackets = TrezorCodecV1.encodePackets(TrezorProtobuf.MSG_CIPHER_KEY_VALUE, large)
        assertEquals(3, largePackets.size)
        assertTrue(largePackets.all { it.size == 64 })
        val largeIter = largePackets.iterator()
        val decodedLarge = TrezorCodecV1.readMessage { largeIter.next() }
        assertEquals(TrezorProtobuf.MSG_CIPHER_KEY_VALUE, decodedLarge.type)
        assertArrayEquals(large, decodedLarge.payload)
    }

    @Test
    fun protobufEncodesHardenedCipherKeyValueAsUnsignedVarints() {
        val value = ByteArray(32) { 0xAB.toByte() }
        val encoded = TrezorProtobuf.encodeCipherKeyValue(
            addressN = listOf(0x80002720u),
            key = "felt Quantum Vault #0",
            value = value,
            encrypt = true,
            askOnEncrypt = true,
            askOnDecrypt = true,
        )
        // Field 1 (tag 0x08), varint(0x80002720) = [0xA0, 0xCE, 0x80, 0x80, 0x08] (5 bytes, NOT 10-byte sign-extended)
        assertEquals(0x08.toByte(), encoded[0])
        assertEquals(0xA0.toByte(), encoded[1])
        assertEquals(0xCE.toByte(), encoded[2])
        assertEquals(0x80.toByte(), encoded[3])
        assertEquals(0x80.toByte(), encoded[4])
        assertEquals(0x08.toByte(), encoded[5])
    }

    @Test
    fun protobufDecodesSafe3AndModelTFeatures() {
        val safe3 = TrezorProtobuf.decodeFeatures(
            buildFeaturesPayload(internalModel = "T2B1", label = "My Vault", initialized = true, pinProtection = true),
        )
        assertEquals("Trezor Safe 3", safe3.displayName)
        assertTrue(safe3.initialized)
        assertTrue(safe3.pinProtection)
        assertTrue(safe3.supportsOnDevicePassphrase)

        val modelT = TrezorProtobuf.decodeFeatures(
            buildFeaturesPayload(internalModel = "T2T1", label = null, initialized = true, pinProtection = false),
        )
        assertEquals("Trezor Model T", modelT.displayName)
        assertTrue(modelT.supportsOnDevicePassphrase)

        val modelOne = TrezorProtobuf.decodeFeatures(
            buildFeaturesPayload(internalModel = "T1B1", label = "Legacy", initialized = true, pinProtection = true),
        )
        assertEquals("Trezor Model One", modelOne.displayName)
        assertFalse(modelOne.supportsOnDevicePassphrase)
    }

    @Test
    fun clientCompletesFullPinPassphraseButtonConfirmHandshake() = runBlocking {
        val expectedEntropy = ByteArray(32) { (0x40 + it).toByte() }
        val fake = FakeTrezorChannel(
            responses = ArrayDeque(
                listOf(
                    TrezorWireMessage(
                        TrezorProtobuf.MSG_FEATURES,
                        buildFeaturesPayload(
                            internalModel = "T2B1",
                            initialized = true,
                            pinProtection = true,
                            unlocked = false,
                        ),
                    ),
                    TrezorWireMessage(
                        TrezorProtobuf.MSG_BUTTON_REQUEST,
                        buildButtonRequestPayload(TrezorProtobuf.BUTTON_PIN_ENTRY, "pin_entry"),
                    ),
                    TrezorWireMessage(TrezorProtobuf.MSG_PASSPHRASE_REQUEST, ByteArray(0)),
                    TrezorWireMessage(
                        TrezorProtobuf.MSG_BUTTON_REQUEST,
                        buildButtonRequestPayload(TrezorProtobuf.BUTTON_PROTECT_CALL, "cipher_key_value"),
                    ),
                    TrezorWireMessage(
                        TrezorProtobuf.MSG_CIPHERED_KEY_VALUE,
                        buildCipheredKeyValuePayload(expectedEntropy),
                    ),
                    // The answer to EndSession.
                    TrezorWireMessage(TrezorProtobuf.MSG_SUCCESS, ByteArray(0)),
                ),
            ),
        )
        val client = TrezorVaultClient(connector = object : TrezorUsbConnector {
            override suspend fun connect(onStep: (TrezorPromptStep) -> Unit) = fake
        })
        val steps = mutableListOf<TrezorPromptStep>()
        val result = client.deriveVaultEntropy(BitcoinNetwork.Bitcoin, 0) { steps += it }

        assertEquals("Trezor Safe 3", result.deviceName)
        assertArrayEquals(expectedEntropy, result.entropy)
        // Nothing is left for the next conversation to trip over.
        assertEquals(0, fake.unreadPackets)
        assertTrue(steps.any { it is TrezorPromptStep.UnlockDevice })
        assertTrue(steps.any { it is TrezorPromptStep.EnterPassphrase })
        assertTrue(steps.any { it is TrezorPromptStep.ConfirmOnDevice && it.promptLabel == "felt Quantum Vault #0" })

        assertEquals(
            listOf(
                TrezorProtobuf.MSG_INITIALIZE,
                TrezorProtobuf.MSG_CIPHER_KEY_VALUE,
                TrezorProtobuf.MSG_BUTTON_ACK,
                TrezorProtobuf.MSG_PASSPHRASE_ACK,
                TrezorProtobuf.MSG_BUTTON_ACK,
                TrezorProtobuf.MSG_END_SESSION,
            ),
            fake.sentTypes,
        )
        result.wipe()
        assertTrue(result.entropy.all { it == 0.toByte() })
    }

    /**
     * A Trezor that stays plugged in between setting a vault up and opening
     * it still holds whatever answer was not read the first time. Found on a
     * Safe 3 on 8 December 2026: the second conversation read that answer as
     * the reply to its own first message, and failed.
     */
    @Test
    fun clientPassesOverAnswersLeftFromAnEarlierConversation() = runBlocking {
        val expectedEntropy = ByteArray(32) { (0x11 + it).toByte() }
        val success = TrezorWireMessage(TrezorProtobuf.MSG_SUCCESS, ByteArray(0))
        val cancelled = TrezorWireMessage(
            TrezorProtobuf.MSG_FAILURE,
            buildFailurePayload(TrezorProtobuf.FAILURE_ACTION_CANCELLED, "Cancelled"),
        )
        fun script() = ArrayDeque(
            listOf(
                TrezorWireMessage(
                    TrezorProtobuf.MSG_FEATURES,
                    buildFeaturesPayload(internalModel = "T2B1", initialized = true),
                ),
                TrezorWireMessage(
                    TrezorProtobuf.MSG_CIPHERED_KEY_VALUE,
                    buildCipheredKeyValuePayload(expectedEntropy),
                ),
                success,
            ),
        )

        // Waiting before the conversation starts, and coming out just after it has.
        val channels = listOf(
            FakeTrezorChannel(script(), leftover = listOf(cancelled, success)),
            FakeTrezorChannel(script(), lateLeftover = listOf(cancelled, success)),
        )
        for (channel in channels) {
            val client = TrezorVaultClient(connector = object : TrezorUsbConnector {
                override suspend fun connect(onStep: (TrezorPromptStep) -> Unit) = channel
            })
            val result = client.deriveVaultEntropy(BitcoinNetwork.Regtest, 0) {}
            assertArrayEquals(expectedEntropy, result.entropy)
            assertEquals(0, channel.unreadPackets)
        }
    }

    @Test
    fun clientSaysSoWhenTheTrezorDoesNotAnswer() = runBlocking {
        val silent = FakeTrezorChannel(ArrayDeque())
        val client = TrezorVaultClient(connector = object : TrezorUsbConnector {
            override suspend fun connect(onStep: (TrezorPromptStep) -> Unit) = silent
        })
        try {
            client.deriveVaultEntropy(BitcoinNetwork.Regtest, 0) {}
            fail("Expected TrezorError.Transport")
        } catch (error: TrezorError.Transport) {
            assertEquals("Your Trezor did not answer.", error.message)
        }
    }

    @Test
    fun clientMapsUserCancelAndBootloaderErrorsCleanly() = runBlocking {
        // User cancels confirmation on Trezor
        val cancelChannel = FakeTrezorChannel(
            ArrayDeque(
                listOf(
                    TrezorWireMessage(
                        TrezorProtobuf.MSG_FEATURES,
                        buildFeaturesPayload(internalModel = "T2T1", initialized = true),
                    ),
                    TrezorWireMessage(
                        TrezorProtobuf.MSG_FAILURE,
                        buildFailurePayload(TrezorProtobuf.FAILURE_ACTION_CANCELLED, "Cancelled"),
                    ),
                ),
            ),
        )
        val cancelClient = TrezorVaultClient(connector = object : TrezorUsbConnector {
            override suspend fun connect(onStep: (TrezorPromptStep) -> Unit) = cancelChannel
        })
        try {
            cancelClient.deriveVaultEntropy(BitcoinNetwork.Regtest, 0) {}
            fail("Expected TrezorError.Cancelled")
        } catch (_: TrezorError.Cancelled) {
            // expected
        }

        // Device in bootloader mode
        val bootChannel = FakeTrezorChannel(
            ArrayDeque(
                listOf(
                    TrezorWireMessage(
                        TrezorProtobuf.MSG_FEATURES,
                        buildFeaturesPayload(internalModel = "T2B1", bootloaderMode = true, initialized = false),
                    ),
                ),
            ),
        )
        val bootClient = TrezorVaultClient(connector = object : TrezorUsbConnector {
            override suspend fun connect(onStep: (TrezorPromptStep) -> Unit) = bootChannel
        })
        try {
            bootClient.deriveVaultEntropy(BitcoinNetwork.Regtest, 0) {}
            fail("Expected TrezorError.BootloaderMode")
        } catch (_: TrezorError.BootloaderMode) {
            // expected
        }
    }

    /**
     * A Trezor that answers the way one does: each whole message written to
     * it puts the next scripted answer where it can be read, and no sooner.
     *
     * @param leftover answers nobody read from an earlier conversation, there
     *   before anything is written.
     * @param lateLeftover such answers that only come out ahead of the first
     *   scripted one, after the client has stopped looking for leftovers.
     */
    private class FakeTrezorChannel(
        private val responses: ArrayDeque<TrezorWireMessage>,
        leftover: List<TrezorWireMessage> = emptyList(),
        lateLeftover: List<TrezorWireMessage> = emptyList(),
    ) : TrezorPacketChannel {
        val sentTypes = mutableListOf<Int>()
        private val outboundBuffer = mutableListOf<ByteArray>()
        private val readable = ArrayDeque<ByteArray>()
        private val late = ArrayDeque(lateLeftover)

        init {
            leftover.forEach(::makeReadable)
        }

        /** Packets the client has not read. */
        val unreadPackets: Int get() = readable.size

        override fun writePacket(packet: ByteArray) {
            outboundBuffer += packet.copyOf()
            val first = outboundBuffer[0]
            val length = ((first[5].toInt() and 0xFF) shl 24) or
                ((first[6].toInt() and 0xFF) shl 16) or
                ((first[7].toInt() and 0xFF) shl 8) or
                (first[8].toInt() and 0xFF)
            val totalPackets = if (length <= 55) 1 else 1 + ((length - 55 + 62) / 63)
            if (outboundBuffer.size < totalPackets) return
            sentTypes += ((first[3].toInt() and 0xFF) shl 8) or (first[4].toInt() and 0xFF)
            outboundBuffer.clear()
            while (late.isNotEmpty()) makeReadable(late.removeFirst())
            responses.removeFirstOrNull()?.let(::makeReadable)
        }

        override fun readPacket(): ByteArray =
            readable.removeFirstOrNull() ?: error("The client waits for an answer the script does not have.")

        override fun readPacketOrNull(timeoutMillis: Int): ByteArray? = readable.removeFirstOrNull()

        override fun close() = Unit

        private fun makeReadable(message: TrezorWireMessage) {
            readable += TrezorCodecV1.encodePackets(message.type, message.payload)
        }
    }

    private fun buildFeaturesPayload(
        internalModel: String,
        label: String? = null,
        bootloaderMode: Boolean = false,
        initialized: Boolean = true,
        pinProtection: Boolean = false,
        unlocked: Boolean = true,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarintField(out, 2, 2) // major_version
        writeVarintField(out, 3, 8) // minor_version
        writeVarintField(out, 4, 0) // patch_version
        writeVarintField(out, 5, if (bootloaderMode) 1 else 0)
        writeVarintField(out, 7, if (pinProtection) 1 else 0)
        if (label != null) writeStringField(out, 10, label)
        writeVarintField(out, 12, if (initialized) 1 else 0)
        writeVarintField(out, 16, if (unlocked) 1 else 0)
        writeStringField(out, 44, internalModel)
        return out.toByteArray()
    }

    private fun buildButtonRequestPayload(code: Int, name: String): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarintField(out, 1, code.toLong())
        writeStringField(out, 4, name)
        return out.toByteArray()
    }

    private fun buildFailurePayload(code: Int, message: String): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarintField(out, 1, code.toLong())
        writeStringField(out, 2, message)
        return out.toByteArray()
    }

    private fun buildCipheredKeyValuePayload(value: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        writeBytesField(out, 1, value)
        return out.toByteArray()
    }

    private fun writeVarintField(out: ByteArrayOutputStream, field: Int, value: Long) {
        writeVarint(out, (field shl 3).toLong())
        writeVarint(out, value)
    }

    private fun writeStringField(out: ByteArrayOutputStream, field: Int, value: String) {
        writeBytesField(out, field, value.toByteArray(Charsets.UTF_8))
    }

    private fun writeBytesField(out: ByteArrayOutputStream, field: Int, bytes: ByteArray) {
        writeVarint(out, ((field shl 3) or 2).toLong())
        writeVarint(out, bytes.size.toLong())
        out.write(bytes)
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                out.write(v.toInt())
                return
            }
            out.write(((v and 0x7FL) or 0x80L).toInt())
            v = v ushr 7
        }
    }
}
