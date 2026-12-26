// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.desktop

import c64slop.c64.C64Labels
import c64slop.c64.C64Snapshot
import c64slop.c64.Disk
import c64slop.c64.Joystick
import c64slop.c64.KeyboardMatrix.Key
import c64slop.c64.Tape
import c64slop.c64.VideoStandard
import c64slop.dap.DapServer
import c64slop.debugger.DebuggerWindow
import c64slop.host.BOOT_FRAMES
import c64slop.host.EditorHost
import c64slop.host.Emulator
import c64slop.host.Floppy
import c64slop.host.Options
import c64slop.host.ProgramFile
import c64slop.host.Roms
import c64slop.host.StateFile
import c64slop.host.TapeFile
import c64slop.host.defaultDiskDirectory
import c64slop.host.defaultProgramDirectory
import c64slop.host.defaultStateDirectory
import c64slop.host.defaultTapeDirectory
import c64slop.host.isBundled
import c64slop.host.saveDirectory
import java.awt.BorderLayout
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.desktop.QuitStrategy
import java.awt.event.ActionEvent
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.InputEvent
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.io.File
import java.io.IOException
import javax.swing.AbstractAction
import javax.swing.ButtonGroup
import javax.swing.JCheckBoxMenuItem
import javax.swing.JFrame
import javax.swing.JMenu
import javax.swing.JMenuBar
import javax.swing.JMenuItem
import javax.swing.JOptionPane
import javax.swing.JRadioButtonMenuItem
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.WindowConstants
import kotlin.system.exitProcess

/** The emulator window: the picture, the keyboard and the menus. Adapted from Beebslop's `EmulatorWindow`. */
class EmulatorWindow(private val roms: Roms, private val options: Options) : Emulator.Listener {
    /** The datasette's keys, as the Tape menu last set them. */
    private enum class TapeKeys { STOP, PLAY, RECORD }

    private val emulator = Emulator({ roms.newMachine(it) }, options.standard, options.sound, this)
    private val frame = JFrame()
    private val screen = ScreenPanel(emulator)
    private val isMac = System.getProperty("os.name").startsWith("Mac")
    private val pauseItem = JCheckBoxMenuItem("Pause")
    private val shiftLockItem = JCheckBoxMenuItem("SHIFT LOCK  (Caps Lock)")
    /**
     * Host keys down now, by code and location. A held key repeats its press
     * events, but is released once; repeats must not press again.
     */
    private val heldHostKeys = mutableSetOf<Int>()
    private var naturalLayout = false
    private var shiftLock = false
    private var joystickPort = options.joystickPort
    @Volatile private var motorRunning = false
    private var tapeName: String? = null
    private var tapeKeys = TapeKeys.STOP
    private var diskName: String? = null
    private val writeProtectItem = JCheckBoxMenuItem("Write Protect")
    @Volatile private var diskMotor = false
    private val standardItems = mutableMapOf<VideoStandard, JRadioButtonMenuItem>()
    private val diskMenu = JMenu("Disk")

    /** Save the machine on quitting, to carry on from next time; off after Delete Resume State. */
    private var saveOnQuit = true

    /** Where Save State As and Load State last looked. */
    private var stateDirectory: File? = null
    private val debuggerWindow by lazy {
        DebuggerWindow(emulator.debugTarget, "C64slop Debugger", C64Labels::forAddress, AppIcon::install)
    }

