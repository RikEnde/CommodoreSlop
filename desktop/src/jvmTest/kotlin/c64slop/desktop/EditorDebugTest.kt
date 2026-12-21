// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.desktop

import c64slop.c64.VicII
import c64slop.dap.DapServer
import java.io.DataInputStream
import java.io.File
import java.net.Socket
import java.nio.file.Files
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** An editor's side of the Debug Adapter Protocol, over a real socket, on the real ROMs. Skips without them. */
class EditorDebugTest {
    private val roms = testRoms()
    private val emulator = roms?.let {
        Emulator(
            createMachine = it::newMachine,
            soundEnabled = false,
            listener = object : Emulator.Listener {
                override fun frameReady(frameCount: Long) {}
                override fun stopped(error: Throwable) {}
            },
        )
    }
    private var quit = false
    private val server = emulator?.let { DapServer(0, EditorHost(it, close = { quit = true })) }
    private lateinit var socket: Socket
    private lateinit var input: DataInputStream
    private val events = ArrayDeque<String>()
    private var sequence = 0

    /** Starts the emulator and connects; false without the ROMs. */
    private fun connect(): Boolean {
        val emulator = emulator ?: return false
        val server = server!!
        emulator.start()
        server.start()
        socket = Socket("127.0.0.1", server.port).apply { soTimeout = 20_000 }
        input = DataInputStream(socket.getInputStream().buffered())
        assertTrue("\"supportsConfigurationDoneRequest\":true" in ask("initialize", "{\"adapterID\":\"c64slop\"}"))
        return true
    }

    @AfterTest
    fun stop() {
        server?.close()
        emulator?.stop()
    }

    private fun read(): String {
        val header = buildString { while (!endsWith("\r\n\r\n")) append(input.readByte().toInt().toChar()) }
        val body = ByteArray(header.substringAfter("Content-Length: ").trim().toInt())
        input.readFully(body)
        return body.decodeToString()
    }

    /** Sends a request; its response, with events before it kept for [event]. */
    private fun ask(command: String, arguments: String = "{}", succeeds: Boolean = true): String {
        val id = ++sequence
        val body = "{\"seq\":$id,\"type\":\"request\",\"command\":\"$command\",\"arguments\":$arguments}".encodeToByteArray()
        socket.getOutputStream().run {
            write("Content-Length: ${body.size}\r\n\r\n".encodeToByteArray() + body)
            flush()
        }
        while (true) {
            val message = read()
            if ("\"type\":\"event\"" in message) { events += message; continue }
            assertTrue("\"request_seq\":$id," in message, message)
            assertTrue("\"success\":$succeeds" in message, message)
            return message
        }
    }

    private fun event(name: String): String {
        while (true) {
            val message = events.removeFirstOrNull() ?: read()
            if ("\"event\":\"$name\"" in message) return message
            assertFalse("\"event\":\"continued\"" in message, "the editor resumed it itself: $message")
        }
    }

    private fun stopped(reason: String) = event("stopped").also { assertTrue("\"reason\":\"$reason\"" in it, it) }

    /** The line of the top frame. */
    private fun line(): Int = Regex("\"line\":(\\d+)").find(ask("stackTrace", "{\"threadId\":1}"))!!.groupValues[1].toInt()

    private fun value(expression: String): String =
        Regex("\"result\":\"((?:[^\"\\\\]|\\\\.)*)\"").find(ask("evaluate", "{\"expression\":\"$expression\"}"))!!.groupValues[1]

