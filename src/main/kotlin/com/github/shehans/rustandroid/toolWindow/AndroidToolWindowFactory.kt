package com.github.shehans.rustandroid.toolWindow

import com.github.shehans.rustandroid.services.AndroidRunner
import com.github.shehans.rustandroid.services.RustRoverDebugger
import com.github.shehans.rustandroid.services.findCargoDirectory
import com.intellij.execution.configurations.ParametersList
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.content.ContentFactory
import com.intellij.util.ui.FormBuilder
import com.intellij.util.concurrency.AppExecutorUtil
import java.awt.BorderLayout
import java.io.File
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JPanel

class AndroidToolWindowFactory : ToolWindowFactory {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val preferences = PropertiesComponent.getInstance(project)
        fun field(key: String, default: String = "") =
            JBTextField(preferences.getValue("rustAndroid.$key", default))

        val cargoDirectory = field("directory")
        val cargo = field("cargo", "cargo")
        val adb = field("adb", "adb")
        val serial = field("serial")
        val library = field("library")
        val activity = field("activity")
        val binary = field("binary", "android_cli")
        val arguments = field("arguments")
        val commandLine = JCheckBox("Run executable without an APK", preferences.getBoolean("rustAndroid.commandLine"))
        val debug = JCheckBox("Enable LLDB debugging", preferences.getBoolean("rustAndroid.debugExecutable"))
        val sampleApp = JCheckBox("Use bundled sample app", activity.text.isBlank())
        sampleApp.isSelected = preferences.getBoolean("rustAndroid.sampleApp", sampleApp.isSelected)
        val abi = ComboBox((listOf("Auto") + AndroidRunner.supportedAbis).toTypedArray())
        abi.selectedItem = preferences.getValue("rustAndroid.abi", "Auto")

        val output = JBTextArea().apply { isEditable = false }
        val run = JButton("Build, Deploy and Launch")
        val libraryFields = FormBuilder.createFormBuilder()
            .addLabeledComponent("Library filename", library)
            .addComponent(sampleApp)
            .addLabeledComponent("Debug activity component", activity)
            .panel
        val executableFields = FormBuilder.createFormBuilder()
            .addLabeledComponent("Cargo binary target", binary)
            .addLabeledComponent("Program arguments", arguments)
            .addComponent(debug)
            .panel

        fun updateMode() {
            executableFields.isVisible = commandLine.isSelected
            libraryFields.isVisible = !commandLine.isSelected
            activity.isEnabled = !sampleApp.isSelected
            run.text = when {
                !commandLine.isSelected -> "Build, Deploy and Launch"
                debug.isSelected -> "Build and Debug on Android"
                else -> "Build and Run on Android"
            }
        }
        commandLine.addActionListener {
            preferences.setValue("rustAndroid.commandLine", commandLine.isSelected)
            updateMode()
        }
        sampleApp.addActionListener { updateMode() }
        debug.addActionListener {
            preferences.setValue("rustAndroid.debugExecutable", debug.isSelected)
            updateMode()
        }
        updateMode()

        val form = FormBuilder.createFormBuilder()
            .addLabeledComponent("Cargo directory", cargoDirectory)
            .addLabeledComponent("Cargo executable", cargo)
            .addLabeledComponent("ADB executable", adb)
            .addLabeledComponent("Device serial (optional)", serial)
            .addLabeledComponent("Android ABI", abi)
            .addComponent(commandLine)
            .addComponent(executableFields)
            .addComponent(libraryFields)
            .addComponent(run)
            .panel
        val panel = JPanel(BorderLayout()).apply {
            add(form, BorderLayout.NORTH)
            add(JBScrollPane(output), BorderLayout.CENTER)
        }
        val content = ContentFactory.getInstance().createContent(panel, null, false)
        toolWindow.contentManager.addContent(content)
        val initialDirectory = cargoDirectory.text
        ReadAction.nonBlocking<String?> { findCargoDirectory(project, initialDirectory) }
            .inSmartMode(project)
            .expireWith(content)
            .finishOnUiThread(ModalityState.nonModal()) { detected ->
                if (cargoDirectory.text == initialDirectory) cargoDirectory.text = detected.orEmpty()
            }
            .submit(AppExecutorUtil.getAppExecutorService())

        fun append(text: String) {
            output.append(text)
            output.caretPosition = output.document.length
        }

        run.addActionListener {
            val values = mapOf(
                "directory" to cargoDirectory.text.trim(),
                "cargo" to cargo.text.trim(),
                "adb" to adb.text.trim(),
                "serial" to serial.text.trim(),
                "abi" to abi.selectedItem.toString(),
                "library" to library.text.trim(),
                "activity" to activity.text.trim(),
                "binary" to binary.text.trim(),
                "arguments" to arguments.text,
            )
            val settings = AndroidRunner.Settings(
                File(values.getValue("directory")),
                values.getValue("cargo"),
                values.getValue("adb"),
                values.getValue("serial"),
                values.getValue("abi").takeUnless { it == "Auto" }.orEmpty(),
                values.getValue("library"),
                if (sampleApp.isSelected) AndroidRunner.sampleActivity else values.getValue("activity"),
                if (commandLine.isSelected) values.getValue("binary") else null,
                ParametersList.parse(values.getValue("arguments")).toList(),
                debug = commandLine.isSelected && debug.isSelected,
            )
            values.forEach { (key, value) -> preferences.setValue("rustAndroid.$key", value) }
            preferences.setValue("rustAndroid.sampleApp", sampleApp.isSelected, activity.text.isBlank())
            output.text = ""
            run.isEnabled = false
            object : Task.Backgroundable(project, "Run Rust on Android", true) {
                override fun run(indicator: ProgressIndicator) {
                    AndroidRunner(settings, indicator, debuggerReady = { url, executable ->
                        ApplicationManager.getApplication().invokeLater {
                            if (project.isDisposed || indicator.isCanceled) return@invokeLater
                            try {
                                RustRoverDebugger.start(project, url, executable)
                                append("Opening RustRover's Debug window…\n")
                            } catch (error: Exception) {
                                append("Could not start Debug automatically. ${error.message.orEmpty()}\n")
                                append("Connect with Run → Edit Configurations → Remote Debug (LLDB) using the values above.\n")
                            }
                        }
                    }) { text ->
                        ApplicationManager.getApplication().invokeLater {
                            if (!project.isDisposed) append(text)
                        }
                    }.run()
                }

                override fun onThrowable(error: Throwable) {
                    append((error.message ?: error.javaClass.simpleName) + "\n")
                }

                override fun onCancel() {
                    append("Canceled.\n")
                }

                override fun onFinished() {
                    run.isEnabled = true
                }
            }.queue()
        }
    }
}
