package io.github.damnms.buerstli.drivers.laifen

import io.github.damnms.buerstli.domain.Access
import io.github.damnms.buerstli.domain.Activity
import io.github.damnms.buerstli.domain.Advertisement
import io.github.damnms.buerstli.domain.BrushCommand
import io.github.damnms.buerstli.domain.BrushLink
import io.github.damnms.buerstli.domain.BrushModel
import io.github.damnms.buerstli.domain.BrushSession
import io.github.damnms.buerstli.domain.BrushState
import io.github.damnms.buerstli.domain.Capabilities
import io.github.damnms.buerstli.domain.CommandResult
import io.github.damnms.buerstli.domain.DurationSpec
import io.github.damnms.buerstli.domain.ModeSpec
import io.github.damnms.buerstli.domain.ParameterKind.RANGE
import io.github.damnms.buerstli.domain.ParameterKind.SPEED
import io.github.damnms.buerstli.domain.ParameterKind.STRENGTH
import io.github.damnms.buerstli.domain.ParameterSpec
import io.github.damnms.buerstli.domain.SupportLevel
import io.github.damnms.buerstli.domain.Switch
import io.github.damnms.buerstli.domain.ToothbrushDriver
import io.github.damnms.buerstli.domain.Validation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID

/**
 * Laifen Wave Pro (LFTB02-S). The brush sends its status on its own (right after subscribing,
 * every few seconds and on every change) and telemetry while brushing; only its mode table has
 * to be asked for, as the vendor app does. Exception to ADR-6, decided by the maintainer: it also
 * changes the settings whose command the vendor app's Wave Pro screen sends (see
 * [LaifenWaveProCodec.writableSwitches]), the brushing time and the modes' values, and reads each
 * change back.
 */
object LaifenWaveProDriver : ToothbrushDriver {
    override val model = BrushModel(brand = "Laifen", name = "Wave Pro (LFTB02)")
    override val supportLevel = SupportLevel.EXPERIMENTAL
    override val changesBrush = true
    /** Three modes and high frequency; amplitude, angle and speed 1-10 each, as in the vendor app. */
    private fun mode(index: Int, hf: Boolean = false) = ModeSpec(
        index = index,
        parameters = listOf(STRENGTH, RANGE, SPEED).map { ParameterSpec(it, LaifenWaveProCodec.MODE_VALUES) },
        highFrequency = hf,
        requires = if (hf) Switch.HIGH_FREQUENCY else null,
    )

    override val capabilities = Capabilities(
        modes = listOf(mode(0), mode(1), mode(2), mode(3, hf = true)),
        brushingDuration = DurationSpec(seconds = 60..300, stepSeconds = 30), // as the vendor app offers it
        switches = listOf(
            Switch.REMINDER_30S, Switch.HIGH_FREQUENCY, Switch.FLIGHT_MODE,
            Switch.DEEP_CLEAN, Switch.ANTI_SPLASH, Switch.POWER_RAMP_UP, Switch.SPIN_DRY,
            Switch.PRESSURE_WARNING, Switch.BRISTLE_PROTECTION, Switch.LIFT_TO_WAKE,
        ).associateWith { if (it in LaifenWaveProCodec.writableSwitches) Access.READ_WRITE else Access.READ_ONLY },
    )

    override fun recognizes(advertisement: Advertisement): Boolean =
        advertisement.name?.startsWith("LFTB02") == true

    override fun open(link: BrushLink): BrushSession = LaifenWaveProSession(link, capabilities)
}

