package io.github.damnms.buerstli.drivers.oralb

import io.github.damnms.buerstli.domain.Activity
import io.github.damnms.buerstli.domain.Advertisement
import io.github.damnms.buerstli.domain.BrushCommand
import io.github.damnms.buerstli.domain.BrushLink
import io.github.damnms.buerstli.domain.BrushModel
import io.github.damnms.buerstli.domain.BrushSession
import io.github.damnms.buerstli.domain.BrushState
import io.github.damnms.buerstli.domain.BrushingRecord
import io.github.damnms.buerstli.domain.Capabilities
import io.github.damnms.buerstli.domain.CommandResult
import io.github.damnms.buerstli.domain.DurationSpec
import io.github.damnms.buerstli.domain.Light
import io.github.damnms.buerstli.domain.ModeName
import io.github.damnms.buerstli.domain.SupportLevel
import io.github.damnms.buerstli.domain.Validation
import io.github.damnms.buerstli.domain.ToothbrushDriver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Oral-B brushes that broadcast their state (iO, Genius, Smart, Pro, Triumph). Listens, and
 * connects only for a moment to read what the brush doesn't broadcast: battery, history, the
 * brush head reminder and the settings below.
 *
 * Exception to ADR-6, decided by the maintainer: it also changes what the official app changes –
 * the modes the button steps through, the area timer (seconds or off), the ring colour, the brush
 * head reminder (how long the head has been in use) and the clock – exactly as the app writes
 * them, and reads each back. Never the resets or debug commands. A setting waits for the next
 * short connection, which the adapter starts at once.
 *
 * Exception to ADR-2, decided by the maintainer: the lights (while charging, rainbow, own ring
 * colour off) are switched as the app switches them, but no brush reports them back – the app
 * only remembers what it sent – so they end as [CommandResult.Sent], never as confirmed.
 */
object OralBPassiveDriver : ToothbrushDriver {
    override val model = BrushModel(brand = "Oral-B", name = "Bluetooth toothbrush")
    override val supportLevel = SupportLevel.EXPERIMENTAL
    override val changesBrush = true
    override val capabilities = Capabilities(
        modes = emptyList(),
        history = SupportLevel.EXPERIMENTAL,
        modeCycle = true,
        sectorSeconds = DurationSpec(seconds = 10..60, stepSeconds = 5), // Bürstli's choice: 40 s to 4 min in 4 areas
        sectorTimerOff = true,
        ringColor = true,
        brushHeadAges = OralBCodec.BRUSH_HEAD_AGES,
        lights = Light.entries.toSet(),
    )
    override val passive = true
    override val connectsBriefly = true

    override fun recognizes(advertisement: Advertisement): Boolean =
        OralBCodec.MANUFACTURER_ID in advertisement.manufacturerData

    override fun open(link: BrushLink): BrushSession = OralBSession()
}

private class OralBSession : BrushSession {
    private val _state = MutableStateFlow(BrushState.UNKNOWN)
    override val state: StateFlow<BrushState> = _state.asStateFlow()

    private var protocol: Int? = null
    private var historyRead = false
    private var brushHeadTried = false
    private var settingsTried = false
    private var clockTried = false
    /** The modes the official app offers for this brush; without them Bürstli doesn't change the modes. */
    private var appChoices: List<ModeName>? = null
    /** Lights the app switches on this brush, by its advertisement. */
    private var advertisedLights: Set<Light> = emptySet()
    /** Areas of the sector timer as the brush reported them. */
    private var sectorAreas: Int? = null
    @Volatile private var brushHeadArrived: CompletableDeferred<Unit>? = null

    /** A setting waiting for the next short connection. */
    private class Pending(val command: BrushCommand, val done: CompletableDeferred<CommandResult> = CompletableDeferred())
    private val pending = ConcurrentLinkedQueue<Pending>()

    override suspend fun start() {}

    override fun onNotification(characteristic: UUID, value: ByteArray) {
        if (characteristic != OralBCodec.BRUSH_HEAD) return
        val p = protocol ?: return
        OralBCodec.brushHead(p, value)?.let { left -> _state.update { it.copy(brushHeadLeft = left) } }
        brushHeadArrived?.complete(Unit)
    }

