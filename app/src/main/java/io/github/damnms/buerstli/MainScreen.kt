package io.github.damnms.buerstli

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch as SwitchControl
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import android.content.ClipData
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.toClipEntry
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.damnms.buerstli.ble.Connection
import io.github.damnms.buerstli.domain.BrushState
import io.github.damnms.buerstli.domain.CommandResult
import io.github.damnms.buerstli.domain.KeyKind
import io.github.damnms.buerstli.domain.KeySpec
import io.github.damnms.buerstli.domain.KeyStatus
import io.github.damnms.buerstli.domain.Light
import io.github.damnms.buerstli.domain.ModeSpec
import io.github.damnms.buerstli.domain.ParameterKind
import io.github.damnms.buerstli.domain.Access
import io.github.damnms.buerstli.domain.SupportLevel
import io.github.damnms.buerstli.domain.Switch
import io.github.damnms.buerstli.domain.ToothbrushDriver
import kotlin.math.roundToInt

class Actions(
    val requestPermission: () -> Unit,
    val find: () -> Unit,
    val disconnect: () -> Unit,
    val edit: (mode: Int, kind: ParameterKind, value: Int) -> Unit,
    val save: (mode: Int) -> Unit,
    val discard: (mode: Int) -> Unit,
    val activateMode: (mode: Int) -> Unit,
    val editDuration: (seconds: Int) -> Unit,
    val saveDuration: () -> Unit,
    val discardDuration: () -> Unit,
    val setSwitch: (Switch, Boolean) -> Unit,
    val setModeCycle: (List<io.github.damnms.buerstli.domain.ModeName>) -> Unit,
    val editSector: (seconds: Int) -> Unit,
    val saveSector: () -> Unit,
    val discardSector: () -> Unit,
    val setRingColor: (rgb: Int) -> Unit,
    val setBrushHeadAge: (daysUsed: Int) -> Unit,
    val setSectorOn: (Boolean) -> Unit,
    val setLight: (Light, Boolean) -> Unit,
    val startCapture: (untilStopped: Boolean) -> Unit,
    val finishCapture: () -> Unit,
    val finishRecording: () -> Unit,
    val captureConnected: (untilStopped: Boolean) -> Unit,
    val openPicker: () -> Unit,
    val closePicker: () -> Unit,
    val pick: (Nearby) -> Unit,
    /** False if the text isn't a valid key. */
    val saveKey: (BrushKeys.Slot, String) -> Boolean,
    val forgetKey: (BrushKeys.Slot) -> Unit,
)

class DurationUi(val draft: Int?, val save: SaveStatus?)

class SettingsUi(val save: Map<Setting, SaveStatus>, val sectorDraft: Int?)

@Composable
fun MainScreen(
    connection: Connection,
    brushState: BrushState?,
    drafts: Drafts,
    saveStatus: Map<Int, SaveStatus>,
    duration: DurationUi,
    switchSave: Map<Switch, SaveStatus>,
    settings: SettingsUi,
    capture: io.github.damnms.buerstli.capture.CaptureState,
    nearby: List<Nearby>?,
    logLines: List<String>,
    permissionGranted: Boolean,
    permissionDenied: Boolean,
    actions: Actions,
) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Header()
            if (!permissionGranted) {
                PermissionCard(permissionDenied, actions.requestPermission)
            } else {
                if (nearby != null && capture is io.github.damnms.buerstli.capture.CaptureState.Idle) {
                    PickerContent(nearby, actions)
                } else {
                    ConnectionContent(connection, brushState, drafts, saveStatus, duration, switchSave, settings, capture, actions)
                }
            }
            if (logLines.isNotEmpty()) LogCard(logLines)
            Spacer(Modifier.height(8.dp))
            Footer()
        }
    }
}

