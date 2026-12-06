package com.fritz.gilomonitor.github

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PullMergeLogicTest {
    @Test fun picksSensibleMergeSourceAndTargetBranches() {
        val branches = listOf(
            BranchInfo("main", BranchCommit("111")),
            BranchInfo("ai/fix-login", BranchCommit("222")),
            BranchInfo("dev", BranchCommit("333"))
        )
        assertEquals("ai/fix-login", PullMergeLogic.pickDefaultMergeSourceBranch("main", "main", branches))
        assertEquals("dev", PullMergeLogic.pickDefaultMergeSourceBranch("dev", "main", branches))
        assertEquals("main", PullMergeLogic.pickDefaultMergeTargetBranch("dev", "main", "dev", branches))
        assertEquals("Merge branch 'ai/fix-login' into main", PullMergeLogic.buildDefaultMergeCommitMessage("ai/fix-login", "main"))
    }

    @Test fun mergeRequiresAConfirmedComparisonWithCommitsAhead() {
        assertTrue(!PullMergeLogic.hasCommitsToMerge(null))
        assertTrue(!PullMergeLogic.hasCommitsToMerge(CompareResponse(status = "identical", ahead_by = 0)))
        assertTrue(PullMergeLogic.hasCommitsToMerge(CompareResponse(status = "ahead", ahead_by = 2)))
    }

    @Test fun summarizesDiffStatsAndCheckRunsAccurately() {
        val files = listOf(
            CompareFile("A.kt", "added", additions = 40, deletions = 0),
            CompareFile("B.kt", "modified", additions = 12, deletions = 5),
            CompareFile("C.kt", "removed", additions = 0, deletions = 20)
        )
        val stats = PullMergeLogic.summarizeDiffStats(files)
        assertEquals(3, stats.fileCount)
        assertEquals(1, stats.addedFiles)
        assertEquals(1, stats.modifiedFiles)
        assertEquals(1, stats.removedFiles)
        assertEquals(52, stats.totalAdditions)
        assertEquals(25, stats.totalDeletions)

        val (failedKey, failedMsg) = PullMergeLogic.summarizeCheckRuns(
            listOf(
                CheckRunInfo(1L, "Build", "completed", "success", null, null, null),
                CheckRunInfo(2L, "Test", "completed", "failure", null, null, null)
            )
        )
        assertEquals("FAILED", failedKey)
        assertTrue(failedMsg.contains("1 of 2"))

        val (passedKey, _) = PullMergeLogic.summarizeCheckRuns(
            listOf(CheckRunInfo(1L, "Build", "completed", "success", null, null, null))
        )
        assertEquals("PASSED", passedKey)
    }
}