    override fun onAdvertisement(advertisement: Advertisement) {
        val data = advertisement.manufacturerData[OralBCodec.MANUFACTURER_ID] ?: return
        val decoded = OralBCodec.decode(data) ?: return
        protocol = OralBCodec.protocol(data)
        OralBCodec.modeChoices(data)?.let { appChoices = it }
        advertisedLights = OralBCodec.lights(data)
        val known = _state.value
        _state.value = decoded.copy(
            batteryPercent = known.batteryPercent,
            history = known.history,
            brushHeadLeft = known.brushHeadLeft,
            modeCycle = known.modeCycle,
            modeCycleChoices = choices(known.modeCycle),
            sectorSeconds = known.sectorSeconds,
            ringColor = known.ringColor,
            lights = lights(known.ringColor),
        )
    }

    /** The own ring colour can be switched off only where the brush has a ring colour. */
    private fun lights(ringColor: Int?): Set<Light>? =
        (advertisedLights + if (ringColor != null) setOf(Light.OWN_RING_COLOR) else emptySet()).ifEmpty { null }

    private fun showRingColor(rgb: Int) {
        _state.update { it.copy(ringColor = rgb, lights = lights(rgb)) }
    }

    private val idle get() = _state.value.activity in setOf(Activity.STANDBY, Activity.CHARGING)

    /** Only while idle: a connection doesn't survive the start of brushing. */
    override val wantsPoll: Boolean
        get() = protocol != null && idle &&
            (pending.isNotEmpty() || _state.value.batteryPercent == null || !historyRead)

    override val hasPendingCommands: Boolean get() = pending.isNotEmpty()

    /**
     * Settings first (someone is waiting), then the clock, battery, history, the settings' current
     * values and the brush head reminder. Throws the first failure of what's required, so the
     * adapter may try again for what's missing.
     */
    override suspend fun poll(link: BrushLink) {
        val p = protocol ?: return
        var failure: IOException? = null
        // Without it, newer brushes refuse every write (GATT status 8).
        if (OralBCodec.needsAccessKey(p)) {
            try {
                link.write(OralBCodec.ACCESS_CONTROL, OralBCodec.accessKey())
            } catch (e: IOException) {
                failure = e
            }
        }
        if (failure == null) runPending(link, p)
        if (failure == null && !clockTried) {
            clockTried = true
            setClock(link, p)
        }
        if (_state.value.batteryPercent == null) {
            try {
                OralBCodec.battery(p, link.read(OralBCodec.BATTERY))?.let { level ->
                    _state.update { it.copy(batteryPercent = level) }
                }
            } catch (e: IOException) {
                failure = failure ?: e
            }
        }
        if (!historyRead && failure == null) {
            try {
                val history = readHistory(link, p)
                _state.update { it.copy(history = history) }
                historyRead = true
            } catch (e: IOException) {
                failure = e
            }
        }
        if (!settingsTried) {
            settingsTried = true // optional: not every brush has them
            readSettings(link, p)
        }
        if (!brushHeadTried) {
            brushHeadTried = true // optional: not every brush has it, so one try is enough
            readBrushHead(link, p)
        }
        failure?.let { throw it }
    }

    override suspend fun execute(command: BrushCommand): CommandResult {
        val p = protocol ?: return CommandResult.Failed("the brush wasn't heard yet")
        refuse(command, p)?.let { return it }
        val item = Pending(command)
        pending.add(item)
        val result = withTimeoutOrNull(COMMAND_WAIT_MS) { item.done.await() }
        if (result == null) {
            pending.remove(item)
            return CommandResult.Failed("no short connection: wake the brush up (not brushing) and keep it close")
        }
        return result
    }

