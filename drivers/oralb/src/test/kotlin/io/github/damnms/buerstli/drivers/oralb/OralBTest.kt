package io.github.damnms.buerstli.drivers.oralb

import io.github.damnms.buerstli.domain.Activity
import io.github.damnms.buerstli.domain.Advertisement
import io.github.damnms.buerstli.domain.BrushCommand
import io.github.damnms.buerstli.domain.BrushHeadLeft
import io.github.damnms.buerstli.domain.BrushLink
import io.github.damnms.buerstli.domain.BrushingRecord
import io.github.damnms.buerstli.domain.CommandResult
import io.github.damnms.buerstli.domain.Light
import io.github.damnms.buerstli.domain.ModeName
import io.github.damnms.buerstli.domain.NoLink
import io.github.damnms.buerstli.domain.SupportLevel
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.Instant
import java.util.UUID

/**
 * Real advertisements from the test suite of oralb-ble (MIT), the library behind Home Assistant's
 * Oral-B integration. Expected values are what oralb-ble itself decodes for the same bytes.
 */
class OralBTest {
    fun hex(s: String) = s.split("-").map { it.toInt(16).toByte() }.toByteArray()
    private fun decode(s: String) = OralBCodec.decode(hex(s))!!
    private fun ad(s: String) = Advertisement(name = "Oral-B Toothbrush", manufacturerData = mapOf(0x00DC to hex(s)))

    @Test
    fun `Triumph D36 while brushing`() {
        val s = decode("02-01-08-03-00-00-00-01-01-00-04")
        assertEquals("Triumph D36", s.modelName)
        assertEquals(Activity.BRUSHING, s.activity)
        assertEquals(ModeName.DAILY_CLEAN, s.modeName)
        assertEquals(0, s.brushingSeconds)
        assertEquals(false, s.pressureHigh)
        assertEquals(1, s.sector)
        assertEquals(4, s.sectorCount)
    }

    @Test
    fun `iO Series idle uses the iO mode table and hides the stale sector`() {
        val s = decode("06-32-6B-02-72-00-00-01-01-00-04")
        assertEquals("iO Series", s.modelName)
        assertEquals(Activity.STANDBY, s.activity)
        assertEquals(ModeName.SENSITIVE, s.modeName)
        assertNull(s.sector)
    }

    @Test
    fun `Genius D701 with high pressure in Pro Clean`() {
        val s = decode("03-22-0C-03-C0-01-30-07-04-3C-04")
        assertEquals("Genius Series D701", s.modelName)
        assertEquals(true, s.pressureHigh)
        assertEquals(108, s.brushingSeconds)
        assertEquals(ModeName.PRO_CLEAN, s.modeName) // oralb-ble says "turbo", the official app PRO_CLEAN
        assertEquals(4, s.sector)
    }

    @Test
    fun `sector 7 means the last sector, from the count or 4`() {
        assertEquals(6, decode("06-32-6E-03-52-01-28-00-07-00-06").sector)
        val noCount = decode("06-31-32-03-72-02-03-00-07-00-00")
        assertEquals(4, noCount.sector)
        assertNull(noCount.sectorCount)
        assertEquals(4, decode("06-32-6E-03-52-01-00-00-0C-00-06").sector) // upper bits are a display flag
    }

    @Test
    fun `a pressed button says nothing about pressure`() {
        assertNull(decode("06-31-32-03-78-02-03-00-02-00-06").pressureHigh)
        assertEquals(false, decode("06-31-32-03-70-02-03-00-02-00-06").pressureHigh)
    }

    @Test
    fun `other modes and menus`() {
        assertEquals(ModeName.SMART_ADAPT, decode("06-31-32-03-72-00-05-0B-01-00-06").modeName)
        val pro6000 = decode("01-02-05-03-00-00-08-04-01") // short form without sector count
        assertEquals(ModeName.WHITEN, pro6000.modeName)
        assertNull(pro6000.sectorCount)
        val menu = decode("08-36-52-08-32-00-00-05-00-01-00")
        assertEquals(Activity.STANDBY, menu.activity)
        assertEquals(ModeName.SUPER_SENSITIVE, menu.modeName)
    }

    // --- from the official app (see docs/ORAL-B.md): sound, but not seen on a real brush yet ---
    // Hand-made advertisements in the layout above; only the bytes under test differ.

    @Test
    fun `protocol 8 and later name the exact iO series in byte 9`() {
        assertEquals("iO Series 9", decode("08-36-52-08-32-00-00-05-00-01-00").modelName) // real, from oralb-ble
        assertEquals("iO Series 10", decode("08-36-52-02-00-00-00-00-00-10-04").modelName)
        assertEquals("iO Series 4", decode("09-34-52-02-00-00-00-00-00-06-04").modelName)
        assertEquals("iO Series", decode("08-36-52-02-00-00-00-00-00-63-04").modelName) // unknown series
        assertEquals("iO Series", decode("06-32-6B-02-72-00-00-01-01-01-04").modelName) // before protocol 8
    }

    @Test
    fun `the protocol version picks the mode table, so unknown iO models get iO names`() {
        val unknownIo = decode("07-7A-10-03-00-00-10-02-01-00-04")
        assertNull(unknownIo.modelName)
        assertEquals(ModeName.GUM_CARE, unknownIo.modeName)
        assertEquals(ModeName.MASSAGE, decode("05-7A-10-03-00-00-10-03-01-00-04").modeName)
    }

