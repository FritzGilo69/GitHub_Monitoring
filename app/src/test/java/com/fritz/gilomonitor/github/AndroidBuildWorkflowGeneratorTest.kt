package com.fritz.gilomonitor.github

import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidBuildWorkflowGeneratorTest {
    @Test fun generatedWorkflowIsManuallyDispatchableAndProducesApkArtifact() {
        val yaml = AndroidBuildWorkflowGenerator.gradleDebugApkWorkflow()
        assertTrue(WorkflowValidation.supportsManualDispatch(yaml))
        assertTrue(WorkflowValidation.buildsAndroidApkArtifact(yaml))
        assertTrue(yaml.contains("./gradlew --no-daemon assembleDebug"))
        assertTrue(yaml.contains("if-no-files-found: error"))
        assertTrue(yaml.contains("permissions:\n  contents: read"))
    }

    @Test fun generatedWorkflowDoesNotRequestWritePermissionsOrSecrets() {
        val yaml = AndroidBuildWorkflowGenerator.gradleDebugApkWorkflow()
        assertTrue(!yaml.contains("contents: write"))
        assertTrue(!yaml.contains("secrets."))
        assertTrue(!yaml.contains("bundleRelease"))
    }
}
package com.fritz.gilomonitor.github

import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidBuildWorkflowGeneratorTest {
    @Test fun generatedWorkflowIsManuallyDispatchableAndProducesApkArtifact() {
        val yaml = AndroidBuildWorkflowGenerator.gradleDebugApkWorkflow()
        assertTrue(WorkflowValidation.supportsManualDispatch(yaml))
        assertTrue(WorkflowValidation.buildsAndroidApkArtifact(yaml))
        assertTrue(yaml.contains("./gradlew --no-daemon"))
        assertTrue(yaml.contains("assembleDebug"))
        assertTrue(yaml.contains("gradle --no-daemon"))
        assertTrue(yaml.contains("assembleRelease"))
        assertTrue(yaml.contains("if-no-files-found: error"))
        assertTrue(yaml.contains("permissions:\n  contents: read"))
    }

    @Test fun generatedWorkflowDoesNotRequestWritePermissionsOrSecrets() {
        val yaml = AndroidBuildWorkflowGenerator.gradleDebugApkWorkflow()
        assertTrue(!yaml.contains("contents: write"))
        assertTrue(!yaml.contains("secrets."))
        assertTrue(!yaml.contains("bundleRelease"))
    }
}
