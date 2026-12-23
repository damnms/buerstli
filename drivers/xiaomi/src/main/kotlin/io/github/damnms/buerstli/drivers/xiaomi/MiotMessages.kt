package io.github.damnms.buerstli.drivers.xiaomi

/** One property of a brush: service and property number in Xiaomi's MIoT model, and its name for the log. */
internal class MiotProperty(val siid: Int, val piid: Int, val label: String)

/** A property's value as the brush sent it. */
internal class MiotValue(val siid: Int, val piid: Int, val type: Int, val data: ByteArray) {
    /** Little-endian. */
    val number: Int get() = data.foldIndexed(0) { i, sum, b -> sum or ((b.toInt() and 0xFF) shl (8 * i)) }
}

/**
 * What Bürstli says after the login, and what it understands of the answers. It can only open a
 * session and ask for values: there is deliberately no way to build a message that sets one.
 */
internal object MiotMessages {
    private const val VERSION = 0x20
    private const val HEADER = 5
    private const val GET = 0x02
    private const val SNAPSHOT = 0x03
    private const val OPEN = 0xF0
    private const val OPEN_ID = 0xB1

    /** Property types with a value Bürstli reads: on/off, one byte, two bytes. */
    private val SIZES = mapOf(0x00 to 1, 0x10 to 1, 0x30 to 2)

    fun open(): ByteArray = MiParcels.bytes(HEADER, VERSION, OPEN_ID, 0, OPEN)

    fun isOpened(message: ByteArray): Boolean = opcode(message, OPEN_ID) == OPEN

    fun get(id: Int, properties: List<MiotProperty>): ByteArray =
        MiParcels.bytes(HEADER + 1 + 3 * properties.size, VERSION, id, 0, GET, properties.size) +
            properties.flatMap { listOf(it.siid, it.piid, it.piid ushr 8) }.map { it.toByte() }

    fun isAnswer(message: ByteArray, id: Int): Boolean = opcode(message, id) == SNAPSHOT

    /** The values of an answer; null if anything in it isn't as expected. */
    fun values(answer: ByteArray): List<MiotValue>? {
        if (answer.size <= HEADER) return null
        val values = mutableListOf<MiotValue>()
        var i = HEADER + 1
        repeat(answer[HEADER].toInt() and 0xFF) {
            // service, property (2), status (2), length, type
            if (i + 7 > answer.size) return null
            val status = MiParcels.u16(answer, i + 3)
            val length = answer[i + 5].toInt() and 0xFF
            val type = answer[i + 6].toInt() and 0xFF
            if (status != 0 || SIZES[type] != length || i + 7 + length > answer.size) return null
            values += MiotValue(answer[i].toInt() and 0xFF, MiParcels.u16(answer, i + 1), type, answer.copyOfRange(i + 7, i + 7 + length))
            i += 7 + length
        }
        return values.takeIf { i == answer.size && it.isNotEmpty() }
    }

    /** What the message with this [id] is, or null if it is another one or malformed. */
    private fun opcode(message: ByteArray, id: Int): Int? {
        val fits = message.size >= HEADER && (message[0].toInt() and 0xFF) == message.size &&
            message[1].toInt() == VERSION && MiParcels.u16(message, 2) == id
        return if (fits) message[4].toInt() and 0xFF else null
    }
}
