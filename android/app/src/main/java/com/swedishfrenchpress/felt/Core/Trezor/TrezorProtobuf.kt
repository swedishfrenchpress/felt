package com.swedishfrenchpress.felt.Core.Trezor

import java.io.ByteArrayOutputStream

/**
 * Minimal Proto2 encoder and decoder for the Trezor wire messages needed by
 * felt's quantum vault (`Initialize`, `Features`, `CipherKeyValue`,
 * `CipheredKeyValue`, `ButtonRequest`/`ButtonAck`, `PassphraseRequest`/`Ack`,
 * `PinMatrixRequest`, `Cancel`, `EndSession`, `Failure`).
 *
 * Message IDs and field tags match `trezor/trezor-firmware` (`common/protob/`).
 */
object TrezorProtobuf {
    // MessageType enum values from common/protob/messages.proto
    const val MSG_INITIALIZE = 0
    const val MSG_SUCCESS = 2
    const val MSG_FAILURE = 3
    const val MSG_FEATURES = 17
    const val MSG_PIN_MATRIX_REQUEST = 18
    const val MSG_PIN_MATRIX_ACK = 19
    const val MSG_CANCEL = 20
    const val MSG_CIPHER_KEY_VALUE = 23
    const val MSG_BUTTON_REQUEST = 26
    const val MSG_BUTTON_ACK = 27
    const val MSG_PASSPHRASE_REQUEST = 41
    const val MSG_PASSPHRASE_ACK = 42
    const val MSG_CIPHERED_KEY_VALUE = 48
    const val MSG_GET_FEATURES = 55
    const val MSG_END_SESSION = 83

    // Failure.FailureType values from common/protob/messages-common.proto
    const val FAILURE_UNEXPECTED_MESSAGE = 1
    const val FAILURE_BUTTON_EXPECTED = 2
    const val FAILURE_DATA_ERROR = 3
    const val FAILURE_ACTION_CANCELLED = 4
    const val FAILURE_PIN_EXPECTED = 5
    const val FAILURE_PIN_CANCELLED = 6
    const val FAILURE_PIN_INVALID = 7
    const val FAILURE_PROCESS_ERROR = 9
    const val FAILURE_NOT_INITIALIZED = 11
    const val FAILURE_BUSY = 15

    // ButtonRequest.ButtonRequestType values from common/protob/messages-common.proto
    const val BUTTON_OTHER = 1
    const val BUTTON_PROTECT_CALL = 7
    const val BUTTON_PASSPHRASE_ENTRY = 19
    const val BUTTON_PIN_ENTRY = 20

    private const val WIRE_VARINT = 0
    private const val WIRE_FIXED64 = 1
    private const val WIRE_LENGTH_DELIMITED = 2
    private const val WIRE_FIXED32 = 5

    data class Features(
        val vendor: String? = null,
        val majorVersion: Int = 0,
        val minorVersion: Int = 0,
        val patchVersion: Int = 0,
        val bootloaderMode: Boolean = false,
        val deviceId: String? = null,
        val pinProtection: Boolean = false,
        val passphraseProtection: Boolean = false,
        val label: String? = null,
        val initialized: Boolean = false,
        val unlocked: Boolean = false,
        val model: String? = null,
        val internalModel: String? = null,
        val passphraseAlwaysOnDevice: Boolean = false,
    ) {
        /** Human-readable device name shown in felt's quiet Trezor sheet. */
        val displayName: String
            get() {
                val modelName = when (internalModel?.uppercase()) {
                    "T2B1", "T3B1" -> "Trezor Safe 3"
                    "T2T1" -> "Trezor Model T"
                    "T3T1", "T3T2" -> "Trezor Safe 5"
                    "T3W1" -> "Trezor Safe 7"
                    "T1B1" -> "Trezor Model One"
                    else -> when (model?.uppercase()) {
                        "T" -> "Trezor Model T"
                        "1" -> "Trezor Model One"
                        "SAFE 3" -> "Trezor Safe 3"
                        "SAFE 5" -> "Trezor Safe 5"
                        "SAFE 7" -> "Trezor Safe 7"
                        else -> null
                    }
                }
                val cleanLabel = label?.trim()?.takeIf { it.isNotEmpty() }
                return modelName ?: cleanLabel ?: "Trezor"
            }

        /** True for Trezor Core models (Model T, Safe 3, Safe 5, Safe 7) that support on-device passphrase entry. */
        val supportsOnDevicePassphrase: Boolean
            get() = internalModel?.uppercase()?.startsWith("T1") != true && model != "1"
    }

