package io.github.damnms.buerstli.drivers.laifen

/** Packets captured with nRF Connect from a real LFTB01-P (2026-10-29). */
object Packets {
    fun hex(s: String): ByteArray = s.split("-", " ").filter { it.isNotEmpty() }
        .map { it.toInt(16).toByte() }.toByteArray()

    val MODE2_ACTIVE = hex("AA-0A-02-14-01-03-01-05-04-06-06-06-06-06-0B-06-06-00-5E-00-00-78-00-00-9F")
    val MODE3_ACTIVE = hex("AA-0A-02-14-02-03-01-05-04-06-06-06-06-06-0B-06-06-00-5E-00-00-78-00-00-9C")
    val AFTER_WRITE = hex("AA-0A-02-14-02-03-01-05-04-06-06-06-06-05-0B-06-06-00-5E-00-00-78-00-00-9F")

    /** After writing [SET_DURATION_150] by hand: brushing duration now 150 s (bytes 20-21). */
    val DURATION_150 = hex("AA-0A-02-14-00-0A-01-01-04-06-06-01-01-0A-0B-06-06-00-5E-00-00-96-00-00-71")

    /**
     * State of another LFTB01-P with reminder and high frequency on, from
     * laifen-toolbox/docs/PROTOCOL.md (section 2).
     */
    val TOOLBOX_REMINDER_AND_HF_ON = hex("AA-0A-02-14-00-01-0A-07-0A-0A-0A-04-0A-0A-14-01-01-00-5D-01-00-78-01-00-85")

    /** Asks the brush for its state; it answers with a status notification. */
    val READ_STATE = hex("AA-0A-00-00-A0")

    /** What a plain GATT read of 0xFF02 returns on the LFTB01-P: not the state, just filler. */
    val GATT_READ_FILLER = hex("01-02-03-04-05-06-07-02-FF-2A")

    /** Acknowledgement the brush sends after a brushing-time write (seen in the app's log). */
    val ACK_DURATION = hex("AA-05-02-01-00-AC")

    /**
     * From Bürstli's own log on the same LFTB01-P (2026-10-30): brushing time set to 5:00 in the
     * app, written as [SET_DURATION_300], confirmed by the brush in this state (bytes 20-21 = 300).
     * Mode 3 active; the fourth mode (high frequency) has strength 20.
     */
    val DURATION_300 = hex("AA-0A-02-14-02-0A-01-01-04-06-06-01-01-0A-14-01-01-00-57-01-01-2C-01-00-DE")
    val SET_DURATION_300 = hex("AA-05-01-02-01-2C-81")

    /** Commands that were written by hand and accepted by the brush. */
    val SET_DURATION_150 = hex("AA-05-01-02-00-96-3A")
    val SET_MODE3_666_TO_665 = hex("AA-04-01-04-02-06-06-05-AC")

    /** Sent by a real LFTB01-P on its own right after connecting (2026-11-03). */
    val VERSION = hex("AA-01-02-09-02-00-08-59-04-04-03-00-03-F3")
}

/** Frames from a real Wave Pro (LFTB02-S, firmware 2.0.2.3), from two Bürstli reports in issue #14. */
object WaveProPackets {
    private fun hex(s: String) = Packets.hex(s)

    /** Right after subscribing, unasked. */
    val VERSION = hex("5A-81-04-0F-00-16-56-31-30-32-34-2E-54-30-33-2E-42-30-30-2E-48-31-30-2E-44-31-30-39-B7")

    /** First report: idle, mode 0, 100 %, 4 x 120 s. */
    val STATUS_IDLE = hex(
        "5A-81-03-10-00-24-00-00-64-01-00-78-00-78-00-78-00-78-00-00-00-01-00-00-00-00-00-00-00-78-01-00-01-01-4A-01-00-00-01-01-01-05-BE",
    )

    /** Second report: mode 1, 82 %, brushing started. */
    val STATUS_BRUSHING = hex(
        "5A-81-03-35-00-24-01-00-52-01-00-78-00-78-00-78-00-78-00-01-00-01-00-00-00-00-00-78-00-78-01-00-01-01-4A-01-00-00-01-01-01-05-D5",
    )

    /** Second report: brushing just stopped. */
    val STATUS_STOPPED = hex(
        "5A-81-03-7C-00-24-01-00-52-01-00-78-00-78-00-78-00-78-00-02-00-01-00-00-00-00-00-78-00-78-01-00-01-01-4A-01-00-00-01-01-01-05-9F",
    )

    /** Telemetry 0x020D: 0x15 = 21 s brushed, no warning, smoothed pressure 0x012A. */
    val TELEMETRY_21S = hex("5A-82-0D-E2-00-05-00-15-00-01-2A-0C")

    /** Telemetry 0x020D: 23 s, the brush warns (byte 2 = 02). */
    val TELEMETRY_WARNING = hex("5A-82-0D-F8-00-05-00-17-02-01-96-AA")

    /** Raw pressure 0x020C at 0x0164: byte 2 is the high byte, the brush doesn't warn (yet). */
    val RAW_PRESSURE_HIGH_BYTE = hex("5A-82-0C-00-00-04-03-01-01-64-B7")
}
