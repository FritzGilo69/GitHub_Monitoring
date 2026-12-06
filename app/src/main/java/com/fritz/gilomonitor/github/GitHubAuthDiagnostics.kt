package com.fritz.gilomonitor.github

import retrofit2.HttpException
import kotlinx.coroutines.CancellationException

data class GitHubAuthDiagnostics(
    val valid: Boolean,
    val login: String?,
    val scopes: List<String>,
    val acceptedScopes: List<String>,
    val rateLimitRemaining: String?,
    val message: String
)

suspend fun inspectGitHubToken(api: GitHubApi): GitHubAuthDiagnostics {
    return try {
        val response = api.authenticatedUser()
        val headers = response.headers()
        if (!response.isSuccessful) {
            response.errorBody()?.close()
            GitHubAuthDiagnostics(
                valid = false,
                login = null,
                scopes = emptyList(),
                acceptedScopes = emptyList(),
                rateLimitRemaining = headers["X-RateLimit-Remaining"],
                message = when (response.code()) {
                    401 -> "GitHub rejected this token. It may be expired, revoked, or incorrect."
                    403 -> "GitHub denied account access. Check organization policy and token permissions."
                    else -> "GitHub token validation failed (HTTP ${response.code()})."
                }
            )
        } else {
            val body = response.body()?.string().orEmpty()
                        val login = Regex(""""login"\s*:\s*"([^"]+)"""")
                .find(body)?.groupValues?.getOrNull(1)
            val scopes = headers["X-OAuth-Scopes"].orEmpty()
                .split(',').map(String::trim).filter(String::isNotEmpty)
            val accepted = headers["X-Accepted-OAuth-Scopes"].orEmpty()
                .split(',').map(String::trim).filter(String::isNotEmpty)
            GitHubAuthDiagnostics(
                valid = true,
                login = login,
                scopes = scopes,
                acceptedScopes = accepted,
                rateLimitRemaining = headers["X-RateLimit-Remaining"],
                message = when {
                    scopes.isEmpty() ->
                        "Token is valid. Fine-grained token permissions are not exposed here; Build APK requires Actions: Read and write (or use a Classic PAT with 'repo' + 'workflow' scopes for personal use)."
                    "repo" !in scopes ->
                        "Token is valid, but lacks the 'repo' scope (reported: ${scopes.joinToString()}). Build APK will return HTTP 403 unless you add the 'repo' scope."
                    "workflow" !in scopes ->
                        "Token is valid with 'repo' scope (Build APK works). Note: creating new workflow files also requires the 'workflow' scope."
                    else ->
                        "Token is valid with full build permissions (${scopes.joinToString()})."
                }
            )
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: HttpException) {
        GitHubAuthDiagnostics(false, null, emptyList(), emptyList(), null,
            "GitHub token validation failed (HTTP ${e.code()}).")
    } catch (e: Exception) {
        GitHubAuthDiagnostics(false, null, emptyList(), emptyList(), null,
            "Could not reach GitHub to validate the token: ${e.message ?: "network error"}.")
    }
}