    /** Checks before anything is sent; null if the command may go out. */
    private fun refuse(command: BrushCommand, p: Int): CommandResult? {
        val caps = OralBPassiveDriver.capabilities
        val s = _state.value
        return when (command) {
            is BrushCommand.SetModeCycle -> when {
                s.modeCycle == null -> CommandResult.Unsupported
                s.modeCycleChoices?.containsAll(command.modes) != true -> CommandResult.Unsupported
                OralBCodec.encodeModeCycle(p, command.modes) == null -> CommandResult.Unsupported
                else -> null
            }
            is BrushCommand.SetSectorSeconds -> {
                val spec = caps.sectorSeconds ?: return CommandResult.Unsupported
                if (s.sectorSeconds == null) return CommandResult.Unsupported // not read, or areas of different lengths
                if (command.seconds == 0) return null
                spec.validate(command.seconds).takeIf { it != Validation.Valid }?.let { CommandResult.Invalid(it) }
            }
            is BrushCommand.SetRingColor ->
                if (s.ringColor == null || command.rgb !in 0..0xFFFFFF) CommandResult.Unsupported else null
            is BrushCommand.SetBrushHeadAge ->
                if (s.brushHeadLeft == null || command.daysUsed !in caps.brushHeadAges) CommandResult.Unsupported else null
            is BrushCommand.SetLight -> if (s.lights?.contains(command.light) != true) CommandResult.Unsupported else null
            else -> CommandResult.Unsupported
        }
    }

    private suspend fun runPending(link: BrushLink, p: Int) {
        while (true) {
            val item = pending.poll() ?: return
            val result = try {
                apply(link, p, item.command)
            } catch (e: IOException) {
                CommandResult.Failed(e.message ?: "connection lost")
            }
            item.done.complete(result)
        }
    }

    /** As the official app: announce on FF21, write the value, then read it back (ADR-2). */
    private suspend fun apply(link: BrushLink, p: Int, command: BrushCommand): CommandResult {
        when (command) {
            is BrushCommand.SetModeCycle -> {
                val bytes = OralBCodec.encodeModeCycle(p, command.modes) ?: return CommandResult.Unsupported
                link.write(OralBCodec.CONFIGURE, OralBCodec.announce(p, OralBCodec.Setting.MODE_CYCLE))
                link.write(OralBCodec.MODE_CYCLE, bytes)
                val back = OralBCodec.modeCycle(p, link.read(OralBCodec.MODE_CYCLE))
                back?.let { showModeCycle(it) }
                return if (back == command.modes) CommandResult.Confirmed else CommandResult.NotApplied
            }
            is BrushCommand.SetSectorSeconds -> {
                val areas = if (command.seconds == 0) 0 else sectorAreas ?: OralBCodec.SECTOR_AREAS_DEFAULT
                val value = if (areas == 0) OralBCodec.SECTOR_TIMER_OFF else OralBCodec.encodeSectorTimer(command.seconds, areas)
                link.write(OralBCodec.CONFIGURE, OralBCodec.announce(p, OralBCodec.Setting.SECTOR_TIMER))
                link.write(OralBCodec.SECTOR_TIMER, value)
                val back = OralBCodec.sectorTimer(link.read(OralBCodec.SECTOR_TIMER))
                showSectorTimer(back)
                return if (back == List(areas) { command.seconds }) CommandResult.Confirmed else CommandResult.NotApplied
            }
            is BrushCommand.SetRingColor -> {
                link.write(OralBCodec.CONFIGURE, OralBCodec.announce(p, OralBCodec.Setting.RING_COLOR))
                link.write(OralBCodec.RING_COLOR, OralBCodec.encodeRingColor(command.rgb))
                link.write(OralBCodec.CONFIGURE, OralBCodec.RING_COLOR_ON)
                val back = OralBCodec.ringColor(link.read(OralBCodec.RING_COLOR))
                back?.let { showRingColor(it) }
                return if (back == command.rgb) CommandResult.Confirmed else CommandResult.NotApplied
            }
            is BrushCommand.SetBrushHeadAge -> {
                link.write(OralBCodec.CONFIGURE, OralBCodec.announce(p, OralBCodec.Setting.BRUSH_HEAD))
                link.write(OralBCodec.BRUSH_HEAD, OralBCodec.encodeBrushHead(p, command.daysUsed))
                val back = OralBCodec.brushHead(p, link.read(OralBCodec.BRUSH_HEAD))
                back?.let { left -> _state.update { it.copy(brushHeadLeft = left) } }
                val days = OralBCodec.BRUSH_HEAD_DAYS - command.daysUsed
                return if (back?.days == days) CommandResult.Confirmed else CommandResult.NotApplied
            }
            is BrushCommand.SetLight -> {
                link.write(OralBCodec.CONFIGURE, OralBCodec.light(command.light, command.on))
                return CommandResult.Sent // exception to ADR-2: the brush doesn't report it
            }
            else -> return CommandResult.Unsupported
        }
    }

