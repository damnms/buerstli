package io.github.damnms.buerstli.drivers.oralb

import io.github.damnms.buerstli.domain.Activity
import io.github.damnms.buerstli.domain.BrushHeadLeft
import io.github.damnms.buerstli.domain.BrushState
import io.github.damnms.buerstli.domain.BrushingRecord
import io.github.damnms.buerstli.domain.Light
import io.github.damnms.buerstli.domain.ModeName
import java.time.Instant
import java.util.UUID

/**
 * Oral-B advertisement data (manufacturer id 0x00DC):
 *
 *   0 protocol version · 1 model id · 3 state · 4 pressure/button flags · 5-6 time (min, s)
 *   7 mode · 8 sector (low 3 bits) · 9 sector timer, from protocol 8 the iO series ·
 *   10 number of sectors (only in 11-byte form)
 *
 * The layout and most values come from oralb-ble (MIT), the library behind Home Assistant's
 * Oral-B integration, verified there against many real brushes. Where the official Oral-B app
 * knows more or says otherwise, the app wins (ADR-6); docs/ORAL-B.md lists which value comes
 * from where. The battery level is not in the advertisements; it is read from [BATTERY] over a
 * short connection.
 */
object OralBCodec {
    const val MANUFACTURER_ID = 0x00DC

    private fun uuid(short: String): UUID = UUID.fromString("a0f0$short-5047-4d53-8208-4f72616c2d42")

    val BATTERY: UUID = uuid("ff05")

    /**
     * The brush's command characteristic. It also takes commands that change or reset the brush,
     * so Bürstli writes only what the codec builds here: [selectSession], [announce] for the
     * settings below, [RING_COLOR_ON] and [light]. Never the resets, the debug commands or anything else.
     */
    val CONFIGURE: UUID = uuid("ff21")

    /**
     * "Access control": from protocol 7 the brush refuses writes to [CONFIGURE] (GATT status 8,
     * insufficient authorization, seen on a real iO6) until [accessKey] was written here. The
     * official app (10.9.2) writes it right after connecting, for protocol 7 to 9 only.
     */
    val ACCESS_CONTROL: UUID = uuid("ff10")

    /** Whether the brush wants [accessKey] before commands (official app: protocol 7, 8, 9). */
    fun needsAccessKey(protocol: Int): Boolean = protocol in 7..9

    /** "MGS" – what the official app writes to [ACCESS_CONTROL]. It changes nothing on the brush. */
    fun accessKey(): ByteArray = byteArrayOf(0x4D, 0x47, 0x53)

    /** The session selected through [CONFIGURE]. */
    val SESSION_DATA: UUID = uuid("ff29")

    /** Brush head reminder ("Refill"); readable, and it also notifies. */
    val BRUSH_HEAD: UUID = uuid("ff2d")

    /**
     * Brush head reminder (official app): state, days left, brushing seconds left; from protocol 7
     * also days and seconds since the reminder came up (not used). Null if it is switched off.
     */
    fun brushHead(protocol: Int, value: ByteArray): BrushHeadLeft? {
        if (value.size != (if (protocol >= 7) 9 else 5)) return null
        val u = IntArray(value.size) { value[it].toInt() and 0xFF }
        val state = u[0]
        val on = if (protocol >= 7) state != 0xFF && state != 0xFE else state == 0 || state == 1
        if (!on) return null
        return BrushHeadLeft(days = u[1] or (u[2] shl 8), brushingSeconds = u[3] or (u[4] shl 8))
    }

    /** Live pressure; notifies about every 50 ms, but only over a connection while brushing. */
    val PRESSURE: UUID = uuid("ff0b")

    /** What the brush's own pressure ring shows. */
    enum class PressureState { TOO_LOW, FINE, TOO_HIGH }

    /**
     * One [PRESSURE] notification. [force] is the brush's raw force value (unit not known; the
     * app's session statistics count in 100 mN); [motorAngle] in degrees – an iO6 showed 28.00
     * normally and 20.00 while the pressure was too high, the brush backs off.
     */
    data class LivePressure(val state: PressureState, val timestamp: Int, val force: Int, val motorAngle: Double)

