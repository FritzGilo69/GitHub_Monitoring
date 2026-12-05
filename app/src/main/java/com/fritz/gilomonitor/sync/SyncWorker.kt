package com.fritz.gilomonitor.sync

import android.content.Context
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.fritz.gilomonitor.MainActivity
import com.fritz.gilomonitor.data.GitMonDatabase
import com.fritz.gilomonitor.data.SyncHistoryEntity
import com.fritz.gilomonitor.R
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.fritz.gilomonitor.github.AndroidProjectDetection
import com.fritz.gilomonitor.github.GitHubApiFactory
import com.fritz.gilomonitor.github.RepoAppIconFetcher
import com.fritz.gilomonitor.github.aggregateTileStatus
import com.fritz.gilomonitor.github.aggregateBranchStatus
import com.fritz.gilomonitor.github.normalizeState
import com.fritz.gilomonitor.security.TokenStore
import com.fritz.gilomonitor.tile.GitMonTileService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private fun postBuildNotification(repository: String, title: String, message: String) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                applicationContext, android.Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED) return
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(
                "gitmon_build_status", "Build status", NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "GitHub Actions failure and recovery alerts" })
        }
        val intent = Intent(applicationContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pendingIntent = PendingIntent.getActivity(
            applicationContext, repository.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(applicationContext, "gitmon_build_status")
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle("$title · $repository")
            .setContentText(message)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()
        manager.notify(repository.hashCode() and 0x7fffffff, notification)
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val prefs = applicationContext.getSharedPreferences("gitmon_repositories", Context.MODE_PRIVATE)
        val historyDao = GitMonDatabase.get(applicationContext).syncHistoryDao()
        suspend fun recordSync(repository: String, status: String, detail: String) {
            historyDao.insert(SyncHistoryEntity(repository = repository, status = status, detail = detail.take(500)))
        }
        // Keep the local history bounded without discarding recent diagnostics.
        historyDao.deleteBefore(System.currentTimeMillis() - 90L * 24 * 60 * 60 * 1000)
        val names = prefs.getStringSet("names", emptySet()).orEmpty().toList()
        val token = runCatching { TokenStore(applicationContext).getToken() }.getOrNull()
        var failures = 0
        var retryableFailures = 0
        var authRequired = false
        var rateLimited = false
        val states = mutableListOf<String>()
        val api = GitHubApiFactory.create(token)
        for (fullName in names) {
            val parts = fullName.split("/")
            if (parts.size != 2) continue
            try {
                val repository = api.repository(parts[0], parts[1])
                val branchKey = "branch:$fullName"
                val selectedBranch = prefs.getString(branchKey, null) ?: repository.default_branch
                prefs.edit().putString(branchKey, selectedBranch).apply()
                val monitorAllBranches = prefs.getBoolean("monitor_all_branches:$fullName", false)
                val monitoredBranches = if (monitorAllBranches) api.branches(parts[0], parts[1], perPage = 100).map { it.name }.distinct().ifEmpty { listOf(selectedBranch) } else listOf(selectedBranch)
                val branchResults = mutableListOf<Pair<String, String>>()
                for (monitoredBranch in monitoredBranches) {
                    val run = api.runs(parts[0], parts[1], perPage = 1, branch = monitoredBranch).workflow_runs.firstOrNull()
                    val jobSummary = run?.let { latest -> try { api.jobs(parts[0], parts[1], latest.id).jobs } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null } }
                    val artifacts = run?.let { latest -> try { api.artifacts(parts[0], parts[1], latest.id).artifacts } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null } }
                    val availableArtifacts = artifacts.orEmpty().filterNot { it.expired }
                    val failedJobs = jobSummary.orEmpty().filter { it.conclusion == "failure" || it.conclusion == "timed_out" }.mapNotNull { it.name }
                    val branchState = run?.let { normalizeState(it.status, it.conclusion).name } ?: "NO_RECENT_BUILDS"
                    val previousBranchState = prefs.getString("branch_state:$fullName:$monitoredBranch", null)
                    val notifiedFailureRun = prefs.getLong("notified_failure_run:$fullName:$monitoredBranch", 0L)
                    val notificationsEnabled = prefs.getBoolean("notifications:$fullName", true)
                    if (notificationsEnabled && branchState == "FAILED" && run != null && run.id != notifiedFailureRun) {
                        postBuildNotification(fullName, "Build failed", "$monitoredBranch: " + (run.name ?: run.display_title ?: "GitHub Actions run"))
                        prefs.edit().putLong("notified_failure_run:$fullName:$monitoredBranch", run.id).apply()
                    } else if (notificationsEnabled && branchState == "PASSED" && previousBranchState == "FAILED") postBuildNotification(fullName, "Build recovered", "$monitoredBranch is passing again.")
                    prefs.edit().apply {
                        putString("branch_state:$fullName:$monitoredBranch", branchState)
                        putLong("branch_run_id:$fullName:$monitoredBranch", run?.id ?: 0L)
                        putString("branch_run_url:$fullName:$monitoredBranch", run?.html_url)
                        putString("branch_run_updated:$fullName:$monitoredBranch", run?.updated_at)
                        putInt("branch_job_count:$fullName:$monitoredBranch", jobSummary?.size ?: 0)
                        putInt("branch_failed_jobs:$fullName:$monitoredBranch", failedJobs.size)
                        putInt("branch_artifact_count:$fullName:$monitoredBranch", availableArtifacts.size)
                    }.apply()
                    branchResults += monitoredBranch to branchState
                    if (monitoredBranch == selectedBranch) prefs.edit().apply {
                        putString("run:$fullName", run?.html_url); putString("run_name:$fullName", run?.name ?: run?.display_title)
                        putString("run_sha:$fullName", run?.head_sha); putString("run_message:$fullName", run?.head_commit?.message)
                        putLong("run_id:$fullName", run?.id ?: 0L); putString("run_updated:$fullName", run?.updated_at)
                        putString("run_conclusion:$fullName", run?.conclusion); putInt("job_count:$fullName", jobSummary?.size ?: 0)
                        putInt("job_failed_count:$fullName", failedJobs.size); putString("job_failed_names:$fullName", failedJobs.joinToString(", "))
                        putInt("artifact_count:$fullName", availableArtifacts.size); putString("artifact_names:$fullName", availableArtifacts.joinToString(", ") { it.name })
                    }.apply()
                }
                val aggregateState = aggregateBranchStatus(branchResults.map { it.second })
                val isAndroid = runCatching {
                    val root = api.rootContents(parts[0], parts[1], selectedBranch)
                    AndroidProjectDetection.detect(api, parts[0], parts[1], selectedBranch, root)
                }.getOrNull()
                val localDirPath = prefs.getString("local_repo_path:$fullName", null)
                runCatching {
                    RepoAppIconFetcher.ensureRepoIcon(
                        context = applicationContext,
                        api = api,
                        owner = parts[0],
                        repo = parts[1],
                        branch = selectedBranch,
                        ownerAvatarUrl = repository.owner?.avatar_url,
                        localDirPath = localDirPath
                    )
                }
                prefs.edit().apply {
                    putString("state:$fullName", aggregateState); putString("branch:$fullName", selectedBranch)
                    putString("monitored_branches:$fullName", monitoredBranches.joinToString(","))
                    putString("repo_visibility:$fullName", if (repository.`private`) "Private" else "Public")
                    if (isAndroid != null) putBoolean("is_android:$fullName", isAndroid)
                }.apply()
                states += aggregateState
                recordSync(fullName, aggregateState, "Checked " + branchResults.size + " branch(es): " + branchResults.count { it.second == "FAILED" } + " failed, " + branchResults.count { it.second == "BUILDING" } + " running.")
            } catch (cancelled: CancellationException) {
                // WorkManager cancellation must stop promptly and must never be persisted as OFFLINE.
                throw cancelled
            } catch (e: retrofit2.HttpException) {
                failures++
                val headers = e.response()?.headers()
                val isRateLimited = e.code() == 429 ||
                    (e.code() == 403 && (headers?.get("X-RateLimit-Remaining") == "0" ||
                        headers?.get("Retry-After") != null))
                val state = when {
                    isRateLimited -> {
                        rateLimited = true
                        retryableFailures++
                        "RATE_LIMITED"
                    }
                    e.code() == 401 -> {
                        authRequired = true
                        "AUTH_REQUIRED"
                    }
                    e.code() == 403 -> "PERMISSION_DENIED"
                    e.code() >= 500 -> {
                        retryableFailures++
                        "SYNC_ERROR"
                    }
                    else -> "SYNC_ERROR"
                }
                prefs.edit().putString("state:$fullName", state).apply()
                recordSync(fullName, state, "GitHub API returned HTTP " + e.code() + ": " + e.message().take(350))
                states += state
            } catch (e: Exception) {
                failures++
                retryableFailures++
                prefs.edit().putString("state:$fullName", "OFFLINE").apply()
                recordSync(fullName, "OFFLINE", e.message ?: e.javaClass.simpleName)
                states += "OFFLINE"
            }
        }
        val aggregate = aggregateTileStatus(states, authRequired, failures, rateLimited)
        applicationContext.getSharedPreferences("gitmon_tile", Context.MODE_PRIVATE)
            .edit().putString("status", aggregate).putLong("updated_at", System.currentTimeMillis()).apply()
        GitMonTileService.requestRefresh(applicationContext)
        if (retryableFailures > 0) Result.retry() else Result.success()
    }
}
