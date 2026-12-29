package io.github.damnms.buerstli.drivers.sonicare

import io.github.damnms.buerstli.domain.Activity
import io.github.damnms.buerstli.domain.BrushLink
import io.github.damnms.buerstli.domain.Intensity
import io.github.damnms.buerstli.domain.ModeName
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.util.UUID

/**
 * The first conversation of Bürstli with a real Condor brush: an HX742X (firmware 1.8.20.0), from
 * the log in issue #18, Bürstli 0.25.0, 2026-12-29. Every packet is as in the log.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CondorRealBrushTest {

    /** One packet: sent by Bürstli ([from] is null) or by the brush. */
    private class Packet(val from: UUID?, val bytes: ByteArray)

    private fun bytes(hex: String) = hex.split(" ").map { it.toInt(16).toByte() }.toByteArray()

    private fun says(hex: String) = Packet(null, bytes(hex))

    private fun hears(from: UUID, hex: String, json: String? = null) =
        Packet(from, bytes(hex) + (json?.let { it.toByteArray() + 0.toByte() } ?: ByteArray(0)))

    private val conversation = listOf(
        says("03 04"),
        hears(CondorCodec.SERVER_CONFIG, "04"),
        says("FF FF FF FF"),
        hears(CondorCodec.SERVER_CONFIG, "F4 00 FD 02 00 00"),
        says("40"),
        hears(CondorCodec.TO_BRUSH_ACK, "40"),
        says("01 FE FF 01 00 00"),
        hears(CondorCodec.FROM_BRUSH, "00 FE FF 02 00 02 00 00"),
        says("02 FE FF 0B 00 02 31 00"),
        hears(
            CondorCodec.FROM_BRUSH, "01 FE FF 07 00 98 00",
            """[ "Sonicare", "RoutineStatus", "SensorData", "SensorData.b", "BrushHead", "SessionStorage", "SessionStorage.b", "Diagnostics", "Extended", "Battery" ]""",
        ),
        says("03 FE FF 05 00 20 31 00 53 6F 6E 69 63 61 72 65 00 7B 22 74"),
        says("04 69 6D 65 6F 75 74 22 3A 20 33 31 35 33 36 30 30 30 7D"),
        hears(
            CondorCodec.FROM_BRUSH, "02 FE FF 07 00 8C 00",
            """{ "HandleState":1, "UserModesPos":0, "PhysModes":15, "RoutineIDs":[ 0, 5, 1, 2, 0 ], "UserMode":[ 0, 0, 0, 0, 0 ], "HandleTime":14631662 }""",
        ),
        says("05 FE FF 05 00 25 31 00 52 6F 75 74 69 6E 65 53 74 61 74 75"),
        says("06 73 00 7B 22 74 69 6D 65 6F 75 74 22 3A 20 33 31 35 33 36"),
        says("07 30 30 30 7D"),
        hears(
            CondorCodec.FROM_BRUSH, "03 FE FF 07 00 5B 00",
            """{ "SessionID":28, "Mode":0, "Duration":0, "Length":120, "Intensity":2, "MaxIntensity":2 }""",
        ),
        says("08 FE FF 05 00 1F 31 00 42 61 74 74 65 72 79 00 7B 22 74 69"),
        says("09 6D 65 6F 75 74 22 3A 20 33 31 35 33 36 30 30 30 7D"),
        hears(
            CondorCodec.FROM_BRUSH, "04 FE FF 07 00 2B 00",
            """{ "BatteryMV":4041, "BatteryPercent":99 }""",
        ),
        says("0A FE FF 05 00 21 31 00 42 72 75 73 68 48 65 61 64 00 7B 22"),
        hears(CondorCodec.TO_BRUSH_ACK, "09"),
        says("0B 74 69 6D 65 6F 75 74 22 3A 20 33 31 35 33 36 30 30 30 7D"),
        hears(
            CondorCodec.FROM_BRUSH, "05 FE FF 07 00 90 00",
            """{ "NfcTagVersion":[ 2, 1 ], "FactoryMode":4, "SerialNumber":[ 0, 0, 0, 0, 0, 0, 0 ], "LifetimeLimit":21600, "LifetimeUsage":808, "RingId":16 }""",
        ),
        hears(CondorCodec.TO_BRUSH_ACK, "0B"),
    )

    private fun ByteArray.hex() = joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

    /** Answers like the brush did, as long as Bürstli says what it said then. */
    private inner class Replay : BrushLink {
        lateinit var session: SonicareCondorSession
        val said = mutableListOf<String>()
        val acknowledged = mutableListOf<Int>()
        private var at = 0

        override suspend fun read(characteristic: UUID): ByteArray = when (characteristic) {
            SonicareCodec.MODEL_NUMBER -> bytes("48 58 37 34 32 58")
            SonicareCodec.FIRMWARE -> bytes("31 2E 38 2E 32 30 2E 30")
            else -> throw IOException("not read in the log")
        }

        override suspend fun write(characteristic: UUID, data: ByteArray): Unit = throw IOException("not in the log")

        override suspend fun enableNotifications(characteristic: UUID) = Unit

        override suspend fun writeWithoutResponse(characteristic: UUID, data: ByteArray) {
            if (characteristic == CondorCodec.FROM_BRUSH_ACK) {
                acknowledged += data.single().toInt()
                return
            }
            said += data.hex()
            at++
            while (at < conversation.size) {
                val packet = conversation[at]
                session.onNotification(packet.from ?: break, packet.bytes)
                at++
            }
        }
    }

    @Test
    fun `says what it said to the brush of issue 18, and understands the answers`() = runTest {
        val brush = Replay()
        val session = SonicareCondorSession(brush) { 1_798_580_000 }
        brush.session = session
        backgroundScope.launch { session.keepUp() }
        session.start()
        val said = brush.said.toList() // what comes later (the history) isn't in the log

        assertEquals(conversation.filter { it.from == null }.map { it.bytes.hex() }, said)
        assertEquals(listOf(0, 1, 2, 3, 4, 5), brush.acknowledged.take(6))
        val s = session.state.value
        assertEquals("HX742X", s.modelName)
        assertEquals("1.8.20.0", s.firmwareVersion)
        assertEquals(99, s.batteryPercent)
        assertEquals(Activity.STANDBY, s.activity)
        assertEquals(ModeName.CLEAN, s.modeName)
        assertEquals(Intensity.HIGH, s.intensity)
        assertEquals(0, s.brushingSeconds)
        assertEquals(120, s.brushingDurationSeconds)
        assertEquals(3, s.brushHeadWearPercent) // 808 of 21600 s
    }
}