    /**
     * [PRESSURE] as the official app 10.9.2 reads it (`PressureDataWithMotor`), checked against an
     * iO6 log (#16): 0 state (00 too low, 01 fine, 02 too high – the brush's own thresholds),
     * 1-2 timestamp, 3-4 force (signed), 5-6 motor angle in 1/100 °, 7-8 motor target, 9 an
     * identifier; 16 bit values little-endian. Null for anything else.
     */
    fun livePressure(value: ByteArray): LivePressure? {
        if (value.size != 10) return null
        val state = PressureState.entries.getOrNull(value[0].toInt() and 0xFF) ?: return null
        fun u16(i: Int) = (value[i].toInt() and 0xFF) or ((value[i + 1].toInt() and 0xFF) shl 8)
        return LivePressure(
            state = state,
            timestamp = u16(1),
            force = u16(3).toShort().toInt(),
            motorAngle = u16(5) / 100.0,
        )
    }

    // --- settings: what the official app 10.9.2 writes, see docs/ORAL-B.md#settings--app-1092 ---

    val CLOCK: UUID = uuid("ff22")
    val TIME_ZONE: UUID = uuid("ff23")
    val MODE_CYCLE: UUID = uuid("ff25")
    val SECTOR_TIMER: UUID = uuid("ff26")
    val RING_COLOR: UUID = uuid("ff2b")

    /** Codes that announce on [CONFIGURE] which setting is written next. */
    enum class Setting(val code: Int) { CLOCK(0x26), MODE_CYCLE(0x29), SECTOR_TIMER(0x2A), RING_COLOR(0x2F), BRUSH_HEAD(0x31) }

    /** The announcement: the code alone from protocol 6, `37` + code before (official app). */
    fun announce(protocol: Int, setting: Setting): ByteArray =
        if (protocol >= IO_MODES_PROTOCOL) byteArrayOf(setting.code.toByte()) else byteArrayOf(0x37, setting.code.toByte())

    /** Control command "own ring colour on", sent after the colour like the official app. */
    val RING_COLOR_ON: ByteArray get() = byteArrayOf(0x10, 0x31)

    /**
     * Control commands for the lights (official app): `10 70`/`10 71` light while charging off/on,
     * `10 60`/`10 61` rainbow off/on, `10 30`/`10 31` own ring colour off/on. The brush reports
     * none of them back; the app only remembers what it sent.
     */
    fun light(light: Light, on: Boolean): ByteArray {
        val off = when (light) {
            Light.CHARGING -> 0x70
            Light.RAINBOW -> 0x60
            Light.OWN_RING_COLOR -> 0x30
        }
        return byteArrayOf(0x10, (off + if (on) 1 else 0).toByte())
    }

    /**
     * The lights the official app switches on this brush, from its advertisement: the light while
     * charging from protocol 7, the rainbow on protocol 7 and 9 for the iO 4 and 5 (model ids 52,
     * 53, 165). The own ring colour goes with the ring colour, not with the advertisement.
     */
    fun lights(data: ByteArray): Set<Light> {
        val protocol = protocol(data) ?: return emptySet()
        val model = data[1].toInt() and 0xFF
        return buildSet {
            if (protocol in 7..9) add(Light.CHARGING)
            if ((protocol == 7 || protocol == 9) && model in GALAXY_MODELS) add(Light.RAINBOW)
        }
    }

    private val GALAXY_MODELS = setOf(52, 53, 165)

    /** [CLOCK]: seconds since 2000-01-01 UTC, 4 bytes little-endian. */
    fun clock(now: Instant): ByteArray {
        val s = now.epochSecond - CLOCK_START.epochSecond
        return byteArrayOf(s.toByte(), (s shr 8).toByte(), (s shr 16).toByte(), (s shr 24).toByte())
    }

    /** [TIME_ZONE]: offset from UTC in quarter hours, one signed byte. */
    fun timeZone(offsetMinutes: Int): ByteArray =
        byteArrayOf(((offsetMinutes / 60) * 4 + (offsetMinutes % 60) / 15).toByte())

    /** Modes in [MODE_CYCLE]; the rest of its 8 bytes is "off". */
    private fun modeTable(protocol: Int) = if (protocol >= IO_MODES_PROTOCOL) ioModes else olderModes
    private fun modeOff(protocol: Int) = if (protocol >= IO_MODES_PROTOCOL) 7 else 0
    const val MODE_SLOTS = 8

