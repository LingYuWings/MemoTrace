package com.lingyuwings.memotrace.map

/**
 * Minimal RFC 8259 JSON parser in pure Kotlin so REST response parsing runs identically on Android
 * devices and local JVM unit tests without depending on Android SDK org.json stubs or extra libs.
 */
internal fun parseJsonObject(text: String): Map<String, Any?>? {
    val parser = SimpleJsonParser(text)
    val value = parser.parseValue() ?: return null
    @Suppress("UNCHECKED_CAST")
    return value as? Map<String, Any?>
}

internal fun Map<String, Any?>.obj(key: String): Map<String, Any?>? {
    @Suppress("UNCHECKED_CAST")
    return this[key] as? Map<String, Any?>
}

internal fun Map<String, Any?>.arr(key: String): List<Any?>? {
    @Suppress("UNCHECKED_CAST")
    return this[key] as? List<Any?>
}

internal fun Map<String, Any?>.str(key: String): String? = this[key] as? String

internal fun Map<String, Any?>.intVal(key: String, default: Int = 0): Int =
    (this[key] as? Number)?.toInt() ?: default

internal fun jsonEscape(raw: String): String = buildString(raw.length + 2) {
    append('"')
    for (ch in raw) {
        when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\b' -> append("\\b")
            '\u000C' -> append("\\f")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
        }
    }
    append('"')
}

private class SimpleJsonParser(private val text: String) {
    private var pos = 0

    fun parseValue(): Any? {
        skipWs()
        if (pos >= text.length) return null
        return when (text[pos]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't' -> parseLiteral("true", true)
            'f' -> parseLiteral("false", false)
            'n' -> parseLiteral("null", null)
            '-', in '0'..'9' -> parseNumber()
            else -> null
        }
    }

    private fun parseObject(): Map<String, Any?>? {
        pos++ // '{'
        skipWs()
        val map = LinkedHashMap<String, Any?>()
        if (pos < text.length && text[pos] == '}') {
            pos++
            return map
        }
        while (pos < text.length) {
            skipWs()
            if (pos >= text.length || text[pos] != '"') return null
            val key = parseString() ?: return null
            skipWs()
            if (pos >= text.length || text[pos] != ':') return null
            pos++
            val value = parseValue()
            map[key] = value
            skipWs()
            if (pos >= text.length) return null
            when (text[pos]) {
                ',' -> pos++
                '}' -> {
                    pos++
                    return map
                }
                else -> return null
            }
        }
        return null
    }

    private fun parseArray(): List<Any?>? {
        pos++ // '['
        skipWs()
        val list = ArrayList<Any?>()
        if (pos < text.length && text[pos] == ']') {
            pos++
            return list
        }
        while (pos < text.length) {
            val value = parseValue()
            list.add(value)
            skipWs()
            if (pos >= text.length) return null
            when (text[pos]) {
                ',' -> pos++
                ']' -> {
                    pos++
                    return list
                }
                else -> return null
            }
        }
        return null
    }

    private fun parseString(): String? {
        if (pos >= text.length || text[pos] != '"') return null
        pos++
        val sb = StringBuilder()
        while (pos < text.length) {
            val ch = text[pos++]
            when (ch) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (pos >= text.length) return null
                    when (val esc = text[pos++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > text.length) return null
                            val hex = text.substring(pos, pos + 4)
                            val code = hex.toIntOrNull(16) ?: return null
                            sb.append(code.toChar())
                            pos += 4
                        }
                        else -> return null
                    }
                }
                else -> sb.append(ch)
            }
        }
        return null
    }

    private fun parseNumber(): Number? {
        val start = pos
        if (pos < text.length && text[pos] == '-') pos++
        while (pos < text.length && text[pos] in '0'..'9') pos++
        var isFloat = false
        if (pos < text.length && text[pos] == '.') {
            isFloat = true
            pos++
            while (pos < text.length && text[pos] in '0'..'9') pos++
        }
        if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
            isFloat = true
            pos++
            if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
            while (pos < text.length && text[pos] in '0'..'9') pos++
        }
        val slice = text.substring(start, pos)
        return if (isFloat) slice.toDoubleOrNull() else slice.toLongOrNull() ?: slice.toDoubleOrNull()
    }

    private fun parseLiteral(expected: String, result: Any?): Any? {
        if (!text.startsWith(expected, pos)) return null
        pos += expected.length
        return result
    }

    private fun skipWs() {
        while (pos < text.length && text[pos] <= ' ') pos++
    }
}
