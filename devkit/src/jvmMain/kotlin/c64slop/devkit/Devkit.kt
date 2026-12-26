// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.devkit

import java.io.File
import kotlin.system.exitProcess

/** A source file that can't be built. The message names the file and line: `hello.asm:12: No such label: loop`. */
class BuildError(message: String) : Exception(message)

/** A built source: the file to put on disk, and for machine code its [assembly], with the labels and source lines. */
class Program(val file: PrgFile, val assembly: Assembly? = null) {
    val symbols: Map<String, Int> get() = assembly?.symbols ?: emptyMap()
}

/**
 * Builds source files from disk: `.bas` for BASIC V2, `.asm` for the
 * assembler. `code.bin@C000` is machine code, to load at `$C000`.
 */
object Devkit {
    val SOURCE_EXTENSIONS = setOf("bas", "asm")

    /**
     * Builds [source]. [name] is its name on disk, by default the file's name
     * in capitals, cut to 16 characters; [exec] is where machine code starts, a
     * label or a hex address, by default its first byte.
     *
     * @throws BuildError if it can't be built.
     */
    fun build(source: File, name: String = fileName(source), exec: String? = null): Program {
        if (isBinary(source)) return binary(source, name, exec)
        val text = try {
            source.readText()
        } catch (e: java.io.IOException) {
            throw BuildError("Can't read ${source.path}: ${e.message}")
        }
        try {
            return when (source.extension.lowercase()) {
                "bas" -> {
                    if (exec != null) throw BuildError("${source.name}: a BASIC program has no start address; RUN starts it")
                    Program(PrgFile.basic(name, BasicTokeniser.tokenise(text)))
                }
                "asm" -> {
                    val assembly = Assembler.assemble(text)
                    val start = if (exec == null) assembly.start else assembly.symbols[exec] ?: hexAddress(exec)
                        ?: throw BuildError("--exec $exec: no such label or address in ${source.name}")
                    Program(PrgFile.machineCode(name, assembly, start), assembly)
                }
                else -> throw BuildError("${source.name}: sources end in .bas (BASIC) or .asm (assembler)")
            }
        } catch (e: SourceError) {
            throw BuildError("${source.path}:${e.line}: ${e.reason}")
        } catch (e: IllegalArgumentException) {
            throw BuildError("${source.path}: ${e.message}")
        }
    }

    /** True if [build] takes [file]: a `.bas` or `.asm` source, or a `.bin`. */
    fun canBuild(file: File): Boolean = file.extension.lowercase() in SOURCE_EXTENSIONS || isBinary(file)

    private fun isBinary(file: File) = file.extension.substringBefore('@').equals("bin", ignoreCase = true)

    /**
     * Machine code from another assembler or compiler. The file holds only the
     * code, so its name is given with the load address. At `$0801` it is a
     * BASIC program that starts the code, as compilers make, and `RUN` starts it.
     */
    private fun binary(source: File, name: String, exec: String?): Program {
        val load = hexAddress(source.extension.substringAfter('@', ""))
            ?: throw BuildError("${source.name}: a .bin needs its load address in hex, as in ${source.nameWithoutExtension}.bin@C000")
        val start = if (exec == null) load else hexAddress(exec) ?: throw BuildError("--exec $exec: not a hex address")
        val file = File(source.path.substringBeforeLast('@'))
        try {
            return Program(PrgFile(name, load, start, file.readBytes()))
        } catch (e: java.io.IOException) {
            throw BuildError("Can't read ${file.path}: ${e.message}")
        } catch (e: IllegalArgumentException) {
            throw BuildError("${file.path}: ${e.message}")
        }
    }

    /** The name [source] gets on disk: its file name, without the extension, in capitals, cut to 16 characters. */
    fun fileName(source: File): String = source.nameWithoutExtension.uppercase().take(PrgFile.MAX_NAME_LENGTH)

    /** A D64 disk image holding [programs], in order, named after the first. */
    fun disk(programs: List<Program>): ByteArray = D64Writer.write(programs.map { it.file }, programs.firstOrNull()?.file?.name ?: "")

    /** `C000`, `$C000` or `0xC000`, or null. */
    fun hexAddress(text: String): Int? =
        text.removePrefix("$").removePrefix("0x").toIntOrNull(16)?.takeIf { it in 0..0xFFFF }
}

