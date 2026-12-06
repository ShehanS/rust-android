# Rustroid

Build a Rust Android shared library in RustRover, deploy it to an installed debug app over ADB, and restart the app's JNI test activity. Repeating this workflow requires one click.

## Run without an APK

1. Open **View → Tool Windows → Rustroid** and check **Run executable without an APK**.
2. Check **Cargo directory**. The plugin detects a root manifest or a single nested Cargo project when you open the tool window. If several independent Cargo projects are available, enter the directory you want. To try the sample, open [sample-app/rust-example](sample-app/rust-example) and enter `android_cli` in **Cargo binary target**.
3. Click **Build and Run on Android**. The plugin uses `cargo-ndk` to build the executable, sends it to the selected phone or emulator, and displays the program output. Optional **Program arguments** are passed as command-line arguments. The temporary device executable is removed when the program exits.

The sample binary calls the same Rust functions as the JNI sample and prints the device model, Android version, CPU architecture, supported ABIs, and total RAM. For your own code, put the reusable Rust logic in a library and call it from a binary such as `src/bin/android_cli.rs`. The executable runs as the ADB shell user and receives no interactive input. Use the app workflow to test JNI or Android app APIs.

### Debug the executable in RustRover

1. Set a breakpoint in [android_cli.rs](sample-app/rust-example/src/bin/android_cli.rs) or your own Rust code.
2. With **Run executable without an APK** selected, check **Enable LLDB debugging** and click **Build and Debug on Android**. The plugin starts the executable suspended on the phone, then opens RustRover's Debug window with the connection URL and matching symbol file.
3. Resume if the executable is suspended at startup. Use the Debug window to step through Rust code and inspect variables. The plugin removes the ADB port forward and temporary device files when the session ends.

If automatic connection is unavailable, open **Run → Edit Configurations → Add → Remote Debug**, select **LLDB**, and use the **Process connect URL** and **Symbol file** shown in the tool window.

## Try the bundled sample

Open **View → Tool Windows → Rustroid** and select **Use bundled sample app**. Set **Cargo directory** to [sample-app/rust-example](sample-app/rust-example) and **Library filename** to `librust_android_example.so`. Leave the activity field blank. With ADB and `cargo-ndk` configured as described below, click **Build, Deploy and Launch**. The plugin installs or updates the bundled debug APK. The app displays the value from `run()` and the device specifications collected by Rust. Change the Rust code in [lib.rs](sample-app/rust-example/src/lib.rs) and run again.

The sample's `runRust()` JNI method returns a Java `int`. The optional `deviceSpecs()` JNI method returns the report as a Java `String`. To run a library with different JNI bindings, clear **Use bundled sample app** and select your own debug activity.

The sample APK is shipped as a plugin resource. To rebuild it from the [Android sources](sample-app), run `bash sample-app/build-apk.sh` with Android SDK Platform 35 and Build Tools 35.0.0. Set `ANDROID_HOME` if your SDK is outside the default location.

## Debug Rust breakpoints on the sample app

1. Use **Build, Deploy and Launch** to update and launch the sample. Set a breakpoint in [lib.rs](sample-app/rust-example/src/lib.rs).
2. Start [debug-sample.sh](sample-app/debug-sample.sh) in a terminal with the Android NDK's `lldb-server` for the device ABI. For an ARM64 device and NDK 29 on Linux, use:

   ```sh
   bash sample-app/debug-sample.sh "$HOME/Android/Sdk/ndk/29.0.13113456/toolchains/llvm/prebuilt/linux-x86_64/lib/clang/20/lib/linux/aarch64/lldb-server"
   ```

3. In RustRover, open **Run → Edit Configurations → Add → Remote Debug**, choose **LLDB**, and paste the connection URL printed by the script. Set **Symbol file** to the exact local debug library used in the build. For the ARM64 example with Cargo's default output directory, use `sample-app/rust-example/target/aarch64-linux-android/debug/librust_android_example.so`.
4. Start debugging in RustRover. If the breakpoint is unresolved because LLDB has not mapped the library, paste the `target modules load` command printed by the helper into the LLDB console. Resume the app and tap **Run Rust Again** on the phone. End the debug session before rebuilding and deploying the app.

The helper attaches to the bundled sample package. For your own debug app, use the [JetBrains Android native debugging guide](https://support.jetbrains.com/hc/en-us/articles/40403534079762-How-to-remote-debug-Android-native-code-with-RustRover-lldb-server-gdbserver-mode) and trigger the JNI call after attaching.

## Set up the debug app once

Install your debuggable Android APK on the device or emulator and enable ADB debugging. Use a debug-only activity that ADB can launch. Give that activity a path to the staged library before the app loads its bundled copy. For example, adapt the activity's existing loader and JNI call in its debug source set.

```kotlin
private fun loadRustLibrary() {
    val path = intent.getStringExtra("rust_android_library")
    if (path == "rust-android/libmy_crate.so") {
        System.load(File(filesDir, path).absolutePath)
    } else {
        System.loadLibrary("my_crate")
    }
}
```

After loading, invoke your existing JNI method as usual. Keep the package, class, and signature expected by the library. If the app normally loads the bundled library in `Application.onCreate` or a class initializer, move that load behind the debug loader so the staged library loads first. Keep the ADB entry point and staged loading in the debug build.

## Run from RustRover

1. Install `cargo-ndk`, the Android NDK, and the Rust target for the Android ABI. For a typical ARM64 device, use `cargo install cargo-ndk` and `rustup target add aarch64-linux-android`. Set `ANDROID_NDK_HOME` in RustRover's environment if Cargo cannot locate the NDK. The Rust library target must use `crate-type = ["cdylib"]`.
2. Open **View → Tool Windows → Rustroid**. Point **Cargo directory** to the crate containing `Cargo.toml` and enter the output filename, for example `libmy_crate.so`. Use full paths for Cargo and ADB if they are unavailable on the IDE's PATH.
3. Enter the debug activity component, for example `com.example.app.debug/com.example.app.MainActivity`. Leave **Device serial** blank if exactly one device is connected. **Auto** uses the device's primary ABI. Select the app's ABI explicitly if it differs.
4. Click **Build, Deploy and Launch**. The tool window reports the build, deployment, and launch. Use the app output or `adb logcat` to inspect the JNI result.

The plugin writes the new library into the debug app's private `files/rust-android` directory and restarts the app to get a fresh process. Rust-only edits can use the same installed APK. Reinstall the APK when you change the Android code or JNI contract. If the Rust library depends on other shared libraries, the app must already make those available to the Android linker.

## Develop the plugin

Use JDK 25. Run `./gradlew runIde` for a separate RustRover 2026.3 sandbox, `./gradlew test` for the tests, and `./gradlew buildPlugin` for an installable ZIP under `build/distributions/`. Pass `-PrustRoverPath=/opt/rustrover` to use a matching local installation. In RustRover, install the ZIP via **Settings → Plugins → gear menu → Install Plugin from Disk**.
