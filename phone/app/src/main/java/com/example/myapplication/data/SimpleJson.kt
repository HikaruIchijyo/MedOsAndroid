package com.example.myapplication.data

/**
 * Dependency-free JSON reader shared by the local-file parsers.
 *
 * Android-free on purpose: the catalogue and manifest rules are unit-tested on the JVM, without
 * `org.json` or a device. It is a parser, not a schema — callers validate field meaning.
 */
internal sealed interface JsonValue {
    data class Object(val values: Map<String, JsonValue>) : JsonValue
    data class Array(val values: List<JsonValue>) : JsonValue
    data class Scalar(val value: String) : JsonValue
    data object Null : JsonValue
}

internal class JsonDecoder(private val input: String) {
    private var index = 0

    fun parse(): JsonValue {
        val result = value()
        whitespace()
        require(index == input.length) { "Unexpected local JSON data." }
        return result
    }

    private fun value(): JsonValue {
        whitespace()
        return when (peek()) {
            '{' -> objectValue()
            '[' -> arrayValue()
            '"' -> JsonValue.Scalar(string())
            't' -> literal("true")
            'f' -> literal("false")
            'n' -> { literal("null"); JsonValue.Null }
            '-', in '0'..'9' -> JsonValue.Scalar(number())
            else -> error("Invalid local JSON data.")
        }
    }

    private fun objectValue(): JsonValue.Object {
        expect('{'); whitespace()
        val values = linkedMapOf<String, JsonValue>()
        if (consume('}')) return JsonValue.Object(values)
        do {
            whitespace(); val key = string(); whitespace(); expect(':'); values[key] = value(); whitespace()
        } while (consume(','))
        expect('}')
        return JsonValue.Object(values)
    }

    private fun arrayValue(): JsonValue.Array {
        expect('['); whitespace()
        val values = mutableListOf<JsonValue>()
        if (consume(']')) return JsonValue.Array(values)
        do { values += value(); whitespace() } while (consume(','))
        expect(']')
        return JsonValue.Array(values)
    }

    private fun string(): String {
        expect('"')
        val output = StringBuilder()
        while (index < input.length) {
            val next = input[index++]
            when (next) {
                '"' -> return output.toString()
                '\\' -> output.append(escaped())
                else -> output.append(next)
            }
        }
        error("Unterminated local JSON string.")
    }

    private fun escaped(): Char = when (val escaped = input.getOrNull(index++) ?: error("Invalid JSON escape.")) {
        '"', '\\', '/' -> escaped
        'b' -> '\b'
        'f' -> '\u000C'
        'n' -> '\n'
        'r' -> '\r'
        't' -> '\t'
        'u' -> input.substring(index, (index + 4).also { index += 4 }).toInt(16).toChar()
        else -> error("Invalid JSON escape.")
    }

    private fun literal(expected: String): JsonValue.Scalar {
        require(input.regionMatches(index, expected, 0, expected.length)) { "Invalid local JSON data." }
        index += expected.length
        return JsonValue.Scalar(expected)
    }

    private fun number(): String {
        val start = index
        while (input.getOrNull(index)?.let { it in "-+0123456789.eE" } == true) index++
        return input.substring(start, index)
    }

    private fun whitespace() { while (input.getOrNull(index)?.isWhitespace() == true) index++ }
    private fun peek(): Char = input.getOrNull(index) ?: error("Unexpected end of local JSON data.")
    private fun expect(char: Char) { require(peek() == char) { "Invalid local JSON data." }; index++ }
    private fun consume(char: Char): Boolean = (peek() == char).also { if (it) index++ }
}
