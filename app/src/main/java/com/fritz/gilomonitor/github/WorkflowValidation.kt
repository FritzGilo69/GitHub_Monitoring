package com.fritz.gilomonitor.github

import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

data class WorkflowDispatchInput(
    val name: String,
    val required: Boolean,
    val description: String = "",
    val defaultValue: String = "",
    val type: String = "string",
    val options: List<String> = emptyList()
)

/**
 * Parses GitHub Actions workflow YAML as YAML 1.2. GitHub's "on" key must remain
 * a string (the default YAML 1.1 resolver incorrectly treats it as a boolean).
 */
object WorkflowValidation {
    private fun parseWorkflow(yaml: String): Map<*, *>? = runCatching {
        val settings = LoadSettings.builder()
            .setLabel("GitHub Actions workflow")
            .build()
        Load(settings).loadFromString(yaml) as? Map<*, *>
    }.getOrNull()

    private fun Map<*, *>?.stringKey(key: String): Any? =
        this?.entries?.firstOrNull { it.key?.toString() == key }?.value

    fun supportsManualDispatch(yaml: String): Boolean {
        val triggers = parseWorkflow(yaml).stringKey("on")
        return when (triggers) {
            is Map<*, *> -> triggers.keys.any { it?.toString() == "workflow_dispatch" }
            is List<*> -> triggers.any { it?.toString() == "workflow_dispatch" }
            is String -> triggers == "workflow_dispatch"
            else -> false
        }
    }

    /** Reads workflow_dispatch inputs from the parsed YAML structure. */
    fun dispatchInputs(yaml: String): List<WorkflowDispatchInput> {
        val root = parseWorkflow(yaml) ?: return emptyList()
        val triggers = root.stringKey("on") as? Map<*, *> ?: return emptyList()
        val dispatch = triggers.stringKey("workflow_dispatch") as? Map<*, *> ?: return emptyList()
        val inputs = dispatch.stringKey("inputs") as? Map<*, *> ?: return emptyList()
        return inputs.entries.mapNotNull { (rawName, rawConfig) ->
            val name = rawName?.toString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val config = rawConfig as? Map<*, *> ?: emptyMap<Any?, Any?>()
            val options = (config.stringKey("options") as? List<*>)
                ?.mapNotNull { it?.toString() }
                .orEmpty()
            WorkflowDispatchInput(
                name = name,
                required = config.stringKey("required")?.toString()?.toBooleanStrictOrNull() ?: false,
                description = config.stringKey("description")?.toString().orEmpty(),
                defaultValue = config.stringKey("default")?.toString().orEmpty(),
                type = config.stringKey("type")?.toString() ?: "string",
                options = options
            )
        }
    }

    fun hasRequiredDispatchInputs(yaml: String): Boolean = dispatchInputs(yaml).any { it.required }

    /**
     * A workflow is eligible only when one job both invokes an APK-producing
     * build command and uploads an artifact whose path can contain APK files.
     * AAB-only bundle tasks and upload steps without an APK path are rejected.
     */
    fun buildsAndroidApkArtifact(yaml: String): Boolean {
        val jobs = parseWorkflow(yaml).stringKey("jobs") as? Map<*, *> ?: return false
        return jobs.values.any { rawJob ->
            val job = rawJob as? Map<*, *> ?: return@any false
            val steps = job.stringKey("steps") as? List<*> ?: return@any false
            val hasApkBuild = steps.any { rawStep ->
                val step = rawStep as? Map<*, *> ?: return@any false
                val command = step.stringKey("run")?.toString().orEmpty()
                val runsGradle = Regex("""(?:^|\s)(?:\./)?(?:gradlew|gradle)(?:\.bat)?(?:\s|$)|${'$'}GRADLE""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(command)
                val runsFlutter = Regex("""(?:^|\s)flutter\s+build\s+apk(?:\s|$)""", RegexOption.IGNORE_CASE)
                    .containsMatchIn(command)
                (runsGradle && Regex("""\bassemble[A-Za-z0-9_]*\b""").containsMatchIn(command)) || runsFlutter
            }
            val uploadsApk = steps.any { rawStep ->
                val step = rawStep as? Map<*, *> ?: return@any false
                val action = step.stringKey("uses")?.toString().orEmpty()
                if (!action.startsWith("actions/upload-artifact@", ignoreCase = true)) return@any false
                val config = step.stringKey("with") as? Map<*, *> ?: return@any false
                val path = config.stringKey("path")?.toString().orEmpty()
                path.contains(".apk", ignoreCase = true) ||
                    Regex("""(^|[/\\])apk([/\\*]|$)""", RegexOption.IGNORE_CASE).containsMatchIn(path)
            }
            hasApkBuild && uploadsApk
        }
    }
}