internal class LaifenWaveProSession(
    private val link: BrushLink,
    private val capabilities: Capabilities,
) : BrushSession {
    private val _state = MutableStateFlow(BrushState.UNKNOWN)
    override val state: StateFlow<BrushState> = _state.asStateFlow()

    /** Counts status frames and mode tables, so a write can wait for the next one even if it repeats the last. */
    private val updates = MutableStateFlow(0)

    /** The last status payload as it came; the pressure warning is written back from it. */
    @Volatile private var lastStatus: ByteArray? = null

    private val ch = LaifenWaveV1Codec.CHARACTERISTIC

    override suspend fun start() {
        link.enableNotifications(ch)
        link.write(ch, LaifenWaveProCodec.requestModes()) // the modes' values aren't in the status
    }

    override fun onNotification(characteristic: UUID, value: ByteArray) {
        if (characteristic != ch) return
        val frame = LaifenFrame.decode(value) ?: return
        LaifenWaveProCodec.decode(frame)?.let { status ->
            _state.update { old ->
                status.copy(
                    firmwareVersion = old.firmwareVersion,
                    // The status doesn't carry these; the telemetry does, while brushing.
                    brushingSeconds = old.brushingSeconds,
                    pressureHigh = if (status.activity == Activity.BRUSHING) old.pressureHigh else null,
                    modes = old.modes,
                )
            }
            lastStatus = frame.payload
            updates.update { it + 1 }
            return
        }
        LaifenWaveProCodec.decodeModes(frame)?.let { modes ->
            _state.update { it.copy(modes = modes) }
            updates.update { it + 1 }
            return
        }
        LaifenWaveProCodec.decodeVersion(frame)?.let { version ->
            _state.update { it.copy(firmwareVersion = version) }
            return
        }
        LaifenWaveProCodec.decodeTelemetry(frame)?.let { t ->
            _state.update { it.copy(brushingSeconds = t.brushingSeconds, pressureHigh = t.pressureHigh) }
        }
    }

    override suspend fun execute(command: BrushCommand): CommandResult = when (command) {
        is BrushCommand.SetSwitch -> setSwitch(command.switch, command.on)
        is BrushCommand.ChangeBrushingDuration -> changeBrushingDuration(command.seconds)
        is BrushCommand.ChangeModeSettings -> changeModeSettings(command)
        is BrushCommand.ActivateMode -> activateMode(command.modeIndex)
        else -> CommandResult.Unsupported
    }

    /** Null if the mode can be used right now, otherwise why not. */
    private fun unavailable(spec: ModeSpec): CommandResult? =
        spec.requires?.takeIf { _state.value.switches[it] != true }?.let { CommandResult.Unavailable(it) }

    /**
     * The values as the vendor app sends them, then the mode made active (the app's "Save & use"
     * in Bürstli), then the table asked for again: confirmed once it and the status say so.
     */
    private suspend fun changeModeSettings(cmd: BrushCommand.ChangeModeSettings): CommandResult {
        val spec = capabilities.mode(cmd.modeIndex) ?: return CommandResult.UnknownMode(cmd.modeIndex)
        unavailable(spec)?.let { return it }
        val validation = spec.validate(cmd.settings)
        if (validation != Validation.Valid) return CommandResult.Invalid(validation)
        val frames = listOf(
            LaifenWaveProCodec.encodeModeSettings(cmd.modeIndex, cmd.settings),
            LaifenWaveProCodec.encodeSelectMode(cmd.modeIndex),
            LaifenWaveProCodec.requestModes(),
        )
        return writeAndConfirm(frames) { it.modes[cmd.modeIndex] == cmd.settings && it.activeModeIndex == cmd.modeIndex }
    }

    private suspend fun activateMode(index: Int): CommandResult {
        val spec = capabilities.mode(index) ?: return CommandResult.UnknownMode(index)
        unavailable(spec)?.let { return it }
        return writeAndConfirm(listOf(LaifenWaveProCodec.encodeSelectMode(index))) { it.activeModeIndex == index }
    }

    private suspend fun setSwitch(switch: Switch, on: Boolean): CommandResult {
        if (capabilities.switches[switch] != Access.READ_WRITE) return CommandResult.Unsupported
        // Like the vendor app ("Please turn off Deep Clean mode first"): no high frequency during deep clean.
        if (on && switch == Switch.HIGH_FREQUENCY && _state.value.switches[Switch.DEEP_CLEAN] == true) {
            return CommandResult.Blocked(Switch.DEEP_CLEAN)
        }
        val bytes = LaifenWaveProCodec.encodeSwitch(switch, on, lastStatus) ?: return CommandResult.Unsupported
        return writeAndConfirm(listOf(bytes)) { it.switches[switch] == on }
    }

    /** The vendor app sends the time once per mode, so it applies whichever mode is active. */
    private suspend fun changeBrushingDuration(seconds: Int): CommandResult {
        val spec = capabilities.brushingDuration ?: return CommandResult.Unsupported
        val validation = spec.validate(seconds)
        if (validation != Validation.Valid) return CommandResult.Invalid(validation)
        val frames = (0 until LaifenWaveProCodec.MODE_COUNT).map { LaifenWaveProCodec.encodeBrushingDuration(it, seconds) }
        return writeAndConfirm(frames) { it.brushingDurationSeconds == seconds }
    }

    /**
     * Trust, but verify (ADR-2): success only once the brush reports the new values itself. It
     * sends its status on every change and every few seconds anyway; the mode table is asked for.
     */
    private suspend fun writeAndConfirm(frames: List<ByteArray>, applied: (BrushState) -> Boolean): CommandResult =
        try {
            val before = updates.value
            frames.forEachIndexed { i, frame ->
                if (i > 0) delay(GAP_MS)
                link.write(ch, frame)
            }
            val confirmed = withTimeoutOrNull(CONFIRM_TIMEOUT_MS) {
                updates.first { it > before && applied(_state.value) }
            }
            if (confirmed != null) CommandResult.Confirmed else CommandResult.NotApplied
        } catch (e: IOException) {
            CommandResult.Failed(e.message ?: "connection lost")
        }

    private companion object {
        const val GAP_MS = 150L              // between the per-mode writes, as the vendor app does
        const val CONFIRM_TIMEOUT_MS = 8_000L // the status comes on change, at the latest after ~5 s
    }
}
