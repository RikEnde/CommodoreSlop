// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

plugins {
    kotlin("multiplatform")
}

// Runs a C64 on the host without a window: the emulation thread, sound,
// typing, media and state files, options, headless runs and debugging from an
// editor. A front end such as :desktop adds the window. No AWT or Swing here.
kotlin {
    jvm()

    sourceSets {
        commonMain.dependencies { api(project(":c64")) }
        jvmMain.dependencies {
            api(project(":debugger"))
            api(project(":dap"))
            implementation(project(":devkit"))
        }
        commonTest.dependencies { implementation(kotlin("test")) }
        jvmTest.dependencies { implementation(project(":devkit")) }
    }
}

// The ROMs go in the jar, so the emulator runs from any directory (--roms DIR
// still overrides them). Only the ones the emulator uses: roms/ may hold others.
val romResources = tasks.register<Sync>("romResources") {
    from(rootProject.file("roms")) {
        include("kernal.rom", "basic.rom", "chargen.rom", "dos1541.rom")
        into("c64slop/roms")
    }
    into(layout.buildDirectory.dir("generated/romResources"))
}
kotlin.sourceSets.getByName("jvmMain").resources.srcDir(romResources)

// Files the tests read from the repository, so Gradle reruns them when one changes.
// The ROMs already count, as resources.
tasks.withType<Test>().configureEach {
    systemProperty("c64slop.romDirectory", rootProject.file("roms").absolutePath)
    inputs.files(
        listOf("tapes/trex64.tap", "disks/trex64.d64", "programs/greeting.asm").map { rootProject.file(it) },
    ).withPropertyName("testMedia")
}
