package io.github.damnms.buerstli.domain

/** Which toothbrush model a driver talks to, e.g. Laifen / Wave (LFTB01). */
data class BrushModel(val brand: String, val name: String)

/**
 * How much a driver can be trusted. Only drivers tested on a real brush are VERIFIED;
 * everything built from documentation or captures alone stays EXPERIMENTAL.
 */
enum class SupportLevel { VERIFIED, EXPERIMENTAL }

/** What a model can do. The UI is built from this, never from brand-specific knowledge. */
data class Capabilities(
    val modes: List<ModeSpec>,
    /** Null if the brushing duration can't be changed on this model. */
    val brushingDuration: DurationSpec? = null,
    /** On/off settings the model reports, and whether Bürstli may change them. */
    val switches: Map<Switch, Access> = emptyMap(),
    /** Null if Bürstli can't read a brushing history; EXPERIMENTAL until checked on a real brush. */
    val history: SupportLevel? = null,
    /**
     * Settings a driver can change where the brush has them; each shows up once the brush reported
     * its current value (see [BrushState.modeCycle], [BrushState.sectorSeconds], [BrushState.ringColor],
     * [BrushState.brushHeadLeft], [BrushState.lights]).
     */
    val modeCycle: Boolean = false,
    val sectorSeconds: DurationSpec? = null,
    /** The area timer can also be switched off (seconds 0). */
    val sectorTimerOff: Boolean = false,
    val ringColor: Boolean = false,
    /** How long the head on the brush may have been in use, in days, when the user tells the brush (0: new). */
    val brushHeadAges: List<Int> = emptyList(),
    /** Lights the driver can switch, where the brush has them. */
    val lights: Set<Light> = emptySet(),
) {
    fun mode(index: Int): ModeSpec? = modes.firstOrNull { it.index == index }
}

/**
 * Snapshot of what the brush reported last. Every field is optional because brushes
 * differ in what they report, and a fresh connection knows nothing yet.
 */
data class BrushState(
    val batteryPercent: Int? = null,
    val activeModeIndex: Int? = null,
    val modes: Map<Int, ModeSettings> = emptyMap(),
    /** Target brushing time of a session. */
    val brushingDurationSeconds: Int? = null,
    val switches: Map<Switch, Boolean> = emptyMap(),
    /** What the brush is doing right now, for brushes that say so. */
    val activity: Activity? = null,
    /** Named brushing program, for brushes with named modes (e.g. Sonicare). */
    val modeName: ModeName? = null,
    val intensity: Intensity? = null,
    /** Seconds brushed in the current session. */
    val brushingSeconds: Int? = null,
    /** How worn the brush head is, 0-100. */
    val brushHeadWearPercent: Int? = null,
    /** Score the brush gave the last brushing session, for brushes that rate it (e.g. Xiaomi). */
    val brushingScore: Int? = null,
    /** Brushes that need a key: whether Bürstli can read them. Null until it matters. */
    val keyStatus: KeyStatus? = null,
    /** For drivers with an optional key. Null: entered, but there was nothing to try it on yet. */
    val optionalKeyStatus: KeyStatus? = null,
    /** Time left until the brush suggests a new head, for brushes that count it (e.g. Oral-B). */
    val brushHeadLeft: BrushHeadLeft? = null,
    /** True if the brush reports too much pressure right now. */
    val pressureHigh: Boolean? = null,
    /** Area of the mouth the brush guides you through right now (1-based), and how many there are. */
    val sector: Int? = null,
    val sectorCount: Int? = null,
    /** The exact model, for brushes that say it (e.g. "iO Series"). */
    val modelName: String? = null,
    /** Firmware as the brush reports it, written the way the vendor app shows it. */
    val firmwareVersion: String? = null,
    /** Brushing sessions the brush remembers, newest first. Bürstli stores none of them itself. */
    val history: List<BrushingRecord> = emptyList(),
    /** The modes the button steps through, in order; null if unknown. */
    val modeCycle: List<ModeName>? = null,
    /** Modes the brush may have in its cycle, for choosing; null if unknown. */
    val modeCycleChoices: List<ModeName>? = null,
    /** Seconds per mouth area of the area timer, if all areas have the same; 0 if it is off. */
    val sectorSeconds: Int? = null,
    /** Colour of the light ring, 0xRRGGBB. */
    val ringColor: Int? = null,
    /** Lights this brush has that Bürstli can switch; whether they are on isn't known. */
    val lights: Set<Light>? = null,
) {
    companion object {
        val UNKNOWN = BrushState()
    }
}

enum class KeyStatus {
    /** The brush can only be read with a key, and Bürstli has none for it. */
    MISSING,

    /** The key doesn't fit this brush (e.g. it was set up again). */
    WRONG,

    /** The key works. */
    OK,
}

/** What's left of a brush head: whichever runs out first, days or brushing time. */
data class BrushHeadLeft(val days: Int, val brushingSeconds: Int)

/** One brushing session as the brush remembers it. Optional fields: not every brush keeps them. */
data class BrushingRecord(
    /** The brush's own number for the session. */
    val number: Int,
    val brushedSeconds: Int,
    /** Null if the brush doesn't know when (e.g. its clock was never set). */
    val startedAt: java.time.Instant? = null,
    val modeName: ModeName? = null,
    /** The brushing time that was set. */
    val targetSeconds: Int? = null,
    /** How long the pressure was too high. */
    val highPressureSeconds: Int? = null,
)

/** Allowed brushing durations, e.g. 60..300 s in 30 s steps. */
data class DurationSpec(val seconds: IntRange, val stepSeconds: Int) {
    fun validate(value: Int): Validation =
        if (value in seconds && (value - seconds.first) % stepSeconds == 0) Validation.Valid
        else Validation.InvalidDuration(value, seconds, stepSeconds)
}

/** On/off settings and states of a brush. */
enum class Switch {
    /** Short buzz every 30 s as a cue to move to the next zone. */
    REMINDER_30S,

    /** Unlocks the high-frequency mode. */
    HIGH_FREQUENCY,

    /** Travel lock. */
    FLIGHT_MODE,

    /** The motor is running, i.e. the brush is brushing. */
    MOTOR,

    /** The button does nothing until it's switched off again (Laifen kids' TC51). */
    CHILD_LOCK,

    // Laifen Wave Pro features
    DEEP_CLEAN,
    ANTI_SPLASH,
    POWER_RAMP_UP,
    SPIN_DRY,
    PRESSURE_WARNING,
    BRISTLE_PROTECTION,
    LIFT_TO_WAKE,
}

enum class Access { READ_ONLY, READ_WRITE }

enum class Activity { OFF, STANDBY, BRUSHING, PAUSED, CHARGING }

enum class ModeName {
    // Philips Sonicare
    CLEAN, WHITE_PLUS, GUM_HEALTH, DEEP_CLEAN_PLUS, MAX_CARE, COMFORT, POLISH,
    // Oral-B
    DAILY_CLEAN, MASSAGE, WHITEN, DEEP_CLEAN, PRO_CLEAN, GUM_CARE, INTENSE, SUPER_SENSITIVE, SMART_ADAPT, GENTLE_WHITE,
    // both
    SENSITIVE, TONGUE_CARE,
}

enum class Intensity { LOW, MEDIUM, HIGH }