@Composable
private fun Header() {
    Column {
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(stringResource(R.string.tagline), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun PermissionCard(denied: Boolean, onRequest: () -> Unit) {
    InfoCard {
        Text(stringResource(R.string.permission_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) R.string.permission_text
                else R.string.permission_text_legacy,
            ),
        )
        if (denied) Text(stringResource(R.string.permission_denied), color = MaterialTheme.colorScheme.error)
        Button(onClick = onRequest) { Text(stringResource(R.string.grant)) }
    }
}

@Composable
private fun ConnectionContent(
    connection: Connection,
    brushState: BrushState?,
    drafts: Drafts,
    saveStatus: Map<Int, SaveStatus>,
    duration: DurationUi,
    switchSave: Map<Switch, SaveStatus>,
    settings: SettingsUi,
    capture: io.github.damnms.buerstli.capture.CaptureState,
    actions: Actions,
) {
    // A running or finished report takes over the screen, whatever the connection does meanwhile.
    val captureBrand = when (capture) {
        is io.github.damnms.buerstli.capture.CaptureState.Running -> capture.brand
        is io.github.damnms.buerstli.capture.CaptureState.Done -> capture.report.brand
        is io.github.damnms.buerstli.capture.CaptureState.Failed -> capture.brand
        io.github.damnms.buerstli.capture.CaptureState.Idle -> null
    }
    if (captureBrand != null) {
        CaptureContent(captureBrand, capture, actions)
        return
    }
    when (connection) {
        is Connection.FoundUnsupported -> CaptureContent(connection.brand, capture, actions)
        Connection.Idle -> {
            FindButton(actions.find)
            TextButton(onClick = actions.openPicker, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.picker_open))
            }
        }
        Connection.Scanning -> Busy(stringResource(R.string.scanning), stringResource(R.string.scanning_hint))
        is Connection.Connecting -> Busy(
            stringResource(R.string.connecting, connection.name),
            stringResource(R.string.connecting_hint) +
                if (connection.driver.mayNeedPairing) "\n\n" + stringResource(R.string.capture_pairing_hint) else "",
        )
        is Connection.Connected -> {
            BrushHeader(connection.name, connection.driver)
            val keyStatus = brushState?.keyStatus
            connection.driver.key?.let { spec ->
                when (keyStatus) {
                    KeyStatus.MISSING, KeyStatus.WRONG -> KeyCard(spec, keyStatus, BrushKeys.Slot.MAIN, actions)
                    KeyStatus.OK -> KeyStoredCard(stringResource(R.string.key_stored), BrushKeys.Slot.MAIN, actions)
                    null -> {}
                }
            }
            connection.driver.optionalKey?.let { spec ->
                when (val status = brushState?.optionalKeyStatus) {
                    KeyStatus.MISSING, KeyStatus.WRONG -> KeyCard(spec, status, BrushKeys.Slot.OPTIONAL, actions)
                    KeyStatus.OK -> KeyStoredCard(stringResource(R.string.key_optional_stored), BrushKeys.Slot.OPTIONAL, actions)
                    null -> KeyStoredCard(stringResource(R.string.key_optional_waiting), BrushKeys.Slot.OPTIONAL, actions)
                }
            }
            if (connection.driver.supportLevel == SupportLevel.EXPERIMENTAL) ExperimentalNote(connection.driver, actions)
            if (brushState == null) {
                Busy(stringResource(R.string.waiting_for_status), null)
            } else {
                BrushView(connection.driver, brushState, drafts, saveStatus, duration, switchSave, settings, editable = true, actions)
            }
            OutlinedButton(onClick = actions.disconnect) { Text(stringResource(R.string.disconnect)) }
            // Experimental brushes already offer the report in their note above.
            if (connection.driver.supportLevel != SupportLevel.EXPERIMENTAL) {
                TextButton(onClick = { actions.captureConnected(false) }) { Text(stringResource(R.string.capture_this_brush)) }
                TextButton(onClick = { actions.captureConnected(true) }) { Text(stringResource(R.string.capture_until_stopped)) }
            }
        }
        is Connection.Disconnected -> {
            Message(
                stringResource(R.string.disconnected),
                stringResource(R.string.drafts_kept),
                stringResource(R.string.try_again),
                actions.find,
            )
            brushState?.let { BrushView(connection.driver, it, drafts, saveStatus, duration, switchSave, settings, editable = false, actions) }
        }
        Connection.NotFound -> {
            Message(
                stringResource(R.string.not_found),
                stringResource(R.string.not_found_hint),
                stringResource(R.string.try_again),
                actions.find,
            )
            TextButton(onClick = actions.openPicker, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.picker_open))
            }
        }
        Connection.BluetoothOff -> Message(stringResource(R.string.bluetooth_off), null, stringResource(R.string.try_again), actions.find)
        Connection.NoBluetooth -> Message(stringResource(R.string.no_bluetooth), null, null, null)
        is Connection.Unsupported -> Message(
            stringResource(R.string.unsupported, connection.name), null, stringResource(R.string.try_again), actions.find,
        )
        is Connection.Failed -> Message(
            stringResource(R.string.error, connection.reason), null, stringResource(R.string.try_again), actions.find,
        )
    }
}

@Composable
private fun BrushHeader(name: String, driver: ToothbrushDriver) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text("${driver.model.brand} ${driver.model.name}", style = MaterialTheme.typography.titleMedium)
            Text(name, style = MaterialTheme.typography.bodySmall)
        }
        AssistChip(
            onClick = {},
            label = {
                Text(
                    stringResource(
                        if (driver.supportLevel == SupportLevel.VERIFIED) R.string.verified else R.string.experimental,
                    ),
                )
            },
        )
    }
}

