package com.fritz.gilomonitor.github

object WorkflowValidation {
    fun supportsManualDispatch(yaml: String): Boolean {
        val lines = yaml.lines()
        return lines.any { it.trim() == "workflow_dispatch:" } ||
            lines.any { it.trimStart().startsWith("on: [") && it.contains("workflow_dispatch") }
    }

    fun hasRequiredDispatchInputs(yaml: String): Boolean {
        val lines = yaml.lines()
        val dispatchIndex = lines.indexOfFirst { it.trim() == "workflow_dispatch:" }
        if (dispatchIndex < 0) return false
        return lines.drop(dispatchIndex + 1)
            .takeWhile { it.isBlank() || it.startsWith("    ") || it.startsWith("\t") }
            .any { it.trim().startsWith("required: true") }
    }

    fun buildsAndroidApkArtifact(yaml: String): Boolean {
        val runsGradleApkTask = Regex("""(?i)\\b(assemble(Debug|Release)|bundle(Debug|Release))\\b""")
            .containsMatchIn(yaml)
        return runsGradleApkTask && yaml.contains("upload-artifact", ignoreCase = true)
    }
}