    fun show() {
        frame.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
        frame.addWindowListener(object : WindowAdapter() {
            override fun windowClosed(e: WindowEvent) {
                emulator.stop()
                saveResumeState()
                exitProcess(0)
            }
        })
        // Quitting from the menu bar or the Dock closes the window, so the disk and the state are saved.
        if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.APP_QUIT_STRATEGY)) {
            Desktop.getDesktop().setQuitStrategy(QuitStrategy.CLOSE_ALL_WINDOWS)
        }
        AppIcon.install(frame)
        frame.jMenuBar = createMenuBar()
        frame.contentPane.add(screen, BorderLayout.CENTER)
        screen.scale = options.scale
        screen.standard = options.standard
        screen.addKeyListener(keyListener)
        screen.addFocusListener(object : FocusAdapter() {
            // Keys released while another window has focus never reach us.
            override fun focusLost(e: FocusEvent) = releaseAll()
        })
        updateTitle()
        frame.pack()
        frame.setLocationRelativeTo(null)
        frame.isVisible = true
        screen.requestFocusInWindow()
        for (address in options.breakpoints) emulator.setBreakpoint(address, true)
        options.state?.let { loadState(it) }
        if (options.resumes) resumeFrom(StateFile.resumeFile())
        options.tape?.let { insertTape(it) }
        options.disk?.let { insertDisk(it) }
        options.program?.let { loadProgram(it, delayFrames = BOOT_FRAMES) }
        options.typeText?.let { emulator.type(it, delayFrames = BOOT_FRAMES) }
        options.run?.let { file ->
            insertDisk(file)?.let { emulator.typeCommands(it.runCommand, delayFrames = BOOT_FRAMES) }
        }
        emulator.start()
        options.debugPort?.let { startDebugServer(it) }
    }

    /** Waits for an editor, and says where on standard output, which tells the editor that it can connect. */
    private fun startDebugServer(port: Int) {
        val host = EditorHost(
            emulator,
            inserted = { source ->
                SwingUtilities.invokeLater {
                    diskName = source.name
                    writeProtectItem.isSelected = false
                    updateTitle()
                }
            },
            close = { SwingUtilities.invokeLater { frame.dispose() } },
        )
        try {
            val server = DapServer(port, host)
            server.start()
            println("DAP server listening at: 127.0.0.1:${server.port}")
        } catch (e: IOException) {
            System.err.println("Couldn't listen on port $port: ${e.message}")
            JOptionPane.showMessageDialog(frame, "Couldn't listen for an editor on port $port:\n${e.message}", "C64slop", JOptionPane.ERROR_MESSAGE)
        }
    }

    override fun frameReady(frameCount: Long) = screen.repaint()

    override fun stopped(error: Throwable) {
        SwingUtilities.invokeLater {
            pauseItem.isSelected = true
            updateTitle()
            JOptionPane.showMessageDialog(
                frame,
                "The emulated machine stopped:\n${error.message ?: error}\n\n" +
                    "Use Machine > Reset or Machine > Power Cycle to restart.",
                "C64slop",
                JOptionPane.ERROR_MESSAGE,
            )
        }
    }

    override fun pausedChanged(paused: Boolean) {
        SwingUtilities.invokeLater {
            pauseItem.isSelected = paused
            updateTitle()
        }
    }

    override fun debuggerStopped() {
        SwingUtilities.invokeLater { debuggerWindow.show() }
    }

    override fun motorChanged(on: Boolean) {
        motorRunning = on
        SwingUtilities.invokeLater { updateTitle() }
    }

    override fun diskMotorChanged(on: Boolean) {
        diskMotor = on
        SwingUtilities.invokeLater { updateTitle() }
    }

    override fun diskSaveFailed(file: File, error: IOException) {
        SwingUtilities.invokeLater {
            JOptionPane.showMessageDialog(
                frame,
                "Couldn't save the disk to ${file.name}:\n${error.message ?: error}\n\n" +
                    "Changes are no longer saved automatically. Use Disk > Save Disk As to keep them.",
                "C64slop",
                JOptionPane.ERROR_MESSAGE,
            )
        }
    }

    private fun log(e: KeyEvent, result: Any?) {
        if (!options.logKeys) return
        val char = if (e.keyChar == KeyEvent.CHAR_UNDEFINED) "undefined" else "'${e.keyChar}' U+%04X".format(e.keyChar.code)
        val kind = when (e.id) {
            KeyEvent.KEY_PRESSED -> "pressed "
            KeyEvent.KEY_RELEASED -> "released"
            else -> "typed   "
        }
        println(
            "$kind ${KeyEvent.getKeyText(e.keyCode)} (code ${e.keyCode}, location ${e.keyLocation}) char $char " +
                "modifiers [${InputEvent.getModifiersExText(e.modifiersEx)}] -> ${result ?: "nothing"}" +
                if (naturalLayout) "  [natural]" else "",
        )
    }

    /** What a key press does, for --log-keys. */
    private fun describe(e: KeyEvent): Any? = when {
        KeyMapping.isRestore(e.keyCode) -> "RESTORE"
        KeyMapping.isShiftLock(e.keyCode) -> "SHIFT LOCK"
        joystickPort != 0 && KeyMapping.joystickDirection(e.keyCode) != null ->
            "joystick $joystickPort ${KeyMapping.joystickDirection(e.keyCode)}"
        naturalLayout -> KeyMapping.naturalModifier(e.keyCode, e.keyLocation)
            ?: KeyMapping.naturalStroke(e.keyCode, e.keyChar, e.isControlDown, e.isAltDown || e.isAltGraphDown)
        else -> KeyMapping.forKeyCode(e.keyCode, e.keyLocation).takeIf { it.isNotEmpty() }
    }

    private val keyListener = object : KeyAdapter() {
        override fun keyTyped(e: KeyEvent) = log(e, null)

        override fun keyPressed(e: KeyEvent) {
            if (options.logKeys) log(e, describe(e))
            // Leave Command shortcuts to the menu bar.
            if (e.isMetaDown) return
            e.consume()
            // The host repeats a held key; the C64's KERNAL has its own auto-repeat.
            // Caps Lock reports a press each time it turns on, so it isn't a repeat.
            if (!heldHostKeys.add(hostKey(e)) && !KeyMapping.isShiftLock(e.keyCode)) return
            if (KeyMapping.isRestore(e.keyCode)) {
                emulator.setRestore(true)
                return
            }
            if (KeyMapping.isShiftLock(e.keyCode)) {
                hostCapsLock(down = true)
                return
            }
            val direction = if (joystickPort != 0) KeyMapping.joystickDirection(e.keyCode) else null
            if (direction != null) {
                emulator.joystick(joystickPort, direction, down = true)
                // Space and Enter fire, and are the C64's Space and RETURN too.
                if (direction != Joystick.Direction.FIRE) return
            }
            if (naturalLayout) {
                val modifier = KeyMapping.naturalModifier(e.keyCode, e.keyLocation)
                if (modifier != null) {
                    emulator.naturalModifier(modifier, down = true)
                } else {
                    val stroke = KeyMapping.naturalStroke(e.keyCode, e.keyChar, e.isControlDown, e.isAltDown || e.isAltGraphDown)
                    if (stroke != null) emulator.naturalKeyDown(e.keyCode, stroke)
                }
                return
            }
            KeyMapping.forKeyCode(e.keyCode, e.keyLocation).takeIf { it.isNotEmpty() }?.let(emulator::press)
        }

        override fun keyReleased(e: KeyEvent) {
            log(e, null)
            e.consume()
            heldHostKeys.remove(hostKey(e))
            if (KeyMapping.isRestore(e.keyCode)) {
                emulator.setRestore(false)
                return
            }
            if (KeyMapping.isShiftLock(e.keyCode)) {
                hostCapsLock(down = false)
                return
            }
            val direction = if (joystickPort != 0) KeyMapping.joystickDirection(e.keyCode) else null
            if (direction != null) {
                emulator.joystick(joystickPort, direction, down = false)
                if (direction != Joystick.Direction.FIRE) return
            }
            if (naturalLayout) {
                val modifier = KeyMapping.naturalModifier(e.keyCode, e.keyLocation)
                if (modifier != null) emulator.naturalModifier(modifier, down = false) else emulator.naturalKeyUp(e.keyCode)
                return
            }
            KeyMapping.forKeyCode(e.keyCode, e.keyLocation).takeIf { it.isNotEmpty() }?.let(emulator::release)
        }
    }

    /**
     * The host's Caps Lock is a toggle, like SHIFT LOCK. On macOS, Java reports
     * a press when it turns on and a release when it turns off; elsewhere it
     * reports both for each press, so a press flips it.
     */
    private fun hostCapsLock(down: Boolean) {
        when {
            isMac -> setShiftLock(down)
            down -> setShiftLock(!shiftLock)
        }
    }

    private fun setShiftLock(on: Boolean) {
        shiftLock = on
        shiftLockItem.isSelected = on
        emulator.setShiftLock(on)
        updateTitle()
    }

    /** A host key, told apart by where it is: the left and right Shift are different keys. */
    private fun hostKey(e: KeyEvent): Int = e.keyCode * 8 + e.keyLocation

    /** Let go of every key, on the C64 and in our record of the host's. */
    private fun releaseAll() {
        heldHostKeys.clear()
        emulator.releaseAll()
    }

    private fun setNaturalLayout(natural: Boolean) {
        naturalLayout = natural
        // Keys held now would never be released by the other layout's handling.
        releaseAll()
        updateTitle()
        screen.requestFocusInWindow()
    }

    private fun setJoystickPort(port: Int) {
        joystickPort = port
        releaseAll()
        updateTitle()
        screen.requestFocusInWindow()
    }

    private fun createMenuBar() = JMenuBar().apply {
        add(JMenu("Machine").apply {
            pauseItem.accelerator = shortcut(KeyEvent.VK_P)
            pauseItem.addActionListener {
                emulator.paused = pauseItem.isSelected
                updateTitle()
            }
            add(pauseItem)
            add(item("Reset", shortcut(KeyEvent.VK_R)) {
                resume()
                emulator.reset()
            })
            add(item("Power Cycle", null) {
                resume()
                emulator.powerCycle()
                updateDiskMenu(hasDrive = roms.dos != null)
            })
            addSeparator()
            add(item("Save State As...", null) { saveStateAs() })
            add(item("Load State...", null) { chooseState() })
            add(item("Delete Resume State...", null) { deleteResumeState() })
            addSeparator()
            val standards = ButtonGroup()
            for ((standard, title) in listOf(
                VideoStandard.PAL to "PAL  (Europe, 50 Hz)",
                VideoStandard.NTSC to "NTSC  (America, 60 Hz)",
            )) {
                val choice = JRadioButtonMenuItem(title, standard == options.standard)
                choice.toolTipText = "Switches to a ${standard.name} C64 by power cycling: what is in memory is lost"
                choice.addActionListener { setStandard(standard) }
                standards.add(choice)
                standardItems[standard] = choice
                add(choice)
            }
            addSeparator()
            add(item("Load Program...", shortcut(KeyEvent.VK_L)) { chooseProgram() })
            addSeparator()
            add(JCheckBoxMenuItem("Sound", options.sound).apply {
                isEnabled = options.sound
                addActionListener { emulator.volume = if (isSelected) 1f else 0f }
            })
            if (!isMac) {
                addSeparator()
                add(item("Quit", null) { frame.dispose() })
            }
        })
        add(JMenu("Edit").apply {
            add(item("Paste as Typing", shortcut(KeyEvent.VK_V)) { pasteClipboard() })
            add(item("Stop Typing", null) { emulator.cancelTyping() })
        })
        add(createKeysMenu())
        add(createTapeMenu())
        add(createDiskMenu())
        add(JMenu("Joystick").apply {
            val group = ButtonGroup()
            for ((port, title) in listOf(0 to "None", 1 to "Port 1", 2 to "Port 2")) {
                val choice = JRadioButtonMenuItem(title, port == joystickPort)
                choice.toolTipText = if (port == 0) {
                    "The arrow keys are the C64's cursor keys"
                } else {
                    "The arrow keys move a joystick in port $port; Space and Enter fire, and are the C64's Space and RETURN too"
                }
                choice.addActionListener { setJoystickPort(port) }
                group.add(choice)
                add(choice)
            }
        })
        add(JMenu("Debug").apply {
            // Cmd+D (Ctrl+Shift+D) is Insert Disk here, so the debugger has B.
            add(item("Debugger...", shortcut(KeyEvent.VK_B)) { debuggerWindow.show() })
            add(item("Break into Debugger", null) {
                emulator.paused = true
                pauseItem.isSelected = true
                updateTitle()
                debuggerWindow.show()
            })
        })
        add(JMenu("View").apply {
            val group = ButtonGroup()
            for (scale in 1..3) {
                val choice = JRadioButtonMenuItem("${scale}x", scale == options.scale)
                choice.accelerator = shortcut(KeyEvent.VK_0 + scale)
                choice.addActionListener {
                    screen.scale = scale
                    frame.pack()
                }
                group.add(choice)
                add(choice)
            }
        })
        add(JMenu("Help").apply {
            add(item("Keyboard", null) { showKeyboardHelp() })
        })
    }

    /** C64 keys a host keyboard lacks, or that need a held modifier. */
    private fun createKeysMenu() = JMenu("Keys").apply {
        add(item("RUN/STOP + RESTORE", null) {
            resume()
            emulator.runStopRestore()
        })
        add(item("RUN/STOP  (Esc)", null) { emulator.tap(Key.RUN_STOP) })
        add(item("C= + SHIFT  (switch character set)", null) { emulator.tap(Key.COMMODORE, Key.LEFT_SHIFT) })
        add(shiftLockItem.apply { addActionListener { setShiftLock(isSelected) } })
        addSeparator()
        add(item("£  (Insert)", null) { emulator.tap(Key.POUND) })
        add(item("=  (Page Down)", null) { emulator.tap(Key.EQUALS) })
        add(item("π  (SHIFT + ↑)", null) { emulator.tap(Key.LEFT_SHIFT, Key.UP_ARROW) })
        add(item("CLR  (SHIFT + CLR/HOME)", null) { emulator.tap(Key.LEFT_SHIFT, Key.CLR_HOME) })
        addSeparator()
        add(JMenu("Function Keys").apply {
            val keys = listOf(Key.F1, Key.F3, Key.F5, Key.F7)
            for (n in 1..8) {
                val key = keys[(n - 1) / 2]
                add(item("f$n  (F$n)", null) {
                    if (n % 2 == 1) emulator.tap(key) else emulator.tap(Key.LEFT_SHIFT, key)
                })
            }
        })
        addSeparator()
        add(JMenu("Keyboard Layout").apply {
            val group = ButtonGroup()
            add(JRadioButtonMenuItem("Physical (for games)", true).also { choice ->
                choice.toolTipText = "Keys press the C64 key in the same place, so symbols follow the C64"
                choice.addActionListener { setNaturalLayout(false) }
                group.add(choice)
            })
            add(JRadioButtonMenuItem("Natural (for typing)").also { choice ->
                choice.toolTipText = "Keys type the character your own keyboard layout produces"
                choice.addActionListener { setNaturalLayout(true) }
                group.add(choice)
            })
        })
    }

    private fun createTapeMenu() = JMenu("Tape").apply {
        add(item("Insert Tape...", shortcut(KeyEvent.VK_O)) { chooseTape() })
        add(item("New Blank Tape", null) {
            emulator.insertTape(Tape.blank())
            tapeName = BLANK_TAPE
            updateTitle()
        })
        add(item("Save Tape As...", shortcut(KeyEvent.VK_S)) { saveTape() })
        addSeparator()
        add(item("Play", null) { setTapeKeys(TapeKeys.PLAY) })
        add(item("Record", null) { setTapeKeys(TapeKeys.RECORD) })
        add(item("Stop", null) { setTapeKeys(TapeKeys.STOP) })
        add(item("Rewind", null) {
            emulator.rewindTape()
            tapeKeys = TapeKeys.STOP
            updateTitle()
        })
        add(item("Eject", null) {
            emulator.ejectTape()
            tapeName = null
            tapeKeys = TapeKeys.STOP
            updateTitle()
        })
        addSeparator()
        add(JCheckBoxMenuItem("Fast Loading").apply {
            toolTipText = "Run flat out while the cassette motor runs"
            addActionListener {
                emulator.fastTape = isSelected
                updateTitle()
            }
        })
    }

    /** The 1541, device 8. */
    private fun createDiskMenu() = diskMenu.apply {
        updateDiskMenu(hasDrive = roms.dos != null)
        add(item("Insert Disk...", shortcut(KeyEvent.VK_D)) { chooseDisk() })
        add(item("New Blank Disk", null) {
            emulator.insertDisk(Disk.blank(), null)
            diskName = BLANK_DISK
            writeProtectItem.isSelected = false
            updateTitle()
        })
        add(item("Save Disk As...", null) { saveDisk() })
        addSeparator()
        add(writeProtectItem.apply {
            toolTipText = "Writes fail with WRITE PROTECT ON, like a disk with its notch covered"
            addActionListener { emulator.setWriteProtected(isSelected) }
        })
        add(item("Eject", null) {
            emulator.ejectDisk()
            diskName = null
            writeProtectItem.isSelected = false
            updateTitle()
        })
    }

    /** The menu works only on a machine with a 1541; one from a save state may have none. */
    private fun updateDiskMenu(hasDrive: Boolean) {
        diskMenu.isEnabled = hasDrive
        diskMenu.toolTipText = when {
            hasDrive -> null
            roms.dos == null -> "No disk drive: put dos1541.rom in the ROM directory"
            else -> "This save state has no disk drive. Machine > Power Cycle brings it back"
        }
    }

    private fun setTapeKeys(keys: TapeKeys) {
        tapeKeys = keys
        emulator.setTapeKeys(play = keys == TapeKeys.PLAY, record = keys == TapeKeys.RECORD)
        updateTitle()
    }

    private fun item(title: String, key: KeyStroke?, action: () -> Unit) =
        JMenuItem(object : AbstractAction(title) {
            override fun actionPerformed(e: ActionEvent) = action()
        }).apply { accelerator = key }

    /** Command on macOS. Ctrl+Shift elsewhere, so plain Ctrl stays the C64's. */
    private fun shortcut(keyCode: Int): KeyStroke = KeyStroke.getKeyStroke(
        keyCode,
        if (isMac) InputEvent.META_DOWN_MASK else InputEvent.CTRL_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK,
    )

    /** Power cycle into a machine for [standard]; the window takes that standard's shape. */
    private fun setStandard(standard: VideoStandard) {
        if (standard == emulator.standard) return
        resume()
        emulator.powerCycle(standard)
        updateDiskMenu(hasDrive = roms.dos != null)
        screen.standard = standard
        frame.pack()
        updateTitle()
        screen.requestFocusInWindow()
    }

    private fun resume() {
        emulator.paused = false
        pauseItem.isSelected = false
        updateTitle()
    }

    private fun updateTitle() {
        frame.title = "C64slop - Commodore 64" +
            (if (emulator.standard == VideoStandard.NTSC) "  [NTSC]" else "") +
            (if (shiftLock) "  [SHIFT LOCK]" else "") +
            (if (naturalLayout) "  [NATURAL]" else "") +
            (if (joystickPort != 0) "  [JOYSTICK $joystickPort]" else "") +
            (tapeName?.let { "  [$it]" } ?: "") +
            (if (tapeKeys != TapeKeys.STOP) "  [${tapeKeys.name}]" else "") +
            (if (emulator.fastTape) "  [FAST]" else "") +
            (if (motorRunning) "  [MOTOR]" else "") +
            (diskName?.let { "  [8: $it]" } ?: "") +
            (if (diskMotor) "  [DISK]" else "") +
            (if (emulator.paused) "  (paused)" else "")
    }

    // ---------------------------------------------------------------- save states

    /** The names of the media and the datasette's keys, so a restored state shows them as they were. */
    private fun stateNotes(): Map<String, String> = buildMap {
        tapeName?.let { put(TAPE_NOTE, it) }
        put(TAPE_KEYS_NOTE, tapeKeys.name)
        diskName?.let { put(DISK_NOTE, it) }
    }

    /** On quitting: saves the machine to carry on from next time. Its disk stays in its file. */
    private fun saveResumeState() {
        if (!saveOnQuit) return
        val file = StateFile.resumeFile()
        try {
            StateFile.save(emulator.snapshotAfterStop(stateNotes(), embedDisk = false), file)
        } catch (e: Exception) {
            System.err.println("Couldn't save the state to resume from in ${file.path}: ${e.message ?: e}")
        }
    }

    /**
     * At start: carries on from [file], if there is one and it fits the
     * options. A state that can't be read is left, to be replaced on quitting.
     */
    private fun resumeFrom(file: File) {
        if (!file.isFile) return
        val snapshot = try {
            StateFile.load(file)
        } catch (e: IOException) {
            System.err.println("Starting afresh: couldn't resume from ${file.path}: ${e.message ?: e}")
            return
        }
        // --ntsc asks for an NTSC machine; without it, the state's own standard is as good.
        if (options.standard == VideoStandard.NTSC && snapshot.standard != VideoStandard.NTSC) return
        if (!options.drive && snapshot.drive) return
        restoreSnapshot(snapshot, file.name)
    }

    private fun saveStateAs() {
        val dialog = FileDialog(frame, "Save State As", FileDialog.SAVE)
        dialog.directory = (stateDirectory ?: defaultStateDirectory()).path
        val media = diskName?.takeIf { it != BLANK_DISK } ?: tapeName?.takeIf { it != BLANK_TAPE }
        dialog.file = (media?.substringBeforeLast('.') ?: "c64slop") + ".${StateFile.EXTENSION}"
        dialog.isVisible = true
        val name = dialog.file
        screen.requestFocusInWindow()
        if (name == null) return
        stateDirectory = File(dialog.directory)
        val file = File(dialog.directory, if (name.contains('.')) name else "$name.${StateFile.EXTENSION}")
        // A named state keeps a copy of its disk, so it can be loaded however the disk's file changes.
        emulator.snapshot(stateNotes(), embedDisk = true) { snapshot ->
            SwingUtilities.invokeLater {
                try {
                    StateFile.save(snapshot, file)
                } catch (e: IOException) {
                    JOptionPane.showMessageDialog(frame, "Couldn't save ${file.name}:\n${e.message ?: e}", "Save State As", JOptionPane.ERROR_MESSAGE)
                }
            }
        }
    }

    private fun chooseState() {
        val dialog = FileDialog(frame, "Load State", FileDialog.LOAD)
        dialog.directory = (stateDirectory ?: defaultStateDirectory()).path
        dialog.isVisible = true
        val name = dialog.file
        screen.requestFocusInWindow()
        if (name == null) return
        stateDirectory = File(dialog.directory)
        loadState(File(dialog.directory, name))
    }

    private fun loadState(file: File) {
        val snapshot = try {
            StateFile.load(file)
        } catch (e: IOException) {
            JOptionPane.showMessageDialog(frame, "Couldn't load ${file.name}:\n${e.message ?: e}", "Load State", JOptionPane.ERROR_MESSAGE)
            return
        }
        restoreSnapshot(snapshot, file.name)
    }

    /** Swaps the running machine and its media for [snapshot]'s, from the file called [name]. */
    private fun restoreSnapshot(snapshot: C64Snapshot, name: String) {
        try {
            roms.check(snapshot.drive)
        } catch (e: IOException) {
            JOptionPane.showMessageDialog(frame, "Can't carry on from $name:\n${e.message}", "Load State", JOptionPane.ERROR_MESSAGE)
            return
        }
        val hasDisk = snapshot.disk != null || Emulator.DISK_FILE_NOTE in snapshot.notes
        val writeProtected = snapshot.disk?.writeProtected
        emulator.restore(snapshot, { roms.newMachine(snapshot.standard, snapshot.drive) }) { missing, error ->
            SwingUtilities.invokeLater {
                if (error != null) {
                    JOptionPane.showMessageDialog(frame, "Couldn't carry on from $name:\n${error.message ?: error}", "Load State", JOptionPane.ERROR_MESSAGE)
                    return@invokeLater
                }
                val notes = snapshot.notes
                standardItems[snapshot.standard]?.isSelected = true
                screen.standard = snapshot.standard
                frame.pack()
                tapeName = if (snapshot.tape != null) notes[TAPE_NOTE] ?: "tape" else null
                tapeKeys = TapeKeys.entries.find { it.name == notes[TAPE_KEYS_NOTE] } ?: TapeKeys.STOP
                val inDrive = hasDisk && missing.isEmpty()
                diskName = if (inDrive) notes[DISK_NOTE] ?: "disk" else null
                writeProtectItem.isSelected = inDrive && (writeProtected ?: (notes[Emulator.DISK_PROTECTED_NOTE] == "true"))
                updateDiskMenu(snapshot.drive)
                resume()
                if (missing.isNotEmpty()) {
                    JOptionPane.showMessageDialog(
                        frame,
                        "This disk couldn't be read, so the drive is empty:\n" + missing.joinToString("\n"),
                        "Load State",
                        JOptionPane.WARNING_MESSAGE,
                    )
                }
            }
        }
    }

    private fun deleteResumeState() {
        val answer = JOptionPane.showConfirmDialog(
            frame,
            "C64slop saves the machine when you quit, and carries on from there next time.\n" +
                "Delete that saved state? Nothing will be saved when you quit this time,\n" +
                "so C64slop starts afresh next time. States saved with Save State As stay.",
            "Delete Resume State",
            JOptionPane.OK_CANCEL_OPTION,
        )
        screen.requestFocusInWindow()
        if (answer != JOptionPane.OK_OPTION) return
        saveOnQuit = false
        val file = StateFile.resumeFile()
        if (file.exists() && !file.delete()) {
            JOptionPane.showMessageDialog(frame, "Couldn't delete ${file.path}.", "Delete Resume State", JOptionPane.ERROR_MESSAGE)
        }
    }

    private fun chooseTape() {
        val dialog = FileDialog(frame, "Insert Tape", FileDialog.LOAD)
        dialog.directory = defaultTapeDirectory().path
        dialog.isVisible = true
        val name = dialog.file
        if (name != null) insertTape(File(dialog.directory, name))
        screen.requestFocusInWindow()
    }

    private fun insertTape(file: File) {
        try {
            emulator.insertTape(TapeFile.load(file))
            tapeName = file.name
            updateTitle()
        } catch (e: IOException) {
            JOptionPane.showMessageDialog(frame, "Couldn't load ${file.name}:\n${e.message ?: e}", "Insert Tape", JOptionPane.ERROR_MESSAGE)
        }
    }

    /** Writes the cassette, with anything recorded on it, to a TAP file. */
    private fun saveTape() {
        val dialog = FileDialog(frame, "Save Tape As", FileDialog.SAVE)
        dialog.directory = saveDirectory(defaultTapeDirectory()).path
        dialog.file = tapeName?.takeIf { it.endsWith(".tap") } ?: "tape.tap"
        dialog.isVisible = true
        val name = dialog.file
        if (name == null) {
            screen.requestFocusInWindow()
            return
        }
        val file = File(dialog.directory, if (name.endsWith(".tap")) name else "$name.tap")
        emulator.exportTape { image ->
            SwingUtilities.invokeLater {
                if (image == null) {
                    JOptionPane.showMessageDialog(frame, "There is no tape in the datasette.", "Save Tape", JOptionPane.WARNING_MESSAGE)
                    return@invokeLater
                }
                try {
                    TapeFile.save(image, file)
                    tapeName = file.name
                    updateTitle()
                } catch (e: IOException) {
                    JOptionPane.showMessageDialog(frame, "Couldn't save ${file.name}:\n${e.message ?: e}", "Save Tape", JOptionPane.ERROR_MESSAGE)
                }
            }
        }
        screen.requestFocusInWindow()
    }

    private fun chooseDisk() {
        val dialog = FileDialog(frame, "Insert Disk", FileDialog.LOAD)
        dialog.directory = defaultDiskDirectory().path
        dialog.isVisible = true
        val name = dialog.file
        if (name != null) insertDisk(File(dialog.directory, name))
        screen.requestFocusInWindow()
    }

    /** Puts [file] in the drive, building it first if it is a source; null, after saying why, if it can't. */
    private fun insertDisk(file: File): Floppy? {
        return try {
            Floppy.open(file).also { floppy ->
                // A disk inside the app keeps its changes in memory until Save Disk As,
                // and so does one built from a source, which mustn't be written over.
                emulator.insertDisk(floppy.disk, file.takeUnless { floppy.built || isBundled(it) })
                diskName = file.name
                writeProtectItem.isSelected = floppy.disk.writeProtected
                updateTitle()
            }
        } catch (e: IOException) {
            JOptionPane.showMessageDialog(frame, "Couldn't load ${file.name}:\n${e.message ?: e}", "Insert Disk", JOptionPane.ERROR_MESSAGE)
            null
        }
    }

    /** Writes the disk to a D64 file, which then keeps receiving its changes. */
    private fun saveDisk() {
        val dialog = FileDialog(frame, "Save Disk As", FileDialog.SAVE)
        dialog.directory = saveDirectory(defaultDiskDirectory()).path
        dialog.file = diskName?.takeIf { it.endsWith(".d64") } ?: "disk.d64"
        dialog.isVisible = true
        val name = dialog.file
        if (name == null) {
            screen.requestFocusInWindow()
            return
        }
        val chosen = File(dialog.directory, if (name.endsWith(".d64")) name else "$name.d64")
        if (isBundled(chosen)) {
            JOptionPane.showMessageDialog(frame, "Disks can't be saved inside the app. Choose another folder.", "Save Disk", JOptionPane.ERROR_MESSAGE)
            screen.requestFocusInWindow()
            return
        }
        emulator.saveDiskAs(chosen) { error ->
            SwingUtilities.invokeLater {
                if (error != null) {
                    JOptionPane.showMessageDialog(frame, "Couldn't save ${chosen.name}:\n${error.message ?: error}", "Save Disk", JOptionPane.ERROR_MESSAGE)
                } else {
                    diskName = chosen.name
                    updateTitle()
                }
            }
        }
        screen.requestFocusInWindow()
    }

    private fun chooseProgram() {
        val dialog = FileDialog(frame, "Load Program", FileDialog.LOAD)
        dialog.directory = defaultProgramDirectory().path
        dialog.isVisible = true
        val name = dialog.file
        if (name != null) {
            resume()
            loadProgram(File(dialog.directory, name))
        }
        screen.requestFocusInWindow()
    }

    /** Puts a PRG file in memory; BASIC programs are RUN, machine code needs its SYS address. */
    private fun loadProgram(file: File, delayFrames: Int = 0) {
        val program = try {
            ProgramFile.load(file)
        } catch (e: IOException) {
            JOptionPane.showMessageDialog(frame, "Couldn't load ${file.name}:\n${e.message ?: e}", "Load Program", JOptionPane.ERROR_MESSAGE)
            return
        }
        emulator.loadProgram(program, run = true, delayFrames = delayFrames)
        if (!program.isBasic) {
            JOptionPane.showMessageDialog(
                frame,
                "${file.name} is machine code at $%04X-$%04X.\nStart it with SYS ${program.loadAddress} if that is its entry point."
                    .format(program.loadAddress, program.endAddress - 1),
                "Load Program",
                JOptionPane.INFORMATION_MESSAGE,
            )
        }
    }

    private fun pasteClipboard() {
        val text = try {
            Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as String
        } catch (e: Exception) {
            return
        }
        resume()
        val skipped = emulator.type(text)
        if (skipped.isNotEmpty()) {
            JOptionPane.showMessageDialog(
                frame,
                "The C64 keyboard can't type these characters, so they were skipped:\n" +
                    skipped.joinToString(" ") { if (it.isWhitespace()) "U+%04X".format(it.code) else it.toString() },
                "Paste as Typing",
                JOptionPane.WARNING_MESSAGE,
            )
        }
    }

    private fun showKeyboardHelp() {
        JOptionPane.showMessageDialog(
            frame,
            """
            Keys > Keyboard Layout chooses how keys map. [NATURAL] in the title bar shows it.
            Natural types the character your own keyboard produces, and the key you
            pressed last replaces any key still held down.
            Physical, the default, is for games and keeps the C64's symbols:
              Shift+2 = "   Shift+7 = '   Shift+8 = (   Shift+; = [
              - is +   = is -   [ is @   ] is *   \ is ↑   ; is :   ' is ;   ` is ←

            C64 key          Host key
            RUN/STOP         Esc   (Keys menu: RUN/STOP + RESTORE)
            RESTORE          Page Up or F12
            CLR/HOME         Home   (Shift+Home clears the screen)
            INST/DEL         Backspace or Delete   (Shift: insert)
            CTRL             Ctrl or Tab
            C=               Option/Alt   (C= + SHIFT switches to lower case)
            SHIFT LOCK       Caps Lock
            £ and =          Insert and Page Down
            f1-f8            F1-F8   (on a Mac, hold fn if they work the screen or sound)
            Cursor keys      Arrows, with Joystick > None; Left and Up press SHIFT for you

            No joystick needed: the arrow keys act as one in port 2, where most games read it,
            and Space and Enter are its fire button as well as the C64's Space and RETURN. To use the arrows as
            the C64's cursor keys (to edit BASIC), choose Joystick > None.

            Paste as Typing types text from the clipboard, letters in either case as capitals.

            Programs: Machine > Load Program puts a PRG file in memory, and RUNs it if it is BASIC.
            To build and run your own BASIC or assembler source, start with --run FILE.

            Tapes: insert one from the Tape menu, type LOAD and RETURN, then Tape > Play.
            To save, use Tape > New Blank Tape, SAVE "NAME", Tape > Record, then Tape > Save Tape As.
            Tape > Fast Loading skips the wait; [MOTOR] shows the motor is running.

            Disks: insert a D64 from the Disk menu, then LOAD "$",8 and LIST for the directory,
            and LOAD "NAME",8 (or LOAD "*",8 for the first file) and RUN.
            Changes are saved back to the image file; [DISK] shows the drive is running.
            Insert Disk also takes a BASIC (.bas) or assembler (.asm) source, built onto a new disk.

            Quitting saves the machine, and C64slop carries on from there next time.
            Machine > Save State As keeps a state of your own.
            """.trimIndent(),
            "Keyboard",
            JOptionPane.PLAIN_MESSAGE,
        )
    }

    private companion object {
        const val BLANK_TAPE = "blank tape"
        const val BLANK_DISK = "blank disk"

        /** The window's notes in a save state. */
        const val TAPE_NOTE = "tape.name"
        const val TAPE_KEYS_NOTE = "tape.keys"
        const val DISK_NOTE = "disk.name"
    }
}