    data class Failure(
        val code: Int? = null,
        val message: String? = null,
    )

    data class ButtonRequest(
        val code: Int? = null,
        val pages: Int? = null,
        val name: String? = null,
    )

    fun encodeEmpty(): ByteArray = ByteArray(0)

    fun encodeCipherKeyValue(
        addressN: List<UInt>,
        key: String,
        value: ByteArray,
        encrypt: Boolean = true,
        askOnEncrypt: Boolean = true,
        askOnDecrypt: Boolean = true,
        iv: ByteArray? = null,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        // Proto2 repeated uint32 address_n = 1 (unpacked)
        for (segment in addressN) {
            writeTag(out, 1, WIRE_VARINT)
            writeVarint(out, segment.toLong() and 0xFFFF_FFFFL)
        }
        // required string key = 2
        writeBytesField(out, 2, key.toByteArray(Charsets.UTF_8))
        // required bytes value = 3
        writeBytesField(out, 3, value)
        // optional bool encrypt = 4
        writeBoolField(out, 4, encrypt)
        // optional bool ask_on_encrypt = 5
        writeBoolField(out, 5, askOnEncrypt)
        // optional bool ask_on_decrypt = 6
        writeBoolField(out, 6, askOnDecrypt)
        // optional bytes iv = 7
        if (iv != null) {
            writeBytesField(out, 7, iv)
        }
        return out.toByteArray()
    }

    fun encodePassphraseAck(onDevice: Boolean = true, passphrase: String? = null): ByteArray {
        val out = ByteArrayOutputStream()
        if (onDevice) {
            writeBoolField(out, 3, true)
        } else if (passphrase != null) {
            writeBytesField(out, 1, passphrase.toByteArray(Charsets.UTF_8))
        }
        return out.toByteArray()
    }

    fun decodeFeatures(payload: ByteArray): Features {
        val reader = Reader(payload)
        var vendor: String? = null
        var majorVersion = 0
        var minorVersion = 0
        var patchVersion = 0
        var bootloaderMode = false
        var deviceId: String? = null
        var pinProtection = false
        var passphraseProtection = false
        var label: String? = null
        var initialized = false
        var unlocked = false
        var model: String? = null
        var internalModel: String? = null
        var passphraseAlwaysOnDevice = false

        while (reader.hasRemaining()) {
            val tag = reader.readVarint()
            val fieldNumber = (tag ushr 3).toInt()
            val wireType = (tag and 0x7L).toInt()
            when (fieldNumber) {
                1 -> vendor = reader.readString(wireType)
                2 -> majorVersion = reader.readVarint(wireType).toInt()
                3 -> minorVersion = reader.readVarint(wireType).toInt()
                4 -> patchVersion = reader.readVarint(wireType).toInt()
                5 -> bootloaderMode = reader.readVarint(wireType) != 0L
                6 -> deviceId = reader.readString(wireType)
                7 -> pinProtection = reader.readVarint(wireType) != 0L
                8 -> passphraseProtection = reader.readVarint(wireType) != 0L
                10 -> label = reader.readString(wireType)
                12 -> initialized = reader.readVarint(wireType) != 0L
                16 -> unlocked = reader.readVarint(wireType) != 0L
                21 -> model = reader.readString(wireType)
                36 -> passphraseAlwaysOnDevice = reader.readVarint(wireType) != 0L
                44 -> internalModel = reader.readString(wireType)
                else -> reader.skip(wireType)
            }
        }
        return Features(
            vendor = vendor,
            majorVersion = majorVersion,
            minorVersion = minorVersion,
            patchVersion = patchVersion,
            bootloaderMode = bootloaderMode,
            deviceId = deviceId,
            pinProtection = pinProtection,
            passphraseProtection = passphraseProtection,
            label = label,
            initialized = initialized,
            unlocked = unlocked,
            model = model,
            internalModel = internalModel,
            passphraseAlwaysOnDevice = passphraseAlwaysOnDevice,
        )
    }

