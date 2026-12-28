package io.github.damnms.buerstli.drivers.sonicare

import java.util.UUID

/** One message of the Condor protocol, put together from the packets of the byte stream. */
internal class CondorMessage(val type: Int, val payload: ByteArray) {
    fun encode(): ByteArray = byteArrayOf(
        0xFE.toByte(), 0xFF.toByte(), type.toByte(), (payload.size shr 8).toByte(), payload.size.toByte(),
    ) + payload
}

/** What the brush said to a request: a status (0 is fine) and, for most requests, JSON. */
internal class CondorAnswer(val status: Int?, val json: Any?) {
    /** The port's properties; null if the brush refused or sent something else. */
    val properties: Map<*, *>? get() = (json as? Map<*, *>)?.takeIf { status == 0 && it.isNotEmpty() }
}

/**
 * Philips' newer protocol, called "Condor": a byte stream over a few characteristics, messages in
 * it, and JSON properties grouped in ports. Sources: the official app 10.21.1, and
 * philips_sonicare_ble (MIT), verified by its authors on an HX742X. See docs/SONICARE.md.
 */
internal object CondorCodec {
    private fun condor(n: Int) = UUID.fromString(String.format("e50b%04x-af04-4564-92ad-fef019489de6", n))

    val TO_BRUSH: UUID = condor(1)
    val TO_BRUSH_ACK: UUID = condor(2)
    val FROM_BRUSH: UUID = condor(3)
    val FROM_BRUSH_ACK: UUID = condor(4)
    val SERVER_CONFIG: UUID = condor(6)
    val CLIENT_CONFIG: UUID = condor(7)

    // --- byte stream ---

    /** The versions of the byte stream the official app knows; the brush picks one. */
    val VERSIONS = byteArrayOf(3, 4)
    const val VERSION = 4
    val ASK_CONFIG = byteArrayOf(-1, -1, -1, -1)

    /** Opens channel 0: the start bit, sequence number 0. */
    val OPEN = byteArrayOf(0x40)
    const val SEQUENCES = 64

    /** What fits into Bluetooth's smallest packets, which Android uses unless asked for more. */
    const val PACKET_SIZE = 20

    /** A message cut into packets: a sequence number, then a piece. */
    fun packets(message: ByteArray, firstSequence: Int, size: Int): List<ByteArray> {
        val piece = size - 1
        return (message.indices step piece).mapIndexed { i, from ->
            byteArrayOf(((firstSequence + i) % SEQUENCES).toByte()) +
                message.copyOfRange(from, minOf(from + piece, message.size))
        }
    }

    /** Channel and sequence number of the packet, without the start bit. */
    fun acknowledge(packet: ByteArray) = byteArrayOf((packet[0].toInt() and 0xBF).toByte())

    /** Bit 7: channel 1, binary data Bürstli never asks for. */
    fun isMessagePacket(packet: ByteArray) = packet[0].toInt() and 0x80 == 0

    // --- messages ---

    const val INITIALIZED = 2
    const val ANSWER = 7
    const val CHANGE = 8

    fun answer(payload: ByteArray) = CondorAnswer(
        status = payload.firstOrNull()?.toInt()?.and(0xFF),
        json = if (payload.size > 1) Json.parse(text(payload, 1)) else null,
    )

    /** A change the brush reports: "1/Battery", a zero byte, the changed properties. */
    fun change(payload: ByteArray): Map<*, *>? {
        val end = payload.indexOf(0.toByte())
        return if (end < 0) null else Json.parse(text(payload, end + 1)) as? Map<*, *>
    }

    /** UTF-8 from [from] on, without the zero byte at the end. */
    private fun text(v: ByteArray, from: Int) = String(v, from, v.size - from, Charsets.UTF_8).trimEnd('\u0000')
}

/** Collects the pieces of the byte stream until a message is complete. */
internal class CondorAssembler {
    private var buffer = ByteArray(0)

    fun add(piece: ByteArray): List<CondorMessage> {
        buffer += piece
        val complete = mutableListOf<CondorMessage>()
        while (true) {
            // Normally 0; anything else means a piece was lost: go on with the next message.
            val start = buffer.indices.firstOrNull(::isStart) ?: buffer.size
            if (start > 0) buffer = buffer.copyOfRange(start, buffer.size)
            if (buffer.size < HEADER) break
            val end = HEADER + (((buffer[3].toInt() and 0xFF) shl 8) or (buffer[4].toInt() and 0xFF))
            if (buffer.size < end) break
            complete += CondorMessage(buffer[2].toInt() and 0xFF, buffer.copyOfRange(HEADER, end))
            buffer = buffer.copyOfRange(end, buffer.size)
        }
        return complete
    }

    /** FE FF, or an FE whose FF may still come. */
    private fun isStart(i: Int) =
        buffer[i] == 0xFE.toByte() && (i == buffer.lastIndex || buffer[i + 1] == 0xFF.toByte())

    private companion object {
        /** FE FF, the type, two bytes of length. */
        const val HEADER = 5
    }
}

/**
 * The only messages Bürstli ever sends to a Condor brush: hello, what is there, what it says, tell
 * me when it changes, and "got it". The one that changes properties can't be built here.
 */
internal sealed class CondorRequest(type: Int, payload: ByteArray, val what: String) {
    val bytes: ByteArray = CondorMessage(type, payload).encode()

    data object Initialize : CondorRequest(1, ByteArray(0), "hello")

    data object ListPorts : CondorRequest(11, text(PRODUCT), "list of ports")

    class Read(port: String) : CondorRequest(4, text(PRODUCT) + text(port), "read $port")

    /**
     * The brush answers with the port's values and from then on reports changes. The timeout is the
     * one philips_sonicare_ble uses on real brushes, a year in seconds.
     */
    class Subscribe(port: String) : CondorRequest(
        5,
        text(PRODUCT) + text(port) + "{\"timeout\": 31536000}".toByteArray(),
        "subscribe $port",
    )

    /** The answer to a reported change. */
    data object ChangeReceived : CondorRequest(9, byteArrayOf(0, 0), "change received")

    private companion object {
        /** The toothbrush; 0 would be the firmware. */
        const val PRODUCT = "1"

        fun text(s: String) = s.toByteArray() + 0.toByte()
    }
}
