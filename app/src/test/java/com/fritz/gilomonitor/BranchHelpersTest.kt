package com.fritz.gilomonitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BranchHelpersTest {
    @Test fun normalizeAndValidateBranchNames() {
        assertEquals("feature-ui", normalizeBranchName("  /feature ui/ "))
        assertNull(validateBranchName("feature/v1"))
        assertNotNull(validateBranchName(""))
        assertNotNull(validateBranchName("bad..branch"))
        assertNotNull(validateBranchName("bad:branch"))
    }
}
