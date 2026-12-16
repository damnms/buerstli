package io.github.damnms.buerstli.drivers.laifen

import io.github.damnms.buerstli.domain.Activity
import io.github.damnms.buerstli.domain.BrushState
import io.github.damnms.buerstli.domain.ModeSettings
import io.github.damnms.buerstli.domain.ParameterKind.RANGE
import io.github.damnms.buerstli.domain.ParameterKind.SPEED
import io.github.damnms.buerstli.domain.ParameterKind.STRENGTH
import io.github.damnms.buerstli.domain.Switch

/**
 * Wave Pro (LFTB02-S) payloads. The Pro features are named as confirmed on a real brush by the
 * Home Assistant integration UrbanTechIO/Laifen. The rest of the status layout was found by
 * analysing the official app for interoperability (only the protocol, no code taken over), and
 * checked against two Bürstli reports from a real Wave Pro (issue #14):
 *
 *   payload  0      active mode
 *            1      flight mode
 *            2      battery %
 *            3      30-second reminder
 *            4-11   4 x brushing duration in seconds (16 bit big-endian), one per mode
 *            12     high frequency
 *            13     0 idle, 1 brushing, 2 just stopped
 *            15, 16, 24, 25, 26, 30, 32   Pro features, see below
 *
 * The app names 16 "pressure sensor on" and 30 "sleep protection"; the labels here follow what
 * the Home Assistant integration saw change when switching the features in the vendor app.
 * The modes' values aren't part of this status; they come from the mode table ([MODES]).
 */
object LaifenWaveProCodec {
    const val STATUS = 0x0103    // 36-byte status: right after subscribing, every few seconds and on every change
    const val VERSION = 0x0104   // firmware as text, sent right after subscribing
    const val TELEMETRY = 0x020D // about 10 times a second while brushing
    const val MODE_COUNT = 4

    private const val MIN_STATUS = 33

    /** Brush's own warning in [TELEMETRY] byte 2: set shortly after the pressure stays too high. */
    private const val OVER_PRESSURE = 0x02

    fun decode(frame: LaifenFrame): BrushState? {
        if (frame.command != STATUS || frame.payload.size < MIN_STATUS) return null
        val p = IntArray(frame.payload.size) { frame.payload[it].toInt() and 0xFF }
        fun on(i: Int) = p[i] != 0
        // Each mode has its own duration; the active mode's is the one that counts.
        val active = p[0].takeIf { it in 0 until MODE_COUNT }
        return BrushState(
            activeModeIndex = active,
            batteryPercent = p[2].coerceIn(0, 100),
            brushingDurationSeconds = active?.let { (p[4 + 2 * it] shl 8) or p[5 + 2 * it] },
            activity = if (p[13] == 1) Activity.BRUSHING else Activity.STANDBY, // 0 idle, 2 just stopped
            switches = mapOf(
                Switch.FLIGHT_MODE to (p[1] == 1),
                Switch.REMINDER_30S to (p[3] == 1),
                Switch.HIGH_FREQUENCY to (p[12] == 1),
                Switch.DEEP_CLEAN to on(15),
                Switch.ANTI_SPLASH to on(16),
                Switch.POWER_RAMP_UP to on(24),
                Switch.SPIN_DRY to on(25),
                Switch.PRESSURE_WARNING to on(26),
                Switch.BRISTLE_PROTECTION to on(30),
                Switch.LIFT_TO_WAKE to on(32),
            ),
        )
    }

    /** Firmware from [VERSION], e.g. "V1024.T03.B00.H10.D109". */
    fun decodeVersion(frame: LaifenFrame): String? {
        if (frame.command != VERSION || frame.payload.isEmpty()) return null
        if (!frame.payload.all { it in 0x20..0x7E }) return null
        return String(frame.payload, Charsets.US_ASCII)
    }

    /** What [TELEMETRY] says while brushing. */
    data class Telemetry(val brushingSeconds: Int, val pressureHigh: Boolean)

    /**
     * [TELEMETRY] payload (5 bytes, seen on a real Wave Pro): 0 always 00, 1 seconds brushed,
     * 2 the brush's pressure warning (02 while it warns), 3-4 smoothed pressure (16 bit BE).
     * The other telemetry frame, 0x020C, carries the raw pressure (bytes 2-3, 16 bit BE); its
     * byte 2 is the high byte of that value, not a warning, so it isn't used.
     */
    fun decodeTelemetry(frame: LaifenFrame): Telemetry? {
        if (frame.command != TELEMETRY || frame.payload.size < 3) return null
        return Telemetry(
            brushingSeconds = frame.payload[1].toInt() and 0xFF,
            pressureHigh = (frame.payload[2].toInt() and 0xFF) == OVER_PRESSURE,
        )
    }

    // --- modes: the vendor app's mode table (Laifen 3.3.4, its Wave Pro screens), see docs/LAIFEN.md ---

    /** Mode table: read with [requestModes], one mode's values or the active mode written with [MODES] too. */
    const val MODES = 0x0109

    /** Each value 1-10, as the sliders of the vendor app's Wave Pro mode screen. */
    val MODE_VALUES = 1..10

