package com.fritz.gilomonitor.github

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

    @Test fun blocksRequiredManualInputs() {
        val yaml = """
            on:
              workflow_dispatch:
                inputs:
                  flavor:
                    description: Build flavor
                    required: true
            jobs:
              build:
                runs-on: ubuntu-latest
        """.trimIndent()
        assertTrue(WorkflowValidation.hasRequiredDispatchInputs(yaml))
        assertFalse(WorkflowValidation.hasRequiredDispatchInputs("on:\n  workflow_dispatch:\njobs:\n  build:"))
    }

    @Test fun requiresGradleApkTaskAndUploadedArtifact() {
        assertTrue(WorkflowValidation.buildsAndroidApkArtifact(
            "run: ./gradlew assembleRelease\nuses: actions/upload-artifact@v4"))
        assertFalse(WorkflowValidation.buildsAndroidApkArtifact(
            "run: ./gradlew test\nuses: actions/upload-artifact@v4"))
        assertFalse(WorkflowValidation.buildsAndroidApkArtifact("run: ./gradlew assembleDebug"))
    }
}
