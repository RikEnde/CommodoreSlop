; SPDX-FileCopyrightText: 2026 The C64slop contributors
; SPDX-License-Identifier: BSD-3-Clause

; The Mandelbrot set in all 16 of the C64's colours, in multicolour bitmap
; mode, in 16-bit fixed point (4.12). Real -2.55 to 1.02, imaginary -1.2 to
; 1.2, 32 iterations; the top half is calculated and mirrored to the bottom.
; Press a key when it is done to go back to BASIC. Adapted from Beebslop's
; MODE 2 version.
;
; Multicolour bitmap mode is 160 x 200, as wide as MODE 2. Each pixel is 2
; bits: 00 is the background colour ($D021, black here), 01 and 10 the high
; and low nybbles of the cell's byte in screen memory, 11 its byte in colour
; RAM. So each cell of 4 x 8 pixels shows black and 3 colours of its own.
;
; Outside the set, a point gets one of 15 bands, 1 + n MOD 15, each one of the
; other 15 colours, ordered from dark to light. Each row of cells is calculated
; into a buffer first. Then each cell gets the 3 bands it has most of, and a
; pixel in any other band gets the nearest of those 3, a similar shade.

chrout  = $FFD2                 ; Write the character in A
getin   = $FFE4                 ; A key from the keyboard buffer, or 0

bitmap  = $2000                 ; 8000 bytes: 25 rows of 40 cells of 8 bytes
screen  = $0400                 ; Colours 01 and 10 for each cell
colours = $D800                 ; Colour 11 for each cell
ndx     = $C6                   ; Keys in the keyboard buffer

; Zero page: BASIC's floating-point work area ($57-$72), which BASIC doesn't
; need between statements, and $FB-$FE, kept free for user programs.
cr      = $57                   ; c, the point being tested
ci      = $59
zr      = $5B                   ; z
zi      = $5D
zr2     = $5F                   ; zr squared
zi2     = $61                   ; zi squared
ar      = $63                   ; |zr|
ai      = $65                   ; |zi|
m1      = $67                   ; multiplier inputs
m2      = $69
p       = $6B                   ; 32-bit product
n       = $6F                   ; iterations so far
xc      = $71                   ; column
crow    = $72                   ; row of cells, 0 to 12
bufp    = $FB                   ; the buffer's line being calculated
hp      = $FD                   ; the buffer's cell being coloured

; Above the code: the buffer and the colouring's workings.
buffer  = $C800                 ; 8 lines of 160 bands, 0 for black
count   = $CD00                 ; how many of a cell's pixels have each band
codes   = $CD10                 ; each band's 2-bit code in this cell
chosen  = $CD20                 ; the cell's 3 bands, most common first
best    = $CD23
most    = $CD24
pack    = $CD25                 ; a bitmap byte being built
ln      = $CD26                 ; line in the row of cells
nlines  = $CD27                 ; lines to calculate in this row
cell    = $CD28                 ; cell in the row, 0 to 39

* = $C000                       ; 49152, free RAM that BASIC doesn't use

start   LDA #<bitmap            ; Clear the bitmap, $2000-$3FFF
        STA bufp
        LDA #>bitmap
        STA bufp+1
        LDX #32
        LDY #0
        LDA #0
clear   STA (bufp),Y
        INY
        BNE clear
        INC bufp+1
        DEX
        BNE clear
        LDX #0                  ; And the colours: 1000 bytes each
blank   STA screen,X
        STA screen+250,X
        STA screen+500,X
        STA screen+750,X
        STA colours,X
        STA colours+250,X
        STA colours+500,X
        STA colours+750,X
        INX
        CPX #250
        BNE blank
        STA $D020               ; Black border and background
        STA $D021
        LDA #$3B                ; Bitmap mode, screen on
        STA $D011
        LDA #$D8                ; Multicolour, 40 columns
        STA $D016
        LDA #$18                ; Screen memory at $0400, bitmap at $2000
        STA $D018
        LDA #<bitmap            ; The stores start at the top row of cells
        STA wtop+1
        LDA #>bitmap
        STA wtop+2
        LDA #<screen
        STA stop+1
        LDA #>screen
        STA stop+2
        LDA #<colours
        STA ctop+1
        LDA #>colours
        STA ctop+2
        LDA #<bitmap+7680       ; and the mirror at the bottom one, row 24
        STA wbot+1
        LDA #>bitmap+7680
        STA wbot+2
        LDA #<screen+960
        STA sbot+1
        LDA #>screen+960
        STA sbot+2
        LDA #<colours+960
        STA cbot+1
        LDA #>colours+960
        STA cbot+2
        LDA #$0C                ; ci = 1.190 (4876)
        STA ci
        LDA #$13
        STA ci+1
        LDA #0
        STA crow

; Calculate a row of cells, 8 lines, into the buffer. Row 12 is the middle:
; its first 4 lines are calculated and its last 4 mirror them.
charrow LDA #8
        LDX crow
        CPX #12
        BNE full
        LDA #4
