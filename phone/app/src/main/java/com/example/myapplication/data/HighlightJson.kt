package com.example.myapplication.data

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Narrow JSON grammar for the sealed highlight protocol; no Android/coercing JSON APIs. */
internal object HighlightJson {
    fun decode(bytes: ByteArray, maximum: Int): Any? {
        require(bytes.size <= maximum) { "Highlight response exceeds its limit" }
        try {
            val text = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
            return Parser(text).parse()
        } catch (_: Exception) {
            throw IllegalArgumentException("Invalid highlight protocol payload")
        }
    }

    fun encode(value: Any?, maximum: Int): ByteArray {
        val out = StringBuilder()
        fun write(item: Any?) {
            when (item) {
                null -> out.append("null")
                is Boolean -> out.append(item)
                is Long -> { require(item in -HIGHLIGHT_SAFE_INTEGER..HIGHLIGHT_SAFE_INTEGER); out.append(item) }
                is Int -> out.append(item)
                is String -> {
                    highlightText(item, Int.MAX_VALUE)
                    out.append('"')
                    for (char in item) when (char) {
                        '"' -> out.append("\\\"")
                        '\\' -> out.append("\\\\")
                        '\b' -> out.append("\\b")
                        '\u000c' -> out.append("\\f")
                        '\n' -> out.append("\\n")
                        '\r' -> out.append("\\r")
                        '\t' -> out.append("\\t")
                        else -> if (char.code < 32) out.append("\\u" + char.code.toString(16).padStart(4, '0')) else out.append(char)
                    }
                    out.append('"')
                }
                is Map<*, *> -> {
                    out.append('{')
                    item.entries.forEachIndexed { index, entry ->
                        require(entry.key is String)
                        if (index > 0) out.append(',')
                        write(entry.key); out.append(':'); write(entry.value)
                    }
                    out.append('}')
                }
                else -> throw IllegalArgumentException("Invalid highlight JSON value")
            }
        }
        write(value)
        return out.toString().toByteArray(Charsets.UTF_8).also {
            require(it.size <= maximum) { "Highlight request exceeds its limit" }
        }
    }

    private class Parser(val text: String) {
        // Largest tree: tail envelope (4 values), then each full conflict event (11),
        // conflict members (3), submitted/current members (7 each) and both highlights (11 each).
        private var remainingValues = 4 + HighlightProtocol.MAX_PAGE_ITEMS * (11 + 3 + 2 * 7 + 2 * 11)
        var at = 0
        fun parse(): Any? {
            val result = value(0)
            whitespace()
            require(at == text.length)
            return result
        }
        fun whitespace() { while (at < text.length && text[at] in " \t\r\n") at++ }
        fun take(char: Char): Boolean {
            whitespace()
            return if (at < text.length && text[at] == char) { at++; true } else false
        }
        fun value(depth: Int): Any? {
            require(depth <= 32 && remainingValues > 0)
            remainingValues--
            whitespace()
            require(at < text.length)
            return when (text[at]) {
                '{' -> {
                    at++
                    val result = linkedMapOf<String, Any?>()
                    if (!take('}')) {
                        do {
                            whitespace()
                            require(at < text.length && text[at] == '"' && result.size < 64)
                            val key = string()
                            require(!result.containsKey(key) && take(':'))
                            result[key] = value(depth + 1)
                        } while (take(','))
                        require(take('}'))
                    }
                    result
                }
                '[' -> {
                    at++
                    val result = mutableListOf<Any?>()
                    if (!take(']')) {
                        do { require(result.size < HighlightProtocol.MAX_PAGE_ITEMS); result += value(depth + 1) } while (take(','))
                        require(take(']'))
                    }
                    result
                }
                '"' -> string()
                't' -> { keyword("true"); true }
                'f' -> { keyword("false"); false }
                'n' -> { keyword("null"); null }
                else -> number()
            }
        }
        fun keyword(word: String) { require(text.startsWith(word, at)); at += word.length }
        fun number(): Long {
            val start = at
            if (text[at] == '-') at++
            require(at < text.length && text[at] in '0'..'9')
            if (text[at] == '0') at++ else while (at < text.length && text[at] in '0'..'9') at++
            require(at - start <= 17)
            val result = text.substring(start, at).toLong()
            require(result in -HIGHLIGHT_SAFE_INTEGER..HIGHLIGHT_SAFE_INTEGER)
            return result
        }
        fun string(): String {
            require(text[at++] == '"')
            val out = StringBuilder()
            while (at < text.length) {
                val char = text[at++]
                if (char == '"') return highlightText(out.toString(), Int.MAX_VALUE)
                require(char.code >= 32)
                if (char != '\\') { out.append(char); continue }
                require(at < text.length)
                when (val escaped = text[at++]) {
                    '"', '\\', '/' -> out.append(escaped)
                    'b' -> out.append('\b')
                    'f' -> out.append('\u000c')
                    'n' -> out.append('\n')
                    'r' -> out.append('\r')
                    't' -> out.append('\t')
                    'u' -> {
                        require(at + 4 <= text.length)
                        val hex = text.substring(at, at + 4)
                        require(hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' })
                        out.append(hex.toInt(16).toChar()); at += 4
                    }
                    else -> throw IllegalArgumentException()
                }
            }
            throw IllegalArgumentException()
        }
    }
}
