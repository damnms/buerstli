package io.github.damnms.buerstli.domain

/** Things a user can ask a brush to do. New features start here. */
sealed interface BrushCommand {
    data class ChangeModeSettings(val modeIndex: Int, val settings: ModeSettings) : BrushCommand
    data class ChangeBrushingDuration(val seconds: Int) : BrushCommand
    data class SetSwitch(val switch: Switch, val on: Boolean) : BrushCommand

    /** Make this mode the one the brush uses. */
    data class ActivateMode(val modeIndex: Int) : BrushCommand

    /** The modes the brush's button steps through, in this order (e.g. Oral-B). */
    data class SetModeCycle(val modes: List<ModeName>) : BrushCommand

    /**
     * Seconds per mouth area before the brush signals to move on (e.g. Oral-B's quadrant timer);
     * 0 switches the area timer off where [Capabilities.sectorTimerOff].
     */
    data class SetSectorSeconds(val seconds: Int) : BrushCommand

    /** Colour of the brush's light ring, as 0xRRGGBB. */
    data class SetRingColor(val rgb: Int) : BrushCommand

    /**
     * The brush head on the brush has been in use for [daysUsed] days (0: a new one); the brush
     * head reminder counts from there. One of [Capabilities.brushHeadAges].
     */
    data class SetBrushHeadAge(val daysUsed: Int) : BrushCommand

    /** Switch one of the brush's lights; see [CommandResult.Sent]. */
    data class SetLight(val light: Light, val on: Boolean) : BrushCommand
}

/** Lights a brush may let Bürstli switch (e.g. Oral-B iO). */
enum class Light {
    /** The light while the brush charges. */
    CHARGING,

    /** The rainbow animation (Oral-B iO 4 and 5). */
    RAINBOW,

    /** The ring in the colour the user chose; off brings back the brush's own colours. */
    OWN_RING_COLOR,
}

sealed interface CommandResult {
    /** The brush applied the change; confirmed by reading its state back. */
    data object Confirmed : CommandResult

    /** Rejected before sending: the values don't fit the model. */
    data class Invalid(val validation: Validation) : CommandResult

    /** Rejected before sending: the model can't do this at all. */
    data object Unsupported : CommandResult

    /** Rejected before sending: only possible while [requires] is on. */
    data class Unavailable(val requires: Switch?) : CommandResult

    /** Rejected before sending: only possible while [by] is off (the vendor app asks the same). */
    data class Blocked(val by: Switch) : CommandResult

    /** Rejected before sending: the model has no such mode. */
    data class UnknownMode(val index: Int) : CommandResult

    /**
     * Sent, but the brush doesn't report this setting, so nobody can tell whether it took it –
     * the vendor app can't either. Only for what a driver documents as an exception to ADR-2.
     */
    data object Sent : CommandResult

    /** Sent, but the brush state didn't change accordingly. */
    data object NotApplied : CommandResult

    /** Communication broke down, typically because the brush fell asleep. */
    data class Failed(val reason: String) : CommandResult
}
