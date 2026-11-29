; SPDX-FileCopyrightText: 2026 The Elkslop contributors
; SPDX-FileCopyrightText: 2026 The C64slop contributors
; SPDX-License-Identifier: BSD-3-Clause

; Prints a line through the KERNAL, then returns to BASIC. A label starts
; its line, $ is hex, and * is where the code goes.

chrout  = $FFD2             ; Write the character in A

* = $C000                   ; 49152, free RAM that BASIC doesn't use
start
        LDX #0
loop
        LDA message,X
        BEQ done            ; A zero byte ends the message
        JSR chrout
        INX
        BNE loop
done
        RTS                 ; Back to BASIC

message
        .text "HELLO FROM 6502 CODE", 13, 0