    /** The modes the button steps through, in order. Null if it isn't the 8-byte list. */
    fun modeCycle(protocol: Int, value: ByteArray): List<ModeName>? {
        if (value.size != MODE_SLOTS) return null
        val table = modeTable(protocol)
        val modes = value.map { it.toInt() and 0xFF }.takeWhile { it != modeOff(protocol) }.map { table[it] ?: return null }
        return modes.takeIf { it.isNotEmpty() }
    }

    /** Null if a mode has no number in this protocol or the list doesn't fit. */
    fun encodeModeCycle(protocol: Int, modes: List<ModeName>): ByteArray? {
        if (modes.isEmpty() || modes.size > MODE_SLOTS || modes.toSet().size != modes.size) return null
        val numbers = modeTable(protocol).entries.associate { (k, v) -> v to k }
        val bytes = ByteArray(MODE_SLOTS) { modeOff(protocol).toByte() }
        modes.forEachIndexed { i, m -> bytes[i] = (numbers[m] ?: return null).toByte() }
        return bytes
    }

    /**
     * [SECTOR_TIMER] in its 8-byte form (the iO6 has it): seconds per mouth area, unused `FF`.
     * Returns the seconds of each area; null for any other form (16 bytes on some protocols).
     */
    fun sectorTimer(value: ByteArray): List<Int>? {
        if (value.size != MODE_SLOTS) return null
        if (value.contentEquals(SECTOR_TIMER_OFF)) return emptyList()
        return value.map { it.toInt() and 0xFF }.takeWhile { it != 0xFF }.takeIf { it.isNotEmpty() && 0 !in it }
    }

    /** "Off" as the official app writes it in the 8-byte form (protocol 6 to 9); read back as no areas. */
    val SECTOR_TIMER_OFF: ByteArray get() = ByteArray(MODE_SLOTS) { if (it == 0) 0.toByte() else 0xFF.toByte() }

    /** Areas when the timer comes back on after "off": the app's preset for this form, 4 × 30 s. */
    const val SECTOR_AREAS_DEFAULT = 4

    fun encodeSectorTimer(seconds: Int, areas: Int): ByteArray {
        require(seconds in 1..0xFE && areas in 1..MODE_SLOTS) { "$areas x $seconds s" }
        return ByteArray(MODE_SLOTS) { if (it < areas) seconds.toByte() else 0xFF.toByte() }
    }

    /** [RING_COLOR]: red, green, blue, an identifier the app leaves at 0. */
    fun ringColor(value: ByteArray): Int? {
        if (value.size != 4) return null
        return ((value[0].toInt() and 0xFF) shl 16) or ((value[1].toInt() and 0xFF) shl 8) or (value[2].toInt() and 0xFF)
    }

    fun encodeRingColor(rgb: Int): ByteArray {
        require(rgb in 0..0xFFFFFF) { "colour $rgb" }
        return byteArrayOf((rgb shr 16).toByte(), (rgb shr 8).toByte(), rgb.toByte(), 0)
    }

    /** What the app writes for a new brush head: on, 90 days, 21,600 s (two 2-minute sessions a day). */
    /** A head lasts 90 days in the official app, and 240 s of brushing a day (two 2-minute sessions). */
    const val BRUSH_HEAD_DAYS = 90
    const val BRUSH_HEAD_SECONDS_PER_DAY = 240

    /** What the app asks when you tell it about the head: new, or in use for about 14, 30 or 60 days. */
    val BRUSH_HEAD_AGES = listOf(0, 14, 30, 60)

    /** The reminder for a head used [daysUsed] days: state 00, days left, brushing seconds left. */
    fun encodeBrushHead(protocol: Int, daysUsed: Int): ByteArray {
        require(daysUsed in BRUSH_HEAD_AGES) { "$daysUsed days" }
        val d = BRUSH_HEAD_DAYS - daysUsed
        val s = d * BRUSH_HEAD_SECONDS_PER_DAY
        val base = byteArrayOf(0x00, d.toByte(), (d shr 8).toByte(), s.toByte(), (s shr 8).toByte())
        return if (protocol >= 7) base + ByteArray(4) else base
    }

    /** How many sessions newer brushes keep (official app); Bürstli reads no further back. */
    const val MAX_SESSIONS = 30

    private const val READ_DATA: Byte = 0x02

