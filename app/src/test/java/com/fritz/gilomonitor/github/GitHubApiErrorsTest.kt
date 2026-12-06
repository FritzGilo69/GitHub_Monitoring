package com.fritz.gilomonitor.github

import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubApiErrorsTest {
    @Test fun dispatch403KeepsGithubReasonAndListsRequiredAccess() {
        val message = githubWorkflowHttpError(
            operation = "dispatching the workflow",
            code = 403,
            responseBody = """{"message":"Resource not accessible by personal access token","documentation_url":"https://docs.github.com/rest"}"""
        )

        assertTrue(message.contains("Resource not accessible by personal access token"))
        assertTrue(message.contains("Actions: Read and write"))
        assertTrue(message.contains("classic PAT"))
        assertTrue(message.contains("https://docs.github.com/rest"))
    }

    @Test fun workflowFile403AddsWorkflowWritePermission() {
        val message = githubWorkflowHttpError("writing the workflow file", 403, null)

        assertTrue(message.contains("Workflows: write"))
        assertTrue(message.contains("Contents: write"))
    }

    @Test fun identifiesCommonGithubTokenFormats() {
        assertTrue(githubWorkflowTokenType("github_pat_example").contains("fine-grained"))
        assertTrue(githubWorkflowTokenType("ghp_example").contains("classic"))
    }

    @Test fun gitWriteAndVisibility403MentionRelevantPermissions() {
        val pushMsg = githubWorkflowHttpError("pushing file changes", 403, null)
        assertTrue(pushMsg.contains("Contents: Read and write"))

        val visibilityMsg = githubWorkflowHttpError("changing repository visibility", 403, null)
        assertTrue(visibilityMsg.contains("Administration: Read and write"))
        assertTrue(visibilityMsg.contains("forked public repositories"))
    }

    @Test fun conflict409AndValidation422ExplainEmptyRepoOrBranchIssue() {
        val emptyMsg = githubWorkflowHttpError("creating branch", 409, """{"message":"Git Repository is empty."}""")
        assertTrue(emptyMsg.contains("HTTP 409"))
        assertTrue(emptyMsg.contains("Push or upload a file first"))

        val invalidMsg = githubWorkflowHttpError("creating branch", 422, """{"message":"Reference already exists"}""")
        assertTrue(invalidMsg.contains("HTTP 422"))
        assertTrue(invalidMsg.contains("already exists"))

        val mergeConflictMsg = githubWorkflowHttpError("merging 'ai-branch' into 'main'", 409, """{"message":"Merge conflict"}""")
        assertTrue(mergeConflictMsg.contains("HTTP 409"))
        assertTrue(mergeConflictMsg.contains("merge conflict"))
    }
}
