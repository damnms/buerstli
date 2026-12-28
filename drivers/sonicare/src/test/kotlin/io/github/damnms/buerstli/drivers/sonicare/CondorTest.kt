package io.github.damnms.buerstli.drivers.sonicare

import io.github.damnms.buerstli.domain.Activity
import io.github.damnms.buerstli.domain.Advertisement
import io.github.damnms.buerstli.domain.BrushCommand
import io.github.damnms.buerstli.domain.BrushLink
import io.github.damnms.buerstli.domain.BrushSession
import io.github.damnms.buerstli.domain.CommandResult
import io.github.damnms.buerstli.domain.Intensity
import io.github.damnms.buerstli.domain.ModeName
import io.github.damnms.buerstli.domain.SupportLevel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.UUID

/**
 * The port values are what a real HX742X (firmware 1.8.20.0, the one in issue #18) sent, from the
 * captures in philips_sonicare_ble's tests (MIT); the brush head's serial number is made up.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CondorTest {

    private val hx742x = mapOf(
        "Sonicare" to """{"HandleState":2,"UserModesPos":0,"PhysModes":15,"RoutineIDs":[0,5,1,2,0],"UserMode":[0,0,0,0,0],"HandleTime":18058312}""",
        "RoutineStatus" to """{"SessionID":7,"Mode":0,"Duration":23,"Length":120,"Intensity":0,"MaxIntensity":2}""",
        "BrushHead" to """{"NfcTagVersion":[2,1],"FactoryMode":0,"SerialNumber":[4,1,2,3,4,5,6],"LifetimeLimit":21600,"LifetimeUsage":1962,"RingId":2}""",
        "Battery" to """{"BatteryMV":3811,"BatteryPercent":67}""",
    )

    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()

    /**
     * A pretend Condor brush. As strict as the real one: it hangs up if someone subscribes before
     * the version is settled, and drops packets out of order (noted in [complaints]).
     */
    private class FakeCondor(val ports: Map<String, String>, val model: String = "HX742X") : BrushLink {
        lateinit var session: BrushSession
        val complaints = mutableListOf<String>()
        val acknowledged = mutableListOf<Int>()
        val requests = mutableListOf<CondorMessage>()

        var version = 4
        var listsPorts = true
        var refusesSubscribing = false
        var silentPorts = emptySet<String>()
        var failFirstSubscriptions = 0

        private var versionSettled = false
        private var open = false
        private var expected = 1
        private var next = 0
        private val incoming = CondorAssembler()

        override suspend fun read(characteristic: UUID): ByteArray = when (characteristic) {
            SonicareCodec.MODEL_NUMBER -> model.toByteArray()
            SonicareCodec.FIRMWARE -> "1.8.20.0".toByteArray()
            else -> throw IOException("characteristic $characteristic not found")
        }

        override suspend fun write(characteristic: UUID, data: ByteArray) {
            throw IOException("$characteristic only takes writes without response")
        }

        override suspend fun enableNotifications(characteristic: UUID) {
            if (failFirstSubscriptions-- > 0) throw IOException("GATT status 5")
            if (characteristic != CondorCodec.SERVER_CONFIG && !versionSettled) throw IOException("disconnected")
        }

        override suspend fun writeWithoutResponse(characteristic: UUID, data: ByteArray) {
            when (characteristic) {
                CondorCodec.CLIENT_CONFIG -> if (data.size == 2) {
                    versionSettled = true
                    session.onNotification(CondorCodec.SERVER_CONFIG, byteArrayOf(version.toByte()))
                } else {
                    // 244 bytes a packet, buffers of 1024 and 512 (made up, little-endian)
                    session.onNotification(CondorCodec.SERVER_CONFIG, byteArrayOf(0xF4.toByte(), 0, 0, 4, 0, 2))
                }
                CondorCodec.TO_BRUSH -> packet(data)
                CondorCodec.FROM_BRUSH_ACK -> acknowledged += data.single().toInt()
                else -> complaints += "write to $characteristic"
            }
        }

        private fun packet(data: ByteArray) {
            if (data.size > 20) complaints += "packet of ${data.size} bytes"
            session.onNotification(CondorCodec.TO_BRUSH_ACK, byteArrayOf(data[0]))
            if (!open) {
                if (data.contentEquals(byteArrayOf(0x40))) open = true else complaints += "not opened"
                return
            }
            if (data[0].toInt() != expected) complaints += "sequence ${data[0]} instead of $expected"
            expected = (expected + 1) % 64
            incoming.add(data.copyOfRange(1, data.size)).forEach(::answer)
        }

        private fun answer(request: CondorMessage) {
            requests += request
            val words = String(request.payload).split('\u0000')
            when (request.type) {
                1 -> say(2, byteArrayOf(0))
                11 -> if (listsPorts) say(ports.keys.joinToString(",", "[", "]") { "\"$it\"" }) else say(7, byteArrayOf(4))
                4, 5 -> {
                    val port = words[1]
                    when {
                        words[0] != "1" -> complaints += "product ${words[0]}"
                        port in silentPorts -> Unit
                        port !in ports || (request.type == 5 && refusesSubscribing) -> say(7, byteArrayOf(3))
                        else -> say(ports.getValue(port))
                    }
                }
                9 -> Unit
                else -> complaints += "request of type ${request.type}"
            }
        }

        private fun say(json: String): Unit = say(7, byteArrayOf(0) + json.toByteArray() + 0.toByte())

        fun change(port: String, json: String): Unit =
            say(8, "1/$port".toByteArray() + 0.toByte() + json.toByteArray() + 0.toByte())

        fun say(type: Int, payload: ByteArray) {
            CondorCodec.packets(CondorMessage(type, payload).encode(), next, 20).forEach { p ->
                session.onNotification(CondorCodec.FROM_BRUSH, p)
                next = (next + 1) % 64
            }
        }
    }

    /** A session that keeps up, as in the app; starting it is up to the test. */
    private fun TestScope.sessionWith(brush: FakeCondor): BrushSession {
        val session = SonicareCondorDriver.open(brush)
        brush.session = session
        backgroundScope.launch { session.keepUp() }
        return session
    }

    // --- bytes ---

    @Test
    fun `requests are the bytes that work on a real HX742X`() {
        assertArrayEquals(hex("FE FF 01 00 00"), CondorRequest.Initialize.bytes)
        assertArrayEquals(hex("FE FF 0B 00 02 31 00"), CondorRequest.ListPorts.bytes)
        assertArrayEquals(
            hex("FE FF 04 00 0B 31 00 53 6F 6E 69 63 61 72 65 00"), // 1, Sonicare
            CondorRequest.Read("Sonicare").bytes,
        )
        assertArrayEquals(
            hex("FE FF 05 00 1F 31 00 42 61 74 74 65 72 79 00") + "{\"timeout\": 31536000}".toByteArray(),
            CondorRequest.Subscribe("Battery").bytes,
        )
        assertArrayEquals(hex("FE FF 09 00 02 00 00"), CondorRequest.ChangeReceived.bytes)
    }

    @Test
    fun `messages are cut into packets, the sequence number starts over after 63`() {
        val packets = CondorCodec.packets(ByteArray(45) { it.toByte() }, firstSequence = 62, size = 20)

        assertEquals(listOf(62, 63, 0), packets.map { it[0].toInt() })
        assertEquals(listOf(20, 20, 8), packets.map { it.size })
        assertArrayEquals(ByteArray(45) { it.toByte() }, packets.map { it.drop(1) }.flatten().toByteArray())
    }

    @Test
    fun `acknowledgements repeat channel and sequence number without the start bit`() {
        assertArrayEquals(byteArrayOf(5), CondorCodec.acknowledge(byteArrayOf(5, 1, 2)))
        assertArrayEquals(byteArrayOf(0), CondorCodec.acknowledge(byteArrayOf(0x40)))
    }

    @Test
    fun `messages are put together from any pieces, several at once included`() {
        val two = CondorMessage(7, byteArrayOf(0)).encode() + CondorMessage(8, byteArrayOf(1, 2)).encode()
        val assembler = CondorAssembler()
        val bytewise = two.flatMap { assembler.add(byteArrayOf(it)) }

        assertEquals(listOf(7, 8), bytewise.map { it.type })
        assertEquals(listOf(7, 8), CondorAssembler().add(two).map { it.type })
        assertArrayEquals(byteArrayOf(1, 2), bytewise[1].payload)
    }

    @Test
    fun `after a lost piece it goes on with the next message`() {
        val messages = CondorAssembler().add(byteArrayOf(1, 2, 3) + CondorMessage(7, byteArrayOf(0)).encode())
        assertEquals(7, messages.single().type)
    }

    @Test
    fun `reads the JSON a brush sends, and nothing that isn't JSON`() {
        assertEquals(
            mapOf("a" to 1L, "b" to listOf(0L, -5L), "c" to mapOf("d" to null), "e" to false, "f" to "x\"yä", "g" to 1.5),
            Json.parse(""" {"a": 1, "b":[0,-5], "c":{"d":null}, "e":false, "f":"x\"y\u00e4", "g":1.5} """),
        )
        assertEquals(emptyMap<String, Any?>(), Json.parse("{}"))
        assertEquals(emptyList<Any?>(), Json.parse("[ ]"))
        listOf("", "{", "{\"a\"", "{\"a\":}", "[1,", "\"x", "{} x", "[".repeat(100_000)).forEach { assertNull(Json.parse(it)) }
    }

    // --- driver ---

    private val service = UUID.fromString("e50ba3c0-af04-4564-92ad-fef019489de6")
    private val classic = UUID.fromString("477ea600-a260-11e4-ae37-0002a5d50001")

    @Test
    fun `recognizes a Condor brush by its service or by the word it broadcasts`() {
        assertTrue(SonicareCondorDriver.recognizes(Advertisement("Philips Sonicare", listOf(service))))
        assertTrue(
            SonicareCondorDriver.recognizes(
                Advertisement(null, manufacturerData = mapOf(0x01DD to hex("43 6F 6E 64 6F 72"))), // issue #18
            ),
        )
        assertFalse(SonicareCondorDriver.recognizes(Advertisement("Philips Sonicare")))
        assertFalse(SonicareCondorDriver.recognizes(Advertisement("Philips Sonicare", listOf(service, classic))))
    }

    @Test
    fun `is experimental, may need pairing and changes nothing`() = runTest {
        assertEquals(SupportLevel.EXPERIMENTAL, SonicareCondorDriver.supportLevel)
        assertTrue(SonicareCondorDriver.mayNeedPairing)
        assertFalse(SonicareCondorDriver.changesBrush)

        val brush = FakeCondor(hx742x)
        assertEquals(CommandResult.Unsupported, sessionWith(brush).execute(BrushCommand.ActivateMode(1)))
        assertTrue(brush.requests.isEmpty())
    }

    // --- session ---

    @Test
    fun `reads an HX742X while it is brushing`() = runTest {
        val brush = FakeCondor(hx742x)
        val s = sessionWith(brush).apply { start() }.state.value

        assertEquals("HX742X", s.modelName)
        assertEquals("1.8.20.0", s.firmwareVersion)
        assertEquals(67, s.batteryPercent)
        assertEquals(Activity.BRUSHING, s.activity)
        assertEquals(ModeName.CLEAN, s.modeName)
        assertEquals(Intensity.LOW, s.intensity)
        assertEquals(23, s.brushingSeconds)
        assertEquals(120, s.brushingDurationSeconds)
        assertEquals(9, s.brushHeadWearPercent) // 1962 of 21600 s
        assertEquals(emptyList<String>(), brush.complaints)
    }

    @Test
    fun `follows the changes the brush reports, and answers each`() = runTest {
        val brush = FakeCondor(hx742x)
        val session = sessionWith(brush).apply { start() }

        brush.change("RoutineStatus", """{"Mode":3,"Length":200}""")
        runCurrent()
        assertEquals(ModeName.GUM_HEALTH, session.state.value.modeName) // position 3 is routine 2
        assertEquals(200, session.state.value.brushingDurationSeconds)

        brush.change("RoutineStatus", """{"Mode":1}""")
        brush.change("RoutineStatus", """{"Duration":24}""")
        brush.change("Sonicare", """{"HandleState":3}""")
        runCurrent()
        assertEquals(ModeName.SENSITIVE, session.state.value.modeName) // position 1 is routine 5
        assertEquals(24, session.state.value.brushingSeconds)
        assertEquals(Activity.CHARGING, session.state.value.activity)
        assertEquals(67, session.state.value.batteryPercent) // unchanged values stay

        assertEquals(4, brush.requests.count { it.type == 9 })
        assertEquals(emptyList<String>(), brush.complaints)
    }

    @Test
    fun `keeps up with a whole brushing session, sequence numbers start over`() = runTest {
        val brush = FakeCondor(hx742x)
        val session = sessionWith(brush).apply { start() }

        (1..200).forEach { brush.change("RoutineStatus", """{"Duration":$it}""") }
        runCurrent()

        assertEquals(200, session.state.value.brushingSeconds)
        assertEquals(200, brush.requests.count { it.type == 9 })
        assertEquals(emptyList<String>(), brush.complaints)
    }

    @Test
    fun `acknowledges every packet, a repeated one again, but takes it in once`() = runTest {
        val brush = FakeCondor(hx742x)
        val session = sessionWith(brush).apply { start() }
        brush.acknowledged.clear()

        val packets = CondorCodec.packets(
            CondorMessage(8, "1/Battery\u0000{\"BatteryPercent\":66}\u0000".toByteArray()).encode(), firstSequence = 40, size = 20,
        )
        session.onNotification(CondorCodec.FROM_BRUSH, packets[0])
        session.onNotification(CondorCodec.FROM_BRUSH, packets[0])
        session.onNotification(CondorCodec.FROM_BRUSH, packets[1])
        runCurrent()

        assertEquals(listOf(40, 40, 41), brush.acknowledged)
        assertEquals(66, session.state.value.batteryPercent)
    }

    @Test
    fun `waits while the phone asks for pairing`() = runTest {
        val brush = FakeCondor(hx742x).apply { failFirstSubscriptions = 5 }
        assertEquals(67, sessionWith(brush).apply { start() }.state.value.batteryPercent)
    }

    @Test
    fun `reads the ports if the brush refuses to report changes`() = runTest {
        val brush = FakeCondor(hx742x).apply { refusesSubscribing = true }
        assertEquals(67, sessionWith(brush).apply { start() }.state.value.batteryPercent)
    }

    @Test
    fun `asks only for ports the brush has`() = runTest {
        val brush = FakeCondor(hx742x - "BrushHead")
        val s = sessionWith(brush).apply { start() }.state.value

        assertNull(s.brushHeadWearPercent)
        assertFalse(brush.requests.any { "BrushHead" in String(it.payload) })
    }

    @Test
    fun `without a list of ports it tries them all`() = runTest {
        val brush = FakeCondor(hx742x).apply { listsPorts = false }
        assertEquals(67, sessionWith(brush).apply { start() }.state.value.batteryPercent)
    }

    @Test
    fun `one silent port doesn't hide the others`() = runTest {
        val brush = FakeCondor(hx742x).apply { silentPorts = setOf("Battery") }
        val session = sessionWith(brush).apply { start() }

        assertNull(session.state.value.batteryPercent)
        assertEquals(9, session.state.value.brushHeadWearPercent)
        assertTrue(session.takeNotes().any { it == "Battery: no answer: subscribe Battery" })
    }

    @Test
    fun `without the handle's state the handshake fails`() = runTest {
        val session = sessionWith(FakeCondor(hx742x).apply { silentPorts = setOf("Sonicare") })
        try {
            session.start()
        } catch (e: IOException) {
            assertEquals("the brush didn't say what it is doing", e.message)
            return@runTest
        }
        fail("expected an IOException")
    }

    @Test
    fun `another version of the byte stream is refused`() = runTest {
        val session = sessionWith(FakeCondor(hx742x).apply { version = 3 })
        try {
            session.start()
        } catch (e: IOException) {
            assertEquals("byte stream version 3 isn't supported", e.message)
            return@runTest
        }
        fail("expected an IOException")
    }

    @Test
    fun `other Condor models show no mode, their numbers may mean something else`() = runTest {
        val s = sessionWith(FakeCondor(hx742x, model = "HX6600")).apply { start() }.state.value
        assertNull(s.modeName)
        assertEquals(67, s.batteryPercent)
    }

    @Test
    fun `the log gets the answers, without the brush head's serial number`() = runTest {
        val notes = sessionWith(FakeCondor(hx742x)).apply { start() }.takeNotes()

        assertTrue(notes.contains("byte stream version 4"))
        assertTrue(notes.any { it.startsWith("subscribe Battery: status 0, ") && "BatteryPercent=67" in it })
        assertTrue(notes.any { "LifetimeUsage=1962" in it })
        assertFalse(notes.any { "SerialNumber" in it })
    }
}
