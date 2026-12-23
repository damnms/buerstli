package io.github.damnms.buerstli

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.damnms.buerstli.ble.BleConnector
import io.github.damnms.buerstli.ble.Connection
import io.github.damnms.buerstli.capture.BrushRecorder
import io.github.damnms.buerstli.capture.CaptureState
import io.github.damnms.buerstli.domain.BrushCommand
import io.github.damnms.buerstli.domain.BrushState
import io.github.damnms.buerstli.domain.CommandResult
import io.github.damnms.buerstli.domain.KeySpec
import io.github.damnms.buerstli.domain.Light
import io.github.damnms.buerstli.domain.ModeName
import io.github.damnms.buerstli.domain.ParameterKind
import io.github.damnms.buerstli.domain.Switch
import io.github.damnms.buerstli.domain.ToothbrushDriver
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface SaveStatus {
    data object Saving : SaveStatus
    data class Done(val result: CommandResult) : SaveStatus
}

class BrushViewModel(app: Application) : AndroidViewModel(app) {

    val diagnostics = Diagnostics()
    private val connector = BleConnector(app, Drivers.registry, viewModelScope, diagnostics)
    val connection: StateFlow<Connection> = connector.state

    private val keys = BrushKeys(app)

    init {
        // A brush that needs a key gets the stored one as soon as Bürstli listens to it.
        viewModelScope.launch {
            connection.collect { c ->
                if (c !is Connection.Connected) return@collect
                if (c.driver.key != null) c.session.setKey(keys.load(c.device.address, BrushKeys.Slot.MAIN))
                if (c.driver.optionalKey != null) {
                    c.session.setOptionalKey(keys.load(c.device.address, BrushKeys.Slot.OPTIONAL))
                }
            }
        }
    }

    /** False if [text] isn't a key of the right length; then nothing is stored. */
    fun saveKey(slot: BrushKeys.Slot, text: String): Boolean {
        val c = connection.value as? Connection.Connected ?: return false
        val spec = c.driver.keySpec(slot) ?: return false
        val key = BrushKeys.parse(text, spec.bytes) ?: return false
        keys.save(c.device.address, slot, key)
        diagnostics.log("key saved (${spec.bytes} bytes)") // never the key itself
        c.applyKey(slot, key)
        return true
    }

    /** Deletes a stored key of the connected brush. */
    fun forgetKey(slot: BrushKeys.Slot) {
        val c = connection.value as? Connection.Connected ?: return
        val spec = c.driver.keySpec(slot) ?: return
        keys.remove(c.device.address, slot)
        diagnostics.log("key removed (${spec.bytes} bytes)")
        c.applyKey(slot, null)
    }

    private fun ToothbrushDriver.keySpec(slot: BrushKeys.Slot): KeySpec? = when (slot) {
        BrushKeys.Slot.MAIN -> key
        BrushKeys.Slot.OPTIONAL -> optionalKey
    }

    private fun Connection.Connected.applyKey(slot: BrushKeys.Slot, key: ByteArray?) = when (slot) {
        BrushKeys.Slot.MAIN -> {
            session.setKey(key)
            connector.keyChanged()
        }
        BrushKeys.Slot.OPTIONAL -> session.setOptionalKey(key)
    }

    private val recorder = BrushRecorder(app, viewModelScope, diagnostics)
    val capture: StateFlow<CaptureState> = recorder.state

    fun startCapture(untilStopped: Boolean) {
        val found = connection.value as? Connection.FoundUnsupported ?: return
        recorder.start(found.device, found.name, found.brand, untilStopped)
    }

    /** For brushes with a driver: a report helps when an experimental driver shows nonsense. */
    fun captureConnected(untilStopped: Boolean) {
        val c = connection.value as? Connection.Connected ?: return
        connector.disconnect()
        recorder.start(c.device, c.name, "${c.driver.model.brand} ${c.driver.model.name}", untilStopped)
    }

    private val nearbyScanner = io.github.damnms.buerstli.ble.NearbyScanner(app, viewModelScope, diagnostics)
    val nearby: StateFlow<List<Nearby>?> = nearbyScanner.list

