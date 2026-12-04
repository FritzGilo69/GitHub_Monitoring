package com.fritz.gilomonitor.github

/** Aggregates independently monitored branch states into one conservative repository health state. */
fun aggregateBranchStatus(states: Collection<String>): String {
    if (states.isEmpty()) return "NO_RECENT_BUILDS"
    return when {
        states.any { it == "FAILED" } -> "FAILED"
        states.any { it == "BUILDING" } -> "BUILDING"
        states.any { it == "RATE_LIMITED" } -> "RATE_LIMITED"
        states.any { it == "AUTH_REQUIRED" } -> "AUTH_REQUIRED"
        states.any { it == "PERMISSION_DENIED" } -> "PERMISSION_DENIED"
        states.any { it == "OFFLINE" || it == "SYNC_ERROR" } -> "SYNC_ERROR"
        states.all { it == "PASSED" } -> "PASSED"
        states.all { it == "NO_RECENT_BUILDS" } -> "NO_RECENT_BUILDS"
        else -> "UNKNOWN"
    }
}