    /** "Put session [index] (0 = newest) into [SESSION_DATA]" – a read request, as the official app sends it. */
    fun selectSession(index: Int): ByteArray {
        require(index in 0 until MAX_SESSIONS) { "session index $index" }
        return byteArrayOf(READ_DATA, index.toByte())
    }

    /** The brush's clock counts seconds from here. */
    private val CLOCK_START: Instant = Instant.parse("2000-01-01T00:00:00Z")

    /** Earlier than this, the brush's clock was never set (it starts at 2000 then). */
    private val CLOCK_SET: Instant = Instant.parse("2015-01-01T00:00:00Z")

    /**
     * One session from [SESSION_DATA] (official app). Null if there is none: too short, the app's
     * all-0x44 filler, or session id 0.
     */
    fun session(protocol: Int, value: ByteArray): BrushingRecord? {
        if (protocol !in 1..9) return null
        val needed = when {
            protocol <= 5 -> 16
            protocol <= 7 -> 21
            else -> 23
        }
        if (value.size < needed || value.all { it == 0x44.toByte() }) return null
        val u = IntArray(value.size) { value[it].toInt() and 0xFF }
        fun u16(i: Int) = u[i] or (u[i + 1] shl 8)
        val seconds = u16(0).toLong() or (u16(2).toLong() shl 16)
        val started = CLOCK_START.plusSeconds(seconds).takeIf { it >= CLOCK_SET }
        val record = if (protocol <= 5) {
            val highPressure = u16(8) * if (protocol <= 3) 10 else 1 // tenths of a second
            BrushingRecord(
                number = u16(14) and 0x1FFF,
                brushedSeconds = u16(4),
                startedAt = started,
                modeName = olderModes[u[7]],
                targetSeconds = (u16(12) and 0x1FFF).takeIf { it > 0 },
                highPressureSeconds = (highPressure + 5) / 10,
            )
        } else {
            BrushingRecord(
                number = u16(4) and 0x1FFF,
                brushedSeconds = u16(8),
                startedAt = started,
                modeName = ioModes[u[19]],
                targetSeconds = (u16(6) and 0x1FFF).takeIf { it > 0 },
                highPressureSeconds = (u16(10) + 5) / 10,
            )
        }
        return record.takeIf { it.number != 0 }
    }

    private enum class Family { SMART, IO }

    private class Model(val name: String, val family: Family)

    private val models: Map<Int, Model> = buildMap {
        fun line(ids: IntRange, name: String, family: Family = Family.SMART) = ids.forEach { put(it, Model(name, family)) }
        line(0..2, "Triumph D36")
        line(32..34, "Genius Series D701")
        line(39..41, "Smart Series D700")
        line(48..50, "iO Series", Family.IO)
        put(52, Model("iO Series 4", Family.IO))
        put(53, Model("iO Series 5", Family.IO))
        put(54, Model("iO Series", Family.IO))
        line(64..70, "Smart Series D21")
        line(80..87, "Pro Series D601")
        line(112..114, "Genius X D706")
        line(117..119, "Genius X D706")
        put(165, Model("iO Series 5", Family.IO)) // official app: "HCB GALAXY (IO5)"
        put(166, Model("iO Series", Family.IO)) // official app: "HCB EPLATFORM"
    }

    /** From protocol 8 on, byte 9 names the iO series (official app). */
    private const val SERIES_PROTOCOL = 8
    private val ioSeries = mapOf(1 to 9, 2 to 8, 3 to 7, 4 to 6, 5 to 5, 6 to 4, 16 to 10)

    /** The protocol version decides how modes are numbered (official app), not the model. */
    private const val IO_MODES_PROTOCOL = 6

    // 0 = off
    private val olderModes = mapOf(
        1 to ModeName.DAILY_CLEAN, 2 to ModeName.SENSITIVE, 3 to ModeName.MASSAGE, 4 to ModeName.WHITEN,
        5 to ModeName.DEEP_CLEAN, 6 to ModeName.TONGUE_CARE, 7 to ModeName.PRO_CLEAN,
    )

    // 7 = off, 8 = settings
    private val ioModes = mapOf(
        0 to ModeName.DAILY_CLEAN, 1 to ModeName.SENSITIVE, 2 to ModeName.GUM_CARE, 3 to ModeName.WHITEN,
        4 to ModeName.INTENSE, 5 to ModeName.SUPER_SENSITIVE, 6 to ModeName.TONGUE_CARE, 11 to ModeName.SMART_ADAPT,
        12 to ModeName.GENTLE_WHITE,
    )

