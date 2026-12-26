# C64slop

An emulator of the Commodore 64, European PAL or American NTSC, in Kotlin
Multiplatform. It is built the
same way as its siblings [Beebslop](https://github.com/RikEnde/Beebslop), a BBC
Micro emulator, and [Elkslop](https://github.com/RikEnde/elkslop), an Acorn
Electron emulator: a platform-free emulation core, a Swing desktop front end,
headless tests that run the real ROMs, and a devkit to write programs for it
on the host. It has seven modules:

- `cpu`: a standalone 6502, all 256 opcodes, with a disassembler and the core of
  a debugger.
- `c64`: the C64's chips, memory map and clock, PAL and NTSC, the 1541 disk
  drive, and a headless `C64Machine` that boots the real ROMs.
- `debugger`: a Swing debugger window for any machine built on `cpu`.
- `dap`: a Debug Adapter Protocol server, so editors can debug programs on any
  machine the `debugger` can.
- `devkit`: cross-development: a BASIC V2 tokeniser, a 6502 assembler in the
  syntax of C64 listings, and a writer for D64 disks.
- `host`: runs a C64 in real time without a window: the emulation thread, sound,
  typing, tape, disk and state files, the options and headless runs.
- `desktop`: the window (Swing) around `host`, with menus, the keyboard and the
  debugger.

## Run it

```sh
./run.sh                           # open the emulator window
./run.sh --scale 3                 # a 1152 x 816 window
./run.sh --screenshot boot.png     # no window: boot, save a PNG, exit
./run.sh --prg game.prg                              # load and run a program
./run.sh --disk disks/trex64.d64 --type 'LOAD"*",8\n' # load from disk
./run.sh --tape tapes/trex64.tap --type 'LOAD\n'     # load from tape
./run.sh --run programs/hello.bas                    # build, load and run a source
./run.sh --help
```

`run.sh` builds the desktop jar with Gradle if needed, then runs it. It needs a
JDK 17 or newer: `$JAVA_HOME`, else `.tools/jdk`, else `java` on the `PATH`. The
ROMs are built into the jar, so `desktop/build/libs/c64slop.jar` runs from any
directory without `--roms`; `--roms DIR` reads them from a directory instead.
To run without Gradle or Java installed, see [Standalone app](#standalone-app).

| Option | Meaning |
|---|---|
| `--roms DIR` | Directory with `kernal.rom`, `basic.rom`, `chargen.rom` and `dos1541.rom` (default: built in) |
| `--scale 1\|2\|3` | Window size; 1 is 384 x 272, or 384 x 222 for NTSC (default: 2) |
| `--ntsc` | Start as an American NTSC C64 instead of a European PAL one |
| `--screenshot FILE` | Run without a window, save a PNG of the picture, then exit |
| `--disassemble A-B` | Run without a window, then print the machine code from hex address A to B, as in `--disassemble E5CD-E5FF` |
| `--origin ADDR` | With `--disassemble`: number the listing from hex ADDR, for code that is copied there before it runs |
| `--frames N` | Frames to run before the screenshot or listing, 50 a second (60 for NTSC) (default: 200); a load from disk needs about 4000 |
| `--break ADDR` | Stop at hex ADDR and open the debugger; repeat for more. Without a window (with `--disassemble`), the run ends there instead and the registers are printed before the listing |
| `--debug-port N` | Let an editor debug `.asm` sources over the Debug Adapter Protocol on port N of this computer; 0 picks a free one. See [Debugging in IntelliJ and other editors](#debugging-in-intellij-and-other-editors) |
| `--tape FILE` | Put a TAP cassette image in the datasette |
| `--disk FILE` | Put a D64 disk image in the 1541, drive 8; a BASIC (`.bas`) or assembler (`.asm`) source is built onto a disk first |
| `--run FILE` | Put FILE in the drive as `--disk` does, then load and run its program: a source's, or a D64's first. Both also take machine code with its load address in hex, as in `hello.bin@C000` |
| `--no-drive` | Leave out the 1541, even if `dos1541.rom` is there |
| `--prg FILE` | Load a PRG program after boot, and `RUN` it if it is BASIC |
| `--state FILE` | Carry on from a save state made with **Machine > Save State As...** |
| `--type TEXT` | Type TEXT after boot; `\n` starts a new line |
| `--joystick 0\|1\|2` | The port the arrow keys, Space and Enter work as a joystick; 0 for none, so the arrows are the cursor keys (default: 2) |
| `--no-sound` | Run without sound |
| `--log-keys` | Print each host key event and the C64 key it maps to |

The window shows the picture and runs in real time. **Machine** has Pause
(Cmd+P, or Ctrl+Shift+P off macOS), Reset, Power Cycle, the
[save states](#save-states), PAL or NTSC (choosing the other power-cycles into
it), Load Program and a Sound switch; **Edit** has Paste as Typing; **Keys** has
RUN/STOP + RESTORE, keys a host keyboard lacks, f1-f8 and the keyboard layout;
**Tape** inserts, plays, records, rewinds, ejects and saves cassettes, and turns
on Fast Loading;
**Disk** inserts (a D64, or a BASIC or assembler source built onto a disk),
ejects, write-protects and saves the 1541's disk; **Joystick** chooses the port
the arrow keys work; **Debug** opens the debugger; **View** sets the size;
**Help > Keyboard** lists the keys.

### Debugger

**Debug > Debugger...** (Cmd+B on macOS, Ctrl+Shift+B elsewhere; Cmd+D is
Insert Disk) opens a window on the running machine. It shows the code around
the PC, the registers and flags, the stack, the breakpoints and a memory dump.
While the machine runs they update ten times a second. When it stops, the code
view jumps to the next instruction to run, marked `▶`. The window is Elkslop's
and Beebslop's, and works the same way.

| Key | Button | |
|---|---|---|
| F5 | Continue | Run until a breakpoint |
| F6 | Pause | Stop at the end of the frame (also Machine > Pause, Cmd+P) |
| F7 | Step Into | Run one instruction, or take one interrupt |
| F8 | Step Over | Run one instruction; a JSR runs until it returns, and interrupts run to their RTI |
| Shift+F8 | Step Out | Run until the current subroutine or interrupt handler returns |
| F9 | | Toggle the breakpoint on the selected line |

These keys work in the debugger window; in the main window F1-F8 are still the
C64's function keys. On macOS, hold Fn for them if they control the Mac.

Click a line's left edge, or double-click it, to toggle its breakpoint
(shown `●`). Right-click a line to run to it, or to show the code or memory its
operand names. **Go to** takes a hex address (`$`, `&` and `0x` are all fine) or
a name such as `CHROUT` or `CIA1_ICR`, and stops the view following the PC until
you click **Follow PC** again or the machine stops. Scroll the memory dump with
the mouse wheel. Breakpoints stop the machine before their instruction runs, and
stay set when the window closes. **Debug > Break into Debugger** pauses the
machine and opens the window.

The listing names the KERNAL's jump table, the 6510's port, the KERNAL's RAM
vectors and the CIA registers, and the base of the VIC-II, SID and colour RAM
(`C64Labels.kt`), so `JSR $FFD2` shows as `JSR CHROUT`. The memory view reads
I/O without side effects, so looking at a CIA doesn't clear its interrupt flags.

The code and memory views show memory as the CPU sees it now, through the
banking set by the 6510's port at `$01`: BASIC, the KERNAL, I/O or the character
ROM where they are switched in, and RAM where they are not. That is what the
next instruction will read; RAM under a ROM shows only when the program has
switched the ROM out.

Step Over waits for a JSR to return to the next instruction. A routine that
reads data placed after its JSR returns past that data instead, so Step Over
runs on to the next breakpoint; use Step Into, then Step Out, for those.

Stepping can stop in the middle of a frame; the screen then shows the whole of
screen memory as it is at that moment, drawn with the VIC-II's registers as they
are, so what the program has just printed shows. Raster splits partway down the
screen don't show until it runs on. Lines above the PC are found by
decoding forwards from a little way back, so after data they may be wrong; the
lines from the PC on are always right.

With `--break`, a headless run stops as soon as the CPU is about to execute
that address; `--frames` is then the most it runs. For example, to stop at the
first character the KERNAL prints, `$93` to clear the screen:

```sh
./run.sh --break FFD2 --disassemble FFD2-FFD4
Breakpoint at FFD2: PC=FFD2 A=93 X=38 Y=00 SP=F5 P=A1 Nv-bdizC
FFD2  6C 26 03  JMP ($0326)
```

### Debugging in IntelliJ and other editors

With `--debug-port`, an editor that speaks the
[Debug Adapter Protocol](https://microsoft.github.io/debug-adapter-protocol/)
can debug an `.asm` source on the C64: breakpoints in the source, stepping by
line, and the registers, labels and constants when it stops. It works as in
Elkslop and Beebslop.

To set up IntelliJ, once:

1. Install the LSP4IJ plugin (0.31 or later).
2. In Settings | Build, Execution, Deployment | Debugger | Debug Adapter
   Protocol, add a debug adapter named `C64slop`. On its Server tab:
   - Command: `./run.sh --debug-port 0` (0 picks any free port)
   - Log pattern before proceeding:
     `DAP server listening at: ${address}:${port}`
3. On its Mappings tab, add the file name pattern `*.asm`, with language id
   `6502`. Without it, IntelliJ doesn't allow breakpoints in the source.
4. Add a run configuration of the type Debug Adapter Protocol that uses the
   `C64slop` adapter. On its Configuration tab:
   - Working directory: the root of this project
   - File: the source to debug, such as `programs/greeting.asm`
   - Debug Mode: Launch
   - DAP parameters: `{"type": "c64slop", "request": "launch", "program": "${file}"}`

Then click in the gutter of the source to set a breakpoint, and debug that
configuration. It starts C64slop, builds the source, and runs it as `--run`
does, with its disk in the drive. To save the 1541's ten seconds or so, the
program goes straight into memory, where `LOAD"NAME",8,1` would put it, and
`SYS` starts it. IntelliJ's Console shows C64slop's own messages; what the
program prints is on the C64's screen. IntelliJ keeps run configurations in
`.run/`, which git ignores.

Other editors can start `./run.sh --debug-port 4711`, wait for the
`DAP server listening` line, connect to that port and send a `launch`
request with the source as `program`, and `"stopOnEntry": true` to stop at its
first instruction. The server listens on this computer only, for one editor at
a time.

There is no VS Code support yet. VS Code speaks the protocol, but it only
debugs with debugger types that an installed extension provides, and has no
built-in way to set up another server by hand, as LSP4IJ has. C64slop would
need a small extension that names the debugger, starts or connects to it, and
allows breakpoints in `.asm` files. It would be kept outside this repository,
which has no editor-specific files.

A step runs the whole source line. Calls to code without source, such as the
KERNAL, are stepped over, and interrupts run unseen. The 6502 keeps no record of
calls, so the call stack is a guess from the return addresses on the stack.
Evaluate takes a register, a label, a constant or an address such as `$C010`.
Breakpoints are addresses, so they also stop other code that runs there. BASIC
programs can't be debugged this way, and registers and memory can't be changed.
The debugger window can be open at the same time, and shows the same stops.

### Keyboard

There are two layouts, chosen in **Keys > Keyboard Layout**:

- **Physical** (the default, for games) maps keys by position, so the symbols
  are the C64's own: Shift+2 is `"`, the `-` and `=` keys are `+` and `-`.
- **Natural** (for typing) types the character your own keyboard produces.
  The key pressed last replaces any key still held, so it is less suited to
  games.

| C64 key | Host key |
|---|---|
| RUN/STOP | Esc (Keys menu: RUN/STOP + RESTORE) |
| RESTORE | Page Up or F12 |
| CLR/HOME | Home |
| INST/DEL | Backspace or Delete |
| CTRL | Ctrl or Tab |
| C= | Option/Alt |
| SHIFT LOCK | Caps Lock |
| `£` and `=` | Insert and Page Down |
| `@ * ↑` | `[`, `]` and `\` in the Physical layout |
| `: ;` | `;` and `'` in the Physical layout |
| `←` | `` ` `` |
| f1-f8 | F1-F8 (on a Mac, hold fn if they control the screen or sound) |
| Cursor keys | Arrows, with **Joystick > None**; Left and Up press SHIFT for you |

As on the real machine, a letter typed without SHIFT is a capital, and with
SHIFT a graphics character; C= + SHIFT switches to the lower-case character set.
Paste as Typing types letters in either case as capitals, so listings paste
whatever their case, and skips characters the C64 can't type, such as `{`.

No joystick is needed: the arrow keys act as one in port 2, where most games
read it. Space and Enter are its fire button as well as the C64's own Space and
RETURN, so screens that say "press SPACE" work too, and so does typing. The title bar shows `[JOYSTICK 2]`. To use the
arrows as the C64's cursor keys, for editing BASIC, choose **Joystick > None**
(or pass `--joystick 0`); **Port 1** is for the few games that read that port.

### Programs

**Machine > Load Program...** (or `--prg`) puts a PRG file in memory, as
`LOAD "NAME",8,1` would, and types `RUN` if it is a BASIC program (one that
loads at `$0801`, which includes most games with a BASIC `SYS` line). For
machine code loaded elsewhere it tells you the address to `SYS`.

### Writing programs

Write BASIC V2 in a `.bas` file or 6502 assembler in a `.asm` file, and run it
on the emulated C64 in one step:

```sh
./run.sh --run programs/hello.bas
./run.sh --run programs/greeting.asm
./run.sh --run programs/mandelbrot.asm     # all 16 colours; about 8 minutes
```

`--run` builds the source onto a disk, puts it in the 1541 and types the
commands that load and run it: `LOAD"HELLO",8` then `RUN` for BASIC, or
`LOAD"GREETING",8,1` then `SYS49152` for machine code. The second line waits
for `READY.`, since the KERNAL doesn't read the keyboard while it loads. Insert
Disk and `--disk` take sources too. Mistakes are reported with the file and
line, as in `programs/greeting.asm:14: No such label or constant: mesage`.

Machine code from another assembler or compiler runs the same way. A `.bin` file
holds only the code, so give the address it was built for, in hex. The code
starts at its first byte:

```sh
./run.sh --run hello.bin@C000
```

At `@0801` the file must start with a BASIC line that `SYS`es the code, as
compilers for the C64 make, and `RUN` starts it. A file that already begins with
its load address is a PRG: use `--prg` for those.

To make D64 disks to keep, or to load on another emulator or a real 1541,
build them with the `devkit` command:

```sh
./gradlew :devkit:buildPrograms        # programs/NAME.bas or .asm -> programs/build/NAME.d64
```

[`programs/README.md`](programs/README.md) describes the BASIC and assembler
sources, and the devkit's own command line, which puts several programs on one
disk, such as a BASIC loader and the code it loads.

### Disks

With `dos1541.rom` (built in, or in the `--roms` directory), a Commodore 1541
is device 8 on the serial bus. It is emulated as the real drive is built: its
own 6502 runs the 1541's DOS ROM, with two 6522 VIAs and a disk surface of GCR
bytes, so the KERNAL's serial routines talk to it as to real hardware, and
loaders that run their own code in the drive can work too.

**Disk > Insert Disk...** puts a D64 image (35 or 40 tracks) in the drive.
`LOAD "$",8` then `LIST` shows the directory, `LOAD "NAME",8` (or `LOAD "*",8`
for the first file) loads a program, and `SAVE "NAME",8` saves one. DOS
commands work as usual: `OPEN 15,8,15,"N:NAME,ID"` formats the disk,
`"S:NAME"` scratches a file. Loading runs at the real speed, about 400 bytes a
second; programs with their own fast loaders are quicker.

Changes go back to the image file when the drive's motor stops, a moment after
the last access, and when the disk is ejected or the window closes. A file you
can't write to is inserted write-protected, and **Write Protect** makes the DOS
refuse to write with `WRITE PROTECT ON`. **New Blank Disk** makes a formatted,
empty disk in memory; **Save Disk As...** writes it to a file, which then gets
its changes. The title bar shows the disk's name and `[DISK]` while the drive
runs.

The drive reads and writes whole bytes, as the DOS does. Copy protections that
rely on bit-level timing, odd track lengths or half-tracks don't work, and the
D64's error bytes are ignored.

[`disks/`](disks/README.md) holds T-Rex 64's released D64.

### Tapes

Cassettes are TAP images, version 0 or 1. **Tape > Insert Tape...** puts one in
the datasette; type `LOAD` and RETURN, and at `PRESS PLAY ON TAPE` choose
**Tape > Play**. Tapes play at their real speed, a few minutes for most
programs; **Tape > Fast Loading** runs flat out while the motor is on. The title
bar shows the tape's name, `[PLAY]` or `[RECORD]`, `[FAST]` and `[MOTOR]`.

To save, choose **Tape > New Blank Tape** (or keep a tape in to record over it
from where it's wound), type `SAVE "NAME"`, and at `PRESS RECORD & PLAY ON TAPE`
choose **Tape > Record**. **Tape > Save Tape As...** then writes the whole tape
to a `.tap` file. **Rewind** lets the keys up, as on the real datasette;
rewind before loading what you just saved.

[`tapes/`](tapes/README.md) holds [T-Rex 64](https://github.com/maciejmalecki/trex64),
an MIT-licensed game by Maciej Małecki, Zuza Małecka and Ola Małecka, recorded
by C64slop's own KERNAL `SAVE`. [tapes/README.md](tapes/README.md) says how to
load and play it:

```sh
./run.sh --tape tapes/trex64.tap --type 'LOAD\n' --joystick 2   # then Tape > Play
```

### Save states

C64slop saves the machine when you quit and carries on from there the next time
it starts: PAL or NTSC, the program in memory, the screen, the tape in the
datasette, its keys and how far it has wound, and the 1541 with its disk. The
state is kept in the usual place for an app's own files:

| System | File |
|---|---|
| macOS | `~/Library/Application Support/C64slop/resume.c64state` |
| Windows | `%APPDATA%\C64slop\resume.c64state` |
| Linux and others | `$XDG_STATE_HOME/c64slop/resume.c64state`, by default under `~/.local/state` |

A disk inserted from a file stays in that file and is read from it again, so
changes made to it in the meantime aren't lost; the drive then sees a disk
change. **Machine > Delete Resume State...** deletes that state; nothing is
saved when you quit that time, so the next start is fresh. Starting with a tape,
disk, `--run`, `--prg`, `--type` or `--debug-port` also starts fresh, as does
`--ntsc` when the saved machine is PAL, or `--no-drive` when it has a 1541; the
state is then replaced on quitting.

**Machine > Save State As...** saves the machine to a file you name
(`.c64state`), and **Load State...** or `--state FILE` carries on from it. Named
states keep their own copy of the disk, so they still work however the disk's
file changes; a disk loaded from one has no file until **Save Disk As...**.

Save states hold everything except the ROMs. Keys held down aren't saved, and
SHIFT LOCK follows the host's Caps Lock. A state saved while the 1541 is writing
is taken just after it finishes, so no sector is half written. A state of a
machine without a 1541 carries on without one, and **Power Cycle** fits it
again. States are tied to the format's version (`C64Snapshot.VERSION`); one from
another version isn't loaded, and the machine starts fresh.

### Standalone app

```sh
./gradlew :desktop:packageApp    # desktop/build/jpackage/app-image/C64slop.app
./gradlew :desktop:packageDmg    # desktop/build/jpackage/dmg/C64slop-1.0.0.dmg
```

These build an app that needs neither Gradle nor Java: jpackage bundles a
trimmed Java runtime. It contains the ROMs, the tapes in `tapes/` and the disks
in `disks/`, and **Insert Tape** and **Insert Disk** open on those. Disks from
inside the app are never written back to: their changes stay in memory until
**Save Disk As...**, which opens in `~/Documents`. Writing inside the app would
break its signature, and fails anyway in `/Applications`. The icon, drawn by
`AppIcon.kt`, is Commodore's C= logo from the C64's badge.

jpackage only builds for the OS it runs on, so `packageDmg` works on macOS only;
on Windows and Linux, `packageApp` makes an app folder with the same contents.
It needs a JDK 17 or newer. The app is unsigned (jpackage signs it ad hoc), so
on first launch macOS refuses to open it by double-click: right-click it, choose
**Open**, then **Open** again.

## Platform independence

The emulation core lives in `commonMain` source sets and depends only on the
common Kotlin standard library. It declares JVM and Kotlin/Native macOS, Linux and
Windows targets. Loading ROM files lives in `jvmTest`. Only the JVM tests have
been run so far. The `desktop` front end and the `debugger` window are JVM-only,
because they use Swing, and so is the `dap` server, which uses sockets and
threads. `host` and `devkit` keep what they can in common Kotlin (the Natural
keyboard layout and the sound fade; the tokeniser, assembler and disk writer),
but declare only a JVM target, for files, threads and `javax.sound`.

## Build and test

Use a JDK 17 or newer. The Gradle wrapper pins Gradle 9.7.0 and verifies its
archive checksum; Kotlin is pinned to 2.4.21.

```sh
./gradlew :cpu:jvmTest :c64:jvmTest :debugger:jvmTest :devkit:jvmTest :dap:jvmTest :host:jvmTest :desktop:jvmTest
```

Tests use checked-in fixtures, ROMs, tapes and disks; they download nothing, and
fail if one they use is missing.

## CPU module

`cpu/src/commonMain/kotlin/c64slop/cpu` is Beebslop's 6502 core: all 256 NMOS
opcodes, documented and undocumented, with their bus cycles, checked against
60,700 [SingleStepTests](https://github.com/SingleStepTests/65x02) vectors and
[Klaus Dormann's functional test](https://github.com/Klaus2m5/6502_65C02_functional_tests).
See Beebslop's README for the details. The 6510's I/O port and its RDY line are
not in the CPU: they live on the C64's bus ([`ProcessorPort.kt`],
[`C64MemoryBus.kt`]). C64slop adds the SO input (`setOverflow()`), which sets
the V flag: the 1541 wires its byte-ready signal there.

Besides the CPU itself (`Cpu6502.kt`), the module has:

- `StepKind.kt`: what `Cpu6502.lastStep` says the last step did: ran an
  instruction, took an IRQ or NMI, or idled halted.
- `Disassembler.kt`: a listing of any range of memory, read through a
  side-effect-free `peek`, with undocumented opcodes marked and optional names
  for addresses; `before` finds the instructions that lead up to an address.
- `Opcodes.kt`: the documented opcodes by mnemonic and addressing mode, for an
  assembler, from the same table the CPU and the disassembler use.
- `Debugger.kt`: breakpoints, step into, over and out, and run to an address.
  It never runs the CPU: the machine's loop asks `shouldStop(cpu)` before each
  step and calls `stepped(cpu)` after, so timing and interrupt lines stay the
  machine's business, and any 6502 machine can use it. `active` is false with no
  breakpoints and no step under way, so the loop can skip both calls.
- `CpuState.kt`: the registers, with `flags` (`nv-BdIzC`) and a one-line
  `summary` for logs and the debugger.
- `StateData.kt`: `StateWriter` and `StateReader`, which write and read the
  values of a save state in order. `Cpu6502.saveState` and `restoreState` use
  them to keep the CPU exactly, with its interrupt lines and cycle count.

## C64 machine module

The production code is in `c64/src/commonMain/kotlin/c64slop/c64`.

| File | Contents |
|---|---|
| `C64Machine.kt` | One C64: the chips and their wiring, and `screenLines()` for tests |
| `C64Clock.kt` | Machine time in φ2 cycles |
| `VideoStandard.kt` | PAL or NTSC: φ2 (985,248 or 1,022,727 Hz), cycles a line, lines a frame, the mains frequency |
| `C64MemoryBus.kt` | The PLA's banking, I/O decoding, and RDY while the VIC-II has the bus |
| `ProcessorPort.kt` | The 6510's port at `$00`/`$01`: ROM banking and the datasette |
| `IoDevice.kt` | The I/O chips' interface, and their places at `$D000-$DFFF` |
| `Cia6526.kt` | The 6526 CIA, used twice: ports, timers A and B, time of day, interrupts |
| `VicII.kt` | The VIC-II, PAL 6569 or NTSC 6567R8, run cycle by cycle: text, bitmaps, sprites, borders, raster IRQ |
| `Sid6581.kt` | The 6581 SID: three voices, ADSR envelopes, the filter, and resampling for the host |
| `KeyboardMatrix.kt` | The 8 x 8 keyboard matrix, SHIFT LOCK, RESTORE and the joysticks |
| `KeyboardText.kt` | Which key and SHIFT type each character |
| `Typist.kt` | Presses keys frame by frame, for pasted text, menu chords, and commands that wait for `READY.` |
| `Tape.kt` | A cassette as TAP pulses, and the 1530 datasette |
| `Program.kt` | PRG files, and loading one into memory |
| `SerialBus.kt` | The IEC serial bus: ATN, CLK and DATA, wired-AND between the C64 and its devices |
| `Drive1541.kt` | The 1541 disk drive: its 6502, RAM, DOS ROM, two VIAs, head and serial port |
| `Via6522.kt` | The 6522 VIA, copied from Beebslop, used twice in the 1541 |
| `Disk.kt` | A disk as rings of GCR bytes, made from and saved to D64 images |
| `C64Labels.kt` | Names for the KERNAL's jump table and RAM vectors, the 6510's port and the I/O chips, for the debugger |
| `C64Snapshot.kt` | A save state: the machine's state with its tape, disk and the host's notes |
| `StateArrays.kt` | Reads and writes the arrays the chips keep in a save state |

`C64Machine.saveState` and `restoreState` save and restore the hardware: the
CPU, all the RAM, every chip's registers and counters, and the 1541's own
computer. A state only goes back into a machine of the same standard, with a
1541 if the saved one had it. `C64Snapshot` adds the tape, the disk and the
host's notes, such as file names, in one byte array, so every host gets the same
save states.

### Memory map

With no cartridge, as the KERNAL leaves it (`$01` = `$37`):

| Address | Contents |
|---|---|
| `$0000-$0001` | The 6510's I/O port |
| `$0002-$9FFF` | RAM |
| `$A000-$BFFF` | BASIC V2 ROM (RAM beneath) |
| `$C000-$CFFF` | RAM |
| `$D000-$DFFF` | I/O, or the character ROM (RAM beneath) |
| `$E000-$FFFF` | KERNAL ROM (RAM beneath) |

| I/O | Device | Emulated |
|---|---|---|
| `$D000-$D3FF` | VIC-II | Yes, without the light pen |
| `$D400-$D7FF` | SID | Yes; the paddles read `$FF` |
| `$D800-$DBFF` | Color RAM, 4 bits wide | Yes |
| `$DC00-$DCFF` | CIA 1: keyboard, joysticks, IRQ | Yes |
| `$DD00-$DDFF` | CIA 2: serial bus, VIC-II bank, NMI | Yes; a 1541 on the serial bus, nothing on the user port |
| `$DE00-$DFFF` | I/O 1 and 2, for cartridges | Read what the VIC-II last fetched |

### Verification

`c64/src/jvmTest` runs the real ROMs:

- the KERNAL boots to `READY.` with `38911 BASIC BYTES FREE`, frames arrive at
  50 Hz, and its timer interrupt runs the jiffy clock;
- an NTSC machine boots too, and the KERNAL sees NTSC at `$02A6`; its frames
  arrive at 60 Hz, the jiffy clock and time of day still keep time, and
  sprites show where their coordinates say;
- BASIC programs are typed through the keyboard matrix and run, and a program
  loaded into memory runs;
- `LOAD "$",8` with no drive gives `DEVICE NOT PRESENT`;
- with the 1541, its DOS reports `73,CBM DOS V2.6 1541`, and a program is saved
  to a blank disk, listed in the directory and loaded back; a D64 survives the
  trip through GCR unchanged;
- the boot screen's colours, the border and background registers and Color RAM,
  sprites where their coordinates say and their collisions, hi-res bitmap
  mode, and bad lines taking 40 cycles from the CPU;
- the KERNAL saves a program to tape, which goes through a TAP image and loads
  back;
- a machine carried on from a save state stays in step with the original, chip
  by chip and byte by byte of RAM: PAL and NTSC, with sprites, sound and timers
  running, partway through a `SAVE` to disk, recording and playing a tape, and
  just switched on. States for another kind of machine, and damaged or foreign
  files, are refused;
- every name in the jump table (`C64Labels.kt`) is a `JMP` in the KERNAL.

The [host module](#host-module) tests the same ROMs running in real time.

## Debugger module

`debugger/src/jvmMain/kotlin/c64slop/debugger` is Elkslop's Swing debugger for
any 6502 machine, as Beebslop has it, unchanged apart from its package. It
depends on `cpu` and nothing else. Several watchers can follow one machine, such
as the window and an editor through the `dap` module, and each snapshot says
what kind of stop it was (`DebugStop`).

- `DebugSession.kt`: the machine's half, used only on the emulation thread. It
  owns the `cpu` module's `Debugger`, says in words why the machine stopped, and
  copies the registers and all 64 KiB into a `DebugSnapshot` whenever the machine
  stops or a breakpoint changes, and ten times a second while it runs with a
  window watching. The machine loop calls `shouldStop`/`stepped` around each
  step, and `pausedChanged`/`tick` once per frame.
- `DebugTarget.kt`: what the window asks of the machine. `DebugSession.target`
  makes one from the machine's command queue, so requests from the window's
  thread run on the machine's thread.
- `DebugSnapshot.kt`: the machine as the window shows it.
- `DebuggerWindow.kt`: the window. It draws only from snapshots and sends
  requests through its `DebugTarget`, as an editor's server (`dap`) can at the
  same time. The machine passes in a title, names for
  addresses (`C64Labels`), and a hook for the frame (C64slop sets its icon there).

The `Emulator` in `host` runs frames through `Emulator.runFrame`, which asks the
session before each step. When it stops partway through a frame, the next run
finishes that frame instead of starting a new one, so held keys, typing and
RESTORE aren't repeated. The module's tests drive a session with a bare
`Cpu6502` on RAM and a fake command queue.

## DAP module

`dap/src/jvmMain/kotlin/c64slop/dap` is a Debug Adapter Protocol server for any
machine with a `DebugTarget`. It depends on `debugger` and nothing else. It is
Elkslop's and Beebslop's, with only its package, its name in messages and its
hex (`$C000` instead of `&2000`) changed.

- `DapServer.kt`: listens on 127.0.0.1, for one editor at a time. It refuses
  anything but the protocol's own headers, so a web page can't send it requests.
- `DapSession.kt`: answers the editor's requests and turns snapshots into its
  events, on a thread of its own.
- `DapHost.kt`: what the emulator provides: building and running a source, and
  its line table. C64slop's is `EditorHost.kt` in `host`.
- `Json.kt`: a small JSON reader and writer.

`host` tests play an editor's part over a socket, debugging `greeting.asm` on
the real ROMs.

## Devkit module

`devkit/src/commonMain/kotlin/c64slop/devkit` builds programs for the C64 on
the host. It is Elkslop's devkit, with the C64's BASIC, assembler syntax and
disk format in place of the Electron's. It depends on `cpu`, for the opcode
table, and nothing else.

- `BasicTokeniser.kt`, `BasicKeywords.kt`: turn BASIC source into the
  tokenised program BASIC V2 keeps from `$0801`, with each line's link to the
  next. The tokeniser follows BASIC's own (CRUNCH, at `$A579`) rule for rule:
  it tries every keyword in its table's order at each character outside
  strings, so `SCORE` is `SC OR E`, as on the machine; `?` is `PRINT`; nothing is
  tokenised in strings, after `REM`, or in `DATA` up to the next `:`. Lines
  without numbers are numbered in tens.
- `Petscii.kt`: source text as the C64's characters, as the typist types them:
  letters in either case are the C64's capitals, and `\`, `^` and `_` stand for
  `£`, `↑` and `←`.
- `Assembler.kt`, `Expression.kt`: Elkslop's two-pass 6502 assembler, in the
  syntax of C64 listings: labels at the start of a line, `$` hex, `%` binary,
  `* =` for where code goes, `#<label` and `#>label`, `.byte`, `.word` and
  `.text`, and `;` comments. It looks up opcodes in the `cpu` module's
  `Opcodes`, the same table the CPU and the disassembler use. An `Assembly` also
  has the source line of each instruction, for debuggers.
- `PrgFile.kt`, `D64Writer.kt`: program files as the 1541 stores them, written
  onto a D64 as the DOS lays them out: BAM, directory, and chains of sectors.
- `Devkit.kt` (JVM): builds `.bas` and `.asm` files, takes machine code as
  `.bin@C000`, and is the `devkit` command line behind `:devkit:buildPrograms`.

In `host`, `Floppy.kt` builds a source onto a disk for Insert Disk, `--disk` and
`--run`, and knows what to type to run it.

The tests check the keyword table against the one in the BASIC ROM, every
documented opcode against the disassembler, and the disks against the `c64`
module's GCR encoding. Against the real ROMs in `host`, they type a program
into BASIC and compare what it stores with the tokeniser's output byte for
byte, and load and run BASIC and machine code from the devkit's disks on the
emulated 1541.

## Host module

`host` runs a machine for a front end, and uses no Swing or AWT, so another front
end can be built on it. It contains no emulation logic. What needs no Java is in
`host/src/commonMain/kotlin/c64slop/host`, the rest in
`host/src/jvmMain/kotlin/c64slop/host`, using only the JDK.

- `Emulator.kt`: runs the machine on its own thread, one frame at a time. Other
  threads send it commands through a queue and read finished pictures. With
  sound, the blocking audio device paces it; without, it sleeps to match
  emulated time to wall time. With Fast Loading on, it runs flat out while the
  cassette motor runs. If the CPU executes a JAM opcode, the machine stops on an
  error, or a command sent to it fails, it pauses and tells its `Listener`, the
  front end. It also saves the disk back to its file, and takes and restores
  save states.
- `AudioOutput.kt`, `SoundFade.kt`: 48 kHz sound from the SID's resampled output,
  faded in and out when the machine pauses, so it doesn't click.
- `NaturalKeyboard.kt`, `NaturalStroke.kt`: the Natural layout's modifier
  overrides and event queue, and which C64 key and modifiers type a character
  (from `KeyboardText` in `c64`).
- `DiskFile.kt`, `TapeFile.kt`, `ProgramFile.kt`: D64, TAP and PRG files.
  `Floppy.kt` puts a BASIC or assembler source, or machine code, onto a disk
  with the `devkit`.
- `StateFile.kt`: reads and writes save states (gzipped `C64Snapshot`s), and
  knows where the state to resume from is kept.
- `MediaFiles.kt`: where to look for tapes, disks, programs and save states, and
  which files are inside the packaged app.
- `Options.kt`, `Roms.kt`, `Headless.kt`: the command line, ROM loading, and the
  run without a window behind `--screenshot` and `--disassemble`.
- `EditorHost.kt`: debugs assembler sources from an editor, for `--debug-port`.

`host` tests run the real ROMs. On the real-time emulator thread, a program
loads, runs and stops with RUN/STOP + RESTORE, quick key taps arrive, the machine
power-cycles between PAL and NTSC, and a failing command pauses it. T-Rex 64
loads from its D64 with `LOAD "*",8`, every byte the same as on the disk, and
runs; a `SAVE` reaches the D64 file once the drive's motor stops. The state to
resume from leaves a disk in its file and reads it back from there; the DOS
notices if another disk has taken its place, and a missing file leaves the drive
empty. A named state keeps its own disk. A headless run with `--break` stops in
the KERNAL's IRQ handler, with `lastStep` saying an IRQ took it there. They also
check typing in the Natural layout, TAP, PRG and state files, and the options.

## Desktop front end

`desktop/src/jvmMain/kotlin/c64slop/desktop` is the Swing window around `host`.

- `EmulatorWindow.kt`, `Main.kt`: menus and dialogs, start-up, PNG screenshots,
  and the host's own Swing look and feel. The Debug menu opens the `debugger`
  module's window on `Emulator.debugTarget`, with `C64Labels` naming addresses.
- `ScreenPanel.kt`: draws the picture, cropped to the shape of its standard,
  scaled and letterboxed.
- `KeyMapping.kt`: the host's keys to the C64's, for both keyboard layouts.
- `AppIcon.kt`: the window and Dock icon, drawn in code. `IconExport.kt` writes
  it out for `jpackage`.

`desktop` tests check the key mappings and the screenshots.

## License

C64slop is licensed under the [BSD 3-Clause License](LICENSE). Third-party files
keep their own licenses: see [`NOTICE`](NOTICE), [`REUSE.toml`](REUSE.toml) and
[`LICENSES/`](LICENSES/).

## Acknowledgements

See [`ACKNOWLEDGEMENTS.md`](ACKNOWLEDGEMENTS.md).

## ROMs

`roms/` holds the three ROMs the C64 needs, and the 1541's. The `host` build puts
them in its jar, and so in the desktop jar and app. They are copyright Commodore Business
Machines and are included without a licence; see
[`LICENSES/LicenseRef-Commodore-ROM.txt`](LICENSES/LicenseRef-Commodore-ROM.txt).

| File | Contents | SHA-1 |
|---|---|---|
| `roms/kernal.rom` | KERNAL, 901227-03, 8 KiB | `1d503e56df85a62fee696e7618dc5b4e781df1bb` |
| `roms/basic.rom` | BASIC V2, 901226-01, 8 KiB | `79015323128650c742a3694c9429aa91f355905e` |
| `roms/chargen.rom` | Character generator, 901225-01, 4 KiB | `adc7c31e18c7c7413d54802ef2f4193da14711aa` |
| `roms/dos1541.rom` | 1541 DOS 2.6, 325302-01 and 901229-05, 16 KiB | `ab16f56989b27d89babe5f89c5a8cb3da71a82f0` |

`dos1541.rom` is VICE's `data/DRIVES/dos1541-325302-01+901229-05.bin`, from
its [Subversion mirror](https://github.com/VICE-Team/svn-mirror). Its two
halves match MAME's `325302-01.uab4` (SHA-1
`8e0547430135ba462525c224e76356bd3d430f11`) and `901229-05 ae.uab5` (SHA-1
`f5d60777440829e46dc91285e662ba072acd2d8b`).

[`ProcessorPort.kt`]: c64/src/commonMain/kotlin/c64slop/c64/ProcessorPort.kt
[`C64MemoryBus.kt`]: c64/src/commonMain/kotlin/c64slop/c64/C64MemoryBus.kt