const val DEVKIT_USAGE = """Usage: devkit [options] SOURCE...
Builds BASIC V2 (.bas) and 6502 assembler (.asm) sources onto a D64 disk,
one PRG file for each source, in order. Each is named on disk after its
source file, in capitals, cut to 16 characters: hello.bas is HELLO. Machine
code from another tool goes on disk as it is: code.bin@C000 loads at ${'$'}C000.
  -o FILE         The disk to write (default: the first source's name, .d64)
  --name NAME     The name on disk, up to 16 characters (one source only)
  --exec ADDR     Where machine code starts, for its SYS: a label or hex address
                  (one source only; default: its first byte)
  --symbols       Print the labels and constants of each assembled source
  --all DIR       Build each source in DIR onto its own disk, in the -o directory"""

fun main(args: Array<String>) {
    try {
        runDevkit(args.toList())
    } catch (e: BuildError) {
        System.err.println(e.message)
        exitProcess(1)
    } catch (e: IllegalArgumentException) {
        System.err.println(e.message)
        System.err.println(DEVKIT_USAGE)
        exitProcess(2)
    }
}

/** The command line, without exiting; for tests. */
fun runDevkit(args: List<String>, out: (String) -> Unit = ::println) {
    val sources = mutableListOf<File>()
    var output: File? = null
    var name: String? = null
    var exec: String? = null
    var symbols = false
    var all: File? = null
    var i = 0
    fun value(): String = args.getOrNull(++i) ?: throw IllegalArgumentException("${args[i - 1]} needs a value")
    while (i < args.size) {
        when (val arg = args[i]) {
            "-o" -> output = File(value())
            "--name" -> name = value()
            "--exec" -> exec = value()
            "--symbols" -> symbols = true
            "--all" -> all = File(value())
            "--help", "-h" -> { out(DEVKIT_USAGE); return }
            else -> if (arg.startsWith("-")) throw IllegalArgumentException("Unknown option: $arg") else sources += File(arg)
        }
        i++
    }

    fun report(source: File, program: Program) {
        if (!symbols || program.symbols.isEmpty()) return
        out("${source.name}:")
        for ((label, value) in program.symbols.entries.sortedBy { it.value }) {
            out("  %-20s $%04X".format(label, value and 0xFFFF))
        }
    }

    fun diskImage(programs: List<Program>): ByteArray = try {
        Devkit.disk(programs)
    } catch (e: IllegalArgumentException) {
        throw BuildError(e.message ?: "Can't make the disk")
    }

    all?.let { directory ->
        if (sources.isNotEmpty() || name != null || exec != null) {
            throw IllegalArgumentException("--all builds a whole directory: no sources, --name or --exec with it")
        }
        val files = directory.listFiles { file -> file.isFile && file.extension.lowercase() in Devkit.SOURCE_EXTENSIONS }
            ?.sortedBy { it.name }
            ?: throw BuildError("No directory ${directory.path}")
        files.groupBy { it.nameWithoutExtension }.values.firstOrNull { it.size > 1 }?.let { same ->
            throw BuildError("${same.joinToString(" and ") { it.name }} would both be ${same[0].nameWithoutExtension}.d64: rename one")
        }
        val target = output ?: File(directory, "build")
        target.mkdirs()
        for (source in files) {
            val program = Devkit.build(source)
            val disk = File(target, source.nameWithoutExtension + ".d64")
            disk.writeBytes(diskImage(listOf(program)))
            out("${source.path} -> ${disk.path}")
            report(source, program)
        }
        return
    }

    if (sources.isEmpty()) throw IllegalArgumentException("No source files")
    if (sources.size > 1 && (name != null || exec != null)) {
        throw IllegalArgumentException("--name and --exec go with a single source")
    }
    val programs = sources.map { source ->
        Devkit.build(source, name ?: Devkit.fileName(source), exec).also { report(source, it) }
    }
    val disk = output ?: File(sources[0].parentFile, sources[0].nameWithoutExtension + ".d64")
    val image = diskImage(programs)
    disk.absoluteFile.parentFile?.mkdirs()
    disk.writeBytes(image)
    out("Wrote ${disk.path}: " + programs.joinToString(", ") { describe(it.file) })
}

private fun describe(file: PrgFile): String =
    if (file.isBasic) "${file.name} (BASIC, ${file.data.size} bytes)"
    else "${file.name} ($%04X-$%04X, SYS %d)".format(file.load, file.load + file.data.size - 1, file.exec)
