package com.fritz.gilomonitor.github

import org.junit.Assert.assertEquals
import org.junit.Test

class StatusAggregationTest {
    @Test fun runningAndFailureAreBothVisible() {
        assertEquals("Building + failed", aggregateTileStatus(listOf("BUILDING", "FAILED")))
    }
    @Test fun runningHasPriorityWhenNoFailureExists() {
        assertEquals("Building", aggregateTileStatus(listOf("BUILDING", "PASSED")))
    }
    @Test fun failuresBeatCancellationAndSuccess() {
        assertEquals("Build failed", aggregateTileStatus(listOf("FAILED", "CANCELLED", "PASSED")))
    }
    @Test fun neutralAndSkippedAreRepresentedAsPassedByNormalizer() {
        assertEquals("All passed", aggregateTileStatus(listOf("PASSED", "PASSED")))
        assertEquals("All passed", aggregateTileStatus(listOf("PASSED", "NO_RECENT_BUILDS")))
    }
    @Test fun authRateLimitPermissionAndSyncErrorsRemainDistinct() {
        assertEquals("Authentication required", aggregateTileStatus(emptyList(), authRequired = true))
        assertEquals("Rate limited", aggregateTileStatus(emptyList(), rateLimited = true))
        assertEquals("Permission denied", aggregateTileStatus(listOf("PERMISSION_DENIED")))
        assertEquals("Sync issue", aggregateTileStatus(emptyList(), syncErrors = 1))
    }
}
