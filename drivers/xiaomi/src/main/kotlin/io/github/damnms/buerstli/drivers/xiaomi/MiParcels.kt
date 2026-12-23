package io.github.damnms.buerstli.drivers.xiaomi

import io.github.damnms.buerstli.domain.BrushLink
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID

/**
 * Xiaomi's way of sending messages over a connection: announced, cut into numbered parts and
 * acknowledged, in both directions. Used for the login and the encrypted messages after it. Knows
 * nothing about their content. Every failure is an IOException.
 */
internal class MiParcels(private val link: BrushLink) {
    /** Notifications by characteristic: they may arrive before Bürstli waits for them. */
    private val inbox = listOf(CONTROL, LOGIN, TO_BRUSH, FROM_BRUSH).associateWith { Channel<ByteArray>(INBOX_SIZE) }

    /** Called from the Bluetooth callbacks. */
    fun arrived(characteristic: UUID, value: ByteArray) {
        inbox[characteristic]?.trySend(value)
    }

    suspend fun subscribe() = inbox.keys.forEach { link.enableNotifications(it) }

    /** A single value, without announcement. */
    suspend fun write(characteristic: UUID, value: ByteArray) = link.writeWithoutResponse(characteristic, value)

    suspend fun next(characteristic: UUID): ByteArray =
        withTimeoutOrNull(ANSWER_MS) { inbox.getValue(characteristic).receive() }
            ?: throw IOException("the brush didn't answer on ${characteristic.toString().substring(4, 8)}")

    suspend fun send(characteristic: UUID, kind: Int, body: ByteArray) {
        val parts = body.toList().chunked(PART)
        write(characteristic, bytes(0, 0, 0, kind, parts.size, parts.size ushr 8))
        expect(characteristic, READY)
        parts.forEachIndexed { i, part ->
            write(characteristic, bytes(i + 1, (i + 1) ushr 8) + part.toByteArray())
        }
        expect(characteristic, RECEIVED)
    }

    /** A message of the given [kind], at most [max] bytes: in one piece, or announced and in parts. */
    suspend fun receive(characteristic: UUID, kind: Int, max: Int): ByteArray {
        val start = next(characteristic)
        if (start.size < 4 || start[0].toInt() != 0 || start[1].toInt() != 0 || start[3].toInt() != kind) {
            throw IOException("unexpected message from the brush")
        }
        when (start[2].toInt()) {
            SINGLE -> {
                if (start.size - 4 !in 1..max) throw IOException("message of ${start.size - 4} bytes, expected 1 to $max")
                write(characteristic, SINGLE_RECEIVED)
                return start.copyOfRange(4, start.size)
            }
            ANNOUNCED -> {
                if (start.size != 6) throw IOException("unexpected message from the brush")
                val count = u16(start, 4)
                if (count !in 1..MAX_PARTS) throw IOException("message in $count parts")
                write(characteristic, READY)
                var body = ByteArray(0)
                for (i in 1..count) {
                    val part = next(characteristic)
                    if (part.size < 3 || u16(part, 0) != i) throw IOException("part $i of $count is missing")
                    body += part.copyOfRange(2, part.size)
                    if (body.size > max) throw IOException("message longer than $max bytes")
                }
                write(characteristic, RECEIVED)
                return body
            }
            else -> throw IOException("unexpected message from the brush")
        }
    }

    private suspend fun expect(characteristic: UUID, answer: ByteArray) {
        if (!next(characteristic).contentEquals(answer)) throw IOException("the brush refused a message")
    }

    companion object {
        val CONTROL: UUID = xiaomi(0x0010)
        val LOGIN: UUID = xiaomi(0x0019)
        val TO_BRUSH: UUID = xiaomi(0x001A)
        val FROM_BRUSH: UUID = xiaomi(0x001B)

        /** Characteristics of service 0xFE95 with a 16-bit number. */
        fun xiaomi(number: Int): UUID = UUID(((number.toLong() and 0xFFFF) shl 32) or 0x1000L, SIG_BASE)

        fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

        fun u16(data: ByteArray, at: Int) = (data[at].toInt() and 0xFF) or ((data[at + 1].toInt() and 0xFF) shl 8)

        private const val SIG_BASE = -0x7fffff7fa064cb05L // 8000-00805f9b34fb

        private val READY = bytes(0, 0, 1, 1)
        private val RECEIVED = bytes(0, 0, 1, 0)
        private val SINGLE_RECEIVED = bytes(0, 0, 3, 0)
        private const val ANNOUNCED = 0
        private const val SINGLE = 2

        /** Fits the smallest Bluetooth packet (20 bytes) with the part's number. */
        private const val PART = 18
        private const val MAX_PARTS = 16
        private const val INBOX_SIZE = 64
        private const val ANSWER_MS = 5_000L
    }
}
