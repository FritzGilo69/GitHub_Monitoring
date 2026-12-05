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
}