    @Test
    fun `Gentle White, and no mode name for off and settings`() {
        assertEquals(ModeName.GENTLE_WHITE, decode("06-32-6B-03-00-00-10-0C-01-00-04").modeName)
        assertNull(decode("06-32-6B-02-00-00-00-07-00-00-04").modeName) // iO "off"
        assertNull(decode("06-32-6B-02-00-00-00-08-00-00-04").modeName) // iO settings
        assertNull(decode("03-22-0C-02-00-00-00-00-00-00-04").modeName) // older brushes: "off"
    }

    @Test
    fun `newer iO models HCB`() {
        assertEquals("iO Series 5", decode("06-A5-10-02-00-00-00-00-00-00-04").modelName)
        assertEquals("iO Series", decode("06-A6-10-02-00-00-00-00-00-00-04").modelName)
    }

    @Test
    fun `states from the official app`() {
        assertEquals(Activity.PAUSED, decode("06-32-6B-09-00-00-30-00-02-00-04").activity)
        assertEquals(Activity.OFF, decode("06-32-6B-74-00-00-00-00-00-00-04").activity) // transport mode
        assertNull(decode("06-32-6B-07-00-00-00-00-00-00-04").activity) // on the charger, charging not allowed
    }

    @Test
    fun `too short or unknown values give nothing instead of nonsense`() {
        assertNull(OralBCodec.decode(hex("02-01-08-03-00-00-00-01")))
        assertNull(decode("02-01-08-03-00-00-00-63-01-00-04").modeName)
    }

    // --- driver and session ---

    @Test
    fun `recognizes Oral-B by its manufacturer data, is passive, experimental and changes settings`() {
        assertTrue(OralBPassiveDriver.recognizes(ad("02-01-08-02-20-00-00-01-01-00-04")))
        assertFalse(OralBPassiveDriver.recognizes(Advertisement("Oral-B Toothbrush")))
        assertTrue(OralBPassiveDriver.passive)
        assertEquals(SupportLevel.EXPERIMENTAL, OralBPassiveDriver.supportLevel)
        assertTrue(OralBPassiveDriver.capabilities.modes.isEmpty())
        assertTrue(OralBPassiveDriver.changesBrush)
        assertTrue(OralBPassiveDriver.capabilities.switches.isEmpty())
    }

    @Test
    fun `the session lives on advertisements alone`() = runTest {
        val session = OralBPassiveDriver.open(NoLink).apply { start() }

        session.onAdvertisement(ad("02-01-08-02-20-00-00-01-01-00-04"))
        assertEquals(Activity.STANDBY, session.state.value.activity)

        session.onAdvertisement(ad("02-01-08-03-00-00-00-01-01-00-04"))
        assertEquals(Activity.BRUSHING, session.state.value.activity)

        session.onAdvertisement(Advertisement("Oral-B Toothbrush")) // no data: ignored
        assertEquals(Activity.BRUSHING, session.state.value.activity)

        assertEquals(CommandResult.Unsupported, session.execute(BrushCommand.ActivateMode(0)))
    }

    // --- battery over a short connection (layout from the official app, see docs/ORAL-B.md) ---

    @Test
    fun `battery layout depends on the protocol version`() {
        assertEquals(75, OralBCodec.battery(2, hex("4B")))
        assertEquals(75, OralBCodec.battery(6, hex("CB-00-3C-00"))) // top bit is not part of the level
        assertEquals(75, OralBCodec.battery(8, hex("CB-3C-00")))
        assertNull(OralBCodec.battery(2, hex("BD"))) // 189 %: nonsense, not a level
        assertNull(OralBCodec.battery(8, ByteArray(0)))
    }

    /** Answers reads from [values]; records everything, so tests can check nothing is written. */
    private class FakeOralB(val values: Map<UUID, ByteArray> = emptyMap()) : BrushLink {
        val reads = mutableListOf<UUID>()
        var writes = 0
        override suspend fun read(characteristic: UUID): ByteArray {
            reads += characteristic
            return values[characteristic] ?: throw IOException("not found")
        }
        override suspend fun write(characteristic: UUID, data: ByteArray) {
            writes++
            throw IOException("not found")
        }
        override suspend fun enableNotifications(characteristic: UUID) { writes++ }
    }

    private val standby = "08-36-52-02-00-00-00-05-00-01-04"
    private val brushing = "08-36-52-03-00-00-10-05-01-01-04"
    private val paused = "08-36-52-09-00-00-10-05-01-01-04"

    @Test
    fun `wants a short connection for the battery only while the brush is idle`() = runTest {
        val session = OralBPassiveDriver.open(NoLink).apply { start() }
        assertFalse(session.wantsPoll) // nothing heard yet
        session.onAdvertisement(ad(brushing))
        assertFalse(session.wantsPoll)
        session.onAdvertisement(ad(paused))
        assertFalse(session.wantsPoll)
        session.onAdvertisement(ad(standby))
        assertTrue(session.wantsPoll)
    }

    @Test
    fun `a brush without readable history still gives its battery, and keeps it`() = runTest {
        val session = OralBPassiveDriver.open(NoLink).apply { start() }
        session.onAdvertisement(ad(standby))
        val link = FakeOralB(mapOf(OralBCodec.BATTERY to hex("CB-3C-00")))

        try {
            session.poll(link)
            throw AssertionError("expected IOException for the missing history")
        } catch (_: IOException) {
        }

        // The history failed at its first write (the access key already), so it never read a session.
        assertTrue(OralBCodec.BATTERY in link.reads)
        assertFalse(OralBCodec.SESSION_DATA in link.reads)
        assertEquals(75, session.state.value.batteryPercent)
        assertTrue(session.wantsPoll) // the history is still missing
        session.onAdvertisement(ad(brushing)) // advertisements don't wipe the battery
        assertEquals(75, session.state.value.batteryPercent)
        assertEquals(Activity.BRUSHING, session.state.value.activity)
    }

