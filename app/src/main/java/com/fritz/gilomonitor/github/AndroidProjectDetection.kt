package com.fritz.gilomonitor.github

object AndroidProjectDetection {
    private val moduleDirectoryNames = setOf(
        "app", "android", "androidapp", "mobile", "mobileapp"
    )

    fun isAndroidProject(rootEntries: List<GitHubContent>): Boolean {
        val names = rootEntries.map { it.name }
        val hasGradleWrapper = names.any { it == "gradlew" || it == "gradlew.bat" }
        val hasGradleRoot = names.any {
            it == "settings.gradle" || it == "settings.gradle.kts" ||
                it == "build.gradle" || it == "build.gradle.kts"
        }
        val hasAndroidModule = rootEntries.any { entry ->
            entry.type == "dir" && entry.name.lowercase() in moduleDirectoryNames
        }
        return hasGradleWrapper && hasGradleRoot && hasAndroidModule
    }
}
