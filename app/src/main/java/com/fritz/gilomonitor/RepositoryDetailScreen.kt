package com.fritz.gilomonitor

import android.content.Context
import android.content.ClipboardManager
import android.content.ClipData
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import android.net.Uri
import android.widget.Toast
import android.util.Base64
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import java.util.zip.ZipInputStream
import java.io.File
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.fritz.gilomonitor.github.*
import com.fritz.gilomonitor.security.TokenStore
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

private suspend fun awaitDispatchedWorkflowRun(
    api: GitHubApi,
    owner: String,
    repo: String,
    workflowId: Long,
    branch: String,
    baselineRunIds: Set<Long>
): WorkflowRun? {
    var latest: WorkflowRun? = null
    repeat(90) {
        val matchingRun = api.runs(owner, repo, perPage = 100, page = 1, branch = branch)
            .workflow_runs.firstOrNull { run ->
                run.id !in baselineRunIds &&
                    run.workflow_id == workflowId &&
                    run.event == "workflow_dispatch" &&
                    run.head_branch == branch
            }
        if (matchingRun != null) {
            latest = matchingRun
            if (matchingRun.status == "completed") return matchingRun
        }
        delay(2_000)
    }
    return latest
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepositoryDetailScreen(repository: String, onBack: () -> Unit, onSettings: () -> Unit = {}) {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val compactLayout = LocalGitMonCompact.current
    val prefs = remember { context.getSharedPreferences("gitmon_repositories", Context.MODE_PRIVATE) }
    val parts = remember(repository) { repository.split("/") }
    val repositoryUrl = "https://github.com/$repository"
    fun copyValue(label: String, value: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
    }
    var branch by remember { mutableStateOf(prefs.getString("branch:$repository", null) ?: "main") }
    var defaultBranch by remember { mutableStateOf("main") }
    var branches by remember { mutableStateOf<List<BranchInfo>>(emptyList()) }
    var runs by remember { mutableStateOf<List<WorkflowRun>>(emptyList()) }
    var commits by remember { mutableStateOf<List<CommitInfo>>(emptyList()) }
    var issues by remember { mutableStateOf<List<IssueInfo>>(emptyList()) }
    var pullRequests by remember { mutableStateOf<List<PullRequestInfo>>(emptyList()) }
    var releases by remember { mutableStateOf<List<ReleaseInfo>>(emptyList()) }
    var checks by remember { mutableStateOf<List<CheckRunInfo>>(emptyList()) }
    var languages by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var contributors by remember { mutableStateOf<List<ContributorInfo>>(emptyList()) }
    var rootFiles by remember { mutableStateOf<List<GitHubContent>>(emptyList()) }
    var androidProject by remember { mutableStateOf(false) }
    var explorerFiles by remember { mutableStateOf<List<GitHubContent>>(emptyList()) }
    var explorerPath by remember { mutableStateOf("") }
    var explorerLoading by remember { mutableStateOf(false) }
    var explorerError by remember { mutableStateOf<String?>(null) }
    var explorerQuery by remember { mutableStateOf("") }
    var explorerKindFilter by remember { mutableStateOf("All") }
    var workflows by remember { mutableStateOf<List<WorkflowInfo>>(emptyList()) }
    var apkWorkflows by remember { mutableStateOf<List<WorkflowInfo>>(emptyList()) }
    var apkWorkflowScanLoading by remember { mutableStateOf(false) }
    var apkWorkflowScanError by remember { mutableStateOf<String?>(null) }
    var pendingDispatch by remember { mutableStateOf<WorkflowInfo?>(null) }
    var pendingDispatchIsApk by remember { mutableStateOf(false) }
    var dispatchMessage by remember { mutableStateOf<String?>(null) }
    var browserFallbackUrl by remember { mutableStateOf<String?>(null) }
    var dispatchInputDialog by remember { mutableStateOf(false) }
    var dispatchInputs by remember { mutableStateOf<List<WorkflowDispatchInput>>(emptyList()) }
    var dispatchInputValues by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var dispatchWorkflow by remember { mutableStateOf<WorkflowInfo?>(null) }
    var jobs by remember { mutableStateOf<List<WorkflowJob>>(emptyList()) }
    var artifacts by remember { mutableStateOf<List<WorkflowArtifact>>(emptyList()) }
    var artifactProgress by remember { mutableStateOf<Map<Long, Int>>(emptyMap()) }
    var artifactMessages by remember { mutableStateOf<Map<Long, String>>(emptyMap()) }
    var artifactBusy by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var artifactJobs by remember { mutableStateOf<Map<Long, Job>>(emptyMap()) }
    var expandedRun by remember { mutableStateOf<Long?>(null) }
    var runDetailsRequestId by remember { mutableIntStateOf(0) }
    var runDetailsLoading by remember { mutableStateOf(false) }
    var issueDetailsRequestId by remember { mutableIntStateOf(0) }
    var prDetailsRequestId by remember { mutableIntStateOf(0) }
    var compareBranch by remember { mutableStateOf<String?>(null) }
    var compareResult by remember { mutableStateOf<CompareResponse?>(null) }
    var comparePicker by remember { mutableStateOf(false) }
    var branchPicker by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var sectionWarnings by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingAction by remember { mutableStateOf<Pair<Long, String>?>(null) }
    var logTitle by remember { mutableStateOf<String?>(null) }
    var logContent by remember { mutableStateOf<String?>(null) }
    var createIssueDialog by remember { mutableStateOf(false) }
    var selectedIssue by remember { mutableStateOf<IssueInfo?>(null) }
    var issueEditTitle by remember { mutableStateOf("") }
    var issueEditBody by remember { mutableStateOf("") }
    var issueCommentText by remember { mutableStateOf("") }
    var issueComments by remember { mutableStateOf<List<IssueCommentInfo>>(emptyList()) }
    var issueManageLoading by remember { mutableStateOf(false) }
    var newIssueTitle by remember { mutableStateOf("") }
    var newIssueBody by remember { mutableStateOf("") }
    var issueSubmitting by remember { mutableStateOf(false) }
    var selectedPr by remember { mutableStateOf<PullRequestDetail?>(null) }
    var prReviews by remember { mutableStateOf<List<PullRequestReviewInfo>>(emptyList()) }
    var prFiles by remember { mutableStateOf<List<PullRequestFileInfo>>(emptyList()) }
    var prLoading by remember { mutableStateOf(false) }
    var branchPage by remember { mutableIntStateOf(1) }
    var issuePage by remember { mutableIntStateOf(1) }
    var pullRequestPage by remember { mutableIntStateOf(1) }
    var releasePage by remember { mutableIntStateOf(1) }
    var commitPage by remember { mutableIntStateOf(1) }
    var contributorPage by remember { mutableIntStateOf(1) }
    var runPage by remember { mutableIntStateOf(1) }
    var loadingMore by remember { mutableStateOf<String?>(null) }
    var paginationRequestId by remember { mutableIntStateOf(0) }
    var hasMoreBranches by remember { mutableStateOf(true) }
    var hasMoreIssues by remember { mutableStateOf(true) }
    var hasMorePullRequests by remember { mutableStateOf(true) }
    var hasMoreReleases by remember { mutableStateOf(true) }
    var hasMoreCommits by remember { mutableStateOf(true) }
    var hasMoreContributors by remember { mutableStateOf(true) }
    var hasMoreRuns by remember { mutableStateOf(true) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var explorerSubTab by remember { mutableIntStateOf(0) }
    var actionsSubTab by remember { mutableIntStateOf(0) }
    var communitySubTab by remember { mutableIntStateOf(0) }
    var androidBuildPicker by remember { mutableStateOf(false) }
    var generateBuildWorkflowConfirm by remember { mutableStateOf(false) }
    var generatingBuildWorkflow by remember { mutableStateOf(false) }
    var pendingApkUri by remember { mutableStateOf<Uri?>(null) }
    var explorerRequestId by remember { mutableIntStateOf(0) }
    var previewRequestId by remember { mutableIntStateOf(0) }
    var previewTitle by remember { mutableStateOf<String?>(null) }
    var previewContent by remember { mutableStateOf<String?>(null) }
    var previewError by remember { mutableStateOf<String?>(null) }
    var previewLoading by remember { mutableStateOf(false) }
    val installSettingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val selected = pendingApkUri
        if (selected != null) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()) {
                pendingApkUri = null
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_INSTALL_PACKAGE)
                        .setDataAndType(selected, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure { Toast.makeText(context, "Unable to open APK installer: ${it.message}", Toast.LENGTH_LONG).show() }
            } else {
                Toast.makeText(context, "Permission was not granted. Allow GitMon to install unknown apps, then return here and tap Install APK again.", Toast.LENGTH_LONG).show()
            }
        }
    }
    val apkInstaller = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { selected ->
        if (selected != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                pendingApkUri = selected
                installSettingsLauncher.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")))
            } else runCatching {
                context.startActivity(Intent(Intent.ACTION_INSTALL_PACKAGE)
                    .setDataAndType(selected, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { Toast.makeText(context, "Unable to open APK installer: ${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    suspend fun <T> loadSection(label: String, fallback: T, request: suspend () -> T): T {
        return try {
            request()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            val detail = if (failure is retrofit2.HttpException) "HTTP ${failure.code()}" else
                failure.message ?: "request failed"
            sectionWarnings = sectionWarnings + "$label unavailable ($detail)"
            fallback
        }
    }

    suspend fun loadNextPage(section: String) {
        if (loadingMore != null || parts.size != 2) return
        loadingMore = section
        val requestId = ++paginationRequestId
        try {
            val api = GitHubApiFactory.create(runCatching { TokenStore(context).getToken() }.getOrNull())
            when (section) {
                "branches" -> {
                    val page = branchPage + 1
                    val next = api.branches(parts[0], parts[1], perPage = 100, page = page)
                    if (requestId != paginationRequestId) return
                    branches = (branches + next).distinctBy { it.name }
                    branchPage = page
                    hasMoreBranches = next.size == 100
                }
                "issues" -> {
                    val page = issuePage + 1
                    val response = api.issues(parts[0], parts[1], perPage = 30, page = page)
                    if (requestId != paginationRequestId) return
                    val next = response.filter { it.pull_request == null }
                    issues = (issues + next).distinctBy { it.number }
                    issuePage = page
                    hasMoreIssues = response.size == 30
                }
                "pulls" -> {
                    val page = pullRequestPage + 1
                    val next = api.pullRequests(parts[0], parts[1], perPage = 30, page = page)
                    if (requestId != paginationRequestId) return
                    pullRequests = (pullRequests + next).distinctBy { it.number }
                    pullRequestPage = page
                    hasMorePullRequests = next.size == 30
                }
                "releases" -> {
                    val page = releasePage + 1
                    val next = api.releases(parts[0], parts[1], perPage = 20, page = page)
                    if (requestId != paginationRequestId) return
                    releases = (releases + next).distinctBy { it.id }
                    releasePage = page
                    hasMoreReleases = next.size == 20
                }
                "contributors" -> {
                    val page = contributorPage + 1
                    val next = api.contributors(parts[0], parts[1], perPage = 10, page = page)
                    if (requestId != paginationRequestId) return
                    contributors = (contributors + next).distinctBy { it.login }
                    contributorPage = page
                    hasMoreContributors = next.size == 10
                }
                "commits" -> {
                    val page = commitPage + 1
                    val next = api.commits(parts[0], parts[1], branch = branch, perPage = 10, page = page)
                    if (requestId != paginationRequestId) return
                    commits = (commits + next).distinctBy { it.sha }
                    commitPage = page
                    hasMoreCommits = next.size == 10
                }
                "runs" -> {
                    val page = runPage + 1
                    val next = api.runs(parts[0], parts[1], perPage = 20, page = page, branch = branch).workflow_runs
                    if (requestId != paginationRequestId) return
                    runs = (runs + next).distinctBy { it.id }
                    runPage = page
                    hasMoreRuns = next.size == 20
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Toast.makeText(context, failure.message ?: "Unable to load more $section", Toast.LENGTH_LONG).show()
        } finally {
            if (requestId == paginationRequestId) loadingMore = null
        }
    }

    suspend fun load() {
        if (parts.size != 2) { error = "Invalid repository name"; loading = false; return }
        loading = true
        error = null
        sectionWarnings = emptyList()
        paginationRequestId++
        loadingMore = null
        explorerRequestId++
        runDetailsRequestId++
        runDetailsLoading = false
        issueDetailsRequestId++
        prDetailsRequestId++
        explorerLoading = false
        previewRequestId++
        previewLoading = false
        try {
            val token = runCatching { TokenStore(context).getToken() }.getOrNull()
            val api = GitHubApiFactory.create(token)
            val repoInfo = api.repository(parts[0], parts[1])
            defaultBranch = repoInfo.default_branch.ifBlank { "main" }
            val savedBranch = prefs.getString("branch:$repository", null)
            if (savedBranch == null && repoInfo.default_branch.isNotBlank()) {
                branch = repoInfo.default_branch
                prefs.edit().putString("branch:$repository", branch).apply()
            }
            // Branch enumeration requires Contents: read on fine-grained tokens.
            // Do not abort the entire repository workspace when that optional endpoint is denied.
            val loadedBranches = loadSection("Branches (Contents: read)", emptyList()) {
                api.branches(parts[0], parts[1], perPage = 100, page = 1)
            }
            branches = loadedBranches
            branchPage = 1
            hasMoreBranches = loadedBranches.size == 100
            if (loadedBranches.isNotEmpty() && loadedBranches.none { it.name == branch }) {
                branch = loadedBranches.first().name
                prefs.edit().putString("branch:$repository", branch).apply()
            } else if (loadedBranches.isEmpty() && (branch.isBlank() || savedBranch == null)) {
                branch = repoInfo.default_branch.ifBlank { "main" }
                prefs.edit().putString("branch:$repository", branch).apply()
            }
            runs = loadSection("Workflow runs", runs) { api.runs(parts[0], parts[1], perPage = 20, page = 1, branch = branch).workflow_runs }
            runPage = 1
            hasMoreRuns = runs.size == 20
            workflows = loadSection("Workflows", workflows) { api.workflows(parts[0], parts[1]).workflows }
            commits = loadSection("Commits", commits) { api.commits(parts[0], parts[1], branch = branch, perPage = 10, page = 1) }
            commitPage = 1
            hasMoreCommits = commits.size == 10
            val firstIssuePage = loadSection("Issues", emptyList()) { api.issues(parts[0], parts[1], perPage = 30, page = 1) }
            if (firstIssuePage.isNotEmpty() || issues.isEmpty()) issues = firstIssuePage.filter { it.pull_request == null }
            issuePage = 1
            hasMoreIssues = firstIssuePage.size == 30
            pullRequests = loadSection("Pull requests", pullRequests) { api.pullRequests(parts[0], parts[1], perPage = 30, page = 1) }
            pullRequestPage = 1
            hasMorePullRequests = pullRequests.size == 30
            releases = loadSection("Releases", releases) { api.releases(parts[0], parts[1], perPage = 20, page = 1) }
            releasePage = 1
            hasMoreReleases = releases.size == 20
            languages = loadSection("Languages", languages) { api.languages(parts[0], parts[1]) }
            contributors = loadSection("Contributors", contributors) { api.contributors(parts[0], parts[1], perPage = 10, page = 1) }
            contributorPage = 1
            hasMoreContributors = contributors.size == 10
            rootFiles = loadSection("Repository files", rootFiles) { api.rootContents(parts[0], parts[1], branch) }
            androidProject = loadSection("Android project detection", AndroidProjectDetection.isAndroidProject(rootFiles)) {
                AndroidProjectDetection.detect(api, parts[0], parts[1], branch, rootFiles)
            }
            explorerFiles = rootFiles
            explorerPath = ""
            explorerError = null
            checks = commits.firstOrNull()?.let { sha -> loadSection("Commit checks", checks) { api.checkRuns(parts[0], parts[1], sha.sha).check_runs } } ?: emptyList()
            expandedRun?.let { id ->
                jobs = loadSection("Workflow jobs", jobs) { api.jobs(parts[0], parts[1], id).jobs }
                artifacts = loadSection("Build artifacts", artifacts) {
                    api.artifacts(parts[0], parts[1], id).artifacts.filterNot { it.expired }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            error = when (t) {
                is retrofit2.HttpException -> "GitHub API error ${t.code()}: ${t.message()}"
                else -> t.message ?: "Unable to load repository data"
            }
        } finally { loading = false }
    }

    fun previewFile(file: GitHubContent) {
        val extension = file.name.substringAfterLast('.', "").lowercase()
        val textExtensions = setOf("kt", "kts", "java", "xml", "json", "yaml", "yml", "md", "txt",
            "gradle", "properties", "toml", "sh", "bat", "ps1", "py", "js", "ts", "html", "css",
            "c", "h", "cpp", "sql", "gitignore", "pro", "cfg", "ini")
        if (extension !in textExtensions && file.name !in setOf("Dockerfile", "Makefile", ".gitignore", ".editorconfig")) {
            file.html_url?.let { uri.openUri(it) }
            return
        }
        val requestId = ++previewRequestId
        previewTitle = file.path
        previewContent = null
        previewError = null
        previewLoading = true
        scope.launch {
            try {
                if (file.size > 256L * 1024L) throw IllegalStateException("File is larger than the 256 KB in-app preview limit. Open it on GitHub instead.")
                val api = GitHubApiFactory.create(runCatching { TokenStore(context).getToken() }.getOrNull())
                val response = api.fileContent(parts[0], parts[1], Uri.encode(file.path, "/"), branch)
                if (!response.encoding.equals("base64", true) || response.content.isNullOrBlank()) {
                    throw IllegalStateException("GitHub did not return previewable text for this file.")
                }
                val decoded = Base64.decode(response.content, Base64.DEFAULT).toString(Charsets.UTF_8)
                if (requestId == previewRequestId) {
                    previewContent = decoded.take(80000)
                    if (decoded.length > 80000) previewError = "Preview truncated at 80,000 characters."
                }
            } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
                if (requestId == previewRequestId) previewError = failure.message ?: "Unable to preview file"
            } finally {
                if (requestId == previewRequestId) previewLoading = false
            }
        }
    }

    suspend fun loadExplorer(path: String) {
        val requestId = ++explorerRequestId
        explorerLoading = true
        explorerError = null
        try {
            val api = GitHubApiFactory.create(runCatching { TokenStore(context).getToken() }.getOrNull())
            val safePath = Uri.encode(path, "/")
            val result = if (path.isBlank()) api.rootContents(parts[0], parts[1], branch)
                else api.directoryContents(parts[0], parts[1], safePath, branch)
            if (requestId == explorerRequestId) {
                explorerFiles = result
                explorerPath = path
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
            if (requestId == explorerRequestId) explorerError = when (t) {
                is retrofit2.HttpException -> "Unable to open folder (${t.code()})"
                else -> t.message ?: "Unable to open folder"
            }
        } finally {
            if (requestId == explorerRequestId) explorerLoading = false
        }
    }

    LaunchedEffect(repository, branch) { load() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                val destinations = listOf(
                    Triple("Overview", Icons.Default.Home, 0),
                    Triple("Actions", Icons.Default.PlayArrow, 1),
                    Triple("Explorer", Icons.Default.FolderOpen, 2),
                    Triple("Community", Icons.Default.People, 3)
                )
                destinations.forEach { (label, icon, index) ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = { Icon(icon, contentDescription = null) },
                        label = { Text(label, maxLines = 1) },
                        alwaysShowLabel = !compactLayout
                    )
                }
            }
        },
        topBar = {
            TopAppBar(
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(repository, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        Text("REPOSITORY WORKSPACE", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Back") } },
                actions = {
                    IconButton(onClick = { scope.launch { load() } }) { Icon(Icons.Default.Refresh, contentDescription = "Refresh") }
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, contentDescription = "Settings") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(if (compactLayout) 8.dp else 14.dp),
            contentPadding = PaddingValues(
                start = if (compactLayout) 12.dp else 18.dp,
                end = if (compactLayout) 12.dp else 18.dp,
                top = if (compactLayout) 8.dp else 12.dp,
                bottom = 18.dp
            )
        ) {
            if (selectedTab == 0) item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Repository", style = MaterialTheme.typography.titleMedium)
                        Text(repository, style = MaterialTheme.typography.titleLarge)
                        Text(repositoryUrl, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { copyValue("Repository name", repository) }) { Text("Copy name") }
                            TextButton(onClick = { copyValue("Repository URL", repositoryUrl) }) { Text("Copy link") }
                            TextButton(onClick = {
                                val compact = buildString {
                                    appendLine("Repository: $repository")
                                    appendLine("URL: $repositoryUrl")
                                    appendLine("Branch: $branch")
                                    appendLine("Workflow runs: ${runs.size}")
                                    appendLine("Recent commits: ${commits.size}")
                                    appendLine("Open issues: ${issues.size}")
                                    appendLine("Open pull requests: ${pullRequests.size}")
                                    runs.firstOrNull()?.let { appendLine("Latest workflow: ${it.name ?: it.display_title ?: "Workflow"} — ${it.conclusion ?: it.status ?: "unknown"}") }
                                    commits.firstOrNull()?.let { appendLine("Latest commit: ${it.sha.take(7)} — ${it.commit?.message?.lineSequence()?.firstOrNull().orEmpty()}") }
                                }.trim()
                                copyValue("Repository details", compact)
                            }) { Text("Copy details") }
                        }
                    }
                }
            }
            if (selectedTab == 0 && androidProject) item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Android project detected", style = MaterialTheme.typography.titleMedium)
                        Text("A Gradle Android application module was found. GitMon can use an existing APK workflow or create a small build workflow for this repository.", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                androidBuildPicker = true
                                apkWorkflowScanLoading = true
                                apkWorkflowScanError = null
                                apkWorkflows = emptyList()
                                scope.launch {
                                    try {
                                        val api = GitHubApiFactory.create(runCatching { TokenStore(context).getToken() }.getOrNull())
                                        // Re-query instead of disabling Build APK when the initial background
                                        // workflow load failed or was denied by GitHub permissions.
                                        val availableWorkflows = api.workflows(parts[0], parts[1]).workflows
                                        workflows = availableWorkflows
                                        if (availableWorkflows.isEmpty()) {
                                            apkWorkflowScanError = "GitHub returned no workflows. Check that Actions is enabled and the token has Actions: read access for this repository."
                                        } else {
                                            val eligible = mutableListOf<WorkflowInfo>()
                                            val unreadable = mutableListOf<String>()
                                            availableWorkflows.forEach { workflow ->
                                                try {
                                                    // GitHub requires workflow_dispatch definitions to be present on the repository default branch.
                                                    // The dispatch request below still targets the user's selected branch.
                                                    val workflowRef = defaultBranch.ifBlank { "main" }
                                                    val definition = api.workflowFile(parts[0], parts[1], Uri.encode(workflow.path, "/"), workflowRef)
                                                    val yaml = if (definition.encoding.equals("base64", true)) {
                                                        Base64.decode(definition.content.replace("\\n", ""), Base64.DEFAULT).toString(Charsets.UTF_8)
                                                    } else definition.content
                                                    if (WorkflowValidation.supportsManualDispatch(yaml) &&
                                                        WorkflowValidation.buildsAndroidApkArtifact(yaml)) eligible += workflow
                                                } catch (cancelled: CancellationException) {
                                                    throw cancelled
                                                } catch (failure: Throwable) {
                                                    unreadable += workflow.name + ": " + (failure.message ?: "not readable on default branch $defaultBranch")
                                                }
                                            }
                                            apkWorkflows = eligible
                                            if (eligible.isEmpty()) apkWorkflowScanError = buildString {
                                                append("No eligible APK workflow was found on the repository default branch '$defaultBranch'. ")
                                                append("The workflow must declare workflow_dispatch, run an Android APK Gradle task, and upload the APK with actions/upload-artifact.")
                                                if (unreadable.isNotEmpty()) append("\nSome workflows could not be inspected: " + unreadable.take(3).joinToString("; "))
                                            }
                                        }
                                    } catch (failure: Throwable) {
                                        apkWorkflowScanError = if (failure is retrofit2.HttpException) {
                                            githubWorkflowHttpError("reading the repository's workflow list", failure.code(), failure.response()?.errorBody()?.string())
                                        } else failure.message ?: "Unable to inspect repository workflows."
                                    } finally {
                                        apkWorkflowScanLoading = false
                                    }
                                }
                            }, enabled = !apkWorkflowScanLoading) { Text(if (apkWorkflowScanLoading) "Checking…" else "Build APK") }
                            OutlinedButton(onClick = { apkInstaller.launch(arrayOf("application/vnd.android.package-archive")) }) { Text("Install APK") }
                        }
                        Text("Install APK opens Android's file picker to select an APK already downloaded to this device.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (selectedTab == 0 || selectedTab == 1 || selectedTab == 2) item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Selected branch", style = MaterialTheme.typography.labelMedium)
                        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Text(branch, style = MaterialTheme.typography.titleMedium)
                            TextButton(onClick = { branchPicker = true }) { Text("Change branch") }
                        }
                        Text("${runs.size} recent workflow runs · ${commits.size} recent commits",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (selectedTab == 2) item {
                ScrollableTabRow(selectedTabIndex = explorerSubTab, edgePadding = 0.dp) {
                    listOf("Files", "Insights", "Commits", "Compare").forEachIndexed { index, label ->
                        Tab(selected = explorerSubTab == index, onClick = { explorerSubTab = index },
                            text = { Text(label) })
                    }
                }
            }
            if (selectedTab == 2 && explorerSubTab == 3) item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Branch comparison", style = MaterialTheme.typography.titleMedium)
                        Text("Compare $branch with another branch to review commits and changed files.",
                            style = MaterialTheme.typography.bodySmall)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(compareBranch?.let { "$branch → $it" } ?: "No comparison selected",
                                style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = { comparePicker = true }) { Text("Choose branch") }
                        }
                        compareResult?.let { result ->
                            Text("${result.ahead_by} ahead · ${result.behind_by} behind · ${result.total_commits} commits",
                                style = MaterialTheme.typography.labelMedium)
                            Text("${result.files.size} changed files in comparison",
                                style = MaterialTheme.typography.labelSmall)
                            result.files.take(12).forEach { file ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(file.filename, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                    Text("+${file.additions} / -${file.deletions}",
                                        style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
            if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
            if (sectionWarnings.isNotEmpty()) item {
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Some repository data could not be loaded", style = MaterialTheme.typography.titleSmall)
                        sectionWarnings.forEach { warning -> Text("• $warning", style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }

            if (selectedTab == 1) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Automation center", style = MaterialTheme.typography.headlineSmall)
                    Text("Dispatch workflows, inspect execution history, diagnose jobs and manage build artifacts.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WorkspaceMetric("Runs", runs.size, Modifier.weight(1f))
                        WorkspaceMetric("Active", runs.count { it.status == "in_progress" || it.status == "queued" }, Modifier.weight(1f))
                        WorkspaceMetric("Workflows", workflows.size, Modifier.weight(1f))
                    }
                    ScrollableTabRow(selectedTabIndex = actionsSubTab, edgePadding = 0.dp) {
                        listOf("Run history", "Workflows").forEachIndexed { index, label ->
                            Tab(selected = actionsSubTab == index, onClick = { actionsSubTab = index },
                                text = { Text(label) })
                        }
                    }
                }
            }
            if (actionsSubTab == 1) item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Run a workflow", style = MaterialTheme.typography.titleMedium)
                        Text("Dispatch a workflow on branch " + branch, style = MaterialTheme.typography.bodySmall)
                        if (workflows.isEmpty()) Text("No workflows available or token lacks Actions read permission.",
                            style = MaterialTheme.typography.bodySmall)
                        workflows.forEach { workflow ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text(workflow.name, style = MaterialTheme.typography.bodyMedium)
                                    Text(workflow.path + " · " + workflow.state, style = MaterialTheme.typography.labelSmall)
                                }
                                TextButton(onClick = { pendingDispatchIsApk = false; pendingDispatch = workflow }) { Text("Run") }
                            }
                        }
                    }
                }
            }
            if (actionsSubTab == 0) item { Text("Workflow history", style = MaterialTheme.typography.titleLarge) }
            if (actionsSubTab == 0 && !loading && runs.isEmpty()) item { Text("No workflow runs found for this branch.") }
            if (actionsSubTab == 0 && hasMoreRuns) item {
                TextButton(enabled = loadingMore == null, onClick = { scope.launch { loadNextPage("runs") } }) {
                    Text(if (loadingMore == "runs") "Loading…" else "Load more workflow runs")
                }
            }
            if (actionsSubTab == 0) items(runs, key = { it.id }) { run ->
                val expanded = expandedRun == run.id
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(run.name ?: run.display_title ?: "Workflow run", style = MaterialTheme.typography.titleMedium)
                                Text("#${run.run_number ?: run.id} · ${run.event ?: "unknown event"}",
                                    style = MaterialTheme.typography.labelSmall)
                            }
                            Text((run.conclusion ?: run.status ?: "unknown").uppercase(),
                                color = when (run.conclusion) {
                                    "success" -> MaterialTheme.colorScheme.primary
                                    "failure" -> MaterialTheme.colorScheme.error
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }, style = MaterialTheme.typography.labelMedium)
                        }
                        run.head_commit?.message?.lineSequence()?.firstOrNull()?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                scope.launch {
                                    val requestId = ++runDetailsRequestId
                                    expandedRun = if (expanded) null else run.id
                                    jobs = emptyList(); artifacts = emptyList()
                                    runDetailsLoading = !expanded
                                    if (!expanded) {
                                        try {
                                            val api = GitHubApiFactory.create(runCatching { TokenStore(context).getToken() }.getOrNull())
                                            val loadedJobs = api.jobs(parts[0], parts[1], run.id).jobs
                                            val loadedArtifacts = api.artifacts(parts[0], parts[1], run.id).artifacts.filterNot { it.expired }
                                            if (requestId == runDetailsRequestId && expandedRun == run.id) {
                                                jobs = loadedJobs
                                                artifacts = loadedArtifacts
                                            }
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (t: Throwable) {
                                            if (requestId == runDetailsRequestId) error = t.message ?: "Unable to load run details"
                                        } finally {
                                            if (requestId == runDetailsRequestId) runDetailsLoading = false
                                        }
                                    }
                                }
                            }) { Text(if (expanded) "Hide details" else "Inspect jobs & artifacts") }
                            run.html_url?.let { link -> TextButton(onClick = { uri.openUri(link) }) { Text("GitHub") } }
                            }
                            if (run.status == "in_progress" || run.status == "queued") Row {
                                TextButton(onClick = { pendingAction = run.id to "cancel" }) { Text("Cancel run") }
                            }
                            if (run.conclusion == "failure" || run.conclusion == "timed_out") Row {
                                TextButton(onClick = { pendingAction = run.id to "rerun_failed" }) { Text("Rerun failed jobs") }
                                TextButton(onClick = { pendingAction = run.id to "rerun" }) { Text("Rerun all") }
                            }
                        }
                        if (expanded) {
                            Divider()
                            if (runDetailsLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                            if (!runDetailsLoading && jobs.isEmpty()) Text("No jobs found for this run.", style = MaterialTheme.typography.bodySmall)
                            jobs.forEach { job ->
                                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f))) {
                                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(job.name ?: "Job", modifier = Modifier.weight(1f),
                                                style = MaterialTheme.typography.titleSmall)
                                            val jobState = job.conclusion ?: job.status ?: "unknown"
                                            Text(jobState.replace('_', ' ').uppercase(),
                                                color = when (jobState) {
                                                    "success" -> MaterialTheme.colorScheme.primary
                                                    "failure", "cancelled", "timed_out" -> MaterialTheme.colorScheme.error
                                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                }, style = MaterialTheme.typography.labelSmall)
                                        }
                                        val completedSteps = job.steps.count { it.conclusion != null }
                                        Text("$completedSteps of ${job.steps.size} steps finished",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        if (job.steps.isNotEmpty()) {
                                            LinearProgressIndicator(
                                                progress = { completedSteps.toFloat() / job.steps.size.toFloat() },
                                                modifier = Modifier.fillMaxWidth())
                                        }
                                        job.steps.forEach { step ->
                                            val stepState = step.conclusion ?: step.status ?: "pending"
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically) {
                                                Box(Modifier.size(7.dp).background(
                                                    when (stepState) {
                                                        "success" -> MaterialTheme.colorScheme.primary
                                                        "failure", "cancelled" -> MaterialTheme.colorScheme.error
                                                        else -> MaterialTheme.colorScheme.outline
                                                    }, CircleShape))
                                                Text("${step.number ?: ""}. ${step.name ?: "Step"}",
                                                    modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                                Text(stepState.replace('_', ' '), style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                }
                                TextButton(onClick = {
                                    scope.launch {
                                        logTitle = job.name ?: "Workflow job"
                                        logContent = "Loading logs…"
                                        try {
                                            val api = GitHubApiFactory.create(runCatching { TokenStore(context).getToken() }.getOrNull())
                                            val body = api.jobLogs(parts[0], parts[1], job.id)
                                            val output = StringBuilder()
                                            ZipInputStream(body.byteStream()).use { zip ->
                                                var entry = zip.nextEntry
                                                val buffer = ByteArray(8192)
                                                while (entry != null && output.length < 1_000_000) {
                                                    output.append("\n===== ").append(entry.name).append(" =====\n")
                                                    var count = zip.read(buffer)
                                                    while (count > 0 && output.length < 1_000_000) {
                                                        output.append(String(buffer, 0, count, Charsets.UTF_8))
                                                        count = zip.read(buffer)
                                                    }
                                                    zip.closeEntry()
                                                    entry = zip.nextEntry
                                                }
                                            }
                                            logContent = output.toString().ifBlank { "No log output was returned." }
                                            if (output.length >= 1_000_000) logContent += "\n\n[Output truncated at 1 MB]"
                                        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
                                            logContent = "Unable to load job logs: ${t.message ?: "unknown error"}"
                                        }
                                    }
                                }) { Text("View logs") }
                            }
                            Text("Build artifacts", style = MaterialTheme.typography.titleSmall)
                            if (artifacts.isEmpty()) Text("No unexpired artifacts.", style = MaterialTheme.typography.bodySmall)
                            artifacts.forEach { artifact ->
                                val savedPath = context.getSharedPreferences("gitmon_artifact_downloads", Context.MODE_PRIVATE)
                                    .getString("apk:$repository:${artifact.id}", null)
                                val installedApk = savedPath?.let(::File)?.takeIf { it.exists() }
                                Card(Modifier.fillMaxWidth()) {
                                    Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(artifact.name, style = MaterialTheme.typography.bodyMedium)
                                        Text("${artifact.size_in_bytes / 1024} KB · expires ${artifact.expires_at ?: "unknown"}",
                                            style = MaterialTheme.typography.labelSmall)
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedButton(
                                                onClick = {
                                                    val downloadJob = scope.launch {
                                                        artifactBusy = artifactBusy + artifact.id
                                                        artifactMessages = artifactMessages + (artifact.id to "Downloading artifact…")
                                                        artifactProgress = artifactProgress + (artifact.id to 0)
                                                        try {
                                                            val token = TokenStore(context).getToken()
                                                            val url = artifact.archive_download_url
                                                                ?: throw IllegalStateException("Artifact download URL is missing")
                                                            val zip = ArtifactDownloader.download(context, url, token, artifact.id) { progress ->
                                                                artifactProgress = artifactProgress + (artifact.id to progress)
                                                            }
                                                            artifactMessages = artifactMessages + (artifact.id to "Extracting APK…")
                                                            context.getSharedPreferences("gitmon_artifact_downloads", Context.MODE_PRIVATE)
                                                                .edit().putString("zip:$repository:${artifact.id}", zip.absolutePath).apply()
                                                            val apk = ArtifactDownloader.extractFirstApk(context, zip)
                                                            if (apk == null) {
                                                                artifactMessages = artifactMessages + (artifact.id to "Downloaded archive contains no APK. You can share the ZIP archive.")
                                                            } else {
                                                                context.getSharedPreferences("gitmon_artifact_downloads", Context.MODE_PRIVATE)
                                                                    .edit().putString("apk:$repository:${artifact.id}", apk.absolutePath).apply()
                                                                artifactMessages = artifactMessages + (artifact.id to "APK extracted. Opening Android's installer…")
                                                                val apkUri = FileProvider.getUriForFile(context,
                                                                    "${context.packageName}.fileprovider", apk)
                                                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                                                                    !context.packageManager.canRequestPackageInstalls()) {
                                                                    pendingApkUri = apkUri
                                                                    installSettingsLauncher.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                                                        Uri.parse("package:${context.packageName}")))
                                                                } else {
                                                                    context.startActivity(Intent(Intent.ACTION_INSTALL_PACKAGE)
                                                                        .setDataAndType(apkUri, "application/vnd.android.package-archive")
                                                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
                                                                }
                                                            }
                                                        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
                                                            artifactProgress = artifactProgress - artifact.id
                                                            artifactMessages = artifactMessages + (artifact.id to (failure.message ?: "Artifact download failed. Retry is available."))
                                                        } finally {
                                                            artifactBusy = artifactBusy - artifact.id
                                                            artifactJobs = artifactJobs - artifact.id
                                                        }
                                                    }
                                                    artifactJobs = artifactJobs + (artifact.id to downloadJob)
                                                },
                                                enabled = artifact.id !in artifactBusy
                                            ) { Text(if ((artifactProgress[artifact.id] ?: 100) < 100) "Downloading…" else "Download & extract") }
                                            if (artifact.id in artifactBusy) {
                                                TextButton(onClick = { artifactJobs[artifact.id]?.cancel() }) { Text("Cancel") }
                                            }
                                            val savedZip = context.getSharedPreferences("gitmon_artifact_downloads", Context.MODE_PRIVATE)
                                                .getString("zip:$repository:${artifact.id}", null)?.let(::File)?.takeIf { it.exists() }
                                            if (savedZip != null) {
                                                TextButton(onClick = {
                                                    runCatching {
                                                        val archiveUri = FileProvider.getUriForFile(context,
                                                            "${context.packageName}.fileprovider", savedZip)
                                                        val share = Intent(Intent.ACTION_SEND).apply {
                                                            type = "application/zip"
                                                            putExtra(Intent.EXTRA_STREAM, archiveUri)
                                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                        }
                                                        context.startActivity(Intent.createChooser(share, "Share GitHub artifact"))
                                                    }.onFailure { Toast.makeText(context, it.message ?: "Unable to share artifact", Toast.LENGTH_LONG).show() }
                                                }) { Text("Share ZIP") }
                                            }
                                            if (installedApk != null) {
                                                Button(onClick = {
                                                    runCatching {
                                                        val apkUri = FileProvider.getUriForFile(context,
                                                            "${context.packageName}.fileprovider", installedApk)
                                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                                                            !context.packageManager.canRequestPackageInstalls()) {
                                                            pendingApkUri = apkUri
                                                            installSettingsLauncher.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                                                Uri.parse("package:${context.packageName}")))
                                                        } else context.startActivity(Intent(Intent.ACTION_INSTALL_PACKAGE)
                                                            .setDataAndType(apkUri, "application/vnd.android.package-archive")
                                                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
                                                    }.onFailure { Toast.makeText(context, it.message ?: "Unable to install APK", Toast.LENGTH_LONG).show() }
                                                }) { Text("Install APK") }
                                            }
                                        }
                                        artifactProgress[artifact.id]?.let { progress ->
                                            if (progress < 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                                            else LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                                        }
                                        artifactMessages[artifact.id]?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            }
            if (selectedTab == 3) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Community & delivery", style = MaterialTheme.typography.headlineSmall)
                    Text("Track collaboration, code quality and published builds without mixing unrelated lists.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WorkspaceMetric("Issues loaded", issues.size, Modifier.weight(1f))
                        WorkspaceMetric("PRs loaded", pullRequests.size, Modifier.weight(1f))
                        WorkspaceMetric("Releases loaded", releases.size, Modifier.weight(1f))
                    }
                    ScrollableTabRow(selectedTabIndex = communitySubTab, edgePadding = 0.dp) {
                        listOf("Issues", "Pull requests", "Checks", "Releases").forEachIndexed { index, label ->
                            Tab(selected = communitySubTab == index, onClick = { communitySubTab = index },
                                text = { Text(label) })
                        }
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (communitySubTab == 0) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Issues (" + issues.size + ")", style = MaterialTheme.typography.titleMedium)
                            TextButton(onClick = { createIssueDialog = true }) { Text("New issue") }
                        }
                        if (issues.isEmpty()) Text("No open or closed issues returned.", style = MaterialTheme.typography.bodySmall)
                        issues.forEach { issue ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text("#" + issue.number + "  " + issue.title, style = MaterialTheme.typography.bodySmall)
                                    Text(issue.state.uppercase() + " · " + issue.comments + " comments", style = MaterialTheme.typography.labelSmall)
                                }
                                TextButton(onClick = {
                                    val requestId = ++issueDetailsRequestId
                                    selectedIssue = issue
                                    issueEditTitle = issue.title
                                    issueEditBody = issue.body.orEmpty()
                                    issueCommentText = ""
                                    scope.launch {
                                        issueManageLoading = true
                                        try {
                                            val loadedComments = GitHubApiFactory.create(
                                                runCatching { TokenStore(context).getToken() }.getOrNull()
                                            ).issueComments(parts[0], parts[1], issue.number)
                                            if (requestId == issueDetailsRequestId && selectedIssue?.number == issue.number) {
                                                issueComments = loadedComments
                                            }
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (failure: Throwable) {
                                            if (requestId == issueDetailsRequestId) {
                                                issueComments = emptyList()
                                                error = failure.message ?: "Unable to load issue comments"
                                            }
                                        } finally {
                                            if (requestId == issueDetailsRequestId) issueManageLoading = false
                                        }
                                    }
                                }) { Text("Manage") }
                            }
                        }
                        if (hasMoreIssues) TextButton(enabled = loadingMore == null, onClick = { scope.launch { loadNextPage("issues") } }) {
                            Text(if (loadingMore == "issues") "Loading…" else "Load more issues")
                        }
                        }
                        if (communitySubTab == 1) {
                        Text("Pull requests (" + pullRequests.size + ")", style = MaterialTheme.typography.titleMedium)
                        if (pullRequests.isEmpty()) Text("No pull requests returned.", style = MaterialTheme.typography.bodySmall)
                        pullRequests.forEach { pr ->
                            Column(Modifier.fillMaxWidth()) {
                                Text("#" + pr.number + "  " + pr.title + " · " + pr.state +
                                    (if (pr.draft) " · Draft" else "") + " · " + (pr.head?.ref ?: "?") + " → " + (pr.base?.ref ?: "?"),
                                    style = MaterialTheme.typography.bodySmall)
                                Row {
                                    TextButton(onClick = {
                                        scope.launch {
                                            val requestId = ++prDetailsRequestId
                                            prLoading = true
                                            try {
                                                val api = GitHubApiFactory.create(runCatching { TokenStore(context).getToken() }.getOrNull())
                                                val detail = api.pullRequestDetail(parts[0], parts[1], pr.number)
                                                val reviews = api.pullRequestReviews(parts[0], parts[1], pr.number)
                                                val files = api.pullRequestFiles(parts[0], parts[1], pr.number)
                                                if (requestId == prDetailsRequestId) {
                                                    selectedPr = detail
                                                    prReviews = reviews
                                                    prFiles = files
                                                }
                                            } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
                                                error = t.message ?: "Unable to load pull request details"
                                            } finally { if (requestId == prDetailsRequestId) prLoading = false }
                                        }
                                    }) { Text("Review details") }
                                    pr.html_url?.let { link -> TextButton(onClick = { uri.openUri(link) }) { Text("GitHub") } }
                                }
                            }
                        }
                        if (hasMorePullRequests) TextButton(enabled = loadingMore == null, onClick = { scope.launch { loadNextPage("pulls") } }) {
                            Text(if (loadingMore == "pulls") "Loading…" else "Load more pull requests")
                        }
                        }
                        if (communitySubTab == 2) {
                        Text("Latest commit checks (" + checks.size + ")", style = MaterialTheme.typography.titleMedium)
                        if (checks.isEmpty()) Text("No check runs found for the latest commit.", style = MaterialTheme.typography.bodySmall)
                        checks.forEach { check ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(check.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                Text((check.conclusion ?: check.status).uppercase(),
                                    color = if (check.conclusion == "failure") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        }
                        if (communitySubTab == 3) {
                        Text("Releases (" + releases.size + ")", style = MaterialTheme.typography.titleMedium)
                        if (releases.isEmpty()) Text("No releases published.", style = MaterialTheme.typography.bodySmall)
                        releases.forEach { release ->
                            Column {
                                Text(release.name ?: release.tag_name, style = MaterialTheme.typography.bodyMedium)
                                Text(release.tag_name + " · " + release.assets.size + " assets" +
                                    (if (release.prerelease) " · Pre-release" else ""), style = MaterialTheme.typography.labelSmall)
                                release.html_url?.let { link ->
                                    TextButton(onClick = { uri.openUri(link) }) { Text("View release") }
                                }
                                release.assets.forEach { asset ->
                                    asset.browser_download_url?.let { link ->
                                        TextButton(onClick = { uri.openUri(link) }) {
                                            Text("Download " + asset.name + " (" + asset.download_count + " downloads)")
                                        }
                                    }
                                }
                            }
                        }
                        if (hasMoreReleases) TextButton(enabled = loadingMore == null, onClick = { scope.launch { loadNextPage("releases") } }) {
                            Text(if (loadingMore == "releases") "Loading…" else "Load more releases")
                        }
                        }
                    }
                }
            }

            }
            if (selectedTab == 2 && explorerSubTab == 1) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Repository insights", style = MaterialTheme.typography.titleMedium)
                        Text("Languages", style = MaterialTheme.typography.labelLarge)
                        if (languages.isEmpty()) Text("Language data unavailable.")
                        languages.entries.sortedByDescending { it.value }.take(6).forEach { entry ->
                            val total = languages.values.sum().coerceAtLeast(1L)
                            val percent = (entry.value * 100L / total).toInt()
                            Column {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(entry.key, style = MaterialTheme.typography.bodySmall)
                                    Text(percent.toString() + "%", style = MaterialTheme.typography.labelSmall)
                                }
                                LinearProgressIndicator(progress = { entry.value.toFloat() / total.toFloat() }, modifier = Modifier.fillMaxWidth())
                            }
                        }
                        Divider()
                        Text("Top contributors", style = MaterialTheme.typography.labelLarge)
                        if (contributors.isEmpty()) Text("Contributor data unavailable.")
                        contributors.forEach { contributor ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                TextButton(onClick = { contributor.html_url?.let { uri.openUri(it) } }) {
                                    Text(contributor.login)
                                }
                                Text(contributor.contributions.toString() + " contributions",
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        if (hasMoreContributors) TextButton(enabled = loadingMore == null,
                            onClick = { scope.launch { loadNextPage("contributors") } }) {
                            Text(if (loadingMore == "contributors") "Loading…" else "Load more contributors")
                        }
                    }
                }
            }

            if (explorerSubTab == 0) item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Repository explorer", style = MaterialTheme.typography.titleMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(if (explorerPath.isBlank()) "Root directory" else explorerPath,
                                modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (explorerPath.isNotBlank()) {
                                TextButton(onClick = {
                                    val parent = explorerPath.substringBeforeLast('/', "")
                                    scope.launch { loadExplorer(parent) }
                                }) { Text("Up") }
                            }
                            TextButton(onClick = { scope.launch { loadExplorer(explorerPath) } },
                                enabled = !explorerLoading) { Text("Refresh") }
                        }
                        OutlinedTextField(value = explorerQuery, onValueChange = { explorerQuery = it },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text("Search this directory") })
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("All", "Folders", "Files").forEach { filter ->
                                FilterChip(selected = explorerKindFilter == filter,
                                    onClick = { explorerKindFilter = filter },
                                    label = { Text(filter) })
                            }
                        }
                        if (explorerLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        explorerError?.let { Text(it, color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall) }
                        val visibleFiles = explorerFiles.filter { file ->
                            file.name.contains(explorerQuery, ignoreCase = true) &&
                                (explorerKindFilter == "All" ||
                                    (explorerKindFilter == "Folders" && file.type == "dir") ||
                                    (explorerKindFilter == "Files" && file.type != "dir"))
                        }
                        Text("${visibleFiles.size} ${explorerKindFilter.lowercase()} shown · ${explorerFiles.count { it.type == "dir" }} folders · ${explorerFiles.count { it.type != "dir" }} files · $branch",
                            style = MaterialTheme.typography.labelSmall)
                        if (!explorerLoading && visibleFiles.isEmpty()) Text(
                            if (explorerFiles.isEmpty()) "This directory is empty or unavailable."
                            else "No entries match the filter.", style = MaterialTheme.typography.bodySmall)
                        visibleFiles.sortedWith(compareBy<GitHubContent> { it.type != "dir" }.thenBy { it.name.lowercase() })
                            .forEach { file ->
                                Row(Modifier.fillMaxWidth().clickable {
                                    if (file.type == "dir") scope.launch { loadExplorer(file.path) }
                                    else previewFile(file)
                                }.padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(if (file.type == "dir") "▰" else "▤",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (file.type == "dir") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                    Column(Modifier.weight(1f)) {
                                        Text(file.name, style = MaterialTheme.typography.bodyMedium)
                                        Text(if (file.type == "dir") "Folder" else "File",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (file.type == "file") Text(
                                        if (file.size >= 1024) "${file.size / 1024} KB" else "${file.size} B",
                                        style = MaterialTheme.typography.labelSmall)
                                    else Text("Open", style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary)
                                }
                                Divider(color = MaterialTheme.colorScheme.surfaceVariant)
                            }
                        Text("Folders open inside GitMon. Files open on GitHub for full source viewing.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (explorerSubTab == 2) item { Text("Recent commits", style = MaterialTheme.typography.titleLarge) }
            if (explorerSubTab == 2 && !loading && commits.isEmpty()) item { Text("No commits found for this branch.") }
            if (explorerSubTab == 2 && hasMoreCommits) item {
                TextButton(enabled = loadingMore == null, onClick = { scope.launch { loadNextPage("commits") } }) {
                    Text(if (loadingMore == "commits") "Loading…" else "Load more commits")
                }
            }
            if (explorerSubTab == 2) items(commits, key = { it.sha }) { commit ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(commit.commit?.message?.lineSequence()?.firstOrNull() ?: "Commit",
                            style = MaterialTheme.typography.bodyMedium)
                        Text("${commit.commit?.author?.name ?: "Unknown author"} · ${commit.sha.take(8)}",
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            }
        }
    }



    if (previewTitle != null) AlertDialog(
        onDismissRequest = { previewTitle = null; previewContent = null; previewError = null },
        title = { Text(previewTitle ?: "File preview", maxLines = 2) },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (previewLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                previewError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                previewContent?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = { previewTitle?.let { title ->
                explorerFiles.firstOrNull { it.path == title }?.html_url?.let { uri.openUri(it) }
            } }) { Text("Open on GitHub") }
        },
        dismissButton = { TextButton(onClick = { previewTitle = null; previewContent = null; previewError = null }) { Text("Close") } }
    )
    if (androidBuildPicker) AlertDialog(
        onDismissRequest = { androidBuildPicker = false },
        title = { Text("Choose Android build workflow") },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                Text("Choose an existing workflow that can produce an APK, or let GitMon add a reusable Android build workflow.", style = MaterialTheme.typography.bodySmall)
                if (apkWorkflowScanLoading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Inspecting workflow definitions…", style = MaterialTheme.typography.labelSmall)
                }
                apkWorkflowScanError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (!apkWorkflowScanLoading && apkWorkflows.isEmpty() && androidProject) {
                    Button(onClick = { generateBuildWorkflowConfirm = true }, enabled = !generatingBuildWorkflow,
                        modifier = Modifier.fillMaxWidth()) {
                        Text("Create Android build workflow")
                    }
                }
                apkWorkflows.forEach { workflow ->
                    TextButton(onClick = { androidBuildPicker = false; pendingDispatchIsApk = true; pendingDispatch = workflow }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(workflow.name)
                            Text(workflow.path, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { androidBuildPicker = false }) { Text("Close") } }
    )
    if (generateBuildWorkflowConfirm) AlertDialog(
        onDismissRequest = { if (!generatingBuildWorkflow) generateBuildWorkflowConfirm = false },
        title = { Text("Create Android build workflow?") },
        text = {
            Text("GitMon will add or update ${AndroidBuildWorkflowGenerator.PATH} on the repository default branch '$defaultBranch'. It will build a debug APK and upload it as a GitHub Actions artifact. This requires repository Contents/Workflows write and Actions access. No release or publishing step is added.")
        },
        confirmButton = {
            TextButton(enabled = !generatingBuildWorkflow, onClick = {
                generatingBuildWorkflow = true
                scope.launch {
                    try {
                        val token = TokenStore(context).getToken()
                        if (token.isNullOrBlank()) throw IllegalStateException("Save a GitHub token with repository workflow-write permission before creating the build workflow.")
                        val api = GitHubApiFactory.create(token)
                        val targetBranch = defaultBranch.ifBlank { "main" }
                        val workflowPath = AndroidBuildWorkflowGenerator.PATH
                        val existingSha = try {
                            api.workflowFile(parts[0], parts[1], Uri.encode(workflowPath, "/"), targetBranch).sha
                        } catch (failure: retrofit2.HttpException) {
                            if (failure.code() == 404) null else throw failure
                        }
                        val content = Base64.encodeToString(
                            AndroidBuildWorkflowGenerator.gradleDebugApkWorkflow().toByteArray(Charsets.UTF_8),
                            Base64.NO_WRAP
                        )
                        val response = api.createOrUpdateFile(
                            parts[0], parts[1], Uri.encode(workflowPath, "/"),
                            RepositoryFileWriteRequest(
                                message = "Add GitMon Android APK build workflow",
                                content = content,
                                branch = targetBranch,
                                sha = existingSha
                            )
                        )
                        if (!response.isSuccessful) {
                            dispatchMessage = githubWorkflowHttpError("writing the workflow file", response.code(), response.errorBody()?.string())
                            return@launch
                        }
                        generateBuildWorkflowConfirm = false
                        androidBuildPicker = false
                        apkWorkflowScanError = null
                        dispatchMessage = "Created $workflowPath on '$targetBranch'. Tap Build APK again to refresh the workflow list, then select 'GitMon Android APK'."
                    } catch (failure: Throwable) {
                        dispatchMessage = when {
                            failure is retrofit2.HttpException ->
                                githubWorkflowHttpError("writing the workflow file", failure.code(), failure.response()?.errorBody()?.string())
                            else -> failure.message ?: "Unable to create the Android build workflow."
                        }
                    } finally {
                        generatingBuildWorkflow = false
                    }
                }
            }) { Text(if (generatingBuildWorkflow) "Creating…" else "Create workflow") }
        },
        dismissButton = {
            TextButton(enabled = !generatingBuildWorkflow, onClick = { generateBuildWorkflowConfirm = false }) { Text("Cancel") }
        }
    )
    pendingDispatch?.let { workflow ->
        AlertDialog(
            onDismissRequest = { pendingDispatch = null },
            title = { Text("Run " + workflow.name + "?") },
            text = { Text("GitHub will dispatch this workflow using branch '" + branch + "'. GitMon will inspect its declared inputs before running it.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDispatch = null
                    browserFallbackUrl = null
                    scope.launch {
                        var dispatchStage = "reading the workflow definition"
                        try {
                            val api = GitHubApiFactory.create(TokenStore(context).getToken())
                            // GitHub only allows workflow_dispatch for workflow files present on the default branch.
                            // The selected branch is still used below as the dispatch target.
                            val validationRef = defaultBranch.ifBlank { "main" }
                            val definition = api.workflowFile(parts[0], parts[1],
                                Uri.encode(workflow.path, "/"), validationRef)
                            val yaml = if (definition.encoding.equals("base64", true)) {
                                Base64.decode(definition.content.replace("\\n", ""), Base64.DEFAULT).toString(Charsets.UTF_8)
                            } else definition.content
                            if (!WorkflowValidation.supportsManualDispatch(yaml)) {
                                dispatchMessage = "This workflow does not declare workflow_dispatch, so GitHub cannot run it manually."
                                return@launch
                            }
                            if (pendingDispatchIsApk && !WorkflowValidation.buildsAndroidApkArtifact(yaml)) {
                                dispatchMessage = "This workflow does not clearly build an Android APK and upload it as an Actions artifact."
                                return@launch
                            }
                            val inputs = WorkflowValidation.dispatchInputs(yaml)
                            dispatchWorkflow = workflow
                            dispatchInputs = inputs
                            dispatchInputValues = inputs.associate { it.name to it.defaultValue }
                            if (inputs.isNotEmpty()) {
                                dispatchInputDialog = true
                            } else {
                                // Snapshot existing run IDs before dispatch. This is reliable even when
                                // the device clock is skewed or GitHub's run creation timestamp is delayed.
                                dispatchStage = "reading workflow run history"
                                val baselineRunIds = api.runs(parts[0], parts[1], perPage = 100,
                                    page = 1, branch = branch).workflow_runs.map { it.id }.toSet()
                                dispatchStage = "dispatching the workflow"
                                val response = api.dispatchWorkflow(parts[0], parts[1], workflow.id,
                                    WorkflowDispatchRequest(ref = branch))
                                if (response.isSuccessful) {
                                    dispatchMessage = "Build queued on GitHub. Waiting for the APK build to finish…"
                                    val completedRun = awaitDispatchedWorkflowRun(api, parts[0], parts[1],
                                        workflow.id, branch, baselineRunIds)
                                    if (completedRun != null) {
                                        expandedRun = completedRun.id
                                        load()
                                        dispatchMessage = if (completedRun.conclusion == "success")
                                            "APK build completed successfully. Open the expanded run under Actions to download and install its APK artifact."
                                        else if (completedRun.status == "completed")
                                            "APK build finished with status: ${completedRun.conclusion ?: "failure"}. Open the expanded run under Actions to inspect its logs."
                                        else "Build was dispatched, but GitHub has not completed it yet. The run is now available in workflow history."
                                    } else {
                                        load()
                                        dispatchMessage = "GitHub accepted the build, but no matching run appeared within 3 minutes. Check Actions permissions and workflow history."
                                    }
                                } else {
                                    if (response.code() == 403) browserFallbackUrl = workflowBrowserUrl(repository, workflow.path)
                                    dispatchMessage = githubWorkflowHttpError("dispatching the workflow", response.code(), response.errorBody()?.string())
                                }
                            }
                        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
                            if (t is retrofit2.HttpException && t.code() == 403) {
                                browserFallbackUrl = workflowBrowserUrl(repository, workflow.path)
                            }
                            dispatchMessage = if (t is retrofit2.HttpException) {
                                githubWorkflowHttpError(dispatchStage, t.code(), t.response()?.errorBody()?.string())
                            } else t.message ?: "Unable to prepare workflow dispatch"
                        }
                    }
                }) { Text("Continue") }
            },
            dismissButton = { TextButton(onClick = { pendingDispatch = null; pendingDispatchIsApk = false }) { Text("Cancel") } }
        )
    }
    if (dispatchInputDialog) {
        AlertDialog(
            onDismissRequest = { dispatchInputDialog = false; dispatchWorkflow = null },
            title = { Text("Workflow inputs") },
            text = {
                Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Provide values for the selected workflow. Required fields must not be empty.",
                        style = MaterialTheme.typography.bodySmall)
                    dispatchInputs.forEach { input ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(input.name + if (input.required) " *" else "",
                                style = MaterialTheme.typography.labelLarge)
                            input.description.takeIf { it.isNotBlank() }?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            OutlinedTextField(
                                value = dispatchInputValues[input.name].orEmpty(),
                                onValueChange = { value ->
                                    dispatchInputValues = dispatchInputValues + (input.name to value)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = input.type != "string" || input.options.isNotEmpty(),
                                label = { Text(input.type) },
                                supportingText = {
                                    if (input.options.isNotEmpty()) Text("Options: " + input.options.joinToString(", "))
                                    else if (input.type == "boolean") Text("Enter true or false")
                                }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val missing = dispatchInputs.firstOrNull {
                        it.required && dispatchInputValues[it.name].isNullOrBlank()
                    }
                    val invalid = dispatchInputs.firstOrNull { input ->
                        val value = dispatchInputValues[input.name].orEmpty()
                        when (input.type.lowercase()) {
                            "choice" -> value.isNotBlank() && input.options.isNotEmpty() && value !in input.options
                            "boolean" -> value.isNotBlank() && !value.equals("true", true) && !value.equals("false", true)
                            else -> false
                        }
                    }
                    if (missing != null) {
                        dispatchMessage = "Required workflow input is missing: " + missing.name
                    } else if (invalid != null) {
                        dispatchMessage = when (invalid.type.lowercase()) {
                            "choice" -> "Select one of the declared options for " + invalid.name + ": " + invalid.options.joinToString(", ")
                            "boolean" -> "Input " + invalid.name + " must be true or false."
                            else -> "Invalid value for " + invalid.name
                        }
                    } else {
                        val workflow = dispatchWorkflow
                        if (workflow == null) {
                            dispatchMessage = "Workflow selection expired. Please choose it again."
                            dispatchInputDialog = false
                        } else {
                            dispatchInputDialog = false
                            scope.launch {
                                var dispatchStage = "reading workflow run history"
                                try {
                                    val api = GitHubApiFactory.create(TokenStore(context).getToken())
                                    // Take the same pre-dispatch snapshot for workflows with input parameters.
                                    val baselineRunIds = api.runs(parts[0], parts[1], perPage = 100,
                                        page = 1, branch = branch).workflow_runs.map { it.id }.toSet()
                                    dispatchStage = "dispatching the workflow"
                                    val response = api.dispatchWorkflow(parts[0], parts[1], workflow.id,
                                        WorkflowDispatchRequest(ref = branch,
                                            inputs = dispatchInputValues.filterValues { it.isNotBlank() }))
                                    if (response.isSuccessful) {
                                        dispatchMessage = "Build queued on GitHub. Waiting for the APK build to finish…"
                                        val completedRun = awaitDispatchedWorkflowRun(api, parts[0], parts[1],
                                            workflow.id, branch, baselineRunIds)
                                        if (completedRun != null) {
                                            expandedRun = completedRun.id
                                            load()
                                            dispatchMessage = if (completedRun.conclusion == "success")
                                                "APK build completed successfully. Open the expanded run under Actions to download and install its APK artifact."
                                            else if (completedRun.status == "completed")
                                                "APK build finished with status: ${completedRun.conclusion ?: "failure"}. Open the expanded run under Actions to inspect its logs."
                                            else "Build was dispatched, but GitHub has not completed it yet. The run is now available in workflow history."
                                        } else {
                                            load()
                                            dispatchMessage = "GitHub accepted the build, but no matching run appeared within 3 minutes. Check Actions permissions and workflow history."
                                        }
                                    } else {
                                        if (response.code() == 403) browserFallbackUrl = workflowBrowserUrl(repository, workflow.path)
                                        dispatchMessage = githubWorkflowHttpError("dispatching the workflow", response.code(), response.errorBody()?.string())
                                    }
                                } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
                                    if (t is retrofit2.HttpException && t.code() == 403) {
                                        browserFallbackUrl = workflowBrowserUrl(repository, workflow.path)
                                    }
                                    dispatchMessage = if (t is retrofit2.HttpException) {
                                        githubWorkflowHttpError(dispatchStage, t.code(), t.response()?.errorBody()?.string())
                                    } else t.message ?: "Unable to dispatch workflow"
                                } finally {
                                    dispatchWorkflow = null
                                }
                            }
                        }
                    }
                }) { Text("Dispatch") }
            },
            dismissButton = {
                TextButton(onClick = { dispatchInputDialog = false; dispatchWorkflow = null }) { Text("Cancel") }
            }
        )
    }
    dispatchMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { dispatchMessage = null; browserFallbackUrl = null },
            title = { Text("Workflow dispatch") },
            text = { Text(message) },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    browserFallbackUrl?.let { url ->
                        TextButton(onClick = {
                            uri.openUri(url)
                            dispatchMessage = null
                            browserFallbackUrl = null
                        }) { Text("Open GitHub") }
                    }
                    TextButton(onClick = { dispatchMessage = null; browserFallbackUrl = null }) { Text("OK") }
                }
            }
        )
    }
    pendingAction?.let { action ->
        AlertDialog(
            onDismissRequest = { pendingAction = null },
            title = { Text("Confirm workflow action") },
            text = { Text("Send " + action.second + " request for run #" + action.first + " to GitHub?") },
            confirmButton = {
                TextButton(onClick = {
                    pendingAction = null
                    scope.launch {
                        try {
                            val api = GitHubApiFactory.create(TokenStore(context).getToken())
                            val response = when (action.second) {
                                "cancel" -> api.cancelRun(parts[0], parts[1], action.first)
                                "rerun_failed" -> api.rerunFailedJobs(parts[0], parts[1], action.first)
                                else -> api.rerunRun(parts[0], parts[1], action.first)
                            }
                            error = if (response.isSuccessful) "GitHub accepted the workflow action." else "GitHub rejected action: HTTP " + response.code()
                            if (response.isSuccessful) load()
                        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
                            error = t.message ?: "Workflow action failed"
                        }
                    }
                }) { Text("Confirm") }
            },
            dismissButton = { TextButton(onClick = { pendingAction = null }) { Text("Go back") } }
        )
    }
    selectedPr?.let { pr ->
        AlertDialog(
            onDismissRequest = { selectedPr = null },
            title = { Text("Pull request #${pr.number}") },
            text = {
                Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(pr.title, style = MaterialTheme.typography.titleMedium)
                    Text("State: ${pr.state} · ${if (pr.draft) "Draft" else "Ready for review"}")
                    Text("Mergeable: ${pr.mergeable?.toString() ?: "not reported"} · ${pr.mergeable_state ?: "unknown"}")
                    Text("${pr.commits} commits · ${pr.changed_files} files · +${pr.additions} / -${pr.deletions}")
                    Text("${pr.comments} comments · ${pr.review_comments} review comments")
                    Divider()
                    Text(pr.body?.takeIf { it.isNotBlank() } ?: "No description provided.",
                        style = MaterialTheme.typography.bodySmall)
                    Divider()
                    Text("Reviews (${prReviews.size})", style = MaterialTheme.typography.titleSmall)
                    if (prReviews.isEmpty()) Text("No submitted reviews returned.", style = MaterialTheme.typography.bodySmall)
                    prReviews.take(10).forEach { review ->
                        Text("${review.user?.login ?: "Reviewer"} · ${review.state ?: "COMMENTED"}",
                            style = MaterialTheme.typography.labelMedium)
                        review.body?.takeIf { it.isNotBlank() }?.let {
                            Text(it.take(500), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Divider()
                    Text("Changed files (${prFiles.size})", style = MaterialTheme.typography.titleSmall)
                    prFiles.take(20).forEach { file ->
                        Text(file.filename, style = MaterialTheme.typography.bodySmall)
                        Text("${file.status ?: "changed"} · +${file.additions} / -${file.deletions}",
                            style = MaterialTheme.typography.labelSmall)
                        file.patch?.let { Text(it.take(700), style = MaterialTheme.typography.bodySmall) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pr.html_url?.let { uri.openUri(it) } }) { Text("Open on GitHub") }
            },
            dismissButton = { TextButton(onClick = { selectedPr = null }) { Text("Close") } }
        )
    }
    selectedIssue?.let { issue ->
        AlertDialog(
            onDismissRequest = { if (!issueManageLoading) selectedIssue = null },
            title = { Text("Issue #${issue.number}") },
            text = {
                Column(Modifier.heightIn(max = 540.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(issueEditTitle, { issueEditTitle = it },
                        label = { Text("Title") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(issueEditBody, { issueEditBody = it },
                        label = { Text("Description") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                    Button(enabled = !issueManageLoading && issueEditTitle.isNotBlank(), onClick = {
                        scope.launch {
                            issueManageLoading = true
                            try {
                                val updated = GitHubApiFactory.create(TokenStore(context).getToken())
                                    .updateIssue(parts[0], parts[1], issue.number,
                                        mapOf("title" to issueEditTitle.trim(), "body" to issueEditBody))
                                issues = issues.map { if (it.number == issue.number) updated else it }
                                selectedIssue = updated
                                Toast.makeText(context, "Issue updated", Toast.LENGTH_SHORT).show()
                            } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
                                error = failure.message ?: "Unable to update issue"
                            } finally { issueManageLoading = false }
                        }
                    }) { Text("Save changes") }
                    Divider()
                    Text("Comments (${issueComments.size})", style = MaterialTheme.typography.titleSmall)
                    if (issueManageLoading && issueComments.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                    issueComments.take(15).forEach { comment ->
                        Text(comment.user?.login ?: "Comment", style = MaterialTheme.typography.labelMedium)
                        Text(comment.body.orEmpty().take(1200), style = MaterialTheme.typography.bodySmall)
                        Divider()
                    }
                    OutlinedTextField(issueCommentText, { issueCommentText = it },
                        label = { Text("Add a comment") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(enabled = !issueManageLoading && issueCommentText.isNotBlank(), onClick = {
                        scope.launch {
                            issueManageLoading = true
                            try {
                                val comment = GitHubApiFactory.create(TokenStore(context).getToken())
                                    .createIssueComment(parts[0], parts[1], issue.number,
                                        mapOf("body" to issueCommentText.trim()))
                                issueComments = issueComments + comment
                                issueCommentText = ""
                                issues = issues.map { if (it.number == issue.number) it.copy(comments = it.comments + 1) else it }
                            } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
                                error = failure.message ?: "Unable to add comment"
                            } finally { issueManageLoading = false }
                        }
                    }) { Text("Post comment") }
                    if (issueManageLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(enabled = !issueManageLoading, onClick = {
                    scope.launch {
                        issueManageLoading = true
                        try {
                            val nextState = if (issue.state == "open") "closed" else "open"
                            val updated = GitHubApiFactory.create(TokenStore(context).getToken())
                                .updateIssue(parts[0], parts[1], issue.number, mapOf("state" to nextState))
                            issues = issues.map { if (it.number == issue.number) updated else it }
                            selectedIssue = updated
                        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
                            error = failure.message ?: "Unable to change issue state"
                        } finally { issueManageLoading = false }
                    }
                }) { Text(if (issue.state == "open") "Close issue" else "Reopen issue") }
            },
            dismissButton = { TextButton(enabled = !issueManageLoading, onClick = { selectedIssue = null }) { Text("Done") } }
        )
    }
    if (createIssueDialog) AlertDialog(
        onDismissRequest = { if (!issueSubmitting) createIssueDialog = false },
        title = { Text("Create GitHub issue") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = newIssueTitle, onValueChange = { newIssueTitle = it },
                    label = { Text("Issue title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = newIssueBody, onValueChange = { newIssueBody = it },
                    label = { Text("Description") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                Text("Issue will be created in $repository.", style = MaterialTheme.typography.labelSmall)
            }
        },
        confirmButton = {
            TextButton(enabled = newIssueTitle.isNotBlank() && !issueSubmitting, onClick = {
                scope.launch {
                    issueSubmitting = true
                    try {
                        val api = GitHubApiFactory.create(runCatching { TokenStore(context).getToken() }.getOrNull())
                        val created = api.createIssue(parts[0], parts[1],
                            CreateIssueRequest(newIssueTitle.trim(), newIssueBody.trim()))
                        issues = listOf(IssueInfo(created.number, created.title, "open", created.html_url,
                            null, 0, null, null)) + issues
                        newIssueTitle = ""; newIssueBody = ""; createIssueDialog = false
                        Toast.makeText(context, "Issue #${created.number} created", Toast.LENGTH_LONG).show()
                        created.html_url?.let { uri.openUri(it) }
                    } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
                        error = when (t) {
                            is retrofit2.HttpException -> "Issue creation failed (${t.code()}): check token Issues write permission."
                            else -> t.message ?: "Unable to create issue"
                        }
                    } finally { issueSubmitting = false }
                }
            }) { Text(if (issueSubmitting) "Creating…" else "Create issue") }
        },
        dismissButton = { TextButton(enabled = !issueSubmitting, onClick = { createIssueDialog = false }) { Text("Cancel") } }
    )
    if (logContent != null) AlertDialog(
        onDismissRequest = { logContent = null; logTitle = null },
        title = { Text(logTitle ?: "Workflow logs") },
        text = {
            Text(logContent.orEmpty(), modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp)
                .verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall)
        },
        confirmButton = { TextButton(onClick = { logContent = null; logTitle = null }) { Text("Close") } }
    )
    if (comparePicker) AlertDialog(
        onDismissRequest = { comparePicker = false },
        title = { Text("Compare with branch") },
        text = {
            LazyColumn {
                items(branches.filter { it.name != branch }, key = { it.name }) { candidate ->
                    TextButton(onClick = {
                        comparePicker = false
                        compareBranch = candidate.name
                        compareResult = null
                        scope.launch {
                            loading = true
                            try {
                                val api = GitHubApiFactory.create(runCatching { TokenStore(context).getToken() }.getOrNull())
                                compareResult = api.compareBranches(parts[0], parts[1], branch, candidate.name)
                            } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (t: Throwable) {
                                error = t.message ?: "Unable to compare branches"
                            } finally { loading = false }
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(candidate.name) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { comparePicker = false }) { Text("Close") } }
    )
    if (branchPicker) AlertDialog(
        onDismissRequest = { branchPicker = false },
        title = { Text("Select branch") },
        text = {
            LazyColumn {
                items(branches, key = { it.name }) { item ->
                TextButton(onClick = {
                    branch = item.name
                    prefs.edit().putString("branch:$repository", branch).apply()
                    compareBranch = null; compareResult = null
                    expandedRun = null; jobs = emptyList(); artifacts = emptyList()
                    branchPicker = false
                }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (item.name == branch) "✓  ${item.name}" else item.name)
                }
                }
                if (hasMoreBranches) item {
                    TextButton(enabled = loadingMore == null, onClick = { scope.launch { loadNextPage("branches") } },
                        modifier = Modifier.fillMaxWidth()) {
                        Text(if (loadingMore == "branches") "Loading…" else "Load more branches")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { branchPicker = false }) { Text("Close") } }
    )
}


@Composable
private fun WorkspaceMetric(label: String, value: Int, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(value.toString(), style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(label, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

private fun workflowBrowserUrl(repository: String, workflowPath: String): String {
    val fileName = workflowPath.substringAfterLast('/').ifBlank { workflowPath }
    return "https://github.com/${repository.trim('/')}/actions/workflows/${Uri.encode(fileName)}"
}

 
