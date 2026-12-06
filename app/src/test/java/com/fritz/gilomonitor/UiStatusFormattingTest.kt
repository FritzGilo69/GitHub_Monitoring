package com.fritz.gilomonitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class UiStatusFormattingTest {
    @Test fun formatsRelativeAndIsoTimestamps() {
        val now = 1_765_040_000_000L
        assertEquals("just now", formatRelativeAge(now - 20_000L, now))
        assertEquals("5m ago", formatRelativeAge(now - 5 * 60_000L, now))
        assertEquals("2h ago", formatRelativeAge(now - 2 * 3_600_000L, now))
        assertEquals("3d ago", formatRelativeAge(now - 3 * 86_400_000L, now))

        val formatted = formatGitHubTimestamp("2026-12-06T12:00:00Z", nowMillis = 1_765_022_700_000L, zoneId = ZoneOffset.UTC)
        assertNotNull(formatted)
        assertTrue(formatted!!.contains("Dec 6, 2026"))
        assertNull(formatGitHubTimestamp(null))
        assertNull(formatEpochTimestamp(0L))
    }
}
