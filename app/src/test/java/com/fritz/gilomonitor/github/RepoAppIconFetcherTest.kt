package com.fritz.gilomonitor.github

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RepoAppIconFetcherTest {
    @Test fun parsesManifestIconAndRoundIcon() {
        val manifest = """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                <application android:icon="@mipmap/ic_launcher" android:label="KeepAwake" />
            </manifest>
        """.trimIndent()
        val ref = RepoAppIconFetcher.parseManifestIconRef(manifest)
        assertNotNull(ref)
        assertEquals("mipmap", ref?.type)
        assertEquals("ic_launcher", ref?.name)

        val roundOnly = """<application android:roundIcon="@drawable/app_logo" />"""
        val roundRef = RepoAppIconFetcher.parseManifestIconRef(roundOnly)
        assertEquals("drawable", roundRef?.type)
        assertEquals("app_logo", roundRef?.name)
    }

    @Test fun parsesAdaptiveIconAndColorsXml() {
        val adaptiveXml = """
            <adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
                <background android:drawable="@drawable/ic_launcher_background" />
                <foreground android:drawable="@drawable/ic_launcher_foreground" />
            </adaptive-icon>
        """.trimIndent()
        val refs = RepoAppIconFetcher.parseAdaptiveIconRefs(adaptiveXml)
        assertNotNull(refs)
        assertEquals("@drawable/ic_launcher_background", refs?.background)
        assertEquals("@drawable/ic_launcher_foreground", refs?.foreground)

        val colorsXml = """
            <resources>
                <color name="ic_bg">#0B1B3A</color>
            </resources>
        """.trimIndent()
        val colors = RepoAppIconFetcher.parseColorsXml(colorsXml)
        assertEquals("#0B1B3A", colors["ic_bg"])
        assertNull(RepoAppIconFetcher.parseAdaptiveIconRefs("<vector/>"))
    }
}
