package com.swedishfrenchpress.felt.Core.Trezor

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A single framed Trezor wire message (Codec v1). */
data class TrezorWireMessage(
    val type: Int,
    val payload: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TrezorWireMessage) return false
        return type == other.type && payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int = 31 * type + payload.contentHashCode()
}

/**
 * Trezor Codec v1 64-byte USB packet framing (`docs/common/protocol_v1/protocol.md`).
 *
 * First packet:  `?##` (3B) + BE uint16 type (2B) + BE uint32 length (4B) + up to 55B payload
 * Continuation:  `?` (1B) + up to 63B payload
 * Every packet is zero-padded to exactly 64 bytes.
 */
object TrezorCodecV1 {
    const val PACKET_SIZE = 64
    private const val FIRST_HEADER_SIZE = 9
    private const val FIRST_DATA_SIZE = PACKET_SIZE - FIRST_HEADER_SIZE // 55
    private const val CONT_HEADER_SIZE = 1
    private const val CONT_DATA_SIZE = PACKET_SIZE - CONT_HEADER_SIZE // 63
    private const val MAGIC_Q: Byte = '?'.code.toByte()
    private const val MAGIC_HASH: Byte = '#'.code.toByte()
    private const val MAX_PAYLOAD_BYTES = 64 * 1024

    fun encodePackets(messageType: Int, payload: ByteArray): List<ByteArray> {
        require(messageType in 0..0xFFFF) { "Invalid Trezor message type: $messageType" }
        require(payload.size <= MAX_PAYLOAD_BYTES) { "Payload too large: ${payload.size}" }

        val packets = mutableListOf<ByteArray>()
        val first = ByteArray(PACKET_SIZE)
        first[0] = MAGIC_Q
        first[1] = MAGIC_HASH
        first[2] = MAGIC_HASH
        ByteBuffer.wrap(first, 3, 6).order(ByteOrder.BIG_ENDIAN).apply {
            putShort(messageType.toShort())
            putInt(payload.size)
        }
        val firstChunk = minOf(payload.size, FIRST_DATA_SIZE)
        System.arraycopy(payload, 0, first, FIRST_HEADER_SIZE, firstChunk)
        packets += first

        var offset = firstChunk
        while (offset < payload.size) {
            val cont = ByteArray(PACKET_SIZE)
            cont[0] = MAGIC_Q
            val chunk = minOf(payload.size - offset, CONT_DATA_SIZE)
            System.arraycopy(payload, offset, cont, CONT_HEADER_SIZE, chunk)
            packets += cont
            offset += chunk
        }
        return packets
    }

    fun readMessage(readPacket: () -> ByteArray): TrezorWireMessage {
        val first = readPacket()
        if (first.size != PACKET_SIZE) {
            throw TrezorError.Transport("Unexpected USB packet size (${first.size} bytes).")
        }
        if (first[0] != MAGIC_Q || first[1] != MAGIC_HASH || first[2] != MAGIC_HASH) {
            throw TrezorError.Transport("Invalid Trezor packet header.")
        }
        val header = ByteBuffer.wrap(first, 3, 6).order(ByteOrder.BIG_ENDIAN)
        val type = header.short.toInt() and 0xFFFF
        val length = header.int
        if (length < 0 || length > MAX_PAYLOAD_BYTES) {
            throw TrezorError.Transport("Invalid Trezor message length ($length bytes).")
        }

        val payload = ByteArray(length)
        var offset = minOf(length, FIRST_DATA_SIZE)
        System.arraycopy(first, FIRST_HEADER_SIZE, payload, 0, offset)

        while (offset < length) {
            val cont = readPacket()
            if (cont.size != PACKET_SIZE || cont[0] != MAGIC_Q) {
                throw TrezorError.Transport("Invalid Trezor continuation packet.")
            }
            val chunk = minOf(length - offset, CONT_DATA_SIZE)
            System.arraycopy(cont, CONT_HEADER_SIZE, payload, offset, chunk)
            offset += chunk
        }
        return TrezorWireMessage(type = type, payload = payload)
    }
}
