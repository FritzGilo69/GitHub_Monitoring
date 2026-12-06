package com.fritz.gilomonitor.github

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArtifactDownloaderTest {
    @Test fun prefersMainApplicationApkOverAndroidTestApk() {
        val selected = ArtifactDownloader.selectPrimaryApkEntryName(
            sequenceOf(
                "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk",
                "app/build/outputs/apk/debug/app-debug.apk",
                "artifacts/NG_KeepAwake-512.png"
            )
        )
        assertEquals("app/build/outputs/apk/debug/app-debug.apk", selected)
    }

    @Test fun fallsBackToOnlyApkIfOnlyTestApkExists() {
        val selected = ArtifactDownloader.selectPrimaryApkEntryName(
            sequenceOf("app-debug-androidTest.apk")
        )
        assertEquals("app-debug-androidTest.apk", selected)
    }

    @Test fun returnsNullWhenArchiveHasNoApk() {
        assertNull(ArtifactDownloader.selectPrimaryApkEntryName(sequenceOf("README.md", "icon.png")))
    }
}
