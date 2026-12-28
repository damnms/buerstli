package io.github.damnms.buerstli.drivers.sonicare

import io.github.damnms.buerstli.domain.BrushCommand
import io.github.damnms.buerstli.domain.BrushLink
import io.github.damnms.buerstli.domain.BrushSession
import io.github.damnms.buerstli.domain.BrushState
import io.github.damnms.buerstli.domain.CommandResult
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID

/**
 * Reads a Condor brush and changes nothing. [start] sets up the byte stream and subscribes to the
 * ports, which answer with their values; [keepUp] runs beside it, acknowledges every packet (the
 * brush hangs up if that takes longer than about a quarter of a second) and takes in the changes.
 * The order of the steps matters, see docs/SONICARE.md.
 */
internal class SonicareCondorSession(private val link: BrushLink) : BrushSession {

    private val _state = MutableStateFlow(BrushState.UNKNOWN)
    override val state: StateFlow<BrushState> = _state.asStateFlow()

    // Notifications come from Android's Bluetooth thread; [keepUp] takes them from there in order.
    private val arrived = Channel<Pair<UUID, ByteArray>>(Channel.UNLIMITED)
    private val serverConfig = Channel<ByteArray>(Channel.UNLIMITED)
    private val packetsReceived = Channel<Unit>(Channel.CONFLATED)
    private val answers = Channel<CondorMessage>(Channel.UNLIMITED)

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
    }

    override suspend fun keepUp() {
        for ((characteristic, value) in arrived) {
            when (characteristic) {
                CondorCodec.SERVER_CONFIG -> serverConfig.trySend(value)
                CondorCodec.TO_BRUSH_ACK -> packetsReceived.trySend(Unit)
                CondorCodec.FROM_BRUSH -> if (value.isNotEmpty()) receive(value)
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
                    CondorCodec.change(message.payload)?.let(::show)
                    optional("answering a change") { send(CondorRequest.ChangeReceived) }
                }
                else -> note("message of type ${message.type}, not understood")
            }
        }
    }

    // --- messages ---

    /** One question at a time: answers don't say what they belong to. */
    private suspend fun ask(request: CondorRequest): CondorAnswer {
        while (answers.tryReceive().isSuccess) {
            // Too late: the answer to an earlier question that Bürstli stopped waiting for.
        }
        send(request)
        val answer = CondorCodec.answer(await(answers, request.what).payload)
        // Without the chip number of the brush head: people post this log.
        val shown = (answer.json as? Map<*, *>)?.minus(HEAD_SERIAL) ?: answer.json
        note("${request.what}: status ${answer.status}, $shown")
        return answer
    }

    private suspend fun readPorts() {
        var offered: List<*>? = null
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
    }

    /**
     * `Mode` is a position in the brush's own list, `RoutineIDs`, which holds the routine ids the
     * classic brushes use too. Only for the HX74 models: the Kids handle means other modes by them.
     */
    private fun modeName() = modePosition
        ?.takeIf { modelNumber?.startsWith("HX74") == true }
        ?.let { position -> routineIds?.getOrNull(position) }
        ?.let { id -> SonicareCodec.ROUTINE_IDS.getOrNull(id) }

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
        const val HEAD_SERIAL = "SerialNumber"
        const val ANSWER_TIMEOUT_MS = 5_000L
        const val PAIRING_ATTEMPTS = 8
        const val MIN_PACKET_SIZE = 4
        const val MAX_NOTES = 50
    }
}
