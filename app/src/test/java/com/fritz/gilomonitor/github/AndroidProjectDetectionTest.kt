package com.fritz.gilomonitor.github

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidProjectDetectionTest {
    private fun entry(name: String, type: String = "file") = GitHubContent(
        name = name, path = name, type = type, size = 0,
        html_url = null, download_url = null, git_url = null
    )

    @Test fun detectsStandardAppModule() {
        assertTrue(AndroidProjectDetection.isAndroidProject(listOf(
            entry("gradlew"), entry("settings.gradle.kts"), entry("build.gradle.kts"),
            entry("app", "dir")
        )))
    }

    @Test fun detectsAlternativeAndroidModuleNames() {
        assertTrue(AndroidProjectDetection.isAndroidProject(listOf(
            entry("gradlew"), entry("settings.gradle"), entry("androidApp", "dir")
        )))
        assertTrue(AndroidProjectDetection.isAndroidProject(listOf(
            entry("gradlew.bat"), entry("build.gradle"), entry("mobile", "dir")
        )))
    }

    @Test fun acceptsAndroidProjectsWithoutAWrapper() {
        assertTrue(AndroidProjectDetection.isAndroidProject(listOf(
            entry("settings.gradle"), entry("build.gradle"), entry("app", "dir")
        )))
    }

    @Test fun rejectsProjectsWithoutGradleRootOrAndroidModule() {
        assertFalse(AndroidProjectDetection.isAndroidProject(listOf(
            entry("README.md"), entry("app", "dir")
        )))
        assertFalse(AndroidProjectDetection.isAndroidProject(listOf(
            entry("gradlew"), entry("settings.gradle"), entry("server", "dir")
        )))
    }
    @Test fun detectsArbitraryGradleModuleNamesFromSettings() {
        val modules = AndroidProjectDetection.includedModulePaths(
            """pluginManagement { repositories { google() } }
                include(":client", ":features:mobileShell")"""
        )
        assertTrue(modules.contains("client"))
        assertTrue(modules.contains("features/mobileShell"))
    }

    @Test fun recognizesAndroidApplicationPluginDeclarations() {
        assertTrue(AndroidProjectDetection.hasAndroidApplicationPlugin(
            """plugins { id("com.android.application") version "8.9.2" }"""
        ))
        assertTrue(AndroidProjectDetection.hasAndroidApplicationPlugin(
            """plugins { alias(libs.plugins.android.application) }"""
        ))
        assertFalse(AndroidProjectDetection.hasAndroidApplicationPlugin(
            """plugins { id("com.android.library") }"""
        ))
    }

}
