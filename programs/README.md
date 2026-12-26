# Programs

Sources for the C64, built on the host by the `devkit` module. Each one
becomes a PRG file named after it (in capitals, up to 16 characters), on a D64
disk.

| File | What it is |
|------|------------|
| `hello.bas` | BASIC V2: a loop, `TAB`, and a subroutine |
| `greeting.asm` | 6502 assembler: prints a message through the KERNAL's `CHROUT` |
| `mandelbrot.asm` | 6502 assembler: the Mandelbrot set in all 16 colours, in multicolour bitmap mode, choosing each cell's 3 colours from what it holds; 16-bit fixed point; about 8 minutes at real speed, then a key goes back to BASIC |

Git tracks only these examples and this README. Programs you add here, and
the disks built from them, stay local. To share one, remove its exception
from `.gitignore` or use `git add -f`.

Run one on the emulator, which builds it, loads it from the 1541 and runs it:

```sh
./run.sh --run programs/hello.bas
```

Or build every source here into `programs/build/NAME.d64`:

```sh
./gradlew :devkit:buildPrograms
```

**Machine > Load Program** opens this directory too, but it loads PRG files,
not sources: use **Disk > Insert Disk** for a source.

## BASIC: `.bas`

BASIC V2, as typed on the C64. Letters in either case are the C64's capitals,
as when you paste text into the emulator: `print` is `PRINT`. BASIC's own rules
decide what is a keyword: it finds them anywhere outside strings, so a
variable named `SCORE` is `SC OR E`, as on the machine. `?` is `PRINT`.
Abbreviations with SHIFT, such as `pO`, can't be written: there is no SHIFT in a
text file.

Line numbers are optional. A line without one is numbered 10 more than the line
before, starting at 10, so give a number only to the lines a `GOTO` or `GOSUB`
goes to. Numbers must go up, to at most 63999. Blank lines are skipped. As when
you type a line, the spaces between its number and its text are dropped, so
indentation doesn't survive; nor do spaces at the end of a line.

The text is the C64's character set: letters, digits, spaces and the
punctuation on its keyboard. PETSCII has `£`, `↑` and `←` where ASCII has `\`,
`^` and `_`; either spelling works. `π` is pi. For colours and cursor
movements, use `CHR$`, as in `PRINT CHR$(147)` to clear the screen.

## Assembler: `.asm`

The syntax of C64 assemblers and the listings in books and magazines:

```
chrout = $FFD2              ; a constant
* = $C000                   ; where the code goes
start   LDX #0              ; a label, then an instruction
loop    LDA text,X
        BEQ done
        JSR chrout
        INX
        BNE loop
done    RTS
text    .text "HELLO", 13, 0
```

- A label starts the line, as `loop` or `loop:`. It can't be a mnemonic.
  `name = value` sets a constant, and `* = value` sets where code goes next;
  set it before the first instruction. Each name is set once, except `*`.
- One statement a line. `;` starts a comment to the end of the line.
- Numbers are decimal, hex after `$`, or binary after `%`; `'A'` is a
  character's code. `*` is the address of the current instruction. Operands
  are expressions: `+` `-` `*` `/`, `&` `|` `^` (and, or, exclusive or), `<<`
  `>>`, `~` (not) and brackets. `<` and `>` in front take the low and high byte
  of the whole expression: `LDA #<text` and `LDA #>text`.
- `.byte` stores bytes and `.word` 16-bit words, low byte first; each takes a
  list, as in `.byte 1, 2, 3`. `.text` (or `.byte`) also takes strings, in
  PETSCII as for BASIC; write a quote inside one as `""`.
- Mnemonics may be in any case; labels and constants are case sensitive. Only
  the documented opcodes.
- Labels can be used before they are defined. Each instruction's size is fixed
  in the first pass: an address known by then that fits in a byte gets zero
  page addressing, one that isn't gets absolute.

The code loads where it was assembled, with `LOAD"NAME",8,1`, and runs with
`SYS` at its first byte, so put the entry point first, or give another with
`--exec`. It may end with `RTS` to go back to BASIC. `$C000`-`$CFFF` is free
RAM that BASIC doesn't touch. After loading machine code, BASIC's end of program
points past it, as after any `LOAD`: type `NEW` before using variables.

Code assembled for `$0801`, behind a BASIC line such as `10 SYS 2061`, loads
and runs with `LOAD"NAME",8` and `RUN`, like a program in BASIC.

## Machine code from other tools: `.bin`

A file that holds only machine code, from another assembler or a compiler, needs
its load address, in hex, after its name: `hello.bin@C000`. It goes on disk as it
is and runs as assembled code does, with `SYS` at its first byte or at `--exec`,
which takes only an address here. `@0801` is for code behind a BASIC line, which
`RUN` starts. `--run`, `--disk` and the `devkit` command take them;
`:devkit:buildPrograms` skips them, as their names on their own don't give the
address.

## The `devkit` command

`:devkit:buildPrograms` runs the `devkit` command line on this directory. To
run it yourself, for example to put several programs on one disk, such as a
BASIC loader and the machine code it loads:

```sh
./gradlew :devkit:run --args="-o build/game.d64 programs/loader.bas programs/game.asm"
```

```
Usage: devkit [options] SOURCE...
  -o FILE         The disk to write (default: the first source's name, .d64)
  --name NAME     The name on disk, up to 16 characters (one source only)
  --exec ADDR     Where machine code starts, for its SYS: a label or hex address
                  (one source only; default: its first byte)
  --symbols       Print the labels and constants of each assembled source
  --all DIR       Build each source in DIR onto its own disk, in the -o directory
```

`--symbols` lists each label's address, ready for the emulator's `--break`. The
disk is named after its first file.
