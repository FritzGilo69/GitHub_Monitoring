package com.fritz.gilomonitor.github

data class WorkflowDispatchInput(
    val name: String,
    val required: Boolean,
    val description: String = "",
    val defaultValue: String = "",
    val type: String = "string",
    val options: List<String> = emptyList()
)

object WorkflowValidation {
    fun supportsManualDispatch(yaml: String): Boolean {
        val lines = yaml.lines()
        return lines.any { it.trim() == "workflow_dispatch:" } ||
            lines.any { it.trimStart().startsWith("on: [") && it.contains("workflow_dispatch") }
    }

    /** Reads workflow_dispatch input declarations without requiring a YAML dependency. */
    fun dispatchInputs(yaml: String): List<WorkflowDispatchInput> {
        val lines = yaml.lines()
        val dispatchIndex = lines.indexOfFirst { it.trim() == "workflow_dispatch:" }
        if (dispatchIndex < 0) return emptyList()
        val dispatchIndent = lines[dispatchIndex].takeWhile { it == ' ' }.length
        val dispatchEnd = (dispatchIndex + 1 until lines.size).firstOrNull { index ->
            val line = lines[index]
            line.isNotBlank() && !line.trimStart().startsWith("#") &&
                line.takeWhile { it == ' ' }.length <= dispatchIndent
        } ?: lines.size
        val inputsIndex = (dispatchIndex + 1 until dispatchEnd).firstOrNull { index ->
            val line = lines[index]
            line.isNotBlank() && line.takeWhile { it == ' ' }.length > dispatchIndent &&
                line.trim() == "inputs:"
        } ?: return emptyList()
        val inputsIndent = lines[inputsIndex].takeWhile { it == ' ' }.length
        val result = mutableListOf<WorkflowDispatchInput>()
        var currentName: String? = null
        var required = false
        var description = ""
        var defaultValue = ""
        var type = "string"
        var options = mutableListOf<String>()
        var readingOptions = false
        fun flush() {
            currentName?.let { result += WorkflowDispatchInput(it, required, description, defaultValue, type, options.toList()) }
            currentName = null
            required = false
            description = ""
            defaultValue = ""
            type = "string"
            options = mutableListOf()
            readingOptions = false
        }
        for (index in inputsIndex + 1 until lines.size) {
            val line = lines[index]
            if (line.isBlank() || line.trimStart().startsWith("#")) continue
            val indent = line.takeWhile { it == ' ' }.length
            if (indent <= inputsIndent) break
            val trimmed = line.trim()
            if (indent == inputsIndent + 2 && trimmed.endsWith(":")) {
                flush()
                currentName = trimmed.removeSuffix(":").trim().trim('"', '\'')
                continue
            }
            if (currentName == null) continue
            when {
                trimmed.startsWith("required:") -> required = trimmed.substringAfter(":").trim().equals("true", true)
                trimmed.startsWith("description:") -> description = trimmed.substringAfter(":").trim().trim('"', '\'')
                trimmed.startsWith("default:") -> defaultValue = trimmed.substringAfter(":").trim().trim('"', '\'')
                trimmed.startsWith("type:") -> type = trimmed.substringAfter(":").trim().trim('"', '\'')
                trimmed == "options:" -> readingOptions = true
                readingOptions && trimmed.startsWith("-") -> options += trimmed.removePrefix("-").trim().trim('"', '\'')
                else -> readingOptions = false
            }
        }
        flush()
        return result
    }

    fun hasRequiredDispatchInputs(yaml: String): Boolean = dispatchInputs(yaml).any { it.required }

    fun buildsAndroidApkArtifact(yaml: String): Boolean {
        val runsGradleApkTask = listOf("assembleDebug", "assembleRelease", "bundleDebug", "bundleRelease")
            .any { yaml.contains(it, ignoreCase = true) }
        return runsGradleApkTask && yaml.contains("upload-artifact", ignoreCase = true)
    }
}
