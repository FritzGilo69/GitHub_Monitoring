package com.fritz.gilomonitor.github

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidVersionBumperTest {
    @Test fun bumpsKotlinDslVersionCodeAndVersionName() {
        val input = """
            android {
                defaultConfig {
                    applicationId = "com.ng.keepawake"
                    minSdk = 26
                    targetSdk = 35
                    versionCode = 1
                    versionName = "1.0.0"
                }
            }
        """.trimIndent()
        val result = AndroidVersionBumper.bumpGradleVersion(input)
        assertNotNull(result)
        assertEquals(1, result!!.oldVersionCode)
        assertEquals(2, result.newVersionCode)
        assertEquals("1.0.0", result.oldVersionName)
        assertEquals("1.0.1", result.newVersionName)
        assertTrue(result.updatedScript.contains("versionCode = 2"))
        assertTrue(result.updatedScript.contains("""versionName = "1.0.1""""))
    }

    @Test fun bumpsGroovyDslVersionCodeAndSingleQuotedVersionName() {
        val input = """
            android {
                defaultConfig {
                    versionCode 41
                    versionName '2.3.9'
                }
            }
        """.trimIndent()
        val result = AndroidVersionBumper.bumpGradleVersion(input)
        assertNotNull(result)
        assertEquals(42, result!!.newVersionCode)
        assertEquals("2.3.10", result.newVersionName)
        assertTrue(result.updatedScript.contains("versionCode 42"))
        assertTrue(result.updatedScript.contains("versionName '2.3.10'"))
    }

    @Test fun bumpsInlineDefaultConfigLine() {
        val input = """    defaultConfig { applicationId = "com.fritz.gilomonitor"; versionCode = 5; versionName = "1.0.4" }"""
        val result = AndroidVersionBumper.bumpGradleVersion(input)
        assertNotNull(result)
        assertEquals(6, result!!.newVersionCode)
        assertEquals("1.0.5", result.newVersionName)
        assertTrue(result.updatedScript.contains("versionCode = 6; versionName = \"1.0.5\""))
    }

    @Test fun bumpsVersionCodeEvenWhenVersionNameIsMissing() {
        val input = """
            defaultConfig {
                versionCode = 7
            }
        """.trimIndent()
        val result = AndroidVersionBumper.bumpGradleVersion(input)
        assertNotNull(result)
        assertEquals(8, result!!.newVersionCode)
        assertNull(result.newVersionName)
    }

    @Test fun returnsNullWhenNoVersionCodeExists() {
        assertNull(AndroidVersionBumper.bumpGradleVersion("""plugins { id("com.android.library") }"""))
    }
}
