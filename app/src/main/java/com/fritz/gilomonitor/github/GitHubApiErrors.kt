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
    val isWorkflowOp = operation.contains("workflow", ignoreCase = true) ||
        operation.contains("build", ignoreCase = true)
    val isVisibilityOp = operation.contains("visibility", ignoreCase = true) ||
        operation.contains("private", ignoreCase = true)
    val isGitWriteOp = operation.contains("branch", ignoreCase = true) ||
        operation.contains("file", ignoreCase = true) ||
        operation.contains("push", ignoreCase = true) ||
        operation.contains("upload", ignoreCase = true) ||
        operation.contains("fork", ignoreCase = true) ||
        operation.contains("pull request", ignoreCase = true) ||
        operation.contains("merg", ignoreCase = true) ||
        operation.contains("version", ignoreCase = true)
    return when (code) {
        401 -> "GitHub rejected $operation (HTTP 401). The saved token is invalid, expired, or revoked. Reconnect GitHub with a valid token."
        403 -> buildString {
            append("GitHub denied $operation (HTTP 403)")
            append(reason)
            append(".\n\n")
            when {
                isVisibilityOp -> {
                    append("For a fine-grained PAT, grant Administration: Read and write on this repository. ")
                    append("For a classic PAT, grant the repo scope. Note that forked public repositories cannot be changed to private on GitHub.")
                }
                isGitWriteOp && !isWorkflowOp -> {
                    append("For a fine-grained PAT, grant Contents: Read and write (and Pull requests: Read and write for PRs). ")
                    append("For a classic PAT, grant the repo scope (plus 'workflow' if editing .github/workflows files).")
                }
                else -> {
                    append("For a fine-grained PAT, select this repository and grant Actions: Read and write. ")
                    append("For a classic PAT, grant the repo scope. A token that only reads Actions cannot start a workflow.")
                }
            }
            if (operation.contains("workflow file", ignoreCase = true)) {
                append(" Updating a workflow file also requires Workflows: write (and Contents: write for the repository file API).")
            }
            append("\n\nIf those permissions are already present, check repository branch protection rules or organization policies.")
            details.documentationUrl?.let { append("\n\nGitHub details: $it") }
        }
        404 -> "GitHub returned HTTP 404 while $operation$reason. Verify the repository, selected branch, and that your token has access."
        409 -> buildString {
            append("GitHub reported a conflict while $operation (HTTP 409)")
            append(reason)
            append(".")
            when {
                details.message?.contains("empty", ignoreCase = true) == true -> {
                    append(" Push or upload a file first so the repository has an initial commit and branch.")
                }
                operation.contains("merg", ignoreCase = true) -> {
                    append(" Both branches changed the same lines in one or more files. Open on GitHub or create a Pull Request to resolve the merge conflict.")
                }
                else -> {
                    append(" Another commit may have updated the file or branch — refresh and try again.")
                }
            }
        }
        422 -> buildString {
            append("GitHub could not apply $operation (HTTP 422)")
            append(reason)
            append(".")
            if (isGitWriteOp) {
                append(" Check whether the branch name already exists, is protected, or points to an invalid source branch.")
            }
        }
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
