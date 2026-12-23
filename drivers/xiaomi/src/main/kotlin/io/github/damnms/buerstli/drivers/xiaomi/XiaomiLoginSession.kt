package io.github.damnms.buerstli.drivers.xiaomi

import io.github.damnms.buerstli.domain.Activity
import io.github.damnms.buerstli.domain.Advertisement
import io.github.damnms.buerstli.domain.BrushCommand
import io.github.damnms.buerstli.domain.BrushLink
import io.github.damnms.buerstli.domain.BrushSession
import io.github.damnms.buerstli.domain.BrushState
import io.github.damnms.buerstli.domain.CommandResult
import io.github.damnms.buerstli.domain.KeyStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.IOException
import java.security.SecureRandom
import java.util.Locale
import java.util.UUID

/**
 * A Xiaomi brush whose values need a login: Bürstli waits for it, connects for a moment, logs in
 * with the token the owner entered, reads once and lets go. It uses the binding the brush already
 * has; nothing here registers, resets or changes anything. With the bindkey, Bürstli also reads
 * what the brush broadcasts while brushing. Each key works without the other. See docs/XIAOMI.md.
 */
internal class XiaomiLoginSession(
    private val productIds: Set<Int>,
    private val random: (Int) -> ByteArray = { size -> ByteArray(size).also { SecureRandom().nextBytes(it) } },
) : BrushSession {
    private val _state = MutableStateFlow(BrushState(keyStatus = KeyStatus.MISSING, optionalKeyStatus = KeyStatus.MISSING))
    override val state: StateFlow<BrushState> = _state.asStateFlow()

    private var token: ByteArray? = null

    /** The brush says it is set up with Xiaomi Home and takes this login. */
    private var ready = false
    private var notReadyNoted = false
    private var done = false

    /** The battery level was read after a login: it is current, a broadcast one may be old. */
    private var batteryRead = false

    /** Only while connected; notifications come from Android's Bluetooth thread. */
    @Volatile private var parcels: MiParcels? = null

    private val notes = mutableListOf<String>()
    private val broadcasts = MiBroadcastReader(notes)
    override fun takeNotes(): List<String> = notes.toList().also { notes.clear() }

    override suspend fun start() {}

    override fun onNotification(characteristic: UUID, value: ByteArray) {
        parcels?.arrived(characteristic, value)
    }

    override fun onAdvertisement(advertisement: Advertisement) {
        val data = advertisement.serviceData[MiBeaconCodec.SERVICE] ?: return
        if (data.size < 5 || MiBeaconCodec.productId(data) !in productIds) return
        val beacon = MiBeaconCodec.parse(data)
        val loginPossible = takesLogin(MiParcels.u16(data, 0))
        // While the brush has something to say, listen instead of connecting: a connection silences it.
        ready = loginPossible && beacon?.encrypted == false
        if (beacon != null) show(if (beacon.encrypted) broadcasts.read(data, advertisement.address) else beacon.objects)
        if (!loginPossible && !notReadyNoted) {
            notReadyNoted = true
            notes += "no login: the brush isn't set up with Xiaomi Home, or uses another login (${describeMiBeacon(data)})"
        }
    }

    override fun setKey(key: ByteArray?) {
        token = key
        done = false
        batteryRead = false
        // A token that was entered is neither right nor wrong until the brush was asked.
        _state.value = BrushState(
            keyStatus = if (key == null) KeyStatus.MISSING else null,
            optionalKeyStatus = broadcasts.status,
        )
    }

    override fun setOptionalKey(key: ByteArray?) = show(broadcasts.setKey(key))

    private fun show(objects: List<MiObject>) {
        _state.update { state ->
            val told = objects.fold(state.copy(optionalKeyStatus = broadcasts.status)) { s, obj ->
                // The brush's battery property (3/1003) means the same as Xiaomi's older battery object.
                val isBattery = miotProperty(obj.id) == BATTERY.siid to BATTERY.piid
                MiBeaconCodec.apply(s, if (isBattery) MiObject(MiBeaconCodec.BATTERY, obj.data) else obj)
            }
            if (batteryRead) told.copy(batteryPercent = state.batteryPercent) else told
        }
    }

    override val wantsPoll: Boolean
        get() = ready && !done && token != null && _state.value.keyStatus != KeyStatus.WRONG

    override suspend fun poll(link: BrushLink) {
        val used = token ?: return
        val p = MiParcels(link)
        parcels = p
        try {
            readFirmware(link)
            link.requestMtu(MTU)
            p.subscribe()
            val keys = login(p, used)
            // The owner may have entered another token meanwhile; this result isn't about that one.
            if (token !== used) return
            _state.update { it.copy(keyStatus = if (keys == null) KeyStatus.WRONG else KeyStatus.OK) }
            if (keys == null) {
                notes += "login: the brush has another token"
                return
            }
            readValues(Conversation(p, keys))
        } finally {
            parcels = null
        }
    }

    override suspend fun execute(command: BrushCommand): CommandResult = CommandResult.Unsupported

    /** Readable without a login. Optional. */
    private suspend fun readFirmware(link: BrushLink) {
        try {
            val text = link.read(FIRMWARE).takeWhile { it.toInt() != 0 }.toByteArray().toString(Charsets.US_ASCII).trim()
            if (text.isNotEmpty()) _state.update { it.copy(firmwareVersion = text) }
        } catch (_: IOException) {
            // Shown only if the brush says it.
        }
    }

    /**
     * Both sides prove that they know the token, without sending it. The brush goes first: with
     * the wrong token Bürstli stops there (null) and sends no proof.
     */
    private suspend fun login(p: MiParcels, token: ByteArray): MiLoginKeys? {
        val appRandom = random(RANDOM)
        p.write(MiParcels.CONTROL, LOGIN_START)
        p.send(MiParcels.LOGIN, KIND_APP_RANDOM, appRandom)
        val brushRandom = p.receive(MiParcels.LOGIN, KIND_BRUSH_RANDOM, RANDOM)
        val proof = p.receive(MiParcels.LOGIN, KIND_BRUSH_PROOF, PROOF)
        if (brushRandom.size != RANDOM || proof.size != PROOF) throw IOException("login: message too short")
        val keys = MiLoginKeys(token, appRandom, brushRandom)
        if (!keys.isBrushProof(proof)) return null
        p.send(MiParcels.LOGIN, KIND_APP_PROOF, keys.appProof())
        if (!p.next(MiParcels.CONTROL).contentEquals(LOGIN_OK)) throw IOException("the brush refused the login")
        return keys
    }

    /** The encrypted messages of one login. Every message has a new number, never used twice. */
    private class Conversation(private val p: MiParcels, private val keys: MiLoginKeys) {
        private var sent = 0
        private var lastHeard = -1

        suspend fun say(message: ByteArray) = p.send(MiParcels.TO_BRUSH, KIND_MIOT, keys.seal(sent++, message))

        suspend fun hear(): ByteArray {
            val opened = keys.open(p.receive(MiParcels.FROM_BRUSH, KIND_MIOT, MAX_MESSAGE))
                ?: throw IOException("message can't be decrypted")
            if (opened.counter <= lastHeard) throw IOException("message came twice")
            lastHeard = opened.counter
            return opened.plain
        }
    }

    private suspend fun readValues(talk: Conversation) {
        talk.say(MiotMessages.open())
        if (!MiotMessages.isOpened(talk.hear())) throw IOException("the brush didn't open the session")
        GROUPS.forEachIndexed { i, group ->
            val values = try {
                ask(talk, FIRST_ID + i, group)
            } catch (e: IOException) {
                // The first group is what Bürstli came for; the rest is extra. Never go on after a
                // failure: the two sides may no longer agree on where they are.
                if (i == 0) throw e
                notes += "reading stopped at ${group.first().label}: ${e.message}"
                return
            }
            values.forEach(::show)
            done = true
        }
    }

    private suspend fun ask(talk: Conversation, id: Int, group: List<MiotProperty>): List<MiotValue> {
        talk.say(MiotMessages.get(id, group))
        repeat(MAX_OTHER_MESSAGES) {
            val message = talk.hear()
            if (MiotMessages.isAnswer(message, id)) {
                val values = MiotMessages.values(message)
                if (values?.map { it.siid to it.piid }?.toSet() != group.map { it.siid to it.piid }.toSet()) {
                    throw IOException("answer not understood: ${hex(message)}")
                }
                return values.orEmpty()
            }
            // Perhaps something the brush says by itself: worth knowing, see docs/XIAOMI.md.
            notes += "message Bürstli didn't ask for: ${hex(message)}"
        }
        throw IOException("no answer to ${group.first().label}")
    }

    /** Only what is understood is shown; every value goes into the log. */
    private fun show(value: MiotValue) {
        val property = GROUPS.flatten().first { it.siid == value.siid && it.piid == value.piid }
        notes += "read: ${property.label} (${value.siid}/${value.piid}) = ${value.number}"
        when (property) {
            BATTERY -> if (value.number in 0..100) {
                batteryRead = true
                _state.update { it.copy(batteryPercent = value.number) }
            }
            // 0 = not charging (it may be brushing), 2 = full: neither is a state Bürstli has a word for.
            CHARGING -> if (value.number == 1) _state.update { it.copy(activity = Activity.CHARGING) }
        }
    }

    private fun hex(data: ByteArray) = data.joinToString("-") { String.format(Locale.ROOT, "%02X", it.toInt() and 0xFF) }

    companion object {
        /** MiBeacon frame control: version 5, "standard auth", set up, not mesh. */
        fun takesLogin(control: Int): Boolean =
            control ushr 12 == 5 && (control ushr 10) and 3 == 2 && (control ushr 8) and 1 == 1 && (control ushr 7) and 1 == 0

        private val FIRMWARE = MiParcels.xiaomi(0x0004)

        /** The brush's proof (36 bytes with its header) doesn't fit Bluetooth's smallest packets. */
        private const val MTU = 247
        private const val RANDOM = 16
        private const val PROOF = 32
        private const val MAX_MESSAGE = 261

        private val LOGIN_START = MiParcels.bytes(0x24, 0, 0, 0)
        private val LOGIN_OK = MiParcels.bytes(0x21, 0, 0, 0)
        private const val KIND_APP_PROOF = 0x0A
        private const val KIND_APP_RANDOM = 0x0B
        private const val KIND_BRUSH_PROOF = 0x0C
        private const val KIND_BRUSH_RANDOM = 0x0D
        private const val KIND_MIOT = 0x00

        private const val FIRST_ID = 0xB2
        private const val MAX_OTHER_MESSAGES = 5

        private val BATTERY = MiotProperty(3, 1003, "battery")
        private val CHARGING = MiotProperty(3, 1034, "charging state")

        /** Asked for in exactly these groups and this order, as El3ctro99's client does on a real MES613. */
        private val GROUPS = listOf(
            listOf(BATTERY, MiotProperty(4, 1041, "brush head, unit unknown")),
            listOf(CHARGING),
            listOf(MiotProperty(7, 4, "personal mode, surface recognition")),
            listOf(MiotProperty(7, 5, "personal mode, seconds")),
            listOf(MiotProperty(7, 6, "personal mode, strength")),
            listOf(MiotProperty(7, 7, "personal mode, angle")),
            listOf(MiotProperty(7, 8, "personal mode, speed")),
            listOf(MiotProperty(7, 2, "deep mode, seconds")),
        )
    }
}