    @Test(expected = IOException::class)
    fun `a failed read is reported to the adapter`() = runTest {
        val session = OralBPassiveDriver.open(NoLink).apply { start() }
        session.onAdvertisement(ad(standby))
        session.poll(FakeOralB())
    }

    // --- brushing history over the same short connection (official app, see docs/ORAL-B.md) ---
    // Hand-made sessions in the app's layout.

    /** 2026-11-04 07:00:00 UTC in the brush's clock: seconds since 2000-01-01. */
    private val time = "70-94-7D-32"

    @Test
    fun `session layout of protocol 8 and later`() {
        // id 0x123 (user 1) · set 2:00, 4 sectors · brushed 2:05 · high pressure 3.5 s · … · Gum Care · battery 80 %
        val r = OralBCodec.session(8, hex("$time-23-21-78-80-7D-00-23-00-00-00-00-00-02-00-01-02-50-00-00"))!!
        assertEquals(BrushingRecord(
            number = 0x123, brushedSeconds = 125, startedAt = Instant.parse("2026-11-04T07:00:00Z"),
            modeName = ModeName.GUM_CARE, targetSeconds = 120, highPressureSeconds = 4,
        ), r)
        assertNull(OralBCodec.session(8, hex("$time-23-21-78-80-7D-00-23-00-00-00-00-00-02-00-01-02-50-00"))) // 22 bytes
    }

    @Test
    fun `session layout up to protocol 5`() {
        // brushed 2:00 · 1 start · Daily Clean · high pressure 12 (x10 up to protocol 3) · … · set 2:00 · id 7
        val r = OralBCodec.session(3, hex("$time-78-00-01-01-0C-00-02-50-78-80-07-00"))!!
        assertEquals(BrushingRecord(
            number = 7, brushedSeconds = 120, startedAt = Instant.parse("2026-11-04T07:00:00Z"),
            modeName = ModeName.DAILY_CLEAN, targetSeconds = 120, highPressureSeconds = 12,
        ), r)
        assertEquals(1, OralBCodec.session(4, hex("$time-78-00-01-01-0C-00-02-50-78-80-07-00"))!!.highPressureSeconds)
    }

    @Test
    fun `no session behind id 0 or the all-0x44 filler, and no date from a clock never set`() {
        assertNull(OralBCodec.session(3, hex("$time-78-00-01-01-0C-00-02-50-78-80-00-00")))
        assertNull(OralBCodec.session(3, ByteArray(16) { 0x44 }))
        assertNull(OralBCodec.session(3, hex("10-00-00-00-78-00-01-01-0C-00-02-50-78-80-07-00"))!!.startedAt)
    }

