package io.github.damnms.buerstli.drivers.sonicare

/**
 * Just enough JSON to read what a Condor brush answers: objects become maps, arrays lists, whole
 * numbers Long. Small on purpose, so the driver needs no library for a handful of properties.
 */
internal class Json private constructor(private val text: String) {
    private var at = 0

    private fun document(): Any? {
        val value = value(0)
        space()
        require(at == text.length) { "text after the end" }
        return value
    }

    private fun value(depth: Int): Any? {
        require(depth < MAX_DEPTH) { "nested too deeply" }
        space()
        return when (peek()) {
            '{' -> properties(depth)
            '[' -> list(depth)
            '"' -> string()
            else -> literal()
        }
    }

    private fun properties(depth: Int): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        expect('{')
        space()
        if (skip('}')) return out
        do {
            space()
            val name = string()
            space()
            expect(':')
            out[name] = value(depth + 1)
            space()
        } while (skip(','))
        expect('}')
        return out
    }

    private fun list(depth: Int): List<Any?> {
        val out = ArrayList<Any?>()
        expect('[')
        space()
        if (skip(']')) return out
        do {
            out.add(value(depth + 1))
            space()
        } while (skip(','))
        expect(']')
        return out
    }

    private fun string(): String {
        expect('"')
        val out = StringBuilder()
        while (!skip('"')) {
            val c = next()
            out.append(if (c == '\\') escaped() else c)
        }
        return out.toString()
    }

    private fun escaped(): Char = when (val c = next()) {
        'n' -> '\n'
        't' -> '\t'
        'r' -> '\r'
        'b' -> '\b'
        'f' -> '\u000C'
        'u' -> {
            require(at + 4 <= text.length) { "cut off" }
            text.substring(at, at + 4).toInt(16).toChar().also { at += 4 }
        }
        else -> c
    }

    private fun literal(): Any? {
        val start = at
        while (at < text.length && text[at] !in ",]} \t\r\n") at++
        return when (val word = text.substring(start, at)) {
            "true" -> true
            "false" -> false
            "null" -> null
            else -> word.toLongOrNull() ?: word.toDouble()
        }
    }

    private fun space() {
        while (at < text.length && text[at] in " \t\r\n") at++
    }

    private fun peek(): Char? = text.getOrNull(at)

    private fun next(): Char {
        require(at < text.length) { "cut off" }
        return text[at++]
    }

    private fun skip(c: Char): Boolean = (peek() == c).also { if (it) at++ }

    private fun expect(c: Char) = require(skip(c)) { "expected $c at $at" }

    companion object {
        private const val MAX_DEPTH = 16

        /** Null if [text] isn't valid JSON. */
        fun parse(text: String): Any? = try {
            Json(text).document()
        } catch (_: IllegalArgumentException) { // also what a broken number throws
            null
        }
    }
}
