package com.fritz.gilomonitor.github

import org.junit.Assert.assertEquals
import org.junit.Test

class WorkflowStateTest {
    @Test fun activeStatesAreBuilding() {
        listOf("queued", "requested", "waiting", "pending", "in_progress").forEach {
            assertEquals(BuildState.BUILDING, normalizeState(it, null))
        }
    }
    @Test fun completedConclusionsAreDistinct() {
        assertEquals(BuildState.PASSED, normalizeState("completed", "success"))
        assertEquals(BuildState.FAILED, normalizeState("completed", "failure"))
        assertEquals(BuildState.CANCELLED, normalizeState("completed", "cancelled"))
        assertEquals(BuildState.PASSED, normalizeState("completed", "skipped"))
        assertEquals(BuildState.PASSED, normalizeState("completed", "neutral"))
    }
    @Test fun unknownIsNotFailure() {
        assertEquals(BuildState.UNKNOWN, normalizeState("completed", "future_state"))
        assertEquals(BuildState.UNKNOWN, normalizeState("in_review", null))
    }
}
