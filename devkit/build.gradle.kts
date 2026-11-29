// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

plugins {
    kotlin("multiplatform")
}

// Cross-development for the C64: a BASIC V2 tokeniser, a 6502 assembler in the
// syntax C64 programmers know, and a writer for D64 disk images the 1541 can
// load. It knows the CPU's opcodes (:cpu) and nothing of the emulator; the tests
// use :c64 to read back the disks it writes.
kotlin {
    jvm {
        // Java 17 bytecode and API, whichever JDK runs the build, so the jar runs on 17+.
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
            freeCompilerArgs.add("-Xjdk-release=17")
        }
    }

    sourceSets {
        commonMain.dependencies { implementation(project(":cpu")) }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(project(":c64"))
        }
    }
}

tasks.withType<Test>().configureEach {
    systemProperty("c64slop.romDirectory", rootProject.file("roms").absolutePath)
    inputs.file(rootProject.file("roms/basic.rom")).withPropertyName("basicRom")
    testLogging { events("passed", "skipped", "failed") }
}

val mainCompilation = kotlin.jvm().compilations.getByName("main")

fun JavaExec.devkitCommand() {
    mainClass.set("c64slop.devkit.DevkitKt")
    classpath(mainCompilation.output.allOutputs)
    mainCompilation.runtimeDependencyFiles?.let { classpath(it) }
    workingDir = rootProject.projectDir
}

tasks.register<JavaExec>("run") {
    group = "application"
    description = "Run the devkit command line from the project directory. Pass options with --args=\"...\"."
    devkitCommand()
}

// programs/NAME.bas or NAME.asm becomes programs/build/NAME.d64.
tasks.register<JavaExec>("buildPrograms") {
    group = "build"
    description = "Build every program in programs/ onto a disk in programs/build."
    devkitCommand()
    val programs = rootProject.file("programs")
    val output = rootProject.file("programs/build")
    inputs.files(fileTree(programs) { include("*.bas", "*.asm") }).withPropertyName("sources")
    outputs.dir(output)
    args("--all", programs.path, "-o", output.path)
}
