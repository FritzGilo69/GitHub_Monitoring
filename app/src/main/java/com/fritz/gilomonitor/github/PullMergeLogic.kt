package com.fritz.gilomonitor.github

data class DiffSummaryStats(
    val fileCount: Int,
    val addedFiles: Int,
    val modifiedFiles: Int,
    val removedFiles: Int,
    val totalAdditions: Int,
    val totalDeletions: Int
)

data class BranchAheadSummary(
    val branchName: String,
    val aheadBy: Int,
    val behindBy: Int,
    val changedFileCount: Int,
    val latestCommitMessage: String?
)

object PullMergeLogic {
    fun buildDefaultMergeCommitMessage(headBranch: String, baseBranch: String): String {
        val cleanHead = headBranch.trim().ifBlank { "feature" }
        val cleanBase = baseBranch.trim().ifBlank { "main" }
        return "Merge branch '$cleanHead' into $cleanBase"
    }

    /** A merge is allowed only after the current branch pair was compared successfully. */
    fun hasCommitsToMerge(compare: CompareResponse?): Boolean =
        compare?.ahead_by?.let { it > 0 } == true

    fun pickDefaultMergeSourceBranch(
        currentBranch: String,
        defaultBranch: String,
        branches: List<BranchInfo>
    ): String {
        if (currentBranch.isNotBlank() && currentBranch != defaultBranch) return currentBranch
        val other = branches.firstOrNull { it.name.isNotBlank() && it.name != defaultBranch }
        if (other != null) return other.name
        return currentBranch.ifBlank { defaultBranch.ifBlank { "main" } }
    }

    fun pickDefaultMergeTargetBranch(
        currentBranch: String,
        defaultBranch: String,
        sourceBranch: String,
        branches: List<BranchInfo>
    ): String {
        if (defaultBranch.isNotBlank() && defaultBranch != sourceBranch) return defaultBranch
        if (currentBranch.isNotBlank() && currentBranch != sourceBranch) return currentBranch
        return branches.firstOrNull { it.name.isNotBlank() && it.name != sourceBranch }?.name
            ?: defaultBranch.ifBlank { "main" }
    }

    fun summarizeDiffStats(files: List<CompareFile>): DiffSummaryStats {
        var added = 0
        var modified = 0
        var removed = 0
        var totalAdd = 0
        var totalDel = 0
        files.forEach { file ->
            when (file.status?.lowercase()) {
                "added" -> added++
                "removed", "deleted" -> removed++
                else -> modified++
            }
            totalAdd += file.additions
            totalDel += file.deletions
        }
        return DiffSummaryStats(
            fileCount = files.size,
            addedFiles = added,
            modifiedFiles = modified,
            removedFiles = removed,
            totalAdditions = totalAdd,
            totalDeletions = totalDel
        )
    }

    /** Returns (statusKey, humanMessage) summarizing CI check runs before pull/merge. */
    fun summarizeCheckRuns(checks: List<CheckRunInfo>): Pair<String, String> {
        if (checks.isEmpty()) return "NONE" to "No CI check runs reported on this commit."
        val failed = checks.count { it.conclusion in setOf("failure", "timed_out", "action_required", "cancelled") }
        val running = checks.count { it.status != "completed" }
        val passed = checks.count { it.conclusion in setOf("success", "neutral", "skipped") }
        return when {
            failed > 0 -> "FAILED" to "$failed of ${checks.size} check(s) failed ($passed passed)."
            running > 0 -> "BUILDING" to "$running check(s) still running ($passed finished)."
            else -> "PASSED" to "All $passed CI check(s) passed."
        }
    }
}
