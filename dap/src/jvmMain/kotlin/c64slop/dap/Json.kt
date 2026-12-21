// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.dap

/**
 * As much JSON as the protocol needs. Objects are `Map<String, Any?>`, arrays
 * `List<Any?>`, and numbers Long or Double; the rest are String, Boolean and null.
 */
internal object Json {
    /** @throws IllegalArgumentException if [text] isn't one JSON value. */
    fun parse(text: String): Any? = Parser(text).document()

    fun write(value: Any?): String = StringBuilder().also { append(it, value) }.toString()

    private fun append(out: StringBuilder, value: Any?) {
        when (value) {
            null, is Boolean, is Number -> out.append(value)
            is Map<*, *> -> {
                out.append('{')
                value.entries.forEachIndexed { i, (key, item) ->
                    if (i > 0) out.append(',')
                    append(out, key.toString())
                    out.append(':')
                    append(out, item)
                }
                out.append('}')
            }
            is Iterable<*> -> {
                out.append('[')
                value.forEachIndexed { i, item ->
                    if (i > 0) out.append(',')
                    append(out, item)
                }
                out.append(']')
            }
            else -> {
                out.append('"')
                for (c in value.toString()) when {
                    c == '"' || c == '\\' -> out.append('\\').append(c)
                    c == '\n' -> out.append("\\n")
                    c < ' ' -> out.append("\\u%04x".format(c.code))
                    else -> out.append(c)
                }
                out.append('"')
            }
        }
    }

    private class Parser(private val text: String) {
        private var at = 0
        private var depth = 0

        fun document(): Any? = value().also {
            space()
            require(at == text.length) { "Text after the JSON value" }
        }

        private fun space() { while (at < text.length && text[at] in " \t\r\n") at++ }

        private fun next(): Char {
            require(at < text.length) { "The JSON ends early" }
            return text[at++]
        }

        private fun peek(): Char {
            space()
            require(at < text.length) { "The JSON ends early" }
            return text[at]
        }

        private fun expect(c: Char) = require(peek() == c) { "Expected '$c' at $at" }.also { at++ }

        private fun value(): Any? {
            require(depth < 100) { "The JSON is nested too deeply" }
            depth++
            val value = when (peek()) {
                '{' -> buildMap {
                    items('}') {
                        val key = string()
                        expect(':')
                        put(key, value())
                    }
                }
                '[' -> buildList { items(']') { add(value()) } }
                '"' -> string()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> number()
            }
            depth--
            return value
        }

        private fun items(end: Char, item: () -> Unit) {
            at++
            if (peek() == end) { at++; return }
            while (true) {
                item()
                val c = peek()
                at++
                if (c == end) return
                require(c == ',') { "Expected ',' or '$end' at ${at - 1}" }
            }
        }

        private fun word(word: String, value: Any?): Any? {
            require(text.startsWith(word, at)) { "Bad JSON at $at" }
            at += word.length
            return value
        }

        private fun number(): Number {
            val start = at
            while (at < text.length && text[at] in "+-.0123456789eE") at++
            val digits = text.substring(start, at)
            return digits.toLongOrNull() ?: digits.toDoubleOrNull() ?: throw IllegalArgumentException("Bad JSON at $start")
        }

        private fun string(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                when (val c = next()) {
                    '"' -> return out.toString()
                    '\\' -> when (val escaped = next()) {
                        'n' -> out.append('\n')
                        't' -> out.append('\t')
                        'r' -> out.append('\r')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'u' -> {
                            require(at + 4 <= text.length) { "The JSON ends early" }
                            val code = text.substring(at, at + 4).toIntOrNull(16)
                            out.append((code ?: throw IllegalArgumentException("Bad \\u escape at $at")).toChar())
                            at += 4
                        }
                        else -> out.append(escaped)
                    }
                    else -> out.append(c)
                }
            }
        }
    }
}
