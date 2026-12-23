package io.github.damnms.buerstli.ble

/**
 * Keeps the log readable: a brush repeats each advertisement many times a second, and may switch
 * between a few. Something counts as new if it wasn't heard for [forMs].
 */
internal class RecentlyHeard(private val forMs: Long) {
    private val heard = HashMap<String, Long>()

    fun isNew(text: String, now: Long): Boolean {
        val before = heard.put(text, now)
        heard.entries.removeAll { now - it.value > forMs }
        return before == null || now - before > forMs
    }
}
