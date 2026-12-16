package io.github.damnms.buerstli.drivers.laifen

import io.github.damnms.buerstli.domain.Access
import io.github.damnms.buerstli.domain.Activity
import io.github.damnms.buerstli.domain.Advertisement
import io.github.damnms.buerstli.domain.BrushCommand
import io.github.damnms.buerstli.domain.BrushLink
import io.github.damnms.buerstli.domain.CommandResult
import io.github.damnms.buerstli.domain.ModeSettings
import io.github.damnms.buerstli.domain.ParameterKind.RANGE
import io.github.damnms.buerstli.domain.ParameterKind.SPEED
import io.github.damnms.buerstli.domain.ParameterKind.STRENGTH
import io.github.damnms.buerstli.domain.SupportLevel
import io.github.damnms.buerstli.domain.Switch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * The long Laifen frame as described by laifen-toolbox (appendix, read from the vendor app) and
 * the Wave Pro status as confirmed on a real LFTB02-S by the Home Assistant integration
 * (UrbanTechIO/Laifen). Frames from a real Wave Pro (Bürstli reports, issue #14) are in
 * [WaveProPackets]; the others are built from that documentation.
 */
class LaifenWaveProTest {

    /** start | function<<14 | command (16 bit) | counter | length (16 bit) | payload | xor */
    private fun frame(start: Int, function: Int, command: Int, payload: ByteArray, counter: Int = 0): ByteArray {
        val word = (function shl 14) or command
        val head = byteArrayOf(
            start.toByte(), (word shr 8).toByte(), word.toByte(), counter.toByte(),
            (payload.size shr 8).toByte(), payload.size.toByte(),
        )
        val body = head + payload
        var cs = 0
        for (b in body) cs = cs xor (b.toInt() and 0xFF)
        return body + cs.toByte()
    }

    private fun status(
        battery: Int = 75, mode: Int = 1, durations: List<Int> = listOf(90, 120, 150, 180), running: Int = 0,
        flight: Int = 0, reminder: Int = 1, hf: Int = 0,
        deepClean: Int = 1, antiSplash: Int = 0, rampUp: Int = 1, spinDry: Int = 0,
        overPressure: Int = 1, bristle: Int = 1, liftToWake: Int = 0,
        pressureLevel: List<Int> = listOf(0x01, 0x4A, 0x01), // bytes 27-29 as a real Wave Pro sent them
    ): ByteArray {
        val p = ByteArray(36)
        p[0] = mode.toByte(); p[1] = flight.toByte(); p[2] = battery.toByte(); p[3] = reminder.toByte()
        durations.forEachIndexed { m, s -> p[4 + 2 * m] = (s shr 8).toByte(); p[5 + 2 * m] = s.toByte() } // big-endian
        p[12] = hf.toByte()
        p[13] = running.toByte()
        p[15] = deepClean.toByte(); p[16] = antiSplash.toByte()
        p[24] = rampUp.toByte(); p[25] = spinDry.toByte(); p[26] = overPressure.toByte()
        pressureLevel.forEachIndexed { i, v -> p[27 + i] = v.toByte() }
        p[30] = bristle.toByte(); p[32] = liftToWake.toByte()
        return p
    }

    // --- frame ---

    @Test
    fun `decodes the long frame`() {
        val f = LaifenFrame.decode(frame(0x5A, 3, 0x0103, byteArrayOf(1, 2, 3), counter = 7))!!
        assertEquals(LaifenFrame.Function.ANSWER, f.function)
        assertEquals(0x0103, f.command)
        assertEquals(7, f.counter)
        assertArrayEquals(byteArrayOf(1, 2, 3), f.payload)
        assertTrue(f.checksumOk)
    }

    @Test
    fun `the Home Assistant Wave Pro packets are this frame format`() {
        // "5A C1 03 …" (periodic) and "5A 81 03 …" (on change) are answer and report of 0x0103,
        assertEquals(LaifenFrame.Function.ANSWER, LaifenFrame.decode(frame(0x5A, 3, 0x0103, ByteArray(36)))!!.function)
        assertEquals(LaifenFrame.Function.REPORT, LaifenFrame.decode(frame(0x5A, 2, 0x0103, ByteArray(36)))!!.function)
        // and its power command AA 01 08 00 00 01 01 [xor] is a write of 0x0108.
        val power = LaifenFrame.decode(byteArrayOf(0xAA.toByte(), 0x01, 0x08, 0x00, 0x00, 0x01, 0x01, 0xA3.toByte()))!!
        assertEquals(LaifenFrame.Function.WRITE, power.function)
        assertEquals(0x0108, power.command)
    }

    @Test
    fun `a wrong checksum is noted but not fatal, the device side was never checked`() {
        val bad = frame(0x5A, 2, 0x0103, ByteArray(36)).also { it[it.lastIndex] = (it.last() + 1).toByte() }
        assertFalse(LaifenFrame.decode(bad)!!.checksumOk)
    }

    @Test
    fun `truncated frames and the old Wave format are no long frames`() {
        assertNull(LaifenFrame.decode(byteArrayOf(0x5A, 0xC1.toByte(), 0x03)))
        assertNull(LaifenFrame.decode(frame(0x5A, 2, 0x0103, ByteArray(36)).copyOf(20)))
        assertNull(LaifenFrame.decode(Packets.MODE2_ACTIVE)) // AA 0A 02 14 … is the V1 state
        // Only the checksum byte missing: must not be read past the end.
        val full = frame(0x5A, 2, 0x0103, ByteArray(36))
        assertNull(LaifenFrame.decode(full.copyOf(full.size - 1)))
    }

    // --- Wave Pro status ---

    @Test
    fun `reads battery, brushing time, activity and the Pro features`() {
        val s = LaifenWaveProCodec.decode(LaifenFrame.decode(frame(0x5A, 2, 0x0103, status()))!!)!!
        assertEquals(75, s.batteryPercent)
        assertEquals(120, s.brushingDurationSeconds)
        assertEquals(Activity.STANDBY, s.activity)
        assertEquals(true, s.switches[Switch.DEEP_CLEAN])
        assertEquals(false, s.switches[Switch.ANTI_SPLASH])
        assertEquals(true, s.switches[Switch.POWER_RAMP_UP])
        assertEquals(false, s.switches[Switch.SPIN_DRY])
        assertEquals(true, s.switches[Switch.PRESSURE_WARNING])
        assertEquals(true, s.switches[Switch.BRISTLE_PROTECTION])
        assertEquals(false, s.switches[Switch.LIFT_TO_WAKE])
        assertEquals(false, s.switches[Switch.FLIGHT_MODE])
        assertEquals(true, s.switches[Switch.REMINDER_30S])
        assertEquals(false, s.switches[Switch.HIGH_FREQUENCY])
    }

    @Test
    fun `flight mode, reminder and high frequency are true only for exactly 01`() {
        fun switches(f: Int, r: Int, h: Int) =
            LaifenWaveProCodec.decode(LaifenFrame.decode(frame(0x5A, 2, 0x0103, status(flight = f, reminder = r, hf = h)))!!)!!.switches
        assertEquals(listOf(true, true, true), switches(1, 1, 1).let { listOf(it[Switch.FLIGHT_MODE], it[Switch.REMINDER_30S], it[Switch.HIGH_FREQUENCY]) })
        assertEquals(listOf(false, false, false), switches(2, 0, 0xFF).let { listOf(it[Switch.FLIGHT_MODE], it[Switch.REMINDER_30S], it[Switch.HIGH_FREQUENCY]) })
    }

    @Test
    fun `running, idle and just stopped`() {
        fun activity(r: Int) = LaifenWaveProCodec.decode(LaifenFrame.decode(frame(0x5A, 2, 0x0103, status(running = r)))!!)!!.activity
        assertEquals(Activity.BRUSHING, activity(1))
        assertEquals(Activity.STANDBY, activity(0))
        assertEquals(Activity.STANDBY, activity(2))
    }

    @Test
    fun `brushing time is the active mode's, 16 bit big-endian, so 5 minutes work`() {
        fun duration(mode: Int, durations: List<Int>) =
            LaifenWaveProCodec.decode(LaifenFrame.decode(frame(0x5A, 2, 0x0103, status(mode = mode, durations = durations)))!!)!!.brushingDurationSeconds
        assertEquals(300, duration(0, listOf(300, 0, 0, 0)))
        assertEquals(180, duration(3, listOf(90, 120, 150, 180)))
        assertNull(duration(7, listOf(90, 120, 150, 180))) // unknown mode: no guess
    }

    // --- real frames (issue #14) ---

    @Test
    fun `the real frames have the long format and an XOR checksum`() {
        listOf(
            WaveProPackets.VERSION, WaveProPackets.STATUS_IDLE, WaveProPackets.STATUS_BRUSHING,
            WaveProPackets.STATUS_STOPPED, WaveProPackets.TELEMETRY_21S, WaveProPackets.TELEMETRY_WARNING,
            WaveProPackets.RAW_PRESSURE_HIGH_BYTE,
        ).forEach { assertTrue(LaifenFrame.decode(it)!!.checksumOk) }
    }

    @Test
    fun `real status frames`() {
        val idle = LaifenWaveProCodec.decode(LaifenFrame.decode(WaveProPackets.STATUS_IDLE)!!)!!
        assertEquals(100, idle.batteryPercent)
        assertEquals(120, idle.brushingDurationSeconds)
        assertEquals(Activity.STANDBY, idle.activity)
        assertEquals(true, idle.switches[Switch.DEEP_CLEAN])
        assertEquals(false, idle.switches[Switch.ANTI_SPLASH])
        assertEquals(true, idle.switches[Switch.LIFT_TO_WAKE])

        val brushing = LaifenWaveProCodec.decode(LaifenFrame.decode(WaveProPackets.STATUS_BRUSHING)!!)!!
        assertEquals(82, brushing.batteryPercent)
        assertEquals(Activity.BRUSHING, brushing.activity)
        assertEquals(Activity.STANDBY, LaifenWaveProCodec.decode(LaifenFrame.decode(WaveProPackets.STATUS_STOPPED)!!)!!.activity)
    }

    @Test
    fun `real version frame`() {
        assertEquals("V1024.T03.B00.H10.D109", LaifenWaveProCodec.decodeVersion(LaifenFrame.decode(WaveProPackets.VERSION)!!))
    }

    @Test
    fun `telemetry gives the seconds brushed and the brush's own pressure warning`() {
        val calm = LaifenWaveProCodec.decodeTelemetry(LaifenFrame.decode(WaveProPackets.TELEMETRY_21S)!!)!!
        assertEquals(21, calm.brushingSeconds)
        assertFalse(calm.pressureHigh)
        val warning = LaifenWaveProCodec.decodeTelemetry(LaifenFrame.decode(WaveProPackets.TELEMETRY_WARNING)!!)!!
        assertEquals(23, warning.brushingSeconds)
        assertTrue(warning.pressureHigh)
    }

    @Test
    fun `the raw pressure frame is no warning, its byte 2 is only the high byte`() {
        assertNull(LaifenWaveProCodec.decodeTelemetry(LaifenFrame.decode(WaveProPackets.RAW_PRESSURE_HIGH_BYTE)!!))
    }

    // --- writing ---

    @Test
    fun `switch commands are long frames from the app`() {
        assertArrayEquals(Packets.hex("AA-02-07-00-00-01-01-AF"), LaifenWaveProCodec.encodeSwitch(Switch.DEEP_CLEAN, true))
        assertArrayEquals(Packets.hex("AA-02-02-00-00-01-00-AB"), LaifenWaveProCodec.encodeSwitch(Switch.FLIGHT_MODE, false))
        assertArrayEquals(Packets.hex("AA-01-0C-00-00-01-01-A7"), LaifenWaveProCodec.encodeSwitch(Switch.REMINDER_30S, true))
        assertArrayEquals(Packets.hex("AA-02-12-00-00-01-01-BA"), LaifenWaveProCodec.encodeSwitch(Switch.SPIN_DRY, true))
        // Commands not known for certain are never built.
        listOf(Switch.LIFT_TO_WAKE, Switch.CHILD_LOCK, Switch.MOTOR).forEach { assertNull(LaifenWaveProCodec.encodeSwitch(it, true)) }
    }

    @Test
    fun `the pressure warning goes back with the threshold the brush reported`() {
        val payload = LaifenFrame.decode(WaveProPackets.STATUS_IDLE)!!.payload // bytes 26-29: 01 01 4A 01
        assertArrayEquals(Packets.hex("AA-02-0B-00-00-04-00-01-4A-01-ED"), LaifenWaveProCodec.encodeSwitch(Switch.PRESSURE_WARNING, false, payload))
        assertNull(LaifenWaveProCodec.encodeSwitch(Switch.PRESSURE_WARNING, false)) // no status yet: nothing to send back
    }

    @Test
    fun `brushing time per mode, seconds big-endian`() {
        assertArrayEquals(Packets.hex("AA-02-00-00-00-03-02-01-2C-84"), LaifenWaveProCodec.encodeBrushingDuration(2, 300))
    }

    @Test
    fun `power, built the way UrbanTechIO sends it, matches their bytes`() {
        assertArrayEquals(Packets.hex("AA-01-08-00-00-01-01-A3"), LaifenFrame.write(0x0108, byteArrayOf(1)))
    }

    @Test
    fun `other commands and short payloads give nothing`() {
        assertNull(LaifenWaveProCodec.decode(LaifenFrame.decode(frame(0x5A, 2, 0x0109, status()))!!))
        assertNull(LaifenWaveProCodec.decode(LaifenFrame.decode(frame(0x5A, 2, 0x0103, ByteArray(20)))!!))
    }

    // --- driver and session ---

    @Test
    fun `claims LFTB02 brushes only, experimental, changes only what is known`() {
        assertTrue(LaifenWaveProDriver.recognizes(Advertisement("LFTB02-S-412B")))
        assertFalse(LaifenWaveProDriver.recognizes(Advertisement("LFTB01-P-1DEE")))
        assertFalse(LaifenWaveProDriver.recognizes(Advertisement("LFTB01-SE-0001")))
        assertEquals(SupportLevel.EXPERIMENTAL, LaifenWaveProDriver.supportLevel)
        assertTrue(LaifenWaveProDriver.changesBrush)
        val writable = LaifenWaveProDriver.capabilities.switches.filterValues { it == Access.READ_WRITE }.keys
        assertEquals(
            setOf(
                Switch.REMINDER_30S, Switch.FLIGHT_MODE, Switch.HIGH_FREQUENCY, Switch.DEEP_CLEAN, Switch.ANTI_SPLASH,
                Switch.POWER_RAMP_UP, Switch.SPIN_DRY, Switch.PRESSURE_WARNING, Switch.BRISTLE_PROTECTION,
            ),
            writable,
        )
        val modes = LaifenWaveProDriver.capabilities.modes
        assertEquals(listOf(0, 1, 2, 3), modes.map { it.index })
        assertEquals(listOf(false, false, false, true), modes.map { it.highFrequency })
        assertEquals(Switch.HIGH_FREQUENCY, modes[3].requires)
        modes.forEach { m -> assertEquals(listOf(1..10, 1..10, 1..10), listOf(STRENGTH, RANGE, SPEED).map { m.spec(it)!!.range }) }
    }

    // --- modes ---

    /** The 44-byte mode table as laid out in [LaifenWaveProCodec]: zones off, every entry with its index. */
    private fun modeTable(active: Int = 0, values: Map<Int, List<Int>> = defaultModes): ByteArray {
        val p = ByteArray(44)
        p[0] = active.toByte()
        val entries = mapOf(0 to 6, 4 to 10, 5 to 14, 1 to 19, 6 to 23, 7 to 27, 2 to 32, 8 to 36, 9 to 40)
        entries.forEach { (index, at) -> p[at] = index.toByte(); listOf(5, 5, 5).forEachIndexed { i, v -> p[at + 1 + i] = v.toByte() } }
        values.forEach { (mode, v) ->
            val at = if (mode == 3) 2 else entries.getValue(mode) + 1
            v.forEachIndexed { i, x -> p[at + i] = x.toByte() }
        }
        return p
    }

    private val defaultModes = mapOf(0 to listOf(3, 4, 5), 1 to listOf(5, 6, 7), 2 to listOf(8, 9, 10), 3 to listOf(10, 2, 6))

    private fun settings(s: Int, r: Int, v: Int) = ModeSettings.of(STRENGTH to s, RANGE to r, SPEED to v)

    @Test
    fun `the mode table request is the vendor app's`() {
        assertArrayEquals(Packets.hex("AA-41-09-00-00-00-E2"), LaifenWaveProCodec.requestModes())
        val f = LaifenFrame.decode(LaifenWaveProCodec.requestModes())!!
        assertEquals(LaifenFrame.Function.READ, f.function)
        assertEquals(0x0109, f.command)
    }

    @Test
    fun `the mode table is read as amplitude, angle and speed`() {
        val modes = LaifenWaveProCodec.decodeModes(LaifenFrame.decode(frame(0x5A, 3, 0x0109, modeTable()))!!)!!
        assertEquals(settings(3, 4, 5), modes[0])
        assertEquals(settings(5, 6, 7), modes[1])
        assertEquals(settings(8, 9, 10), modes[2])
        assertEquals(settings(10, 2, 6), modes[3])
        // Too short (the app's 19-byte form of another model) or not from the brush: not a Wave Pro table.
        assertNull(LaifenWaveProCodec.decodeModes(LaifenFrame.decode(frame(0x5A, 3, 0x0109, ByteArray(19)))!!))
        assertNull(LaifenWaveProCodec.decodeModes(LaifenFrame.decode(frame(0xAA, 0, 0x0109, modeTable()))!!))
    }

    @Test
    fun `mode writes are the vendor app's`() {
        // index, amplitude, angle, speed – Tb92ModeActivity sends the three sliders unchanged.
        val write = LaifenFrame.decode(LaifenWaveProCodec.encodeModeSettings(2, settings(7, 3, 9)))!!
        assertEquals(LaifenFrame.Function.WRITE, write.function)
        assertEquals(0x0109, write.command)
        assertArrayEquals(byteArrayOf(2, 7, 3, 9), write.payload)
        assertArrayEquals(byteArrayOf(1), LaifenFrame.decode(LaifenWaveProCodec.encodeSelectMode(1))!!.payload)
        assertTrue(runCatching { LaifenWaveProCodec.encodeModeSettings(0, settings(0, 3, 9)) }.isFailure)
        assertTrue(runCatching { LaifenWaveProCodec.encodeSelectMode(4) }.isFailure) // zones aren't selected
    }

    /**
     * A brush that applies switch, duration and mode writes and answers with a status, like the
     * real one; it answers a read request with its mode table. Reads are kept apart from writes.
     */
    private inner class FakeWavePro(initial: ByteArray? = null, var table: ByteArray = modeTable()) : BrushLink {
        private var current: ByteArray = initial ?: status()
        val subscribed = mutableListOf<UUID>()
        val writes = mutableListOf<ByteArray>()
        val requests = mutableListOf<ByteArray>()
        var applies = true
        lateinit var session: io.github.damnms.buerstli.domain.BrushSession
        override suspend fun read(characteristic: UUID): ByteArray = ByteArray(0)
        override suspend fun enableNotifications(characteristic: UUID) { subscribed += characteristic }
        override suspend fun write(characteristic: UUID, data: ByteArray) {
            val f = LaifenFrame.decode(data)!!
            if (f.function == LaifenFrame.Function.READ) {
                requests += data
                if (f.command == 0x0109) session.onNotification(characteristic, frame(0x5A, 3, 0x0109, table))
                return
            }
            writes += data
            if (applies && f.command == 0x0109) {
                val m = f.payload[0].toInt()
                if (f.payload.size == 1) {
                    current = current.copyOf().also { it[0] = m.toByte() }
                    table = table.copyOf().also { it[0] = m.toByte() }
                } else {
                    val at = mapOf(0 to 7, 1 to 20, 2 to 33, 3 to 2).getValue(m)
                    table = table.copyOf().also { t -> f.payload.copyInto(t, at, 1, 4) }
                }
            }
            if (applies) {
                val byteOf = mapOf(
                    0x010C to 3, 0x0202 to 1, 0x0203 to 12, 0x0207 to 15, 0x0210 to 16, 0x0211 to 24, 0x0212 to 25,
                    0x020B to 26, 0x0213 to 30,
                )
                byteOf[f.command]?.let { at -> current = current.copyOf().also { s -> f.payload.copyInto(s, at) } }
                if (f.command == 0x0200) {
                    val m = f.payload[0].toInt()
                    current = current.copyOf().also { s -> s[4 + 2 * m] = f.payload[1]; s[5 + 2 * m] = f.payload[2] }
                }
            }
            session.onNotification(characteristic, frame(0x5A, 2, 0x0103, current))
        }
    }

    private fun connected(link: FakeWavePro) = LaifenWaveProDriver.open(link).also { link.session = it }

    @Test
    fun `listens, keeps telemetry across status frames and forgets the warning after brushing`() = runTest {
        val link = FakeWavePro()
        val session = connected(link).apply { start() }
        val ch = LaifenWaveV1Codec.CHARACTERISTIC

        assertEquals(listOf(ch), link.subscribed)
        session.onNotification(ch, WaveProPackets.VERSION)
        session.onNotification(ch, WaveProPackets.STATUS_BRUSHING)
        session.onNotification(ch, WaveProPackets.TELEMETRY_WARNING)
        assertEquals(23, session.state.value.brushingSeconds)
        assertEquals(true, session.state.value.pressureHigh)

        session.onNotification(ch, WaveProPackets.STATUS_BRUSHING) // periodic status while brushing
        assertEquals(23, session.state.value.brushingSeconds)
        assertEquals(true, session.state.value.pressureHigh)
        assertEquals("V1024.T03.B00.H10.D109", session.state.value.firmwareVersion)

        session.onNotification(ch, WaveProPackets.STATUS_STOPPED)
        assertEquals(23, session.state.value.brushingSeconds) // what was brushed stays visible
        assertNull(session.state.value.pressureHigh)

        session.onNotification(ch, Packets.MODE2_ACTIVE) // other formats: ignored
        assertEquals(82, session.state.value.batteryPercent)
        assertTrue(link.writes.isEmpty())
    }

    @Test
    fun `switching is confirmed by the next status`() = runTest {
        val link = FakeWavePro(status(antiSplash = 0))
        val session = connected(link).apply { start() }
        assertEquals(CommandResult.Confirmed, session.execute(BrushCommand.SetSwitch(Switch.ANTI_SPLASH, true)))
        assertArrayEquals(Packets.hex("AA-02-10-00-00-01-01-B8"), link.writes.single())
    }

    @Test
    fun `a brush that ignores the write is reported`() = runTest {
        val link = FakeWavePro(status(antiSplash = 0)).apply { applies = false }
        val session = connected(link).apply { start() }
        assertEquals(CommandResult.NotApplied, session.execute(BrushCommand.SetSwitch(Switch.ANTI_SPLASH, true)))
    }

    @Test
    fun `no high frequency during deep clean, the vendor app refuses it too`() = runTest {
        val link = FakeWavePro(status(deepClean = 1, hf = 0))
        val session = connected(link).apply { start() }
        link.session.onNotification(LaifenWaveV1Codec.CHARACTERISTIC, frame(0x5A, 2, 0x0103, status(deepClean = 1, hf = 0)))
        assertEquals(CommandResult.Blocked(Switch.DEEP_CLEAN), session.execute(BrushCommand.SetSwitch(Switch.HIGH_FREQUENCY, true)))
        assertTrue(link.writes.isEmpty())
        // Switching it off is always fine.
        assertEquals(CommandResult.Confirmed, session.execute(BrushCommand.SetSwitch(Switch.HIGH_FREQUENCY, false)))
    }

    @Test
    fun `the pressure warning is switched with the threshold from the last status`() = runTest {
        val link = FakeWavePro(status(overPressure = 1, pressureLevel = listOf(0x00, 0xDC, 0x01)))
        val session = connected(link).apply { start() }
        link.session.onNotification(LaifenWaveV1Codec.CHARACTERISTIC, frame(0x5A, 2, 0x0103, status(overPressure = 1, pressureLevel = listOf(0x00, 0xDC, 0x01))))
        assertEquals(CommandResult.Confirmed, session.execute(BrushCommand.SetSwitch(Switch.PRESSURE_WARNING, false)))
        assertArrayEquals(byteArrayOf(0x00, 0x00, 0xDC.toByte(), 0x01), LaifenFrame.decode(link.writes.single())!!.payload)
    }

    @Test
    fun `unknown commands are never sent`() = runTest {
        val link = FakeWavePro()
        val session = connected(link).apply { start() }
        assertEquals(CommandResult.Unsupported, session.execute(BrushCommand.SetSwitch(Switch.LIFT_TO_WAKE, false)))
        // Before the first status there is no threshold to send back with the pressure warning.
        assertEquals(CommandResult.Unsupported, session.execute(BrushCommand.SetSwitch(Switch.PRESSURE_WARNING, false)))
        assertEquals(CommandResult.UnknownMode(4), session.execute(BrushCommand.ActivateMode(4)))
        assertTrue(link.writes.isEmpty())
    }

    @Test
    fun `the mode table is asked for once on start and shown`() = runTest {
        val link = FakeWavePro()
        val session = connected(link).apply { start() }
        assertEquals(1, link.requests.size)
        assertTrue(link.writes.isEmpty())
        assertEquals(settings(8, 9, 10), session.state.value.modes[2])
        // A status doesn't wipe the modes.
        session.onNotification(LaifenWaveV1Codec.CHARACTERISTIC, frame(0x5A, 2, 0x0103, status(mode = 2)))
        assertEquals(settings(3, 4, 5), session.state.value.modes[0])
        assertEquals(2, session.state.value.activeModeIndex)
    }

    @Test
    fun `changing a mode writes it, makes it active and reads the table back`() = runTest {
        val link = FakeWavePro(status(mode = 0))
        val session = connected(link).apply { start() }
        assertEquals(CommandResult.Confirmed, session.execute(BrushCommand.ChangeModeSettings(1, settings(2, 10, 4))))
        assertEquals(listOf(listOf(1, 2, 10, 4), listOf(1)), link.writes.map { w -> LaifenFrame.decode(w)!!.payload.map { it.toInt() } })
        assertEquals(2, link.requests.size) // on start, and to confirm
        assertEquals(settings(2, 10, 4), session.state.value.modes[1])
        assertEquals(1, session.state.value.activeModeIndex)
    }

    @Test
    fun `using a mode is confirmed by the status`() = runTest {
        val link = FakeWavePro(status(mode = 0))
        val session = connected(link).apply { start() }
        assertEquals(CommandResult.Confirmed, session.execute(BrushCommand.ActivateMode(2)))
        assertArrayEquals(byteArrayOf(2), LaifenFrame.decode(link.writes.single())!!.payload)
    }

    @Test
    fun `a brush that ignores a mode change is reported`() = runTest {
        val link = FakeWavePro(status(mode = 0)).apply { applies = false }
        val session = connected(link).apply { start() }
        assertEquals(CommandResult.NotApplied, session.execute(BrushCommand.ChangeModeSettings(1, settings(2, 10, 4))))
    }

    @Test
    fun `modes are checked before anything is sent`() = runTest {
        val link = FakeWavePro(status(hf = 0))
        val session = connected(link).apply { start() }
        assertTrue(session.execute(BrushCommand.ChangeModeSettings(0, settings(0, 5, 5))) is CommandResult.Invalid)
        assertTrue(session.execute(BrushCommand.ChangeModeSettings(0, settings(5, 11, 5))) is CommandResult.Invalid)
        assertEquals(CommandResult.Unavailable(Switch.HIGH_FREQUENCY), session.execute(BrushCommand.ActivateMode(3)))
        assertEquals(
            CommandResult.Unavailable(Switch.HIGH_FREQUENCY),
            session.execute(BrushCommand.ChangeModeSettings(3, settings(5, 5, 5))),
        )
        assertTrue(link.writes.isEmpty())
    }

    @Test
    fun `brushing time goes to all four modes, as the vendor app sends it`() = runTest {
        val link = FakeWavePro(status(mode = 1, durations = listOf(120, 120, 120, 120)))
        val session = connected(link).apply { start() }
        assertEquals(CommandResult.Confirmed, session.execute(BrushCommand.ChangeBrushingDuration(150)))
        assertEquals(listOf(0, 1, 2, 3), link.writes.map { LaifenFrame.decode(it)!!.payload[0].toInt() })
        assertEquals(150, session.state.value.brushingDurationSeconds)
    }

    @Test
    fun `brushing times the app doesn't offer are refused before sending`() = runTest {
        val link = FakeWavePro()
        val session = connected(link).apply { start() }
        assertTrue(session.execute(BrushCommand.ChangeBrushingDuration(45)) is CommandResult.Invalid)
        assertTrue(session.execute(BrushCommand.ChangeBrushingDuration(100)) is CommandResult.Invalid)
        assertTrue(link.writes.isEmpty())
    }
}
