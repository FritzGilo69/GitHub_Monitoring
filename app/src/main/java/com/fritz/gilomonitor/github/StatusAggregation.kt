package com.fritz.gilomonitor.github

fun aggregateTileStatus(
    states: List<String>,
    authRequired: Boolean = false,
    syncErrors: Int = 0,
    rateLimited: Boolean = false
): String = when {
    states.any { it == BuildState.BUILDING.name } && states.any { it == BuildState.FAILED.name } -> "Building + failed"
    states.any { it == BuildState.BUILDING.name } -> "Building"
    states.any { it == BuildState.FAILED.name } -> "Build failed"
    states.any { it == BuildState.CANCELLED.name } -> "Cancelled"
    states.any { it == BuildState.PASSED.name } &&
        states.all { it == BuildState.PASSED.name || it == BuildState.NO_RECENT_BUILDS.name } -> "All passed"
    authRequired -> "Authentication required"
    rateLimited -> "Rate limited"
    states.any { it == "PERMISSION_DENIED" } -> "Permission denied"
    syncErrors > 0 -> "Sync issue"
    else -> "No recent builds"
}