    /** Sets the brush's clock from the phone, as the app does: only where the brush has one. */
    private suspend fun setClock(link: BrushLink, p: Int) {
        try {
            link.read(OralBCodec.CLOCK) // brushes without a clock end here
            val now = Instant.now()
            val offsetMinutes = ZoneId.systemDefault().rules.getOffset(now).totalSeconds / 60
            link.write(OralBCodec.CONFIGURE, OralBCodec.announce(p, OralBCodec.Setting.CLOCK))
            link.write(OralBCodec.CLOCK, OralBCodec.clock(now))
            link.write(OralBCodec.TIME_ZONE, OralBCodec.timeZone(offsetMinutes))
        } catch (_: IOException) {
            // No clock, or it didn't take it: the history just shows no dates.
        }
    }

    /** Current values of the settings, each optional. */
    private suspend fun readSettings(link: BrushLink, p: Int) {
        try {
            OralBCodec.modeCycle(p, link.read(OralBCodec.MODE_CYCLE))?.let { showModeCycle(it) }
        } catch (_: IOException) {
        }
        try {
            showSectorTimer(OralBCodec.sectorTimer(link.read(OralBCodec.SECTOR_TIMER)))
        } catch (_: IOException) {
        }
        try {
            OralBCodec.ringColor(link.read(OralBCodec.RING_COLOR))?.let { showRingColor(it) }
        } catch (_: IOException) {
        }
    }

    /** The choices are every mode seen in the brush's cycle, so a removed one can come back. */
    private fun showModeCycle(modes: List<ModeName>) {
        _state.update { it.copy(modeCycle = modes, modeCycleChoices = choices(modes)) }
    }

    /**
     * What the user may put on the button: the app's list for the brush, plus whatever is on it now.
     * Without the app's list nothing: a mode taken out could never be put back
     * once Bürstli reconnects (seen on an iO6, 0.20.0).
     */
    private fun choices(cycle: List<ModeName>?): List<ModeName>? {
        val app = appChoices ?: return null
        return (app + (cycle ?: emptyList())).distinct()
    }

    /**
     * Shown only while every area has the same time; that's the one value Bürstli offers. No areas
     * is "off" (0); the area count is kept from before, for switching it back on.
     */
    private fun showSectorTimer(seconds: List<Int>?) {
        if (seconds == null) {
            _state.update { it.copy(sectorSeconds = null) }
            return
        }
        if (seconds.isNotEmpty()) sectorAreas = seconds.size
        _state.update { it.copy(sectorSeconds = if (seconds.isEmpty()) 0 else seconds.distinct().singleOrNull()) }
    }

    /**
     * Read it (a real iO6 answered the read, but sent no notification within the wait); if that
     * gives nothing, subscribe and wait a moment, as before.
     */
    private suspend fun readBrushHead(link: BrushLink, protocol: Int) {
        val read = try {
            OralBCodec.brushHead(protocol, link.read(OralBCodec.BRUSH_HEAD))
        } catch (_: IOException) {
            null
        }
        if (read != null) {
            _state.update { it.copy(brushHeadLeft = read) }
            return
        }
        val arrived = CompletableDeferred<Unit>()
        brushHeadArrived = arrived
        try {
            link.enableNotifications(OralBCodec.BRUSH_HEAD)
            withTimeoutOrNull(BRUSH_HEAD_WAIT_MS) { arrived.await() }
        } catch (_: IOException) {
            // No reminder on this brush.
        } finally {
            brushHeadArrived = null
        }
    }

    /** Newest first, until the brush has no more. A failure after the first session keeps what came. */
    private suspend fun readHistory(link: BrushLink, protocol: Int): List<BrushingRecord> {
        val history = mutableListOf<BrushingRecord>()
        for (index in 0 until OralBCodec.MAX_SESSIONS) {
            val record = try {
                link.write(OralBCodec.CONFIGURE, OralBCodec.selectSession(index))
                OralBCodec.session(protocol, link.read(OralBCodec.SESSION_DATA))
            } catch (e: IOException) {
                if (index == 0) throw e
                null
            } ?: break
            history += record
        }
        return history
    }

    private companion object {
        const val BRUSH_HEAD_WAIT_MS = 3_000L
        /** How long a setting waits for a short connection before giving up. */
        const val COMMAND_WAIT_MS = 120_000L
    }
}
