package com.fritz.gilomonitor.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.fritz.gilomonitor.github.GitHubApiFactory
import com.fritz.gilomonitor.github.normalizeState
import com.fritz.gilomonitor.security.TokenStore
import com.fritz.gilomonitor.tile.GitMonTileService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val prefs = applicationContext.getSharedPreferences("gitmon_repositories", Context.MODE_PRIVATE)
        val names = prefs.getStringSet("names", emptySet()).orEmpty().toList()
        val token = runCatching { TokenStore(applicationContext).getToken() }.getOrNull()
        var failures = 0
        var authRequired = false
        val states = mutableListOf<String>()
        val api = GitHubApiFactory.create(token)
        for (fullName in names) {
            val parts = fullName.split("/")
            if (parts.size != 2) continue
            try {
                api.repository(parts[0], parts[1])
                val run = api.runs(parts[0], parts[1], perPage = 1).workflow_runs.firstOrNull()
                val state = run?.let { normalizeState(it.status, it.conclusion).name } ?: "NO_RECENT_BUILDS"
                prefs.edit().putString("state:$fullName", state).putString("run:$fullName", run?.html_url).apply()
                states += state
            } catch (e: retrofit2.HttpException) {
                failures++
                if (e.code() == 401 || e.code() == 403) authRequired = true
                prefs.edit().putString("state:$fullName", if (e.code() == 401 || e.code() == 403) "AUTH_REQUIRED" else "SYNC_ERROR").apply()
            } catch (_: Exception) {
                failures++
                prefs.edit().putString("state:$fullName", "OFFLINE").apply()
            }
        }
        val aggregate = when {
            states.any { it == "BUILDING" } -> "Building"
            states.any { it == "FAILED" } -> "Build failed"
            states.any { it == "CANCELLED" } -> "Cancelled"
            states.isNotEmpty() && states.all { it == "PASSED" } -> "All passed"
            authRequired -> "Authentication required"
            failures > 0 -> "Sync issue"
            else -> "No recent builds"
        }
        applicationContext.getSharedPreferences("gitmon_tile", Context.MODE_PRIVATE).edit().putString("status", aggregate).apply()
        GitMonTileService.requestRefresh(applicationContext)
        if (failures > 0 && states.isEmpty()) Result.retry() else Result.success()
    }
}