    @Test
    fun `selecting a session is the only thing ever written, and only in its one form`() {
        assertEquals("02-00", OralBCodec.selectSession(0).joinToString("-") { "%02X".format(it) })
        assertEquals("02-1D", OralBCodec.selectSession(29).joinToString("-") { "%02X".format(it) })
        listOf(-1, 30, 52).forEach { i ->
            try {
                OralBCodec.selectSession(i)
                throw AssertionError("index $i must be refused")
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    /**
     * A brush with [count] sessions (newest has id [count]), battery 80 %; checks every write. Like
     * a real iO6 it refuses session requests until the access key came, if [locked].
     */
    private class FakeHistory(val count: Int, val failAt: Int? = null, val locked: Boolean = true) : BrushLink {
        var selected: Int? = null
        val writes = mutableListOf<String>()
        var unlocked = !locked
        val keys = mutableListOf<String>()
        override suspend fun read(characteristic: UUID): ByteArray = when (characteristic) {
            OralBCodec.BATTERY -> byteArrayOf(0x50, 0, 0)
            OralBCodec.SESSION_DATA -> {
                val i = selected ?: throw IOException("nothing selected")
                if (i == failAt) throw IOException("gone")
                val id = if (i < count) count - i else 0
                OralBTest().hex("70-94-7D-32-%02X-00-78-80-78-00-00-00-00-00-00-00-00-00-01-00-50-00-00".format(id))
            }
            else -> throw IOException("not readable here")
        }
        override suspend fun write(characteristic: UUID, data: ByteArray) {
            val bytes = data.joinToString("-") { "%02X".format(it) }
            if (characteristic == OralBCodec.ACCESS_CONTROL) {
                check(bytes == "4D-47-53") { "unexpected access key $bytes" }
                keys += bytes
                unlocked = true
                return
            }
            writes += bytes
            check(characteristic == OralBCodec.CONFIGURE) { "write to $characteristic" }
            check(data.size == 2 && data[0] == 0x02.toByte()) { "unexpected write $bytes" }
            if (!unlocked) throw IOException("GATT status 8")
            selected = data[1].toInt()
        }
        override suspend fun enableNotifications(characteristic: UUID) {
            check(characteristic == OralBCodec.BRUSH_HEAD) { "subscribed to $characteristic" }
            throw IOException("no brush head reminder on this brush")
        }
    }

    @Test
    fun `the short connection reads battery and history, newest first, until the brush has no more`() = runTest {
        val session = OralBPassiveDriver.open(NoLink).apply { start() }
        session.onAdvertisement(ad(standby))
        val link = FakeHistory(count = 3)

        session.poll(link)

        assertEquals(listOf("02-00", "02-01", "02-02", "02-03"), link.writes)
        assertEquals(listOf(3, 2, 1), session.state.value.history.map { it.number })
        assertEquals(80, session.state.value.batteryPercent)
        assertFalse(session.wantsPoll)
        session.onAdvertisement(ad(brushing))
        assertEquals(3, session.state.value.history.size) // advertisements don't wipe it
    }

    @Test
    fun `at most 30 sessions, and a later failure keeps what was read`() = runTest {
        val full = OralBPassiveDriver.open(NoLink).apply { start(); onAdvertisement(ad(standby)) }
        val link = FakeHistory(count = 100)
        full.poll(link)
        assertEquals(30, full.state.value.history.size)
        assertEquals("02-1D", link.writes.last())

        val partial = OralBPassiveDriver.open(NoLink).apply { start(); onAdvertisement(ad(standby)) }
        partial.poll(FakeHistory(count = 5, failAt = 2))
        assertEquals(2, partial.state.value.history.size)
        assertFalse(partial.wantsPoll)
    }

    @Test
    fun `if not even the first session comes, the adapter hears about it and may try again`() = runTest {
        val session = OralBPassiveDriver.open(NoLink).apply { start(); onAdvertisement(ad(standby)) }
        try {
            session.poll(FakeHistory(count = 5, failAt = 0))
            throw AssertionError("expected IOException")
        } catch (_: IOException) {
        }
        assertEquals(80, session.state.value.batteryPercent)
        assertTrue(session.wantsPoll)
    }

    @Test
    fun `the driver says it can read a history`() {
        assertEquals(SupportLevel.EXPERIMENTAL, OralBPassiveDriver.capabilities.history)
    }

    // --- brush head reminder (official app, see docs/ORAL-B.md) ---

    @Test
    fun `brush head reminder layout depends on the protocol version`() {
        assertEquals(BrushHeadLeft(days = 60, brushingSeconds = 3600), OralBCodec.brushHead(8, hex("00-3C-00-10-0E-05-00-2C-01")))
        assertEquals(BrushHeadLeft(days = 30, brushingSeconds = 1800), OralBCodec.brushHead(5, hex("01-1E-00-08-07")))
        assertNull(OralBCodec.brushHead(8, hex("FF-3C-00-10-0E-00-00-00-00"))) // reminder switched off
        assertNull(OralBCodec.brushHead(5, hex("FF-1E-00-08-07")))
        assertNull(OralBCodec.brushHead(5, hex("05-1E-00-08-07"))) // unknown state on older brushes
        assertNull(OralBCodec.brushHead(8, hex("00-3C-00-10-0E"))) // wrong length for the protocol
        assertNull(OralBCodec.brushHead(5, hex("00-3C-00-10-0E-00-00-00-00")))
    }

    /** Battery and an empty history; the reminder arrives as a notification once subscribed. */
    private class FakeWithReminder(val session: () -> io.github.damnms.buerstli.domain.BrushSession) : BrushLink {
        val subscribed = mutableListOf<UUID>()
        override suspend fun read(characteristic: UUID): ByteArray = when (characteristic) {
            OralBCodec.BATTERY -> byteArrayOf(0x50, 0, 0)
            OralBCodec.SESSION_DATA -> ByteArray(23) // session id 0: no history
            else -> throw IOException("not readable")
        }
        override suspend fun write(characteristic: UUID, data: ByteArray) {
            if (characteristic == OralBCodec.ACCESS_CONTROL) return
            check(characteristic == OralBCodec.CONFIGURE && data.size == 2 && data[0] == 0x02.toByte())
        }
        override suspend fun enableNotifications(characteristic: UUID) {
            subscribed += characteristic
            session().onNotification(characteristic, OralBTest().hex("00-3C-00-10-0E-00-00-00-00"))
        }
    }

    @Test
    fun `the short connection subscribes to the brush head reminder and shows it`() = runTest {
        val session = OralBPassiveDriver.open(NoLink).apply { start(); onAdvertisement(ad(standby)) }
        val link = FakeWithReminder { session }

        session.poll(link)

        assertEquals(listOf(OralBCodec.BRUSH_HEAD), link.subscribed)
        assertEquals(BrushHeadLeft(60, 3600), session.state.value.brushHeadLeft)
        session.onAdvertisement(ad(brushing)) // advertisements don't wipe it
        assertEquals(BrushHeadLeft(60, 3600), session.state.value.brushHeadLeft)
    }

    @Test
    fun `no reminder on the brush is no reason to connect again`() = runTest {
        val session = OralBPassiveDriver.open(NoLink).apply { start(); onAdvertisement(ad(standby)) }
        session.poll(FakeHistory(count = 1)) // its subscription fails
        assertNull(session.state.value.brushHeadLeft)
        assertFalse(session.wantsPoll)
    }

    // --- access control (official app 10.9.2; a real iO6 refused 02 00 with GATT status 8 without it) ---

    @Test
    fun `protocol 7 to 9 get the access key before the first session request, older ones don't`() = runTest {
        assertTrue((7..9).all { OralBCodec.needsAccessKey(it) })
        assertTrue((1..6).none { OralBCodec.needsAccessKey(it) })

        val io6 = OralBPassiveDriver.open(NoLink).apply { start(); onAdvertisement(ad(standby)) } // protocol 8
        val locked = FakeHistory(count = 2)
        io6.poll(locked)
        assertEquals(listOf("4D-47-53"), locked.keys)
        assertEquals(2, io6.state.value.history.size)

        val older = OralBPassiveDriver.open(NoLink).apply { start(); onAdvertisement(ad("06-32-6B-02-72-00-00-01-01-00-04")) }
        val open = FakeHistory(count = 2, locked = false)
        older.poll(open)
        assertTrue(open.keys.isEmpty())
        assertEquals(2, older.state.value.history.size)
    }

    @Test
    fun `the access key is the app's three bytes, and a fresh copy each time`() {
        assertEquals("4D-47-53", OralBCodec.accessKey().joinToString("-") { "%02X".format(it) })
        OralBCodec.accessKey()[0] = 0
        assertEquals(0x4D.toByte(), OralBCodec.accessKey()[0])
    }

    /** The brush head reminder is readable; the real iO6 sent no notification in time. */
    private class FakeReadableReminder(val value: ByteArray) : BrushLink {
        var subscribed = false
        override suspend fun read(characteristic: UUID): ByteArray = when (characteristic) {
            OralBCodec.BATTERY -> byteArrayOf(0x39, 0, 0)
            OralBCodec.SESSION_DATA -> ByteArray(23)
            OralBCodec.BRUSH_HEAD -> value
            else -> throw IOException("not readable")
        }
        override suspend fun write(characteristic: UUID, data: ByteArray) {}
        override suspend fun enableNotifications(characteristic: UUID) { subscribed = true }
    }

    @Test
    fun `the brush head reminder is read, as a real iO6 gave it`() = runTest {
        val session = OralBPassiveDriver.open(NoLink).apply { start(); onAdvertisement(ad(standby)) }
        val link = FakeReadableReminder(hex("00-56-00-EF-4E-00-00-00-00")) // nRF Connect, issue #15
        session.poll(link)
        assertEquals(BrushHeadLeft(days = 86, brushingSeconds = 20207), session.state.value.brushHeadLeft)
        assertFalse(link.subscribed)
    }

    // --- settings (official app 10.9.2, see docs/ORAL-B.md#settings--app-1092) ---

    @Test
    fun `clock and time zone as the app writes them`() {
        assertEquals("70-94-7D-32", OralBCodec.clock(Instant.parse("2026-11-04T07:00:00Z")).joinToString("-") { "%02X".format(it) })
        assertEquals(4, OralBCodec.timeZone(60)[0].toInt())
        assertEquals(8, OralBCodec.timeZone(120)[0].toInt())
        assertEquals(-22, OralBCodec.timeZone(-330)[0].toInt()) // -5:30
        assertEquals(0, OralBCodec.timeZone(0)[0].toInt())
    }

    @Test
    fun `mode cycle, sector timer, ring colour and brush head in their byte forms`() {
        assertEquals(
            listOf(ModeName.DAILY_CLEAN, ModeName.SENSITIVE, ModeName.WHITEN, ModeName.GUM_CARE, ModeName.INTENSE),
            OralBCodec.modeCycle(8, hex("00-01-03-02-04-07-07-07")), // the real iO6
        )
        assertEquals("00-03-07-07-07-07-07-07", OralBCodec.encodeModeCycle(8, listOf(ModeName.DAILY_CLEAN, ModeName.WHITEN))!!.joinToString("-") { "%02X".format(it) })
        assertEquals("01-04-00-00-00-00-00-00", OralBCodec.encodeModeCycle(5, listOf(ModeName.DAILY_CLEAN, ModeName.WHITEN))!!.joinToString("-") { "%02X".format(it) })
        assertNull(OralBCodec.encodeModeCycle(8, emptyList()))
        assertNull(OralBCodec.encodeModeCycle(8, listOf(ModeName.WHITEN, ModeName.WHITEN)))
        assertNull(OralBCodec.encodeModeCycle(8, listOf(ModeName.PRO_CLEAN))) // no number in the iO table

        assertEquals(listOf(30, 30, 30, 30), OralBCodec.sectorTimer(hex("1E-1E-1E-1E-FF-FF-FF-FF")))
        assertNull(OralBCodec.sectorTimer(ByteArray(16))) // the other form
        assertEquals(emptyList<Int>(), OralBCodec.sectorTimer(hex("00-FF-FF-FF-FF-FF-FF-FF"))) // off, as the app writes it
        assertEquals("00-FF-FF-FF-FF-FF-FF-FF", OralBCodec.SECTOR_TIMER_OFF.joinToString("-") { "%02X".format(it) })
        assertEquals("2D-2D-2D-2D-FF-FF-FF-FF", OralBCodec.encodeSectorTimer(45, 4).joinToString("-") { "%02X".format(it) })

        assertEquals(0xFF6400, OralBCodec.ringColor(hex("FF-64-00-00"))) // the real iO6
        assertEquals("12-34-56-00", OralBCodec.encodeRingColor(0x123456).joinToString("-") { "%02X".format(it) })

        assertEquals("00-5A-00-60-54-00-00-00-00", OralBCodec.encodeBrushHead(8, 0).joinToString("-") { "%02X".format(it) })
        assertEquals("00-5A-00-60-54", OralBCodec.encodeBrushHead(5, 0).joinToString("-") { "%02X".format(it) })
        // In use for 14 days: 76 days and 76 × 240 s left, as the app computes it.
        assertEquals("00-4C-00-40-47-00-00-00-00", OralBCodec.encodeBrushHead(8, 14).joinToString("-") { "%02X".format(it) })
        assertEquals("00-1E-00-20-1C-00-00-00-00", OralBCodec.encodeBrushHead(8, 60).joinToString("-") { "%02X".format(it) })
        assertEquals(
            listOf("10-70", "10-71", "10-60", "10-61", "10-30", "10-31"),
            listOf(Light.CHARGING, Light.RAINBOW, Light.OWN_RING_COLOR).flatMap { l ->
                listOf(false, true).map { OralBCodec.light(l, it).joinToString("-") { b -> "%02X".format(b) } }
            },
        )
        assertEquals(listOf("29", "37-29"), listOf(8, 5).map { OralBCodec.announce(it, OralBCodec.Setting.MODE_CYCLE).joinToString("-") { b -> "%02X".format(b) } })
    }

    /**
     * An iO6 as the real one answered (issue #15): locked until the access key, takes every setting
     * it is sent unless [ignores], and records everything written to FF21.
     */
    private class FakeIO6(val ignores: Boolean = false) : BrushLink {
        val values = mutableMapOf(
            OralBCodec.BATTERY to OralBTest().hex("39-FD-02-67-0E-E3-FF-0F-3C-12-23-0B-00-6E-8C-10-00-02"),
            OralBCodec.SESSION_DATA to ByteArray(23),
            OralBCodec.CLOCK to OralBTest().hex("9A-B6-C7-00"),
            OralBCodec.MODE_CYCLE to OralBTest().hex("00-01-03-02-04-07-07-07"),
            OralBCodec.SECTOR_TIMER to OralBTest().hex("1E-1E-1E-1E-FF-FF-FF-FF"),
            OralBCodec.RING_COLOR to OralBTest().hex("FF-64-00-00"),
            OralBCodec.BRUSH_HEAD to OralBTest().hex("00-56-00-EF-4E-00-00-00-00"),
        )
        var unlocked = false
        val commands = mutableListOf<String>()
        val written = mutableListOf<Pair<UUID, String>>()
        override suspend fun read(characteristic: UUID): ByteArray = values[characteristic] ?: throw IOException("not found")
        override suspend fun write(characteristic: UUID, data: ByteArray) {
            val bytes = data.joinToString("-") { "%02X".format(it) }
            if (characteristic == OralBCodec.ACCESS_CONTROL) {
                unlocked = bytes == "4D-47-53"
                return
            }
            if (!unlocked) throw IOException("GATT status 8")
            written += characteristic to bytes
            if (characteristic == OralBCodec.CONFIGURE) commands += bytes else if (!ignores) values[characteristic] = data
        }
        override suspend fun enableNotifications(characteristic: UUID) {}
    }

    @Test
    fun `live pressure as an iO6 sent it while being pushed and let go`() {
        fun p(s: String) = OralBCodec.livePressure(hex(s))!!
        // Lines from the nRF Connect log in #16, in order.
        val start = p("00-9C-08-30-F8-F0-0A-08-17-38")
        assertEquals(OralBCodec.PressureState.TOO_LOW, start.state)
        assertEquals(-2000, start.force) // a signed 16 bit value, not a signed byte 4
        assertEquals(0x089C, start.timestamp)
        assertEquals(28.0, start.motorAngle, 0.001)
        assertEquals(OralBCodec.PressureState.TOO_LOW, p("00-54-0F-19-03-F0-0A-08-17-38").state) // 793
        val fine = p("01-7C-0F-08-04-F0-0A-08-17-38")
        assertEquals(OralBCodec.PressureState.FINE, fine.state)
        assertEquals(1032, fine.force)
        val high = p("02-34-11-9B-0F-D0-07-4C-0F-38")
        assertEquals(OralBCodec.PressureState.TOO_HIGH, high.state)
        assertEquals(3995, high.force)
        assertEquals(20.0, high.motorAngle, 0.001) // the brush backs off
        assertEquals(OralBCodec.PressureState.FINE, p("01-4C-12-47-09-F0-0A-08-17-38").state) // letting go
        assertEquals(OralBCodec.PressureState.TOO_LOW, p("00-EC-12-E0-02-F0-0A-08-17-38").state)
        // Other lengths or an unknown state: nothing.
        assertNull(OralBCodec.livePressure(hex("00-9C-08-30-F8")))
        assertNull(OralBCodec.livePressure(hex("03-9C-08-30-F8-F0-0A-08-17-38")))
    }

    /** The real iO6 from #15: byte 9 = 04. */
    private val io6Standby = "08-36-52-02-00-00-00-05-00-04-04"
    private fun io6() = OralBPassiveDriver.open(NoLink).apply { onAdvertisement(ad(io6Standby)) }

    @Test
    fun `the modes on offer are the official app's list for the iO series`() {
        fun choices(s: String) = OralBCodec.modeChoices(hex(s))
        val five = listOf(ModeName.DAILY_CLEAN, ModeName.SENSITIVE, ModeName.GUM_CARE, ModeName.WHITEN, ModeName.INTENSE)
        assertEquals(five, choices(io6Standby))
        assertEquals(five, choices("09-34-52-02-00-00-00-00-00-06-04")) // iO4
        assertEquals(five, choices("08-36-52-02-00-00-00-00-00-63-04")) // undefined series
        assertEquals(five + ModeName.SUPER_SENSITIVE, choices("08-36-52-02-00-00-00-00-00-02-04")) // iO8
        assertEquals(five + ModeName.SUPER_SENSITIVE + ModeName.TONGUE_CARE, choices("08-36-52-02-00-00-00-00-00-01-04")) // iO9
        assertEquals(five + ModeName.SUPER_SENSITIVE + ModeName.TONGUE_CARE, choices("08-36-52-02-00-00-00-00-00-10-04")) // iO10
        assertNull(choices("06-32-6B-02-72-00-00-01-01-01-04")) // no series before protocol 8
        assertNull(choices("08-20-52-02-00-00-00-05-00-04-04")) // a Genius
    }

    @Test
    fun `a mode taken out can be put back after reconnecting`() = runTest {
        val link = FakeIO6()
        val first = io6()
        first.poll(link)
        val fourModes = listOf(ModeName.DAILY_CLEAN, ModeName.SENSITIVE, ModeName.WHITEN, ModeName.GUM_CARE)
        val r = async { first.execute(BrushCommand.SetModeCycle(fourModes)) }
        runCurrent()
        first.poll(link)
        assertEquals(CommandResult.Confirmed, r.await())

        val again = io6() // Bürstli reconnects: a new session, the brush keeps the four modes
        again.poll(link)
        assertEquals(fourModes, again.state.value.modeCycle)
        assertTrue(ModeName.INTENSE in again.state.value.modeCycleChoices!!)
        val back = async { again.execute(BrushCommand.SetModeCycle(fourModes + ModeName.INTENSE)) }
        runCurrent()
        again.poll(link)
        assertEquals(CommandResult.Confirmed, back.await())
        assertEquals(OralBCodec.MODE_CYCLE to "00-01-03-02-04-07-07-07", link.written.last())
    }

    @Test
    fun `without the app's list the modes are not offered`() = runTest {
        val session = OralBPassiveDriver.open(NoLink).apply { onAdvertisement(ad("08-20-52-02-00-00-00-05-00-04-04")) }
        session.poll(FakeIO6())
        assertNotNull(session.state.value.modeCycle)
        assertNull(session.state.value.modeCycleChoices)
        assertEquals(CommandResult.Unsupported, session.execute(BrushCommand.SetModeCycle(listOf(ModeName.DAILY_CLEAN))))
    }

    @Test
    fun `modes the brush doesn't have are refused`() = runTest {
        val session = io6()
        session.poll(FakeIO6())
        assertEquals(CommandResult.Unsupported, session.execute(BrushCommand.SetModeCycle(listOf(ModeName.TONGUE_CARE))))
        assertFalse(session.hasPendingCommands)
    }

    @Test
    fun `the short connection reads the settings and sets the clock`() = runTest {
        val session = io6()
        val link = FakeIO6()
        session.poll(link)
        val s = session.state.value
        assertEquals(listOf(ModeName.DAILY_CLEAN, ModeName.SENSITIVE, ModeName.WHITEN, ModeName.GUM_CARE, ModeName.INTENSE), s.modeCycle)
        assertEquals(30, s.sectorSeconds)
        assertEquals(0xFF6400, s.ringColor)
        assertEquals(BrushHeadLeft(86, 20207), s.brushHeadLeft)
        assertEquals("26", link.commands.first()) // the clock is announced before anything else
        assertEquals(listOf(OralBCodec.CLOCK, OralBCodec.TIME_ZONE), link.written.drop(1).take(2).map { it.first })
        session.onAdvertisement(ad(brushing)) // advertisements don't wipe them
        assertEquals(30, session.state.value.sectorSeconds)
    }

    @Test
    fun `a setting waits for the short connection and is confirmed by reading it back`() = runTest {
        val session = io6()
        val link = FakeIO6()
        session.poll(link)
        assertFalse(session.wantsPoll)

        val result = async { session.execute(BrushCommand.SetModeCycle(listOf(ModeName.DAILY_CLEAN, ModeName.WHITEN))) }
        runCurrent()
        assertTrue(session.hasPendingCommands)
        assertTrue(session.wantsPoll)
        session.poll(link)
        assertEquals(CommandResult.Confirmed, result.await())
        assertEquals(OralBCodec.MODE_CYCLE to "00-03-07-07-07-07-07-07", link.written.last())
        assertEquals(listOf(ModeName.DAILY_CLEAN, ModeName.WHITEN), session.state.value.modeCycle)
        // The modes taken out stay choosable.
        assertTrue(ModeName.GUM_CARE in session.state.value.modeCycleChoices!!)
        assertFalse(session.hasPendingCommands)
    }

    @Test
    fun `sector timer, ring colour and a new brush head, each as the app writes it`() = runTest {
        val session = io6()
        val link = FakeIO6()
        session.poll(link)

        suspend fun run(command: BrushCommand): CommandResult {
            val r = async { session.execute(command) }
            runCurrent()
            session.poll(link)
            return r.await()
        }
        assertEquals(CommandResult.Confirmed, run(BrushCommand.SetSectorSeconds(45)))
        assertEquals(OralBCodec.SECTOR_TIMER to "2D-2D-2D-2D-FF-FF-FF-FF", link.written.last())
        assertEquals(45, session.state.value.sectorSeconds)

        assertEquals(CommandResult.Confirmed, run(BrushCommand.SetRingColor(0x00FF00)))
        assertEquals(listOf("2F", "10-31"), link.commands.takeLast(2))
        assertEquals(0x00FF00, session.state.value.ringColor)

        assertEquals(CommandResult.Confirmed, run(BrushCommand.SetBrushHeadAge(0)))
        assertEquals(OralBCodec.BRUSH_HEAD to "00-5A-00-60-54-00-00-00-00", link.written.last())
        assertEquals(BrushHeadLeft(90, 21600), session.state.value.brushHeadLeft)

        assertEquals(CommandResult.Confirmed, run(BrushCommand.SetBrushHeadAge(30)))
        assertEquals(BrushHeadLeft(60, 14400), session.state.value.brushHeadLeft)
    }

    @Test
    fun `the area timer goes off and comes back with its areas`() = runTest {
        val session = io6()
        val link = FakeIO6()
        session.poll(link)
        suspend fun run(command: BrushCommand): CommandResult {
            val r = async { session.execute(command) }
            runCurrent()
            session.poll(link)
            return r.await()
        }
        assertEquals(CommandResult.Confirmed, run(BrushCommand.SetSectorSeconds(0)))
        assertEquals(OralBCodec.SECTOR_TIMER to "00-FF-FF-FF-FF-FF-FF-FF", link.written.last())
        assertEquals(0, session.state.value.sectorSeconds)
        assertEquals(CommandResult.Confirmed, run(BrushCommand.SetSectorSeconds(30)))
        assertEquals(OralBCodec.SECTOR_TIMER to "1E-1E-1E-1E-FF-FF-FF-FF", link.written.last())

        // A brush that was already off: back on with the app's four areas.
        link.values[OralBCodec.SECTOR_TIMER] = OralBCodec.SECTOR_TIMER_OFF
        val fresh = io6()
        fresh.poll(link)
        assertEquals(0, fresh.state.value.sectorSeconds)
        val r = async { fresh.execute(BrushCommand.SetSectorSeconds(25)) }
        runCurrent()
        fresh.poll(link)
        assertEquals(CommandResult.Confirmed, r.await())
        assertEquals(OralBCodec.SECTOR_TIMER to "19-19-19-19-FF-FF-FF-FF", link.written.last())
    }

    @Test
    fun `the lights the app has for a brush`() {
        assertEquals(setOf(Light.CHARGING), OralBCodec.lights(hex(io6Standby)))
        assertEquals(setOf(Light.CHARGING, Light.RAINBOW), OralBCodec.lights(hex("09-34-52-02-00-00-00-00-00-06-04"))) // iO4
        assertEquals(setOf(Light.CHARGING), OralBCodec.lights(hex("08-35-52-02-00-00-00-00-00-05-04"))) // iO5, but protocol 8
        assertEquals(emptySet<Light>(), OralBCodec.lights(hex("06-32-6B-02-72-00-00-01-01-01-04")))
    }

    @Test
    fun `lights are sent, and only reported as sent`() = runTest {
        val session = io6()
        val link = FakeIO6()
        session.poll(link)
        assertEquals(setOf(Light.CHARGING, Light.OWN_RING_COLOR), session.state.value.lights)
        val r = async { session.execute(BrushCommand.SetLight(Light.CHARGING, false)) }
        runCurrent()
        session.poll(link)
        assertEquals(CommandResult.Sent, r.await())
        assertEquals("10-70", link.commands.last())
        assertEquals(CommandResult.Unsupported, session.execute(BrushCommand.SetLight(Light.RAINBOW, true))) // not an iO4/5
        assertFalse(session.hasPendingCommands)
    }

    @Test
    fun `a brush that ignores a setting is reported`() = runTest {
        val session = io6()
        val link = FakeIO6(ignores = true)
        session.poll(link)
        val r = async { session.execute(BrushCommand.SetSectorSeconds(45)) }
        runCurrent()
        session.poll(link)
        assertEquals(CommandResult.NotApplied, r.await())
        assertEquals(30, session.state.value.sectorSeconds)
    }

    @Test
    fun `settings the brush didn't report, or values out of range, are refused before anything is sent`() = runTest {
        val session = io6() // nothing read yet
        assertEquals(CommandResult.Unsupported, session.execute(BrushCommand.SetModeCycle(listOf(ModeName.DAILY_CLEAN))))
        assertEquals(CommandResult.Unsupported, session.execute(BrushCommand.SetSectorSeconds(30)))
        assertEquals(CommandResult.Unsupported, session.execute(BrushCommand.SetRingColor(0)))
        assertEquals(CommandResult.Unsupported, session.execute(BrushCommand.SetBrushHeadAge(0)))
        assertEquals(CommandResult.Unsupported, session.execute(BrushCommand.SetLight(Light.OWN_RING_COLOR, false)))
        session.poll(FakeIO6())
        assertEquals(CommandResult.Unsupported, session.execute(BrushCommand.SetBrushHeadAge(7))) // not one the app offers
        assertTrue(session.execute(BrushCommand.SetSectorSeconds(5)) is CommandResult.Invalid)
        assertTrue(session.execute(BrushCommand.SetSectorSeconds(33)) is CommandResult.Invalid)
        assertEquals(CommandResult.Unsupported, session.execute(BrushCommand.SetModeCycle(emptyList())))
        assertEquals(CommandResult.Unsupported, session.execute(BrushCommand.SetSwitch(io.github.damnms.buerstli.domain.Switch.FLIGHT_MODE, true)))
        assertFalse(session.hasPendingCommands)
    }

    @Test
    fun `nothing but the known commands ever goes to FF21`() = runTest {
        val session = io6()
        val link = FakeIO6()
        session.poll(link)
        listOf(
            BrushCommand.SetModeCycle(listOf(ModeName.SENSITIVE)),
            BrushCommand.SetSectorSeconds(20),
            BrushCommand.SetRingColor(0xFFFFFF),
            BrushCommand.SetBrushHeadAge(14),
            BrushCommand.SetSectorSeconds(0),
            BrushCommand.SetLight(Light.CHARGING, true),
            BrushCommand.SetLight(Light.OWN_RING_COLOR, false),
        ).forEach { c ->
            val r = async { session.execute(c) }
            runCurrent()
            session.poll(link)
            r.await()
        }
        val allowed = setOf("26", "29", "2A", "2F", "31", "10-31", "10-30", "10-70", "10-71")
        link.commands.forEach { assertTrue("unexpected $it", it in allowed || Regex("02-[0-1][0-9A-F]").matches(it)) }
    }
}
