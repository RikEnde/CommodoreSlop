// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.devkit

/**
 * BASIC V2's keywords, in the order its tokeniser tries them: the first that
 * fits wins, so `INPUT#` comes before `INPUT`, and `GOTO` before `GO`. A
 * keyword's token is &80 plus its place in the list: `END` is &80, `GO` &CB.
 * `BasicKeywordsTest` checks the list against the BASIC ROM's own table.
 */
internal object BasicKeywords {
    val all: List<String> = listOf(
        "END", "FOR", "NEXT", "DATA", "INPUT#", "INPUT", "DIM", "READ",
        "LET", "GOTO", "RUN", "IF", "RESTORE", "GOSUB", "RETURN", "REM",
        "STOP", "ON", "WAIT", "LOAD", "SAVE", "VERIFY", "DEF", "POKE",
        "PRINT#", "PRINT", "CONT", "LIST", "CLR", "CMD", "SYS", "OPEN",
        "CLOSE", "GET", "NEW", "TAB(", "TO", "FN", "SPC(", "THEN",
        "NOT", "STEP", "+", "-", "*", "/", "^", "AND",
        "OR", ">", "=", "<", "SGN", "INT", "ABS", "USR",
        "FRE", "POS", "SQR", "RND", "LOG", "EXP", "COS", "SIN",
        "TAN", "ATN", "PEEK", "LEN", "STR$", "VAL", "ASC", "CHR$",
        "LEFT$", "RIGHT$", "MID$", "GO",
    )

    const val FIRST_TOKEN = 0x80
    const val DATA = 0x83
    const val REM = 0x8F
    const val PRINT = 0x99
}
