package com.swedishfrenchpress.felt.Core.Trezor

import java.io.Closeable
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import com.swedishfrenchpress.felt.Core.Bitcoin.BitcoinNetwork

/** Steps shown calmly in the Trezor USB sheet while waiting on the hardware device. */
sealed interface TrezorPromptStep {
    /** Waiting for a Trezor to be plugged into the phone's USB-C port. */
    data object WaitingForDevice : TrezorPromptStep

    /** Waiting for the user to approve Android's USB access dialog. */
    data object WaitingForPermission : TrezorPromptStep

    /** Handshaking with the Trezor over USB. */
    data object Connecting : TrezorPromptStep

    /** The Trezor is waiting for its PIN to be entered on the device. */
    data class UnlockDevice(val deviceName: String) : TrezorPromptStep

    /** The Trezor is waiting for a passphrase on the device. */
    data class EnterPassphrase(val deviceName: String) : TrezorPromptStep

    /** The Trezor is showing the vault prompt and waiting for Confirm. */
    data class ConfirmOnDevice(val deviceName: String, val promptLabel: String) : TrezorPromptStep
}

/** Deterministic 32-byte vault entropy returned by the Trezor for one vault. */
class TrezorDerivedEntropy(
    val entropy: ByteArray,
    val deviceName: String,
) {
    /** Overwrites the entropy bytes in memory once the vault or spend is built. */
    fun wipe() {
        entropy.fill(0)
    }
}

/** Failures surfaced to the user with plain, factual guidance. */
sealed class TrezorError(override val message: String) : Exception(message) {
    data object Cancelled : TrezorError("Cancelled on your Trezor.")
    data object PermissionDenied : TrezorError("USB permission was denied. Plug in your Trezor and allow access to try again.")
    data object BootloaderMode : TrezorError("Your Trezor is in bootloader mode. Unplug it and reconnect it normally.")
    data object NotInitialized : TrezorError("Set up your Trezor before using it with felt.")
    data object PinInvalid : TrezorError("Wrong PIN on your Trezor. Try again.")
    data object WrongDevice : TrezorError("That Trezor does not match this vault. Check the device or passphrase and try again.")
    data class UnsupportedModel(override val message: String) : TrezorError(message)
    data class Transport(override val message: String) : TrezorError(message)
    data class Protocol(override val message: String) : TrezorError(message)
}

/** Low-level 64-byte USB packet channel to one open Trezor device. */
interface TrezorPacketChannel : Closeable {
    fun writePacket(packet: ByteArray)

    /** The next packet, however long the Trezor takes: it may be waiting for a PIN or a button. */
    fun readPacket(): ByteArray

    /** The next packet if one is waiting or comes within [timeoutMillis]; null when none does. */
    fun readPacketOrNull(timeoutMillis: Int): ByteArray?
}

/** Locates a Trezor over USB, requests permission if needed, and opens a channel. */
interface TrezorUsbConnector {
    suspend fun connect(onStep: (TrezorPromptStep) -> Unit): TrezorPacketChannel
}

/**
 * Abstraction injected into [com.swedishfrenchpress.felt.Core.Vault.VaultManager]
 * so production talks to a real USB-C Trezor while unit and UI tests can supply
 * a deterministic fake.
 */
interface TrezorVaultKeyProvider {
    suspend fun deriveVaultEntropy(
        network: BitcoinNetwork,
        index: Int,
        onStep: (TrezorPromptStep) -> Unit,
    ): TrezorDerivedEntropy
}

/**
 * Runs the SLIP-0011 `CipherKeyValue` flow against a connected Trezor over
 * Codec v1 USB framing (`Trezor Safe 3`, `Trezor Model T`, `Trezor Safe 5`).
 */