full    STA nlines
        LDA #<buffer
        STA bufp
        LDA #>buffer
        STA bufp+1
        LDA #0
        STA ln

scan    LDA #$33                ; cr = -2.55 (-10445)
        STA cr
        LDA #$D7
        STA cr+1
        LDA #0
        STA xc

pixel   LDA #0                  ; z = 0
        STA zr
        STA zr+1
        STA zi
        STA zi+1
        STA n

; ar = |zr|, ai = |zi|; escape if either is 2 or more.
iter    LDA zr+1
        BPL zrpos
        SEC
        LDA #0
        SBC zr
        STA ar
        LDA #0
        SBC zr+1
        JMP zrabs
zrpos   LDA zr
        STA ar
        LDA zr+1
zrabs   STA ar+1
        CMP #$20
        BCC ziabs
        JMP escape
ziabs   LDA zi+1
        BPL zipos
        SEC
        LDA #0
        SBC zi
        STA ai
        LDA #0
        SBC zi+1
        JMP zidone
zipos   LDA zi
        STA ai
        LDA zi+1
zidone  STA ai+1
        CMP #$20
        BCC squares
        JMP escape

squares LDA ar                  ; zr2 = ar * ar
        STA m1
        STA m2
        LDA ar+1
        STA m1+1
        STA m2+1
        JSR mul
        LDX #4
        JSR shr
        LDA p+1
        STA zr2
        LDA p+2
        STA zr2+1
        LDA ai                  ; zi2 = ai * ai
        STA m1
        STA m2
        LDA ai+1
        STA m1+1
        STA m2+1
        JSR mul
        LDX #4
        JSR shr
        LDA p+1
        STA zi2
        LDA p+2
        STA zi2+1
        CLC                     ; Escape if zr2 + zi2 >= 4
        LDA zr2
        ADC zi2
        LDA zr2+1
        ADC zi2+1
        CMP #$40
        BCC step
        JMP escape

step    LDA ar                  ; p = 2 * ar * ai
        STA m1
        LDA ar+1
        STA m1+1
        LDA ai
        STA m2
        LDA ai+1
        STA m2+1
        JSR mul
        LDX #3
        JSR shr
        LDA zr+1                ; With the sign of zr * zi
        EOR zi+1
        BPL positive
        SEC
        LDA #0
        SBC p+1
        STA p+1
        LDA #0
        SBC p+2
        STA p+2
positive CLC                    ; zi = p + ci
        LDA p+1
        ADC ci
        STA zi
        LDA p+2
        ADC ci+1
        STA zi+1
        SEC                     ; zr = zr2 - zi2 + cr
        LDA zr2
        SBC zi2
        STA zr
        LDA zr2+1
        SBC zi2+1
        STA zr+1
        CLC
        LDA zr
        ADC cr
        STA zr
        LDA zr+1
        ADC cr+1
        STA zr+1
        INC n
        LDA n
        CMP #32
        BEQ inside
        JMP iter

inside  LDA #0                  ; Black
        BEQ plot
escape  LDA n                   ; Band 1 + n MOD 15
mod15   CMP #15
        BCC band
        SBC #15
        JMP mod15
band    ADC #1

plot    LDY xc
        STA (bufp),Y

        CLC                     ; cr += 0.0225, for square pixels
        LDA cr
        ADC #92
        STA cr
        BCC nextx
        INC cr+1
nextx   INC xc
        LDA xc
        CMP #160
        BEQ nextln
        JMP pixel

nextln  SEC                     ; ci -= 0.0120
        LDA ci
        SBC #49
        STA ci
        BCS bufdown
        DEC ci+1
bufdown CLC                     ; The buffer's next line
        LDA bufp
        ADC #160
        STA bufp
        BCC lndone
        INC bufp+1
lndone  INC ln
        LDA ln
        CMP nlines
        BEQ calced
        JMP scan

calced  LDA crow                ; The middle row: mirror lines 0-3 to 7-4
        CMP #12
        BNE cells
        LDX #0
mirror  LDA buffer,X
        STA buffer+1120,X
        LDA buffer+160,X
        STA buffer+960,X
        LDA buffer+320,X
        STA buffer+800,X
        LDA buffer+480,X
        STA buffer+640,X
        INX
        CPX #160
        BNE mirror

; Colour each cell of the row, and draw it and its mirror.
cells   LDA #0
        STA cell
docell  LDX #15                 ; Count the cell's pixels in each band
        LDA #0
clrcnt  STA count,X
        DEX
        BPL clrcnt
        JSR cellptr
        LDA #8
        STA ln
hist    LDY #3
histpx  LDA (hp),Y
        TAX
        INC count,X
        DEY
        BPL histpx
        JSR down
        DEC ln
        BNE hist

        LDY #0                  ; Choose the 3 most common bands, 0 for none
pick    LDA #0
        STA best
        STA most
        LDX #15
pickc   LDA count,X
        CMP most
        BEQ pickn
        BCC pickn
        STA most
        STX best
