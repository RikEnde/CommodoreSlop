// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.devkit

import c64slop.c64.Disk
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DevkitCommandTest {
    private val directory = Files.createTempDirectory("devkit").toFile().apply { deleteOnExit() }

    private fun source(name: String, text: String) = File(directory, name).apply { writeText(text) }

    private fun run(vararg args: String): List<String> = mutableListOf<String>().also { lines -> runDevkit(args.toList(), lines::add) }

    @Test
    fun buildsSeveralSourcesOntoOneDisk() {
        val loader = source("loader.bas", "PRINT \"LOADING\"\nLOAD \"CODE\",8,1\n")
        val code = source("code.asm", "*=\$C000\nentry RTS\ndata .byte 1\n")
        val disk = File(directory, "both.d64")
        val output = run("-o", disk.path, "--symbols", loader.path, code.path)
        assertTrue(output.any { it.trim() == "data                 \$C001" }, output.joinToString("\n"))
        assertTrue(output.last().endsWith("LOADER (BASIC, 35 bytes), CODE (\$C000-\$C001, SYS 49152)"), output.last())
        assertEquals("LOADER", Disk.parseD64(disk.readBytes()).name)
    }

    @Test
    fun takesTheExecAddressFromALabel() {
        val code = source("entry.asm", "*=\$C000\ndata .byte 1\nentry RTS\n")
        assertEquals(0xC001, Devkit.build(code, exec = "entry").file.exec)
        assertEquals(0xC100, Devkit.build(code, exec = "\$C100").file.exec)
        assertFailsWith<BuildError> { Devkit.build(code, exec = "nowhere") }
        assertFailsWith<BuildError> { Devkit.build(code, name = "BAD*NAME") }
    }

    @Test
    fun takesMachineCodeWithItsLoadAddress() {
        val code = source("code.bin", "\u0001`")
        val file = Devkit.build(File("${code.path}@C000")).file
        assertEquals(listOf("CODE", 0xC000, 0xC000, listOf<Byte>(1, 0x60)), listOf(file.name, file.load, file.exec, file.data.toList()))
        assertEquals(0xC001, Devkit.build(File("${code.path}@C000"), exec = "C001").file.exec)
        for (bad in listOf("", "@", "@start", "@FFFF")) {
            assertFailsWith<BuildError>(bad) { Devkit.build(File(code.path + bad)) }
        }
        assertFailsWith<BuildError> { Devkit.build(File(directory, "missing.bin@C000")) }
    }

    @Test
    fun buildsAWholeDirectory() {
        source("one.bas", "PRINT 1\n")
        source("two.asm", "*=\$C000\nRTS\n")
        val output = File(directory, "out")
        run("--all", directory.path, "-o", output.path)
        assertEquals(listOf("one.d64", "two.d64"), output.list()!!.sorted())
        source("one.asm", "*=\$C000\nRTS\n")
        assertFailsWith<BuildError> { run("--all", directory.path, "-o", output.path) }
    }

    @Test
    fun namesErrorsByFileAndLine() {
        val broken = source("broken.bas", "10 PRINT\n5 PRINT\n")
        val error = assertFailsWith<BuildError> { Devkit.build(broken) }
        assertEquals("${broken.path}:2: Line 5 comes after line 10; line numbers must go up", error.message)
    }
}
