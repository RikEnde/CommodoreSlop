// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.dap

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ProtocolTest {
    @Test
    fun jsonReadsBackWhatItWrites() {
        val value = mapOf(
            "text" to "a \"b\" \\ \n \u0001 é", "n" to -12L, "d" to 1.5, "yes" to true, "none" to null,
            "list" to listOf(1L, emptyList<Any>(), emptyMap<String, Any>()),
        )
        assertEquals(value, Json.parse(Json.write(value)))
        assertEquals("é/", Json.parse(" \"\\u00e9\\/\" "))
        for (bad in listOf("", "{", "[1,]", "{\"a\" 1}", "\"abc", "nul", "1 2", "\"\\u00", "[".repeat(1000))) {
            assertFailsWith<IllegalArgumentException>(bad) { Json.parse(bad) }
        }
    }

    @Test
    fun messagesAreFramedByTheirLength() {
        fun read(text: String) = DapServer.readMessage(text.encodeToByteArray().inputStream())?.decodeToString()
        assertEquals("{}", read("Content-Length: 2\r\n\r\n{}rest"))
        assertNull(read(""))
        assertNull(read("Content-Length: 5\r\n\r\n{}"))
        assertFailsWith<IllegalArgumentException> { read("Content-Length: -1\r\n\r\n") }
        // A web page's request, with a message for its body.
        assertFailsWith<IllegalArgumentException> { read("POST / HTTP/1.1\r\nContent-Length: 2\r\n\r\n{}") }
    }

    @Test
    fun breakpointsMoveDownToCode() {
        val program = DebugProgram(
            java.io.File("x.asm"),
            listOf(SourceLine(0x2000, 2, 3), SourceLine(0x2002, 1, 3), SourceLine(0x2003, 3, 6)),
            labels = mapOf("start" to 0x2000, "end" to 0x2003),
        )
        assertEquals(6, program.lineWithCode(4))
        assertNull(program.lineWithCode(7))
        assertEquals(0x2000, program.addressOf(3))
        assertEquals(3, program.lineAt(0x2002))
        assertEquals("start", program.labelBefore(0x2002)?.key)
        assertNull(program.labelBefore(0x3000))
    }
}