@Composable
private fun BrushView(
    driver: ToothbrushDriver,
    state: BrushState,
    drafts: Drafts,
    saveStatus: Map<Int, SaveStatus>,
    duration: DurationUi,
    switchSave: Map<Switch, SaveStatus>,
    settings: SettingsUi,
    editable: Boolean,
    actions: Actions,
) {
    val switches = driver.capabilities.switches
    if (state.batteryPercent != null || Switch.MOTOR in switches) InfoCard {
        state.batteryPercent?.let { battery ->
            Text(stringResource(R.string.battery), style = MaterialTheme.typography.labelLarge)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LinearProgressIndicator(progress = { battery / 100f }, modifier = Modifier.weight(1f).height(10.dp))
                Text("$battery %", fontWeight = FontWeight.Bold)
            }
        }
        if (Switch.MOTOR in switches) {
            state.switches[Switch.MOTOR]?.let { running ->
                MotorButton(running, switches[Switch.MOTOR] == Access.READ_WRITE && editable, switchSave[Switch.MOTOR], actions)
            }
        }
    }
    InfoReadings(state, showTargetDuration = driver.capabilities.brushingDuration == null)
    // Every on/off setting the driver reports, in a stable order; the motor has its own button.
    val toggles = Switch.entries
        .filter { it != Switch.MOTOR && it in switches && state.switches[it] != null }
    if (toggles.isNotEmpty()) {
        InfoCard {
            toggles.forEach { sw ->
                SwitchRow(
                    switch = sw,
                    on = state.switches.getValue(sw),
                    writable = switches[sw] == Access.READ_WRITE,
                    editable = editable,
                    status = switchSave[sw],
                    actions = actions,
                )
            }
        }
    }
    val durationSpec = driver.capabilities.brushingDuration
    val onBrushDuration = state.brushingDurationSeconds
    if (durationSpec != null && onBrushDuration != null) {
        DurationCard(durationSpec, onBrushDuration, duration, editable, actions)
    }
    driver.capabilities.modes.forEach { spec ->
        ModeCard(
            spec = spec,
            active = spec.index == state.activeModeIndex,
            unused = spec.requires != null && state.switches[spec.requires] != true,
            onBrush = state.modes[spec.index],
            drafts = drafts,
            status = saveStatus[spec.index],
            editable = editable,
            actions = actions,
        )
    }
    OtherSettings(driver.capabilities, state, settings, editable, actions)
    driver.capabilities.history?.let { level ->
        HistoryCard(state.history, experimental = level == SupportLevel.EXPERIMENTAL)
    }
}

@Composable
private fun HistoryCard(history: List<io.github.damnms.buerstli.domain.BrushingRecord>, experimental: Boolean) {
    fun time(s: Int) = "%d:%02d".format(s / 60, s % 60)
    val dateFormat = java.time.format.DateTimeFormatter
        .ofLocalizedDateTime(java.time.format.FormatStyle.SHORT)
        .withZone(java.time.ZoneId.systemDefault())
    InfoCard {
        Text(stringResource(R.string.history), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.history_hint), style = MaterialTheme.typography.bodySmall)
        if (experimental) {
            Text(stringResource(R.string.history_experimental), style = MaterialTheme.typography.bodySmall)
        }
        if (history.isEmpty()) {
            Text(stringResource(R.string.history_empty), style = MaterialTheme.typography.bodyMedium)
        }
        history.forEach { r ->
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        listOfNotNull(
                            r.startedAt?.let { dateFormat.format(it) } ?: stringResource(R.string.history_number, r.number),
                            r.modeName?.let { modeLabel(it) },
                        ).joinToString(" · "),
                    )
                    Text(
                        r.targetSeconds?.let { stringResource(R.string.history_time_of, time(r.brushedSeconds), time(it)) }
                            ?: time(r.brushedSeconds),
                        fontWeight = FontWeight.Bold,
                    )
                }
                r.highPressureSeconds?.takeIf { it > 0 }?.let {
                    Text(stringResource(R.string.history_pressure, it), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun ModeCard(
    spec: ModeSpec,
    active: Boolean,
    unused: Boolean,
    onBrush: io.github.damnms.buerstli.domain.ModeSettings?,
    drafts: Drafts,
    status: SaveStatus?,
    editable: Boolean,
    actions: Actions,
) {
    val shown = drafts.current(spec.index, onBrush) ?: return
    val dirty = drafts.isDirty(spec.index, onBrush)
    val saving = status is SaveStatus.Saving

    Card(
        colors = if (active) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        else CardDefaults.cardColors(),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(
                    spec.name?.let { modeLabel(it) }
                        ?: if (spec.highFrequency) stringResource(R.string.mode_hf, spec.index + 1)
                        else stringResource(R.string.mode_n, spec.index + 1),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (active) {
                    Text(stringResource(R.string.active), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                }
            }
            if (unused) Text(stringResource(R.string.mode_hf_off_hint), style = MaterialTheme.typography.bodySmall)
            // Intensity only where the brush reports it: Sonicare, for the active mode.
            spec.parameters.filter { it.kind != ParameterKind.INTENSITY || shown[it.kind] != null }.forEach { p ->
                val value = shown[p.kind] ?: p.range.first
                Text("${stringResource(labelOf(p.kind))}: ${valueLabel(p.kind, value)}", style = MaterialTheme.typography.bodyMedium)
                ValueSlider(
                    value = value.toFloat(),
                    onValueChange = { actions.edit(spec.index, p.kind, it.roundToInt()) },
                    valueRange = p.range.first.toFloat()..p.range.last.toFloat(),
                    steps = (p.range.last - p.range.first - 1).coerceAtLeast(0),
                    enabled = editable && !saving && !unused,
                )
            }
            if (!active && !dirty && editable && !unused) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { actions.activateMode(spec.index) }, enabled = !saving) {
                        Text(stringResource(R.string.mode_use))
                    }
                    if (saving) CircularProgressIndicator(Modifier.size(20.dp))
                }
            }
            if (dirty && editable && !unused) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { actions.save(spec.index) }, enabled = !saving) { Text(stringResource(R.string.save_and_use)) }
                    TextButton(onClick = { actions.discard(spec.index) }, enabled = !saving) { Text(stringResource(R.string.discard)) }
                    if (saving) CircularProgressIndicator(Modifier.size(20.dp))
                }
            }
            (status as? SaveStatus.Done)?.let { SaveResult(it.result) }
        }
    }
}

