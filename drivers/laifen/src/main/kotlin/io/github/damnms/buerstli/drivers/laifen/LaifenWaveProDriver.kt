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
 * every few seconds and on every change) and telemetry while brushing, so nothing has to be
 * asked for. Exception to ADR-6, decided by the maintainer: it also changes the settings whose
 * command the vendor app's Wave Pro screen sends (see [LaifenWaveProCodec.writableSwitches]) and the
 * brushing time, and reads each change back.
 */
object LaifenWaveProDriver : ToothbrushDriver {
    override val model = BrushModel(brand = "Laifen", name = "Wave Pro (LFTB02)")
    override val supportLevel = SupportLevel.EXPERIMENTAL
    override val changesBrush = true
    override val capabilities = Capabilities(
        modes = emptyList(),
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

    /** Counts status frames, so a write can wait for the next one even if it repeats the last. */
    private val statusCount = MutableStateFlow(0)

    /** The last status payload as it came; the pressure warning is written back from it. */
    @Volatile private var lastStatus: ByteArray? = null

    private val ch = LaifenWaveV1Codec.CHARACTERISTIC

    override suspend fun start() {
        link.enableNotifications(ch)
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
                )
            }
            lastStatus = frame.payload
            statusCount.update { it + 1 }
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
        is BrushCommand.ChangeModeSettings, is BrushCommand.ActivateMode -> CommandResult.Unsupported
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
     * sends its status on every change and every few seconds anyway, so there is nothing to ask.
     */
    private suspend fun writeAndConfirm(frames: List<ByteArray>, applied: (BrushState) -> Boolean): CommandResult =
        try {
            val before = statusCount.value
            frames.forEachIndexed { i, frame ->
                if (i > 0) delay(GAP_MS)
                link.write(ch, frame)
            }
            val confirmed = withTimeoutOrNull(CONFIRM_TIMEOUT_MS) {
                statusCount.first { it > before && applied(_state.value) }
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
