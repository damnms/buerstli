package io.github.damnms.buerstli.drivers.xiaomi

import io.github.damnms.buerstli.domain.Advertisement
import io.github.damnms.buerstli.domain.BrushCommand
import io.github.damnms.buerstli.domain.BrushSession
import io.github.damnms.buerstli.domain.BrushState
import io.github.damnms.buerstli.domain.CommandResult
import io.github.damnms.buerstli.domain.KeyStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

internal class XiaomiPassiveSession(
    private val productIds: Set<Int>,
    private val encrypted: Boolean,
) : BrushSession {
    private val _state = MutableStateFlow(BrushState(keyStatus = if (encrypted) KeyStatus.MISSING else null))
    override val state: StateFlow<BrushState> = _state.asStateFlow()

    private val notes = mutableListOf<String>()
    private val broadcasts = MiBroadcastReader(notes)

    override fun takeNotes(): List<String> = notes.toList().also { notes.clear() }

    override suspend fun start() {}

    override fun onNotification(characteristic: UUID, value: ByteArray) {}

    override fun onAdvertisement(advertisement: Advertisement) {
        val data = advertisement.serviceData[MiBeaconCodec.SERVICE] ?: return
        val beacon = MiBeaconCodec.parse(data) ?: return
        if (beacon.productId !in productIds) return
        // Objects only overwrite what they report, so a repeated frame changes nothing.
        if (!beacon.encrypted) show(beacon.objects)
        // Only drivers with a key read encrypted frames; for the others no key could be entered.
        else if (encrypted) show(broadcasts.read(data, advertisement.address))
    }

    override fun setKey(key: ByteArray?) {
        if (encrypted) show(broadcasts.setKey(key))
    }

    private fun show(objects: List<MiObject>) {
        val known = _state.value.copy(keyStatus = if (encrypted) broadcasts.status else null)
        _state.value = objects.fold(known, MiBeaconCodec::apply)
    }

    override suspend fun execute(command: BrushCommand): CommandResult = CommandResult.Unsupported
}
