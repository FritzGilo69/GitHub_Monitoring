package com.fritz.gilomonitor.github

import android.util.Base64
import kotlinx.coroutines.CancellationException

object AndroidProjectDetection {
    private val moduleDirectoryNames = setOf("app", "android", "androidapp", "mobile", "mobileapp")

    fun isAndroidProject(rootEntries: List<GitHubContent>): Boolean {
        val names = rootEntries.map { it.name }
        val hasGradleRoot = names.any {
            it == "settings.gradle" || it == "settings.gradle.kts" ||
                it == "build.gradle" || it == "build.gradle.kts"
        }
        val hasAndroidModule = rootEntries.any { entry ->
            entry.type == "dir" && entry.name.lowercase() in moduleDirectoryNames
        }
        // A wrapper is strongly preferred, but its absence should not hide a
        // valid Android project. The generated GitHub Actions workflow can use
        // the runner's Gradle installation when a wrapper is unavailable.
        return hasGradleRoot && hasAndroidModule
    }

    fun includedModulePaths(settingsScript: String): List<String> =
        Regex("""["'](:[A-Za-z0-9_.:-]+)["']""")
            .findAll(settingsScript)
            .map { it.groupValues[1].trimStart(':').replace(':', '/') }
            .filter { it.isNotBlank() && !it.startsWith("../") }
            .distinct()
            .toList()

    fun hasAndroidApplicationPlugin(buildScript: String): Boolean {
        val normalized = buildScript.replace(" ", "").replace("\n", "")
        return normalized.contains("com.android.application") ||
            Regex("""alias\(libs\.plugins\.[A-Za-z0-9_.]*android[A-Za-z0-9_.]*application[A-Za-z0-9_.]*\)""",
                RegexOption.IGNORE_CASE).containsMatchIn(normalized)
    }

    suspend fun detect(
        api: GitHubApi,
        owner: String,
        repository: String,
        branch: String,
        rootEntries: List<GitHubContent>
    ): Boolean {
        val settingsPath = listOf("settings.gradle.kts", "settings.gradle")
            .firstOrNull { name -> rootEntries.any { it.name == name } }
            ?: return isAndroidProject(rootEntries)

        val settingsResponse = fetchFileOrNull(api, owner, repository, settingsPath, branch)
            ?: return isAndroidProject(rootEntries)
        val settings = decode(settingsResponse.content, settingsResponse.encoding)
            ?: return isAndroidProject(rootEntries)
        val modules = includedModulePaths(settings).take(12)
        if (modules.isEmpty()) return isAndroidProject(rootEntries)

        for (module in modules) {
            for (fileName in listOf("build.gradle.kts", "build.gradle")) {
                val response = fetchFileOrNull(api, owner, repository, "$module/$fileName", branch) ?: continue
                val script = decode(response.content, response.encoding) ?: continue
                if (hasAndroidApplicationPlugin(script)) return true
            }
        }
        return false
    }

    private suspend fun fetchFileOrNull(
        api: GitHubApi, owner: String, repository: String, path: String, branch: String
    ): RepositoryFileResponse? = try {
        api.fileContent(owner, repository, path, branch)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private fun decode(content: String?, encoding: String?): String? {
        if (content.isNullOrBlank()) return null
        return if (encoding.equals("base64", ignoreCase = true)) {
            runCatching { Base64.decode(content, Base64.DEFAULT).toString(Charsets.UTF_8) }.getOrNull()
        } else content
    }
}
