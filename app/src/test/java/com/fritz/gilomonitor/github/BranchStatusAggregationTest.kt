package com.fritz.gilomonitor.github

import org.junit.Assert.assertEquals
import org.junit.Test

class BranchStatusAggregationTest {
    @Test fun failureOnAnyBranchFailsRepository() {
        assertEquals("FAILED", aggregateBranchStatus(listOf("PASSED", "FAILED", "BUILDING")))
    }
    @Test fun buildInProgressIsNotReportedAsPassing() {
        assertEquals("BUILDING", aggregateBranchStatus(listOf("PASSED", "BUILDING")))
    }
    @Test fun everyBranchMustPassForHealthyRepository() {
        assertEquals("PASSED", aggregateBranchStatus(listOf("PASSED", "PASSED")))
        assertEquals("PASSED", aggregateBranchStatus(listOf("PASSED", "NO_RECENT_BUILDS")))
        assertEquals("UNKNOWN", aggregateBranchStatus(listOf("PASSED", "UNKNOWN")))
    }
    @Test fun operationalProblemsRemainVisible() {
        assertEquals("RATE_LIMITED", aggregateBranchStatus(listOf("PASSED", "RATE_LIMITED")))
        assertEquals("PERMISSION_DENIED", aggregateBranchStatus(listOf("PASSED", "PERMISSION_DENIED")))
        assertEquals("SYNC_ERROR", aggregateBranchStatus(listOf("PASSED", "OFFLINE")))
    }
    @Test fun noBuildsAreExplicit() {
        assertEquals("NO_RECENT_BUILDS", aggregateBranchStatus(emptyList()))
        assertEquals("NO_RECENT_BUILDS", aggregateBranchStatus(listOf("NO_RECENT_BUILDS")))
    }
}