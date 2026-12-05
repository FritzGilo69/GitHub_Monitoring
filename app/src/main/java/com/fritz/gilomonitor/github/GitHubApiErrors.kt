package com.fritz.gilomonitor.github

private data class GitHubErrorDetails(
    val message: String?,
    val documentationUrl: String?
)

private fun parseGitHubError(responseBody: String?): GitHubErrorDetails {
    if (responseBody.isNullOrBlank()) return GitHubErrorDetails(null, null)
    fun value(key: String): String? = Regex("\\\"$key\\\"\\s*:\\s*\\\"((?:\\\\.|[^\\\"\\\\])*)\\\"")
        .find(responseBody)?.groupValues?.getOrNull(1)
        ?.replace("\\\\\"", "\\\"")
        ?.replace("\\\\\\\\", "\\\\")
        ?.takeIf { it.isNotBlank() }
    return GitHubErrorDetails(
        message = value("message"),
        documentationUrl = value("documentation_url")
    )
}

/**
 * Turns GitHub's often terse workflow errors into a useful action-specific message.
 * GitHub returns 403 for both missing token permissions and repository-level Actions
 * policy restrictions, so the response message is kept when it is available.
 */
fun githubWorkflowHttpError(operation: String, code: Int, responseBody: String?): String {
    val details = parseGitHubError(responseBody)
    val reason = details.message?.let { ": $it" }.orEmpty()
    return when (code) {
        401 -> "GitHub rejected $operation (HTTP 401). The saved token is invalid, expired, or revoked. Reconnect GitHub with a valid token."
        403 -> buildString {
            append("GitHub denied $operation (HTTP 403)")
            append(reason)
            append(".\n\n")
            append("For a fine-grained PAT, select this repository and grant Actions: Read and write. ")
            append("For a classic PAT, grant the repo scope. A token that only reads Actions cannot start a workflow.")
            if (operation.contains("workflow file", ignoreCase = true)) {
                append(" Updating a workflow file also requires Workflows: write (and Contents: write for the repository file API).")
            }
            append("\n\nIf those permissions are already present, check that Actions is enabled for the repository and that organization SSO or repository policies are not blocking the token.")
            details.documentationUrl?.let { append("\n\nGitHub details: $it") }
        }
        404 -> "GitHub returned HTTP 404 while $operation. Verify the repository, workflow, and selected branch, and make sure the token can access this repository."
        else -> buildString {
            append("GitHub rejected $operation (HTTP $code)")
            append(reason)
            append(".")
            details.documentationUrl?.let { append("\n\nGitHub details: $it") }
        }
    }
}

fun githubWorkflowTokenType(token: String?): String = when {
    token.orEmpty().startsWith("github_pat_") -> "fine-grained PAT"
    token.orEmpty().startsWith("ghp_") -> "classic PAT"
    token.orEmpty().startsWith("gho_") -> "OAuth token"
    else -> "GitHub token"
}
