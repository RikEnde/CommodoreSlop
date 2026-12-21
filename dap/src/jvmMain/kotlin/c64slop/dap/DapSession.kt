// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.dap

import c64slop.debugger.DebugSnapshot
import c64slop.debugger.DebugStop
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * One editor's debugging session. Requests come in through [receive], and
 * responses and events go out through [send]. Everything runs on the session's
 * own thread, snapshots of the machine included, so nothing here needs a lock
 * and the emulation thread never waits for the editor.
 *
 * The machine is one thread to the editor. Whether it is running is learnt only
 * from its snapshots, so stopping it in the debugger window shows in the editor too.
 *
 * Steps go by source line: a step from a line with several instructions runs
 * them all, a call to code without source is stepped over, and interrupts run
 * unseen. Outside the program a step is one instruction.
 */
internal class DapSession(private val host: DapHost, private val send: (Map<String, Any?>) -> Unit) : AutoCloseable {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "dap-session").apply { isDaemon = true } }
    private val target = host.target
    private var sequence = 0

    private var program: DebugProgram? = null
    private var launched = false
    private var stopOnEntry = false

    /** The breakpoints this editor set, by address, with their ids. */
    private var breakpoints = mapOf<Int, Int>()
    private var nextBreakpoint = 1

    private var snapshot: DebugSnapshot? = null
    private var stopped = false

    /** The editor asked the machine to run, so it needn't be told that it does. */
    private var resuming = false

    /** Pause as soon as the machine runs: a pause in the same moment as a resume would leave no trace of either. */
    private var pauseWanted = false

    /** The line being stepped through, until a stop on another. */
    private var stepLine: Int? = null

    private val watch = target.watch { next -> submit { update(next) } }

    fun receive(message: Map<*, *>) {
        if (message["type"] == "request") submit { request(message) }
    }

    private fun submit(work: () -> Unit) {
        if (worker.isShutdown) return
        try {
            worker.execute {
                try {
                    work()
                } catch (e: IOException) {
                    // The editor went away: the server's read ends too, and closes this.
                }
            }
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            // Closed meanwhile.
        }
    }

    /** Ends the session: its breakpoints go, and the machine runs on. */
    override fun close() {
        watch.close()
        submit { leave() }
        worker.shutdown()
        worker.awaitTermination(1, TimeUnit.SECONDS)
    }

    private fun leave() {
        for (address in breakpoints.keys) target.setBreakpoint(address, false)
        breakpoints = emptyMap()
        if (stopped) target.debugContinue()
        stopped = false
    }

    // ------------------------------------------------------------ requests

    private class Failure(message: String) : Exception(message)

    private fun request(message: Map<*, *>) {
        val command = message["command"] as? String ?: return
        val arguments = message["arguments"] as? Map<*, *> ?: emptyMap<Any, Any>()

        // What to do once the response is sent: events about it must come after.
        var then: () -> Unit = {}
        fun result(): Map<String, Any?>? {
            when (command) {
                "initialize" -> return CAPABILITIES
                "launch", "attach" -> {
                    load(command, arguments)
                    then = { event("initialized") }
                }
                "setBreakpoints" -> return setBreakpoints(arguments)
                "setExceptionBreakpoints" -> {}
                "configurationDone" -> then = ::begin
                "threads" -> return mapOf("threads" to listOf(mapOf("id" to THREAD, "name" to "6502")))
                "stackTrace" -> return stackTrace(arguments)
                "scopes" -> return scopes()
                "variables" -> return mapOf("variables" to variables(int(arguments, "variablesReference")))
                "evaluate" -> return evaluate(arguments["expression"] as? String ?: "")
                "readMemory" -> return readMemory(arguments)
                "continue" -> {
                    then = { resume { target.debugContinue() } }
                    return mapOf("allThreadsContinued" to true)
                }
                "pause" -> then = { if (resuming) pauseWanted = true else target.debugPause() }
                "next" -> then = { step(arguments, into = false) }
                "stepIn" -> then = { step(arguments, into = true) }
                "stepOut" -> then = { resume { target.debugStepOut() } }
                "disconnect" -> then = {
                    leave()
                    if (arguments["terminateDebuggee"] == true) host.quit()
                }
                else -> throw Failure("C64slop doesn't support $command")
            }
            return null
        }

        val response = linkedMapOf("type" to "response", "request_seq" to message["seq"], "command" to command)
        try {
            val body = result()
            response["success"] = true
            if (body != null) response["body"] = body
        } catch (e: Exception) {
            if (e !is Failure && e !is IOException) e.printStackTrace()
            val text = e.message ?: e.toString()
            response["success"] = false
            response["message"] = text
            response["body"] = mapOf("error" to mapOf("id" to 1, "format" to text.replace("{", "(").replace("}", ")"), "showUser" to true))
            then = {}
        }
        post(response)
        then()
    }

    private fun post(message: Map<String, Any?>) = send(mapOf("seq" to ++sequence) + message)

    private fun event(name: String, body: Map<String, Any?>? = null) =
        post(mapOf("type" to "event", "event" to name) + if (body == null) emptyMap() else mapOf("body" to body))

    private fun int(arguments: Map<*, *>, name: String, default: Int? = null): Int =
        (arguments[name] as? Number)?.toInt() ?: default ?: throw Failure("$name is missing")

    /** Attaching without a program debugs whatever runs, as machine code only. */
    private fun load(command: String, arguments: Map<*, *>) {
        launched = command == "launch"
        stopOnEntry = arguments["stopOnEntry"] == true
        val path = arguments["program"] as? String
        if (path == null) {
            if (launched) throw Failure("The launch configuration needs a \"program\": the .asm file to run")
            return
        }
        program = host.build(File(path))
    }

    private fun begin() {
        if (!launched) return
        resuming = stopped
        host.run()
        if (stopOnEntry) target.debugRunTo(program!!.entry)
    }

    /** Replaces this editor's breakpoints. Only the program's own source can have any. */
    private fun setBreakpoints(arguments: Map<*, *>): Map<String, Any?> {
        val path = (arguments["source"] as? Map<*, *>)?.get("path") as? String
        val lines = (arguments["breakpoints"] as? List<*> ?: emptyList<Any>()).map { int(it as Map<*, *>, "line") }
        val program = program
        if (program == null || path == null || File(path).canonicalFile != program.source.canonicalFile) {
            return mapOf("breakpoints" to lines.map {
                mapOf("verified" to false, "line" to it, "message" to "This file isn't the program being debugged")
            })
        }
        val wanted = LinkedHashMap<Int, Int>()
        val results = lines.map { line ->
            val actual = program.lineWithCode(line)
                ?: return@map mapOf("verified" to false, "line" to line, "message" to "There is no code from here on")
            val address = program.addressOf(actual)!!
            val id = wanted.getOrPut(address) { breakpoints[address] ?: nextBreakpoint++ }
            mapOf("id" to id, "verified" to true, "line" to actual, "instructionReference" to reference(address))
        }
        for (address in breakpoints.keys - wanted.keys) target.setBreakpoint(address, false)
        for (address in wanted.keys - breakpoints.keys) target.setBreakpoint(address, true)
        breakpoints = wanted
        return mapOf("breakpoints" to results)
    }

    // ------------------------------------------------------------ running and stopping

    private fun resume(command: () -> Unit) {
        if (!stopped || resuming) return
        resuming = true
        command()
    }

    private fun step(arguments: Map<*, *>, into: Boolean) {
        val now = snapshot ?: return
        val pc = now.state.programCounter
        if (arguments["granularity"] == "instruction") {
            resume { if (into) target.debugStepInto() else target.debugStepOver() }
            return
        }
        stepLine = program?.lineAt(pc)
        val called = if (now.peek(pc) == JSR) now.peek(pc + 1) or (now.peek(pc + 2) shl 8) else null
        resume {
            // Stepping over also passes an interrupt; run to the start of a subroutine for the same reason.
            when {
                into && called != null && program?.lineAt(called) != null -> {
                    stepLine = null
                    target.debugRunTo(called)
                }
                else -> target.debugStepOver()
            }
        }
    }

    private fun update(next: DebugSnapshot) {
        snapshot = next
        if (next.paused == stopped) return
        if (!next.paused) {
            stopped = false
            if (!resuming) event("continued", mapOf("threadId" to THREAD, "allThreadsContinued" to true))
            resuming = false
            if (pauseWanted) target.debugPause()
            pauseWanted = false
            return
        }
        stopped = true
        val pc = next.state.programCounter
        val line = stepLine
        if (line != null && next.stop == DebugStop.STEP && program?.lineAt(pc) == line && program?.addressOf(line) != pc) {
            // Still partway through the line.
            resume { target.debugStepOver() }
            return
        }
        stepLine = null
        val reason = when (next.stop) {
            DebugStop.BREAKPOINT -> "breakpoint"
            DebugStop.STEP -> "step"
            DebugStop.RUN_TO -> if (stopOnEntry && pc == program?.entry) "entry" else "step"
            DebugStop.ERROR -> "exception"
            else -> "pause"
        }
        stopOnEntry = false
        event("stopped", buildMap {
            put("reason", reason)
            put("threadId", THREAD)
            put("allThreadsStopped", true)
            next.stopReason?.let { put(if (next.stop == DebugStop.ERROR) "text" else "description", it) }
            breakpoints[pc]?.takeIf { reason == "breakpoint" }?.let { put("hitBreakpointIds", listOf(it)) }
        })
    }

    // ------------------------------------------------------------ looking

    private fun now(): DebugSnapshot = snapshot?.takeIf { stopped } ?: throw Failure("The machine is running")

    private fun stackTrace(arguments: Map<*, *>): Map<String, Any?> {
        val addresses = callers(now())
        val from = int(arguments, "startFrame", 0).coerceAtLeast(0)
        val count = int(arguments, "levels", 0).let { if (it <= 0) addresses.size else it }
        val frames = addresses.withIndex().drop(from).take(count).map { (index, address) ->
            val line = program?.lineAt(address)
            buildMap {
                put("id", index + 1)
                put("name", describe(address))
                put("line", line ?: 0)
                put("column", if (line == null) 0 else 1)
                put("instructionPointerReference", reference(address))
                if (line == null) {
                    put("presentationHint", "subtle")
                } else {
                    val source = program!!.source
                    put("source", mapOf("name" to source.name, "path" to source.canonicalPath))
                }
            }
        }
        return mapOf("stackFrames" to frames, "totalFrames" to addresses.size)
    }

    /**
     * The PC, then each JSR that seems to have led there. The 6502 keeps no
     * record of calls, so this takes any two bytes on the stack that point at
     * the end of a JSR for a return address. Data pushed there can look like one.
     */
    private fun callers(now: DebugSnapshot): List<Int> {
        val found = mutableListOf(now.state.programCounter)
        var at = now.state.stackPointer + 1
        while (at < 0xFF && found.size < MAX_FRAMES) {
            val call = ((now.peek(0x100 + at) or (now.peek(0x101 + at) shl 8)) - 2) and 0xFFFF
            if (now.peek(call) == JSR) {
                found += call
                at += 2
            } else {
                at++
            }
        }
        return found
    }

    /** `loop+3`, `CHROUT` or `$E5CD`. */
    private fun describe(address: Int): String {
        val label = program?.labelBefore(address)
        return when {
            label == null -> host.nameOf(address) ?: hex4(address)
            label.value == address -> label.key
            else -> "${label.key}+${address - label.value}"
        }
    }

    private fun scopes(): Map<String, Any?> {
        now()
        fun scope(name: String, reference: Int, hint: String? = null) = buildMap {
            put("name", name)
            put("variablesReference", reference)
            put("expensive", false)
            if (hint != null) put("presentationHint", hint)
        }
        return mapOf("scopes" to buildList {
            add(scope("Registers", REGISTERS, "registers"))
            if (!program?.labels.isNullOrEmpty()) add(scope("Labels", LABELS, "locals"))
            if (!program?.constants.isNullOrEmpty()) add(scope("Constants", CONSTANTS))
        })
    }

    private fun variables(reference: Int): List<Map<String, Any?>> {
        val now = now()
        return when (reference) {
            REGISTERS -> REGISTER_NAMES.map { register(now, it)!! }
            FLAGS -> "NV-BDIZC".mapIndexedNotNull { i, flag ->
                if (flag == '-') null else variable(flag.toString(), ((now.state.status shr (7 - i)) and 1).toString())
            }
            LABELS -> program!!.labels.map { (name, address) -> memory(now, name, address) }
            CONSTANTS -> program!!.constants.map { (name, value) -> constant(name, value) }
            else -> throw Failure("No such variables: $reference")
        }
    }

    private fun variable(name: String, value: String, children: Int = 0, address: Int? = null) = buildMap {
        put("name", name)
        put("value", value)
        put("variablesReference", children)
        if (address != null) put("memoryReference", reference(address))
    }

    private fun register(now: DebugSnapshot, name: String): Map<String, Any?>? {
        val s = now.state
        return when (name) {
            "A" -> variable(name, byte(s.accumulator))
            "X" -> variable(name, byte(s.x))
            "Y" -> variable(name, byte(s.y))
            "SP" -> variable(name, hex2(s.stackPointer), address = 0x100 + s.stackPointer)
            "PC" -> variable(name, hex4(s.programCounter), address = s.programCounter)
            "P" -> variable(name, "${hex2(s.status)} ${s.flags}", FLAGS)
            else -> null
        }
    }

    /** `$C010: 48 45 4C 4C 4F 2C 20 57 "HELLO, W"`. */
    private fun memory(now: DebugSnapshot, name: String, address: Int): Map<String, Any?> {
        val bytes = List(SHOWN_BYTES) { now.peek(address + it) }
        val text = bytes.joinToString("") { if (it in 0x20..0x7E) it.toChar().toString() else "." }
        return variable(name, hex4(address) + ": " + bytes.joinToString(" ") { "%02X".format(it) } + " \"$text\"", address = address)
    }

    private fun constant(name: String, value: Int) =
        if (value in 0..0xFFFF) variable(name, "${if (value > 0xFF) hex4(value) else hex2(value)} ($value)", address = value)
        else variable(name, value.toString())

    /** A register, a name from the program, or an address such as `$C010` for the memory there. */
    private fun evaluate(expression: String): Map<String, Any?> {
        val now = now()
        val name = expression.trim()
        val address = ADDRESS.matchEntire(name)?.groupValues?.get(1)?.toInt(16)
        val found = program?.labels?.get(name)?.let { memory(now, name, it) }
            ?: program?.constants?.get(name)?.let { constant(name, it) }
            ?: register(now, name.uppercase())
            ?: address?.let { memory(now, name, it) }
            ?: throw Failure("Not a register, label, constant or address such as \$C000: $name")
        return found - "name" - "value" + ("result" to found["value"])
    }

    private fun readMemory(arguments: Map<*, *>): Map<String, Any?> {
        val now = snapshot ?: throw Failure("The machine hasn't started")
        val base = (arguments["memoryReference"] as? String)?.removePrefix("0x")?.toIntOrNull(16) ?: throw Failure("Bad memory reference")
        val start = base + int(arguments, "offset", 0)
        val count = int(arguments, "count").coerceAtLeast(0)
        // There is memory from 0 to FFFF; the rest of what was asked for is unreadable.
        if (start !in 0..0xFFFF) return mapOf("address" to "0x%X".format(start.coerceAtLeast(0)), "unreadableBytes" to count)
        val readable = minOf(count, 0x10000 - start)
        val bytes = ByteArray(readable) { now.peek(start + it).toByte() }
        return mapOf(
            "address" to reference(start),
            "data" to Base64.getEncoder().encodeToString(bytes),
            "unreadableBytes" to count - readable,
        )
    }

    private companion object {
        const val THREAD = 1
        const val REGISTERS = 1
        const val FLAGS = 2
        const val LABELS = 3
        const val CONSTANTS = 4
        const val JSR = 0x20
        const val MAX_FRAMES = 32
        const val SHOWN_BYTES = 8
        val REGISTER_NAMES = listOf("A", "X", "Y", "SP", "PC", "P")
        val ADDRESS = Regex("(?:&|\\$|0x)([0-9A-Fa-f]{1,4})")
        val CAPABILITIES = mapOf(
            "supportsConfigurationDoneRequest" to true,
            "supportsEvaluateForHovers" to true,
            "supportsReadMemoryRequest" to true,
            "supportsSteppingGranularity" to true,
            "supportTerminateDebuggee" to true,
        )

        fun hex2(value: Int) = "$%02X".format(value)
        fun hex4(value: Int) = "$%04X".format(value)
        fun reference(address: Int) = "0x%04X".format(address)

        /** `$41 (65) 'A'`. */
        fun byte(value: Int) = "${hex2(value)} ($value)" + if (value in 0x20..0x7E) " '${value.toChar()}'" else ""
    }
}
