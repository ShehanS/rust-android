package com.github.shehans.rustandroid

import com.github.shehans.rustandroid.services.AndroidRunner
import com.github.shehans.rustandroid.services.RustRoverDebugger
import com.github.shehans.rustandroid.services.findCargoDirectory
import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.openapi.util.SystemInfo
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.jdom.Element
import java.io.File
import kotlin.io.path.createTempDirectory

class AndroidRunnerTest : BasePlatformTestCase() {
    fun testDetectCargoDirectory() {
        val workspace = myFixture.addFileToProject("workspace/Cargo.toml", "[workspace]")
        myFixture.addFileToProject("workspace/member/Cargo.toml", "[package]")
        val workspacePath = workspace.virtualFile.parent.path
        assertEquals(workspacePath, findCargoDirectory(project, ""))

        myFixture.addFileToProject("independent/Cargo.toml", "[package]")
        assertNull(findCargoDirectory(project, ""))
    }

    fun testRustRoverDebugConfiguration() {
        val binary = File.createTempFile("android_cli", null)
        try {
            val url = "connect://127.0.0.1:35629"
            val settings = RustRoverDebugger.createConfiguration(project, url, binary)
            val serialized = Element("configuration")
            settings.configuration.writeExternal(serialized)

            assertEquals("LLDB", serialized.getAttributeValue("debuggerKind"))
            assertEquals(url, serialized.getAttributeValue("remoteCommand"))
            assertEquals(binary.invariantSeparatorsPath, serialized.getAttributeValue("symbolFile"))
        } finally {
            binary.delete()
        }
    }

    fun testRunExecutableWithoutAnApp() {
        if (!SystemInfo.isUnix) return
        val directory = createTempDirectory("rust android cli test").toFile()
        try {
            File(directory, "Cargo.toml").writeText("")
            script(directory, "payload", """
                test "$#" -eq 2 || exit 1
                printf '%s\n' "$1" "$2"
            """)
            val cargo = script(directory, "cargo", """
                set -eu
                case "$*" in
                    "ndk -t arm64-v8a build --bin android_cli")
                        mkdir -p custom-target/aarch64-linux-android/debug
                        cp payload custom-target/aarch64-linux-android/debug/android_cli
                        ;;
                    "metadata --no-deps --format-version 1")
                        printf '{"target_directory":"%s/custom-target"}\n' "${'$'}PWD"
                        ;;
                    *) exit 1 ;;
                esac
            """)
            val adb = script(directory, "adb", """
                set -eu
                case "$*" in
                    "get-serialno") echo mock-device; exit 0 ;;
                    "-s mock-device shell getprop ro.product.cpu.abilist") echo arm64-v8a; exit 0 ;;
                esac
                test "$1 $2 $3 $4" = "-s mock-device shell -T"
                mkdir -p device-tmp
                printf '%s' "$5" | sed 's@/data/local/tmp/@device-tmp/@g' > device-script
                sh device-script
            """)
            val settings = AndroidRunner.Settings(
                directory, cargo.path, adb.path, "", "", "", "",
                binary = "android_cli",
                arguments = listOf("two words", "quote's"),
            )
            val output = StringBuilder()

            AndroidRunner(settings, EmptyProgressIndicator()) { output.append(it) }.run()

            assertTrue(output.contains("two words\nquote's\n"))
            assertEmpty(File(directory, "device-tmp").list().orEmpty().toList())
        } finally {
            directory.deleteRecursively()
        }
    }

    fun testBuildDeployAndLaunch() {
        if (!SystemInfo.isUnix) return
        val directory = createTempDirectory("rust android test").toFile()
        try {
            File(directory, "Cargo.toml").writeText("")
            val binary = byteArrayOf(0, 13, 10, -1)
            File(directory, "payload").writeBytes(binary)
            val cargo = script(directory, "cargo", """
                set -eu
                test "$*" = "ndk -t arm64-v8a -o $5 build --lib"
                mkdir -p "$5/arm64-v8a"
                cp payload "$5/arm64-v8a/libexample.so"
            """)
            val adb = script(directory, "adb", """
                set -eu
                printf '%s\n' "$*" >> commands
                if [ "$*" = "get-serialno" ]; then
                    echo mock-device
                    exit 0
                fi
                test "$1" = -s
                test "$2" = mock-device
                test "$3" = shell
                case "$4" in
                    "getprop ro.product.cpu.abilist") echo arm64-v8a,armeabi-v7a ;;
                    "run-as com.example.app id") echo uid=1234 ;;
                    "-T")
                        eval "${'$'}{5#run-as com.example.app }"
                        ;;
                    "am force-stop com.example.app") test -f files/rust-android/libexample.so ;;
                    "am start -W "*) echo "Status: ok" ;;
                    *) exit 1 ;;
                esac
            """)
            val settings = AndroidRunner.Settings(
                directory, cargo.path, adb.path, "", "", "libexample.so", "com.example.app/.MainActivity",
            )

            AndroidRunner(settings, EmptyProgressIndicator()) {}.run()

            assertTrue(binary.contentEquals(File(directory, "files/rust-android/libexample.so").readBytes()))
            val commands = File(directory, "commands").readText()
            assertTrue(commands.indexOf("am force-stop") in 0 until commands.indexOf("am start -W"))
            assertTrue(commands.contains("--es rust_android_library 'rust-android/libexample.so'"))
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun script(directory: File, name: String, body: String) = File(directory, name).apply {
        writeText("#!/bin/sh\n" + body.trimIndent() + "\n")
        assertTrue(setExecutable(true))
    }
}
