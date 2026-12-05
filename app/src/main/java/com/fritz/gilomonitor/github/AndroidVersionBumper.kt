package com.fritz.gilomonitor.github

import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class VersionBumpResult(
    val updatedScript: String,
    val oldVersionCode: Int,
    val newVersionCode: Int,
    val oldVersionName: String?,
    val newVersionName: String?
)

sealed class RepoVersionBumpOutcome {
    data class Bumped(
        val filePath: String,
        val oldCode: Int,
        val newCode: Int,
        val oldName: String?,
        val newName: String?
    ) : RepoVersionBumpOutcome()

    data class Skipped(val reason: String) : RepoVersionBumpOutcome()
    data class PermissionDenied(val code: Int, val errorBody: String?) : RepoVersionBumpOutcome()
}

object AndroidVersionBumper {
    private val versionCodeRegex = Regex("""(?m)^(?!\s*(?://|/\*|\*)).*?(\bversionCode(?:\s*=\s*|\s+))(\d+)\b""")
    private val versionNameRegex = Regex("""(?m)^(?!\s*(?://|/\*|\*)).*?(\bversionName(?:\s*=\s*|\s+))(["'])([^"'\r\n]+)\2""")

    fun incrementVersionName(versionName: String): String {
        val trimmed = versionName.trim()
        val match = Regex("""^(.*?)(\d+)([^0-9]*)$""").matchEntire(trimmed) ?: return trimmed
        val prefix = match.groupValues[1]
        val number = match.groupValues[2].toIntOrNull() ?: return trimmed
        val suffix = match.groupValues[3]
        return "$prefix${number + 1}$suffix"
    }

    fun bumpGradleVersion(buildScript: String): VersionBumpResult? {
        val codeMatch = versionCodeRegex.find(buildScript) ?: return null
        val codeGroup = codeMatch.groups[2] ?: return null
        val oldCode = codeGroup.value.toIntOrNull() ?: return null
        val newCode = oldCode + 1

        var updated = buildScript.replaceRange(codeGroup.range, newCode.toString())

        var oldName: String? = null
        var newName: String? = null
        val nameMatch = versionNameRegex.find(updated)
        val nameGroup = nameMatch?.groups?.get(3)
        if (nameGroup != null) {
            val currentName = nameGroup.value
            val bumpedName = incrementVersionName(currentName)
            oldName = currentName
            newName = bumpedName
            updated = updated.replaceRange(nameGroup.range, bumpedName)
        }

        return VersionBumpResult(
            updatedScript = updated,
            oldVersionCode = oldCode,
            newVersionCode = newCode,
            oldVersionName = oldName,
            newVersionName = newName
        )
    }

    suspend fun bumpRepositoryVersionOnGitHub(
        api: GitHubApi,
        owner: String,
        repo: String,
        branch: String
    ): RepoVersionBumpOutcome {
        val candidateModules = mutableListOf<String>()
        for (settingsFile in listOf("settings.gradle.kts", "settings.gradle")) {
            val settingsResponse = try {
                api.fileContent(owner, repo, settingsFile, branch)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            val decoded = decodeContent(settingsResponse?.content, settingsResponse?.encoding)
            if (!decoded.isNullOrBlank()) {
                candidateModules += AndroidProjectDetection.includedModulePaths(decoded).take(12)
                break
            }
        }
        if ("app" !in candidateModules) candidateModules.add(0, "app")
        val scriptPaths = candidateModules.distinct().flatMap { module ->
            listOf("$module/build.gradle.kts", "$module/build.gradle")
        } + listOf("build.gradle.kts", "build.gradle")

        for (path in scriptPaths) {
                val fileResponse = try {
                    api.fileContent(owner, repo, Uri.encode(path, "/"), branch)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (http: retrofit2.HttpException) {
                    if (http.code() == 401 || http.code() == 403) {
                        return RepoVersionBumpOutcome.PermissionDenied(http.code(), http.response()?.errorBody()?.string())
                    }
                    null
                } catch (_: Exception) {
                    null
                } ?: continue

                val script = decodeContent(fileResponse.content, fileResponse.encoding) ?: continue
                if (!AndroidProjectDetection.hasAndroidApplicationPlugin(script) && !path.startsWith("app/")) continue
                val bumped = bumpGradleVersion(script) ?: continue
                val sha = fileResponse.sha ?: continue
                val encoded = Base64.encodeToString(bumped.updatedScript.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                val label = bumped.newVersionName?.let { "$it (${bumped.newVersionCode})" } ?: "${bumped.newVersionCode}"
                val writeResponse = api.createOrUpdateFile(
                    owner,
                    repo,
                    Uri.encode(path, "/"),
                    RepositoryFileWriteRequest(
                        message = "Bump app version to $label",
                        content = encoded,
                        branch = branch,
                        sha = sha
                    )
                )
                withContext(Dispatchers.IO) { writeResponse.body()?.close() }
                if (!writeResponse.isSuccessful) {
                    val err = withContext(Dispatchers.IO) { writeResponse.errorBody()?.string() }
                    return if (writeResponse.code() == 401 || writeResponse.code() == 403) {
                        RepoVersionBumpOutcome.PermissionDenied(writeResponse.code(), err)
                    } else {
                        RepoVersionBumpOutcome.Skipped("Could not push version bump (HTTP ${writeResponse.code()})")
                    }
                }
                return RepoVersionBumpOutcome.Bumped(
                    filePath = path,
                    oldCode = bumped.oldVersionCode,
                    newCode = bumped.newVersionCode,
                    oldName = bumped.oldVersionName,
                    newName = bumped.newVersionName
                )
        }
        return RepoVersionBumpOutcome.Skipped("No static versionCode found in Android Gradle script.")
    }

    private fun decodeContent(content: String?, encoding: String?): String? {
        if (content.isNullOrBlank()) return null
        return if (encoding.equals("base64", ignoreCase = true)) {
            runCatching { Base64.decode(content, Base64.DEFAULT).toString(Charsets.UTF_8) }.getOrNull()
        } else content
    }
}