    fun decodeFailure(payload: ByteArray): Failure {
        val reader = Reader(payload)
        var code: Int? = null
        var message: String? = null
        while (reader.hasRemaining()) {
            val tag = reader.readVarint()
            val fieldNumber = (tag ushr 3).toInt()
            val wireType = (tag and 0x7L).toInt()
            when (fieldNumber) {
                1 -> code = reader.readVarint(wireType).toInt()
                2 -> message = reader.readString(wireType)
                else -> reader.skip(wireType)
            }
        }
        return Failure(code = code, message = message)
    }

    fun decodeButtonRequest(payload: ByteArray): ButtonRequest {
        val reader = Reader(payload)
        var code: Int? = null
        var pages: Int? = null
        var name: String? = null
        while (reader.hasRemaining()) {
            val tag = reader.readVarint()
            val fieldNumber = (tag ushr 3).toInt()
            val wireType = (tag and 0x7L).toInt()
            when (fieldNumber) {
                1 -> code = reader.readVarint(wireType).toInt()
                2 -> pages = reader.readVarint(wireType).toInt()
                4 -> name = reader.readString(wireType)
                else -> reader.skip(wireType)
            }
        }
        return ButtonRequest(code = code, pages = pages, name = name)
    }

    fun decodeCipheredKeyValue(payload: ByteArray): ByteArray {
        val reader = Reader(payload)
        var value: ByteArray? = null
        while (reader.hasRemaining()) {
            val tag = reader.readVarint()
            val fieldNumber = (tag ushr 3).toInt()
            val wireType = (tag and 0x7L).toInt()
            when (fieldNumber) {
                1 -> value = reader.readBytes(wireType)
                else -> reader.skip(wireType)
            }
        }
        return value ?: throw IllegalArgumentException("CipheredKeyValue missing value field.")
    }

    private fun writeTag(out: ByteArrayOutputStream, fieldNumber: Int, wireType: Int) {
        writeVarint(out, ((fieldNumber shl 3) or wireType).toLong())
    }

    private fun writeBoolField(out: ByteArrayOutputStream, fieldNumber: Int, value: Boolean) {
        writeTag(out, fieldNumber, WIRE_VARINT)
        out.write(if (value) 1 else 0)
    }

    private fun writeBytesField(out: ByteArrayOutputStream, fieldNumber: Int, bytes: ByteArray) {
        writeTag(out, fieldNumber, WIRE_LENGTH_DELIMITED)
        writeVarint(out, bytes.size.toLong())
        out.write(bytes)
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var remaining = value
        while (true) {
            if ((remaining and 0x7FL.inv()) == 0L) {
                out.write(remaining.toInt())
                return
            }
            out.write(((remaining and 0x7FL) or 0x80L).toInt())
            remaining = remaining ushr 7
        }
    }

    private class Reader(private val data: ByteArray) {
        private var offset = 0

        fun hasRemaining(): Boolean = offset < data.size

        fun readVarint(): Long {
            var result = 0L
            var shift = 0
            while (shift < 64) {
                if (offset >= data.size) throw IllegalArgumentException("Truncated protobuf varint.")
                val b = data[offset++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
            throw IllegalArgumentException("Malformed protobuf varint.")
        }

        fun readVarint(wireType: Int): Long {
            require(wireType == WIRE_VARINT) { "Expected varint wire type, got $wireType." }
            return readVarint()
        }

        fun readBytes(wireType: Int): ByteArray {
            require(wireType == WIRE_LENGTH_DELIMITED) { "Expected length-delimited wire type, got $wireType." }
            val length = readVarint().toInt()
            if (length < 0 || offset + length > data.size) {
                throw IllegalArgumentException("Truncated protobuf bytes field.")
            }
            val result = data.copyOfRange(offset, offset + length)
            offset += length
            return result
        }

        fun readString(wireType: Int): String = readBytes(wireType).toString(Charsets.UTF_8)

        fun skip(wireType: Int) {
            when (wireType) {
                WIRE_VARINT -> readVarint()
                WIRE_FIXED64 -> advance(8)
                WIRE_LENGTH_DELIMITED -> {
                    val length = readVarint().toInt()
                    if (length < 0) throw IllegalArgumentException("Negative protobuf length.")
                    advance(length)
                }
                WIRE_FIXED32 -> advance(4)
                else -> throw IllegalArgumentException("Unsupported protobuf wire type $wireType.")
            }
        }

        private fun advance(count: Int) {
            if (offset + count > data.size) throw IllegalArgumentException("Truncated protobuf message.")
            offset += count
        }
    }
}
