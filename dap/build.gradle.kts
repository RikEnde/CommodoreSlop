// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

plugins {
    kotlin("multiplatform")
}

// A Debug Adapter Protocol server, so editors can debug programs on any machine
// that has a DebugTarget (:debugger). It depends on nothing else. JVM-only.
kotlin {
    jvm()

    sourceSets {
        jvmMain.dependencies { api(project(":debugger")) }
        jvmTest.dependencies { implementation(kotlin("test")) }
    }
}
