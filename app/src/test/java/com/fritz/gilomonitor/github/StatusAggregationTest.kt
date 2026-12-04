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
    }
    @Test fun authAndSyncErrorsRemainDistinct() {
        assertEquals("Authentication required", aggregateTileStatus(emptyList(), authRequired = true))
        assertEquals("Sync issue", aggregateTileStatus(emptyList(), syncErrors = 1))
    }
}