    private const val RUNNING = 3

    /** Protocol version of an advertisement, or null if it is too short to be one. */
    fun protocol(data: ByteArray): Int? = if (data.size < 9) null else data[0].toInt() and 0xFF

    /**
     * Battery level from [BATTERY] (official app): up to protocol 3 the whole first byte, later
     * its low 7 bits; the bytes after it (time left, voltage, …) are not used.
     */
    fun battery(protocol: Int, value: ByteArray): Int? {
        val first = value.firstOrNull()?.toInt()?.and(0xFF) ?: return null
        val level = if (protocol < 4) first else first and 0x7F
        return level.takeIf { it in 0..100 }
    }

    fun decode(data: ByteArray): BrushState? {
        if (data.size < 9) return null
        val u = IntArray(data.size) { data[it].toInt() and 0xFF }
        val protocol = u[0]
        val model = models[u[1]]
        val state = u[3]
        val sectorCount = if (u.size >= 11) u[10].takeIf { it > 0 } else null
        return BrushState(
            modelName = modelName(protocol, model, u),
            activity = activity(state),
            pressureHigh = pressureHigh(u[4]),
            brushingSeconds = u[5] * 60 + u[6],
            modeName = (if (protocol >= IO_MODES_PROTOCOL) ioModes else olderModes)[u[7]],
            // The brush keeps reporting the last sector when idle; it only means something while brushing.
            sector = if (state == RUNNING) sector(u[8], sectorCount) else null,
            sectorCount = sectorCount,
        )
    }

    /**
     * The modes the official app offers for the button, by iO series (byte 9 from protocol 8 on):
     * iO 9 and 10 all seven, iO 8 without tongue clean, the others (and an undefined series) without
     * tongue clean and super sensitive. Null where the app has no list for the brush.
     */
    fun modeChoices(data: ByteArray): List<ModeName>? {
        val protocol = protocol(data) ?: return null
        if (protocol < SERIES_PROTOCOL || data.size < 10) return null
        val model = models[data[1].toInt() and 0xFF]
        if (model != null && model.family != Family.IO) return null
        return when (ioSeries[data[9].toInt() and 0xFF]) {
            9, 10 -> ioChoices
            8 -> ioChoices - ModeName.TONGUE_CARE
            else -> ioChoices - ModeName.TONGUE_CARE - ModeName.SUPER_SENSITIVE
        }
    }

    /** In the official app's order. */
    private val ioChoices = listOf(
        ModeName.DAILY_CLEAN, ModeName.SENSITIVE, ModeName.GUM_CARE, ModeName.WHITEN, ModeName.INTENSE,
        ModeName.SUPER_SENSITIVE, ModeName.TONGUE_CARE,
    )

    private fun modelName(protocol: Int, model: Model?, u: IntArray): String? {
        val mayNameSeries = model == null || model.family == Family.IO
        val series = if (protocol >= SERIES_PROTOCOL && u.size >= 10 && mayNameSeries) ioSeries[u[9]] else null
        return series?.let { "iO Series $it" } ?: model?.name
    }

    private fun activity(state: Int): Activity? = when (state) {
        3 -> Activity.BRUSHING
        4 -> Activity.CHARGING
        9 -> Activity.PAUSED // official app; oralb-ble calls it "off"
        115, 116 -> Activity.OFF // sleeping, transport mode
        1, 2, 5, 6, 8, 10 -> Activity.STANDBY // initializing, idle, setup, menus, about to start, statistics
        else -> null // includes 7: on the charger, but charging not allowed
    }

    /** Bit field: power button (bit 3) and mode button (bit 2) win over high pressure (bit 7). */
    private fun pressureHigh(b: Int): Boolean? = when {
        b and 0x08 != 0 || b and 0x04 != 0 -> null
        else -> b and 0x80 != 0
    }

    /** Low 3 bits: 0 none, 1-6 the sector, 7 "last sector" = the sector count (or 4). */
    private fun sector(b: Int, count: Int?): Int? = when (val q = b and 0x07) {
        0 -> null
        7 -> (count ?: 0).and(0x07).takeIf { it > 0 } ?: 4
        else -> q
    }
}