    private fun launch(file: File, vararg lines: Int, extra: String = ""): String {
        ask("launch", "{\"program\":\"${file.path}\"$extra}")
        event("initialized")
        val result = ask(
            "setBreakpoints",
            "{\"source\":{\"path\":\"${file.canonicalPath}\"},\"breakpoints\":[${lines.joinToString(",") { "{\"line\":$it}" }}]}",
        )
        ask("configurationDone")
        return result
    }

    @Test
    fun debugsTheGreeting() {
        if (!connect()) return
        val emulator = emulator!!
        val source = File("../programs/greeting.asm")
        val text = source.readLines()
        fun lineOf(code: String) = text.indexOfFirst { code in it } + 1
        val load = lineOf("LDA message,X")

        // On the label above it: it moves to the instruction.
        val set = launch(source, lineOf("loop"))
        assertTrue("\"verified\":true,\"line\":$load" in set, set)
        assertTrue("\"hitBreakpointIds\":[1]" in stopped("breakpoint"))
        assertEquals(load, line())
        assertEquals("$00 (0)", value("X"))
        val before = IntArray(VicII.WIDTH * VicII.HEIGHT).also(emulator::copyFrame)
        assertTrue(value("message").endsWith("\\\"HELLO FR\\\""), value("message"))
        assertEquals("\$FFD2 (65490)", value("chrout"))
        val stack = ask("stackTrace", "{\"threadId\":1}")
        assertTrue("\"name\":\"loop\"" in stack && "greeting.asm" in stack, stack)
        val scopes = ask("scopes", "{\"frameId\":1}")
        for ((name, reference) in listOf("Registers" to 1, "Labels" to 3, "Constants" to 4)) {
            assertTrue("\"name\":\"$name\",\"variablesReference\":$reference" in scopes, scopes)
        }
        assertTrue("\"name\":\"message\"" in ask("variables", "{\"variablesReference\":3}"))
        assertTrue("\"name\":\"chrout\"" in ask("variables", "{\"variablesReference\":4}"))
        assertTrue("\"name\":\"Z\"" in ask("variables", "{\"variablesReference\":2}"))
        val registers = ask("variables", "{\"variablesReference\":1}")
        assertTrue("\"name\":\"PC\",\"value\":\"\$C002\"" in registers, registers)
        val memory = ask("readMemory", "{\"memoryReference\":\"0xC002\",\"count\":2}")
        assertTrue(Base64.getEncoder().encodeToString(byteArrayOf(0xBD.toByte(), 0x0E)) in memory, memory)

        ask("next", "{\"threadId\":1}")
        stopped("step")
        assertEquals(lineOf("BEQ done"), line())
        assertEquals("$48 (72) 'H'", value("A"))
        ask("next", "{\"threadId\":1}")
        stopped("step")
        assertEquals(lineOf("JSR chrout"), line())
        // Into the KERNAL, which has no source: over it instead.
        ask("stepIn", "{\"threadId\":1}")
        stopped("step")
        assertEquals(lineOf("INX"), line())

        ask("continue", "{\"threadId\":1}")
        stopped("breakpoint")
        assertEquals("$01 (1)", value("X"))
        // The H just printed shows, though the machine stopped partway through the frame.
        val after = IntArray(before.size).also(emulator::copyFrame)
        assertFalse(before.contentEquals(after), "the screen shows what was printed")

        // Without breakpoints it runs on, until paused.
        ask("setBreakpoints", "{\"source\":{\"path\":\"${source.canonicalPath}\"},\"breakpoints\":[]}")
        ask("continue", "{\"threadId\":1}")
        ask("pause", "{\"threadId\":1}")
        stopped("pause")
        ask("disconnect", "{\"terminateDebuggee\":true}")
        Thread.sleep(200)
        assertTrue(quit)
        assertFalse(emulator.paused, "it runs on")
    }

    @Test
    fun stepsBySourceLineIntoAndOutOfSubroutines() {
        val file = File(Files.createTempDirectory("c64slop").toFile(), "steps.asm")
        file.writeText("* = \$C000\nmain LDX #1\n JSR sub\n RTS\nsub\n INX\n LDY #2\n RTS\n")
        try {
            if (!connect()) return
            launch(file, extra = ",\"stopOnEntry\":true")
            stopped("entry")
            assertEquals(2, line())
            ask("next")
            stopped("step")
            assertEquals(3, line())
            assertEquals("$01 (1)", value("X"))
            ask("stepIn")
            stopped("step")
            assertEquals(6, line())
            val stack = ask("stackTrace", "{\"threadId\":1}")
            assertTrue(Regex("\"name\":\"sub\".*\"name\":\"main\\+2\"").containsMatchIn(stack), stack)
            ask("next")
            stopped("step")
            assertEquals(7, line())
            ask("stepOut")
            stopped("step")
            assertEquals(4, line())
            assertEquals("$02 (2)", value("X"))
            assertEquals("$02 (2)", value("Y"))
        } finally {
            file.parentFile.deleteRecursively()
        }
    }

    @Test
    fun mistakesAreReportedToTheEditor() {
        val file = File(Files.createTempDirectory("c64slop").toFile(), "bad.asm")
        file.writeText("* = \$C000\n JMP nowhere\n")
        try {
            if (!connect()) return
            val failure = ask("launch", "{\"program\":\"${file.path}\"}", succeeds = false)
            assertTrue("bad.asm:2: No such label or constant: nowhere" in failure, failure)
            assertTrue("Only assembler" in ask("launch", "{\"program\":\"../programs/hello.bas\"}", succeeds = false))
            assertTrue("needs a" in ask("launch", succeeds = false))
            ask("stackTrace", succeeds = false)
            ask("nonsense", succeeds = false)
        } finally {
            file.parentFile.deleteRecursively()
        }
    }
}