@Composable
private fun DurationCard(
    spec: io.github.damnms.buerstli.domain.DurationSpec,
    onBrush: Int,
    ui: DurationUi,
    editable: Boolean,
    actions: Actions,
) {
    val shown = ui.draft ?: onBrush
    val saving = ui.save is SaveStatus.Saving
    InfoCard {
        Text(stringResource(R.string.duration_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.duration_value, shown / 60, shown % 60),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        ValueSlider(
            value = shown.toFloat(),
            onValueChange = {
                val snapped = spec.seconds.first +
                    ((it - spec.seconds.first) / spec.stepSeconds).roundToInt() * spec.stepSeconds
                actions.editDuration(snapped)
            },
            valueRange = spec.seconds.first.toFloat()..spec.seconds.last.toFloat(),
            steps = ((spec.seconds.last - spec.seconds.first) / spec.stepSeconds - 1).coerceAtLeast(0),
            enabled = editable && !saving,
        )
        Text(stringResource(R.string.duration_hint), style = MaterialTheme.typography.bodySmall)
        if (ui.draft != null && editable) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = actions.saveDuration, enabled = !saving) { Text(stringResource(R.string.save)) }
                TextButton(onClick = actions.discardDuration, enabled = !saving) { Text(stringResource(R.string.discard)) }
                if (saving) CircularProgressIndicator(Modifier.size(20.dp))
            }
        }
        (ui.save as? SaveStatus.Done)?.let { SaveResult(it.result) }
    }
}

/** Colours offered for the light ring; the last but one is the orange the iO6 came with. */
private val RING_COLORS = listOf(
    0xFFFFFF, 0xFF0000, 0xFF6400, 0xFFC800, 0x00FF00,
    0x00FFC8, 0x0064FF, 0x0000FF, 0x9600FF, 0xFF0096,
)

