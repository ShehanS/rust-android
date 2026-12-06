package com.github.shehans.rustandroid.services

import com.intellij.execution.ExecutorRegistry
import com.intellij.execution.ProgramRunnerUtil
import com.intellij.execution.RunManager
import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.openapi.project.Project
import org.jdom.Element
import java.io.File

internal object RustRoverDebugger {
    fun start(project: Project, url: String, executable: File) {
        val settings = createConfiguration(project, url, executable)
        val executor = checkNotNull(ExecutorRegistry.getInstance().getExecutorById("Debug")) {
            "RustRover's Debug executor is unavailable."
        }
        ProgramRunnerUtil.executeConfiguration(settings, executor)
    }

    fun createConfiguration(project: Project, url: String, executable: File): RunnerAndConfigurationSettings {
        val type = ConfigurationTypeUtil.findConfigurationType("RsRemoteRunConfiguration")
        val factory = checkNotNull(type?.configurationFactories?.singleOrNull()) {
            "RustRover's Remote Debug configuration is unavailable."
        }
        val settings = RunManager.getInstance(project).createConfiguration("Debug ${executable.name} on Android", factory)
        // Use the same settings format as RustRover's Remote Debug configuration editor.
        settings.configuration.readExternal(
            Element("configuration")
                .setAttribute("debuggerKind", "LLDB")
                .setAttribute("remoteCommand", url)
                .setAttribute("symbolFile", executable.invariantSeparatorsPath),
        )
        settings.configuration.checkConfiguration()
        return settings
    }
}
