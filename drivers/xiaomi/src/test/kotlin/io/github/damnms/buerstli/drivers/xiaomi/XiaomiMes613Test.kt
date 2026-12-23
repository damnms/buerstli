package io.github.damnms.buerstli.drivers.xiaomi

import io.github.damnms.buerstli.domain.Activity
import io.github.damnms.buerstli.domain.Advertisement
import io.github.damnms.buerstli.domain.BrushCommand
import io.github.damnms.buerstli.domain.BrushLink
import io.github.damnms.buerstli.domain.CommandResult
import io.github.damnms.buerstli.domain.KeyKind
import io.github.damnms.buerstli.domain.KeyStatus
import io.github.damnms.buerstli.domain.SupportLevel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.UUID

/**
 * The MES613's login and encrypted messages. The numbers and the transcript are the synthetic test
 * vectors of El3ctro99/MES613-BLE-SDK (TEST-VECTORS.md, GPL-3.0-only): made up, from no real brush.
 */
class XiaomiMes613Test {
    private fun hex(s: String) = s.replace("-", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private val token = hex("0102030405060708090a0b0c")
    private val appRandom = hex("1e1f202122232425262728292a2b2c2d")
    private val brushRandom = hex("3c3d3e3f404142434445464748494a4b")
    private val brushProof = hex("28fce484a0aafcc28e1b541c0508b1de0faa8085d0d42f4f0bf94c11d8fc88a5")
    private val brushKey = hex("b25056b09f3984ec08d03a14c873250a")
    private val appKey = hex("569527b89748d8bd9c470e3e619b30c0")
    private val brushIv = hex("a239eedb")
    private val appIv = hex("04057984")

    /** The real MES613 advertisement from issue #17, the masked address bytes as zeros. */
    private val advertisement = ad("10-59-27-7B-05-00-00-00-4C-E0-00")
    private fun ad(s: String) = Advertisement("xiaomi.toothbrush.24peu", serviceData = mapOf(MiBeaconCodec.SERVICE to hex(s)))

    private fun session(key: ByteArray? = token) = XiaomiLoginSession(setOf(0x7B27), random = { appRandom.copyOf() }).also {
        if (key != null) it.setKey(key)
        it.onAdvertisement(advertisement)
    }

    // --- crypto ---

    @Test
    fun `both proofs match the test vectors`() {
        val keys = MiLoginKeys(token, appRandom, brushRandom)
        assertTrue(keys.isBrushProof(brushProof))
        assertArrayEquals(hex("aa17446706aa3e2dece3f32502a31af3d20274884371b399d87026c69c0f421f"), keys.appProof())
    }

    @Test
    fun `another token doesn't fit the brush's proof`() {
        val other = token.copyOf().also { it[0] = 0 }
        assertFalse(MiLoginKeys(other, appRandom, brushRandom).isBrushProof(brushProof))
    }

    @Test
    fun `messages are encrypted and decrypted like in the test vectors`() {
        val keys = MiLoginKeys(token, appRandom, brushRandom)
        assertArrayEquals(hex("0000" + "5682d212b8" + "cf09d7a1"), keys.seal(0, hex("0520b100f0")))
        assertArrayEquals(hex("0100" + "5cbd12c3dcaf088da713e998" + "fe656cdd"), keys.seal(1, hex("0c20b200020203eb03041104")))
        val opened = keys.open(hex("0200" + "d9f690c9b889f6331d14063a24f49d8e9d74cc8df6f2" + "4e357ce1"))!!
        assertEquals(2, opened.counter)
        assertArrayEquals(hex("1620b200030203eb03000001102a0411040000011043"), opened.plain)
    }

    @Test
    fun `a damaged or too short message doesn't decrypt`() {
        val keys = MiLoginKeys(token, appRandom, brushRandom)
        assertNull(keys.open(hex("0200" + "d9f690c9b889f6331d14063a24f49d8e9d74cc8df6f2" + "4e357ce0")))
        assertNull(keys.open(hex("020000000000")))
    }

    // --- messages ---

    @Test
    fun `questions and answers are built and read as documented`() {
        val battery = MiotProperty(3, 1003, "battery")
        val head = MiotProperty(4, 1041, "head")
        assertArrayEquals(hex("0520b100f0"), MiotMessages.open())
        assertArrayEquals(hex("0c20b200020203eb03041104"), MiotMessages.get(0xB2, listOf(battery, head)))
        val answer = hex("1620b200030203eb03000001102a0411040000011043")
        assertTrue(MiotMessages.isAnswer(answer, 0xB2))
        assertFalse(MiotMessages.isAnswer(answer, 0xB3))
        assertEquals(listOf(42, 67), MiotMessages.values(answer)!!.map { it.number })
    }

    @Test
    fun `two-byte values are little-endian`() {
        // Built: 7/5 (type 0x30) = 300.
        assertEquals(300, MiotMessages.values(hex("0f20b2000301070500000002302c01"))?.single()?.number)
    }

    @Test
    fun `an answer cut short, with rest, an error status or an unknown type isn't read`() {
        val good = "0e20b2000301 03eb03 0000 01 10 2a".replace(" ", "")
        assertEquals(42, MiotMessages.values(hex(good))!!.single().number)
        for (n in 0 until good.length / 2) assertNull(MiotMessages.values(hex(good).copyOf(n)))
        assertNull(MiotMessages.values(hex(good + "00")))
        assertNull(MiotMessages.values(hex("0e20b200030103eb03010001102a"))) // status 1
        assertNull(MiotMessages.values(hex("0e20b200030103eb030000017f2a"))) // type 0x7F
    }

    // --- the whole conversation ---

    /** Replays the transcript of the test vectors: every write must match, answers come at once. */
    private inner class Transcript(private val session: XiaomiLoginSession) : BrushLink {
        private val steps = ArrayDeque(TRANSCRIPT.trim().lines().map { it.trim() })
        val finished get() = steps.isEmpty()
        val written = mutableListOf<String>()

        override suspend fun read(characteristic: UUID): ByteArray = throw IOException("not in the transcript")
        override suspend fun write(characteristic: UUID, data: ByteArray) = throw IOException("0xFE95 takes no confirmed writes here")
        override suspend fun enableNotifications(characteristic: UUID) {}

        override suspend fun writeWithoutResponse(characteristic: UUID, data: ByteArray) {
            val expected = steps.removeFirstOrNull() ?: throw IOException("the transcript ends here")
            val line = ">${number(characteristic)} " + data.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
            assertEquals(expected, line)
            written += line
            while (steps.firstOrNull()?.startsWith("<") == true) {
                val (from, value) = steps.removeFirst().drop(1).split(" ")
                session.onNotification(MiParcels.xiaomi(from.toInt()), hex(value))
            }
        }

        private fun number(uuid: UUID) = uuid.toString().substring(4, 8).toInt(16)
    }

    @Test
    fun `login and first question are byte for byte those of the test vectors`() = runTest {
        val s = session()
        val brush = Transcript(s)
        assertTrue(s.wantsPoll)
        s.poll(brush)
        assertTrue(brush.finished)
        assertEquals(KeyStatus.OK, s.state.value.keyStatus)
        assertEquals(42, s.state.value.batteryPercent)
        // The transcript ends after the first answer: what came is kept, and it isn't tried again.
        assertFalse(s.wantsPoll)
        val notes = s.takeNotes()
        assertTrue("read: battery (3/1003) = 42" in notes)
        assertTrue("read: brush head, unit unknown (4/1041) = 67" in notes)
        assertTrue(notes.last().startsWith("reading stopped at charging state"))
        assertNull(s.state.value.brushHeadWearPercent)
    }

    @Test
    fun `with a wrong token Bürstli stops before its own proof and asks for another`() = runTest {
        val s = session(key = token.copyOf().also { it[0] = 0 })
        val brush = Transcript(s)
        s.poll(brush)
        assertEquals(KeyStatus.WRONG, s.state.value.keyStatus)
        assertNull(s.state.value.batteryPercent)
        assertFalse(brush.written.any { it.startsWith(">25 0000000a") })
        assertFalse(s.wantsPoll)
        s.setKey(token)
        assertTrue(s.wantsPoll)
    }

    /**
     * A brush that answers whatever is asked, with the keys of the test vectors. [cutBrushMessages]
     * sends them in parts, as with small packets.
     */
    private inner class FakeMes613(
        private val session: XiaomiLoginSession,
        private val values: Map<Pair<Int, Int>, Int>,
        private val cutBrushMessages: Boolean = false,
        private val before: ByteArray? = null,
    ) : BrushLink {
        val asked = mutableListOf<List<Pair<Int, Int>>>()
        var mtu: Int? = null
        private var kind = 0
        private var expectedParts = 0
        private var body = ByteArray(0)
        private var counter = 0
        private var proved = false
        private val outgoing = ArrayDeque<ByteArray>()

        override suspend fun read(characteristic: UUID): ByteArray =
            // Real value from issue #17.
            if (characteristic == MiParcels.xiaomi(4)) hex("322E312E335F3131363000000000000000000000") else throw IOException("no")

        override suspend fun write(characteristic: UUID, data: ByteArray) = throw IOException("no confirmed writes")
        override suspend fun requestMtu(mtu: Int): Int = mtu.also { this.mtu = it }
        override suspend fun enableNotifications(characteristic: UUID) {}

        private fun say(characteristic: UUID, value: ByteArray) = session.onNotification(characteristic, value)

        private fun start(characteristic: UUID, kind: Int, message: ByteArray) {
            if (cutBrushMessages) {
                val parts = message.toList().chunked(18)
                parts.forEachIndexed { i, part -> outgoing += MiParcels.bytes(i + 1, 0) + part.toByteArray() }
                say(characteristic, MiParcels.bytes(0, 0, 0, kind, parts.size, 0))
            } else {
                say(characteristic, MiParcels.bytes(0, 0, 2, kind) + message)
            }
        }

        override suspend fun writeWithoutResponse(characteristic: UUID, data: ByteArray) {
            when (characteristic) {
                MiParcels.CONTROL -> assertArrayEquals(hex("24000000"), data)
                MiParcels.FROM_BRUSH -> fromBrush(characteristic, data)
                else -> when {
                    expectedParts > 0 -> {
                        body += data.copyOfRange(2, data.size)
                        if (--expectedParts == 0) {
                            say(characteristic, hex("00000100"))
                            complete(characteristic)
                        }
                    }
                    data.size == 6 && data[2].toInt() == 0 -> {
                        kind = data[3].toInt()
                        expectedParts = data[4].toInt()
                        body = ByteArray(0)
                        say(characteristic, hex("00000101"))
                    }
                    else -> fromBrush(characteristic, data)
                }
            }
        }

        /** Bürstli takes the brush's message: go on with its parts, or with the next message. */
        private fun fromBrush(characteristic: UUID, data: ByteArray) {
            if (data.contentEquals(hex("00000101"))) {
                while (outgoing.isNotEmpty()) say(characteristic, outgoing.removeFirst())
                return
            }
            assertArrayEquals(if (cutBrushMessages) hex("00000100") else hex("00000300"), data)
            if (characteristic == MiParcels.LOGIN && !proved) {
                proved = true
                start(characteristic, 0x0C, brushProof)
            }
        }

        private fun complete(characteristic: UUID) {
            when {
                characteristic == MiParcels.LOGIN && kind == 0x0B -> start(characteristic, 0x0D, brushRandom)
                characteristic == MiParcels.LOGIN && kind == 0x0A -> say(MiParcels.CONTROL, hex("21000000"))
                characteristic == MiParcels.TO_BRUSH -> answer()
            }
        }

        private fun answer() {
            val nonce = appIv + ByteArray(4) + body.copyOf(2) + ByteArray(2)
            val question = AesCcm.decrypt(appKey, nonce, ByteArray(0), body.copyOfRange(2, body.size - 4), body.copyOfRange(body.size - 4, body.size))!!
            if (question[4] == 0xF0.toByte()) {
                encrypted(question)
                return
            }
            assertEquals("only GET", 2, question[4].toInt())
            val properties = (0 until question[5].toInt()).map { question[6 + 3 * it].toInt() to MiParcels.u16(question, 7 + 3 * it) }
            asked.add(properties)
            before?.let { encrypted(it) }
            val entries = properties.map { p ->
                val value = values.getValue(p)
                val type = if (p.first != 7) 0x10 else when (p.second) { 4 -> 0x00; 2, 5 -> 0x30; else -> 0x10 }
                val number = if (type == 0x30) MiParcels.bytes(value, value ushr 8) else MiParcels.bytes(value)
                MiParcels.bytes(p.first, p.second, p.second ushr 8, 0, 0, number.size, type) + number
            }.reduce { a, b -> a + b }
            encrypted(MiParcels.bytes(6 + entries.size, 0x20, question[2].toInt(), 0, 3, properties.size) + entries)
        }

        private fun encrypted(plain: ByteArray) {
            counter += 1
            val number = MiParcels.bytes(counter, 0)
            val nonce = brushIv + ByteArray(4) + number + ByteArray(2)
            start(MiParcels.FROM_BRUSH, 0, number + AesCcm.encrypt(brushKey, nonce, ByteArray(0), plain, 4))
        }
    }

    /** The values El3ctro99's brush reported, as far as they are documented. */
    private val values = mapOf(
        (3 to 1003) to 72, (4 to 1041) to 179, (3 to 1034) to 0,
        (7 to 4) to 0, (7 to 5) to 120, (7 to 6) to 85, (7 to 7) to 85, (7 to 8) to 85, (7 to 2) to 120,
    )

    @Test
    fun `one connection reads everything once, in the order that is known to work`() = runTest {
        val s = session()
        val brush = FakeMes613(s, values)
        s.poll(brush)
        val state = s.state.value
        assertEquals(72, state.batteryPercent)
        assertEquals("2.1.3_1160", state.firmwareVersion)
        assertEquals(KeyStatus.OK, state.keyStatus)
        assertNull(state.activity) // "not charging" doesn't say what it does instead
        assertNull(state.brushHeadWearPercent) // 179 is no percentage
        assertEquals(247, brush.mtu)
        assertEquals(
            listOf(
                listOf(3 to 1003, 4 to 1041), listOf(3 to 1034), listOf(7 to 4), listOf(7 to 5),
                listOf(7 to 6), listOf(7 to 7), listOf(7 to 8), listOf(7 to 2),
            ),
            brush.asked,
        )
        assertTrue("read: deep mode, seconds (7/2) = 120" in s.takeNotes())
        assertFalse(s.wantsPoll)
    }

    @Test
    fun `messages in parts are put together`() = runTest {
        val s = session()
        s.poll(FakeMes613(s, values, cutBrushMessages = true))
        assertEquals(72, s.state.value.batteryPercent)
        assertTrue("read: deep mode, seconds (7/2) = 120" in s.takeNotes())
    }

    @Test
    fun `charging is shown`() = runTest {
        val s = session()
        s.poll(FakeMes613(s, values + ((3 to 1034) to 1)))
        assertEquals(Activity.CHARGING, s.state.value.activity)
    }

    @Test
    fun `a battery level that can't be isn't shown`() = runTest {
        val s = session()
        s.poll(FakeMes613(s, values + ((3 to 1003) to 200)))
        assertNull(s.state.value.batteryPercent)
    }

    @Test
    fun `messages the brush sends by itself go into the log and don't disturb`() = runTest {
        val s = session()
        // An event (opcode 4) as El3ctro99's decoder reads it; made up, no real one is known.
        s.poll(FakeMes613(s, values, before = hex("0c200700040105fa030110b4")))
        assertEquals(72, s.state.value.batteryPercent)
        assertTrue(s.takeNotes().any { it.startsWith("message Bürstli didn't ask for: 0C-20-07-00-04") })
    }

    @Test
    fun `a brush that doesn't answer is an error, and may be tried again`() = runTest {
        val s = session()
        val silent = object : BrushLink {
            override suspend fun read(characteristic: UUID): ByteArray = throw IOException("no")
            override suspend fun write(characteristic: UUID, data: ByteArray) {}
            override suspend fun enableNotifications(characteristic: UUID) {}
        }
        var error: IOException? = null
        try {
            s.poll(silent)
        } catch (e: IOException) {
            error = e
        }
        assertEquals("the brush didn't answer on 0019", error?.message)
        assertNull(s.state.value.keyStatus)
        assertTrue(s.wantsPoll)
    }

    // --- listening with the bindkey ---

    private val bindkey = ByteArray(16) { (0x40 + it).toByte() } // made up

    /**
     * Built: a frame like the real one from issue #17 (same frame control, product id and counters,
     * address bytes as zeros), encrypted with the made-up key.
     */
    private fun broadcast(plain: String, counter: Int = 0xA2, key: ByteArray = bindkey): Advertisement {
        val header = hex("5859277B") + MiParcels.bytes(counter) + hex("0000004CE000")
        val extended = hex("040000")
        val nonce = header.copyOfRange(5, 11) + header.copyOfRange(2, 5) + extended
        val sealed = AesCcm.encrypt(key, nonce, byteArrayOf(0x11), hex(plain), 4)
        val frame = header + sealed.copyOf(sealed.size - 4) + extended + sealed.copyOfRange(sealed.size - 4, sealed.size)
        return Advertisement("xiaomi.toothbrush.24peu", serviceData = mapOf(MiBeaconCodec.SERVICE to frame))
    }

    /** The real encrypted frame from issue #17, the masked address bytes as zeros. */
    private val realBroadcast = "58-59-27-7B-A2-00-00-00-4C-E0-00-70-E0-7B-43-04-00-00-EE-E9-46-9E"

    @Test
    fun `the real encrypted frame is taken apart as expected`() {
        val beacon = MiBeaconCodec.parse(hex(realBroadcast))!!
        assertEquals(0x7B27, beacon.productId)
        assertEquals(0xA2, beacon.frameCounter)
        assertTrue(beacon.encrypted)
        assertEquals(5, beacon.version)
        assertEquals(11, beacon.objectsStart) // then 4 bytes of data, 3 of counter, 4 of tag
        assertEquals("MiBeacon V5, product 0x7B27, encrypted, bound, standard auth", describeMiBeacon(hex(realBroadcast)))
    }

    @Test
    fun `with the bindkey, what the brush broadcasts goes into the log, known or not`() {
        val s = session()
        assertEquals(KeyStatus.MISSING, s.state.value.optionalKeyStatus)
        s.setOptionalKey(bindkey)
        assertNull(s.state.value.optionalKeyStatus) // nothing encrypted heard yet
        s.takeNotes()
        s.onAdvertisement(broadcast("034C0149"))
        assertEquals(KeyStatus.OK, s.state.value.optionalKeyStatus)
        assertEquals(listOf("decrypted: object 0x4C03 = 49 (property 3/1003)"), s.takeNotes())
        s.onAdvertisement(broadcast("034C0149")) // repeated
        assertTrue(s.takeNotes().isEmpty())
        s.onAdvertisement(broadcast("05400107", counter = 0xA3))
        s.onAdvertisement(broadcast("09300107", counter = 0xA4))
        assertEquals(
            listOf("decrypted: object 0x4005 = 07 (property 0/1005)", "decrypted: object 0x3009 = 07 (unknown)"),
            s.takeNotes(),
        )
    }

    @Test
    fun `object ids of MIoT properties are taken apart`() {
        assertEquals(3 to 1003, miotProperty(0x4C03)) // battery, seen on El3ctro99's brush
        assertEquals(3 to 1034, miotProperty(0x4C22))
        assertEquals(4 to 1041, miotProperty(0x5029))
        for (id in listOf(0x0010, 0x100A, 0x3003, 0x4E03, 0x8C03, 0xCC03)) assertNull(miotProperty(id))
    }

    @Test
    fun `the battery level the brush broadcasts is shown`() {
        val s = session(key = null)
        s.setOptionalKey(bindkey)
        // The object El3ctro99's brush sent (issue #17), encrypted with the made-up key.
        s.onAdvertisement(broadcast("034C0149"))
        assertEquals(73, s.state.value.batteryPercent)
        s.onAdvertisement(broadcast("034C01C8", counter = 0xA3)) // 200 can't be
        assertEquals(73, s.state.value.batteryPercent)
    }

    @Test
    fun `a battery level read with the token isn't replaced by an old broadcast`() = runTest {
        val s = session()
        s.setOptionalKey(bindkey)
        s.onAdvertisement(broadcast("034C0149"))
        assertEquals(73, s.state.value.batteryPercent)
        s.onAdvertisement(advertisement)
        s.poll(FakeMes613(s, values))
        assertEquals(72, s.state.value.batteryPercent)
        s.onAdvertisement(broadcast("034C0149"))
        assertEquals(72, s.state.value.batteryPercent)
        assertEquals(KeyStatus.OK, s.state.value.optionalKeyStatus)
    }

    @Test
    fun `what Bürstli knows from other Xiaomi brushes is shown`() {
        val s = session()
        s.setOptionalKey(bindkey)
        s.onAdvertisement(broadcast("0A100137"))
        assertEquals(55, s.state.value.batteryPercent)
        s.onAdvertisement(broadcast("0330020000", counter = 0xA3))
        assertEquals(Activity.BRUSHING, s.state.value.activity)
        assertEquals(55, s.state.value.batteryPercent)
    }

    @Test
    fun `the bindkey works without the token, and the token without the bindkey`() {
        val s = session(key = null)
        s.setOptionalKey(bindkey)
        s.onAdvertisement(broadcast("0A100137"))
        assertEquals(55, s.state.value.batteryPercent)
        assertEquals(KeyStatus.MISSING, s.state.value.keyStatus)
        assertFalse(s.wantsPoll)
        s.setOptionalKey(null)
        s.setKey(token)
        assertEquals(KeyStatus.MISSING, s.state.value.optionalKeyStatus)
        s.onAdvertisement(advertisement)
        assertTrue(s.wantsPoll)
    }

    @Test
    fun `a wrong bindkey says so and leaves the token alone`() {
        val s = session()
        s.setOptionalKey(ByteArray(16))
        s.onAdvertisement(ad(realBroadcast))
        assertEquals(KeyStatus.WRONG, s.state.value.optionalKeyStatus)
        assertNull(s.state.value.keyStatus)
        s.onAdvertisement(advertisement)
        assertTrue(s.wantsPoll)
    }

    @Test
    fun `a bindkey entered after brushing is tried on the last frame at once`() {
        val s = session()
        s.onAdvertisement(broadcast("0A100137"))
        assertEquals(KeyStatus.MISSING, s.state.value.optionalKeyStatus)
        s.setOptionalKey(bindkey)
        assertEquals(KeyStatus.OK, s.state.value.optionalKeyStatus)
        assertEquals(55, s.state.value.batteryPercent)
    }

    @Test
    fun `Bürstli doesn't connect while the brush broadcasts something`() {
        val s = session()
        assertTrue(s.wantsPoll)
        s.onAdvertisement(ad(realBroadcast))
        assertFalse(s.wantsPoll)
        s.onAdvertisement(advertisement)
        assertTrue(s.wantsPoll)
    }

    @Test
    fun `reading with the token keeps what the bindkey told`() = runTest {
        val s = session()
        s.setOptionalKey(bindkey)
        s.onAdvertisement(broadcast("034C0107"))
        s.onAdvertisement(advertisement)
        s.poll(FakeMes613(s, values))
        assertEquals(72, s.state.value.batteryPercent)
        assertEquals(KeyStatus.OK, s.state.value.keyStatus)
        assertEquals(KeyStatus.OK, s.state.value.optionalKeyStatus)
    }

    // --- when to connect ---

    @Test
    fun `without a token Bürstli asks for it and doesn't connect`() {
        val s = session(key = null)
        assertEquals(KeyStatus.MISSING, s.state.value.keyStatus)
        assertFalse(s.wantsPoll)
        s.setKey(token)
        assertTrue(s.wantsPoll)
        s.setKey(null)
        assertEquals(KeyStatus.MISSING, s.state.value.keyStatus)
        assertFalse(s.wantsPoll)
    }

    @Test
    fun `only a brush that is set up and takes this login is connected to`() {
        assertTrue(XiaomiLoginSession.takesLogin(0x5910)) // set up, issue #17
        assertFalse(XiaomiLoginSession.takesLogin(0x5A30)) // waiting to be set up, El3ctro99's notes
        assertFalse(XiaomiLoginSession.takesLogin(0x5510)) // another login
        assertFalse(XiaomiLoginSession.takesLogin(0x5990)) // mesh
        val s = XiaomiLoginSession(setOf(0x7B27))
        s.setKey(token)
        repeat(2) { s.onAdvertisement(ad("30-5A-27-7B-05-00-00-00-4C-E0-00-08")) }
        assertFalse(s.wantsPoll)
        assertEquals(1, s.takeNotes().size)
    }

    @Test
    fun `other brushes' frames are ignored`() {
        val s = XiaomiLoginSession(setOf(0x7B27))
        s.setKey(token)
        s.onAdvertisement(ad("10-59-94-3B-05-00-00-00-4C-E0-00"))
        assertFalse(s.wantsPoll)
    }

    @Test
    fun `the driver is experimental, asks for the 12-byte token and changes nothing`() = runTest {
        assertEquals(SupportLevel.EXPERIMENTAL, XiaomiMes613Driver.supportLevel)
        assertTrue(XiaomiMes613Driver.passive && XiaomiMes613Driver.connectsBriefly)
        assertFalse(XiaomiMes613Driver.changesBrush)
        assertEquals(12, XiaomiMes613Driver.key.bytes)
        assertEquals(KeyKind.LOGIN, XiaomiMes613Driver.key.kind)
        assertEquals(16, XiaomiMes613Driver.optionalKey.bytes)
        assertEquals(KeyKind.BROADCAST, XiaomiMes613Driver.optionalKey.kind)
        assertTrue(XiaomiMes613Driver.recognizes(advertisement))
        assertEquals(CommandResult.Unsupported, session().execute(BrushCommand.ActivateMode(0)))
    }

    private companion object {
        /** > Bürstli writes, < the brush notifies; characteristic in decimal, then the bytes. */
        const val TRANSCRIPT = """
            >16 24000000
            >25 0000000b0100
            <25 00000101
            >25 01001e1f202122232425262728292a2b2c2d
            <25 00000100
            <25 0000020d3c3d3e3f404142434445464748494a4b
            >25 00000300
            <25 0000020c28fce484a0aafcc28e1b541c0508b1de0faa8085d0d42f4f0bf94c11d8fc88a5
            >25 00000300
            >25 0000000a0200
            <25 00000101
            >25 0100aa17446706aa3e2dece3f32502a31af3d202
            >25 020074884371b399d87026c69c0f421f
            <25 00000100
            <16 21000000
            >26 000000000100
            <26 00000101
            >26 010000005682d212b8cf09d7a1
            <26 00000100
            <27 00000200010042fc05608669762641
            >27 00000300
            >26 000000000100
            <26 00000101
            >26 010001005cbd12c3dcaf088da713e998fe656cdd
            <26 00000100
            <27 000002000200d9f690c9b889f6331d14063a24f49d8e9d74cc8df6f24e357ce1
            >27 00000300
        """
    }
}