/** Settings beyond switches, modes and brushing time; each card shows once the brush reported its value. */
@Composable
private fun OtherSettings(
    caps: io.github.damnms.buerstli.domain.Capabilities,
    state: BrushState,
    ui: SettingsUi,
    editable: Boolean,
    actions: Actions,
) {
    if (caps.brushHeadAges.isNotEmpty() && state.brushHeadLeft != null) InfoCard {
        val status = ui.save[Setting.BRUSH_HEAD]
        val enabled = editable && status !is SaveStatus.Saving
        Text(stringResource(R.string.head_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.head_hint), style = MaterialTheme.typography.bodySmall)
        caps.brushHeadAges.forEach { days ->
            if (days == 0) {
                Button(onClick = { actions.setBrushHeadAge(0) }, enabled = enabled) { Text(stringResource(R.string.head_reset)) }
            } else {
                OutlinedButton(onClick = { actions.setBrushHeadAge(days) }, enabled = enabled) {
                    Text(stringResource(R.string.head_used, days))
                }
            }
        }
        SettingStatus(status)
    }
    val cycle = state.modeCycle
    val choices = state.modeCycleChoices
    if (caps.modeCycle && cycle != null && choices != null) InfoCard {
        val status = ui.save[Setting.MODE_CYCLE]
        val saving = status is SaveStatus.Saving
        Text(stringResource(R.string.cycle_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.cycle_hint), style = MaterialTheme.typography.bodySmall)
        (cycle + choices.filter { it !in cycle }).forEach { mode ->
            val on = mode in cycle
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = on,
                    // The last mode stays: a button without modes would be a paperweight.
                    enabled = editable && !saving && !(on && cycle.size == 1),
                    onCheckedChange = { checked -> actions.setModeCycle(if (checked) cycle + mode else cycle - mode) },
                )
                Text(
                    if (on) "${cycle.indexOf(mode) + 1}. ${modeLabel(mode)}" else modeLabel(mode),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        SettingStatus(status)
    }
    val spec = caps.sectorSeconds
    val onBrush = state.sectorSeconds
    if (spec != null && onBrush != null) InfoCard {
        val status = ui.save[Setting.SECTOR_TIMER]
        val saving = status is SaveStatus.Saving
        val shown = ui.sectorDraft ?: onBrush
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.sector_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (caps.sectorTimerOff) {
                SwitchControl(
                    checked = onBrush != 0,
                    onCheckedChange = { actions.setSectorOn(it) },
                    enabled = editable && !saving,
                )
            }
        }
        if (onBrush == 0) {
            Text(stringResource(R.string.sector_off), style = MaterialTheme.typography.bodySmall)
        } else {
            Text(
                stringResource(R.string.sector_value, shown),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            ValueSlider(
                value = shown.toFloat().coerceIn(spec.seconds.first.toFloat(), spec.seconds.last.toFloat()),
                onValueChange = {
                    val snapped = spec.seconds.first +
                        ((it - spec.seconds.first) / spec.stepSeconds).roundToInt() * spec.stepSeconds
                    actions.editSector(snapped)
                },
                valueRange = spec.seconds.first.toFloat()..spec.seconds.last.toFloat(),
                steps = ((spec.seconds.last - spec.seconds.first) / spec.stepSeconds - 1).coerceAtLeast(0),
                enabled = editable && !saving,
            )
            Text(stringResource(R.string.sector_hint), style = MaterialTheme.typography.bodySmall)
            if (ui.sectorDraft != null && editable) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = actions.saveSector, enabled = !saving) { Text(stringResource(R.string.save)) }
                    TextButton(onClick = actions.discardSector, enabled = !saving) { Text(stringResource(R.string.discard)) }
                }
            }
        }
        SettingStatus(status)
    }
    val color = state.ringColor
    if (caps.ringColor && color != null) InfoCard {
        val status = ui.save[Setting.RING_COLOR]
        val saving = status is SaveStatus.Saving
        Text(stringResource(R.string.color_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.color_hint), style = MaterialTheme.typography.bodySmall)
        RING_COLORS.chunked(5).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { rgb ->
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF000000.toInt() or rgb))
                            .border(if (rgb == color) 4.dp else 1.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                            // The current colour too: after "own colours" it switches the chosen colour back on.
                            .clickable(enabled = editable && !saving) { actions.setRingColor(rgb) },
                    )
                }
            }
        }
        SettingStatus(status)
        if (state.lights?.contains(Light.OWN_RING_COLOR) == true) {
            val own = ui.save[Setting.LIGHT_OWN_COLOR]
            TextButton(
                onClick = { actions.setLight(Light.OWN_RING_COLOR, false) },
                enabled = editable && own !is SaveStatus.Saving,
            ) { Text(stringResource(R.string.color_default)) }
            SettingStatus(own)
        }
    }
    val lights = state.lights.orEmpty().filter { it != Light.OWN_RING_COLOR && it in caps.lights }
    if (lights.isNotEmpty()) InfoCard {
        Text(stringResource(R.string.lights_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.lights_hint), style = MaterialTheme.typography.bodySmall)
        lights.forEach { light ->
            val status = ui.save[Setting.of(light)]
            val enabled = editable && status !is SaveStatus.Saving
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(if (light == Light.CHARGING) R.string.light_charging else R.string.light_rainbow),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(onClick = { actions.setLight(light, true) }, enabled = enabled) { Text(stringResource(R.string.light_on)) }
                OutlinedButton(onClick = { actions.setLight(light, false) }, enabled = enabled) { Text(stringResource(R.string.light_off)) }
            }
            SettingStatus(status)
        }
    }
}

/** A setting on a passive brush waits for the next short connection; say so while it does. */
@Composable
private fun SettingStatus(status: SaveStatus?) {
    when (status) {
        SaveStatus.Saving -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp))
            Text(stringResource(R.string.setting_waiting), style = MaterialTheme.typography.bodySmall)
        }
        is SaveStatus.Done -> SaveResult(status.result)
        null -> {}
    }
}

