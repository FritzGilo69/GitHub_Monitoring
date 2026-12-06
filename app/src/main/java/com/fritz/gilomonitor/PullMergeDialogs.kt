package com.fritz.gilomonitor

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMerge
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fritz.gilomonitor.github.ArtifactDownloader
import com.fritz.gilomonitor.github.BranchInfo
import com.fritz.gilomonitor.github.BranchMergeRequest
import com.fritz.gilomonitor.github.CheckRunInfo
import com.fritz.gilomonitor.github.CommitInfo
import com.fritz.gilomonitor.github.CompareFile
import com.fritz.gilomonitor.github.CompareResponse
import com.fritz.gilomonitor.github.CreatePullRequestRequest
import com.fritz.gilomonitor.github.GitHubApiFactory
import com.fritz.gilomonitor.github.LocalRepoCopy
import com.fritz.gilomonitor.github.MergePullRequestRequest
import com.fritz.gilomonitor.github.PullMergeLogic
import com.fritz.gilomonitor.github.PullRequestDetail
import com.fritz.gilomonitor.github.PullRequestInfo
import com.fritz.gilomonitor.github.RepoAppIconFetcher
import com.fritz.gilomonitor.github.githubWorkflowHttpError
import com.fritz.gilomonitor.security.TokenStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class MergeStrategy(val label: String, val prMethod: String?) {
    DIRECT("Direct Merge", null),
    PR_MERGE("PR · Merge", "merge"),
    PR_SQUASH("PR · Squash", "squash"),
    PR_REBASE("PR · Rebase", "rebase")
}

private data class BranchSyncItem(
    val branchName: String,
    val aheadBy: Int,
    val behindBy: Int,
    val changedFileCount: Int,
    val latestCommitMessage: String?,
    val latestCommitDate: String?,
    val latestCommitAuthor: String?,
    val isDone: Boolean
)

private data class MergeOutcomeSummary(
    val title: String,
    val detail: String,
    val targetBranch: String,
    val mergedSha: String?,
    val completedAtMillis: Long,
    val deletedSource: Boolean,
    val pulledLocal: Boolean,
    val localCopy: LocalRepoCopy?
)