    fun openPicker() {
        connector.reset()
        nearbyScanner.start()
    }

    fun closePicker() = nearbyScanner.stop()

    fun pick(device: Nearby) {
        val bt = nearbyScanner.device(device.address)
        nearbyScanner.stop()
        if (bt != null) connector.offerReport(bt, device.name)
    }

    fun finishRecording() = recorder.finishRecording()

    fun finishCapture() {
        recorder.stop()
        connector.reset()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val brushState: StateFlow<BrushState?> = connection
        .flatMapLatest { c ->
            when (c) {
                is Connection.Connected -> c.session.state
                is Connection.Disconnected -> flowOf(c.lastState)
                else -> flowOf(null)
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _drafts = MutableStateFlow(Drafts())
    val drafts: StateFlow<Drafts> = _drafts.asStateFlow()

    private val _saveStatus = MutableStateFlow<Map<Int, SaveStatus>>(emptyMap())
    val saveStatus: StateFlow<Map<Int, SaveStatus>> = _saveStatus.asStateFlow()

    /** Unsaved brushing duration in seconds, null = no edit. */
    private val _durationDraft = MutableStateFlow<Int?>(null)
    val durationDraft: StateFlow<Int?> = _durationDraft.asStateFlow()

    private val _durationSave = MutableStateFlow<SaveStatus?>(null)
    val durationSave: StateFlow<SaveStatus?> = _durationSave.asStateFlow()

    private val _switchSave = MutableStateFlow<Map<Switch, SaveStatus>>(emptyMap())
    val switchSave: StateFlow<Map<Switch, SaveStatus>> = _switchSave.asStateFlow()

    /** Save status of the other settings (mode cycle, area timer, ring colour, brush head), by [Setting]. */
    private val _settingSave = MutableStateFlow<Map<Setting, SaveStatus>>(emptyMap())
    val settingSave: StateFlow<Map<Setting, SaveStatus>> = _settingSave.asStateFlow()

    /** Unsaved seconds per mouth area, null = no edit. */
    private val _sectorDraft = MutableStateFlow<Int?>(null)
    val sectorDraft: StateFlow<Int?> = _sectorDraft.asStateFlow()

    fun find() = connector.find()

    private fun runSetting(setting: Setting, command: BrushCommand, onConfirmed: () -> Unit = {}) {
        val connected = connection.value as? Connection.Connected ?: return
        _settingSave.update { it + (setting to SaveStatus.Saving) }
        viewModelScope.launch {
            diagnostics.log("$setting: $command")
            val result = connected.session.execute(command)
            diagnostics.log("$setting: $result")
            if (result == CommandResult.Confirmed) onConfirmed()
            _settingSave.update { it + (setting to SaveStatus.Done(result)) }
        }
    }

    fun setModeCycle(modes: List<ModeName>) = runSetting(Setting.MODE_CYCLE, BrushCommand.SetModeCycle(modes))

    fun editSector(seconds: Int) {
        _sectorDraft.value = if (seconds == brushState.value?.sectorSeconds) null else seconds
        _settingSave.update { it - Setting.SECTOR_TIMER }
    }

    fun discardSector() {
        _sectorDraft.value = null
        _settingSave.update { it - Setting.SECTOR_TIMER }
    }

    fun saveSector() {
        val seconds = _sectorDraft.value ?: return
        runSetting(Setting.SECTOR_TIMER, BrushCommand.SetSectorSeconds(seconds)) { _sectorDraft.value = null }
    }

    fun setRingColor(rgb: Int) = runSetting(Setting.RING_COLOR, BrushCommand.SetRingColor(rgb))

    fun setBrushHeadAge(daysUsed: Int) = runSetting(Setting.BRUSH_HEAD, BrushCommand.SetBrushHeadAge(daysUsed))

    /** The area timer off (0) or back on with the app's 30 s per area. */
    fun setSectorOn(on: Boolean) {
        _sectorDraft.value = null
        runSetting(Setting.SECTOR_TIMER, BrushCommand.SetSectorSeconds(if (on) SECTOR_ON_SECONDS else 0))
    }

    fun setLight(light: Light, on: Boolean) = runSetting(Setting.of(light), BrushCommand.SetLight(light, on))

    /** Switches apply at once: a toggle with a separate save button would be silly. */
    fun setSwitch(switch: Switch, on: Boolean) {
        val connected = connection.value as? Connection.Connected ?: return
        _switchSave.update { it + (switch to SaveStatus.Saving) }
        viewModelScope.launch {
            diagnostics.log("set $switch: $on")
            val result = connected.session.execute(BrushCommand.SetSwitch(switch, on))
            diagnostics.log("set $switch: $result")
            _switchSave.update { it + (switch to SaveStatus.Done(result)) }
        }
    }

    fun editDuration(seconds: Int) {
        val onBrush = brushState.value?.brushingDurationSeconds
        _durationDraft.value = if (seconds == onBrush) null else seconds
        _durationSave.value = null
    }

    fun discardDuration() {
        _durationDraft.value = null
        _durationSave.value = null
    }

    fun saveDuration() {
        val connected = connection.value as? Connection.Connected ?: return
        val seconds = _durationDraft.value ?: return
        _durationSave.value = SaveStatus.Saving
        viewModelScope.launch {
            diagnostics.log("save brushing time: $seconds s")
            val result = connected.session.execute(BrushCommand.ChangeBrushingDuration(seconds))
            diagnostics.log("save brushing time: $result")
            if (result == CommandResult.Confirmed) _durationDraft.value = null
            _durationSave.value = SaveStatus.Done(result)
        }
    }
    fun disconnect() = connector.disconnect()

    fun edit(mode: Int, kind: ParameterKind, value: Int) {
        val onBrush = brushState.value?.modes?.get(mode) ?: return
        _drafts.update { it.edit(mode, onBrush, kind, value) }
        _saveStatus.update { it - mode }
    }

    fun activateMode(mode: Int) {
        val connected = connection.value as? Connection.Connected ?: return
        _saveStatus.update { it + (mode to SaveStatus.Saving) }
        viewModelScope.launch {
            diagnostics.log("use mode ${mode + 1}")
            val result = connected.session.execute(BrushCommand.ActivateMode(mode))
            diagnostics.log("use mode ${mode + 1}: $result")
            _saveStatus.update { it + (mode to SaveStatus.Done(result)) }
        }
    }

    fun discard(mode: Int) {
        _drafts.update { it.clear(mode) }
        _saveStatus.update { it - mode }
    }

    fun save(mode: Int) {
        val connected = connection.value as? Connection.Connected ?: return
        val settings = _drafts.value.current(mode, null) ?: return
        _saveStatus.update { it + (mode to SaveStatus.Saving) }
        viewModelScope.launch {
            diagnostics.log("save mode ${mode + 1}: ${settings.values}")
            val result = connected.session.execute(BrushCommand.ChangeModeSettings(mode, settings))
            diagnostics.log("save mode ${mode + 1}: $result")
            if (result == CommandResult.Confirmed) _drafts.update { it.clear(mode) }
            _saveStatus.update { it + (mode to SaveStatus.Done(result)) }
        }
    }

    override fun onCleared() {
        nearbyScanner.stop()
        recorder.stop()
        connector.close()
    }
}

/** The settings that aren't switches, modes or the brushing time. */
enum class Setting {
    MODE_CYCLE, SECTOR_TIMER, RING_COLOR, BRUSH_HEAD, LIGHT_CHARGING, LIGHT_RAINBOW, LIGHT_OWN_COLOR;

    companion object {
        fun of(light: Light) = when (light) {
            Light.CHARGING -> LIGHT_CHARGING
            Light.RAINBOW -> LIGHT_RAINBOW
            Light.OWN_RING_COLOR -> LIGHT_OWN_COLOR
        }
    }
}

/** Seconds per area when the area timer comes back on: the official app's preset. */
private const val SECTOR_ON_SECONDS = 30