    /**
     * The answer to [requestModes] on a Wave Pro: 44 bytes. 0 the active mode; 2-4 high
     * frequency; then soft, gum care and powerful, each a zones switch and three entries of 4 bytes
     * (index, amplitude, angle, speed) for all teeth, sides and chewing surfaces:
     *
     *   5 soft zones · 6-9 soft (0) · 10-13 sides (4) · 14-17 chewing surfaces (5)
     *   18 gum care zones · 19-22 gum care (1) · 23-26 (6) · 27-30 (7)
     *   31 powerful zones · 32-35 powerful (2) · 36-39 (8) · 40-43 (9)
     *
     * The index in brackets is the one [encodeModeSettings] writes; 3 is high frequency. A
     * 19-byte form without zones and high frequency exists in the app for another model.
     */
    private const val MODE_TABLE_SIZE = 44
    private val modeValuesAt = mapOf(0 to 7, 1 to 20, 2 to 33, 3 to 2)

    fun requestModes(): ByteArray = LaifenFrame.read(MODES)

    /** Strength = amplitude, range = angle, speed = speed, as the vendor app names them. */
    fun decodeModes(frame: LaifenFrame): Map<Int, ModeSettings>? {
        if (frame.command != MODES || frame.start != 0x5A || frame.payload.size < MODE_TABLE_SIZE) return null
        val p = IntArray(frame.payload.size) { frame.payload[it].toInt() and 0xFF }
        return modeValuesAt.mapValues { (_, at) -> ModeSettings.of(STRENGTH to p[at], RANGE to p[at + 1], SPEED to p[at + 2]) }
    }

    /** One mode's values: index, amplitude, angle, speed – what the vendor app sends after a slider moves. */
    fun encodeModeSettings(mode: Int, settings: ModeSettings): ByteArray {
        require(mode in 0 until MODE_COUNT) { "mode $mode" }
        val values = listOf(STRENGTH, RANGE, SPEED).map { kind ->
            requireNotNull(settings[kind]).also { require(it in MODE_VALUES) { "$kind $it" } }
        }
        return LaifenFrame.write(MODES, byteArrayOf(mode.toByte()) + values.map { it.toByte() })
    }

    /** Make [mode] the active one: the same command with only the index. */
    fun encodeSelectMode(mode: Int): ByteArray {
        require(mode in 0 until MODE_COUNT) { "mode $mode" }
        return LaifenFrame.write(MODES, byteArrayOf(mode.toByte()))
    }

    // --- writing: the vendor app's commands (Laifen 3.3.4, its Wave Pro screen), see docs/LAIFEN.md ---

    private const val BRUSHING_TIME = 0x0200
    private const val PRESSURE_REMINDER = 0x020B

    /**
     * One byte, 01 on, 00 off: what the vendor app's Wave Pro screen sends for each switch. Flight
     * mode was also confirmed on a real Wave Pro by UrbanTechIO/Laifen. Lift to wake is missing on
     * purpose: its two-byte command couldn't be tied to the app's switch for certain.
     */
    private val switchCommands = mapOf(
        Switch.REMINDER_30S to 0x010C,
        Switch.FLIGHT_MODE to 0x0202,
        Switch.HIGH_FREQUENCY to 0x0203,
        Switch.DEEP_CLEAN to 0x0207,
        Switch.ANTI_SPLASH to 0x0210,
        Switch.POWER_RAMP_UP to 0x0211,
        Switch.SPIN_DRY to 0x0212,
        Switch.BRISTLE_PROTECTION to 0x0213,
    )

    val writableSwitches: Set<Switch> get() = switchCommands.keys + Switch.PRESSURE_WARNING

    /**
     * [status] is the last status payload; the pressure warning needs it. Null if the switch can't
     * be changed or the status is missing.
     */
    fun encodeSwitch(switch: Switch, on: Boolean, status: ByteArray? = null): ByteArray? {
        if (switch == Switch.PRESSURE_WARNING) return status?.let { encodePressureWarning(on, it) }
        return switchCommands[switch]?.let { LaifenFrame.write(it, byteArrayOf(if (on) 0x01 else 0x00)) }
    }

    /**
     * The vendor app sends on/off, the threshold (16 bit BE) and one more byte together – exactly
     * status bytes 26-29 (threshold 0x00DC light, 0x014A medium, 0x01B8 hard). Only on/off changes
     * here; the rest goes back as the brush reported it.
     */
    private fun encodePressureWarning(on: Boolean, status: ByteArray): ByteArray? {
        if (status.size < 30) return null
        return LaifenFrame.write(PRESSURE_REMINDER, byteArrayOf(if (on) 0x01 else 0x00, status[27], status[28], status[29]))
    }

    /** Brushing time of one mode: mode, seconds (16 bit BE). The vendor app sends it for each mode. */
    fun encodeBrushingDuration(mode: Int, seconds: Int): ByteArray {
        require(mode in 0 until MODE_COUNT) { "mode $mode" }
        require(seconds in 0..0xFFFF) { "seconds $seconds" }
        return LaifenFrame.write(BRUSHING_TIME, byteArrayOf(mode.toByte(), (seconds shr 8).toByte(), seconds.toByte()))
    }
}