/** Pick a brush Bürstli doesn't recognize from the Bluetooth devices nearby. */
@Composable
private fun PickerContent(nearby: List<Nearby>, actions: Actions) {
    InfoCard {
        Text(stringResource(R.string.picker_title), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.picker_hint), style = MaterialTheme.typography.bodySmall)
        if (nearby.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp))
                Text(stringResource(R.string.picker_searching))
            }
        }
        nearby.forEach { device ->
            OutlinedButton(onClick = { actions.pick(device) }, modifier = Modifier.fillMaxWidth()) {
                Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Text(device.name, fontWeight = FontWeight.Bold)
                    Text("${device.rssi} dBm", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        TextButton(onClick = actions.closePicker) { Text(stringResource(R.string.capture_cancel)) }
    }
}

/** The brush can't be read without a key: why Bürstli shows nothing, and where the key goes. */
@Composable
private fun KeyCard(spec: KeySpec, status: KeyStatus, slot: BrushKeys.Slot, actions: Actions) {
    var text by rememberSaveable { mutableStateOf("") }
    var invalid by rememberSaveable { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val chars = spec.bytes * 2
    val (title, missing, label) = when {
        slot == BrushKeys.Slot.OPTIONAL ->
            Triple(R.string.key_optional_title, R.string.key_optional_missing, R.string.key_label_bindkey)
        spec.kind == KeyKind.LOGIN -> Triple(R.string.key_login_title, R.string.key_login_missing, R.string.key_label_token)
        else -> Triple(R.string.key_title, R.string.key_missing, R.string.key_label)
    }
    InfoCard {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        Text(if (status == KeyStatus.WRONG) stringResource(R.string.key_wrong) else stringResource(missing, chars))
        OutlinedTextField(
            value = text,
            onValueChange = { text = it; invalid = false },
            label = { Text(stringResource(label)) },
            singleLine = true,
            isError = invalid,
            supportingText = if (invalid) {
                { Text(stringResource(R.string.key_invalid, chars)) }
            } else null,
            textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { if (actions.saveKey(slot, text)) text = "" else invalid = true }) {
                Text(stringResource(R.string.key_save))
            }
            TextButton(onClick = { uriHandler.openUri(spec.helpUrl) }) { Text(stringResource(R.string.key_help)) }
        }
        if (status == KeyStatus.WRONG) {
            TextButton(onClick = { actions.forgetKey(slot) }) { Text(stringResource(R.string.key_remove)) }
        }
    }
}

/** A key is stored; it can be removed from the phone. */
@Composable
private fun KeyStoredCard(text: String, slot: BrushKeys.Slot, actions: Actions) {
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text, modifier = Modifier.weight(1f))
            TextButton(onClick = { actions.forgetKey(slot) }) { Text(stringResource(R.string.key_remove)) }
        }
    }
}

