package com.github.shehans.rustandroid.services

import com.google.gson.JsonParser
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.util.Key
import java.io.File
import java.nio.file.Files

internal class AndroidRunner(
    private val settings: Settings,
    private val progress: ProgressIndicator,
    private val debuggerReady: (String, File) -> Unit = { _, _ -> },
    private val log: (String) -> Unit,
) {
    data class Settings(
        val cargoDirectory: File,
        val cargo: String,
        val adb: String,
        val serial: String,
        val abi: String,
        val library: String,
        val activity: String,
        val binary: String? = null,
        val arguments: List<String> = emptyList(),
        val debug: Boolean = false,
    ) {
        val applicationId get() = activity.substringBefore('/')

        fun validate() {
            require(File(cargoDirectory, "Cargo.toml").isFile) { "Select a directory containing Cargo.toml." }
            require(cargo.isNotBlank() && adb.isNotBlank()) { "Enter the Cargo and ADB executables." }
            if (binary != null) {
                require(Regex("[A-Za-z0-9_][A-Za-z0-9_-]*").matches(binary)) {
                    "Enter a Cargo binary target such as android_cli."
                }
                return
            }
            require(Regex("lib[A-Za-z0-9_]+\\.so").matches(library)) {
                "Enter a library filename such as libmy_crate.so."
            }
            require(Regex("[A-Za-z][A-Za-z0-9_.]+/[A-Za-z_.][A-Za-z0-9_.$]*").matches(activity)) {
                "Enter an Android activity component such as com.example.app/.MainActivity."
            }
        }
    }

    fun run() {
        settings.validate()
        val selector = if (settings.serial.isEmpty()) emptyList() else listOf("-s", settings.serial)
        val serial = command("Selecting device", listOf(settings.adb) + selector + "get-serialno").trim()
        check(serial.isNotEmpty() && serial != "unknown") { "ADB did not identify a device." }
        val adb = listOf(settings.adb, "-s", serial)
        val deviceAbis = command("Checking device ABI", adb + listOf("shell", "getprop ro.product.cpu.abilist"))
            .trim().split(',')
        val abi = settings.abi.ifEmpty { deviceAbis.first() }
        check(abi in supportedAbis && abi in deviceAbis) {
            "ABI '$abi' is unavailable on $serial. Device ABIs: ${deviceAbis.joinToString()}."
        }
        val binary = settings.binary
        if (binary != null) {
            runExecutable(adb, abi, binary)
        } else {
            runLibrary(adb, abi)
        }
    }

    private fun runExecutable(adb: List<String>, abi: String, binary: String) {
        command(
            "Building $binary for $abi",
            listOf(settings.cargo, "ndk", "-t", abi, "build", "--bin", binary),
        )
        val metadata = command(
            "Locating the executable",
            listOf(settings.cargo, "metadata", "--no-deps", "--format-version", "1"),
            showStdout = false,
        )
        val targetDirectory = JsonParser.parseString(metadata).asJsonObject.get("target_directory").asString
        val executable = File(targetDirectory, "${rustTargets.getValue(abi)}/debug/$binary")
        check(executable.isFile && executable.length() > 0) {
            "Cargo did not produce an executable at ${executable.path}."
        }

        val arguments = settings.arguments.joinToString(" ", transform = ::shellQuote)
        if (settings.debug) {
            debugExecutable(adb, abi, executable, arguments)
            return
        }
        val script = """
            set -eu
            tmp=$(mktemp /data/local/tmp/rust-android.XXXXXX)
            trap 'rm -f "${'$'}tmp"' EXIT
            cat > "${'$'}tmp"
            test "$(wc -c < "${'$'}tmp")" -eq ${executable.length()}
            chmod 700 "${'$'}tmp"
            "${'$'}tmp" $arguments </dev/null
        """.trimIndent()
        command("Running $binary on Android", adb + listOf("shell", "-T", script), executable)
        log("Program exited successfully.\n")
    }

    private fun debugExecutable(adb: List<String>, abi: String, executable: File, arguments: String) {
        val ndk = command(
            "Locating the NDK debugger",
            listOf(settings.cargo, "ndk-env", "-t", abi, "--json"),
            showStdout = false,
        )
        val sysroot = JsonParser.parseString(ndk).asJsonObject.get("CARGO_NDK_SYSROOT_PATH").asString
        val arch = when (abi) {
            "armeabi-v7a" -> "arm"
            "x86" -> "i386"
            else -> rustTargets.getValue(abi).substringBefore('-')
        }
        val clangLibraries = File(File(sysroot).parentFile, "lib/clang")
        val lldb = checkNotNull(clangLibraries.listFiles().orEmpty()
            .map { File(it, "lib/linux/$arch/lldb-server") }
            .firstOrNull { it.isFile }) {
            "The Android NDK does not contain lldb-server for $abi under ${clangLibraries.path}."
        }

        val directory = command(
            "Creating a temporary debugger directory",
            adb + listOf("shell", "mktemp -d /data/local/tmp/rust-android-debug.XXXXXX"),
        ).trim()
        check(Regex("/data/local/tmp/rust-android-debug\\.[A-Za-z0-9]+").matches(directory)) {
            "ADB did not return a valid debugger directory."
        }
        var hostPort: Int? = null
        var server: OSProcessHandler? = null
        try {
            val binary = executable.name
            command("Uploading the executable", adb + listOf("push", executable.path, "$directory/$binary"))
            command("Uploading lldb-server", adb + listOf("push", lldb.path, "$directory/lldb-server"))
            val launch = """
                set -eu
                cd $directory
                chmod 700 ./$binary ./lldb-server
                echo $$ > pid
                exec ./lldb-server gdbserver --pipe 3 127.0.0.1:0 -- ./$binary $arguments 3>port
            """.trimIndent()
            server = OSProcessHandler(processCommand(adb + listOf("shell", "-T", launch))).apply {
                addProcessListener(object : ProcessListener {
                    override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
                        if (outputType == ProcessOutputTypes.STDOUT || outputType == ProcessOutputTypes.STDERR) {
                            log(event.text)
                        }
                    }
                })
                startNotify()
            }
            val awaitPort = """
                cd $directory || exit 1
                for attempt in 1 2 3 4 5 6 7 8 9 10; do
                    if [ -s port ]; then cat port; exit 0; fi
                    sleep 0.5
                done
                exit 1
            """.trimIndent()
            val port = command(
                "Waiting for lldb-server",
                adb + listOf("shell", awaitPort),
                showStdout = false,
            ).trim { it.isWhitespace() || it == '\u0000' }.toIntOrNull()
            check(port != null && port in 1..65535) { "lldb-server did not report a valid port." }
            hostPort = command("Forwarding the debugger port", adb + listOf("forward", "tcp:0", "tcp:$port"))
                .trim().toIntOrNull()
            check(hostPort != null && hostPort in 1..65535) { "ADB did not assign a valid local port." }
            val url = "connect://127.0.0.1:$hostPort"
            log("Process connect URL: $url\nSymbol file: ${executable.path}\n")
            debuggerReady(url, executable)
            progress.text = "Waiting for RustRover's debugger"
            while (!server.waitFor(200)) progress.checkCanceled()
            progress.checkCanceled()
            check(server.exitCode == 0) { "lldb-server exited with code ${server.exitCode}." }
            log("Debug session ended.\n")
        } finally {
            if (server != null && !server.isProcessTerminated) {
                cleanup(adb + listOf("shell", "if [ -s $directory/pid ]; then kill -TERM \$(cat $directory/pid); fi"))
                server.destroyProcess()
            }
            if (hostPort != null) cleanup(adb + listOf("forward", "--remove", "tcp:$hostPort"))
            cleanup(adb + listOf("shell", "rm -r $directory"))
        }
    }

    private fun runLibrary(adb: List<String>, abi: String) {
        val sample = settings.activity == sampleActivity
        if (!sample) checkDebugApp(adb)

        val output = Files.createTempDirectory("rust-android-").toFile()
        try {
            command(
                "Building ${settings.library} for $abi",
                listOf(settings.cargo, "ndk", "-t", abi, "-o", output.path, "build", "--lib"),
            )
            val library = File(output, "$abi/${settings.library}")
            check(library.isFile && library.length() > 0) {
                "Cargo did not produce ${settings.library}. Check the filename and the cdylib crate type."
            }

            if (sample) {
                installSampleIfNeeded(adb, output)
                checkDebugApp(adb)
            }

            val relativePath = "rust-android/${settings.library}"
            val destination = "files/$relativePath"
            val script = """
                set -eu
                mkdir -p files/rust-android
                tmp=$(mktemp files/rust-android/.upload.XXXXXX)
                trap 'rm -f "${'$'}tmp"' EXIT
                (
                    chmod 400 "${'$'}tmp"
                    cat
                ) > "${'$'}tmp"
                test "$(wc -c < "${'$'}tmp")" -eq ${library.length()}
                mv -f "${'$'}tmp" "$destination"
            """.trimIndent()
            command(
                "Deploying ${settings.library}",
                adb + listOf("shell", "-T", "run-as ${settings.applicationId} sh -c ${shellQuote(script)}"),
                library,
            )
            command("Stopping the old app process", adb + listOf("shell", "am force-stop ${settings.applicationId}"))
            val launch = command(
                "Launching the debug activity",
                adb + listOf(
                    "shell",
                    "am start -W -n ${shellQuote(settings.activity)} --es rust_android_library ${shellQuote(relativePath)}",
                ),
            )
            check(launch.lineSequence().any { it.trim() == "Status: ok" }) {
                "Android did not report a successful activity launch."
            }
            log("Deployed and launched. Check the app output or Logcat for the result of the JNI call.\n")
        } finally {
            output.deleteRecursively()
        }
    }

    private fun checkDebugApp(adb: List<String>) {
        command("Checking debug app", adb + listOf("shell", "run-as ${settings.applicationId} id"))
    }

    private fun installSampleIfNeeded(adb: List<String>, output: File) {
        val info = command("Checking the sample app version", adb + listOf("shell", "dumpsys package ${settings.applicationId}"))
        val installedVersion = Regex("""(?m)^\s*versionCode=(\d+)\b""")
            .find(info)?.groupValues?.get(1)?.toIntOrNull()
        if (installedVersion != null && installedVersion >= sampleVersion) return

        val apk = File(output, "sample.apk")
        val bundledApk = checkNotNull(javaClass.getResourceAsStream("/android/sample.apk")) {
            "The plugin archive is missing the sample APK."
        }
        bundledApk.use { input -> apk.outputStream().use { input.copyTo(it) } }
        command("Installing the sample app", adb + listOf("install", "-r", apk.path))
    }

    private fun command(
        title: String,
        arguments: List<String>,
        input: File? = null,
        showStdout: Boolean = true,
    ): String {
        progress.checkCanceled()
        progress.text = title
        log("$title…\n")
        val command = processCommand(arguments)
        if (input != null) command.withInput(input)
        val result = CapturingProcessHandler(command).runProcessWithProgressIndicator(progress)
        if (showStdout && result.stdout.isNotBlank()) log(result.stdout.trimEnd() + "\n")
        if (result.stderr.isNotBlank()) log(result.stderr.trimEnd() + "\n")
        progress.checkCanceled()
        check(result.exitCode == 0) { "$title failed with exit code ${result.exitCode}." }
        return result.stdout
    }

    private fun processCommand(arguments: List<String>) = GeneralCommandLine(arguments)
        .withWorkDirectory(settings.cargoDirectory)
        .withCharset(Charsets.UTF_8)

    private fun cleanup(arguments: List<String>) {
        runCatching { CapturingProcessHandler(processCommand(arguments)).runProcess(5000) }
    }

    private fun shellQuote(value: String) = "'" + value.replace("'", "'\\''") + "'"

    companion object {
        const val sampleActivity = "com.github.shehans.rustandroid.sample/.MainActivity"
        private const val sampleVersion = 3
        private val rustTargets = mapOf(
            "arm64-v8a" to "aarch64-linux-android",
            "armeabi-v7a" to "armv7-linux-androideabi",
            "x86_64" to "x86_64-linux-android",
            "x86" to "i686-linux-android",
        )
        val supportedAbis = rustTargets.keys
    }
}
