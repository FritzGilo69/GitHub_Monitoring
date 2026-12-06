package com.fritz.gilomonitor.data

import android.content.Context
import java.io.File

object RepositoryStore {
    private const val PREFS = "gitmon_repositories"
    private const val ARTIFACT_DOWNLOADS_PREFS = "gitmon_artifact_downloads"

    internal fun isRepositoryCacheKey(key: String, fullName: String): Boolean {
        val separator = key.indexOf(':')
        if (separator <= 0) return false
        val rest = key.substring(separator + 1)
        return rest.equals(fullName, ignoreCase = true) ||
            (rest.length > fullName.length &&
                rest.startsWith(fullName, ignoreCase = true) &&
                rest[fullName.length] == ':')
    }

    /**
     * Accepts owner/repo, HTTPS GitHub URLs (including /tree or /blob links),
     * www.github.com URLs, and git@github.com:owner/repo.git clone URLs.
     */
    fun normalize(raw: String): String? {
        var value = raw.trim()
        if (value.isEmpty()) return null

        value = value.substringBefore('#').substringBefore('?').trimEnd('/')
        value = when {
            value.startsWith("git@github.com:", ignoreCase = true) ->
                value.substringAfter(':')
            value.startsWith("https://github.com/", ignoreCase = true) ->
                value.substringAfter("github.com/", missingDelimiterValue = "")
            value.startsWith("http://github.com/", ignoreCase = true) ->
                value.substringAfter("github.com/", missingDelimiterValue = "")
            value.startsWith("https://www.github.com/", ignoreCase = true) ->
                value.substringAfter("www.github.com/", missingDelimiterValue = "")
            value.startsWith("http://www.github.com/", ignoreCase = true) ->
                value.substringAfter("www.github.com/", missingDelimiterValue = "")
            value.startsWith("github.com/", ignoreCase = true) ->
                value.substringAfter("github.com/", missingDelimiterValue = "")
            else -> value
        }

        val segments = value.split('/').filter { it.isNotBlank() }
        if (segments.size < 2) return null
        val owner = segments[0]
        val repository = segments[1].removeSuffix(".git")
        val validSegment = Regex("[A-Za-z0-9_.-]{1,100}")
        if (!validSegment.matches(owner) || !validSegment.matches(repository) ||
            owner == "." || owner == ".." || repository == "." || repository == "..") return null
        return "$owner/$repository"
    }

    fun all(context: Context): List<String> = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getStringSet("names", emptySet()).orEmpty().toList().sorted()

    fun add(context: Context, raw: String): Boolean {
        val value = normalize(raw) ?: return false
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val names = prefs.getStringSet("names", emptySet()).orEmpty().toMutableSet()
        if (names.any { it.equals(value, true) }) return false
        names.add(value)
        prefs.edit().putStringSet("names", names).apply()
        return true
    }

    fun remove(context: Context, fullName: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val localPath = prefs.getString("local_repo_path:$fullName", null)
        if (!localPath.isNullOrBlank()) {
            runCatching { File(localPath).deleteRecursively() }
        }
        val safeRepo = fullName.replace('/', '_').replace(Regex("""[^A-Za-z0-9._-]"""), "_")
        if (safeRepo.isNotBlank()) {
            val baseReposDir = File(
                context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir,
                "repos/$safeRepo"
            )
            runCatching { baseReposDir.deleteRecursively() }
            runCatching { File(File(context.filesDir, "repo_icons"), "$safeRepo.png").delete() }
        }
        val names = prefs.getStringSet("names", emptySet()).orEmpty().toMutableSet()
        names.removeAll { it.equals(fullName, true) }
        val editor = prefs.edit().putStringSet("names", names)
        prefs.all.keys.filter { isRepositoryCacheKey(it, fullName) }.forEach(editor::remove)
        editor.apply()

        val artifactPrefs = context.getSharedPreferences(ARTIFACT_DOWNLOADS_PREFS, Context.MODE_PRIVATE)
        val artifactEditor = artifactPrefs.edit()
        artifactPrefs.all.entries
            .filter { isRepositoryCacheKey(it.key, fullName) }
            .forEach { (key, value) ->
                (value as? String)?.let { path -> runCatching { File(path).delete() } }
                artifactEditor.remove(key)
            }
        artifactEditor.apply()
    }

    fun state(context: Context, fullName: String): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("state:$fullName", "NO_RECENT_BUILDS") ?: "NO_RECENT_BUILDS"
}
