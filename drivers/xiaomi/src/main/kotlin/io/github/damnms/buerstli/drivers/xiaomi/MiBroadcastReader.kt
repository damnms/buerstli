package io.github.damnms.buerstli.drivers.xiaomi

import io.github.damnms.buerstli.domain.KeyStatus

/**
 * Reads a brush's encrypted MiBeacons with the bindkey the owner entered, and keeps track of
 * whether the key fits. What was decrypted goes into [notes]: it shows up nowhere else.
 */
internal class MiBroadcastReader(private val notes: MutableList<String>) {
    /** Null: a key was entered, but the brush hasn't sent anything encrypted to try it on. */
    var status: KeyStatus? = KeyStatus.MISSING
        private set

    private var key: ByteArray? = null

    /** The last encrypted frame, to try a newly entered key at once instead of waiting for the brush. */
    private var last: Pair<ByteArray, String?>? = null
    private var failures = 0

    /** Frames already in the log; a brush repeats each one many times. */
    private val noted = ArrayDeque<List<Byte>>()

    /** What the last frame says, if the new key opens it. */
    fun setKey(key: ByteArray?): List<MiObject> {
        this.key = key
        failures = 0
        status = if (key == null) KeyStatus.MISSING else null
        return last?.let { (data, address) -> read(data, address) }.orEmpty()
    }

    /** The objects of an encrypted frame; none if there is no key or it doesn't fit. */
    fun read(data: ByteArray, address: String?): List<MiObject> {
        val beacon = MiBeaconCodec.parse(data) ?: return emptyList()
        // Older frames (V2/V3) use another scheme Bürstli doesn't implement; no key would help.
        if (!beacon.encrypted || beacon.version < 4) return emptyList()
        last = data to address
        val k = key ?: return emptyList()
        val objects = MiBeaconCodec.decrypt(data, beacon, k, address)
        if (objects == null) {
            // One damaged frame doesn't make the key wrong; two in a row do (as xiaomi-ble does).
            if (++failures >= 2 || status != KeyStatus.OK) status = KeyStatus.WRONG
            return emptyList()
        }
        failures = 0
        status = KeyStatus.OK
        val frame = data.toList()
        if (frame !in noted) {
            noted.addLast(frame)
            if (noted.size > REMEMBERED) noted.removeFirst()
            notes += "decrypted: " + objects.joinToString(", ") { describe(it) }.ifEmpty { "no objects" }
        }
        return objects
    }

    private companion object {
        const val REMEMBERED = 16
    }
}