@Composable
private fun ExperimentalNote(driver: ToothbrushDriver, actions: Actions) {
    InfoCard {
        Text(
            stringResource(R.string.experimental_note) + " " +
                stringResource(if (driver.changesBrush) R.string.experimental_changes else R.string.experimental_reads_only),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (driver.passive) {
            Text(
                stringResource(
                    when {
                        driver.key?.kind == KeyKind.LOGIN -> R.string.passive_login_note
                        driver.connectsBriefly -> R.string.passive_note
                        else -> R.string.passive_only_note
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        OutlinedButton(onClick = { actions.captureConnected(false) }) { Text(stringResource(R.string.capture_this_brush)) }
        TextButton(onClick = { actions.captureConnected(true) }) { Text(stringResource(R.string.capture_until_stopped)) }
    }
}

/** Mode names as the brands call them; product names, not translated. */
private fun modeLabel(mode: io.github.damnms.buerstli.domain.ModeName): String = when (mode) {
    io.github.damnms.buerstli.domain.ModeName.CLEAN -> "Clean"
    io.github.damnms.buerstli.domain.ModeName.WHITE_PLUS -> "White+"
    io.github.damnms.buerstli.domain.ModeName.GUM_HEALTH -> "Gum Health"
    io.github.damnms.buerstli.domain.ModeName.DEEP_CLEAN_PLUS -> "Deep Clean+"
    io.github.damnms.buerstli.domain.ModeName.MAX_CARE -> "Max Care"
    io.github.damnms.buerstli.domain.ModeName.COMFORT -> "Comfort"
    io.github.damnms.buerstli.domain.ModeName.POLISH -> "Polish"
    io.github.damnms.buerstli.domain.ModeName.DAILY_CLEAN -> "Daily Clean"
    io.github.damnms.buerstli.domain.ModeName.MASSAGE -> "Massage"
    io.github.damnms.buerstli.domain.ModeName.WHITEN -> "Whitening"
    io.github.damnms.buerstli.domain.ModeName.DEEP_CLEAN -> "Deep Clean"
    io.github.damnms.buerstli.domain.ModeName.PRO_CLEAN -> "Pro Clean"
    io.github.damnms.buerstli.domain.ModeName.GUM_CARE -> "Gum Care"
    io.github.damnms.buerstli.domain.ModeName.INTENSE -> "Intense"
    io.github.damnms.buerstli.domain.ModeName.SUPER_SENSITIVE -> "Super Sensitive"
    io.github.damnms.buerstli.domain.ModeName.SMART_ADAPT -> "Smart Adapt"
    io.github.damnms.buerstli.domain.ModeName.GENTLE_WHITE -> "Gentle White"
    io.github.damnms.buerstli.domain.ModeName.SENSITIVE -> "Sensitive"
    io.github.damnms.buerstli.domain.ModeName.TONGUE_CARE -> "Tongue Care"
}

/** Read-only values that some brushes report (Sonicare, Oral-B): shown only when present. */
@Composable
private fun InfoReadings(state: BrushState, showTargetDuration: Boolean) {
    val rows = buildList {
        state.activity?.let {
            add(R.string.info_activity to stringResource(
                when (it) {
                    io.github.damnms.buerstli.domain.Activity.OFF -> R.string.activity_off
                    io.github.damnms.buerstli.domain.Activity.STANDBY -> R.string.activity_standby
                    io.github.damnms.buerstli.domain.Activity.BRUSHING -> R.string.activity_brushing
                    io.github.damnms.buerstli.domain.Activity.PAUSED -> R.string.activity_paused
                    io.github.damnms.buerstli.domain.Activity.CHARGING -> R.string.activity_charging
                },
            ))
        }
        state.modelName?.let { add(R.string.info_model to it) }
        state.firmwareVersion?.let { add(R.string.info_firmware to it) }
        state.modeName?.let { add(R.string.info_mode to modeLabel(it)) }
        state.intensity?.let {
            add(R.string.info_intensity to stringResource(
                when (it) {
                    io.github.damnms.buerstli.domain.Intensity.LOW -> R.string.intensity_low
                    io.github.damnms.buerstli.domain.Intensity.MEDIUM -> R.string.intensity_medium
                    io.github.damnms.buerstli.domain.Intensity.HIGH -> R.string.intensity_high
                },
            ))
        }
        state.brushingSeconds?.let { s ->
            val target = state.brushingDurationSeconds
            val text = "%d:%02d".format(s / 60, s % 60) + (target?.let { " / %d:%02d".format(it / 60, it % 60) } ?: "")
            add(R.string.info_brushing_time to text)
        }
        // Brushes whose brushing time is only read (not editable in a card of its own).
        if (showTargetDuration && state.brushingSeconds == null) {
            state.brushingDurationSeconds?.let { d ->
                add(R.string.duration_title to stringResource(R.string.duration_value, d / 60, d % 60))
            }
        }
        state.brushingScore?.let { add(R.string.info_score to "$it") }
        state.brushHeadWearPercent?.let { add(R.string.info_head_wear to stringResource(R.string.info_head_wear_value, it)) }
        state.brushHeadLeft?.let { left ->
            val minutes = (left.brushingSeconds + 59) / 60
            add(R.string.info_head_left to if (left.days == 0 || minutes == 0) {
                stringResource(R.string.info_head_left_now)
            } else {
                stringResource(R.string.info_head_left_value, pluralStringResource(R.plurals.head_days, left.days, left.days), minutes)
            })
        }
        state.pressureHigh?.let {
            add(R.string.info_pressure to stringResource(if (it) R.string.pressure_high else R.string.pressure_ok))
        }
        state.sector?.let { sector ->
            val count = state.sectorCount
            add(R.string.info_sector to if (count != null) stringResource(R.string.sector_of, sector, count) else "$sector")
        }
    }
    if (rows.isEmpty()) return
    InfoCard {
        rows.forEach { (label, value) ->
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(label), style = MaterialTheme.typography.bodyMedium)
                // A long value wraps on its own side instead of squeezing against the label.
                Text(
                    value,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f, fill = false).padding(start = 16.dp),
                )
            }
        }
    }
}

@Composable
private fun MotorButton(running: Boolean, enabled: Boolean, status: SaveStatus?, actions: Actions) {
    val busy = status is SaveStatus.Saving
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (running) {
            OutlinedButton(onClick = { actions.setSwitch(Switch.MOTOR, false) }, enabled = enabled && !busy) {
                Text(stringResource(R.string.motor_stop))
            }
        } else {
            Button(onClick = { actions.setSwitch(Switch.MOTOR, true) }, enabled = enabled && !busy) {
                Text(stringResource(R.string.motor_start))
            }
        }
        if (busy) CircularProgressIndicator(Modifier.size(20.dp))
    }
    Text(stringResource(R.string.motor_hint), style = MaterialTheme.typography.bodySmall)
    (status as? SaveStatus.Done)?.result?.takeIf { it != CommandResult.Confirmed }?.let { SaveResult(it) }
}

@Composable
private fun SwitchRow(
    switch: Switch,
    on: Boolean,
    writable: Boolean,
    editable: Boolean,
    status: SaveStatus?,
    actions: Actions,
) {
    val busy = status is SaveStatus.Saving
    val title = switchTitle(switch) ?: return
    val description = when (switch) {
        Switch.REMINDER_30S -> R.string.switch_reminder_hint
        Switch.HIGH_FREQUENCY -> R.string.switch_hf_hint
        Switch.FLIGHT_MODE -> R.string.switch_flight_hint
        Switch.DEEP_CLEAN -> R.string.switch_deep_clean_hint
        Switch.ANTI_SPLASH -> R.string.switch_anti_splash_hint
        Switch.POWER_RAMP_UP -> R.string.switch_power_ramp_up_hint
        Switch.SPIN_DRY -> R.string.switch_spin_dry_hint
        Switch.PRESSURE_WARNING -> R.string.switch_pressure_warning_hint
        Switch.BRISTLE_PROTECTION -> R.string.switch_bristle_protection_hint
        Switch.LIFT_TO_WAKE, Switch.CHILD_LOCK, Switch.MOTOR -> R.string.switch_readonly_hint
    }
    // What a switch does only matters where it can be changed; elsewhere say that it is shown only.
    val hint = if (writable) description else R.string.switch_readonly_hint
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(hint), style = MaterialTheme.typography.bodySmall)
        }
        if (busy) CircularProgressIndicator(Modifier.size(20.dp).padding(end = 8.dp))
        SwitchControl(
            checked = on,
            onCheckedChange = { actions.setSwitch(switch, it) },
            enabled = writable && editable && !busy,
        )
    }
    (status as? SaveStatus.Done)?.result?.takeIf { it != CommandResult.Confirmed }?.let { SaveResult(it) }
}

