package io.github.damnms.buerstli.drivers.sonicare

import io.github.damnms.buerstli.domain.BrushingRecord
import io.github.damnms.buerstli.domain.ModeName
import java.time.Instant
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

/** Something the brush reports by itself: JSON, or raw bytes on the ports that end in ".b". */
internal class CondorChange(val port: String, val body: ByteArray) {
    /** The properties that changed; null for raw bytes. */
    val properties: Map<*, *>? =
        if (port.endsWith(".b")) null else Json.parse(CondorCodec.text(body, 0)) as? Map<*, *>
}

/** A brushing session as the brush stores it. [stamp] is its own clock at the start. */
internal data class CondorSession(
    val number: Int,
    val stamp: Long,
    val seconds: Int,
    val targetSeconds: Int,
    val routineId: Int?,
    val highPressureSeconds: Int? = null,
)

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

    /** A change the brush reports: "1/Battery", a zero byte, the changed properties or raw bytes. */
    fun change(payload: ByteArray): CondorChange? {
        val end = payload.indexOf(0.toByte())
        if (end < 0) return null
        val port = String(payload, 0, end, Charsets.UTF_8).substringAfter('/')
        return CondorChange(port, payload.copyOfRange(end + 1, payload.size))
    }

    // --- pressure ---

    /**
     * As on the classic brushes, sent only when it changes. Shortened to 3 bytes, the packet has
     * lost the zeros at its end: the pressure is fine again. Null for other packets.
     */
    fun pressureHigh(v: ByteArray): Boolean? =
        if (v.size == 3 && SonicareCodec.u16(v) == 1) false else SonicareCodec.pressureHigh(v)

    // --- brushing history ---

    /** What the brush keeps of a session, and the version of each layout that was seen. */
    const val RECORD_SESSION = 0
    const val RECORD_PRESSURE = 5
    val RECORD_VERSIONS = mapOf(RECORD_SESSION to 2L, RECORD_PRESSURE to 1L)

    /** Every piece starts with its number; the record goes on after it. */
    fun record(pieces: List<ByteArray>): ByteArray =
        pieces.drop(1).fold(pieces.first()) { all, piece -> all + piece.drop(1).toByteArray() }

    /** The classic layout (see [SonicareCodec.session]); the mode is taken from the routine id. */
    fun session(v: ByteArray): CondorSession? {
        if (v.size < 13) return null
        return CondorSession(
            number = SonicareCodec.u16(v, 5)!!,
            stamp = SonicareCodec.u32(v, 1)!!,
            seconds = SonicareCodec.u16(v, 7)!!,
            targetSeconds = SonicareCodec.u16(v, 9)!!,
            routineId = v.getOrNull(13)?.let { it.toInt() and 0xFF },
        )
    }

    /**
     * How long the pressure was too high. The record holds the time at three levels, in hundredths
     * of a second. It doesn't name its session, so the three must add up to [seconds].
     */
    fun highPressureSeconds(v: ByteArray, seconds: Int): Int? {
        if (v.size < 8) return null
        val high = SonicareCodec.u16(v, 2)!!
        val sum = high + SonicareCodec.u16(v, 4)!! + SonicareCodec.u16(v, 6)!!
        if (kotlin.math.abs(sum - seconds * 100) > maxOf(200, seconds * 3)) return null
        return (high + 50) / 100
    }

    /**
     * The sessions, newest first, with dates where possible. A brush whose clock was never set
     * counts seconds from 0. Then the distance to [clockNow], its clock at the time [now], tells
     * when a session was. That works as long as the count never started over (e.g. empty battery):
     * going back in time it must keep falling. From the first session that breaks this on, or if
     * the clock was set since, there is no date.
     */
    fun history(
        sessions: Collection<CondorSession>,
        clockNow: Long?,
        now: Long,
        mode: (Int) -> ModeName?,
    ): List<BrushingRecord> {
        var ceiling = clockNow?.takeIf { it < SonicareCodec.CLOCK_SET_AFTER }
        return sessions.sortedByDescending { it.number }.map { s ->
            val below = ceiling
            val start = when {
                s.stamp >= SonicareCodec.CLOCK_SET_AFTER -> {
                    ceiling = null
                    s.stamp.takeIf { it <= now + CLOCK_SLACK_S }
                }
                below != null && clockNow != null && s.stamp + s.seconds <= below + CLOCK_SLACK_S -> {
                    ceiling = s.stamp
                    now - (clockNow - s.stamp)
                }
                else -> {
                    ceiling = null
                    null
                }
            }
            BrushingRecord(
                number = s.number,
                brushedSeconds = s.seconds,
                startedAt = start?.let { Instant.ofEpochSecond(it) },
                modeName = s.routineId?.let(mode),
                targetSeconds = s.targetSeconds.takeIf { it > 0 },
                highPressureSeconds = s.highPressureSeconds,
            )
        }
    }

    private const val CLOCK_SLACK_S = 60L

    /** UTF-8 from [from] on, without the zero byte at the end. */
    fun text(v: ByteArray, from: Int) = String(v, from, v.size - from, Charsets.UTF_8).trimEnd('\u0000')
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
 * me when it changes, and "got it". Of the message that sets properties only what reading needs can
 * be built here: which stored session to send, and the pressure sensor. Nothing sets an option.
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

    class Unsubscribe(port: String) :
        CondorRequest(6, text(PRODUCT) + text(port) + "{}".toByteArray(), "unsubscribe $port")

    /** The stored session the next [SendRecord] is about. */
    class ChooseSession(number: Int) :
        CondorRequest(3, put("SessionStorage", "ID", number), "choose session $number") {
        init { require(number in 1..0xFFFE) { "no such session: $number" } }
    }

    /** What to send of it: [CondorCodec.RECORD_SESSION] or [CondorCodec.RECORD_PRESSURE]. */
    class ChooseRecord(kind: Int) : CondorRequest(3, put("SessionStorage", "Type", kind), "choose record $kind") {
        init { require(kind in CondorCodec.RECORD_VERSIONS) { "no such record: $kind" } }
    }

    data object SendRecord : CondorRequest(3, put("SessionStorage", "Control", 0), "send the record")

    /** The pressure sensor only (bit 0), like the classic driver. */
    data object StreamPressure : CondorRequest(3, put("SensorData", "Sensors", 1), "pressure sensor")

    /** The answer to a reported change. */
    data object ChangeReceived : CondorRequest(9, byteArrayOf(0, 0), "change received")

    private companion object {
        /** The toothbrush; 0 would be the firmware. */
        const val PRODUCT = "1"

        fun text(s: String) = s.toByteArray() + 0.toByte()

        fun put(port: String, property: String, value: Int) =
            text(PRODUCT) + text(port) + "{\"$property\":$value}".toByteArray()
    }
}