@Composable
fun PullAndMergeDialog(
    context: Context,
    owner: String,
    repo: String,
    currentBranch: String,
    defaultBranch: String,
    branches: List<BranchInfo>,
    pullRequests: List<PullRequestInfo>,
    isAndroidProject: Boolean,
    initialTab: Int = 0,
    initialSourceBranch: String? = null,
    initialTargetBranch: String? = null,
    onDismiss: () -> Unit,
    onPulledLocalCopy: (targetBranch: String, remoteSha: String?, copy: LocalRepoCopy) -> Unit,
    onMerged: (targetBranch: String, deletedSourceBranch: String?) -> Unit,
    onOpenLocalCopy: (branch: String, copy: LocalRepoCopy) -> Unit,
    onTriggerBuildApk: (targetBranch: String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onNeedToken: () -> Unit
) {
    val repository = "$owner/$repo"
    val prefs = remember { context.getSharedPreferences("gitmon_repositories", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()

    val branchNames = remember(currentBranch, defaultBranch, branches) {
        buildList {
            if (currentBranch.isNotBlank()) add(currentBranch)
            if (defaultBranch.isNotBlank()) add(defaultBranch)
            branches.forEach { if (it.name.isNotBlank()) add(it.name) }
        }.distinct()
    }

    var activeTab by remember { mutableIntStateOf(initialTab.coerceIn(0, 1)) }

    // Pull tab state
    var pullBranch by remember(currentBranch) { mutableStateOf(currentBranch.ifBlank { defaultBranch }.ifBlank { "main" }) }
    var pullInspectLoading by remember { mutableStateOf(false) }
    var pullInspectError by remember { mutableStateOf<String?>(null) }
    var remoteHeadCommit by remember { mutableStateOf<CommitInfo?>(null) }
    var recentBranchCommits by remember { mutableStateOf<List<CommitInfo>>(emptyList()) }
    var pullIncomingCompare by remember { mutableStateOf<CompareResponse?>(null) }
    var latestCommitFiles by remember { mutableStateOf<List<CompareFile>>(emptyList()) }
    var pullChecks by remember { mutableStateOf<List<CheckRunInfo>>(emptyList()) }
    var branchSyncItems by remember { mutableStateOf<List<BranchSyncItem>>(emptyList()) }
    var scanningBranches by remember { mutableStateOf(false) }
    var preserveLocalEdits by remember { mutableStateOf(true) }
    var pullingNow by remember { mutableStateOf(false) }
    var pullDoneCopy by remember { mutableStateOf<LocalRepoCopy?>(null) }
    var pullDoneMessage by remember { mutableStateOf<String?>(null) }

    // Merge tab state
    val defaultSource = remember(initialSourceBranch, currentBranch, defaultBranch, branches) {
        initialSourceBranch?.takeIf { it.isNotBlank() }
            ?: PullMergeLogic.pickDefaultMergeSourceBranch(currentBranch, defaultBranch, branches)
    }
    val defaultTarget = remember(initialTargetBranch, currentBranch, defaultBranch, defaultSource, branches) {
        initialTargetBranch?.takeIf { it.isNotBlank() }
            ?: PullMergeLogic.pickDefaultMergeTargetBranch(currentBranch, defaultBranch, defaultSource, branches)
    }
    var mergeSource by remember(defaultSource) { mutableStateOf(defaultSource) }
    var mergeTarget by remember(defaultTarget) { mutableStateOf(defaultTarget) }
    var mergeCompareLoading by remember { mutableStateOf(false) }
    var mergeCompareError by remember { mutableStateOf<String?>(null) }
    var mergeCompare by remember { mutableStateOf<CompareResponse?>(null) }
    var mergeSourceLatestCommit by remember { mutableStateOf<CommitInfo?>(null) }
    var mergeTargetLatestCommit by remember { mutableStateOf<CommitInfo?>(null) }
    var mergeSourceChecks by remember { mutableStateOf<List<CheckRunInfo>>(emptyList()) }
    var matchingOpenPr by remember { mutableStateOf<PullRequestDetail?>(null) }
    var mergeStrategy by remember { mutableStateOf(MergeStrategy.DIRECT) }
    var mergeCommitMessage by remember {
        mutableStateOf(PullMergeLogic.buildDefaultMergeCommitMessage(defaultSource, defaultTarget))
    }
    var mergeMessageEditedByUser by remember { mutableStateOf(false) }
    var prBodyNote by remember { mutableStateOf("") }
    var deleteSourceAfterMerge by remember { mutableStateOf(defaultSource != defaultBranch) }
    var pullLocalAfterMerge by remember { mutableStateOf(true) }
    var switchTargetAfterMerge by remember { mutableStateOf(true) }
    var mergingNow by remember { mutableStateOf(false) }
    var mergeActionError by remember { mutableStateOf<String?>(null) }
    var mergeConflictDetected by remember { mutableStateOf(false) }
    var mergeOutcome by remember { mutableStateOf<MergeOutcomeSummary?>(null) }
    var mergedBranchesSession by remember { mutableStateOf<Set<String>>(emptySet()) }
    var mergeReloadNonce by remember { mutableIntStateOf(0) }
    var pullReloadNonce by remember { mutableIntStateOf(0) }

    val expandedDiffFiles = remember { mutableStateMapOf<String, Boolean>() }

    val savedLocalPath = prefs.getString("local_repo_path:$repository", null)
    val savedLocalBranch = prefs.getString("local_repo_branch:$repository", null)
    val savedLocalSha = prefs.getString("local_repo_sha:$repository", null)
    val savedLocalPulledAt = prefs.getLong("local_repo_pulled_at:$repository", 0L)
    val localEditedPaths = remember(repository, pullReloadNonce, mergeReloadNonce) {
        val dir = savedLocalPath?.let(::File)
        prefs.getStringSet("local_edited_paths:$repository", emptySet()).orEmpty()
            .filter { rel -> dir != null && File(dir, rel).exists() }
            .sorted()
    }

    suspend fun inspectPullBranch(targetBranch: String) {
        if (targetBranch.isBlank()) return
        pullInspectLoading = true
        pullInspectError = null
        pullDoneMessage = null
        pullDoneCopy = null
        try {
            val token = runCatching { TokenStore(context).getToken() }.getOrNull()
            val api = GitHubApiFactory.create(token)
            val commits = api.commits(owner, repo, branch = targetBranch, perPage = 15, page = 1)
            recentBranchCommits = commits
            val head = commits.firstOrNull()
            remoteHeadCommit = head
            pullChecks = head?.sha?.let { sha ->
                runCatching { api.checkRuns(owner, repo, sha).check_runs }.getOrDefault(emptyList())
            } ?: emptyList()

            val sameLocalBranch = savedLocalBranch == targetBranch
            if (head != null && sameLocalBranch && !savedLocalSha.isNullOrBlank() && savedLocalSha != head.sha) {
                pullIncomingCompare = runCatching {
                    api.compareBranches(owner, repo, Uri.encode(savedLocalSha, "/"), Uri.encode(head.sha, "/"))
                }.getOrNull()
            } else {
                pullIncomingCompare = null
            }

            latestCommitFiles = if (pullIncomingCompare == null && head != null) {
                runCatching { api.commitDetail(owner, repo, Uri.encode(head.sha, "/")).files }.getOrDefault(emptyList())
            } else {
                emptyList()
            }

            scanningBranches = true
            val candidates = branchNames.filter { it != targetBranch }.take(12)
            val scanned = mutableListOf<BranchSyncItem>()
            for (candidate in candidates) {
                val cmp = runCatching {
                    api.compareBranches(owner, repo, Uri.encode(targetBranch, "/"), Uri.encode(candidate, "/"))
                }.getOrNull()
                val latestCandidateCommit = cmp?.commits?.lastOrNull() ?: runCatching {
                    api.commits(owner, repo, branch = candidate, perPage = 1, page = 1).firstOrNull()
                }.getOrNull()
                val ahead = cmp?.ahead_by ?: 0
                scanned += BranchSyncItem(
                    branchName = candidate,
                    aheadBy = ahead,
                    behindBy = cmp?.behind_by ?: 0,
                    changedFileCount = cmp?.files?.size ?: 0,
                    latestCommitMessage = latestCandidateCommit?.commit?.message?.lineSequence()?.firstOrNull(),
                    latestCommitDate = latestCandidateCommit?.commit?.author?.date,
                    latestCommitAuthor = latestCandidateCommit?.commit?.author?.name,
                    isDone = ahead == 0 || candidate in mergedBranchesSession
                )
            }
            // Show branches needing merge first, then done/up-to-date branches
            branchSyncItems = scanned.sortedWith(compareBy<BranchSyncItem> { it.isDone }.thenByDescending { it.aheadBy })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            pullInspectError = if (failure is retrofit2.HttpException) {
                val errBody = withContext(Dispatchers.IO) { failure.response()?.errorBody()?.string() }
                githubWorkflowHttpError("checking updates for '$targetBranch'", failure.code(), errBody)
            } else failure.message ?: "Unable to fetch updates from GitHub"
        } finally {
            scanningBranches = false
            pullInspectLoading = false
        }
    }

    suspend fun inspectMergePair(headBranch: String, baseBranch: String) {
        if (headBranch.isBlank() || baseBranch.isBlank() || headBranch == baseBranch) {
            mergeCompare = null
            mergeSourceChecks = emptyList()
            matchingOpenPr = null
            mergeSourceLatestCommit = null
            mergeTargetLatestCommit = null
            mergeCompareError = if (headBranch == baseBranch) "Choose two different branches to compare & merge." else null
            return
        }
        mergeCompareLoading = true
        mergeCompareError = null
        // Clear the previous pair before loading the new comparison. Otherwise
        // the old ahead count can leave Merge enabled for a different pair.
        mergeCompare = null
        mergeSourceChecks = emptyList()
        matchingOpenPr = null
        mergeSourceLatestCommit = null
        mergeTargetLatestCommit = null
        mergeActionError = null
        mergeOutcome = null
        mergeConflictDetected = false
        try {
            val token = runCatching { TokenStore(context).getToken() }.getOrNull()
            val api = GitHubApiFactory.create(token)
            val cmp = api.compareBranches(owner, repo, Uri.encode(baseBranch, "/"), Uri.encode(headBranch, "/"))
            mergeCompare = cmp

            val sourceHead = cmp.commits.lastOrNull() ?: runCatching {
                api.commits(owner, repo, branch = headBranch, perPage = 1, page = 1).firstOrNull()
            }.getOrNull()
            mergeSourceLatestCommit = sourceHead
            mergeTargetLatestCommit = runCatching {
                api.commits(owner, repo, branch = baseBranch, perPage = 1, page = 1).firstOrNull()
            }.getOrNull()

            val headSha = sourceHead?.sha ?: runCatching {
                api.branchDetail(owner, repo, Uri.encode(headBranch, "/")).commit?.sha
            }.getOrNull()
            mergeSourceChecks = headSha?.let { sha ->
                runCatching { api.checkRuns(owner, repo, sha).check_runs }.getOrDefault(emptyList())
            } ?: emptyList()

            val existingPr = pullRequests.firstOrNull {
                it.state == "open" && it.head?.ref == headBranch && it.base?.ref == baseBranch
            }
            matchingOpenPr = if (existingPr != null) {
                runCatching { api.pullRequestDetail(owner, repo, existingPr.number) }.getOrNull()
            } else {
                null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            mergeCompare = null
            mergeCompareError = if (failure is retrofit2.HttpException) {
                val errBody = withContext(Dispatchers.IO) { failure.response()?.errorBody()?.string() }
                githubWorkflowHttpError("comparing '$baseBranch...$headBranch'", failure.code(), errBody)
            } else failure.message ?: "Unable to compare branches"
        } finally {
            mergeCompareLoading = false
        }
    }

    LaunchedEffect(activeTab, pullBranch, pullReloadNonce) {
        if (activeTab == 0) inspectPullBranch(pullBranch)
    }

    LaunchedEffect(activeTab, mergeSource, mergeTarget, mergeReloadNonce) {
        if (activeTab == 1) inspectMergePair(mergeSource.trim(), mergeTarget.trim())
    }

    suspend fun pullBranchToPhone(targetBranch: String, knownSha: String?, knownDate: String?): LocalRepoCopy {
        val token = runCatching { TokenStore(context).getToken() }.getOrNull()
        val api = GitHubApiFactory.create(token)
        val shaToStore = knownSha ?: runCatching {
            api.branchDetail(owner, repo, Uri.encode(targetBranch, "/")).commit?.sha
        }.getOrNull()
        val preserveSet = if (preserveLocalEdits) localEditedPaths.toSet() else emptySet()
        val copy = ArtifactDownloader.downloadRepoLocally(
            context = context,
            token = token,
            owner = owner,
            repo = repo,
            branch = targetBranch,
            preserveRelativePaths = preserveSet
        )
        val pulledAt = System.currentTimeMillis()
        val editor = prefs.edit()
            .putString("local_repo_path:$repository", copy.localDir.absolutePath)
            .putInt("local_repo_files:$repository", copy.fileCount)
            .putString("local_repo_branch:$repository", targetBranch)
            .putString("local_repo_zip_uri:$repository", copy.zipUri.toString())
            .putString("local_repo_zip_loc:$repository", copy.zipLocation)
            .putLong("local_repo_pulled_at:$repository", pulledAt)
        if (!shaToStore.isNullOrBlank()) {
            editor.putString("local_repo_sha:$repository", shaToStore)
        }
        if (!knownDate.isNullOrBlank()) {
            editor.putString("local_repo_remote_date:$repository", knownDate)
        }
        if (!preserveLocalEdits) {
            editor.remove("local_edited_paths:$repository")
        }
        editor.apply()
        runCatching {
            RepoAppIconFetcher.ensureRepoIcon(
                context = context,
                api = api,
                owner = owner,
                repo = repo,
                branch = targetBranch,
                localDirPath = copy.localDir.absolutePath,
                forceRefresh = true
            )
        }
        return copy
    }

    val busy = pullingNow || mergingNow

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Pull & Merge · $repo")
                Text(
                    "Sync AI tool pushes, inspect diffs & timestamps, and merge cleanly",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                Modifier.heightIn(max = 580.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TabRow(selectedTabIndex = activeTab) {
                    Tab(selected = activeTab == 0, onClick = { if (!busy) activeTab = 0 }, text = { Text("Pull Updates") })
                    Tab(selected = activeTab == 1, onClick = { if (!busy) activeTab = 1 }, text = { Text("Merge Branches") })
                }

                if (activeTab == 0) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Branch to pull", style = MaterialTheme.typography.labelLarge)
                        TextButton(
                            enabled = !pullInspectLoading && !pullingNow,
                            onClick = { pullReloadNonce++ }
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(" Check Now")
                        }
                    }
                    if (branchNames.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(branchNames.take(25), key = { "pull-b-$it" }) { candidate ->
                                FilterChip(
                                    selected = pullBranch == candidate,
                                    onClick = { if (!busy) pullBranch = candidate },
                                    label = { Text(candidate) }
                                )
                            }
                        }
                    }

                    if (pullInspectLoading || pullingNow) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }

                    pullInspectError?.let { err ->
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(err, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                                if (err.contains("401") || err.contains("403") || err.contains("token", ignoreCase = true)) {
                                    OutlinedButton(onClick = onNeedToken, modifier = Modifier.fillMaxWidth()) {
                                        Text("Update GitHub Token")
                                    }
                                }
                            }
                        }
                    }

                    // Detailed Sync Status Card with Done badge & timestamps
                    val remoteSha = remoteHeadCommit?.sha
                    val remoteShort = remoteSha?.take(7) ?: "?"
                    val remoteDateLabel = formatGitHubTimestamp(remoteHeadCommit?.commit?.author?.date)
                    val pulledDateLabel = formatEpochTimestamp(savedLocalPulledAt)
                    val sameBranchLocal = savedLocalBranch == pullBranch
                    val isUpToDate = sameBranchLocal && !savedLocalSha.isNullOrBlank() && savedLocalSha == remoteSha
                    val hasIncoming = sameBranchLocal && !savedLocalSha.isNullOrBlank() && remoteSha != null && savedLocalSha != remoteSha

                    Surface(
                        color = if (isUpToDate) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(
                            1.dp,
                            if (isUpToDate) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                            else MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SyncStatusPill(
                                    label = when {
                                        isUpToDate -> "✓ Pulled & Up to Date"
                                        hasIncoming -> "↓ Update Available"
                                        savedLocalPath.isNullOrBlank() -> "Not Pulled Yet"
                                        else -> "Different Branch Locally"
                                    },
                                    tint = when {
                                        isUpToDate -> MaterialTheme.colorScheme.primary
                                        hasIncoming -> MaterialTheme.colorScheme.secondary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                                Text(
                                    remoteShort,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            remoteHeadCommit?.let { head ->
                                val headline = head.commit?.message?.lineSequence()?.firstOrNull().orEmpty()
                                Text(
                                    "GitHub latest: $headline",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    "Author: ${head.commit?.author?.name ?: "Unknown"}" +
                                        (remoteDateLabel?.let { " · $it" }.orEmpty()),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            if (pulledDateLabel != null) {
                                Text(
                                    "Last pulled to phone: $pulledDateLabel" +
                                        (savedLocalBranch?.let { " · branch: $it" }.orEmpty()) +
                                        (savedLocalSha?.let { " (${it.take(7)})" }.orEmpty()),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isUpToDate) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Text(
                                    "Not yet downloaded to this phone.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            val (checkKey, checkText) = PullMergeLogic.summarizeCheckRuns(pullChecks)
                            Text(
                                "CI checks: $checkText",
                                style = MaterialTheme.typography.labelSmall,
                                color = when (checkKey) {
                                    "FAILED" -> MaterialTheme.colorScheme.error
                                    "PASSED" -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }

                    if (localEditedPaths.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Default.WarningAmber, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text("${localEditedPaths.size} unpushed local edit(s) found", style = MaterialTheme.typography.labelLarge)
                                }
                                Text(
                                    localEditedPaths.take(5).joinToString("\n") { "• $it" },
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Row(
                                    Modifier.fillMaxWidth().clickable { preserveLocalEdits = !preserveLocalEdits },
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(checked = preserveLocalEdits, onCheckedChange = { preserveLocalEdits = it })
                                    Text("Keep my local edited files during pull", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }

                    pullDoneCopy?.let { doneCopy ->
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(16.dp))
                                    Text(
                                        pullDoneMessage ?: "Pulled ${doneCopy.fileCount} files from '$pullBranch'.",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { onOpenLocalCopy(pullBranch, doneCopy) }) {
                                        Text("Browse Files")
                                    }
                                    if (isAndroidProject) {
                                        Button(onClick = { onTriggerBuildApk(pullBranch) }) {
                                            Text("Build APK")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // AI / Feature Branches with status, timestamps, and Done badges
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shape = MaterialTheme.shapes.medium,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Branches vs '$pullBranch'", style = MaterialTheme.typography.labelLarge)
                            if (scanningBranches && branchSyncItems.isEmpty()) {
                                Text("Checking branches and commit timestamps…", style = MaterialTheme.typography.bodySmall)
                            } else if (branchSyncItems.isEmpty()) {
                                Text(
                                    "No other branches in this repository.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                branchSyncItems.forEach { item ->
                                    val dateStr = formatGitHubTimestamp(item.latestCommitDate)
                                    Surface(
                                        color = if (item.isDone) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                                        else MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f),
                                        shape = MaterialTheme.shapes.small,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            Modifier.padding(8.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        item.branchName,
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    SyncStatusPill(
                                                        label = if (item.isDone) "✓ Merged / Done" else "↑ ${item.aheadBy} ahead",
                                                        tint = if (item.isDone) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                                                    )
                                                }
                                                item.latestCommitMessage?.let { msg ->
                                                    Text(
                                                        msg,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                Text(
                                                    buildString {
                                                        append(item.latestCommitAuthor ?: "Author")
                                                        if (dateStr != null) append(" · $dateStr")
                                                        if (!item.isDone && item.changedFileCount > 0) append(" · ${item.changedFileCount} file(s)")
                                                    },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (!item.isDone) {
                                                Button(
                                                    onClick = {
                                                        mergeSource = item.branchName
                                                        mergeTarget = pullBranch
                                                        if (!mergeMessageEditedByUser) {
                                                            mergeCommitMessage = PullMergeLogic.buildDefaultMergeCommitMessage(item.branchName, pullBranch)
                                                        }
                                                        deleteSourceAfterMerge = item.branchName != defaultBranch
                                                        mergeOutcome = null
                                                        mergeActionError = null
                                                        activeTab = 1
                                                    }
                                                ) { Text("Merge") }
                                            }
                                        }
                                    }
                                }
                            }

                            val relatedPrs = pullRequests.filter { it.base?.ref == pullBranch }.take(6)
                            if (relatedPrs.isNotEmpty()) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                                Text("Pull Requests → $pullBranch", style = MaterialTheme.typography.labelMedium)
                                relatedPrs.forEach { pr ->
                                    val prDone = pr.state != "open"
                                    val prTime = formatGitHubTimestamp(pr.updated_at ?: pr.created_at)
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    "#${pr.number} ${pr.head?.ref ?: "?"}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.Medium
                                                )
                                                SyncStatusPill(
                                                    label = if (prDone) "✓ Done" else "Open",
                                                    tint = if (prDone) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                                                )
                                            }
                                            Text(
                                                pr.title + (prTime?.let { " · $it" }.orEmpty()),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (!prDone) {
                                            TextButton(onClick = {
                                                mergeSource = pr.head?.ref.orEmpty().ifBlank { mergeSource }
                                                mergeTarget = pr.base?.ref.orEmpty().ifBlank { pullBranch }
                                                mergeStrategy = MergeStrategy.PR_MERGE
                                                if (!mergeMessageEditedByUser) {
                                                    mergeCommitMessage = "Merge PR #${pr.number}: ${pr.title}"
                                                }
                                                mergeOutcome = null
                                                activeTab = 1
                                            }) { Text("Review") }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Detailed commits & files preview
                    val incoming = pullIncomingCompare
                    val displayCommits = incoming?.commits?.takeIf { it.isNotEmpty() } ?: recentBranchCommits
                    val displayFiles = incoming?.files ?: latestCommitFiles
                    if (displayCommits.isNotEmpty() || displayFiles.isNotEmpty()) {
                        Text(
                            if (incoming != null) "Incoming Commits (${displayCommits.size}) & Changed Files (${displayFiles.size})"
                            else "Recent Commits (${displayCommits.size}) & Latest Changed Files (${displayFiles.size})",
                            style = MaterialTheme.typography.labelLarge
                        )
                        displayCommits.take(6).forEach { commit ->
                            val headline = commit.commit?.message?.lineSequence()?.firstOrNull() ?: "Commit"
                            val dateStr = formatGitHubTimestamp(commit.commit?.author?.date)
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(headline, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${commit.sha.take(7)} · ${commit.commit?.author?.name ?: "Author"}" +
                                            (dateStr?.let { " · $it" }.orEmpty()),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        DiffFilesSection(
                            files = displayFiles,
                            expandedMap = expandedDiffFiles,
                            keyPrefix = "pull"
                        )
                    }
                } else {
                    // TAB 1: MERGE BRANCHES / PR
                    val step2Ready = mergeCompare != null && !mergeCompareLoading
                    val step3Done = mergeOutcome != null || (mergeCompare != null && mergeCompare!!.ahead_by == 0)
                    val step4Done = mergeOutcome?.pulledLocal == true
                    MergeProgressBar(
                        branchesSelected = mergeSource.isNotBlank() && mergeTarget.isNotBlank() && mergeSource != mergeTarget,
                        diffChecked = step2Ready,
                        mergedDone = step3Done,
                        pulledDone = step4Done
                    )

                    Text("Merge FROM (AI / Source branch)", style = MaterialTheme.typography.labelLarge)
                    if (branchNames.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(branchNames.take(25), key = { "merge-src-$it" }) { candidate ->
                                val isMergedDone = candidate in mergedBranchesSession
                                FilterChip(
                                    selected = mergeSource == candidate,
                                    onClick = {
                                        if (!busy) {
                                            mergeSource = candidate
                                            deleteSourceAfterMerge = candidate != defaultBranch
                                            if (!mergeMessageEditedByUser) {
                                                mergeCommitMessage = PullMergeLogic.buildDefaultMergeCommitMessage(candidate, mergeTarget)
                                            }
                                            mergeOutcome = null
                                            mergeActionError = null
                                        }
                                    },
                                    label = { Text(if (isMergedDone) "✓ $candidate" else candidate) }
                                )
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedTextField(
                            value = mergeSource,
                            onValueChange = {
                                mergeSource = it
                                if (!mergeMessageEditedByUser) {
                                    mergeCommitMessage = PullMergeLogic.buildDefaultMergeCommitMessage(it, mergeTarget)
                                }
                                mergeOutcome = null
                                mergeActionError = null
                            },
                            label = { Text("Source branch (head)") },
                            singleLine = true,
                            enabled = !busy,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            enabled = !busy,
                            onClick = {
                                val oldSource = mergeSource
                                mergeSource = mergeTarget
                                mergeTarget = oldSource
                                deleteSourceAfterMerge = mergeSource != defaultBranch
                                if (!mergeMessageEditedByUser) {
                                    mergeCommitMessage = PullMergeLogic.buildDefaultMergeCommitMessage(mergeSource, mergeTarget)
                                }
                                mergeOutcome = null
                                mergeActionError = null
                            }
                        ) { Icon(Icons.Default.SwapVert, contentDescription = "Swap source and target") }
                        IconButton(
                            enabled = !busy && !mergeCompareLoading,
                            onClick = { mergeReloadNonce++ }
                        ) { Icon(Icons.Default.Refresh, contentDescription = "Refresh diff") }
                    }
                    mergeSourceLatestCommit?.let { srcCommit ->
                        val srcDate = formatGitHubTimestamp(srcCommit.commit?.author?.date)
                        Text(
                            "Source latest: ${srcCommit.sha.take(7)} · ${srcCommit.commit?.author?.name ?: "Author"}" +
                                (srcDate?.let { " · $it" }.orEmpty()),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Text("Merge INTO (Target branch)", style = MaterialTheme.typography.labelLarge)
                    if (branchNames.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(branchNames.take(25), key = { "merge-dst-$it" }) { candidate ->
                                FilterChip(
                                    selected = mergeTarget == candidate,
                                    onClick = {
                                        if (!busy) {
                                            mergeTarget = candidate
                                            if (!mergeMessageEditedByUser) {
                                                mergeCommitMessage = PullMergeLogic.buildDefaultMergeCommitMessage(mergeSource, candidate)
                                            }
                                            mergeOutcome = null
                                            mergeActionError = null
                                        }
                                    },
                                    label = { Text(candidate) }
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = mergeTarget,
                        onValueChange = {
                            mergeTarget = it
                            if (!mergeMessageEditedByUser) {
                                mergeCommitMessage = PullMergeLogic.buildDefaultMergeCommitMessage(mergeSource, it)
                            }
                            mergeOutcome = null
                            mergeActionError = null
                        },
                        label = { Text("Target branch (base)") },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    )
                    mergeTargetLatestCommit?.let { dstCommit ->
                        val dstDate = formatGitHubTimestamp(dstCommit.commit?.author?.date)
                        Text(
                            "Target latest: ${dstCommit.sha.take(7)} · ${dstCommit.commit?.author?.name ?: "Author"}" +
                                (dstDate?.let { " · $it" }.orEmpty()),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (mergeCompareLoading || mergingNow) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }

                    mergeCompareError?.let { err ->
                        Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        if (err.contains("401") || err.contains("403") || err.contains("token", ignoreCase = true)) {
                            OutlinedButton(onClick = onNeedToken, modifier = Modifier.fillMaxWidth()) {
                                Text("Update GitHub Token")
                            }
                        }
                    }

                    mergeCompare?.let { cmp ->
                        val stats = PullMergeLogic.summarizeDiffStats(cmp.files)
                        val (checkKey, checkText) = PullMergeLogic.summarizeCheckRuns(mergeSourceChecks)
                        val alreadyDone = cmp.ahead_by == 0
                        Surface(
                            color = if (alreadyDone) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (alreadyDone) {
                                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                                    }
                                    Text(
                                        if (alreadyDone) "Done — '$mergeTarget' already has all commits from '$mergeSource'"
                                        else "${cmp.ahead_by} commit(s) to merge · ${cmp.behind_by} behind",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    "${stats.fileCount} files (${stats.addedFiles} added, ${stats.modifiedFiles} edited, ${stats.removedFiles} deleted) · +${stats.totalAdditions} / -${stats.totalDeletions}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    "CI checks on $mergeSource: $checkText",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = when (checkKey) {
                                        "FAILED" -> MaterialTheme.colorScheme.error
                                        "PASSED" -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                                matchingOpenPr?.let { pr ->
                                    val mergeableText = when {
                                        pr.draft -> "PR #${pr.number} is Draft (not ready)"
                                        pr.mergeable == true -> "PR #${pr.number} is clean and mergeable"
                                        pr.mergeable == false -> "PR #${pr.number} has merge conflicts!"
                                        else -> "Open PR #${pr.number} found (${pr.mergeable_state ?: "checking"})"
                                    }
                                    Text(
                                        mergeableText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (pr.mergeable == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        if (cmp.commits.isNotEmpty()) {
                            Text("Commits from '$mergeSource' (${cmp.commits.size})", style = MaterialTheme.typography.labelLarge)
                            cmp.commits.take(8).forEach { commit ->
                                val headline = commit.commit?.message?.lineSequence()?.firstOrNull() ?: "Commit"
                                val dateStr = formatGitHubTimestamp(commit.commit?.author?.date)
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                                    shape = MaterialTheme.shapes.small,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(headline, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "${commit.sha.take(7)} · ${commit.commit?.author?.name ?: "Author"}" +
                                                (dateStr?.let { " · $it" }.orEmpty()),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        if (cmp.files.isNotEmpty()) {
                            Text("Changed Files Preview (${cmp.files.size})", style = MaterialTheme.typography.labelLarge)
                            DiffFilesSection(
                                files = cmp.files,
                                expandedMap = expandedDiffFiles,
                                keyPrefix = "merge"
                            )
                        }
                    }

                    HorizontalDivider()
                    Text("Merge Method", style = MaterialTheme.typography.labelLarge)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(MergeStrategy.entries, key = { it.name }) { strategy ->
                            FilterChip(
                                selected = mergeStrategy == strategy,
                                onClick = { if (!busy) mergeStrategy = strategy },
                                label = { Text(strategy.label) }
                            )
                        }
                    }
                    Text(
                        when (mergeStrategy) {
                            MergeStrategy.DIRECT -> "Merges '$mergeSource' directly into '$mergeTarget' in one step (no PR required)."
                            MergeStrategy.PR_MERGE -> "Uses or creates a PR and combines branches with a merge commit."
                            MergeStrategy.PR_SQUASH -> "Combines all commits from '$mergeSource' into 1 clean commit on '$mergeTarget'."
                            MergeStrategy.PR_REBASE -> "Replays each commit cleanly on top of '$mergeTarget'."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = mergeCommitMessage,
                        onValueChange = { mergeCommitMessage = it; mergeMessageEditedByUser = true },
                        label = { Text("Merge commit message / title") },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (mergeStrategy != MergeStrategy.DIRECT && matchingOpenPr == null) {
                        OutlinedTextField(
                            value = prBodyNote,
                            onValueChange = { prBodyNote = it },
                            label = { Text("Pull Request notes (optional)") },
                            minLines = 2,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (mergeSource.trim() != defaultBranch) {
                        Row(
                            Modifier.fillMaxWidth().clickable { if (!busy) deleteSourceAfterMerge = !deleteSourceAfterMerge },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = deleteSourceAfterMerge,
                                onCheckedChange = { if (!busy) deleteSourceAfterMerge = it }
                            )
                            Text("Delete source branch '$mergeSource' after merge", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable { if (!busy) pullLocalAfterMerge = !pullLocalAfterMerge },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = pullLocalAfterMerge,
                            onCheckedChange = { if (!busy) pullLocalAfterMerge = it }
                        )
                        Text("Pull merged '$mergeTarget' to phone after merge", style = MaterialTheme.typography.bodySmall)
                    }
                    Row(
                        Modifier.fillMaxWidth().clickable { if (!busy) switchTargetAfterMerge = !switchTargetAfterMerge },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = switchTargetAfterMerge,
                            onCheckedChange = { if (!busy) switchTargetAfterMerge = it }
                        )
                        Text("Switch active branch to '$mergeTarget' after merge", style = MaterialTheme.typography.bodySmall)
                    }

                    mergeActionError?.let { err ->
                        Surface(
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(16.dp))
                                    Text(err, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodySmall)
                                }
                                if (mergeConflictDetected) {
                                    OutlinedButton(
                                        onClick = {
                                            val cmpUrl = mergeCompare?.html_url
                                                ?: "https://github.com/$owner/$repo/compare/${Uri.encode(mergeTarget.trim(), "/")}...${Uri.encode(mergeSource.trim(), "/")}"
                                            onOpenUrl(cmpUrl)
                                        },
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text("Inspect Conflicts on GitHub") }
                                }
                                if (err.contains("401") || err.contains("403") || err.contains("token", ignoreCase = true)) {
                                    OutlinedButton(onClick = onNeedToken, modifier = Modifier.fillMaxWidth()) {
                                        Text("Update GitHub Token")
                                    }
                                }
                            }
                        }
                    }

                    mergeOutcome?.let { result ->
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(16.dp))
                                    Text(result.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    SyncStatusPill("✓ Merged", MaterialTheme.colorScheme.primary)
                                    if (result.deletedSource) SyncStatusPill("✓ Branch Deleted", MaterialTheme.colorScheme.primary)
                                    if (result.pulledLocal) SyncStatusPill("✓ Pulled Locally", MaterialTheme.colorScheme.primary)
                                }
                                formatEpochTimestamp(result.completedAtMillis)?.let { doneTime ->
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Icon(Icons.Default.Schedule, contentDescription = null, modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                                        Text("Completed: $doneTime", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                                    }
                                }
                                Text(result.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    result.localCopy?.let { copy ->
                                        OutlinedButton(onClick = { onOpenLocalCopy(result.targetBranch, copy) }) {
                                            Text("Browse Local")
                                        }
                                    }
                                    if (isAndroidProject) {
                                        Button(onClick = { onTriggerBuildApk(result.targetBranch) }) {
                                            Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Text(" Build APK")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (activeTab == 0) {
                Button(
                    enabled = !busy && pullBranch.isNotBlank(),
                    onClick = {
                        pullingNow = true
                        pullInspectError = null
                        pullDoneCopy = null
                        scope.launch {
                            try {
                                val target = pullBranch.trim()
                                val remoteSha = remoteHeadCommit?.sha
                                val remoteDate = remoteHeadCommit?.commit?.author?.date
                                val copy = pullBranchToPhone(target, remoteSha, remoteDate)
                                pullDoneCopy = copy
                                val preservedNote = if (copy.preservedCount > 0) " (kept ${copy.preservedCount} local edited file(s))" else ""
                                val nowText = formatEpochTimestamp(System.currentTimeMillis()) ?: "now"
                                pullDoneMessage = "Pulled '$target' (${copy.fileCount} files)$preservedNote · $nowText"
                                onPulledLocalCopy(target, remoteSha, copy)
                                pullReloadNonce++
                                Toast.makeText(context, "Pulled latest '$target'!", Toast.LENGTH_SHORT).show()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Throwable) {
                                pullInspectError = failure.message ?: "Unable to pull repository files"
                            } finally {
                                pullingNow = false
                            }
                        }
                    }
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(if (pullingNow) " Pulling…" else " Pull & Save")
                }
            } else {
                val headTrim = mergeSource.trim()
                val baseTrim = mergeTarget.trim()
                val hasCommitsToMerge = PullMergeLogic.hasCommitsToMerge(mergeCompare)
                Button(
                    enabled = !busy && !mergeCompareLoading && headTrim.isNotBlank() && baseTrim.isNotBlank() && headTrim != baseTrim && hasCommitsToMerge,
                    onClick = {
                        mergingNow = true
                        mergeActionError = null
                        mergeConflictDetected = false
                        mergeOutcome = null
                        scope.launch {
                            try {
                                val token = TokenStore(context).getToken()
                                    ?: throw IllegalStateException("Please sign in to GitHub first to merge branches.")
                                val api = GitHubApiFactory.create(token)
                                var mergedSha: String? = null
                                var summaryTitle = "Merge Complete!"
                                var summaryDetail = "Merged '$headTrim' into '$baseTrim'."

                                if (mergeStrategy == MergeStrategy.DIRECT) {
                                    val resp = api.mergeBranches(
                                        owner,
                                        repo,
                                        BranchMergeRequest(
                                            base = baseTrim,
                                            head = headTrim,
                                            commit_message = mergeCommitMessage.trim().ifBlank { null }
                                        )
                                    )
                                    val errBody = withContext(Dispatchers.IO) {
                                        if (!resp.isSuccessful && resp.code() != 204) resp.errorBody()?.string() else null
                                    }
                                    if (resp.code() == 204) {
                                        summaryTitle = "Already Up to Date"
                                        summaryDetail = "'$baseTrim' already contained all commits from '$headTrim'."
                                    } else if (!resp.isSuccessful) {
                                        if (resp.code() == 409) mergeConflictDetected = true
                                        mergeActionError = githubWorkflowHttpError("merging '$headTrim' into '$baseTrim'", resp.code(), errBody)
                                        return@launch
                                    } else {
                                        mergedSha = resp.body()?.sha
                                        summaryDetail = "Merged '$headTrim' into '$baseTrim'" +
                                            (mergedSha?.let { " (commit ${it.take(7)})." } ?: ".")
                                    }
                                } else {
                                    val existing = pullRequests.firstOrNull {
                                        it.state == "open" && it.head?.ref == headTrim && it.base?.ref == baseTrim
                                    }
                                    val prNumber = existing?.number ?: api.createPullRequest(
                                        owner,
                                        repo,
                                        CreatePullRequestRequest(
                                            title = mergeCommitMessage.trim().ifBlank { "Merge $headTrim into $baseTrim" },
                                            head = headTrim,
                                            base = baseTrim,
                                            body = prBodyNote.trim()
                                        )
                                    ).number
                                    val mergeResp = api.mergePullRequest(
                                        owner,
                                        repo,
                                        prNumber,
                                        MergePullRequestRequest(
                                            commit_title = mergeCommitMessage.trim().ifBlank { null },
                                            merge_method = mergeStrategy.prMethod ?: "merge"
                                        )
                                    )
                                    val errBody = withContext(Dispatchers.IO) {
                                        if (!mergeResp.isSuccessful) mergeResp.errorBody()?.string() else null
                                    }
                                    if (!mergeResp.isSuccessful || mergeResp.body()?.merged != true) {
                                        if (mergeResp.code() == 405 || mergeResp.code() == 409) mergeConflictDetected = true
                                        mergeActionError = githubWorkflowHttpError("merging PR #$prNumber", mergeResp.code(), errBody)
                                        return@launch
                                    }
                                    mergedSha = mergeResp.body()?.sha
                                    summaryDetail = "Merged PR #$prNumber ('$headTrim' → '$baseTrim' via ${mergeStrategy.label})" +
                                        (mergedSha?.let { " · ${it.take(7)}" } ?: "")
                                }

                                mergedBranchesSession = mergedBranchesSession + headTrim

                                var deletedBranch: String? = null
                                if (deleteSourceAfterMerge && headTrim != defaultBranch) {
                                    val delResp = runCatching {
                                        api.deleteBranch(owner, repo, Uri.encode(headTrim, "/"))
                                    }.getOrNull()
                                    if (delResp?.isSuccessful == true) {
                                        deletedBranch = headTrim
                                    }
                                }

                                var syncedCopy: LocalRepoCopy? = null
                                if (pullLocalAfterMerge) {
                                    syncedCopy = runCatching {
                                        pullBranchToPhone(baseTrim, mergedSha, null)
                                    }.getOrNull()
                                    if (syncedCopy != null) {
                                        summaryDetail += "\nPulled ${syncedCopy.fileCount} files from '$baseTrim' to phone."
                                        onPulledLocalCopy(baseTrim, mergedSha, syncedCopy)
                                    }
                                }

                                mergeOutcome = MergeOutcomeSummary(
                                    title = summaryTitle,
                                    detail = summaryDetail,
                                    targetBranch = baseTrim,
                                    mergedSha = mergedSha,
                                    completedAtMillis = System.currentTimeMillis(),
                                    deletedSource = deletedBranch != null,
                                    pulledLocal = syncedCopy != null,
                                    localCopy = syncedCopy
                                )
                                Toast.makeText(context, "Merged into $baseTrim!", Toast.LENGTH_SHORT).show()
                                onMerged(if (switchTargetAfterMerge) baseTrim else currentBranch, deletedBranch)
                                mergeReloadNonce++
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Throwable) {
                                if (failure is retrofit2.HttpException && (failure.code() == 409 || failure.code() == 405)) {
                                    mergeConflictDetected = true
                                }
                                mergeActionError = if (failure is retrofit2.HttpException) {
                                    val errBody = withContext(Dispatchers.IO) { failure.response()?.errorBody()?.string() }
                                    githubWorkflowHttpError("merging branches", failure.code(), errBody)
                                } else failure.message ?: "Unable to complete merge"
                            } finally {
                                mergingNow = false
                            }
                        }
                    }
                ) {
                    Icon(Icons.AutoMirrored.Filled.CallMerge, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(if (mergingNow) " Merging…" else " Merge Now")
                }
            }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun SyncStatusPill(label: String, tint: Color) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = tint.copy(alpha = 0.14f)
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = tint,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            maxLines = 1
        )
    }
}

@Composable
private fun MergeProgressBar(
    branchesSelected: Boolean,
    diffChecked: Boolean,
    mergedDone: Boolean,
    pulledDone: Boolean
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        listOf(
            "1. Pick" to branchesSelected,
            "2. Diff" to diffChecked,
            "3. Merge" to mergedDone,
            "4. Pull" to pulledDone
        ).forEach { (stepLabel, done) ->
            val tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            Surface(
                modifier = Modifier.weight(1f),
                shape = MaterialTheme.shapes.small,
                color = tint.copy(alpha = if (done) 0.16f else 0.08f)
            ) {
                Text(
                    if (done) "✓ ${stepLabel.substringAfter(". ")}" else stepLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = tint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun DiffFilesSection(
    files: List<CompareFile>,
    expandedMap: MutableMap<String, Boolean>,
    keyPrefix: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        files.take(25).forEach { file ->
            val key = "$keyPrefix:${file.filename}"
            val expanded = expandedMap[key] == true
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = MaterialTheme.shapes.small,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth().clickable {
                    if (!file.patch.isNullOrBlank()) expandedMap[key] = !expanded
                }
            ) {
                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(file.filename, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                            val tag = (file.status ?: "modified").uppercase()
                            Text(
                                "$tag · +${file.additions} / -${file.deletions}" +
                                    (file.previous_filename?.let { " (from $it)" }.orEmpty()),
                                style = MaterialTheme.typography.labelSmall,
                                color = when (file.status?.lowercase()) {
                                    "added" -> MaterialTheme.colorScheme.primary
                                    "removed", "deleted" -> MaterialTheme.colorScheme.error
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                        if (!file.patch.isNullOrBlank()) {
                            Icon(
                                if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = if (expanded) "Hide diff" else "Show diff",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (expanded && !file.patch.isNullOrBlank()) {
                        Column(
                            Modifier.fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
                                .padding(6.dp),
                            verticalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            file.patch.lineSequence().take(80).forEach { line ->
                                val lineColor = when {
                                    line.startsWith("+") && !line.startsWith("+++") -> MaterialTheme.colorScheme.primary
                                    line.startsWith("-") && !line.startsWith("---") -> MaterialTheme.colorScheme.error
                                    line.startsWith("@@") -> MaterialTheme.colorScheme.secondary
                                    else -> MaterialTheme.colorScheme.onSurface
                                }
                                Text(
                                    line,
                                    color = lineColor,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
                                )
                            }
                            if (file.patch.lineSequence().count() > 80) {
                                Text(
                                    "… [diff preview truncated]",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
        if (files.size > 25) {
            Text(
                "+ ${files.size - 25} more changed file(s)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
