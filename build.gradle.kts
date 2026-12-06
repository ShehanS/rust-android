import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.intellij.platform")
    id("org.jetbrains.changelog")
}

dependencies {
    testImplementation("junit:junit:4.13.2")

    // IntelliJ Platform Gradle Plugin Dependencies Extension - read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-dependencies-extension.html
    intellijPlatform {
        val rustRoverPath = providers.gradleProperty("rustRoverPath").orNull
        if (rustRoverPath == null) {
            rustRover("2026.3")
        } else {
            local(rustRoverPath)
        }
        testBundledPlugin("com.intellij.xml")
        testFramework(TestFrameworkType.Platform)
    }
}

kotlin {
    jvmToolchain(25)
}

intellijPlatform {
    pluginVerification {
        ides {
            create(IntelliJPlatformType.RustRover, "2026.3")
        }
    }
}
