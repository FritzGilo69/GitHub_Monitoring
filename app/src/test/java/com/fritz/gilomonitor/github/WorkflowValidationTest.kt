package com.fritz.gilomonitor.github

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkflowValidationTest {
    @Test fun detectsNestedManualDispatchTrigger() {
        val yaml = """
            name: Android
            on:
              push:
              workflow_dispatch:
            jobs:
              build:
                runs-on: ubuntu-latest
        """.trimIndent()
        assertTrue(WorkflowValidation.supportsManualDispatch(yaml))
    }

    @Test fun detectsInlineManualDispatchTrigger() {
        assertTrue(WorkflowValidation.supportsManualDispatch("on: [push, workflow_dispatch]"))
        assertFalse(WorkflowValidation.supportsManualDispatch("on: [push, pull_request]"))
    }

    @Test fun parsesRequiredOptionalAndDefaultInputs() {
        val yaml = """
            on:
              workflow_dispatch:
                inputs:
                  flavor:
                    description: Build flavor
                    required: true
                    default: demo
                  publish:
                    required: false
                    type: boolean
                    default: false
            jobs:
              build:
                runs-on: ubuntu-latest
        """.trimIndent()
        val inputs = WorkflowValidation.dispatchInputs(yaml)
        assertEquals(2, inputs.size)
        assertEquals("flavor", inputs[0].name)
        assertTrue(inputs[0].required)
        assertEquals("Build flavor", inputs[0].description)
        assertEquals("demo", inputs[0].defaultValue)
        assertEquals("boolean", inputs[1].type)
        assertEquals("false", inputs[1].defaultValue)
        assertFalse(inputs[1].required)
    }

    @Test fun parsesChoiceOptionsAndDefault() {
        val yaml = """
            on:
              workflow_dispatch:
                inputs:
                  environment:
                    type: choice
                    options:
                      - staging
                      - production
                    default: staging
        """.trimIndent()
        val input = WorkflowValidation.dispatchInputs(yaml).single()
        assertEquals(listOf("staging", "production"), input.options)
        assertEquals("staging", input.defaultValue)
    }

    @Test fun noManualDispatchInputsForPushOnlyWorkflow() {
        assertFalse(WorkflowValidation.supportsManualDispatch("on:\n  push:\n    branches: [main]"))
        assertTrue(WorkflowValidation.dispatchInputs("on:\n  push:\n    branches: [main]").isEmpty())
    }

    @Test fun recognizesKeepAwakeRepositoryAndroidCiWorkflow() {
        val yaml = """
            name: Android CI
            on:
              push:
                branches: [main]
              pull_request:
              workflow_dispatch:
            jobs:
              build:
                runs-on: ubuntu-latest
                steps:
                  - name: Assemble debug
                    run: ./gradlew --no-daemon assembleDebug
                  - name: Upload APK
                    uses: actions/upload-artifact@v4
                    with:
                      name: NG_KeepAwake-debug
                      path: app/build/outputs/apk/debug/*.apk
        """.trimIndent()
        assertTrue(WorkflowValidation.supportsManualDispatch(yaml))
        assertTrue(WorkflowValidation.buildsAndroidApkArtifact(yaml))
    }

    @Test fun recognizesFlutterApkBuildAndArtifactUpload() {
        val yaml = """
            on:
              workflow_dispatch:
            jobs:
              build:
                steps:
                  - run: flutter build apk --release
                  - uses: actions/upload-artifact@v4
                    with:
                      path: build/app/outputs/flutter-apk/app-release.apk
        """.trimIndent()
        assertTrue(WorkflowValidation.buildsAndroidApkArtifact(yaml))
    }

    @Test fun rejectsBundleOnlyAndNonApkUploads() {
        val bundleOnly = """
            jobs:
              build:
                steps:
                  - run: ./gradlew bundleRelease
                  - uses: actions/upload-artifact@v4
                    with:
                      path: app/build/outputs/bundle/release/*.aab
        """.trimIndent()
        val noApkPath = """
            jobs:
              build:
                steps:
                  - run: ./gradlew assembleDebug
                  - uses: actions/upload-artifact@v4
                    with:
                      path: app/build/outputs/mapping/
        """.trimIndent()
        assertFalse(WorkflowValidation.buildsAndroidApkArtifact(bundleOnly))
        assertFalse(WorkflowValidation.buildsAndroidApkArtifact(noApkPath))
    }

    @Test fun buildAndUploadMustBeInSameJob() {
        val yaml = """
            jobs:
              build:
                steps:
                  - run: ./gradlew assembleDebug
              archive:
                steps:
                  - uses: actions/upload-artifact@v4
                    with:
                      path: app/build/outputs/apk/debug/*.apk
        """.trimIndent()
        assertFalse(WorkflowValidation.buildsAndroidApkArtifact(yaml))
    }

    @Test fun ignoresCommentsAndMalformedYaml() {
        assertFalse(WorkflowValidation.supportsManualDispatch("""
            # workflow_dispatch:
            on:
              push:
        """.trimIndent()))
        assertFalse(WorkflowValidation.supportsManualDispatch("on: [workflow_dispatch"))
        assertTrue(WorkflowValidation.dispatchInputs("not: [valid").isEmpty())
    }
}