/** Name of an on/off setting; null for the motor, which has its own button. */
private fun switchTitle(switch: Switch): Int? = when (switch) {
    Switch.REMINDER_30S -> R.string.switch_reminder
    Switch.HIGH_FREQUENCY -> R.string.switch_hf
    Switch.FLIGHT_MODE -> R.string.flight_mode
    Switch.DEEP_CLEAN -> R.string.switch_deep_clean
    Switch.ANTI_SPLASH -> R.string.switch_anti_splash
    Switch.POWER_RAMP_UP -> R.string.switch_power_ramp_up
    Switch.SPIN_DRY -> R.string.switch_spin_dry
    Switch.PRESSURE_WARNING -> R.string.switch_pressure_warning
    Switch.BRISTLE_PROTECTION -> R.string.switch_bristle_protection
    Switch.LIFT_TO_WAKE -> R.string.switch_lift_to_wake
    Switch.CHILD_LOCK -> R.string.switch_child_lock
    Switch.MOTOR -> null
}

@Composable
private fun SaveResult(result: CommandResult) {
    val (text, isError) = when (result) {
        CommandResult.Confirmed -> stringResource(R.string.saved) to false
        CommandResult.Sent -> stringResource(R.string.sent_unconfirmed) to false
        CommandResult.NotApplied -> stringResource(R.string.not_applied) to true
        is CommandResult.Failed -> stringResource(R.string.save_failed) to true
        is CommandResult.Unavailable -> stringResource(R.string.unavailable_hf) to true
        is CommandResult.Blocked ->
            stringResource(R.string.blocked_by, switchTitle(result.by)?.let { stringResource(it) } ?: result.by.name) to true
        is CommandResult.Invalid, is CommandResult.UnknownMode, CommandResult.Unsupported ->
            stringResource(R.string.invalid) to true
    }
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun valueLabel(kind: ParameterKind, value: Int): String =
    if (kind == ParameterKind.INTENSITY) stringResource(
        when (value) {
            0 -> R.string.intensity_low
            1 -> R.string.intensity_medium
            else -> R.string.intensity_high
        },
    ) else value.toString()

private fun labelOf(kind: ParameterKind) = when (kind) {
    ParameterKind.STRENGTH -> R.string.strength
    ParameterKind.RANGE -> R.string.range
    ParameterKind.SPEED -> R.string.speed
    ParameterKind.INTENSITY -> R.string.info_intensity
}

@Composable
private fun FindButton(onFind: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        Button(onClick = onFind, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text(stringResource(R.string.find_brush), style = MaterialTheme.typography.titleMedium)
        }
        Text(
            stringResource(R.string.find_brush_sub),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun Busy(title: String, hint: String?) {
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(Modifier.size(24.dp))
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
        hint?.let { Text(it) }
    }
}

@Composable
private fun Message(text: String, hint: String?, action: String?, onAction: (() -> Unit)?) {
    InfoCard {
        Text(text, style = MaterialTheme.typography.titleMedium)
        hint?.let { Text(it) }
        if (action != null && onAction != null) Button(onClick = onAction) { Text(action) }
    }
}

@Composable
private fun LogCard(lines: List<String>) {
    var open by rememberSaveable { mutableStateOf(false) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { open = !open }) { Text(stringResource(R.string.log_title)) }
            if (open) {
                TextButton(onClick = {
                    val text = lines.joinToString("\n")
                    scope.launch { clipboard.setClipEntry(ClipData.newPlainText("Bürstli log", text).toClipEntry()) }
                }) {
                    Text(stringResource(R.string.log_copy))
                }
            }
        }
        if (open) {
            Text(stringResource(R.string.log_hint), style = MaterialTheme.typography.bodySmall)
            Text(
                lines.takeLast(80).joinToString("\n"),
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            )
        }
    }
}

@Composable
private fun InfoCard(content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

@Composable
private fun Footer() {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.footer_stats),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(stringResource(R.string.footer_legal), style = MaterialTheme.typography.bodySmall)
    }
}

/**
 * A slider whose value comes from outside (a draft or what the brush reports), as the old
 * `Slider(value, …)` did it: one remembered state per range, set to [value] on every composition.
 * Material3 1.5 deprecated that overload in favour of the one taking a [SliderState].
 */
@Composable
private fun ValueSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    enabled: Boolean,
) {
    val state = remember(steps, valueRange) { SliderState(value, steps, valueRange) }
    state.value = value
    Slider(state = state, onValueChange = onValueChange, enabled = enabled)
}