class TrezorVaultClient(
    private val connector: TrezorUsbConnector,
    private val ioContext: CoroutineContext = Dispatchers.IO,
) : TrezorVaultKeyProvider {

    override suspend fun deriveVaultEntropy(
        network: BitcoinNetwork,
        index: Int,
        onStep: (TrezorPromptStep) -> Unit,
    ): TrezorDerivedEntropy {
        val channel = connector.connect(onStep)
        return withContext(ioContext) {
            try {
                runInterruptible {
                    runSession(channel, network, index, onStep)
                }
            } catch (cancellation: CancellationException) {
                runCatching { sendAndReadReply(channel, TrezorProtobuf.MSG_CANCEL) }
                throw cancellation
            } finally {
                runCatching { sendAndReadReply(channel, TrezorProtobuf.MSG_END_SESSION) }
                runCatching { channel.close() }
            }
        }
    }

    /**
     * Sends a message whose answer does not matter, and reads that answer.
     * A Trezor that stays plugged in keeps an answer nobody read and gives it
     * to the next conversation, which then starts one message out of step.
     */
    private fun sendAndReadReply(channel: TrezorPacketChannel, type: Int) {
        sendMessage(channel, type, TrezorProtobuf.encodeEmpty())
        readMessageWithin(channel, CLOSING_REPLY_TIMEOUT_MS)
    }

    /** The next whole message if its first packet comes within [timeoutMillis]; null when none does. */
    private fun readMessageWithin(channel: TrezorPacketChannel, timeoutMillis: Int): TrezorWireMessage? {
        var first: ByteArray? = channel.readPacketOrNull(timeoutMillis) ?: return null
        return TrezorCodecV1.readMessage {
            first?.also { first = null }
                ?: channel.readPacketOrNull(timeoutMillis)
                ?: throw TrezorError.Transport("Your Trezor stopped answering.")
        }
    }

    /**
     * Starts a conversation and returns what the Trezor says about itself.
     * Packets left over from an earlier conversation are thrown away first,
     * and an answer that is not the one asked for is passed over.
     */
    private fun initialize(channel: TrezorPacketChannel): TrezorProtobuf.Features {
        var leftovers = 0
        while (leftovers < MAX_LEFTOVER_PACKETS && channel.readPacketOrNull(LEFTOVER_TIMEOUT_MS) != null) {
            leftovers++
        }
        sendMessage(channel, TrezorProtobuf.MSG_INITIALIZE, TrezorProtobuf.encodeEmpty())
        var failure: TrezorProtobuf.Failure? = null
        repeat(MAX_LEFTOVER_MESSAGES) {
            val reply = readMessageWithin(channel, CONNECT_TIMEOUT_MS)
                ?: throw failure?.let(::mapFailure) ?: TrezorError.Transport("Your Trezor did not answer.")
            when (reply.type) {
                TrezorProtobuf.MSG_FEATURES -> return TrezorProtobuf.decodeFeatures(reply.payload)
                TrezorProtobuf.MSG_FAILURE -> failure = TrezorProtobuf.decodeFailure(reply.payload)
            }
        }
        throw failure?.let(::mapFailure) ?: TrezorError.Protocol("Unexpected response from Trezor while connecting.")
    }

    private fun runSession(
        channel: TrezorPacketChannel,
        network: BitcoinNetwork,
        index: Int,
        onStep: (TrezorPromptStep) -> Unit,
    ): TrezorDerivedEntropy {
        onStep(TrezorPromptStep.Connecting)
        val features = initialize(channel)
        if (features.bootloaderMode) throw TrezorError.BootloaderMode
        if (!features.initialized) throw TrezorError.NotInitialized

        val deviceName = features.displayName
        val displayKey = TrezorVaultSpec.displayKey(network, index)
        val requestPayload = TrezorProtobuf.encodeCipherKeyValue(
            addressN = TrezorVaultSpec.path(network, index),
            key = displayKey,
            value = TrezorVaultSpec.inputValue(network, index),
            encrypt = true,
            askOnEncrypt = true,
            askOnDecrypt = true,
        )

        if (features.pinProtection && !features.unlocked) {
            onStep(TrezorPromptStep.UnlockDevice(deviceName))
        } else {
            onStep(TrezorPromptStep.ConfirmOnDevice(deviceName, displayKey))
        }
        sendMessage(channel, TrezorProtobuf.MSG_CIPHER_KEY_VALUE, requestPayload)

        while (true) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val message = TrezorCodecV1.readMessage(channel::readPacket)
            when (message.type) {
                TrezorProtobuf.MSG_BUTTON_REQUEST -> {
                    val req = TrezorProtobuf.decodeButtonRequest(message.payload)
                    when {
                        req.code == TrezorProtobuf.BUTTON_PIN_ENTRY || req.name == "pin_entry" ->
                            onStep(TrezorPromptStep.UnlockDevice(deviceName))
                        req.code == TrezorProtobuf.BUTTON_PASSPHRASE_ENTRY ||
                            req.name?.contains("passphrase", ignoreCase = true) == true ->
                            onStep(TrezorPromptStep.EnterPassphrase(deviceName))
                        else ->
                            onStep(TrezorPromptStep.ConfirmOnDevice(deviceName, displayKey))
                    }
                    sendMessage(channel, TrezorProtobuf.MSG_BUTTON_ACK, TrezorProtobuf.encodeEmpty())
                }

                TrezorProtobuf.MSG_PASSPHRASE_REQUEST -> {
                    if (!features.supportsOnDevicePassphrase) {
                        throw TrezorError.UnsupportedModel(
                            "Passphrase entry is supported on Trezor devices with on-device entry, such as Safe 3 and Model T.",
                        )
                    }
                    onStep(TrezorPromptStep.EnterPassphrase(deviceName))
                    sendMessage(
                        channel,
                        TrezorProtobuf.MSG_PASSPHRASE_ACK,
                        TrezorProtobuf.encodePassphraseAck(onDevice = true),
                    )
                }

                TrezorProtobuf.MSG_PIN_MATRIX_REQUEST -> {
                    throw TrezorError.UnsupportedModel(
                        "Use a Trezor that enters its PIN on the device, such as Safe 3 or Model T.",
                    )
                }

                TrezorProtobuf.MSG_FAILURE -> {
                    throw mapFailure(TrezorProtobuf.decodeFailure(message.payload))
                }

                TrezorProtobuf.MSG_CIPHERED_KEY_VALUE -> {
                    val entropy = TrezorProtobuf.decodeCipheredKeyValue(message.payload)
                    if (entropy.size != 32) {
                        throw TrezorError.Protocol("Trezor returned an unexpected key length (${entropy.size} bytes).")
                    }
                    return TrezorDerivedEntropy(entropy = entropy, deviceName = deviceName)
                }

                else -> {
                    throw TrezorError.Protocol("Unexpected message from Trezor (type ${message.type}).")
                }
            }
        }
    }

    private fun sendMessage(channel: TrezorPacketChannel, type: Int, payload: ByteArray) {
        for (packet in TrezorCodecV1.encodePackets(type, payload)) {
            channel.writePacket(packet)
        }
    }

    private fun mapFailure(failure: TrezorProtobuf.Failure): TrezorError = when (failure.code) {
        TrezorProtobuf.FAILURE_ACTION_CANCELLED,
        TrezorProtobuf.FAILURE_PIN_CANCELLED,
        -> TrezorError.Cancelled
        TrezorProtobuf.FAILURE_PIN_INVALID -> TrezorError.PinInvalid
        TrezorProtobuf.FAILURE_NOT_INITIALIZED -> TrezorError.NotInitialized
        else -> TrezorError.Protocol(
            failure.message?.takeIf { it.isNotBlank() } ?: "Your Trezor could not complete the request. Try again.",
        )
    }

    private companion object {
        /** How long an unread packet from an earlier conversation is waited for before starting. */
        const val LEFTOVER_TIMEOUT_MS = 60
        const val MAX_LEFTOVER_PACKETS = 64
        const val MAX_LEFTOVER_MESSAGES = 8

        /** A Trezor says what it is at once, locked or not. */
        const val CONNECT_TIMEOUT_MS = 3_000

        /** The answers to Cancel and EndSession come at once too. */
        const val CLOSING_REPLY_TIMEOUT_MS = 1_000
    }
}