pickn   DEX
        BNE pickc
        LDX best
        TXA
        STA chosen,Y
        LDA #0                  ; So it isn't chosen again
        STA count,X
        INY
        CPY #3
        BNE pick

        LDA #0                  ; Each band's code: black is 00, the others
        STA codes               ; the code of the nearest chosen band
        LDX #15
code    LDA #$FF
        STA most
        LDA #0
        STA best
        LDY #0
codej   LDA chosen,Y
        BEQ codenx
        TXA                     ; |band - chosen|
        SEC
        SBC chosen,Y
        BCS codeabs
        EOR #$FF
        ADC #1
codeabs CMP most
        BCS codenx
        STA most
        STY best
codenx  INY
        CPY #3
        BNE codej
        LDY best
        INY
        TYA
        STA codes,X
        DEX
        BNE code

        JSR cellptr             ; The cell's 8 bitmap bytes, 4 pixels each
        LDA #0
        STA ln
bytes   LDA #0
        STA pack
        LDY #0
bpx     LDA (hp),Y
        TAX
        LDA codes,X
        ASL pack
        ASL pack
        ORA pack
        STA pack
        INY
        CPY #4
        BNE bpx
        LDY ln
        LDA pack
wtop    STA bitmap,Y            ; Addresses set for each cell
        TYA                     ; The mirror is upside down
        EOR #7
        TAY
        LDA pack
wbot    STA bitmap,Y
        JSR down
        INC ln
        LDA ln
        CMP #8
        BNE bytes

        LDX chosen              ; The cell's colours
        LDA palette,X
        ASL A
        ASL A
        ASL A
        ASL A
        STA pack
        LDX chosen+1
        LDA palette,X
        ORA pack
        LDY cell
stop    STA screen,Y            ; Addresses set for each row
sbot    STA screen,Y
        LDX chosen+2
        LDA palette,X
ctop    STA colours,Y
cbot    STA colours,Y

        CLC                     ; Next cell along: 8 bytes on
        LDA wtop+1
        ADC #8
        STA wtop+1
        BCC wtopok
        INC wtop+2
wtopok  CLC
        LDA wbot+1
        ADC #8
        STA wbot+1
        BCC wbotok
        INC wbot+2
wbotok  INC cell
        LDA cell
        CMP #40
        BEQ nextrow
        JMP docell

; 40 cells have taken the top to the next row; the mirror goes back two.
nextrow SEC
        LDA wbot+1
        SBC #$80
        STA wbot+1
        LDA wbot+2
        SBC #2
        STA wbot+2
        CLC
        LDA stop+1
        ADC #40
        STA stop+1
        BCC stopok
        INC stop+2
stopok  CLC
        LDA ctop+1
        ADC #40
        STA ctop+1
        BCC ctopok
        INC ctop+2
ctopok  SEC
        LDA sbot+1
        SBC #40
        STA sbot+1
        BCS sbotok
        DEC sbot+2
sbotok  SEC
        LDA cbot+1
        SBC #40
        STA cbot+1
        BCS cbotok
        DEC cbot+2
cbotok  INC crow
        LDA crow
        CMP #13
        BEQ done
        JMP charrow

done    LDA #0                  ; Forget keys pressed while drawing
        STA ndx
wait    JSR getin               ; Wait for a key
        BEQ wait
        LDA #$1B                ; Back to text: the screen as at power-on
        STA $D011
        LDA #$C8
        STA $D016
        LDA #$15
        STA $D018
        LDA #14
        STA $D020
        LDA #6
        STA $D021
        LDA #147                ; Clear the screen and its colours
        JMP chrout              ; Returns to BASIC when it returns

; hp = the buffer's top line, at the current cell's first pixel.
cellptr LDA cell
        ASL A
        ASL A
        CLC
        ADC #<buffer
        STA hp
        LDA #>buffer
        ADC #0
        STA hp+1
        RTS

; hp = the same pixel a line down.
down    CLC
        LDA hp
        ADC #160
        STA hp
        BCC downok
        INC hp+1
downok  RTS

; p = m1 * m2, unsigned 16 x 16 bits. Shifts m2 out.
mul     LDA #0
        STA p+2
        STA p+3
        LDY #16
mulbit  LSR m2+1
        ROR m2
        BCC mulshift
        CLC
        LDA p+2
        ADC m1
        STA p+2
        LDA p+3
        ADC m1+1
        STA p+3
mulshift ROR p+3
        ROR p+2
        ROR p+1
        ROR p
        DEY
        BNE mulbit
        RTS

; Shift p+1..p+3 right X times, leaving the fixed-point result in p+1, p+2.
shr     LSR p+3
        ROR p+2
        ROR p+1
        DEX
        BNE shr
        RTS

; Black, then the other 15 colours from dark to light: blue, brown, dark
; grey, red, purple, orange, grey, light blue, green, light red, light grey,
; cyan, yellow, light green, white.
palette .byte 0, 6, 9, 11, 2, 4, 8, 12, 14, 5, 10, 15, 3, 7, 13, 1
