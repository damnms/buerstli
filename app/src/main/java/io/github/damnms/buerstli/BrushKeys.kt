package io.github.damnms.buerstli

import android.content.Context

/**
 * Keys the user entered for brushes that can't be read without one, by Bluetooth address. Kept in the
 * app's private storage (no backup, see the manifest) and never sent anywhere.
 */
class BrushKeys(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("brush_keys", Context.MODE_PRIVATE)

    /** A brush may have two keys: the one it needs, and an optional one. */
    enum class Slot(internal val suffix: String) { MAIN(""), OPTIONAL(" optional") }

    private fun name(address: String, slot: Slot) = address.uppercase() + slot.suffix

    fun load(address: String, slot: Slot): ByteArray? =
        prefs.getString(name(address, slot), null)?.let { parse(it, it.length / 2) }

    fun save(address: String, slot: Slot, key: ByteArray) {
        prefs.edit().putString(name(address, slot), key.joinToString("") { "%02x".format(it.toInt() and 0xFF) }).apply()
    }

    fun remove(address: String, slot: Slot) {
        prefs.edit().remove(name(address, slot)).apply()
    }

    companion object {
        /** A key typed or pasted by the user: hex, spaces, colons and dashes allowed. Null if it isn't [bytes] long. */
        fun parse(text: String, bytes: Int): ByteArray? {
            val hex = text.filterNot { it.isWhitespace() || it == ':' || it == '-' }
            if (hex.length != bytes * 2 || hex.any { it.digitToIntOrNull(16) == null }) return null
            return ByteArray(bytes) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
        }
    }
}
