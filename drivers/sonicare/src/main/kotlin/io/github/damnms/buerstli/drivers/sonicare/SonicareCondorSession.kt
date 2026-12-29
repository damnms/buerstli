package io.github.damnms.buerstli.drivers.sonicare

import io.github.damnms.buerstli.domain.Activity
import io.github.damnms.buerstli.domain.BrushCommand
import io.github.damnms.buerstli.domain.BrushLink
import io.github.damnms.buerstli.domain.BrushSession
import io.github.damnms.buerstli.domain.BrushState
import io.github.damnms.buerstli.domain.CommandResult
import io.github.damnms.buerstli.domain.ModeName
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID

/**
 * Reads a Condor brush and changes no setting. [start] sets up the byte stream and subscribes to
 * the ports, which answer with their values; [keepUp] runs beside it, acknowledges every packet (the
 * brush hangs up if that takes longer than about a quarter of a second) and takes in the changes.
 * Once started, it also reads the brushing history and, while brushing, the pressure.
 * The order of the steps matters, see docs/SONICARE.md.
 */
internal class SonicareCondorSession(
    private val link: BrushLink,
    /** Now, in seconds since 1970; a parameter so tests can fix it. */
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
) : BrushSession {

    private val _state = MutableStateFlow(BrushState.UNKNOWN)
    override val state: StateFlow<BrushState> = _state.asStateFlow()

    // Notifications come from Android's Bluetooth thread; [keepUp] takes them from there in order.
    private val arrived = Channel<Pair<UUID, ByteArray>>(Channel.UNLIMITED)
    private val serverConfig = Channel<ByteArray>(Channel.UNLIMITED)
    private val packetsReceived = Channel<Unit>(Channel.CONFLATED)
    private val answers = Channel<CondorMessage>(Channel.UNLIMITED)

    /** Pieces of a stored record, and the word that it is complete. */
    private val transfers = Channel<CondorChange>(Channel.UNLIMITED)

    /** [start] is through: from then on only [readBesides] asks questions, one after another. */
    private val started = CompletableDeferred<Unit>()

    /** The packets of one message must not mix with another's. */
    private val sending = Mutex()
    private var sequence = 1 // 0 was the packet that opens the channel
    private var packetSize = CondorCodec.PACKET_SIZE

    private val assembler = CondorAssembler()
    private var lastPacket: ByteArray? = null

    private var modelNumber: String? = null
    private var handleState: Int? = null
    private var modePosition: Int? = null
    private var routineIds: List<Int>? = null
    private var headLimit: Int? = null
    private var headUsage: Int? = null

    /** The ports this brush has; null if it didn't say. */
    private var offered: List<*>? = null

    /** The brush's clock, and the phone's at that moment. */
    private var clock: Pair<Long, Long>? = null

    private var pressureStreaming = false
    private var pressureHigh = false

    private var storageOpen = false
    private var latestSession: Int? = null
    private var sessionCount: Int? = null
    private val sessions = mutableMapOf<Int, CondorSession>()

    private val notes = mutableListOf<String>()
    override fun takeNotes(): List<String> = notes.toList().also { notes.clear() }

    override fun onNotification(characteristic: UUID, value: ByteArray) {
        arrived.trySend(characteristic to value)
    }

    override suspend fun start() {
        // Readable without pairing, so the log says which brush it is whatever happens next.
        optional("model number") {
            SonicareCodec.text(link.read(SonicareCodec.MODEL_NUMBER))?.let { m ->
                modelNumber = m
                _state.update { it.copy(modelName = m) }
            }
        }
        optional("firmware") {
            SonicareCodec.text(link.read(SonicareCodec.FIRMWARE))?.let { v -> _state.update { it.copy(firmwareVersion = v) } }
        }

        openByteStream()
        ask(CondorRequest.Initialize)
        readPorts()
        if (handleState == null) throw IOException("the brush didn't say what it is doing")
        started.complete(Unit)
    }

    override suspend fun keepUp() {
        coroutineScope {
            launch { readBesides() }
            for ((characteristic, value) in arrived) {
                when (characteristic) {
                    CondorCodec.SERVER_CONFIG -> serverConfig.trySend(value)
                    CondorCodec.TO_BRUSH_ACK -> packetsReceived.trySend(Unit)
                    CondorCodec.FROM_BRUSH -> if (value.isNotEmpty()) receive(value)
                }
            }
        }
    }

    /**
     * What doesn't have to wait for the first screen: the pressure while brushing, the history
     * otherwise, and again after every brushing session. Never cut off halfway (no collectLatest):
     * a message that is only half sent would confuse the brush.
     */
    private suspend fun readBesides() {
        started.await()
        var brushedBefore = false
        state.map { it.activity == Activity.BRUSHING }.distinctUntilChanged().collect { brushing ->
            if (brushing) {
                brushedBefore = true
                startPressure()
            } else {
                stopPressure()
                if (brushedBefore) delay(FILING_MS)
                readHistory()
            }
        }
    }

    override suspend fun execute(command: BrushCommand): CommandResult = CommandResult.Unsupported

    // --- byte stream ---

    private suspend fun openByteStream() {
        // The first thing that needs pairing. Longer than usual, so there's time to tap "Pair".
        withPairingRetry(PAIRING_ATTEMPTS) { link.enableNotifications(CondorCodec.SERVER_CONFIG) }
        link.writeWithoutResponse(CondorCodec.CLIENT_CONFIG, CondorCodec.VERSIONS)
        val version = SonicareCodec.u8(await(serverConfig, "version of the byte stream"))
        note("byte stream version $version")
        if (version != CondorCodec.VERSION) throw IOException("byte stream version $version isn't supported")

        // Only now: an HX742X hangs up if someone subscribes to these before the version is settled.
        link.enableNotifications(CondorCodec.FROM_BRUSH)
        link.enableNotifications(CondorCodec.TO_BRUSH_ACK)

        link.writeWithoutResponse(CondorCodec.CLIENT_CONFIG, CondorCodec.ASK_CONFIG)
        val config = await(serverConfig, "packet size")
        val largest = SonicareCodec.u16(config) ?: throw IOException("packet size not understood")
        packetSize = largest.coerceIn(MIN_PACKET_SIZE, CondorCodec.PACKET_SIZE)
        note("packets up to $largest bytes, buffers ${SonicareCodec.u16(config, 2)} and ${SonicareCodec.u16(config, 4)}")

        link.writeWithoutResponse(CondorCodec.TO_BRUSH, CondorCodec.OPEN)
        await(packetsReceived, "opening the channel")
    }

    private suspend fun send(request: CondorRequest) {
        sending.withLock {
            CondorCodec.packets(request.bytes, sequence, packetSize).forEach { packet ->
                link.writeWithoutResponse(CondorCodec.TO_BRUSH, packet)
                sequence = (sequence + 1) % CondorCodec.SEQUENCES
            }
        }
    }

    private suspend fun receive(packet: ByteArray) {
        optional("acknowledging") {
            link.writeWithoutResponse(CondorCodec.FROM_BRUSH_ACK, CondorCodec.acknowledge(packet))
        }
        // The same packet again: our acknowledgement got lost. The sequence number tells it from a new one.
        val repeated = lastPacket?.contentEquals(packet) == true
        lastPacket = packet
        if (repeated || !CondorCodec.isMessagePacket(packet)) return
        assembler.add(packet.copyOfRange(1, packet.size)).forEach { message ->
            when (message.type) {
                CondorCodec.INITIALIZED, CondorCodec.ANSWER -> answers.trySend(message)
                CondorCodec.CHANGE -> {
                    CondorCodec.change(message.payload)?.let(::take)
                    optional("answering a change") { send(CondorRequest.ChangeReceived) }
                }
                else -> note("message of type ${message.type}, not understood")
            }
        }
    }

    // --- messages ---

    private fun take(change: CondorChange) {
        when (change.port) {
            PRESSURE_DATA -> CondorCodec.pressureHigh(change.body)?.let {
                pressureHigh = it
                showPressure()
            }
            STORAGE_DATA -> transfers.trySend(change)
            else -> {
                val properties = change.properties ?: return
                if (change.port == STORAGE && properties["Control"] == RECORD_SENT) transfers.trySend(change)
                show(properties)
            }
        }
    }

    /** One question at a time: answers don't say what they belong to. */
    private suspend fun ask(request: CondorRequest, quiet: Boolean = false): CondorAnswer {
        while (answers.tryReceive().isSuccess) {
            // Too late: the answer to an earlier question that Bürstli stopped waiting for.
        }
        send(request)
        val answer = CondorCodec.answer(await(answers, request.what).payload)
        if (quiet && answer.status == 0) return answer
        // Without the chip number of the brush head: people post this log.
        val shown = (answer.json as? Map<*, *>)?.minus(HEAD_SERIAL) ?: answer.json
        note("${request.what}: status ${answer.status}, $shown")
        return answer
    }

    private suspend fun readPorts() {
        optional("list of ports") { offered = ask(CondorRequest.ListPorts).json as? List<*> }
        for (port in PORTS) {
            // Asking for a port that isn't there may cost the whole waiting time.
            if (offered?.contains(port) == false) continue
            optional(port) {
                val properties = ask(CondorRequest.Subscribe(port)).properties
                    ?: ask(CondorRequest.Read(port)).properties
                properties?.let(::show)
            }
        }
    }

    private fun offers(vararg ports: String) = ports.all { offered?.contains(it) == true }

    // --- pressure ---

    /** The order philips_sonicare_ble found to work: first listen, then switch the sensor on. */
    private suspend fun startPressure() {
        if (!offers(PRESSURE, PRESSURE_DATA)) return
        optional("pressure") {
            if (ask(CondorRequest.Subscribe(PRESSURE_DATA)).status != 0) return@optional
            pressureStreaming = true
            ask(CondorRequest.StreamPressure)
            showPressure()
        }
    }

    /** The brush switches the sensor off by itself when brushing ends. */
    private suspend fun stopPressure() {
        if (!pressureStreaming) return
        pressureStreaming = false
        pressureHigh = false
        showPressure()
        optional("pressure") { ask(CondorRequest.Unsubscribe(PRESSURE_DATA)) }
    }

    /** The brush only reports when the pressure gets too high and when that is over. */
    private fun showPressure() = _state.update {
        it.copy(pressureHigh = if (pressureStreaming && it.activity == Activity.BRUSHING) pressureHigh else null)
    }

    // --- brushing history ---

    /** The sessions not read yet, newest first; each shows up as soon as it is there. */
    private suspend fun readHistory() {
        if (!offers(STORAGE, STORAGE_DATA)) return
        optional("history") {
            if (!storageOpen) {
                ask(CondorRequest.Subscribe(STORAGE)).properties?.let(::show)
                storageOpen = ask(CondorRequest.Subscribe(STORAGE_DATA)).status == 0
            }
            val latest = latestSession
            if (!storageOpen || latest == null || latest !in 1 until NO_SESSION) return@optional
            val first = maxOf(1, latest - minOf(sessionCount ?: 1, MAX_SESSIONS) + 1)
            val missing = (latest downTo first).filter { it !in sessions }
            if (missing.isEmpty()) return@optional
            for (number in missing) {
                // Brushing again: the pressure is more interesting now.
                if (_state.value.activity == Activity.BRUSHING) break
                sessions[number] = readSession(number) ?: continue
                showHistory()
            }
            // Its counters are about the chosen kind of record; leave the brush as it was.
            ask(CondorRequest.ChooseRecord(CondorCodec.RECORD_SESSION), quiet = true)
        }
    }

    private suspend fun readSession(number: Int): CondorSession? {
        if (ask(CondorRequest.ChooseSession(number), quiet = true).status != 0) return null
        val session = readRecord(CondorCodec.RECORD_SESSION)?.let(CondorCodec::session)
        if (session?.number != number) {
            note("session $number: got ${session?.number ?: "nothing"} instead")
            return null
        }
        var highPressure: Int? = null
        if (offers(PRESSURE)) {
            optional("session $number, pressure") {
                highPressure = readRecord(CondorCodec.RECORD_PRESSURE)
                    ?.let { CondorCodec.highPressureSeconds(it, session.seconds) }
            }
        }
        return session.copy(highPressureSeconds = highPressure).also { note("$it") }
    }

    /** One record of the chosen session; null if the brush has none or a layout nobody has seen. */
    private suspend fun readRecord(kind: Int): ByteArray? {
        val chosen = ask(CondorRequest.ChooseRecord(kind), quiet = true)
        if (chosen.status != 0) return null
        while (transfers.tryReceive().isSuccess) {
            // Left over from a record Bürstli stopped waiting for.
        }
        if (ask(CondorRequest.SendRecord, quiet = true).status != 0) return null
        val pieces = mutableListOf<ByteArray>()
        val sent = withTimeoutOrNull(RECORD_TIMEOUT_MS) {
            var change = transfers.receive()
            while (change.port == STORAGE_DATA) {
                if (change.body.isNotEmpty()) pieces += change.body
                change = transfers.receive()
            }
            change
        } ?: throw IOException("record $kind incomplete, ${pieces.size} pieces")
        val version = sent.properties?.get("Version") ?: chosen.properties?.get("Version")
        if (pieces.isEmpty() || version != CondorCodec.RECORD_VERSIONS[kind]) {
            note("record $kind: ${pieces.size} pieces, version $version")
            return null
        }
        return CondorCodec.record(pieces)
    }

    private fun showHistory() {
        val phoneNow = now()
        val clockNow = clock?.let { (brush, phone) -> brush + (phoneNow - phone) }
        val records = CondorCodec.history(sessions.values, clockNow, phoneNow, ::modeOf)
        _state.update { it.copy(history = records) }
    }

    // --- values ---

    /**
     * Takes over what the brush said, whole ports and single changes alike: both use the same
     * names, and no two of the ports Bürstli reads share one.
     */
    private fun show(properties: Map<*, *>) {
        fun int(name: String): Int? = (properties[name] as? Long)?.toInt()

        int("HandleState")?.let { handleState = it }
        int("Mode")?.let { modePosition = it }
        (properties["RoutineIDs"] as? List<*>)?.let { ids -> routineIds = ids.map { (it as? Long)?.toInt() ?: -1 } }
        int("LifetimeLimit")?.let { headLimit = it }
        int("LifetimeUsage")?.let { headUsage = it }
        int("LatestID")?.let { latestSession = it }
        int("Count")?.let { sessionCount = it }
        (properties["HandleTime"] as? Long)?.let { clock = it to now() }
        _state.update { s ->
            s.copy(
                batteryPercent = int("BatteryPercent")?.coerceIn(0, 100) ?: s.batteryPercent,
                activity = SonicareCodec.activity(handleState, null),
                modeName = modeName(),
                intensity = int("Intensity")?.let(SonicareCodec::intensity) ?: s.intensity,
                brushingSeconds = int("Duration") ?: s.brushingSeconds,
                brushingDurationSeconds = int("Length") ?: s.brushingDurationSeconds,
                brushHeadWearPercent = SonicareCodec.wearPercent(headUsage, headLimit),
            )
        }
        showPressure()
    }

    /**
     * `Mode` is a position in the brush's own list, `RoutineIDs`, which holds the routine ids the
     * classic brushes use too.
     */
    private fun modeName() = modePosition?.let { position -> routineIds?.getOrNull(position) }?.let(::modeOf)

    /** Only for the HX74 models: the Kids handle means other modes by the same ids. */
    private fun modeOf(routineId: Int): ModeName? =
        if (modelNumber?.startsWith("HX74") == true) SonicareCodec.ROUTINE_IDS.getOrNull(routineId) else null

    // --- helpers ---

    private suspend fun <T : Any> await(channel: Channel<T>, what: String): T =
        withTimeoutOrNull(ANSWER_TIMEOUT_MS) { channel.receive() } ?: throw IOException("no answer: $what")

    private suspend fun optional(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: IOException) {
            note("$what: ${e.message}")
        }
    }

    private fun note(text: String) {
        if (notes.size < MAX_NOTES) notes += text
    }

    private companion object {
        /** What the brush is doing comes first. */
        val PORTS = listOf("Sonicare", "RoutineStatus", "Battery", "BrushHead")
        const val PRESSURE = "SensorData"
        const val PRESSURE_DATA = "SensorData.b"
        const val STORAGE = "SessionStorage"
        const val STORAGE_DATA = "SessionStorage.b"
        const val HEAD_SERIAL = "SerialNumber"

        /** `Control` once a record is through. */
        const val RECORD_SENT = 128L
        const val RECORD_TIMEOUT_MS = 3_000L

        /** `LatestID` of a brush that has stored nothing yet. */
        const val NO_SESSION = 0xFFFF
        const val MAX_SESSIONS = 30

        /** After brushing the brush needs a moment to store the session. */
        const val FILING_MS = 3_000L
        const val ANSWER_TIMEOUT_MS = 5_000L
        const val PAIRING_ATTEMPTS = 8
        const val MIN_PACKET_SIZE = 4
        const val MAX_NOTES = 50
    }
}
