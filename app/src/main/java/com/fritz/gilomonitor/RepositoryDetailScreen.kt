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
fun RepositoryDetailScreen(repository: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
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
                        alwaysShowLabel = true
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
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 24.dp)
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

 
package com.fritz.gilomonitor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CallMerge
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.fritz.gilomonitor.github.AndroidBuildWorkflowGenerator
import com.fritz.gilomonitor.github.AndroidProjectDetection
import com.fritz.gilomonitor.github.AndroidVersionBumper
import com.fritz.gilomonitor.github.ArtifactDownloader
import com.fritz.gilomonitor.github.BranchCommit
import com.fritz.gilomonitor.github.BranchInfo
import com.fritz.gilomonitor.github.CheckRunInfo
import com.fritz.gilomonitor.github.CommitInfo
import com.fritz.gilomonitor.github.CompareResponse
import com.fritz.gilomonitor.github.ContributorInfo
import com.fritz.gilomonitor.github.CreateIssueRequest
import com.fritz.gilomonitor.github.DownloadedRepoFile
import com.fritz.gilomonitor.github.GitHubApi
import com.fritz.gilomonitor.github.GitHubApiFactory
import com.fritz.gilomonitor.github.GitHubContent
import com.fritz.gilomonitor.github.IssueCommentInfo
import com.fritz.gilomonitor.github.IssueInfo
import com.fritz.gilomonitor.github.LocalRepoCopy
import com.fritz.gilomonitor.github.MergePullRequestRequest
import com.fritz.gilomonitor.github.PullRequestDetail
import com.fritz.gilomonitor.github.PullRequestFileInfo
import com.fritz.gilomonitor.github.PullRequestInfo
import com.fritz.gilomonitor.github.PullRequestReviewInfo
import com.fritz.gilomonitor.github.ReleaseInfo
import com.fritz.gilomonitor.github.RepoAppIconFetcher
import com.fritz.gilomonitor.github.RepoVersionBumpOutcome
import com.fritz.gilomonitor.github.RepositoryFileWriteRequest
import com.fritz.gilomonitor.github.UpdateRepositoryRequest
import com.fritz.gilomonitor.github.WorkflowArtifact
import com.fritz.gilomonitor.github.WorkflowDispatchInput
import com.fritz.gilomonitor.github.WorkflowDispatchRequest
import com.fritz.gilomonitor.github.WorkflowInfo
import com.fritz.gilomonitor.github.WorkflowJob
import com.fritz.gilomonitor.github.WorkflowRun
import com.fritz.gilomonitor.github.WorkflowValidation
import com.fritz.gilomonitor.github.githubWorkflowHttpError
import com.fritz.gilomonitor.github.normalizeState
import com.fritz.gilomonitor.security.TokenStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipInputStream

private suspend fun awaitDispatchedWorkflowRun(
    api: GitHubApi,
    owner: String,
    repo: String,
    workflowId: Long,
    branch: String,
    baselineRunIds: Set<Long>,
    onRunUpdate: suspend (WorkflowRun) -> Unit = {}
): WorkflowRun? {
    var latest: WorkflowRun? = null
    // Wait up to 3 minutes for GitHub to register the queued run.
    for (attempt in 0 until 90) {
        val matchingRun = api.runs(owner, repo, perPage = 100, page = 1, branch = branch)
            .workflow_runs.firstOrNull { run ->
                run.id !in baselineRunIds &&
                    run.workflow_id == workflowId &&
                    run.event == "workflow_dispatch" &&
                    run.head_branch == branch
            }
        if (matchingRun != null) {
            latest = matchingRun
            onRunUpdate(matchingRun)
            if (matchingRun.status == "completed") return matchingRun
            break
        }
        delay(2_000)
    }
    val matchedId = latest?.id ?: return null
    // Once matched, poll up to 20 minutes for Android/emulator builds to complete.
    for (attempt in 0 until 240) {
        delay(5_000)
        val current = api.runs(owner, repo, perPage = 50, page = 1, branch = branch)
            .workflow_runs.firstOrNull { it.id == matchedId }
        if (current != null) {
            latest = current
            onRunUpdate(current)
            if (current.status == "completed") return current
        }
    }
    return latest
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepositoryDetailScreen(
    repository: String,
    onBack: () -> Unit,
    onSettings: () -> Unit = {},
    onOpenRepository: (String) -> Unit = {},
    initialPullMergeTab: Int? = null
) {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val compactLayout = LocalGitMonCompact.current
    val prefs = remember { context.getSharedPreferences("gitmon_repositories", Context.MODE_PRIVATE) }
    val parts = remember(repository) { repository.split("/") }
    val ownerName = parts.firstOrNull().orEmpty()
    val repoShortName = parts.getOrNull(1) ?: repository
    val repositoryUrl = "https://github.com/$repository"

    fun openUrl(link: String) {
        runCatching { uri.openUri(link) }
            .onFailure { Toast.makeText(context, "Unable to open link in browser", Toast.LENGTH_SHORT).show() }
    }

    fun copyValue(label: String, value: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
    }

    var branch by remember { mutableStateOf(prefs.getString("branch:$repository", null) ?: "main") }
    var defaultBranch by remember { mutableStateOf("main") }
    var branches by remember { mutableStateOf<List<BranchInfo>>(emptyList()) }
    var runs by remember { mutableStateOf<List<WorkflowRun>>(emptyList()) }
    var latestArtifacts by remember { mutableStateOf<List<WorkflowArtifact>>(emptyList()) }
    var commits by remember { mutableStateOf<List<CommitInfo>>(emptyList()) }
    var issues by remember { mutableStateOf<List<IssueInfo>>(emptyList()) }
    var pullRequests by remember { mutableStateOf<List<PullRequestInfo>>(emptyList()) }
    var releases by remember { mutableStateOf<List<ReleaseInfo>>(emptyList()) }
    var checks by remember { mutableStateOf<List<CheckRunInfo>>(emptyList()) }
    var languages by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var contributors by remember { mutableStateOf<List<ContributorInfo>>(emptyList()) }
    var rootFiles by remember { mutableStateOf<List<GitHubContent>>(emptyList()) }
    var androidProject by remember { mutableStateOf(prefs.getBoolean("is_android:$repository", false)) }
    var repoIsPrivate by remember { mutableStateOf(prefs.getString("repo_visibility:$repository", null) == "Private") }
    var repoIconPath by remember(repository) { mutableStateOf(prefs.getString("repo_icon_path:$repository", null)) }
    var visibilityConfirmDialog by remember { mutableStateOf(false) }
    var visibilityUpdating by remember { mutableStateOf(false) }

    var explorerFiles by remember { mutableStateOf<List<GitHubContent>>(emptyList()) }
    var explorerPath by remember { mutableStateOf("") }
    var explorerLoading by remember { mutableStateOf(false) }
    var explorerError by remember { mutableStateOf<String?>(null) }
    var explorerQuery by remember { mutableStateOf("") }
    var explorerKindFilter by remember { mutableStateOf("All") }

    var workflows by remember { mutableStateOf<List<WorkflowInfo>>(emptyList()) }
    var apkWorkflows by remember { mutableStateOf<List<WorkflowInfo>>(emptyList()) }
    var otherDispatchableWorkflows by remember { mutableStateOf<List<WorkflowInfo>>(emptyList()) }
    var apkWorkflowScanLoading by remember { mutableStateOf(false) }
    var apkWorkflowScanError by remember { mutableStateOf<String?>(null) }
    var pendingDispatch by remember { mutableStateOf<WorkflowInfo?>(null) }
    var pendingDispatchIsApk by remember { mutableStateOf(false) }
    var dispatchMessage by remember { mutableStateOf<String?>(null) }
    var browserFallbackUrl by remember { mutableStateOf<String?>(null) }
    var dispatchNeedsTokenFix by remember { mutableStateOf(false) }
    var inlineAuthOpen by remember { mutableStateOf(false) }
    var dispatchTrackingBanner by remember { mutableStateOf<String?>(null) }
    var trackingJob by remember { mutableStateOf<Job?>(null) }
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
    var issueActionError by remember { mutableStateOf<String?>(null) }
    var newIssueTitle by remember { mutableStateOf("") }
    var newIssueBody by remember { mutableStateOf("") }
    var issueSubmitting by remember { mutableStateOf(false) }

    var selectedPr by remember { mutableStateOf<PullRequestDetail?>(null) }
    var prReviews by remember { mutableStateOf<List<PullRequestReviewInfo>>(emptyList()) }
    var prFiles by remember { mutableStateOf<List<PullRequestFileInfo>>(emptyList()) }
    var prComments by remember { mutableStateOf<List<IssueCommentInfo>>(emptyList()) }
    var prCommentText by remember { mutableStateOf("") }
    var prMergeMethod by remember { mutableStateOf("merge") }
    var prActionLoading by remember { mutableStateOf(false) }
    var prActionError by remember { mutableStateOf<String?>(null) }
    var prLoading by remember { mutableStateOf(false) }
    var branchToDelete by remember { mutableStateOf<String?>(null) }
    var branchDeleteLoading by remember { mutableStateOf(false) }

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

    var selectedTab by rememberSaveable(repository) { mutableIntStateOf(0) }
    var explorerSubTab by rememberSaveable(repository) { mutableIntStateOf(0) }
    var actionsSubTab by rememberSaveable(repository) { mutableIntStateOf(0) }
    var communitySubTab by rememberSaveable(repository) { mutableIntStateOf(0) }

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
    var previewFileSha by remember { mutableStateOf<String?>(null) }
    var previewHtmlUrl by remember { mutableStateOf<String?>(null) }
    var previewCanEdit by remember { mutableStateOf(true) }
    var createBranchDialog by remember { mutableStateOf(false) }
    var forkRepoDialog by remember { mutableStateOf(false) }
    var createPrDialog by remember { mutableStateOf(false) }
    var newFileDialog by remember { mutableStateOf(false) }
    var uploadUri by remember { mutableStateOf<Uri?>(null) }
    var downloadedFile by remember { mutableStateOf<DownloadedRepoFile?>(null) }
    var localRepoCopy by remember { mutableStateOf<LocalRepoCopy?>(null) }
    var localRepoVersion by remember { mutableIntStateOf(0) }
    var pullMergeDialogTab by remember { mutableStateOf<Int?>(initialPullMergeTab) }
    var pullMergeSourceHint by remember { mutableStateOf<String?>(null) }
    var pullMergeTargetHint by remember { mutableStateOf<String?>(null) }
    var downloadingBanner by remember { mutableStateOf<String?>(null) }
    var autoIncrementVersionOnBuild by remember { mutableStateOf(true) }

    val fileUploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uriPicked ->
        if (uriPicked != null) uploadUri = uriPicked
    }

    fun downloadRepoFile(filePath: String, fileName: String) {
        if (parts.size != 2 || downloadingBanner != null) return
        downloadingBanner = "Downloading $fileName…"
        scope.launch {
            try {
                val token = runCatching { TokenStore(context).getToken() }.getOrNull()
                val rawUrl = "https://api.github.com/repos/${parts[0]}/${parts[1]}/contents/${Uri.encode(filePath, "/")}?ref=${Uri.encode(branch)}"
                downloadedFile = ArtifactDownloader.downloadToDeviceDownloads(
                    context = context,
                    url = rawUrl,
                    acceptHeader = "application/vnd.github.raw+json",
                    token = token,
                    repository = repository,
                    fileName = fileName
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                Toast.makeText(context, failure.message ?: "Unable to download file", Toast.LENGTH_LONG).show()
            } finally {
                downloadingBanner = null
            }
        }
    }

    fun saveRepoLocally() {
        if (parts.size != 2 || downloadingBanner != null) return
        downloadingBanner = "Downloading $repoShortName ($branch) locally…"
        scope.launch {
            try {
                val token = runCatching { TokenStore(context).getToken() }.getOrNull()
                val localDirPrev = prefs.getString("local_repo_path:$repository", null)?.let(::File)
                val preserveSet = if (localDirPrev != null && localDirPrev.exists()) {
                    prefs.getStringSet("local_edited_paths:$repository", emptySet()).orEmpty()
                } else emptySet()
                val copy = ArtifactDownloader.downloadRepoLocally(
                    context = context,
                    token = token,
                    owner = parts[0],
                    repo = parts[1],
                    branch = branch,
                    preserveRelativePaths = preserveSet
                )
                val remoteSha = commits.firstOrNull()?.sha ?: runCatching {
                    GitHubApiFactory.create(token).branchDetail(parts[0], parts[1], Uri.encode(branch, "/")).commit?.sha
                }.getOrNull()
                val editor = prefs.edit()
                    .putString("local_repo_path:$repository", copy.localDir.absolutePath)
                    .putInt("local_repo_files:$repository", copy.fileCount)
                    .putString("local_repo_branch:$repository", branch)
                    .putString("local_repo_zip_uri:$repository", copy.zipUri.toString())
                    .putString("local_repo_zip_loc:$repository", copy.zipLocation)
                if (!remoteSha.isNullOrBlank()) editor.putString("local_repo_sha:$repository", remoteSha)
                editor.apply()
                localRepoVersion++
                localRepoCopy = copy
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                Toast.makeText(context, failure.message ?: "Unable to download repository locally", Toast.LENGTH_LONG).show()
            } finally {
                downloadingBanner = null
            }
        }
    }

    fun openApkInstallerIntent(apkUri: Uri) {
        val viewIntent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(apkUri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(viewIntent) }
            .recoverCatching {
                @Suppress("DEPRECATION")
                context.startActivity(
                    Intent(Intent.ACTION_INSTALL_PACKAGE)
                        .setDataAndType(apkUri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            .onFailure { Toast.makeText(context, "Unable to open APK installer: ${it.message}", Toast.LENGTH_LONG).show() }
    }

    val installSettingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val selected = pendingApkUri
        if (selected != null) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()) {
                pendingApkUri = null
                openApkInstallerIntent(selected)
            } else {
                Toast.makeText(
                    context,
                    "Please allow GitMon to install unknown apps, then tap Install APK again.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    val apkInstaller = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { selected ->
        if (selected != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                pendingApkUri = selected
                runCatching {
                    installSettingsLauncher.launch(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    )
                }.onFailure {
                    Toast.makeText(context, "Unable to open unknown-apps settings: ${it.message}", Toast.LENGTH_LONG).show()
                }
            } else {
                openApkInstallerIntent(selected)
            }
        }
    }

    fun startApkInstall(apkUri: Uri) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            pendingApkUri = apkUri
            runCatching {
                installSettingsLauncher.launch(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                )
            }.onFailure {
                Toast.makeText(context, "Unable to open unknown-apps settings: ${it.message}", Toast.LENGTH_LONG).show()
            }
        } else {
            openApkInstallerIntent(apkUri)
        }
    }

    fun downloadAndInstallArtifact(artifact: WorkflowArtifact) {
        if (artifact.id in artifactBusy) return
        val downloadJob = scope.launch {
            artifactBusy = artifactBusy + artifact.id
            artifactMessages = artifactMessages + (artifact.id to "Downloading file…")
            artifactProgress = artifactProgress + (artifact.id to 0)
            try {
                val token = TokenStore(context).getToken()
                val url = artifact.archive_download_url
                    ?: throw IllegalStateException("Download link is missing")
                val zip = ArtifactDownloader.download(context, url, token, artifact.id) { progress ->
                    artifactProgress = artifactProgress + (artifact.id to progress)
                }
                artifactMessages = artifactMessages + (artifact.id to "Unpacking APK…")
                context.getSharedPreferences("gitmon_artifact_downloads", Context.MODE_PRIVATE)
                    .edit().putString("zip:$repository:${artifact.id}", zip.absolutePath).apply()
                val apk = ArtifactDownloader.extractFirstApk(context, zip)
                if (apk == null) {
                    artifactMessages = artifactMessages + (artifact.id to "No APK inside this ZIP. You can share the ZIP file instead.")
                } else {
                    context.getSharedPreferences("gitmon_artifact_downloads", Context.MODE_PRIVATE)
                        .edit().putString("apk:$repository:${artifact.id}", apk.absolutePath).apply()
                    artifactMessages = artifactMessages + (artifact.id to "Ready! Opening installer…")
                    val apkUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
                    startApkInstall(apkUri)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                artifactProgress = artifactProgress - artifact.id
                artifactMessages = artifactMessages + (artifact.id to (failure.message ?: "Download failed. Tap to try again."))
            } finally {
                artifactBusy = artifactBusy - artifact.id
                artifactJobs = artifactJobs - artifact.id
            }
        }
        artifactJobs = artifactJobs + (artifact.id to downloadJob)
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
            repoIsPrivate = repoInfo.`private`
            prefs.edit()
                .putString("repo_visibility:$repository", if (repoInfo.`private`) "Private" else "Public")
                .apply()
            defaultBranch = repoInfo.default_branch.ifBlank { "main" }
            val savedBranch = prefs.getString("branch:$repository", null)
            if (savedBranch == null && repoInfo.default_branch.isNotBlank()) {
                branch = repoInfo.default_branch
                prefs.edit().putString("branch:$repository", branch).apply()
            }
            val loadedBranches = loadSection("Branches", emptyList()) {
                api.branches(parts[0], parts[1], perPage = 100, page = 1)
            }
            branches = loadedBranches
            branchPage = 1
            hasMoreBranches = loadedBranches.size == 100
            if (loadedBranches.isNotEmpty() && loadedBranches.none { it.name == branch }) {
                val remoteBranch = runCatching {
                    api.branchDetail(parts[0], parts[1], Uri.encode(branch, "/"))
                }.getOrNull()
                if (remoteBranch != null) {
                    branches = listOf(remoteBranch) + loadedBranches
                } else {
                    branch = loadedBranches.first().name
                    prefs.edit().putString("branch:$repository", branch).apply()
                }
            } else if (loadedBranches.isEmpty() && (branch.isBlank() || savedBranch == null)) {
                branch = repoInfo.default_branch.ifBlank { "main" }
                prefs.edit().putString("branch:$repository", branch).apply()
            }
            runs = loadSection("Build history", runs) {
                api.runs(parts[0], parts[1], perPage = 20, page = 1, branch = branch).workflow_runs
            }
            runPage = 1
            hasMoreRuns = runs.size == 20
            val latestCompletedRun = runs.firstOrNull { it.status == "completed" }
            latestArtifacts = if (latestCompletedRun != null) {
                loadSection("Latest build files", latestArtifacts) {
                    api.artifacts(parts[0], parts[1], latestCompletedRun.id).artifacts.filterNot { it.expired }
                }
            } else emptyList()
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
            rootFiles = loadSection("Files", rootFiles) { api.rootContents(parts[0], parts[1], branch) }
            androidProject = loadSection("Android detection", AndroidProjectDetection.isAndroidProject(rootFiles)) {
                AndroidProjectDetection.detect(api, parts[0], parts[1], branch, rootFiles)
            }
            prefs.edit().putBoolean("is_android:$repository", androidProject).apply()
            runCatching {
                val localPath = prefs.getString("local_repo_path:$repository", null)
                val resolvedIcon = RepoAppIconFetcher.ensureRepoIcon(
                    context = context,
                    api = api,
                    owner = parts[0],
                    repo = parts[1],
                    branch = branch,
                    ownerAvatarUrl = repoInfo.owner?.avatar_url,
                    localDirPath = localPath
                )
                if (resolvedIcon != null) repoIconPath = resolvedIcon
            }
            explorerFiles = rootFiles
            explorerPath = ""
            explorerError = null
            checks = commits.firstOrNull()?.let { sha ->
                loadSection("Commit checks", checks) { api.checkRuns(parts[0], parts[1], sha.sha).check_runs }
            } ?: emptyList()
            expandedRun?.let { id ->
                jobs = loadSection("Build steps", jobs) { api.jobs(parts[0], parts[1], id).jobs }
                artifacts = loadSection("Build files", artifacts) {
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
        } finally {
            loading = false
        }
    }

    fun startBuildWorkflowScan() {
        androidBuildPicker = true
        apkWorkflowScanLoading = true
        apkWorkflowScanError = null
        apkWorkflows = emptyList()
        otherDispatchableWorkflows = emptyList()
        scope.launch {
            try {
                val api = GitHubApiFactory.create(runCatching { TokenStore(context).getToken() }.getOrNull())
                val availableWorkflows = api.workflows(parts[0], parts[1]).workflows
                workflows = availableWorkflows
                if (availableWorkflows.isEmpty()) {
                    apkWorkflowScanError = "No GitHub Actions workflows found. Create one below or check your token permissions."
                } else {
                    val eligible = mutableListOf<WorkflowInfo>()
                    val otherDispatchable = mutableListOf<WorkflowInfo>()
                    val unreadable = mutableListOf<String>()
                    availableWorkflows.forEach { workflow ->
                        try {
                            val definition = try {
                                api.workflowFile(parts[0], parts[1], Uri.encode(workflow.path, "/"), branch)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Throwable) {
                                api.workflowFile(
                                    parts[0], parts[1], Uri.encode(workflow.path, "/"),
                                    defaultBranch.ifBlank { "main" }
                                )
                            }
                            val yaml = if (definition.encoding.equals("base64", true)) {
                                Base64.decode(definition.content.replace("\n", ""), Base64.DEFAULT).toString(Charsets.UTF_8)
                            } else definition.content
                            if (WorkflowValidation.supportsManualDispatch(yaml)) {
                                if (WorkflowValidation.buildsAndroidApkArtifact(yaml)) eligible += workflow
                                else otherDispatchable += workflow
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            unreadable += workflow.name + ": " + (failure.message ?: "not readable on $branch")
                        }
                    }
                    apkWorkflows = eligible
                    otherDispatchableWorkflows = otherDispatchable
                    if (eligible.isEmpty() && otherDispatchable.isEmpty()) {
                        apkWorkflowScanError = buildString {
                            append("No manual build workflow found on '$defaultBranch'. ")
                            append("Tap 'Create Build Workflow' below to add one automatically.")
                            if (unreadable.isNotEmpty()) append("\nCould not read: " + unreadable.take(3).joinToString("; "))
                        }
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
    }

    fun previewFile(file: GitHubContent) {
        val extension = file.name.substringAfterLast('.', "").lowercase()
        val textExtensions = setOf(
            "kt", "kts", "java", "xml", "json", "yaml", "yml", "md", "txt",
            "gradle", "properties", "toml", "sh", "bat", "ps1", "py", "js", "ts", "html", "css",
            "c", "h", "cpp", "sql", "gitignore", "pro", "cfg", "ini"
        )
        val requestId = ++previewRequestId
        previewTitle = file.path
        previewContent = null
        previewError = null
        previewFileSha = null
        previewHtmlUrl = file.html_url
        previewCanEdit = true
        if (extension !in textExtensions && file.name !in setOf("Dockerfile", "Makefile", ".gitignore", ".editorconfig")) {
            previewLoading = false
            previewCanEdit = false
            previewError = "This file is not plain text. Tap Download to save it to your phone, or GitHub to view it online."
            return
        }
        previewLoading = true
        scope.launch {
            try {
                if (file.size > 256L * 1024L) {
                    previewCanEdit = false
                    throw IllegalStateException("File is larger than 256 KB. Tap Download to save it to your phone.")
                }
                val api = GitHubApiFactory.create(runCatching { TokenStore(context).getToken() }.getOrNull())
                val response = api.fileContent(parts[0], parts[1], Uri.encode(file.path, "/"), branch)
                if (!response.encoding.equals("base64", true) || response.content.isNullOrBlank()) {
                    previewCanEdit = false
                    throw IllegalStateException("This file cannot be edited as text.")
                }
                val decoded = Base64.decode(response.content, Base64.DEFAULT).toString(Charsets.UTF_8)
                if (requestId == previewRequestId) {
                    previewFileSha = response.sha
                    previewContent = decoded.take(80000)
                    previewCanEdit = decoded.length <= 80000
                    if (decoded.length > 80000) {
                        previewError = "Preview truncated at 80,000 characters. Editing is disabled to prevent losing the end of the file."
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                if (requestId == previewRequestId) previewError = failure.message ?: "Unable to open file"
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
            if (requestId == explorerRequestId) {
                explorerError = when (t) {
                    is retrofit2.HttpException -> "Unable to open folder (HTTP ${t.code()})"
                    else -> t.message ?: "Unable to open folder"
                }
            }
        } finally {
            if (requestId == explorerRequestId) explorerLoading = false
        }
    }

    LaunchedEffect(repository, branch) { load() }

    val latestRun = runs.firstOrNull()
    val latestState = latestRun?.let { normalizeState(it.status, it.conclusion).name } ?: "NO_RECENT_BUILDS"

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                val destinations = listOf(
                    Triple("Home", Icons.Default.Home, 0),
                    Triple("Builds", Icons.Default.PlayArrow, 1),
                    Triple("Files", Icons.Default.FolderOpen, 2),
                    Triple("Updates", Icons.Default.People, 3)
                )
                destinations.forEach { (label, icon, index) ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = { Icon(icon, contentDescription = null) },
                        label = { Text(label, maxLines = 1) },
                        alwaysShowLabel = true
                    )
                }
            }
        },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        RepoIconBadge(isAndroid = androidProject, iconPath = repoIconPath, size = 34.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                repoShortName,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "$ownerName · ${if (repoIsPrivate) "Private" else "Public"} · $branch",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { scope.launch { load() } }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(if (compactLayout) 10.dp else 14.dp),
            contentPadding = PaddingValues(
                start = if (compactLayout) 12.dp else 16.dp,
                end = if (compactLayout) 12.dp else 16.dp,
                top = 8.dp,
                bottom = 24.dp
            )
        ) {
            if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }

            downloadingBanner?.let { dlBanner ->
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(dlBanner, style = MaterialTheme.typography.bodySmall)
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            dispatchTrackingBanner?.let { banner ->
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    banner,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = {
                                    trackingJob?.cancel()
                                    trackingJob = null
                                    dispatchTrackingBanner = null
                                }) { Text("Stop") }
                            }
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            error?.let { message ->
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            message,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }

            if (sectionWarnings.isNotEmpty()) item {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Some sections couldn't load", style = MaterialTheme.typography.titleSmall)
                        sectionWarnings.forEach { warning -> Text("• $warning", style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }

            // TAB 0: HOME
            if (selectedTab == 0) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("Build Status", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        friendlyStatusUi(latestState).description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                StatusBadge(latestState)
                            }
                            latestRun?.let { run ->
                                Text(
                                    "Last run: ${run.name ?: run.display_title ?: "Build"} (#${run.run_number ?: run.id})",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("Current Branch", style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(branch, style = MaterialTheme.typography.titleSmall)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(onClick = { branchPicker = true }) { Text("Switch") }
                                    OutlinedButton(onClick = { createBranchDialog = true }) { Text("New Branch") }
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    VisibilityBadge(isPrivate = repoIsPrivate)
                                    Text(
                                        if (repoIsPrivate) "Only you and invited collaborators can see this repository."
                                        else "Anyone on GitHub can view this repository.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                OutlinedButton(
                                    onClick = { visibilityConfirmDialog = true },
                                    enabled = !visibilityUpdating
                                ) {
                                    Text(if (repoIsPrivate) "Make Public" else "Make Private")
                                }
                            }
                        }
                    }
                }

                // Pull & Merge (AI Sync) card right on Home tab
                item {
                    val savedLocalSha = remember(localRepoVersion, repository) {
                        prefs.getString("local_repo_sha:$repository", null)
                    }
                    val savedLocalBranch = remember(localRepoVersion, repository) {
                        prefs.getString("local_repo_branch:$repository", null)
                    }
                    val remoteHead = commits.firstOrNull()
                    val remoteShort = remoteHead?.sha?.take(7)
                    val openPrCount = pullRequests.count { it.state == "open" }
                    val otherBranchesCount = (branches.size - 1).coerceAtLeast(0)
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f))
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.AutoMirrored.Filled.CallMerge, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                                Column(Modifier.weight(1f)) {
                                    Text("Pull & Merge (AI Sync)", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Pull commits pushed by AI tools, inspect file diffs & conflicts, and merge branches or PRs.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            val syncSummary = buildString {
                                if (remoteShort != null) append("GitHub '$branch': $remoteShort")
                                else append("Branch: $branch")
                                if (!savedLocalSha.isNullOrBlank() && savedLocalBranch == branch) {
                                    if (remoteHead?.sha == savedLocalSha) append(" · Local copy up to date")
                                    else append(" · Newer commit on GitHub (phone has ${savedLocalSha.take(7)})")
                                }
                                if (otherBranchesCount > 0) append(" · $otherBranchesCount other branch(es)")
                                if (openPrCount > 0) append(" · $openPrCount open PR(s)")
                            }
                            Text(
                                syncSummary,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        pullMergeSourceHint = null
                                        pullMergeTargetHint = branch
                                        pullMergeDialogTab = 0
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" Pull Updates", maxLines = 1)
                                }
                                Button(
                                    onClick = {
                                        pullMergeSourceHint = null
                                        pullMergeTargetHint = null
                                        pullMergeDialogTab = 1
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.CallMerge, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" Merge Branch", maxLines = 1)
                                }
                            }
                        }
                    }
                }

                if (androidProject) item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.Build, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text("Android App (APK)", style = MaterialTheme.typography.titleMedium)
                            }
                            Text(
                                "Build a fresh APK on GitHub, download the latest finished APK, or install an APK saved on your phone.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = { startBuildWorkflowScan() },
                                enabled = !apkWorkflowScanLoading,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(if (apkWorkflowScanLoading) " Checking workflows…" else " Build New APK")
                            }
                            val quickArtifact = latestArtifacts.firstOrNull {
                                it.name.contains("apk", ignoreCase = true) ||
                                    it.name.contains("debug", ignoreCase = true) ||
                                    it.name.contains("release", ignoreCase = true)
                            } ?: latestArtifacts.firstOrNull()
                            quickArtifact?.let { artifact ->
                                val isBusy = artifact.id in artifactBusy
                                OutlinedButton(
                                    onClick = { downloadAndInstallArtifact(artifact) },
                                    enabled = !isBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Text(if (isBusy) " Downloading Latest APK…" else " Download & Install Latest (${artifact.name})")
                                }
                                artifactProgress[artifact.id]?.let { progress ->
                                    if (progress < 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                                    else LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                                }
                                artifactMessages[artifact.id]?.let { msg ->
                                    Text(msg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            OutlinedButton(
                                onClick = { apkInstaller.launch(arrayOf("application/vnd.android.package-archive")) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(" Install APK from Phone")
                            }
                        }
                    }
                }

                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Latest Change & Quick Links", style = MaterialTheme.typography.titleMedium)
                            val latestCommit = commits.firstOrNull()
                            if (latestCommit != null) {
                                Text(
                                    latestCommit.commit?.message?.lineSequence()?.firstOrNull() ?: "Commit",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    "By ${latestCommit.commit?.author?.name ?: "Unknown"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Text(
                                    "No recent changes loaded for $branch.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { selectedTab = 1 },
                                    modifier = Modifier.weight(1f)
                                ) { Text("All Builds (${runs.size})", maxLines = 1) }
                                OutlinedButton(
                                    onClick = { selectedTab = 2 },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Browse Files", maxLines = 1) }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { forkRepoDialog = true },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.CallSplit, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" Fork Repo", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { saveRepoLocally() },
                                    enabled = downloadingBanner == null,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" Save Locally", maxLines = 1)
                                }
                            }
                            val savedLocalPath = remember(localRepoVersion, repository) {
                                prefs.getString("local_repo_path:$repository", null)
                            }
                            val savedLocalFiles = remember(localRepoVersion, repository) {
                                prefs.getInt("local_repo_files:$repository", 0)
                            }
                            val savedZipUri = remember(localRepoVersion, repository) {
                                prefs.getString("local_repo_zip_uri:$repository", null)
                                    ?.let { runCatching { Uri.parse(it) }.getOrNull() }
                                    ?: Uri.EMPTY
                            }
                            val savedZipLoc = remember(localRepoVersion, repository) {
                                prefs.getString("local_repo_zip_loc:$repository", null) ?: "Downloads/GitMon/"
                            }
                            if (!savedLocalPath.isNullOrBlank() && File(savedLocalPath).exists()) {
                                TextButton(
                                    onClick = {
                                        localRepoCopy = LocalRepoCopy(
                                            localDir = File(savedLocalPath),
                                            fileCount = savedLocalFiles,
                                            zipLocation = savedZipLoc,
                                            zipUri = savedZipUri
                                        )
                                    }
                                ) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" Browse Local Copy ($savedLocalFiles files)")
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TextButton(onClick = { openUrl(repositoryUrl) }) {
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" GitHub")
                                }
                                TextButton(onClick = { copyValue("Repository link", repositoryUrl) }) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" Copy Link")
                                }
                                TextButton(onClick = {
                                    val summary = buildString {
                                        appendLine("Repository: $repository")
                                        appendLine("Link: $repositoryUrl")
                                        appendLine("Branch: $branch")
                                        appendLine("Status: ${friendlyStatusUi(latestState).label}")
                                        latestRun?.let {
                                            appendLine("Latest build: ${it.name ?: it.display_title ?: "Build"} (${it.conclusion ?: it.status ?: "unknown"})")
                                        }
                                        latestCommit?.let {
                                            appendLine("Latest change: ${it.commit?.message?.lineSequence()?.firstOrNull().orEmpty()}")
                                        }
                                    }.trim()
                                    copyValue("Repository summary", summary)
                                }) { Text("Copy Summary") }
                            }
                        }
                    }
                }
            }

            // TAB 1: BUILDS
            if (selectedTab == 1) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WorkspaceMetric("Total Builds", runs.size, Modifier.weight(1f))
                            WorkspaceMetric(
                                "Running",
                                runs.count { it.status == "in_progress" || it.status == "queued" },
                                Modifier.weight(1f)
                            )
                            WorkspaceMetric("Workflows", workflows.size, Modifier.weight(1f))
                        }
                        TabRow(selectedTabIndex = actionsSubTab) {
                            listOf("Build History", "Start a Build").forEachIndexed { index, label ->
                                Tab(selected = actionsSubTab == index, onClick = { actionsSubTab = index }, text = { Text(label) })
                            }
                        }
                    }
                }

                if (actionsSubTab == 1) item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Start a Build on '$branch'", style = MaterialTheme.typography.titleMedium)
                            if (workflows.isEmpty()) {
                                Text(
                                    "No workflows found, or your GitHub token doesn't have permission to view them.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            workflows.forEach { workflow ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(workflow.name, style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            workflow.path,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Button(onClick = {
                                        pendingDispatchIsApk = false
                                        autoIncrementVersionOnBuild = false
                                        pendingDispatch = workflow
                                    }) { Text("Run") }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                            }
                        }
                    }
                }

                if (actionsSubTab == 0 && !loading && runs.isEmpty()) item {
                    Text(
                        "No builds found for branch '$branch'.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (actionsSubTab == 0) items(runs, key = { it.id }) { run ->
                    val expanded = expandedRun == run.id
                    val runState = normalizeState(run.status, run.conclusion).name
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        run.name ?: run.display_title ?: "Build",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        "#${run.run_number ?: run.id} · ${friendlyEventLabel(run.event)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                StatusBadge(runState)
                            }
                            run.head_commit?.message?.lineSequence()?.firstOrNull()?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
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
                                                    if (requestId == runDetailsRequestId) error = t.message ?: "Unable to load build details"
                                                } finally {
                                                    if (requestId == runDetailsRequestId) runDetailsLoading = false
                                                }
                                            }
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(if (expanded) "Hide Details" else "Files & Steps")
                                }
                                run.html_url?.let { link ->
                                    TextButton(onClick = { openUrl(link) }) { Text("GitHub") }
                                }
                            }
                            if (run.status == "in_progress" || run.status == "queued") {
                                TextButton(onClick = { pendingAction = run.id to "cancel" }) { Text("Stop Build") }
                            }
                            if (run.conclusion == "failure" || run.conclusion == "timed_out") {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { pendingAction = run.id to "rerun_failed" }) { Text("Retry Failed Steps") }
                                    TextButton(onClick = { pendingAction = run.id to "rerun" }) { Text("Rebuild All") }
                                }
                            }

                            if (expanded) {
                                HorizontalDivider()
                                if (runDetailsLoading) LinearProgressIndicator(Modifier.fillMaxWidth())

                                // Downloadable files first so users immediately see APK buttons
                                Text("Downloadable Files", style = MaterialTheme.typography.titleSmall)
                                if (!runDetailsLoading && artifacts.isEmpty()) {
                                    Text(
                                        "No downloadable files available for this build.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                artifacts.forEach { artifact ->
                                    val artifactPrefs = context.getSharedPreferences("gitmon_artifact_downloads", Context.MODE_PRIVATE)
                                    val savedPath = artifactPrefs.getString("apk:$repository:${artifact.id}", null)
                                    val installedApk = savedPath?.let(::File)?.takeIf { it.exists() }
                                    val savedZip = artifactPrefs.getString("zip:$repository:${artifact.id}", null)?.let(::File)?.takeIf { it.exists() }

                                    Surface(
                                        Modifier.fillMaxWidth(),
                                        shape = MaterialTheme.shapes.medium,
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                    ) {
                                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(artifact.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                            Text(
                                                "${artifact.size_in_bytes / 1024} KB",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Button(
                                                    onClick = { downloadAndInstallArtifact(artifact) },
                                                    enabled = artifact.id !in artifactBusy,
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text(if (artifact.id in artifactBusy) "Downloading…" else "Download & Install")
                                                }
                                                if (artifact.id in artifactBusy) {
                                                    TextButton(onClick = { artifactJobs[artifact.id]?.cancel() }) { Text("Cancel") }
                                                }
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                if (installedApk != null) {
                                                    OutlinedButton(onClick = {
                                                        runCatching {
                                                            val apkUri = FileProvider.getUriForFile(
                                                                context, "${context.packageName}.fileprovider", installedApk
                                                            )
                                                            startApkInstall(apkUri)
                                                        }.onFailure {
                                                            Toast.makeText(context, it.message ?: "Unable to install APK", Toast.LENGTH_LONG).show()
                                                        }
                                                    }) { Text("Install Saved APK") }
                                                }
                                                if (savedZip != null) {
                                                    TextButton(onClick = {
                                                        runCatching {
                                                            val archiveUri = FileProvider.getUriForFile(
                                                                context, "${context.packageName}.fileprovider", savedZip
                                                            )
                                                            val share = Intent(Intent.ACTION_SEND).apply {
                                                                type = "application/zip"
                                                                putExtra(Intent.EXTRA_STREAM, archiveUri)
                                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                            }
                                                            context.startActivity(Intent.createChooser(share, "Share build file"))
                                                        }.onFailure {
                                                            Toast.makeText(context, it.message ?: "Unable to share file", Toast.LENGTH_LONG).show()
                                                        }
                                                    }) { Text("Share ZIP") }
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

                                Text("Build Steps", style = MaterialTheme.typography.titleSmall)
                                if (!runDetailsLoading && jobs.isEmpty()) {
                                    Text("No steps recorded for this build.", style = MaterialTheme.typography.bodySmall)
                                }
                                jobs.forEach { job ->
                                    Card(
                                        Modifier.fillMaxWidth(),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f))
                                    ) {
                                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text(job.name ?: "Job", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                                val jobState = job.conclusion ?: job.status ?: "unknown"
                                                Text(
                                                    jobState.replace('_', ' ').uppercase(),
                                                    color = when (jobState) {
                                                        "success" -> MaterialTheme.colorScheme.primary
                                                        "failure", "cancelled", "timed_out" -> MaterialTheme.colorScheme.error
                                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                                    style = MaterialTheme.typography.labelSmall
                                                )
                                            }
                                            val completedSteps = job.steps.count { it.conclusion != null }
                                            Text(
                                                "$completedSteps of ${job.steps.size} steps finished",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            if (job.steps.isNotEmpty()) {
                                                LinearProgressIndicator(
                                                    progress = { completedSteps.toFloat() / job.steps.size.toFloat() },
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            }
                                            job.steps.forEach { step ->
                                                val stepState = step.conclusion ?: step.status ?: "pending"
                                                Row(
                                                    Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Box(
                                                        Modifier.size(7.dp).background(
                                                            when (stepState) {
                                                                "success" -> MaterialTheme.colorScheme.primary
                                                                "failure", "cancelled" -> MaterialTheme.colorScheme.error
                                                                else -> MaterialTheme.colorScheme.outline
                                                            },
                                                            CircleShape
                                                        )
                                                    )
                                                    Text(
                                                        "${step.number ?: ""}. ${step.name ?: "Step"}",
                                                        modifier = Modifier.weight(1f),
                                                        style = MaterialTheme.typography.bodySmall
                                                    )
                                                    Text(
                                                        stepState.replace('_', ' '),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    TextButton(onClick = {
                                        scope.launch {
                                            logTitle = job.name ?: "Build logs"
                                            logContent = "Loading logs…"
                                            try {
                                                val api = GitHubApiFactory.create(runCatching { TokenStore(context).getToken() }.getOrNull())
                                                logContent = withContext(Dispatchers.IO) {
                                                    api.jobLogs(parts[0], parts[1], job.id).use { body ->
                                                        val rawBytes = body.bytes()
                                                        val output = StringBuilder()
                                                        ZipInputStream(rawBytes.inputStream()).use { zip ->
                                                            var entry = zip.nextEntry
                                                            val buffer = ByteArray(8192)
                                                            while (entry != null && output.length < 1_000_000) {
                                                                ensureActive()
                                                                output.append("\n===== ").append(entry.name).append(" =====\n")
                                                                var count = zip.read(buffer)
                                                                while (count > 0 && output.length < 1_000_000) {
                                                                    ensureActive()
                                                                    output.append(String(buffer, 0, count, Charsets.UTF_8))
                                                                    count = zip.read(buffer)
                                                                }
                                                                zip.closeEntry()
                                                                entry = zip.nextEntry
                                                            }
                                                        }
                                                        val text = if (output.isNotBlank()) output.toString()
                                                        else rawBytes.toString(Charsets.UTF_8).take(1_000_000).ifBlank { "No log output was returned." }
                                                        if (output.length >= 1_000_000) "$text\n\n[Output truncated at 1 MB]" else text
                                                    }
                                                }
                                            } catch (cancelled: CancellationException) {
                                                throw cancelled
                                            } catch (t: Throwable) {
                                                logContent = "Unable to load logs: ${t.message ?: "unknown error"}"
                                            }
                                        }
                                    }) { Text("View Full Log") }
                                }
                            }
                        }
                    }
                }

                if (actionsSubTab == 0 && hasMoreRuns) item {
                    OutlinedButton(
                        enabled = loadingMore == null,
                        onClick = { scope.launch { loadNextPage("runs") } },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (loadingMore == "runs") "Loading…" else "Load Older Builds")
                    }
                }
            }

            // TAB 2: FILES
            if (selectedTab == 2) {
                item {
                    TabRow(selectedTabIndex = explorerSubTab) {
                        listOf("Files", "Commits", "Compare", "About").forEachIndexed { index, label ->
                            Tab(selected = explorerSubTab == index, onClick = { explorerSubTab = index }, text = { Text(label) })
                        }
                    }
                }

                if (explorerSubTab == 0) item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    if (explorerPath.isBlank()) "Main Folder ($branch)" else explorerPath,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (explorerPath.isNotBlank()) {
                                    TextButton(onClick = {
                                        val parent = explorerPath.substringBeforeLast('/', "")
                                        scope.launch { loadExplorer(parent) }
                                    }) {
                                        Icon(Icons.Default.ArrowUpward, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Text(" Up")
                                    }
                                }
                                TextButton(
                                    onClick = { scope.launch { loadExplorer(explorerPath) } },
                                    enabled = !explorerLoading
                                ) { Text("Refresh") }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { newFileDialog = true },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" New File", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { fileUploadPicker.launch(arrayOf("*/*")) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" Upload & Push", maxLines = 1)
                                }
                            }
                            OutlinedTextField(
                                value = explorerQuery,
                                onValueChange = { explorerQuery = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("Filter files by name") }
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("All", "Folders", "Files").forEach { filter ->
                                    FilterChip(
                                        selected = explorerKindFilter == filter,
                                        onClick = { explorerKindFilter = filter },
                                        label = { Text(filter) }
                                    )
                                }
                            }
                            if (explorerLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                            explorerError?.let {
                                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                            val visibleFiles = explorerFiles.filter { file ->
                                file.name.contains(explorerQuery, ignoreCase = true) &&
                                    (explorerKindFilter == "All" ||
                                        (explorerKindFilter == "Folders" && file.type == "dir") ||
                                        (explorerKindFilter == "Files" && file.type != "dir"))
                            }
                            if (!explorerLoading && visibleFiles.isEmpty()) {
                                Text(
                                    if (explorerFiles.isEmpty()) "This folder is empty."
                                    else "No files match your filter.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            visibleFiles.sortedWith(compareBy<GitHubContent> { it.type != "dir" }.thenBy { it.name.lowercase() })
                                .forEach { file ->
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .clickable {
                                                if (file.type == "dir") scope.launch { loadExplorer(file.path) }
                                                else previewFile(file)
                                            }
                                            .padding(vertical = 7.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            if (file.type == "dir") Icons.Default.Folder else Icons.Default.Description,
                                            contentDescription = null,
                                            tint = if (file.type == "dir") MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Column(Modifier.weight(1f)) {
                                            Text(file.name, style = MaterialTheme.typography.bodyMedium)
                                            Text(
                                                if (file.type == "dir") "Folder" else if (file.size >= 1024) "${file.size / 1024} KB" else "${file.size} B",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Text(
                                            if (file.type == "dir") "Open" else "Edit",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        if (file.type != "dir") {
                                            IconButton(
                                                onClick = { downloadRepoFile(file.path, file.name) },
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Icon(
                                                    Icons.Default.Download,
                                                    contentDescription = "Download ${file.name}",
                                                    modifier = Modifier.size(18.dp),
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                                }
                        }
                    }
                }

                if (explorerSubTab == 1) {
                    if (!loading && commits.isEmpty()) item { Text("No changes found for branch '$branch'.") }
                    items(commits, key = { it.sha }) { commit ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    commit.commit?.message?.lineSequence()?.firstOrNull() ?: "Commit",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    "${commit.commit?.author?.name ?: "Unknown author"} · ${commit.sha.take(7)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    if (hasMoreCommits) item {
                        OutlinedButton(
                            enabled = loadingMore == null,
                            onClick = { scope.launch { loadNextPage("commits") } },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (loadingMore == "commits") "Loading…" else "Load Older Commits")
                        }
                    }
                }

                if (explorerSubTab == 2) item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Compare Branches", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "See what changed between '$branch' and another branch.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    compareBranch?.let { "$branch → $it" } ?: "Pick a branch to compare",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                OutlinedButton(onClick = { comparePicker = true }) { Text("Choose") }
                            }
                            compareResult?.let { result ->
                                Text(
                                    "${result.ahead_by} ahead · ${result.behind_by} behind · ${result.total_commits} commits",
                                    style = MaterialTheme.typography.labelMedium
                                )
                                Text(
                                    "${result.files.size} changed files",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                result.files.take(12).forEach { file ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(file.filename, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                        Text("+${file.additions} / -${file.deletions}", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                compareBranch?.let { cmpTarget ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = {
                                                pullMergeSourceHint = cmpTarget
                                                pullMergeTargetHint = branch
                                                pullMergeDialogTab = 1
                                            },
                                            modifier = Modifier.weight(1f)
                                        ) { Text("Merge '$cmpTarget' → '$branch'", maxLines = 1) }
                                    }
                                }
                            }
                        }
                    }
                }

                if (explorerSubTab == 3) item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("About This Repository", style = MaterialTheme.typography.titleMedium)
                            Text("Languages", style = MaterialTheme.typography.labelLarge)
                            if (languages.isEmpty()) Text("No language breakdown available.", style = MaterialTheme.typography.bodySmall)
                            languages.entries.sortedByDescending { it.value }.take(6).forEach { entry ->
                                val total = languages.values.sum().coerceAtLeast(1L)
                                val percent = (entry.value * 100L / total).toInt()
                                Column {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(entry.key, style = MaterialTheme.typography.bodySmall)
                                        Text("$percent%", style = MaterialTheme.typography.labelSmall)
                                    }
                                    LinearProgressIndicator(
                                        progress = { entry.value.toFloat() / total.toFloat() },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                            HorizontalDivider()
                            Text("Contributors", style = MaterialTheme.typography.labelLarge)
                            if (contributors.isEmpty()) Text("No contributor data available.", style = MaterialTheme.typography.bodySmall)
                            contributors.forEach { contributor ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TextButton(onClick = { contributor.html_url?.let { openUrl(it) } }) {
                                        Text(contributor.login)
                                    }
                                    Text("${contributor.contributions} contributions", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            if (hasMoreContributors) {
                                TextButton(
                                    enabled = loadingMore == null,
                                    onClick = { scope.launch { loadNextPage("contributors") } }
                                ) {
                                    Text(if (loadingMore == "contributors") "Loading…" else "Load more contributors")
                                }
                            }
                        }
                    }
                }
            }

            // TAB 3: UPDATES (Releases first, then Issues, Pull Requests, Checks)
            if (selectedTab == 3) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WorkspaceMetric("Releases", releases.size, Modifier.weight(1f))
                            WorkspaceMetric("Issues", issues.size, Modifier.weight(1f))
                            WorkspaceMetric("PRs", pullRequests.size, Modifier.weight(1f))
                        }
                        TabRow(selectedTabIndex = communitySubTab) {
                            listOf("Releases", "Issues", "PRs", "Checks").forEachIndexed { index, label ->
                                Tab(selected = communitySubTab == index, onClick = { communitySubTab = index }, text = { Text(label) })
                            }
                        }
                    }
                }

                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (communitySubTab == 0) {
                                Text("Published Releases (${releases.size})", style = MaterialTheme.typography.titleMedium)
                                if (releases.isEmpty()) Text("No releases published yet.", style = MaterialTheme.typography.bodySmall)
                                releases.forEach { release ->
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(release.name ?: release.tag_name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                        Text(
                                            release.tag_name + " · " + release.assets.size + " file(s)" +
                                                (if (release.prerelease) " · Pre-release" else ""),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            release.html_url?.let { link ->
                                                TextButton(onClick = { openUrl(link) }) { Text("View Release") }
                                            }
                                        }
                                        release.assets.forEach { asset ->
                                            asset.browser_download_url?.let { link ->
                                                OutlinedButton(
                                                    onClick = { openUrl(link) },
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Text(" Download ${asset.name}")
                                                }
                                            }
                                        }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                                }
                                if (hasMoreReleases) TextButton(
                                    enabled = loadingMore == null,
                                    onClick = { scope.launch { loadNextPage("releases") } }
                                ) {
                                    Text(if (loadingMore == "releases") "Loading…" else "Load more releases")
                                }
                            }

                            if (communitySubTab == 1) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Issues (${issues.size})", style = MaterialTheme.typography.titleMedium)
                                    Button(onClick = { createIssueDialog = true }) { Text("New Issue") }
                                }
                                if (issues.isEmpty()) Text("No issues found.", style = MaterialTheme.typography.bodySmall)
                                issues.forEach { issue ->
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text("#${issue.number} ${issue.title}", style = MaterialTheme.typography.bodySmall)
                                            Text(
                                                "${issue.state.uppercase()} · ${issue.comments} comments",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        TextButton(onClick = {
                                            val requestId = ++issueDetailsRequestId
                                            selectedIssue = issue
                                            issueEditTitle = issue.title
                                            issueEditBody = issue.body.orEmpty()
                                            issueCommentText = ""
                                            issueActionError = null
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
                                                        issueActionError = failure.message ?: "Unable to load issue comments"
                                                    }
                                                } finally {
                                                    if (requestId == issueDetailsRequestId) issueManageLoading = false
                                                }
                                            }
                                        }) { Text("Open") }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                                }
                                if (hasMoreIssues) TextButton(
                                    enabled = loadingMore == null,
                                    onClick = { scope.launch { loadNextPage("issues") } }
                                ) {
                                    Text(if (loadingMore == "issues") "Loading…" else "Load more issues")
                                }
                            }

                            if (communitySubTab == 2) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Pull Requests (${pullRequests.size})", style = MaterialTheme.typography.titleMedium)
                                    Button(onClick = { createPrDialog = true }) { Text("New PR") }
                                }
                                if (pullRequests.isEmpty()) Text("No pull requests found.", style = MaterialTheme.typography.bodySmall)
                                pullRequests.forEach { pr ->
                                    Column(Modifier.fillMaxWidth()) {
                                        Text(
                                            "#${pr.number} ${pr.title} · ${pr.state}" + (if (pr.draft) " · Draft" else ""),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        Text(
                                            "${pr.head?.ref ?: "?"} → ${pr.base?.ref ?: "?"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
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
                                                        val comments = runCatching {
                                                            api.issueComments(parts[0], parts[1], pr.number)
                                                        }.getOrDefault(emptyList())
                                                        if (requestId == prDetailsRequestId) {
                                                            selectedPr = detail
                                                            prReviews = reviews
                                                            prFiles = files
                                                            prComments = comments
                                                            prCommentText = ""
                                                            prActionError = null
                                                        }
                                                    } catch (cancelled: CancellationException) {
                                                        throw cancelled
                                                    } catch (t: Throwable) {
                                                        error = t.message ?: "Unable to load pull request details"
                                                    } finally {
                                                        if (requestId == prDetailsRequestId) prLoading = false
                                                    }
                                                }
                                            }) { Text("Details") }
                                            pr.html_url?.let { link -> TextButton(onClick = { openUrl(link) }) { Text("GitHub") } }
                                        }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                                }
                                if (hasMorePullRequests) TextButton(
                                    enabled = loadingMore == null,
                                    onClick = { scope.launch { loadNextPage("pulls") } }
                                ) {
                                    Text(if (loadingMore == "pulls") "Loading…" else "Load more pull requests")
                                }
                            }

                            if (communitySubTab == 3) {
                                Text("Latest Commit Checks (${checks.size})", style = MaterialTheme.typography.titleMedium)
                                if (checks.isEmpty()) Text("No check runs found for the latest commit.", style = MaterialTheme.typography.bodySmall)
                                checks.forEach { check ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(check.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                        Text(
                                            (check.conclusion ?: check.status).uppercase(),
                                            color = if (check.conclusion == "failure") MaterialTheme.colorScheme.error
                                            else MaterialTheme.colorScheme.primary,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Shared dispatch & tracking helper
    suspend fun dispatchAndTrackWorkflow(
        workflow: WorkflowInfo,
        inputs: Map<String, String> = emptyMap(),
        incrementVersion: Boolean = autoIncrementVersionOnBuild
    ) {
        var dispatchStage = "reading workflow run history"
        dispatchNeedsTokenFix = false
        try {
            val api = GitHubApiFactory.create(TokenStore(context).getToken())
            if (incrementVersion && androidProject) {
                selectedTab = 1
                actionsSubTab = 0
                dispatchTrackingBanner = "Incrementing app version on '$branch'…"
                when (val bumpOutcome = AndroidVersionBumper.bumpRepositoryVersionOnGitHub(api, parts[0], parts[1], branch)) {
                    is RepoVersionBumpOutcome.Bumped -> {
                        val versionText = bumpOutcome.newName?.let { "$it (${bumpOutcome.newCode})" } ?: "${bumpOutcome.newCode}"
                        Toast.makeText(context, "Version incremented to $versionText", Toast.LENGTH_SHORT).show()
                        // Brief pause so GitHub registers the bump commit before dispatching the workflow.
                        delay(1_500)
                    }
                    is RepoVersionBumpOutcome.PermissionDenied -> {
                        dispatchTrackingBanner = null
                        dispatchNeedsTokenFix = true
                        if (bumpOutcome.code == 403) browserFallbackUrl = workflowBrowserUrl(repository, workflow.path)
                        dispatchMessage = githubWorkflowHttpError("updating app version before build", bumpOutcome.code, bumpOutcome.errorBody)
                        return
                    }
                    is RepoVersionBumpOutcome.Skipped -> {
                        // Proceed with build even if versionCode uses dynamic logic.
                    }
                }
            }
            val baselineRunIds = api.runs(parts[0], parts[1], perPage = 100, page = 1, branch = branch)
                .workflow_runs.map { it.id }.toSet()
            dispatchStage = "dispatching the workflow"
            val response = api.dispatchWorkflow(
                parts[0], parts[1], workflow.id,
                WorkflowDispatchRequest(ref = branch, inputs = inputs)
            )
            if (response.isSuccessful) {
                selectedTab = 1
                actionsSubTab = 0
                dispatchTrackingBanner = "Building ${workflow.name} on '$branch'… Waiting for GitHub to finish."
                val completedRun = awaitDispatchedWorkflowRun(
                    api, parts[0], parts[1], workflow.id, branch, baselineRunIds
                ) { activeRun ->
                    runs = (listOf(activeRun) + runs.filterNot { it.id == activeRun.id })
                    expandedRun = activeRun.id
                    dispatchTrackingBanner = "Build #${activeRun.run_number ?: activeRun.id} (${activeRun.status ?: "running"}) on '$branch'…"
                    runCatching {
                        val liveJobs = api.jobs(parts[0], parts[1], activeRun.id).jobs
                        if (expandedRun == activeRun.id) jobs = liveJobs
                    }
                }
                dispatchTrackingBanner = null
                trackingJob = null
                if (completedRun != null) {
                    expandedRun = completedRun.id
                    load()
                    dispatchMessage = if (completedRun.conclusion == "success") {
                        "Your APK build finished! Scroll down inside the expanded build to tap 'Download & Install'."
                    } else if (completedRun.status == "completed") {
                        "The build finished with status: ${completedRun.conclusion ?: "failure"}. Tap 'View Full Log' in the build to see why."
                    } else {
                        "Build is still running on GitHub. You can monitor it under the Builds tab."
                    }
                } else {
                    load()
                    dispatchMessage = "GitHub accepted the build, but it didn't appear in history within 3 minutes. Check the Builds tab shortly."
                }
            } else {
                val code = response.code()
                if (code == 401 || code == 403) dispatchNeedsTokenFix = true
                if (code == 403) browserFallbackUrl = workflowBrowserUrl(repository, workflow.path)
                dispatchMessage = githubWorkflowHttpError("dispatching the workflow", code, response.errorBody()?.string())
            }
        } catch (cancelled: CancellationException) {
            dispatchTrackingBanner = null
            trackingJob = null
            throw cancelled
        } catch (t: Throwable) {
            dispatchTrackingBanner = null
            trackingJob = null
            if (t is retrofit2.HttpException) {
                if (t.code() == 401 || t.code() == 403) dispatchNeedsTokenFix = true
                if (t.code() == 403) browserFallbackUrl = workflowBrowserUrl(repository, workflow.path)
            }
            dispatchMessage = if (t is retrofit2.HttpException) {
                githubWorkflowHttpError(dispatchStage, t.code(), t.response()?.errorBody()?.string())
            } else t.message ?: "Unable to start build"
        }
    }

    previewTitle?.let { activePath ->
        FileEditorDialog(
            context = context,
            owner = parts[0],
            repo = parts[1],
            branch = branch,
            defaultBranch = defaultBranch,
            branches = branches,
            filePath = activePath,
            initialContent = previewContent,
            fileSha = previewFileSha,
            canEdit = previewCanEdit,
            loading = previewLoading,
            error = previewError,
            onDismiss = {
                previewTitle = null
                previewContent = null
                previewError = null
                previewFileSha = null
                previewHtmlUrl = null
            },
            onPushed = { pushedBranch, newText, newSha ->
                previewContent = newText
                if (pushedBranch == branch && newSha != null) previewFileSha = newSha
                if (branches.none { it.name == pushedBranch }) {
                    branches = listOf(BranchInfo(pushedBranch, BranchCommit(null))) + branches
                }
                if (pushedBranch != branch) {
                    previewTitle = null
                    branch = pushedBranch
                    prefs.edit().putString("branch:$repository", branch).apply()
                } else {
                    scope.launch { loadExplorer(explorerPath) }
                }
            },
            onDeleted = {
                previewTitle = null
                previewContent = null
                previewError = null
                previewFileSha = null
                previewHtmlUrl = null
                scope.launch { loadExplorer(explorerPath) }
            },
            onDownload = { downloadRepoFile(activePath, activePath.substringAfterLast('/')) },
            onOpenOnGitHub = {
                val fallback = "$repositoryUrl/blob/${Uri.encode(branch, "/")}/${Uri.encode(activePath, "/")}"
                openUrl(previewHtmlUrl ?: fallback)
            },
            onNeedToken = {
                previewTitle = null
                inlineAuthOpen = true
            }
        )
    }

    if (newFileDialog && parts.size == 2) {
        NewFilePushDialog(
            context = context,
            owner = parts[0],
            repo = parts[1],
            branch = branch,
            defaultBranch = defaultBranch,
            branches = branches,
            currentFolder = explorerPath,
            onDismiss = { newFileDialog = false },
            onCreated = { targetBranch ->
                newFileDialog = false
                if (branches.none { it.name == targetBranch }) {
                    branches = listOf(BranchInfo(targetBranch, BranchCommit(null))) + branches
                }
                if (targetBranch != branch) {
                    branch = targetBranch
                    prefs.edit().putString("branch:$repository", branch).apply()
                } else {
                    scope.launch { loadExplorer(explorerPath) }
                }
            },
            onNeedToken = {
                newFileDialog = false
                inlineAuthOpen = true
            }
        )
    }

    uploadUri?.let { picked ->
        if (parts.size == 2) {
            UploadFilePushDialog(
                context = context,
                owner = parts[0],
                repo = parts[1],
                branch = branch,
                defaultBranch = defaultBranch,
                branches = branches,
                currentFolder = explorerPath,
                pickedUri = picked,
                onDismiss = { uploadUri = null },
                onUploaded = { targetBranch ->
                    uploadUri = null
                    if (branches.none { it.name == targetBranch }) {
                        branches = listOf(BranchInfo(targetBranch, BranchCommit(null))) + branches
                    }
                    if (targetBranch != branch) {
                        branch = targetBranch
                        prefs.edit().putString("branch:$repository", branch).apply()
                    } else {
                        scope.launch { loadExplorer(explorerPath) }
                    }
                },
                onNeedToken = {
                    uploadUri = null
                    inlineAuthOpen = true
                }
            )
        }
    }

    if (createBranchDialog && parts.size == 2) {
        CreateBranchDialog(
            context = context,
            owner = parts[0],
            repo = parts[1],
            sourceBranch = branch,
            defaultBranch = defaultBranch,
            branches = branches,
            onDismiss = { createBranchDialog = false },
            onCreated = { createdBranch ->
                createBranchDialog = false
                if (branches.none { it.name == createdBranch }) {
                    branches = listOf(BranchInfo(createdBranch, BranchCommit(null))) + branches
                }
                branch = createdBranch
                prefs.edit().putString("branch:$repository", branch).apply()
                compareBranch = null
                compareResult = null
                expandedRun = null
                jobs = emptyList()
                artifacts = emptyList()
            },
            onNeedToken = {
                createBranchDialog = false
                inlineAuthOpen = true
            }
        )
    }

    if (forkRepoDialog && parts.size == 2) {
        ForkRepositoryDialog(
            context = context,
            owner = parts[0],
            repo = parts[1],
            onDismiss = { forkRepoDialog = false },
            onOpenFork = { forkName ->
                forkRepoDialog = false
                onOpenRepository(forkName)
            },
            onNeedToken = {
                forkRepoDialog = false
                inlineAuthOpen = true
            }
        )
    }

    if (createPrDialog && parts.size == 2) {
        CreatePullRequestDialog(
            context = context,
            owner = parts[0],
            repo = parts[1],
            currentBranch = branch,
            defaultBranch = defaultBranch,
            branches = branches,
            onDismiss = { createPrDialog = false },
            onCreated = { created ->
                createPrDialog = false
                pullRequests = listOf(created) + pullRequests
            },
            onNeedToken = {
                createPrDialog = false
                inlineAuthOpen = true
            }
        )
    }

    downloadedFile?.let { file ->
        DownloadedFileDialog(
            context = context,
            downloaded = file,
            onDismiss = { downloadedFile = null }
        )
    }

    localRepoCopy?.let { copy ->
        LocalRepoCopyDialog(
            context = context,
            repository = repository,
            branch = branch,
            defaultBranch = defaultBranch,
            branches = branches,
            localDirPath = copy.localDir.absolutePath,
            fileCount = copy.fileCount,
            zipLocation = copy.zipLocation,
            zipUri = copy.zipUri.takeIf { it != Uri.EMPTY },
            onDismiss = { localRepoCopy = null },
            onRefreshCopy = {
                localRepoCopy = null
                saveRepoLocally()
            },
            onDeleteCopy = {
                runCatching { copy.localDir.deleteRecursively() }
                prefs.edit()
                    .remove("local_repo_path:$repository")
                    .remove("local_repo_files:$repository")
                    .remove("local_repo_branch:$repository")
                    .remove("local_repo_zip_uri:$repository")
                    .remove("local_repo_zip_loc:$repository")
                    .remove("local_edited_paths:$repository")
                    .remove("local_repo_sha:$repository")
                    .apply()
                localRepoCopy = null
                localRepoVersion++
                Toast.makeText(context, "Deleted local copy", Toast.LENGTH_SHORT).show()
            },
            onPushedToBranch = { targetBranch ->
                if (branches.none { it.name == targetBranch }) {
                    branches = listOf(BranchInfo(targetBranch, BranchCommit(null))) + branches
                }
                if (targetBranch != branch) {
                    branch = targetBranch
                    prefs.edit().putString("branch:$repository", branch).apply()
                } else {
                    scope.launch { load() }
                }
            },
            onOpenPullMerge = {
                localRepoCopy = null
                pullMergeSourceHint = null
                pullMergeTargetHint = branch
                pullMergeDialogTab = 0
            },
            onNeedToken = {
                localRepoCopy = null
                inlineAuthOpen = true
            }
        )
    }

    pullMergeDialogTab?.let { initialTab ->
        if (parts.size == 2) {
            PullAndMergeDialog(
                context = context,
                owner = parts[0],
                repo = parts[1],
                currentBranch = branch,
                defaultBranch = defaultBranch,
                branches = branches,
                pullRequests = pullRequests,
                isAndroidProject = androidProject,
                initialTab = initialTab,
                initialSourceBranch = pullMergeSourceHint,
                initialTargetBranch = pullMergeTargetHint,
                onDismiss = {
                    pullMergeDialogTab = null
                    pullMergeSourceHint = null
                    pullMergeTargetHint = null
                },
                onPulledLocalCopy = { pulledBranch, _, _ ->
                    localRepoVersion++
                    if (pulledBranch != branch) {
                        branch = pulledBranch
                        prefs.edit().putString("branch:$repository", branch).apply()
                    } else {
                        scope.launch { load() }
                    }
                },
                onMerged = { nextBranch, deletedSourceBranch ->
                    if (deletedSourceBranch != null) {
                        branches = branches.filterNot { it.name == deletedSourceBranch }
                    }
                    if (nextBranch != branch && nextBranch.isNotBlank()) {
                        branch = nextBranch
                        prefs.edit().putString("branch:$repository", branch).apply()
                    } else {
                        scope.launch { load() }
                    }
                },
                onOpenLocalCopy = { _, copy ->
                    pullMergeDialogTab = null
                    localRepoCopy = copy
                },
                onTriggerBuildApk = { targetBranch ->
                    pullMergeDialogTab = null
                    if (targetBranch != branch && targetBranch.isNotBlank()) {
                        branch = targetBranch
                        prefs.edit().putString("branch:$repository", branch).apply()
                    }
                    startBuildWorkflowScan()
                },
                onOpenUrl = { url -> openUrl(url) },
                onNeedToken = {
                    pullMergeDialogTab = null
                    inlineAuthOpen = true
                }
            )
        }
    }

    if (visibilityConfirmDialog && parts.size == 2) {
        val nextPrivate = !repoIsPrivate
        AlertDialog(
            onDismissRequest = { if (!visibilityUpdating) visibilityConfirmDialog = false },
            title = { Text(if (nextPrivate) "Make repository private?" else "Make repository public?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (nextPrivate) {
                            "Only you and invited collaborators will be able to access $repository. Public stars/forks on GitHub may also be affected."
                        } else {
                            "Anyone on the internet will be able to see all code and commits in $repository."
                        }
                    )
                    if (visibilityUpdating) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(
                    enabled = !visibilityUpdating,
                    onClick = {
                        visibilityUpdating = true
                        scope.launch {
                            try {
                                val token = TokenStore(context).getToken()
                                    ?: throw IllegalStateException("Please sign in to GitHub first.")
                                val response = GitHubApiFactory.create(token)
                                    .updateRepository(parts[0], parts[1], UpdateRepositoryRequest(`private` = nextPrivate))
                                val errBody = withContext(Dispatchers.IO) {
                                    if (!response.isSuccessful) response.errorBody()?.string() else null
                                }
                                if (!response.isSuccessful) {
                                    val code = response.code()
                                    if (code == 401 || code == 403) dispatchNeedsTokenFix = true
                                    dispatchMessage = githubWorkflowHttpError("changing repository visibility", code, errBody)
                                    visibilityConfirmDialog = false
                                    return@launch
                                }
                                val updated = response.body()
                                repoIsPrivate = updated?.`private` ?: nextPrivate
                                prefs.edit()
                                    .putString("repo_visibility:$repository", if (repoIsPrivate) "Private" else "Public")
                                    .apply()
                                visibilityConfirmDialog = false
                                Toast.makeText(
                                    context,
                                    if (repoIsPrivate) "Repository is now Private" else "Repository is now Public",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Throwable) {
                                visibilityConfirmDialog = false
                                dispatchMessage = failure.message ?: "Unable to update repository visibility"
                            } finally {
                                visibilityUpdating = false
                            }
                        }
                    }
                ) { Text(if (nextPrivate) "Make Private" else "Make Public") }
            },
            dismissButton = {
                TextButton(enabled = !visibilityUpdating, onClick = { visibilityConfirmDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (androidBuildPicker) AlertDialog(
        onDismissRequest = { androidBuildPicker = false },
        title = { Text("Build an Android APK") },
        text = {
            Column(
                Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Pick a build workflow below, or let GitMon add an Android build workflow to this repository.",
                    style = MaterialTheme.typography.bodySmall
                )
                if (apkWorkflowScanLoading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Checking workflows…", style = MaterialTheme.typography.labelSmall)
                }
                apkWorkflowScanError?.let { scanError ->
                    Text(scanError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(
                        onClick = { androidBuildPicker = false; inlineAuthOpen = true },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Update GitHub Token") }
                }
                if (!apkWorkflowScanLoading && apkWorkflows.isEmpty() && androidProject) {
                    Button(
                        onClick = { generateBuildWorkflowConfirm = true },
                        enabled = !generatingBuildWorkflow,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Create Build Workflow") }
                }
                apkWorkflows.forEach { workflow ->
                    OutlinedButton(
                        onClick = {
                            androidBuildPicker = false
                            pendingDispatchIsApk = true
                            autoIncrementVersionOnBuild = true
                            pendingDispatch = workflow
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(workflow.name)
                            Text(workflow.path, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                if (otherDispatchableWorkflows.isNotEmpty()) {
                    Text(
                        "Other manual workflows",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    otherDispatchableWorkflows.forEach { workflow ->
                        TextButton(
                            onClick = {
                                androidBuildPicker = false
                                pendingDispatchIsApk = false
                                autoIncrementVersionOnBuild = false
                                pendingDispatch = workflow
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(workflow.name)
                                Text(workflow.path, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { androidBuildPicker = false }) { Text("Close") } }
    )

    if (generateBuildWorkflowConfirm) AlertDialog(
        onDismissRequest = { if (!generatingBuildWorkflow) generateBuildWorkflowConfirm = false },
        title = { Text("Create Build Workflow?") },
        text = {
            Text(
                "GitMon will add ${AndroidBuildWorkflowGenerator.PATH} to branch '$branch' so GitHub can compile debug APKs for you."
            )
        },
        confirmButton = {
            TextButton(enabled = !generatingBuildWorkflow, onClick = {
                generatingBuildWorkflow = true
                scope.launch {
                    try {
                        val token = TokenStore(context).getToken()
                        if (token.isNullOrBlank()) throw IllegalStateException("Please sign in to GitHub first before creating a workflow.")
                        val api = GitHubApiFactory.create(token)
                        val targetBranch = branch.ifBlank { defaultBranch.ifBlank { "main" } }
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
                        response.body()?.close()
                        generateBuildWorkflowConfirm = false
                        if (!response.isSuccessful) {
                            if (response.code() == 401 || response.code() == 403) dispatchNeedsTokenFix = true
                            dispatchMessage = githubWorkflowHttpError("writing the workflow file", response.code(), response.errorBody()?.string())
                            return@launch
                        }
                        androidBuildPicker = false
                        apkWorkflowScanError = null
                        dispatchNeedsTokenFix = false
                        dispatchMessage = "Added $workflowPath on '$targetBranch'. Tap 'Build New APK' again and select 'GitMon Android APK'."
                    } catch (failure: Throwable) {
                        generateBuildWorkflowConfirm = false
                        dispatchMessage = when {
                            failure is retrofit2.HttpException -> {
                                if (failure.code() == 401 || failure.code() == 403) dispatchNeedsTokenFix = true
                                githubWorkflowHttpError("writing the workflow file", failure.code(), failure.response()?.errorBody()?.string())
                            }
                            else -> {
                                dispatchNeedsTokenFix = failure.message?.contains("token", ignoreCase = true) == true
                                failure.message ?: "Unable to create the build workflow."
                            }
                        }
                    } finally {
                        generatingBuildWorkflow = false
                    }
                }
            }) { Text(if (generatingBuildWorkflow) "Creating…" else "Create") }
        },
        dismissButton = {
            TextButton(enabled = !generatingBuildWorkflow, onClick = { generateBuildWorkflowConfirm = false }) { Text("Cancel") }
        }
    )

    pendingDispatch?.let { workflow ->
        AlertDialog(
            onDismissRequest = { pendingDispatch = null },
            title = { Text("Start '${workflow.name}'?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("GitHub will build branch '$branch'.")
                    if (androidProject) {
                        Row(
                            Modifier.fillMaxWidth().clickable { autoIncrementVersionOnBuild = !autoIncrementVersionOnBuild },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = autoIncrementVersionOnBuild,
                                onCheckedChange = { autoIncrementVersionOnBuild = it }
                            )
                            Text(
                                "Increment app version before building",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDispatch = null
                    browserFallbackUrl = null
                    scope.launch {
                        var dispatchStage = "reading the workflow definition"
                        try {
                            val api = GitHubApiFactory.create(TokenStore(context).getToken())
                            val validationRef = defaultBranch.ifBlank { "main" }
                            val definition = try {
                                api.workflowFile(parts[0], parts[1], Uri.encode(workflow.path, "/"), branch)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Throwable) {
                                api.workflowFile(parts[0], parts[1], Uri.encode(workflow.path, "/"), validationRef)
                            }
                            val yaml = if (definition.encoding.equals("base64", true)) {
                                Base64.decode(definition.content.replace("\n", ""), Base64.DEFAULT).toString(Charsets.UTF_8)
                            } else definition.content
                            if (!WorkflowValidation.supportsManualDispatch(yaml)) {
                                dispatchMessage = "This workflow cannot be started manually (it has no workflow_dispatch trigger)."
                                return@launch
                            }
                            val inputs = WorkflowValidation.dispatchInputs(yaml)
                            dispatchWorkflow = workflow
                            dispatchInputs = inputs
                            dispatchInputValues = inputs.associate { it.name to it.defaultValue }
                            if (inputs.isNotEmpty()) {
                                dispatchInputDialog = true
                            } else {
                                trackingJob = scope.launch { dispatchAndTrackWorkflow(workflow) }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (t: Throwable) {
                            if (t is retrofit2.HttpException) {
                                if (t.code() == 401 || t.code() == 403) dispatchNeedsTokenFix = true
                                if (t.code() == 403) browserFallbackUrl = workflowBrowserUrl(repository, workflow.path)
                            }
                            dispatchMessage = if (t is retrofit2.HttpException) {
                                githubWorkflowHttpError(dispatchStage, t.code(), t.response()?.errorBody()?.string())
                            } else t.message ?: "Unable to prepare build"
                        }
                    }
                }) { Text("Start Build") }
            },
            dismissButton = { TextButton(onClick = { pendingDispatch = null }) { Text("Cancel") } }
        )
    }

    if (dispatchInputDialog) {
        AlertDialog(
            onDismissRequest = { dispatchInputDialog = false; dispatchWorkflow = null },
            title = { Text("Build Options") },
            text = {
                Column(
                    Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Fill in any options required by this workflow.", style = MaterialTheme.typography.bodySmall)
                    dispatchInputs.forEach { input ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(input.name + if (input.required) " *" else "", style = MaterialTheme.typography.labelLarge)
                            input.description.takeIf { it.isNotBlank() }?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            OutlinedTextField(
                                value = dispatchInputValues[input.name].orEmpty(),
                                onValueChange = { value -> dispatchInputValues = dispatchInputValues + (input.name to value) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = input.type != "string" || input.options.isNotEmpty(),
                                label = { Text(input.type) },
                                supportingText = {
                                    if (input.options.isNotEmpty()) Text("Choices: " + input.options.joinToString(", "))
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
                        dispatchMessage = "Please fill in required option: ${missing.name}"
                    } else if (invalid != null) {
                        dispatchMessage = when (invalid.type.lowercase()) {
                            "choice" -> "Choose one of: " + invalid.options.joinToString(", ")
                            "boolean" -> "${invalid.name} must be true or false."
                            else -> "Invalid value for ${invalid.name}"
                        }
                    } else {
                        val workflow = dispatchWorkflow
                        if (workflow == null) {
                            dispatchMessage = "Please select the workflow again."
                            dispatchInputDialog = false
                        } else {
                            dispatchInputDialog = false
                            trackingJob = scope.launch {
                                try {
                                    dispatchAndTrackWorkflow(
                                        workflow,
                                        dispatchInputValues.filterValues { it.isNotBlank() }
                                    )
                                } finally {
                                    dispatchWorkflow = null
                                }
                            }
                        }
                    }
                }) { Text("Start Build") }
            },
            dismissButton = {
                TextButton(onClick = { dispatchInputDialog = false; dispatchWorkflow = null }) { Text("Cancel") }
            }
        )
    }

    dispatchMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { dispatchMessage = null; browserFallbackUrl = null; dispatchNeedsTokenFix = false },
            title = { Text("Build Status") },
            text = { Text(message) },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (dispatchNeedsTokenFix) {
                        TextButton(onClick = {
                            dispatchMessage = null
                            browserFallbackUrl = null
                            dispatchNeedsTokenFix = false
                            inlineAuthOpen = true
                        }) { Text("Update Token") }
                    }
                    browserFallbackUrl?.let { url ->
                        TextButton(onClick = {
                            openUrl(url)
                            dispatchMessage = null
                            browserFallbackUrl = null
                            dispatchNeedsTokenFix = false
                        }) { Text("Open GitHub") }
                    }
                    TextButton(onClick = {
                        dispatchMessage = null
                        browserFallbackUrl = null
                        dispatchNeedsTokenFix = false
                    }) { Text("OK") }
                }
            }
        )
    }

    if (inlineAuthOpen) {
        ConnectGitHubDialog(
            context = context,
            currentlyConnected = runCatching { TokenStore(context).isConnected() }.getOrDefault(false),
            onDismiss = { inlineAuthOpen = false },
            onConnected = { warning ->
                inlineAuthOpen = false
                Toast.makeText(
                    context,
                    warning ?: "Token saved! Tap 'Build New APK' to try again.",
                    Toast.LENGTH_LONG
                ).show()
                scope.launch { load() }
            },
            onDisconnected = {
                inlineAuthOpen = false
                Toast.makeText(context, "Signed out of GitHub", Toast.LENGTH_SHORT).show()
            }
        )
    }

    pendingAction?.let { action ->
        val actionLabel = when (action.second) {
            "cancel" -> "stop"
            "rerun_failed" -> "retry failed steps for"
            else -> "rebuild"
        }
        AlertDialog(
            onDismissRequest = { pendingAction = null },
            title = { Text("Confirm") },
            text = { Text("Do you want to $actionLabel build #${action.first}?") },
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
                            Toast.makeText(
                                context,
                                if (response.isSuccessful) "Request sent to GitHub." else "GitHub rejected action (HTTP ${response.code()}).",
                                Toast.LENGTH_SHORT
                            ).show()
                            if (response.isSuccessful) load()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (t: Throwable) {
                            error = t.message ?: "Action failed"
                        }
                    }
                }) { Text("Yes") }
            },
            dismissButton = { TextButton(onClick = { pendingAction = null }) { Text("Cancel") } }
        )
    }

    selectedPr?.let { pr ->
        AlertDialog(
            onDismissRequest = { if (!prActionLoading) selectedPr = null },
            title = { Text("Pull Request #${pr.number}") },
            text = {
                Column(
                    Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(pr.title, style = MaterialTheme.typography.titleMedium)
                    Text("State: ${pr.state} · ${if (pr.draft) "Draft" else "Ready"}")
                    Text("${pr.commits} commits · ${pr.changed_files} files · +${pr.additions} / -${pr.deletions}")
                    if (prActionLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    prActionError?.let { msg ->
                        Text(msg, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        if (msg.contains("401") || msg.contains("403") || msg.contains("token", ignoreCase = true)) {
                            OutlinedButton(onClick = { selectedPr = null; inlineAuthOpen = true }, modifier = Modifier.fillMaxWidth()) {
                                Text("Update GitHub Token")
                            }
                        }
                    }
                    if (pr.state == "open" && !pr.draft) {
                        val prSummary = pullRequests.firstOrNull { it.number == pr.number }
                        val prHeadRef = prSummary?.head?.ref
                        val mergeableLabel = when (pr.mergeable) {
                            true -> "Clean — no merge conflicts"
                            false -> "Merge conflicts detected!"
                            null -> "Checking merge status (${pr.mergeable_state ?: "pending"})"
                        }
                        var deletePrBranchAfterMerge by remember(pr.number) {
                            mutableStateOf(prHeadRef != null && prHeadRef != defaultBranch)
                        }
                        HorizontalDivider()
                        Text("Merge Pull Request", style = MaterialTheme.typography.titleSmall)
                        Text(
                            mergeableLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (pr.mergeable == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("merge" to "Merge", "squash" to "Squash", "rebase" to "Rebase").forEach { (method, label) ->
                                FilterChip(
                                    selected = prMergeMethod == method,
                                    onClick = { if (!prActionLoading) prMergeMethod = method },
                                    label = { Text(label) }
                                )
                            }
                        }
                        if (prHeadRef != null && prHeadRef != defaultBranch) {
                            Row(
                                Modifier.fillMaxWidth().clickable { if (!prActionLoading) deletePrBranchAfterMerge = !deletePrBranchAfterMerge },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = deletePrBranchAfterMerge,
                                    onCheckedChange = { if (!prActionLoading) deletePrBranchAfterMerge = it }
                                )
                                Text("Delete branch '$prHeadRef' after merge", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        OutlinedButton(
                            enabled = !prActionLoading,
                            onClick = {
                                scope.launch {
                                    prActionLoading = true
                                    prActionError = null
                                    try {
                                        val api = GitHubApiFactory.create(TokenStore(context).getToken())
                                        val resp = api.updatePullRequestBranch(parts[0], parts[1], pr.number)
                                        if (resp.isSuccessful) {
                                            Toast.makeText(context, "Pull request branch updated from base!", Toast.LENGTH_SHORT).show()
                                            selectedPr = api.pullRequestDetail(parts[0], parts[1], pr.number)
                                        } else {
                                            val err = withContext(Dispatchers.IO) { resp.errorBody()?.string() }
                                            prActionError = githubWorkflowHttpError("updating pull request branch", resp.code(), err)
                                        }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (t: Throwable) {
                                        prActionError = t.message ?: "Unable to update branch"
                                    } finally {
                                        prActionLoading = false
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Update PR Branch with Latest Base") }
                        Button(
                            enabled = !prActionLoading,
                            onClick = {
                                scope.launch {
                                    prActionLoading = true
                                    try {
                                        prActionError = null
                                        val api = GitHubApiFactory.create(TokenStore(context).getToken())
                                        val resp = api.mergePullRequest(
                                            parts[0], parts[1], pr.number,
                                            MergePullRequestRequest(merge_method = prMergeMethod)
                                        )
                                        if (resp.isSuccessful && resp.body()?.merged == true) {
                                            if (deletePrBranchAfterMerge && prHeadRef != null && prHeadRef != defaultBranch) {
                                                val del = runCatching {
                                                    api.deleteBranch(parts[0], parts[1], Uri.encode(prHeadRef, "/"))
                                                }.getOrNull()
                                                if (del?.isSuccessful == true) {
                                                    branches = branches.filterNot { it.name == prHeadRef }
                                                }
                                            }
                                            Toast.makeText(context, "Pull request #${pr.number} merged!", Toast.LENGTH_LONG).show()
                                            selectedPr = pr.copy(state = "closed")
                                            pullRequests = pullRequests.map {
                                                if (it.number == pr.number) it.copy(state = "closed") else it
                                            }
                                            scope.launch { load() }
                                        } else {
                                            val err = withContext(Dispatchers.IO) { resp.errorBody()?.string() }
                                            prActionError = githubWorkflowHttpError("merging pull request", resp.code(), err)
                                        }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (t: Throwable) {
                                        prActionError = t.message ?: "Unable to merge pull request"
                                    } finally {
                                        prActionLoading = false
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Merge (${prMergeMethod.replaceFirstChar { it.uppercase() }})") }
                    }
                    HorizontalDivider()
                    Text(pr.body?.takeIf { it.isNotBlank() } ?: "No description provided.", style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider()
                    Text("Reviews (${prReviews.size})", style = MaterialTheme.typography.titleSmall)
                    if (prReviews.isEmpty()) Text("No reviews yet.", style = MaterialTheme.typography.bodySmall)
                    prReviews.take(10).forEach { review ->
                        Text("${review.user?.login ?: "Reviewer"} · ${review.state ?: "COMMENTED"}", style = MaterialTheme.typography.labelMedium)
                        review.body?.takeIf { it.isNotBlank() }?.let { Text(it.take(500), style = MaterialTheme.typography.bodySmall) }
                    }
                    HorizontalDivider()
                    Text("Comments (${prComments.size})", style = MaterialTheme.typography.titleSmall)
                    if (prComments.isEmpty()) Text("No comments yet.", style = MaterialTheme.typography.bodySmall)
                    prComments.take(15).forEach { comment ->
                        Text(comment.user?.login ?: "Comment", style = MaterialTheme.typography.labelMedium)
                        Text(comment.body.orEmpty().take(1000), style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedTextField(
                        value = prCommentText,
                        onValueChange = { prCommentText = it },
                        label = { Text("Add a comment") },
                        minLines = 2,
                        enabled = !prActionLoading,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        enabled = !prActionLoading && prCommentText.isNotBlank(),
                        onClick = {
                            scope.launch {
                                prActionLoading = true
                                prActionError = null
                                try {
                                    val comment = GitHubApiFactory.create(TokenStore(context).getToken())
                                        .createIssueComment(parts[0], parts[1], pr.number, mapOf("body" to prCommentText.trim()))
                                    prComments = prComments + comment
                                    prCommentText = ""
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (t: Throwable) {
                                    prActionError = t.message ?: "Unable to post PR comment"
                                } finally {
                                    prActionLoading = false
                                }
                            }
                        }
                    ) { Text("Post Comment") }
                    HorizontalDivider()
                    Text("Changed Files (${prFiles.size})", style = MaterialTheme.typography.titleSmall)
                    prFiles.take(20).forEach { file ->
                        Text(file.filename, style = MaterialTheme.typography.bodySmall)
                        Text("${file.status ?: "changed"} · +${file.additions} / -${file.deletions}", style = MaterialTheme.typography.labelSmall)
                        file.patch?.let { Text(it.take(700), style = MaterialTheme.typography.bodySmall) }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(enabled = !prActionLoading, onClick = {
                        scope.launch {
                            prActionLoading = true
                            prActionError = null
                            try {
                                val nextState = if (pr.state == "open") "closed" else "open"
                                val updated = GitHubApiFactory.create(TokenStore(context).getToken())
                                    .updatePullRequest(parts[0], parts[1], pr.number, mapOf("state" to nextState))
                                selectedPr = updated
                                pullRequests = pullRequests.map {
                                    if (it.number == pr.number) it.copy(state = updated.state) else it
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (t: Throwable) {
                                prActionError = t.message ?: "Unable to update pull request"
                            } finally {
                                prActionLoading = false
                            }
                        }
                    }) { Text(if (pr.state == "open") "Close PR" else "Reopen PR") }
                    TextButton(onClick = { pr.html_url?.let { openUrl(it) } }) { Text("GitHub") }
                }
            },
            dismissButton = { TextButton(enabled = !prActionLoading, onClick = { selectedPr = null }) { Text("Done") } }
        )
    }

    selectedIssue?.let { issue ->
        AlertDialog(
            onDismissRequest = { if (!issueManageLoading) selectedIssue = null },
            title = { Text("Issue #${issue.number}") },
            text = {
                Column(
                    Modifier.heightIn(max = 540.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(issueEditTitle, { issueEditTitle = it }, label = { Text("Title") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(issueEditBody, { issueEditBody = it }, label = { Text("Description") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                    issueActionError?.let { msg ->
                        Text(msg, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        if (msg.contains("401") || msg.contains("403") || msg.contains("token", ignoreCase = true)) {
                            OutlinedButton(onClick = { selectedIssue = null; inlineAuthOpen = true }, modifier = Modifier.fillMaxWidth()) {
                                Text("Update GitHub Token")
                            }
                        }
                    }
                    Button(enabled = !issueManageLoading && issueEditTitle.isNotBlank(), onClick = {
                        scope.launch {
                            issueManageLoading = true
                            issueActionError = null
                            try {
                                val updated = GitHubApiFactory.create(TokenStore(context).getToken())
                                    .updateIssue(
                                        parts[0], parts[1], issue.number,
                                        mapOf("title" to issueEditTitle.trim(), "body" to issueEditBody)
                                    )
                                issues = issues.map { if (it.number == issue.number) updated else it }
                                selectedIssue = updated
                                Toast.makeText(context, "Issue updated", Toast.LENGTH_SHORT).show()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Throwable) {
                                issueActionError = failure.message ?: "Unable to update issue"
                            } finally {
                                issueManageLoading = false
                            }
                        }
                    }) { Text("Save Changes") }
                    HorizontalDivider()
                    Text("Comments (${issueComments.size})", style = MaterialTheme.typography.titleSmall)
                    if (issueManageLoading && issueComments.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                    issueComments.take(15).forEach { comment ->
                        Text(comment.user?.login ?: "Comment", style = MaterialTheme.typography.labelMedium)
                        Text(comment.body.orEmpty().take(1200), style = MaterialTheme.typography.bodySmall)
                        HorizontalDivider()
                    }
                    OutlinedTextField(issueCommentText, { issueCommentText = it }, label = { Text("Write a comment") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(enabled = !issueManageLoading && issueCommentText.isNotBlank(), onClick = {
                        scope.launch {
                            issueManageLoading = true
                            issueActionError = null
                            try {
                                val comment = GitHubApiFactory.create(TokenStore(context).getToken())
                                    .createIssueComment(parts[0], parts[1], issue.number, mapOf("body" to issueCommentText.trim()))
                                issueComments = issueComments + comment
                                issueCommentText = ""
                                issues = issues.map { if (it.number == issue.number) it.copy(comments = it.comments + 1) else it }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Throwable) {
                                issueActionError = failure.message ?: "Unable to post comment"
                            } finally {
                                issueManageLoading = false
                            }
                        }
                    }) { Text("Post Comment") }
                    if (issueManageLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(enabled = !issueManageLoading, onClick = {
                    scope.launch {
                        issueManageLoading = true
                        issueActionError = null
                        try {
                            val nextState = if (issue.state == "open") "closed" else "open"
                            val updated = GitHubApiFactory.create(TokenStore(context).getToken())
                                .updateIssue(parts[0], parts[1], issue.number, mapOf("state" to nextState))
                            issues = issues.map { if (it.number == issue.number) updated else it }
                            selectedIssue = updated
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            issueActionError = failure.message ?: "Unable to update issue"
                        } finally {
                            issueManageLoading = false
                        }
                    }
                }) { Text(if (issue.state == "open") "Close Issue" else "Reopen Issue") }
            },
            dismissButton = { TextButton(enabled = !issueManageLoading, onClick = { selectedIssue = null }) { Text("Done") } }
        )
    }

    if (createIssueDialog) AlertDialog(
        onDismissRequest = { if (!issueSubmitting) createIssueDialog = false },
        title = { Text("New Issue") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = newIssueTitle, onValueChange = { newIssueTitle = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = newIssueBody, onValueChange = { newIssueBody = it }, label = { Text("Details") }, minLines = 3, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = newIssueTitle.isNotBlank() && !issueSubmitting, onClick = {
                scope.launch {
                    issueSubmitting = true
                    try {
                        val api = GitHubApiFactory.create(runCatching { TokenStore(context).getToken() }.getOrNull())
                        val created = api.createIssue(parts[0], parts[1], CreateIssueRequest(newIssueTitle.trim(), newIssueBody.trim()))
                        issues = listOf(IssueInfo(created.number, created.title, "open", created.html_url, null, 0, null, null)) + issues
                        newIssueTitle = ""; newIssueBody = ""; createIssueDialog = false
                        Toast.makeText(context, "Issue #${created.number} created", Toast.LENGTH_LONG).show()
                        created.html_url?.let { openUrl(it) }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (t: Throwable) {
                        error = when (t) {
                            is retrofit2.HttpException -> "Could not create issue (HTTP ${t.code()})."
                            else -> t.message ?: "Unable to create issue"
                        }
                    } finally {
                        issueSubmitting = false
                    }
                }
            }) { Text(if (issueSubmitting) "Creating…" else "Create") }
        },
        dismissButton = { TextButton(enabled = !issueSubmitting, onClick = { createIssueDialog = false }) { Text("Cancel") } }
    )

    if (logContent != null) AlertDialog(
        onDismissRequest = { logContent = null; logTitle = null },
        title = { Text(logTitle ?: "Build Log") },
        text = {
            Text(
                logContent.orEmpty(),
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodySmall
            )
        },
        confirmButton = { TextButton(onClick = { logContent = null; logTitle = null }) { Text("Close") } }
    )

    if (comparePicker) AlertDialog(
        onDismissRequest = { comparePicker = false },
        title = { Text("Compare with Branch") },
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
                                compareResult = api.compareBranches(
                                    parts[0], parts[1],
                                    Uri.encode(branch, "/"),
                                    Uri.encode(candidate.name, "/")
                                )
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (t: Throwable) {
                                error = t.message ?: "Unable to compare branches"
                            } finally {
                                loading = false
                            }
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(candidate.name) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { comparePicker = false }) { Text("Close") } }
    )

    if (branchPicker) AlertDialog(
        onDismissRequest = { branchPicker = false },
        title = { Text("Switch Branch") },
        text = {
            LazyColumn {
                items(branches, key = { it.name }) { item ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = {
                                branch = item.name
                                prefs.edit().putString("branch:$repository", branch).apply()
                                compareBranch = null; compareResult = null
                                expandedRun = null; jobs = emptyList(); artifacts = emptyList()
                                branchPicker = false
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                if (item.name == branch) "✓  ${item.name}" else item.name,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (item.name != defaultBranch) {
                            IconButton(
                                onClick = { branchToDelete = item.name },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = "Delete ${item.name}",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
                if (hasMoreBranches) item {
                    TextButton(
                        enabled = loadingMore == null,
                        onClick = { scope.launch { loadNextPage("branches") } },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (loadingMore == "branches") "Loading…" else "Load more branches")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { branchPicker = false }) { Text("Close") } }
    )

    branchToDelete?.let { targetBranch ->
        AlertDialog(
            onDismissRequest = { if (!branchDeleteLoading) branchToDelete = null },
            title = { Text("Delete branch '$targetBranch'?") },
            text = { Text("This permanently deletes '$targetBranch' from $repository on GitHub.") },
            confirmButton = {
                TextButton(enabled = !branchDeleteLoading, onClick = {
                    branchDeleteLoading = true
                    scope.launch {
                        try {
                            val response = GitHubApiFactory.create(TokenStore(context).getToken())
                                .deleteBranch(parts[0], parts[1], Uri.encode(targetBranch, "/"))
                            if (response.isSuccessful) {
                                branches = branches.filterNot { it.name == targetBranch }
                                if (branch == targetBranch) {
                                    branch = defaultBranch.ifBlank { "main" }
                                    prefs.edit().putString("branch:$repository", branch).apply()
                                }
                                Toast.makeText(context, "Deleted branch '$targetBranch'", Toast.LENGTH_SHORT).show()
                                branchToDelete = null
                            } else {
                                error = githubWorkflowHttpError("deleting branch", response.code(), response.errorBody()?.string())
                                branchToDelete = null
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (t: Throwable) {
                            error = t.message ?: "Unable to delete branch"
                            branchToDelete = null
                        } finally {
                            branchDeleteLoading = false
                        }
                    }
                }) { Text(if (branchDeleteLoading) "Deleting…" else "Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(enabled = !branchDeleteLoading, onClick = { branchToDelete = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun WorkspaceMetric(label: String, value: Int, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(
            Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(value.toString(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

private fun workflowBrowserUrl(repository: String, workflowPath: String): String {
    val fileName = workflowPath.substringAfterLast('/').ifBlank { workflowPath }
    return "https://github.com/${repository.trim('/')}/actions/workflows/${Uri.encode(fileName)}"
}
package com.fritz.gilomonitor

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CallMerge
import androidx.compose.material.icons.automirrored.filled.CallSplit
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.fritz.gilomonitor.github.AndroidBuildWorkflowGenerator
import com.fritz.gilomonitor.github.AndroidProjectDetection
import com.fritz.gilomonitor.github.AndroidVersionBumper
import com.fritz.gilomonitor.github.ArtifactDownloader
import com.fritz.gilomonitor.github.BranchCommit
import com.fritz.gilomonitor.github.BranchInfo
import com.fritz.gilomonitor.github.CheckRunInfo
import com.fritz.gilomonitor.github.CommitInfo
import com.fritz.gilomonitor.github.CompareResponse
import com.fritz.gilomonitor.github.ContributorInfo
import com.fritz.gilomonitor.github.CreateIssueRequest
import com.fritz.gilomonitor.github.DownloadedRepoFile
import com.fritz.gilomonitor.github.GitHubApi
import com.fritz.gilomonitor.github.GitHubApiFactory
import com.fritz.gilomonitor.github.GitHubContent
import com.fritz.gilomonitor.github.IssueCommentInfo
import com.fritz.gilomonitor.github.IssueInfo
import com.fritz.gilomonitor.github.LocalRepoCopy
import com.fritz.gilomonitor.github.MergePullRequestRequest
import com.fritz.gilomonitor.github.PullRequestDetail
import com.fritz.gilomonitor.github.PullRequestFileInfo
import com.fritz.gilomonitor.github.PullRequestInfo
import com.fritz.gilomonitor.github.PullRequestReviewInfo
import com.fritz.gilomonitor.github.ReleaseInfo
import com.fritz.gilomonitor.github.RepoAppIconFetcher
import com.fritz.gilomonitor.github.RepoVersionBumpOutcome
import com.fritz.gilomonitor.github.RepositoryFileWriteRequest
import com.fritz.gilomonitor.github.UpdateRepositoryRequest
import com.fritz.gilomonitor.github.WorkflowArtifact
import com.fritz.gilomonitor.github.WorkflowDispatchInput
import com.fritz.gilomonitor.github.WorkflowDispatchRequest
import com.fritz.gilomonitor.github.WorkflowInfo
import com.fritz.gilomonitor.github.WorkflowJob
import com.fritz.gilomonitor.github.WorkflowRun
import com.fritz.gilomonitor.github.WorkflowValidation
import com.fritz.gilomonitor.github.githubWorkflowHttpError
import com.fritz.gilomonitor.github.normalizeState
import com.fritz.gilomonitor.security.TokenStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipInputStream

private suspend fun awaitDispatchedWorkflowRun(
    api: GitHubApi,
    owner: String,
    repo: String,
    workflowId: Long,
    branch: String,
    baselineRunIds: Set<Long>,
    onRunUpdate: suspend (WorkflowRun) -> Unit = {}
): WorkflowRun? {
    var latest: WorkflowRun? = null
    // Wait up to 3 minutes for GitHub to register the queued run.
    for (attempt in 0 until 90) {
        val matchingRun = api.runs(owner, repo, perPage = 100, page = 1, branch = branch)
            .workflow_runs.firstOrNull { run ->
                run.id !in baselineRunIds &&
                    run.workflow_id == workflowId &&
                    run.event == "workflow_dispatch" &&
                    run.head_branch == branch
            }
        if (matchingRun != null) {
            latest = matchingRun
            onRunUpdate(matchingRun)
            if (matchingRun.status == "completed") return matchingRun
            break
        }
        delay(2_000)
    }
    val matchedId = latest?.id ?: return null
    // Once matched, poll up to 20 minutes for Android/emulator builds to complete.
    for (attempt in 0 until 240) {
        delay(5_000)
        val current = api.runs(owner, repo, perPage = 50, page = 1, branch = branch)
            .workflow_runs.firstOrNull { it.id == matchedId }
        if (current != null) {
            latest = current
            onRunUpdate(current)
            if (current.status == "completed") return current
        }
    }
    return latest
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepositoryDetailScreen(
    repository: String,
    onBack: () -> Unit,
    onSettings: () -> Unit = {},
    onOpenRepository: (String) -> Unit = {},
    initialPullMergeTab: Int? = null
) {
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val compactLayout = LocalGitMonCompact.current
    val prefs = remember { context.getSharedPreferences("gitmon_repositories", Context.MODE_PRIVATE) }
    val parts = remember(repository) { repository.split("/") }
    val ownerName = parts.firstOrNull().orEmpty()
    val repoShortName = parts.getOrNull(1) ?: repository
    val repositoryUrl = "https://github.com/$repository"

    fun openUrl(link: String) {
        runCatching { uri.openUri(link) }
            .onFailure { Toast.makeText(context, "Unable to open link in browser", Toast.LENGTH_SHORT).show() }
    }

    fun copyValue(label: String, value: String) {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
    }

    var branch by remember { mutableStateOf(prefs.getString("branch:$repository", null) ?: "main") }
    var defaultBranch by remember { mutableStateOf("main") }
    var branches by remember { mutableStateOf<List<BranchInfo>>(emptyList()) }
    var runs by remember { mutableStateOf<List<WorkflowRun>>(emptyList()) }
    var latestArtifacts by remember { mutableStateOf<List<WorkflowArtifact>>(emptyList()) }
    var commits by remember { mutableStateOf<List<CommitInfo>>(emptyList()) }
    var issues by remember { mutableStateOf<List<IssueInfo>>(emptyList()) }
    var pullRequests by remember { mutableStateOf<List<PullRequestInfo>>(emptyList()) }
    var releases by remember { mutableStateOf<List<ReleaseInfo>>(emptyList()) }
    var checks by remember { mutableStateOf<List<CheckRunInfo>>(emptyList()) }
    var languages by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var contributors by remember { mutableStateOf<List<ContributorInfo>>(emptyList()) }
    var rootFiles by remember { mutableStateOf<List<GitHubContent>>(emptyList()) }
    var androidProject by remember { mutableStateOf(prefs.getBoolean("is_android:$repository", false)) }
    var repoIsPrivate by remember { mutableStateOf(prefs.getString("repo_visibility:$repository", null) == "Private") }
    var repoIconPath by remember(repository) { mutableStateOf(prefs.getString("repo_icon_path:$repository", null)) }
    var visibilityConfirmDialog by remember { mutableStateOf(false) }
    var visibilityUpdating by remember { mutableStateOf(false) }

    var explorerFiles by remember { mutableStateOf<List<GitHubContent>>(emptyList()) }
    var explorerPath by remember { mutableStateOf("") }
    var explorerLoading by remember { mutableStateOf(false) }
    var explorerError by remember { mutableStateOf<String?>(null) }
    var explorerQuery by remember { mutableStateOf("") }
    var explorerKindFilter by remember { mutableStateOf("All") }

    var workflows by remember { mutableStateOf<List<WorkflowInfo>>(emptyList()) }
    var apkWorkflows by remember { mutableStateOf<List<WorkflowInfo>>(emptyList()) }
    var otherDispatchableWorkflows by remember { mutableStateOf<List<WorkflowInfo>>(emptyList()) }
    var apkWorkflowScanLoading by remember { mutableStateOf(false) }
    var apkWorkflowScanError by remember { mutableStateOf<String?>(null) }
    var pendingDispatch by remember { mutableStateOf<WorkflowInfo?>(null) }
    var pendingDispatchIsApk by remember { mutableStateOf(false) }
    var dispatchMessage by remember { mutableStateOf<String?>(null) }
    var browserFallbackUrl by remember { mutableStateOf<String?>(null) }
    var dispatchNeedsTokenFix by remember { mutableStateOf(false) }
    var inlineAuthOpen by remember { mutableStateOf(false) }
    var dispatchTrackingBanner by remember { mutableStateOf<String?>(null) }
    var trackingJob by remember { mutableStateOf<Job?>(null) }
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
    var issueActionError by remember { mutableStateOf<String?>(null) }
    var newIssueTitle by remember { mutableStateOf("") }
    var newIssueBody by remember { mutableStateOf("") }
    var issueSubmitting by remember { mutableStateOf(false) }

    var selectedPr by remember { mutableStateOf<PullRequestDetail?>(null) }
    var prReviews by remember { mutableStateOf<List<PullRequestReviewInfo>>(emptyList()) }
    var prFiles by remember { mutableStateOf<List<PullRequestFileInfo>>(emptyList()) }
    var prComments by remember { mutableStateOf<List<IssueCommentInfo>>(emptyList()) }
    var prCommentText by remember { mutableStateOf("") }
    var prMergeMethod by remember { mutableStateOf("merge") }
    var prActionLoading by remember { mutableStateOf(false) }
    var prActionError by remember { mutableStateOf<String?>(null) }
    var prLoading by remember { mutableStateOf(false) }
    var branchToDelete by remember { mutableStateOf<String?>(null) }
    var branchDeleteLoading by remember { mutableStateOf(false) }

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

    var selectedTab by rememberSaveable(repository) { mutableIntStateOf(0) }
    var explorerSubTab by rememberSaveable(repository) { mutableIntStateOf(0) }
    var actionsSubTab by rememberSaveable(repository) { mutableIntStateOf(0) }
    var communitySubTab by rememberSaveable(repository) { mutableIntStateOf(0) }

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
    var previewFileSha by remember { mutableStateOf<String?>(null) }
    var previewHtmlUrl by remember { mutableStateOf<String?>(null) }
    var previewCanEdit by remember { mutableStateOf(true) }
    var createBranchDialog by remember { mutableStateOf(false) }
    var forkRepoDialog by remember { mutableStateOf(false) }
    var createPrDialog by remember { mutableStateOf(false) }
    var newFileDialog by remember { mutableStateOf(false) }
    var uploadUri by remember { mutableStateOf<Uri?>(null) }
    var downloadedFile by remember { mutableStateOf<DownloadedRepoFile?>(null) }
    var localRepoCopy by remember { mutableStateOf<LocalRepoCopy?>(null) }
    var localRepoVersion by remember { mutableIntStateOf(0) }
    var pullMergeDialogTab by remember { mutableStateOf<Int?>(initialPullMergeTab) }
    var pullMergeSourceHint by remember { mutableStateOf<String?>(null) }
    var pullMergeTargetHint by remember { mutableStateOf<String?>(null) }
    var downloadingBanner by remember { mutableStateOf<String?>(null) }
    var autoIncrementVersionOnBuild by remember { mutableStateOf(true) }

    val fileUploadPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uriPicked ->
        if (uriPicked != null) uploadUri = uriPicked
    }

    fun downloadRepoFile(filePath: String, fileName: String) {
        if (parts.size != 2 || downloadingBanner != null) return
        downloadingBanner = "Downloading $fileName…"
        scope.launch {
            try {
                val token = runCatching { TokenStore(context).getToken() }.getOrNull()
                val rawUrl = "https://api.github.com/repos/${parts[0]}/${parts[1]}/contents/${Uri.encode(filePath, "/")}?ref=${Uri.encode(branch)}"
                downloadedFile = ArtifactDownloader.downloadToDeviceDownloads(
                    context = context,
                    url = rawUrl,
                    acceptHeader = "application/vnd.github.raw+json",
                    token = token,
                    repository = repository,
                    fileName = fileName
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                Toast.makeText(context, failure.message ?: "Unable to download file", Toast.LENGTH_LONG).show()
            } finally {
                downloadingBanner = null
            }
        }
    }

    fun saveRepoLocally() {
        if (parts.size != 2 || downloadingBanner != null) return
        downloadingBanner = "Downloading $repoShortName ($branch) locally…"
        scope.launch {
            try {
                val token = runCatching { TokenStore(context).getToken() }.getOrNull()
                val localDirPrev = prefs.getString("local_repo_path:$repository", null)?.let(::File)
                val preserveSet = if (localDirPrev != null && localDirPrev.exists()) {
                    prefs.getStringSet("local_edited_paths:$repository", emptySet()).orEmpty()
                } else emptySet()
                val copy = ArtifactDownloader.downloadRepoLocally(
                    context = context,
                    token = token,
                    owner = parts[0],
                    repo = parts[1],
                    branch = branch,
                    preserveRelativePaths = preserveSet
                )
                val remoteSha = commits.firstOrNull()?.sha ?: runCatching {
                    GitHubApiFactory.create(token).branchDetail(parts[0], parts[1], Uri.encode(branch, "/")).commit?.sha
                }.getOrNull()
                val editor = prefs.edit()
                    .putString("local_repo_path:$repository", copy.localDir.absolutePath)
                    .putInt("local_repo_files:$repository", copy.fileCount)
                    .putString("local_repo_branch:$repository", branch)
                    .putString("local_repo_zip_uri:$repository", copy.zipUri.toString())
                    .putString("local_repo_zip_loc:$repository", copy.zipLocation)
                if (!remoteSha.isNullOrBlank()) editor.putString("local_repo_sha:$repository", remoteSha)
                editor.apply()
                localRepoVersion++
                localRepoCopy = copy
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                Toast.makeText(context, failure.message ?: "Unable to download repository locally", Toast.LENGTH_LONG).show()
            } finally {
                downloadingBanner = null
            }
        }
    }

    fun openApkInstallerIntent(apkUri: Uri) {
        val viewIntent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(apkUri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(viewIntent) }
            .recoverCatching {
                @Suppress("DEPRECATION")
                context.startActivity(
                    Intent(Intent.ACTION_INSTALL_PACKAGE)
                        .setDataAndType(apkUri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
            .onFailure { Toast.makeText(context, "Unable to open APK installer: ${it.message}", Toast.LENGTH_LONG).show() }
    }

    val installSettingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val selected = pendingApkUri
        if (selected != null) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()) {
                pendingApkUri = null
                openApkInstallerIntent(selected)
            } else {
                Toast.makeText(
                    context,
                    "Please allow GitMon to install unknown apps, then tap Install APK again.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    val apkInstaller = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { selected ->
        if (selected != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                pendingApkUri = selected
                runCatching {
                    installSettingsLauncher.launch(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    )
                }.onFailure {
                    Toast.makeText(context, "Unable to open unknown-apps settings: ${it.message}", Toast.LENGTH_LONG).show()
                }
            } else {
                openApkInstallerIntent(selected)
            }
        }
    }

    fun startApkInstall(apkUri: Uri) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            pendingApkUri = apkUri
            runCatching {
                installSettingsLauncher.launch(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                )
            }.onFailure {
                Toast.makeText(context, "Unable to open unknown-apps settings: ${it.message}", Toast.LENGTH_LONG).show()
            }
        } else {
            openApkInstallerIntent(apkUri)
        }
    }

    fun downloadAndInstallArtifact(artifact: WorkflowArtifact) {
        if (artifact.id in artifactBusy) return
        val downloadJob = scope.launch {
            artifactBusy = artifactBusy + artifact.id
            artifactMessages = artifactMessages + (artifact.id to "Downloading file…")
            artifactProgress = artifactProgress + (artifact.id to 0)
            try {
                val token = TokenStore(context).getToken()
                val url = artifact.archive_download_url
                    ?: throw IllegalStateException("Download link is missing")
                val zip = ArtifactDownloader.download(context, url, token, artifact.id) { progress ->
                    artifactProgress = artifactProgress + (artifact.id to progress)
                }
                artifactMessages = artifactMessages + (artifact.id to "Unpacking APK…")
                context.getSharedPreferences("gitmon_artifact_downloads", Context.MODE_PRIVATE)
                    .edit().putString("zip:$repository:${artifact.id}", zip.absolutePath).apply()
                val apk = ArtifactDownloader.extractFirstApk(context, zip)
                if (apk == null) {
                    artifactMessages = artifactMessages + (artifact.id to "No APK inside this ZIP. You can share the ZIP file instead.")
                } else {
                    context.getSharedPreferences("gitmon_artifact_downloads", Context.MODE_PRIVATE)
                        .edit().putString("apk:$repository:${artifact.id}", apk.absolutePath).apply()
                    artifactMessages = artifactMessages + (artifact.id to "Ready! Opening installer…")
                    val apkUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
                    startApkInstall(apkUri)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                artifactProgress = artifactProgress - artifact.id
                artifactMessages = artifactMessages + (artifact.id to (failure.message ?: "Download failed. Tap to try again."))
            } finally {
                artifactBusy = artifactBusy - artifact.id
                artifactJobs = artifactJobs - artifact.id
            }
        }
        artifactJobs = artifactJobs + (artifact.id to downloadJob)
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
            repoIsPrivate = repoInfo.`private`
            prefs.edit()
                .putString("repo_visibility:$repository", if (repoInfo.`private`) "Private" else "Public")
                .apply()
            defaultBranch = repoInfo.default_branch.ifBlank { "main" }
            val savedBranch = prefs.getString("branch:$repository", null)
            if (savedBranch == null && repoInfo.default_branch.isNotBlank()) {
                branch = repoInfo.default_branch
                prefs.edit().putString("branch:$repository", branch).apply()
            }
            val loadedBranches = loadSection("Branches", emptyList()) {
                api.branches(parts[0], parts[1], perPage = 100, page = 1)
            }
            branches = loadedBranches
            branchPage = 1
            hasMoreBranches = loadedBranches.size == 100
            if (loadedBranches.isNotEmpty() && loadedBranches.none { it.name == branch }) {
                val remoteBranch = runCatching {
                    api.branchDetail(parts[0], parts[1], Uri.encode(branch, "/"))
                }.getOrNull()
                if (remoteBranch != null) {
                    branches = listOf(remoteBranch) + loadedBranches
                } else {
                    branch = loadedBranches.first().name
                    prefs.edit().putString("branch:$repository", branch).apply()
                }
            } else if (loadedBranches.isEmpty() && (branch.isBlank() || savedBranch == null)) {
                branch = repoInfo.default_branch.ifBlank { "main" }
                prefs.edit().putString("branch:$repository", branch).apply()
            }
            runs = loadSection("Build history", runs) {
                api.runs(parts[0], parts[1], perPage = 20, page = 1, branch = branch).workflow_runs
            }
            runPage = 1
            hasMoreRuns = runs.size == 20
            val latestCompletedRun = runs.firstOrNull { it.status == "completed" }
            latestArtifacts = if (latestCompletedRun != null) {
                loadSection("Latest build files", latestArtifacts) {
                    api.artifacts(parts[0], parts[1], latestCompletedRun.id).artifacts.filterNot { it.expired }
                }
            } else emptyList()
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
            rootFiles = loadSection("Files", rootFiles) { api.rootContents(parts[0], parts[1], branch) }
            androidProject = loadSection("Android detection", AndroidProjectDetection.isAndroidProject(rootFiles)) {
                AndroidProjectDetection.detect(api, parts[0], parts[1], branch, rootFiles)
            }
            prefs.edit().putBoolean("is_android:$repository", androidProject).apply()
            runCatching {
                val localPath = prefs.getString("local_repo_path:$repository", null)
                val resolvedIcon = RepoAppIconFetcher.ensureRepoIcon(
                    context = context,
                    api = api,
                    owner = parts[0],
                    repo = parts[1],
                    branch = branch,
                    ownerAvatarUrl = repoInfo.owner?.avatar_url,
                    localDirPath = localPath
                )
                if (resolvedIcon != null) repoIconPath = resolvedIcon
            }
            explorerFiles = rootFiles
            explorerPath = ""
            explorerError = null
            checks = commits.firstOrNull()?.let { sha ->
                loadSection("Commit checks", checks) { api.checkRuns(parts[0], parts[1], sha.sha).check_runs }
            } ?: emptyList()
            expandedRun?.let { id ->
                jobs = loadSection("Build steps", jobs) { api.jobs(parts[0], parts[1], id).jobs }
                artifacts = loadSection("Build files", artifacts) {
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
        } finally {
            loading = false
        }
    }

    fun startBuildWorkflowScan() {
        androidBuildPicker = true
        apkWorkflowScanLoading = true
        apkWorkflowScanError = null
        apkWorkflows = emptyList()
        otherDispatchableWorkflows = emptyList()
        scope.launch {
            try {
                val api = GitHubApiFactory.create(runCatching { TokenStore(context).getToken() }.getOrNull())
                val availableWorkflows = api.workflows(parts[0], parts[1]).workflows
                workflows = availableWorkflows
                if (availableWorkflows.isEmpty()) {
                    apkWorkflowScanError = "No GitHub Actions workflows found. Create one below or check your token permissions."
                } else {
                    val eligible = mutableListOf<WorkflowInfo>()
                    val otherDispatchable = mutableListOf<WorkflowInfo>()
                    val unreadable = mutableListOf<String>()
                    availableWorkflows.forEach { workflow ->
                        try {
                            val definition = try {
                                api.workflowFile(parts[0], parts[1], Uri.encode(workflow.path, "/"), branch)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Throwable) {
                                api.workflowFile(
                                    parts[0], parts[1], Uri.encode(workflow.path, "/"),
                                    defaultBranch.ifBlank { "main" }
                                )
                            }
                            val yaml = if (definition.encoding.equals("base64", true)) {
                                Base64.decode(definition.content.replace("\n", ""), Base64.DEFAULT).toString(Charsets.UTF_8)
                            } else definition.content
                            if (WorkflowValidation.supportsManualDispatch(yaml)) {
                                if (WorkflowValidation.buildsAndroidApkArtifact(yaml)) eligible += workflow
                                else otherDispatchable += workflow
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            unreadable += workflow.name + ": " + (failure.message ?: "not readable on $branch")
                        }
                    }
                    apkWorkflows = eligible
                    otherDispatchableWorkflows = otherDispatchable
                    if (eligible.isEmpty() && otherDispatchable.isEmpty()) {
                        apkWorkflowScanError = buildString {
                            append("No manual build workflow found on '$defaultBranch'. ")
                            append("Tap 'Create Build Workflow' below to add one automatically.")
                            if (unreadable.isNotEmpty()) append("\nCould not read: " + unreadable.take(3).joinToString("; "))
                        }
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
    }

    fun previewFile(file: GitHubContent) {
        val extension = file.name.substringAfterLast('.', "").lowercase()
        val textExtensions = setOf(
            "kt", "kts", "java", "xml", "json", "yaml", "yml", "md", "txt",
            "gradle", "properties", "toml", "sh", "bat", "ps1", "py", "js", "ts", "html", "css",
            "c", "h", "cpp", "sql", "gitignore", "pro", "cfg", "ini"
        )
        val requestId = ++previewRequestId
        previewTitle = file.path
        previewContent = null
        previewError = null
        previewFileSha = null
        previewHtmlUrl = file.html_url
        previewCanEdit = true
        if (extension !in textExtensions && file.name !in setOf("Dockerfile", "Makefile", ".gitignore", ".editorconfig")) {
            previewLoading = false
            previewCanEdit = false
            previewError = "This file is not plain text. Tap Download to save it to your phone, or GitHub to view it online."
            return
        }
        previewLoading = true
        scope.launch {
            try {
                if (file.size > 256L * 1024L) {
                    previewCanEdit = false
                    throw IllegalStateException("File is larger than 256 KB. Tap Download to save it to your phone.")
                }
                val api = GitHubApiFactory.create(runCatching { TokenStore(context).getToken() }.getOrNull())
                val response = api.fileContent(parts[0], parts[1], Uri.encode(file.path, "/"), branch)
                if (!response.encoding.equals("base64", true) || response.content.isNullOrBlank()) {
                    previewCanEdit = false
                    throw IllegalStateException("This file cannot be edited as text.")
                }
                val decoded = Base64.decode(response.content, Base64.DEFAULT).toString(Charsets.UTF_8)
                if (requestId == previewRequestId) {
                    previewFileSha = response.sha
                    previewContent = decoded.take(80000)
                    previewCanEdit = decoded.length <= 80000
                    if (decoded.length > 80000) {
                        previewError = "Preview truncated at 80,000 characters. Editing is disabled to prevent losing the end of the file."
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                if (requestId == previewRequestId) previewError = failure.message ?: "Unable to open file"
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
            if (requestId == explorerRequestId) {
                explorerError = when (t) {
                    is retrofit2.HttpException -> "Unable to open folder (HTTP ${t.code()})"
                    else -> t.message ?: "Unable to open folder"
                }
            }
        } finally {
            if (requestId == explorerRequestId) explorerLoading = false
        }
    }

    LaunchedEffect(repository, branch) { load() }

    val latestRun = runs.firstOrNull()
    val latestState = latestRun?.let { normalizeState(it.status, it.conclusion).name } ?: "NO_RECENT_BUILDS"

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                val destinations = listOf(
                    Triple("Home", Icons.Default.Home, 0),
                    Triple("Builds", Icons.Default.PlayArrow, 1),
                    Triple("Files", Icons.Default.FolderOpen, 2),
                    Triple("Updates", Icons.Default.People, 3)
                )
                destinations.forEach { (label, icon, index) ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = { Icon(icon, contentDescription = null) },
                        label = { Text(label, maxLines = 1) },
                        alwaysShowLabel = true
                    )
                }
            }
        },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        RepoIconBadge(isAndroid = androidProject, iconPath = repoIconPath, size = 34.dp)
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                repoShortName,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "$ownerName · ${if (repoIsPrivate) "Private" else "Public"} · $branch",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { scope.launch { load() } }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(if (compactLayout) 10.dp else 14.dp),
            contentPadding = PaddingValues(
                start = if (compactLayout) 12.dp else 16.dp,
                end = if (compactLayout) 12.dp else 16.dp,
                top = 8.dp,
                bottom = 24.dp
            )
        ) {
            if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }

            downloadingBanner?.let { dlBanner ->
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(dlBanner, style = MaterialTheme.typography.bodySmall)
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            dispatchTrackingBanner?.let { banner ->
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    banner,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = {
                                    trackingJob?.cancel()
                                    trackingJob = null
                                    dispatchTrackingBanner = null
                                }) { Text("Stop") }
                            }
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                }
            }

            error?.let { message ->
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            message,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }

            if (sectionWarnings.isNotEmpty()) item {
                Card(
                    Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Some sections couldn't load", style = MaterialTheme.typography.titleSmall)
                        sectionWarnings.forEach { warning -> Text("• $warning", style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }

            // TAB 0: HOME
            if (selectedTab == 0) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("Build Status", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        friendlyStatusUi(latestState).description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                StatusBadge(latestState)
                            }
                            latestRun?.let { run ->
                                Text(
                                    "Last run: ${run.name ?: run.display_title ?: "Build"} (#${run.run_number ?: run.id})",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("Current Branch", style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(branch, style = MaterialTheme.typography.titleSmall)
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(onClick = { branchPicker = true }) { Text("Switch") }
                                    OutlinedButton(onClick = { createBranchDialog = true }) { Text("New Branch") }
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    VisibilityBadge(isPrivate = repoIsPrivate)
                                    Text(
                                        if (repoIsPrivate) "Only you and invited collaborators can see this repository."
                                        else "Anyone on GitHub can view this repository.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                OutlinedButton(
                                    onClick = { visibilityConfirmDialog = true },
                                    enabled = !visibilityUpdating
                                ) {
                                    Text(if (repoIsPrivate) "Make Public" else "Make Private")
                                }
                            }
                        }
                    }
                }

                // Pull & Merge (AI Sync) card right on Home tab
                item {
                    val savedLocalSha = remember(localRepoVersion, repository) {
                        prefs.getString("local_repo_sha:$repository", null)
                    }
                    val savedLocalBranch = remember(localRepoVersion, repository) {
                        prefs.getString("local_repo_branch:$repository", null)
                    }
                    val remoteHead = commits.firstOrNull()
                    val remoteShort = remoteHead?.sha?.take(7)
                    val openPrCount = pullRequests.count { it.state == "open" }
                    val otherBranchesCount = (branches.size - 1).coerceAtLeast(0)
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f))
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.AutoMirrored.Filled.CallMerge, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                                Column(Modifier.weight(1f)) {
                                    Text("Pull & Merge (AI Sync)", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Pull commits pushed by AI tools, inspect file diffs & conflicts, and merge branches or PRs.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            val syncSummary = buildString {
                                if (remoteShort != null) append("GitHub '$branch': $remoteShort")
                                else append("Branch: $branch")
                                if (!savedLocalSha.isNullOrBlank() && savedLocalBranch == branch) {
                                    if (remoteHead?.sha == savedLocalSha) append(" · Local copy up to date")
                                    else append(" · Newer commit on GitHub (phone has ${savedLocalSha.take(7)})")
                                }
                                if (otherBranchesCount > 0) append(" · $otherBranchesCount other branch(es)")
                                if (openPrCount > 0) append(" · $openPrCount open PR(s)")
                            }
                            Text(
                                syncSummary,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        pullMergeSourceHint = null
                                        pullMergeTargetHint = branch
                                        pullMergeDialogTab = 0
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" Pull Updates", maxLines = 1)
                                }
                                Button(
                                    onClick = {
                                        pullMergeSourceHint = null
                                        pullMergeTargetHint = null
                                        pullMergeDialogTab = 1
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.CallMerge, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" Merge Branch", maxLines = 1)
                                }
                            }
                        }
                    }
                }

                if (androidProject) item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.Build, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text("Android App (APK)", style = MaterialTheme.typography.titleMedium)
                            }
                            Text(
                                "Build a fresh APK on GitHub, download the latest finished APK, or install an APK saved on your phone.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = { startBuildWorkflowScan() },
                                enabled = !apkWorkflowScanLoading,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(if (apkWorkflowScanLoading) " Checking workflows…" else " Build New APK")
                            }
                            val quickArtifact = latestArtifacts.firstOrNull {
                                it.name.contains("apk", ignoreCase = true) ||
                                    it.name.contains("debug", ignoreCase = true) ||
                                    it.name.contains("release", ignoreCase = true)
                            } ?: latestArtifacts.firstOrNull()
                            quickArtifact?.let { artifact ->
                                val isBusy = artifact.id in artifactBusy
                                OutlinedButton(
                                    onClick = { downloadAndInstallArtifact(artifact) },
                                    enabled = !isBusy,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Text(if (isBusy) " Downloading Latest APK…" else " Download & Install Latest (${artifact.name})")
                                }
                                artifactProgress[artifact.id]?.let { progress ->
                                    if (progress < 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                                    else LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                                }
                                artifactMessages[artifact.id]?.let { msg ->
                                    Text(msg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            OutlinedButton(
                                onClick = { apkInstaller.launch(arrayOf("application/vnd.android.package-archive")) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.InstallMobile, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text(" Install APK from Phone")
                            }
                        }
                    }
                }

                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Latest Change & Quick Links", style = MaterialTheme.typography.titleMedium)
                            val latestCommit = commits.firstOrNull()
                            if (latestCommit != null) {
                                Text(
                                    latestCommit.commit?.message?.lineSequence()?.firstOrNull() ?: "Commit",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    "By ${latestCommit.commit?.author?.name ?: "Unknown"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Text(
                                    "No recent changes loaded for $branch.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { selectedTab = 1 },
                                    modifier = Modifier.weight(1f)
                                ) { Text("All Builds (${runs.size})", maxLines = 1) }
                                OutlinedButton(
                                    onClick = { selectedTab = 2 },
                                    modifier = Modifier.weight(1f)
                                ) { Text("Browse Files", maxLines = 1) }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = { forkRepoDialog = true },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.CallSplit, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" Fork Repo", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { saveRepoLocally() },
                                    enabled = downloadingBanner == null,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" Save Locally", maxLines = 1)
                                }
                            }
                            val savedLocalPath = remember(localRepoVersion, repository) {
                                prefs.getString("local_repo_path:$repository", null)
                            }
                            val savedLocalFiles = remember(localRepoVersion, repository) {
                                prefs.getInt("local_repo_files:$repository", 0)
                            }
                            val savedZipUri = remember(localRepoVersion, repository) {
                                prefs.getString("local_repo_zip_uri:$repository", null)
                                    ?.let { runCatching { Uri.parse(it) }.getOrNull() }
                                    ?: Uri.EMPTY
                            }
                            val savedZipLoc = remember(localRepoVersion, repository) {
                                prefs.getString("local_repo_zip_loc:$repository", null) ?: "Downloads/GitMon/"
                            }
                            if (!savedLocalPath.isNullOrBlank() && File(savedLocalPath).exists()) {
                                TextButton(
                                    onClick = {
                                        localRepoCopy = LocalRepoCopy(
                                            localDir = File(savedLocalPath),
                                            fileCount = savedLocalFiles,
                                            zipLocation = savedZipLoc,
                                            zipUri = savedZipUri
                                        )
                                    }
                                ) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" Browse Local Copy ($savedLocalFiles files)")
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TextButton(onClick = { openUrl(repositoryUrl) }) {
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" GitHub")
                                }
                                TextButton(onClick = { copyValue("Repository link", repositoryUrl) }) {
                                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" Copy Link")
                                }
                                TextButton(onClick = {
                                    val summary = buildString {
                                        appendLine("Repository: $repository")
                                        appendLine("Link: $repositoryUrl")
                                        appendLine("Branch: $branch")
                                        appendLine("Status: ${friendlyStatusUi(latestState).label}")
                                        latestRun?.let {
                                            appendLine("Latest build: ${it.name ?: it.display_title ?: "Build"} (${it.conclusion ?: it.status ?: "unknown"})")
                                        }
                                        latestCommit?.let {
                                            appendLine("Latest change: ${it.commit?.message?.lineSequence()?.firstOrNull().orEmpty()}")
                                        }
                                    }.trim()
                                    copyValue("Repository summary", summary)
                                }) { Text("Copy Summary") }
                            }
                        }
                    }
                }
            }

            // TAB 1: BUILDS
            if (selectedTab == 1) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WorkspaceMetric("Total Builds", runs.size, Modifier.weight(1f))
                            WorkspaceMetric(
                                "Running",
                                runs.count { it.status == "in_progress" || it.status == "queued" },
                                Modifier.weight(1f)
                            )
                            WorkspaceMetric("Workflows", workflows.size, Modifier.weight(1f))
                        }
                        TabRow(selectedTabIndex = actionsSubTab) {
                            listOf("Build History", "Start a Build").forEachIndexed { index, label ->
                                Tab(selected = actionsSubTab == index, onClick = { actionsSubTab = index }, text = { Text(label) })
                            }
                        }
                    }
                }

                if (actionsSubTab == 1) item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Start a Build on '$branch'", style = MaterialTheme.typography.titleMedium)
                            if (workflows.isEmpty()) {
                                Text(
                                    "No workflows found, or your GitHub token doesn't have permission to view them.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            workflows.forEach { workflow ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(workflow.name, style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            workflow.path,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Button(onClick = {
                                        pendingDispatchIsApk = false
                                        autoIncrementVersionOnBuild = false
                                        pendingDispatch = workflow
                                    }) { Text("Run") }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                            }
                        }
                    }
                }

                if (actionsSubTab == 0 && !loading && runs.isEmpty()) item {
                    Text(
                        "No builds found for branch '$branch'.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (actionsSubTab == 0) items(runs, key = { it.id }) { run ->
                    val expanded = expandedRun == run.id
                    val runState = normalizeState(run.status, run.conclusion).name
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        run.name ?: run.display_title ?: "Build",
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    Text(
                                        "#${run.run_number ?: run.id} · ${friendlyEventLabel(run.event)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                StatusBadge(runState)
                            }
                            run.head_commit?.message?.lineSequence()?.firstOrNull()?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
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
                                                    if (requestId == runDetailsRequestId) error = t.message ?: "Unable to load build details"
                                                } finally {
                                                    if (requestId == runDetailsRequestId) runDetailsLoading = false
                                                }
                                            }
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text(if (expanded) "Hide Details" else "Files & Steps")
                                }
                                run.html_url?.let { link ->
                                    TextButton(onClick = { openUrl(link) }) { Text("GitHub") }
                                }
                            }
                            if (run.status == "in_progress" || run.status == "queued") {
                                TextButton(onClick = { pendingAction = run.id to "cancel" }) { Text("Stop Build") }
                            }
                            if (run.conclusion == "failure" || run.conclusion == "timed_out") {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = { pendingAction = run.id to "rerun_failed" }) { Text("Retry Failed Steps") }
                                    TextButton(onClick = { pendingAction = run.id to "rerun" }) { Text("Rebuild All") }
                                }
                            }

                            if (expanded) {
                                HorizontalDivider()
                                if (runDetailsLoading) LinearProgressIndicator(Modifier.fillMaxWidth())

                                // Downloadable files first so users immediately see APK buttons
                                Text("Downloadable Files", style = MaterialTheme.typography.titleSmall)
                                if (!runDetailsLoading && artifacts.isEmpty()) {
                                    Text(
                                        "No downloadable files available for this build.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                artifacts.forEach { artifact ->
                                    val artifactPrefs = context.getSharedPreferences("gitmon_artifact_downloads", Context.MODE_PRIVATE)
                                    val savedPath = artifactPrefs.getString("apk:$repository:${artifact.id}", null)
                                    val installedApk = savedPath?.let(::File)?.takeIf { it.exists() }
                                    val savedZip = artifactPrefs.getString("zip:$repository:${artifact.id}", null)?.let(::File)?.takeIf { it.exists() }

                                    Surface(
                                        Modifier.fillMaxWidth(),
                                        shape = MaterialTheme.shapes.medium,
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                    ) {
                                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(artifact.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                            Text(
                                                "${artifact.size_in_bytes / 1024} KB",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Button(
                                                    onClick = { downloadAndInstallArtifact(artifact) },
                                                    enabled = artifact.id !in artifactBusy,
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text(if (artifact.id in artifactBusy) "Downloading…" else "Download & Install")
                                                }
                                                if (artifact.id in artifactBusy) {
                                                    TextButton(onClick = { artifactJobs[artifact.id]?.cancel() }) { Text("Cancel") }
                                                }
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                if (installedApk != null) {
                                                    OutlinedButton(onClick = {
                                                        runCatching {
                                                            val apkUri = FileProvider.getUriForFile(
                                                                context, "${context.packageName}.fileprovider", installedApk
                                                            )
                                                            startApkInstall(apkUri)
                                                        }.onFailure {
                                                            Toast.makeText(context, it.message ?: "Unable to install APK", Toast.LENGTH_LONG).show()
                                                        }
                                                    }) { Text("Install Saved APK") }
                                                }
                                                if (savedZip != null) {
                                                    TextButton(onClick = {
                                                        runCatching {
                                                            val archiveUri = FileProvider.getUriForFile(
                                                                context, "${context.packageName}.fileprovider", savedZip
                                                            )
                                                            val share = Intent(Intent.ACTION_SEND).apply {
                                                                type = "application/zip"
                                                                putExtra(Intent.EXTRA_STREAM, archiveUri)
                                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                            }
                                                            context.startActivity(Intent.createChooser(share, "Share build file"))
                                                        }.onFailure {
                                                            Toast.makeText(context, it.message ?: "Unable to share file", Toast.LENGTH_LONG).show()
                                                        }
                                                    }) { Text("Share ZIP") }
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

                                Text("Build Steps", style = MaterialTheme.typography.titleSmall)
                                if (!runDetailsLoading && jobs.isEmpty()) {
                                    Text("No steps recorded for this build.", style = MaterialTheme.typography.bodySmall)
                                }
                                jobs.forEach { job ->
                                    Card(
                                        Modifier.fillMaxWidth(),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f))
                                    ) {
                                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                                Text(job.name ?: "Job", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                                                val jobState = job.conclusion ?: job.status ?: "unknown"
                                                Text(
                                                    jobState.replace('_', ' ').uppercase(),
                                                    color = when (jobState) {
                                                        "success" -> MaterialTheme.colorScheme.primary
                                                        "failure", "cancelled", "timed_out" -> MaterialTheme.colorScheme.error
                                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                                    },
                                                    style = MaterialTheme.typography.labelSmall
                                                )
                                            }
                                            val completedSteps = job.steps.count { it.conclusion != null }
                                            Text(
                                                "$completedSteps of ${job.steps.size} steps finished",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            if (job.steps.isNotEmpty()) {
                                                LinearProgressIndicator(
                                                    progress = { completedSteps.toFloat() / job.steps.size.toFloat() },
                                                    modifier = Modifier.fillMaxWidth()
                                                )
                                            }
                                            job.steps.forEach { step ->
                                                val stepState = step.conclusion ?: step.status ?: "pending"
                                                Row(
                                                    Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Box(
                                                        Modifier.size(7.dp).background(
                                                            when (stepState) {
                                                                "success" -> MaterialTheme.colorScheme.primary
                                                                "failure", "cancelled" -> MaterialTheme.colorScheme.error
                                                                else -> MaterialTheme.colorScheme.outline
                                                            },
                                                            CircleShape
                                                        )
                                                    )
                                                    Text(
                                                        "${step.number ?: ""}. ${step.name ?: "Step"}",
                                                        modifier = Modifier.weight(1f),
                                                        style = MaterialTheme.typography.bodySmall
                                                    )
                                                    Text(
                                                        stepState.replace('_', ' '),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    TextButton(onClick = {
                                        scope.launch {
                                            logTitle = job.name ?: "Build logs"
                                            logContent = "Loading logs…"
                                            try {
                                                val api = GitHubApiFactory.create(runCatching { TokenStore(context).getToken() }.getOrNull())
                                                logContent = withContext(Dispatchers.IO) {
                                                    api.jobLogs(parts[0], parts[1], job.id).use { body ->
                                                        val rawBytes = body.bytes()
                                                        val output = StringBuilder()
                                                        ZipInputStream(rawBytes.inputStream()).use { zip ->
                                                            var entry = zip.nextEntry
                                                            val buffer = ByteArray(8192)
                                                            while (entry != null && output.length < 1_000_000) {
                                                                ensureActive()
                                                                output.append("\n===== ").append(entry.name).append(" =====\n")
                                                                var count = zip.read(buffer)
                                                                while (count > 0 && output.length < 1_000_000) {
                                                                    ensureActive()
                                                                    output.append(String(buffer, 0, count, Charsets.UTF_8))
                                                                    count = zip.read(buffer)
                                                                }
                                                                zip.closeEntry()
                                                                entry = zip.nextEntry
                                                            }
                                                        }
                                                        val text = if (output.isNotBlank()) output.toString()
                                                        else rawBytes.toString(Charsets.UTF_8).take(1_000_000).ifBlank { "No log output was returned." }
                                                        if (output.length >= 1_000_000) "$text\n\n[Output truncated at 1 MB]" else text
                                                    }
                                                }
                                            } catch (cancelled: CancellationException) {
                                                throw cancelled
                                            } catch (t: Throwable) {
                                                logContent = "Unable to load logs: ${t.message ?: "unknown error"}"
                                            }
                                        }
                                    }) { Text("View Full Log") }
                                }
                            }
                        }
                    }
                }

                if (actionsSubTab == 0 && hasMoreRuns) item {
                    OutlinedButton(
                        enabled = loadingMore == null,
                        onClick = { scope.launch { loadNextPage("runs") } },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (loadingMore == "runs") "Loading…" else "Load Older Builds")
                    }
                }
            }

            // TAB 2: FILES
            if (selectedTab == 2) {
                item {
                    TabRow(selectedTabIndex = explorerSubTab) {
                        listOf("Files", "Commits", "Compare", "About").forEachIndexed { index, label ->
                            Tab(selected = explorerSubTab == index, onClick = { explorerSubTab = index }, text = { Text(label) })
                        }
                    }
                }

                if (explorerSubTab == 0) item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    if (explorerPath.isBlank()) "Main Folder ($branch)" else explorerPath,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (explorerPath.isNotBlank()) {
                                    TextButton(onClick = {
                                        val parent = explorerPath.substringBeforeLast('/', "")
                                        scope.launch { loadExplorer(parent) }
                                    }) {
                                        Icon(Icons.Default.ArrowUpward, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Text(" Up")
                                    }
                                }
                                TextButton(
                                    onClick = { scope.launch { loadExplorer(explorerPath) } },
                                    enabled = !explorerLoading
                                ) { Text("Refresh") }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { newFileDialog = true },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" New File", maxLines = 1)
                                }
                                OutlinedButton(
                                    onClick = { fileUploadPicker.launch(arrayOf("*/*")) },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Text(" Upload & Push", maxLines = 1)
                                }
                            }
                            OutlinedTextField(
                                value = explorerQuery,
                                onValueChange = { explorerQuery = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text("Filter files by name") }
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("All", "Folders", "Files").forEach { filter ->
                                    FilterChip(
                                        selected = explorerKindFilter == filter,
                                        onClick = { explorerKindFilter = filter },
                                        label = { Text(filter) }
                                    )
                                }
                            }
                            if (explorerLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                            explorerError?.let {
                                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                            val visibleFiles = explorerFiles.filter { file ->
                                file.name.contains(explorerQuery, ignoreCase = true) &&
                                    (explorerKindFilter == "All" ||
                                        (explorerKindFilter == "Folders" && file.type == "dir") ||
                                        (explorerKindFilter == "Files" && file.type != "dir"))
                            }
                            if (!explorerLoading && visibleFiles.isEmpty()) {
                                Text(
                                    if (explorerFiles.isEmpty()) "This folder is empty."
                                    else "No files match your filter.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            visibleFiles.sortedWith(compareBy<GitHubContent> { it.type != "dir" }.thenBy { it.name.lowercase() })
                                .forEach { file ->
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .clickable {
                                                if (file.type == "dir") scope.launch { loadExplorer(file.path) }
                                                else previewFile(file)
                                            }
                                            .padding(vertical = 7.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            if (file.type == "dir") Icons.Default.Folder else Icons.Default.Description,
                                            contentDescription = null,
                                            tint = if (file.type == "dir") MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Column(Modifier.weight(1f)) {
                                            Text(file.name, style = MaterialTheme.typography.bodyMedium)
                                            Text(
                                                if (file.type == "dir") "Folder" else if (file.size >= 1024) "${file.size / 1024} KB" else "${file.size} B",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Text(
                                            if (file.type == "dir") "Open" else "Edit",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        if (file.type != "dir") {
                                            IconButton(
                                                onClick = { downloadRepoFile(file.path, file.name) },
                                                modifier = Modifier.size(32.dp)
                                            ) {
                                                Icon(
                                                    Icons.Default.Download,
                                                    contentDescription = "Download ${file.name}",
                                                    modifier = Modifier.size(18.dp),
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                                }
                        }
                    }
                }

                if (explorerSubTab == 1) {
                    if (!loading && commits.isEmpty()) item { Text("No changes found for branch '$branch'.") }
                    items(commits, key = { it.sha }) { commit ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    commit.commit?.message?.lineSequence()?.firstOrNull() ?: "Commit",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    "${commit.commit?.author?.name ?: "Unknown author"} · ${commit.sha.take(7)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    if (hasMoreCommits) item {
                        OutlinedButton(
                            enabled = loadingMore == null,
                            onClick = { scope.launch { loadNextPage("commits") } },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(if (loadingMore == "commits") "Loading…" else "Load Older Commits")
                        }
                    }
                }

                if (explorerSubTab == 2) item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Compare Branches", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "See what changed between '$branch' and another branch.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    compareBranch?.let { "$branch → $it" } ?: "Pick a branch to compare",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                OutlinedButton(onClick = { comparePicker = true }) { Text("Choose") }
                            }
                            compareResult?.let { result ->
                                Text(
                                    "${result.ahead_by} ahead · ${result.behind_by} behind · ${result.total_commits} commits",
                                    style = MaterialTheme.typography.labelMedium
                                )
                                Text(
                                    "${result.files.size} changed files",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                result.files.take(12).forEach { file ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(file.filename, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                        Text("+${file.additions} / -${file.deletions}", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                                compareBranch?.let { cmpTarget ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = {
                                                pullMergeSourceHint = cmpTarget
                                                pullMergeTargetHint = branch
                                                pullMergeDialogTab = 1
                                            },
                                            modifier = Modifier.weight(1f)
                                        ) { Text("Merge '$cmpTarget' → '$branch'", maxLines = 1) }
                                    }
                                }
                            }
                        }
                    }
                }

                if (explorerSubTab == 3) item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("About This Repository", style = MaterialTheme.typography.titleMedium)
                            Text("Languages", style = MaterialTheme.typography.labelLarge)
                            if (languages.isEmpty()) Text("No language breakdown available.", style = MaterialTheme.typography.bodySmall)
                            languages.entries.sortedByDescending { it.value }.take(6).forEach { entry ->
                                val total = languages.values.sum().coerceAtLeast(1L)
                                val percent = (entry.value * 100L / total).toInt()
                                Column {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(entry.key, style = MaterialTheme.typography.bodySmall)
                                        Text("$percent%", style = MaterialTheme.typography.labelSmall)
                                    }
                                    LinearProgressIndicator(
                                        progress = { entry.value.toFloat() / total.toFloat() },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                            HorizontalDivider()
                            Text("Contributors", style = MaterialTheme.typography.labelLarge)
                            if (contributors.isEmpty()) Text("No contributor data available.", style = MaterialTheme.typography.bodySmall)
                            contributors.forEach { contributor ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    TextButton(onClick = { contributor.html_url?.let { openUrl(it) } }) {
                                        Text(contributor.login)
                                    }
                                    Text("${contributor.contributions} contributions", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            if (hasMoreContributors) {
                                TextButton(
                                    enabled = loadingMore == null,
                                    onClick = { scope.launch { loadNextPage("contributors") } }
                                ) {
                                    Text(if (loadingMore == "contributors") "Loading…" else "Load more contributors")
                                }
                            }
                        }
                    }
                }
            }

            // TAB 3: UPDATES (Releases first, then Issues, Pull Requests, Checks)
            if (selectedTab == 3) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WorkspaceMetric("Releases", releases.size, Modifier.weight(1f))
                            WorkspaceMetric("Issues", issues.size, Modifier.weight(1f))
                            WorkspaceMetric("PRs", pullRequests.size, Modifier.weight(1f))
                        }
                        TabRow(selectedTabIndex = communitySubTab) {
                            listOf("Releases", "Issues", "PRs", "Checks").forEachIndexed { index, label ->
                                Tab(selected = communitySubTab == index, onClick = { communitySubTab = index }, text = { Text(label) })
                            }
                        }
                    }
                }

                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (communitySubTab == 0) {
                                Text("Published Releases (${releases.size})", style = MaterialTheme.typography.titleMedium)
                                if (releases.isEmpty()) Text("No releases published yet.", style = MaterialTheme.typography.bodySmall)
                                releases.forEach { release ->
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(release.name ?: release.tag_name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                        Text(
                                            release.tag_name + " · " + release.assets.size + " file(s)" +
                                                (if (release.prerelease) " · Pre-release" else ""),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            release.html_url?.let { link ->
                                                TextButton(onClick = { openUrl(link) }) { Text("View Release") }
                                            }
                                        }
                                        release.assets.forEach { asset ->
                                            asset.browser_download_url?.let { link ->
                                                OutlinedButton(
                                                    onClick = { openUrl(link) },
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Text(" Download ${asset.name}")
                                                }
                                            }
                                        }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                                }
                                if (hasMoreReleases) TextButton(
                                    enabled = loadingMore == null,
                                    onClick = { scope.launch { loadNextPage("releases") } }
                                ) {
                                    Text(if (loadingMore == "releases") "Loading…" else "Load more releases")
                                }
                            }

                            if (communitySubTab == 1) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Issues (${issues.size})", style = MaterialTheme.typography.titleMedium)
                                    Button(onClick = { createIssueDialog = true }) { Text("New Issue") }
                                }
                                if (issues.isEmpty()) Text("No issues found.", style = MaterialTheme.typography.bodySmall)
                                issues.forEach { issue ->
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text("#${issue.number} ${issue.title}", style = MaterialTheme.typography.bodySmall)
                                            Text(
                                                "${issue.state.uppercase()} · ${issue.comments} comments",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        TextButton(onClick = {
                                            val requestId = ++issueDetailsRequestId
                                            selectedIssue = issue
                                            issueEditTitle = issue.title
                                            issueEditBody = issue.body.orEmpty()
                                            issueCommentText = ""
                                            issueActionError = null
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
                                                        issueActionError = failure.message ?: "Unable to load issue comments"
                                                    }
                                                } finally {
                                                    if (requestId == issueDetailsRequestId) issueManageLoading = false
                                                }
                                            }
                                        }) { Text("Open") }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                                }
                                if (hasMoreIssues) TextButton(
                                    enabled = loadingMore == null,
                                    onClick = { scope.launch { loadNextPage("issues") } }
                                ) {
                                    Text(if (loadingMore == "issues") "Loading…" else "Load more issues")
                                }
                            }

                            if (communitySubTab == 2) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Pull Requests (${pullRequests.size})", style = MaterialTheme.typography.titleMedium)
                                    Button(onClick = { createPrDialog = true }) { Text("New PR") }
                                }
                                if (pullRequests.isEmpty()) Text("No pull requests found.", style = MaterialTheme.typography.bodySmall)
                                pullRequests.forEach { pr ->
                                    Column(Modifier.fillMaxWidth()) {
                                        Text(
                                            "#${pr.number} ${pr.title} · ${pr.state}" + (if (pr.draft) " · Draft" else ""),
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        Text(
                                            "${pr.head?.ref ?: "?"} → ${pr.base?.ref ?: "?"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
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
                                                        val comments = runCatching {
                                                            api.issueComments(parts[0], parts[1], pr.number)
                                                        }.getOrDefault(emptyList())
                                                        if (requestId == prDetailsRequestId) {
                                                            selectedPr = detail
                                                            prReviews = reviews
                                                            prFiles = files
                                                            prComments = comments
                                                            prCommentText = ""
                                                            prActionError = null
                                                        }
                                                    } catch (cancelled: CancellationException) {
                                                        throw cancelled
                                                    } catch (t: Throwable) {
                                                        error = t.message ?: "Unable to load pull request details"
                                                    } finally {
                                                        if (requestId == prDetailsRequestId) prLoading = false
                                                    }
                                                }
                                            }) { Text("Details") }
                                            pr.html_url?.let { link -> TextButton(onClick = { openUrl(link) }) { Text("GitHub") } }
                                        }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                                }
                                if (hasMorePullRequests) TextButton(
                                    enabled = loadingMore == null,
                                    onClick = { scope.launch { loadNextPage("pulls") } }
                                ) {
                                    Text(if (loadingMore == "pulls") "Loading…" else "Load more pull requests")
                                }
                            }

                            if (communitySubTab == 3) {
                                Text("Latest Commit Checks (${checks.size})", style = MaterialTheme.typography.titleMedium)
                                if (checks.isEmpty()) Text("No check runs found for the latest commit.", style = MaterialTheme.typography.bodySmall)
                                checks.forEach { check ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(check.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                        Text(
                                            (check.conclusion ?: check.status).uppercase(),
                                            color = if (check.conclusion == "failure") MaterialTheme.colorScheme.error
                                            else MaterialTheme.colorScheme.primary,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Shared dispatch & tracking helper
    suspend fun dispatchAndTrackWorkflow(
        workflow: WorkflowInfo,
        inputs: Map<String, String> = emptyMap(),
        incrementVersion: Boolean = autoIncrementVersionOnBuild
    ) {
        var dispatchStage = "reading workflow run history"
        dispatchNeedsTokenFix = false
        try {
            val api = GitHubApiFactory.create(TokenStore(context).getToken())
            if (incrementVersion && androidProject) {
                selectedTab = 1
                actionsSubTab = 0
                dispatchTrackingBanner = "Incrementing app version on '$branch'…"
                when (val bumpOutcome = AndroidVersionBumper.bumpRepositoryVersionOnGitHub(api, parts[0], parts[1], branch)) {
                    is RepoVersionBumpOutcome.Bumped -> {
                        val versionText = bumpOutcome.newName?.let { "$it (${bumpOutcome.newCode})" } ?: "${bumpOutcome.newCode}"
                        Toast.makeText(context, "Version incremented to $versionText", Toast.LENGTH_SHORT).show()
                        // Brief pause so GitHub registers the bump commit before dispatching the workflow.
                        delay(1_500)
                    }
                    is RepoVersionBumpOutcome.PermissionDenied -> {
                        dispatchTrackingBanner = null
                        dispatchNeedsTokenFix = true
                        if (bumpOutcome.code == 403) browserFallbackUrl = workflowBrowserUrl(repository, workflow.path)
                        dispatchMessage = githubWorkflowHttpError("updating app version before build", bumpOutcome.code, bumpOutcome.errorBody)
                        return
                    }
                    is RepoVersionBumpOutcome.Skipped -> {
                        // Proceed with build even if versionCode uses dynamic logic.
                    }
                }
            }
            val baselineRunIds = api.runs(parts[0], parts[1], perPage = 100, page = 1, branch = branch)
                .workflow_runs.map { it.id }.toSet()
            dispatchStage = "dispatching the workflow"
            val response = api.dispatchWorkflow(
                parts[0], parts[1], workflow.id,
                WorkflowDispatchRequest(ref = branch, inputs = inputs)
            )
            if (response.isSuccessful) {
                selectedTab = 1
                actionsSubTab = 0
                dispatchTrackingBanner = "Building ${workflow.name} on '$branch'… Waiting for GitHub to finish."
                val completedRun = awaitDispatchedWorkflowRun(
                    api, parts[0], parts[1], workflow.id, branch, baselineRunIds
                ) { activeRun ->
                    runs = (listOf(activeRun) + runs.filterNot { it.id == activeRun.id })
                    expandedRun = activeRun.id
                    dispatchTrackingBanner = "Build #${activeRun.run_number ?: activeRun.id} (${activeRun.status ?: "running"}) on '$branch'…"
                    runCatching {
                        val liveJobs = api.jobs(parts[0], parts[1], activeRun.id).jobs
                        if (expandedRun == activeRun.id) jobs = liveJobs
                    }
                }
                dispatchTrackingBanner = null
                trackingJob = null
                if (completedRun != null) {
                    expandedRun = completedRun.id
                    load()
                    dispatchMessage = if (completedRun.conclusion == "success") {
                        "Your APK build finished! Scroll down inside the expanded build to tap 'Download & Install'."
                    } else if (completedRun.status == "completed") {
                        "The build finished with status: ${completedRun.conclusion ?: "failure"}. Tap 'View Full Log' in the build to see why."
                    } else {
                        "Build is still running on GitHub. You can monitor it under the Builds tab."
                    }
                } else {
                    load()
                    dispatchMessage = "GitHub accepted the build, but it didn't appear in history within 3 minutes. Check the Builds tab shortly."
                }
            } else {
                val code = response.code()
                if (code == 401 || code == 403) dispatchNeedsTokenFix = true
                if (code == 403) browserFallbackUrl = workflowBrowserUrl(repository, workflow.path)
                dispatchMessage = githubWorkflowHttpError("dispatching the workflow", code, response.errorBody()?.string())
            }
        } catch (cancelled: CancellationException) {
            dispatchTrackingBanner = null
            trackingJob = null
            throw cancelled
        } catch (t: Throwable) {
            dispatchTrackingBanner = null
            trackingJob = null
            if (t is retrofit2.HttpException) {
                if (t.code() == 401 || t.code() == 403) dispatchNeedsTokenFix = true
                if (t.code() == 403) browserFallbackUrl = workflowBrowserUrl(repository, workflow.path)
            }
            dispatchMessage = if (t is retrofit2.HttpException) {
                githubWorkflowHttpError(dispatchStage, t.code(), t.response()?.errorBody()?.string())
            } else t.message ?: "Unable to start build"
        }
    }

    previewTitle?.let { activePath ->
        FileEditorDialog(
            context = context,
            owner = parts[0],
            repo = parts[1],
            branch = branch,
            defaultBranch = defaultBranch,
            branches = branches,
            filePath = activePath,
            initialContent = previewContent,
            fileSha = previewFileSha,
            canEdit = previewCanEdit,
            loading = previewLoading,
            error = previewError,
            onDismiss = {
                previewTitle = null
                previewContent = null
                previewError = null
                previewFileSha = null
                previewHtmlUrl = null
            },
            onPushed = { pushedBranch, newText, newSha ->
                previewContent = newText
                if (pushedBranch == branch && newSha != null) previewFileSha = newSha
                if (branches.none { it.name == pushedBranch }) {
                    branches = listOf(BranchInfo(pushedBranch, BranchCommit(null))) + branches
                }
                if (pushedBranch != branch) {
                    previewTitle = null
                    branch = pushedBranch
                    prefs.edit().putString("branch:$repository", branch).apply()
                } else {
                    scope.launch { loadExplorer(explorerPath) }
                }
            },
            onDeleted = {
                previewTitle = null
                previewContent = null
                previewError = null
                previewFileSha = null
                previewHtmlUrl = null
                scope.launch { loadExplorer(explorerPath) }
            },
            onDownload = { downloadRepoFile(activePath, activePath.substringAfterLast('/')) },
            onOpenOnGitHub = {
                val fallback = "$repositoryUrl/blob/${Uri.encode(branch, "/")}/${Uri.encode(activePath, "/")}"
                openUrl(previewHtmlUrl ?: fallback)
            },
            onNeedToken = {
                previewTitle = null
                inlineAuthOpen = true
            }
        )
    }

    if (newFileDialog && parts.size == 2) {
        NewFilePushDialog(
            context = context,
            owner = parts[0],
            repo = parts[1],
            branch = branch,
            defaultBranch = defaultBranch,
            branches = branches,
            currentFolder = explorerPath,
            onDismiss = { newFileDialog = false },
            onCreated = { targetBranch ->
                newFileDialog = false
                if (branches.none { it.name == targetBranch }) {
                    branches = listOf(BranchInfo(targetBranch, BranchCommit(null))) + branches
                }
                if (targetBranch != branch) {
                    branch = targetBranch
                    prefs.edit().putString("branch:$repository", branch).apply()
                } else {
                    scope.launch { loadExplorer(explorerPath) }
                }
            },
            onNeedToken = {
                newFileDialog = false
                inlineAuthOpen = true
            }
        )
    }

    uploadUri?.let { picked ->
        if (parts.size == 2) {
            UploadFilePushDialog(
                context = context,
                owner = parts[0],
                repo = parts[1],
                branch = branch,
                defaultBranch = defaultBranch,
                branches = branches,
                currentFolder = explorerPath,
                pickedUri = picked,
                onDismiss = { uploadUri = null },
                onUploaded = { targetBranch ->
                    uploadUri = null
                    if (branches.none { it.name == targetBranch }) {
                        branches = listOf(BranchInfo(targetBranch, BranchCommit(null))) + branches
                    }
                    if (targetBranch != branch) {
                        branch = targetBranch
                        prefs.edit().putString("branch:$repository", branch).apply()
                    } else {
                        scope.launch { loadExplorer(explorerPath) }
                    }
                },
                onNeedToken = {
                    uploadUri = null
                    inlineAuthOpen = true
                }
            )
        }
    }

    if (createBranchDialog && parts.size == 2) {
        CreateBranchDialog(
            context = context,
            owner = parts[0],
            repo = parts[1],
            sourceBranch = branch,
            defaultBranch = defaultBranch,
            branches = branches,
            onDismiss = { createBranchDialog = false },
            onCreated = { createdBranch ->
                createBranchDialog = false
                if (branches.none { it.name == createdBranch }) {
                    branches = listOf(BranchInfo(createdBranch, BranchCommit(null))) + branches
                }
                branch = createdBranch
                prefs.edit().putString("branch:$repository", branch).apply()
                compareBranch = null
                compareResult = null
                expandedRun = null
                jobs = emptyList()
                artifacts = emptyList()
            },
            onNeedToken = {
                createBranchDialog = false
                inlineAuthOpen = true
            }
        )
    }

    if (forkRepoDialog && parts.size == 2) {
        ForkRepositoryDialog(
            context = context,
            owner = parts[0],
            repo = parts[1],
            onDismiss = { forkRepoDialog = false },
            onOpenFork = { forkName ->
                forkRepoDialog = false
                onOpenRepository(forkName)
            },
            onNeedToken = {
                forkRepoDialog = false
                inlineAuthOpen = true
            }
        )
    }

    if (createPrDialog && parts.size == 2) {
        CreatePullRequestDialog(
            context = context,
            owner = parts[0],
            repo = parts[1],
            currentBranch = branch,
            defaultBranch = defaultBranch,
            branches = branches,
            onDismiss = { createPrDialog = false },
            onCreated = { created ->
                createPrDialog = false
                pullRequests = listOf(created) + pullRequests
            },
            onNeedToken = {
                createPrDialog = false
                inlineAuthOpen = true
            }
        )
    }

    downloadedFile?.let { file ->
        DownloadedFileDialog(
            context = context,
            downloaded = file,
            onDismiss = { downloadedFile = null }
        )
    }

    localRepoCopy?.let { copy ->
        LocalRepoCopyDialog(
            context = context,
            repository = repository,
            branch = branch,
            defaultBranch = defaultBranch,
            branches = branches,
            localDirPath = copy.localDir.absolutePath,
            fileCount = copy.fileCount,
            zipLocation = copy.zipLocation,
            zipUri = copy.zipUri.takeIf { it != Uri.EMPTY },
            onDismiss = { localRepoCopy = null },
            onRefreshCopy = {
                localRepoCopy = null
                saveRepoLocally()
            },
            onDeleteCopy = {
                runCatching { copy.localDir.deleteRecursively() }
                prefs.edit()
                    .remove("local_repo_path:$repository")
                    .remove("local_repo_files:$repository")
                    .remove("local_repo_branch:$repository")
                    .remove("local_repo_zip_uri:$repository")
                    .remove("local_repo_zip_loc:$repository")
                    .remove("local_edited_paths:$repository")
                    .remove("local_repo_sha:$repository")
                    .apply()
                localRepoCopy = null
                localRepoVersion++
                Toast.makeText(context, "Deleted local copy", Toast.LENGTH_SHORT).show()
            },
            onPushedToBranch = { targetBranch ->
                if (branches.none { it.name == targetBranch }) {
                    branches = listOf(BranchInfo(targetBranch, BranchCommit(null))) + branches
                }
                if (targetBranch != branch) {
                    branch = targetBranch
                    prefs.edit().putString("branch:$repository", branch).apply()
                } else {
                    scope.launch { load() }
                }
            },
            onOpenPullMerge = {
                localRepoCopy = null
                pullMergeSourceHint = null
                pullMergeTargetHint = branch
                pullMergeDialogTab = 0
            },
            onNeedToken = {
                localRepoCopy = null
                inlineAuthOpen = true
            }
        )
    }

    pullMergeDialogTab?.let { initialTab ->
        if (parts.size == 2) {
            PullAndMergeDialog(
                context = context,
                owner = parts[0],
                repo = parts[1],
                currentBranch = branch,
                defaultBranch = defaultBranch,
                branches = branches,
                pullRequests = pullRequests,
                isAndroidProject = androidProject,
                initialTab = initialTab,
                initialSourceBranch = pullMergeSourceHint,
                initialTargetBranch = pullMergeTargetHint,
                onDismiss = {
                    pullMergeDialogTab = null
                    pullMergeSourceHint = null
                    pullMergeTargetHint = null
                },
                onPulledLocalCopy = { pulledBranch, _, _ ->
                    localRepoVersion++
                    if (pulledBranch != branch) {
                        branch = pulledBranch
                        prefs.edit().putString("branch:$repository", branch).apply()
                    } else {
                        scope.launch { load() }
                    }
                },
                onMerged = { nextBranch, deletedSourceBranch ->
                    if (deletedSourceBranch != null) {
                        branches = branches.filterNot { it.name == deletedSourceBranch }
                    }
                    if (nextBranch != branch && nextBranch.isNotBlank()) {
                        branch = nextBranch
                        prefs.edit().putString("branch:$repository", branch).apply()
                    } else {
                        scope.launch { load() }
                    }
                },
                onOpenLocalCopy = { _, copy ->
                    pullMergeDialogTab = null
                    localRepoCopy = copy
                },
                onTriggerBuildApk = { targetBranch ->
                    pullMergeDialogTab = null
                    if (targetBranch != branch && targetBranch.isNotBlank()) {
                        branch = targetBranch
                        prefs.edit().putString("branch:$repository", branch).apply()
                    }
                    startBuildWorkflowScan()
                },
                onOpenUrl = { url -> openUrl(url) },
                onNeedToken = {
                    pullMergeDialogTab = null
                    inlineAuthOpen = true
                }
            )
        }
    }

    if (visibilityConfirmDialog && parts.size == 2) {
        val nextPrivate = !repoIsPrivate
        AlertDialog(
            onDismissRequest = { if (!visibilityUpdating) visibilityConfirmDialog = false },
            title = { Text(if (nextPrivate) "Make repository private?" else "Make repository public?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (nextPrivate) {
                            "Only you and invited collaborators will be able to access $repository. Public stars/forks on GitHub may also be affected."
                        } else {
                            "Anyone on the internet will be able to see all code and commits in $repository."
                        }
                    )
                    if (visibilityUpdating) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(
                    enabled = !visibilityUpdating,
                    onClick = {
                        visibilityUpdating = true
                        scope.launch {
                            try {
                                val token = TokenStore(context).getToken()
                                    ?: throw IllegalStateException("Please sign in to GitHub first.")
                                val response = GitHubApiFactory.create(token)
                                    .updateRepository(parts[0], parts[1], UpdateRepositoryRequest(`private` = nextPrivate))
                                val errBody = withContext(Dispatchers.IO) {
                                    if (!response.isSuccessful) response.errorBody()?.string() else null
                                }
                                if (!response.isSuccessful) {
                                    val code = response.code()
                                    if (code == 401 || code == 403) dispatchNeedsTokenFix = true
                                    dispatchMessage = githubWorkflowHttpError("changing repository visibility", code, errBody)
                                    visibilityConfirmDialog = false
                                    return@launch
                                }
                                val updated = response.body()
                                repoIsPrivate = updated?.`private` ?: nextPrivate
                                prefs.edit()
                                    .putString("repo_visibility:$repository", if (repoIsPrivate) "Private" else "Public")
                                    .apply()
                                visibilityConfirmDialog = false
                                Toast.makeText(
                                    context,
                                    if (repoIsPrivate) "Repository is now Private" else "Repository is now Public",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Throwable) {
                                visibilityConfirmDialog = false
                                dispatchMessage = failure.message ?: "Unable to update repository visibility"
                            } finally {
                                visibilityUpdating = false
                            }
                        }
                    }
                ) { Text(if (nextPrivate) "Make Private" else "Make Public") }
            },
            dismissButton = {
                TextButton(enabled = !visibilityUpdating, onClick = { visibilityConfirmDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (androidBuildPicker) AlertDialog(
        onDismissRequest = { androidBuildPicker = false },
        title = { Text("Build an Android APK") },
        text = {
            Column(
                Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Pick a build workflow below, or let GitMon add an Android build workflow to this repository.",
                    style = MaterialTheme.typography.bodySmall
                )
                if (apkWorkflowScanLoading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Checking workflows…", style = MaterialTheme.typography.labelSmall)
                }
                apkWorkflowScanError?.let { scanError ->
                    Text(scanError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(
                        onClick = { androidBuildPicker = false; inlineAuthOpen = true },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Update GitHub Token") }
                }
                if (!apkWorkflowScanLoading && apkWorkflows.isEmpty() && androidProject) {
                    Button(
                        onClick = { generateBuildWorkflowConfirm = true },
                        enabled = !generatingBuildWorkflow,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Create Build Workflow") }
                }
                apkWorkflowScanError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                if (!apkWorkflowScanLoading && apkWorkflows.isEmpty() && androidProject) {
                    TextButton(onClick = { generateBuildWorkflowConfirm = true }, enabled = !generatingBuildWorkflow) {
                        Text("Create a GitMon Android build workflow")
                    }
                }
                apkWorkflows.forEach { workflow ->
                    OutlinedButton(
                        onClick = {
                            androidBuildPicker = false
                            pendingDispatchIsApk = true
                            autoIncrementVersionOnBuild = true
                            pendingDispatch = workflow
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(workflow.name)
                            Text(workflow.path, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                if (otherDispatchableWorkflows.isNotEmpty()) {
                    Text(
                        "Other manual workflows",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    otherDispatchableWorkflows.forEach { workflow ->
                        TextButton(
                            onClick = {
                                androidBuildPicker = false
                                pendingDispatchIsApk = false
                                autoIncrementVersionOnBuild = false
                                pendingDispatch = workflow
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(workflow.name)
                                Text(workflow.path, style = MaterialTheme.typography.labelSmall)
                            }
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

    if (generateBuildWorkflowConfirm) AlertDialog(
        onDismissRequest = { if (!generatingBuildWorkflow) generateBuildWorkflowConfirm = false },
        title = { Text("Create Build Workflow?") },
        text = {
            Text(
                "GitMon will add ${AndroidBuildWorkflowGenerator.PATH} to branch '$branch' so GitHub can compile debug APKs for you."
            )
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
                        if (token.isNullOrBlank()) throw IllegalStateException("Please sign in to GitHub first before creating a workflow.")
                        val api = GitHubApiFactory.create(token)
                        val targetBranch = branch.ifBlank { defaultBranch.ifBlank { "main" } }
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
                        if (!response.isSuccessful) throw IllegalStateException("GitHub rejected the workflow update (HTTP ${response.code()}). Check Contents/Workflows write permission.")
                        generateBuildWorkflowConfirm = false
                        androidBuildPicker = false
                        apkWorkflowScanError = null
                        dispatchMessage = "Created $workflowPath on '$targetBranch'. Tap Build APK again to refresh the workflow list, then select 'GitMon Android APK'."
                    } catch (failure: Throwable) {
                        dispatchMessage = when {
                            failure is retrofit2.HttpException && failure.code() == 403 ->
                                "GitHub denied the workflow-file write (HTTP 403). The token needs permission to write repository workflow files, plus Actions access."
                            failure is retrofit2.HttpException && failure.code() == 404 ->
                                "The repository or default branch was not found. Verify the saved token can access this repository."
                            else -> failure.message ?: "Unable to create the Android build workflow."
                        response.body()?.close()
                        generateBuildWorkflowConfirm = false
                        if (!response.isSuccessful) {
                            if (response.code() == 401 || response.code() == 403) dispatchNeedsTokenFix = true
                            dispatchMessage = githubWorkflowHttpError("writing the workflow file", response.code(), response.errorBody()?.string())
                            return@launch
                        }
                        androidBuildPicker = false
                        apkWorkflowScanError = null
                        dispatchNeedsTokenFix = false
                        dispatchMessage = "Added $workflowPath on '$targetBranch'. Tap 'Build New APK' again and select 'GitMon Android APK'."
                    } catch (failure: Throwable) {
                        generateBuildWorkflowConfirm = false
                        dispatchMessage = when {
                            failure is retrofit2.HttpException -> {
                                if (failure.code() == 401 || failure.code() == 403) dispatchNeedsTokenFix = true
                                githubWorkflowHttpError("writing the workflow file", failure.code(), failure.response()?.errorBody()?.string())
                            }
                            else -> {
                                dispatchNeedsTokenFix = failure.message?.contains("token", ignoreCase = true) == true
                                failure.message ?: "Unable to create the build workflow."
                            }
                        }
                    } finally {
                        generatingBuildWorkflow = false
                    }
                }
            }) { Text(if (generatingBuildWorkflow) "Creating…" else "Create workflow") }
            }) { Text(if (generatingBuildWorkflow) "Creating…" else "Create") }
        },
        dismissButton = {
            TextButton(enabled = !generatingBuildWorkflow, onClick = { generateBuildWorkflowConfirm = false }) { Text("Cancel") }
        }
    )

    pendingDispatch?.let { workflow ->
        AlertDialog(
            onDismissRequest = { pendingDispatch = null },
            title = { Text("Start '${workflow.name}'?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("GitHub will build branch '$branch'.")
                    if (androidProject) {
                        Row(
                            Modifier.fillMaxWidth().clickable { autoIncrementVersionOnBuild = !autoIncrementVersionOnBuild },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = autoIncrementVersionOnBuild,
                                onCheckedChange = { autoIncrementVersionOnBuild = it }
                            )
                            Text(
                                "Increment app version before building",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDispatch = null
                    browserFallbackUrl = null
                    scope.launch {
                        var dispatchStage = "reading the workflow definition"
                        try {
                            val api = GitHubApiFactory.create(TokenStore(context).getToken())
                            val validationRef = defaultBranch.ifBlank { "main" }
                            val definition = try {
                                api.workflowFile(parts[0], parts[1], Uri.encode(workflow.path, "/"), branch)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Throwable) {
                                api.workflowFile(parts[0], parts[1], Uri.encode(workflow.path, "/"), validationRef)
                            }
                            val yaml = if (definition.encoding.equals("base64", true)) {
                                Base64.decode(definition.content.replace("\n", ""), Base64.DEFAULT).toString(Charsets.UTF_8)
                            } else definition.content
                            if (!WorkflowValidation.supportsManualDispatch(yaml)) {
                                dispatchMessage = "This workflow cannot be started manually (it has no workflow_dispatch trigger)."
                                return@launch
                            }
                            val inputs = WorkflowValidation.dispatchInputs(yaml)
                            dispatchWorkflow = workflow
                            dispatchInputs = inputs
                            dispatchInputValues = inputs.associate { it.name to it.defaultValue }
                            if (inputs.isNotEmpty()) {
                                dispatchInputDialog = true
                            } else {
                                trackingJob = scope.launch { dispatchAndTrackWorkflow(workflow) }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (t: Throwable) {
                            if (t is retrofit2.HttpException) {
                                if (t.code() == 401 || t.code() == 403) dispatchNeedsTokenFix = true
                                if (t.code() == 403) browserFallbackUrl = workflowBrowserUrl(repository, workflow.path)
                            }
                            dispatchMessage = if (t is retrofit2.HttpException) {
                                githubWorkflowHttpError(dispatchStage, t.code(), t.response()?.errorBody()?.string())
                            } else t.message ?: "Unable to prepare build"
                        }
                    }
                }) { Text("Start Build") }
            },
            dismissButton = { TextButton(onClick = { pendingDispatch = null }) { Text("Cancel") } }
        )
    }

    if (dispatchInputDialog) {
        AlertDialog(
            onDismissRequest = { dispatchInputDialog = false; dispatchWorkflow = null },
            title = { Text("Build Options") },
            text = {
                Column(
                    Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Fill in any options required by this workflow.", style = MaterialTheme.typography.bodySmall)
                    dispatchInputs.forEach { input ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(input.name + if (input.required) " *" else "", style = MaterialTheme.typography.labelLarge)
                            input.description.takeIf { it.isNotBlank() }?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            OutlinedTextField(
                                value = dispatchInputValues[input.name].orEmpty(),
                                onValueChange = { value -> dispatchInputValues = dispatchInputValues + (input.name to value) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = input.type != "string" || input.options.isNotEmpty(),
                                label = { Text(input.type) },
                                supportingText = {
                                    if (input.options.isNotEmpty()) Text("Choices: " + input.options.joinToString(", "))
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
                        dispatchMessage = "Please fill in required option: ${missing.name}"
                    } else if (invalid != null) {
                        dispatchMessage = when (invalid.type.lowercase()) {
                            "choice" -> "Choose one of: " + invalid.options.joinToString(", ")
                            "boolean" -> "${invalid.name} must be true or false."
                            else -> "Invalid value for ${invalid.name}"
                        }
                    } else {
                        val workflow = dispatchWorkflow
                        if (workflow == null) {
                            dispatchMessage = "Please select the workflow again."
                            dispatchInputDialog = false
                        } else {
                            dispatchInputDialog = false
                            trackingJob = scope.launch {
                                try {
                                    dispatchAndTrackWorkflow(
                                        workflow,
                                        dispatchInputValues.filterValues { it.isNotBlank() }
                                    )
                                } finally {
                                    dispatchWorkflow = null
                                }
                            }
                        }
                    }
                }) { Text("Start Build") }
            },
            dismissButton = {
                TextButton(onClick = { dispatchInputDialog = false; dispatchWorkflow = null }) { Text("Cancel") }
            }
        )
    }

    dispatchMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { dispatchMessage = null; browserFallbackUrl = null; dispatchNeedsTokenFix = false },
            title = { Text("Build Status") },
            text = { Text(message) },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (dispatchNeedsTokenFix) {
                        TextButton(onClick = {
                            dispatchMessage = null
                            browserFallbackUrl = null
                            dispatchNeedsTokenFix = false
                            inlineAuthOpen = true
                        }) { Text("Update Token") }
                    }
                    browserFallbackUrl?.let { url ->
                        TextButton(onClick = {
                            openUrl(url)
                            dispatchMessage = null
                            browserFallbackUrl = null
                            dispatchNeedsTokenFix = false
                        }) { Text("Open GitHub") }
                    }
                    TextButton(onClick = {
                        dispatchMessage = null
                        browserFallbackUrl = null
                        dispatchNeedsTokenFix = false
                    }) { Text("OK") }
                }
            }
        )
    }

    if (inlineAuthOpen) {
        ConnectGitHubDialog(
            context = context,
            currentlyConnected = runCatching { TokenStore(context).isConnected() }.getOrDefault(false),
            onDismiss = { inlineAuthOpen = false },
            onConnected = { warning ->
                inlineAuthOpen = false
                Toast.makeText(
                    context,
                    warning ?: "Token saved! Tap 'Build New APK' to try again.",
                    Toast.LENGTH_LONG
                ).show()
                scope.launch { load() }
            },
            onDisconnected = {
                inlineAuthOpen = false
                Toast.makeText(context, "Signed out of GitHub", Toast.LENGTH_SHORT).show()
            }
        )
    }

    pendingAction?.let { action ->
        val actionLabel = when (action.second) {
            "cancel" -> "stop"
            "rerun_failed" -> "retry failed steps for"
            else -> "rebuild"
        }
        AlertDialog(
            onDismissRequest = { pendingAction = null },
            title = { Text("Confirm") },
            text = { Text("Do you want to $actionLabel build #${action.first}?") },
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
                            Toast.makeText(
                                context,
                                if (response.isSuccessful) "Request sent to GitHub." else "GitHub rejected action (HTTP ${response.code()}).",
                                Toast.LENGTH_SHORT
                            ).show()
                            if (response.isSuccessful) load()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (t: Throwable) {
                            error = t.message ?: "Action failed"
                        }
                    }
                }) { Text("Yes") }
            },
            dismissButton = { TextButton(onClick = { pendingAction = null }) { Text("Cancel") } }
        )
    }

    selectedPr?.let { pr ->
        AlertDialog(
            onDismissRequest = { if (!prActionLoading) selectedPr = null },
            title = { Text("Pull Request #${pr.number}") },
            text = {
                Column(
                    Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(pr.title, style = MaterialTheme.typography.titleMedium)
                    Text("State: ${pr.state} · ${if (pr.draft) "Draft" else "Ready"}")
                    Text("${pr.commits} commits · ${pr.changed_files} files · +${pr.additions} / -${pr.deletions}")
                    if (prActionLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    prActionError?.let { msg ->
                        Text(msg, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        if (msg.contains("401") || msg.contains("403") || msg.contains("token", ignoreCase = true)) {
                            OutlinedButton(onClick = { selectedPr = null; inlineAuthOpen = true }, modifier = Modifier.fillMaxWidth()) {
                                Text("Update GitHub Token")
                            }
                        }
                    }
                    if (pr.state == "open" && !pr.draft) {
                        val prSummary = pullRequests.firstOrNull { it.number == pr.number }
                        val prHeadRef = prSummary?.head?.ref
                        val mergeableLabel = when (pr.mergeable) {
                            true -> "Clean — no merge conflicts"
                            false -> "Merge conflicts detected!"
                            null -> "Checking merge status (${pr.mergeable_state ?: "pending"})"
                        }
                        var deletePrBranchAfterMerge by remember(pr.number) {
                            mutableStateOf(prHeadRef != null && prHeadRef != defaultBranch)
                        }
                        HorizontalDivider()
                        Text("Merge Pull Request", style = MaterialTheme.typography.titleSmall)
                        Text(
                            mergeableLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (pr.mergeable == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("merge" to "Merge", "squash" to "Squash", "rebase" to "Rebase").forEach { (method, label) ->
                                FilterChip(
                                    selected = prMergeMethod == method,
                                    onClick = { if (!prActionLoading) prMergeMethod = method },
                                    label = { Text(label) }
                                )
                            }
                        }
                        if (prHeadRef != null && prHeadRef != defaultBranch) {
                            Row(
                                Modifier.fillMaxWidth().clickable { if (!prActionLoading) deletePrBranchAfterMerge = !deletePrBranchAfterMerge },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = deletePrBranchAfterMerge,
                                    onCheckedChange = { if (!prActionLoading) deletePrBranchAfterMerge = it }
                                )
                                Text("Delete branch '$prHeadRef' after merge", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        OutlinedButton(
                            enabled = !prActionLoading,
                            onClick = {
                                scope.launch {
                                    prActionLoading = true
                                    prActionError = null
                                    try {
                                        val api = GitHubApiFactory.create(TokenStore(context).getToken())
                                        val resp = api.updatePullRequestBranch(parts[0], parts[1], pr.number)
                                        if (resp.isSuccessful) {
                                            Toast.makeText(context, "Pull request branch updated from base!", Toast.LENGTH_SHORT).show()
                                            selectedPr = api.pullRequestDetail(parts[0], parts[1], pr.number)
                                        } else {
                                            val err = withContext(Dispatchers.IO) { resp.errorBody()?.string() }
                                            prActionError = githubWorkflowHttpError("updating pull request branch", resp.code(), err)
                                        }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (t: Throwable) {
                                        prActionError = t.message ?: "Unable to update branch"
                                    } finally {
                                        prActionLoading = false
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Update PR Branch with Latest Base") }
                        Button(
                            enabled = !prActionLoading,
                            onClick = {
                                scope.launch {
                                    prActionLoading = true
                                    try {
                                        prActionError = null
                                        val api = GitHubApiFactory.create(TokenStore(context).getToken())
                                        val resp = api.mergePullRequest(
                                            parts[0], parts[1], pr.number,
                                            MergePullRequestRequest(merge_method = prMergeMethod)
                                        )
                                        if (resp.isSuccessful && resp.body()?.merged == true) {
                                            if (deletePrBranchAfterMerge && prHeadRef != null && prHeadRef != defaultBranch) {
                                                val del = runCatching {
                                                    api.deleteBranch(parts[0], parts[1], Uri.encode(prHeadRef, "/"))
                                                }.getOrNull()
                                                if (del?.isSuccessful == true) {
                                                    branches = branches.filterNot { it.name == prHeadRef }
                                                }
                                            }
                                            Toast.makeText(context, "Pull request #${pr.number} merged!", Toast.LENGTH_LONG).show()
                                            selectedPr = pr.copy(state = "closed")
                                            pullRequests = pullRequests.map {
                                                if (it.number == pr.number) it.copy(state = "closed") else it
                                            }
                                            scope.launch { load() }
                                        } else {
                                            val err = withContext(Dispatchers.IO) { resp.errorBody()?.string() }
                                            prActionError = githubWorkflowHttpError("merging pull request", resp.code(), err)
                                        }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (t: Throwable) {
                                        prActionError = t.message ?: "Unable to merge pull request"
                                    } finally {
                                        prActionLoading = false
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Merge (${prMergeMethod.replaceFirstChar { it.uppercase() }})") }
                    }
                    HorizontalDivider()
                    Text(pr.body?.takeIf { it.isNotBlank() } ?: "No description provided.", style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider()
                    Text("Reviews (${prReviews.size})", style = MaterialTheme.typography.titleSmall)
                    if (prReviews.isEmpty()) Text("No reviews yet.", style = MaterialTheme.typography.bodySmall)
                    prReviews.take(10).forEach { review ->
                        Text("${review.user?.login ?: "Reviewer"} · ${review.state ?: "COMMENTED"}", style = MaterialTheme.typography.labelMedium)
                        review.body?.takeIf { it.isNotBlank() }?.let { Text(it.take(500), style = MaterialTheme.typography.bodySmall) }
                    }
                    HorizontalDivider()
                    Text("Comments (${prComments.size})", style = MaterialTheme.typography.titleSmall)
                    if (prComments.isEmpty()) Text("No comments yet.", style = MaterialTheme.typography.bodySmall)
                    prComments.take(15).forEach { comment ->
                        Text(comment.user?.login ?: "Comment", style = MaterialTheme.typography.labelMedium)
                        Text(comment.body.orEmpty().take(1000), style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedTextField(
                        value = prCommentText,
                        onValueChange = { prCommentText = it },
                        label = { Text("Add a comment") },
                        minLines = 2,
                        enabled = !prActionLoading,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        enabled = !prActionLoading && prCommentText.isNotBlank(),
                        onClick = {
                            scope.launch {
                                prActionLoading = true
                                prActionError = null
                                try {
                                    val comment = GitHubApiFactory.create(TokenStore(context).getToken())
                                        .createIssueComment(parts[0], parts[1], pr.number, mapOf("body" to prCommentText.trim()))
                                    prComments = prComments + comment
                                    prCommentText = ""
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (t: Throwable) {
                                    prActionError = t.message ?: "Unable to post PR comment"
                                } finally {
                                    prActionLoading = false
                                }
                            }
                        }
                    ) { Text("Post Comment") }
                    HorizontalDivider()
                    Text("Changed Files (${prFiles.size})", style = MaterialTheme.typography.titleSmall)
                    prFiles.take(20).forEach { file ->
                        Text(file.filename, style = MaterialTheme.typography.bodySmall)
                        Text("${file.status ?: "changed"} · +${file.additions} / -${file.deletions}", style = MaterialTheme.typography.labelSmall)
                        file.patch?.let { Text(it.take(700), style = MaterialTheme.typography.bodySmall) }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(enabled = !prActionLoading, onClick = {
                        scope.launch {
                            prActionLoading = true
                            prActionError = null
                            try {
                                val nextState = if (pr.state == "open") "closed" else "open"
                                val updated = GitHubApiFactory.create(TokenStore(context).getToken())
                                    .updatePullRequest(parts[0], parts[1], pr.number, mapOf("state" to nextState))
                                selectedPr = updated
                                pullRequests = pullRequests.map {
                                    if (it.number == pr.number) it.copy(state = updated.state) else it
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (t: Throwable) {
                                prActionError = t.message ?: "Unable to update pull request"
                            } finally {
                                prActionLoading = false
                            }
                        }
                    }) { Text(if (pr.state == "open") "Close PR" else "Reopen PR") }
                    TextButton(onClick = { pr.html_url?.let { openUrl(it) } }) { Text("GitHub") }
                }
            },
            dismissButton = { TextButton(enabled = !prActionLoading, onClick = { selectedPr = null }) { Text("Done") } }
        )
    }

    selectedIssue?.let { issue ->
        AlertDialog(
            onDismissRequest = { if (!issueManageLoading) selectedIssue = null },
            title = { Text("Issue #${issue.number}") },
            text = {
                Column(
                    Modifier.heightIn(max = 540.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(issueEditTitle, { issueEditTitle = it }, label = { Text("Title") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(issueEditBody, { issueEditBody = it }, label = { Text("Description") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                    issueActionError?.let { msg ->
                        Text(msg, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        if (msg.contains("401") || msg.contains("403") || msg.contains("token", ignoreCase = true)) {
                            OutlinedButton(onClick = { selectedIssue = null; inlineAuthOpen = true }, modifier = Modifier.fillMaxWidth()) {
                                Text("Update GitHub Token")
                            }
                        }
                    }
                    Button(enabled = !issueManageLoading && issueEditTitle.isNotBlank(), onClick = {
                        scope.launch {
                            issueManageLoading = true
                            issueActionError = null
                            try {
                                val updated = GitHubApiFactory.create(TokenStore(context).getToken())
                                    .updateIssue(
                                        parts[0], parts[1], issue.number,
                                        mapOf("title" to issueEditTitle.trim(), "body" to issueEditBody)
                                    )
                                issues = issues.map { if (it.number == issue.number) updated else it }
                                selectedIssue = updated
                                Toast.makeText(context, "Issue updated", Toast.LENGTH_SHORT).show()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Throwable) {
                                issueActionError = failure.message ?: "Unable to update issue"
                            } finally {
                                issueManageLoading = false
                            }
                        }
                    }) { Text("Save Changes") }
                    HorizontalDivider()
                    Text("Comments (${issueComments.size})", style = MaterialTheme.typography.titleSmall)
                    if (issueManageLoading && issueComments.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                    issueComments.take(15).forEach { comment ->
                        Text(comment.user?.login ?: "Comment", style = MaterialTheme.typography.labelMedium)
                        Text(comment.body.orEmpty().take(1200), style = MaterialTheme.typography.bodySmall)
                        HorizontalDivider()
                    }
                    OutlinedTextField(issueCommentText, { issueCommentText = it }, label = { Text("Write a comment") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(enabled = !issueManageLoading && issueCommentText.isNotBlank(), onClick = {
                        scope.launch {
                            issueManageLoading = true
                            issueActionError = null
                            try {
                                val comment = GitHubApiFactory.create(TokenStore(context).getToken())
                                    .createIssueComment(parts[0], parts[1], issue.number, mapOf("body" to issueCommentText.trim()))
                                issueComments = issueComments + comment
                                issueCommentText = ""
                                issues = issues.map { if (it.number == issue.number) it.copy(comments = it.comments + 1) else it }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Throwable) {
                                issueActionError = failure.message ?: "Unable to post comment"
                            } finally {
                                issueManageLoading = false
                            }
                        }
                    }) { Text("Post Comment") }
                    if (issueManageLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(enabled = !issueManageLoading, onClick = {
                    scope.launch {
                        issueManageLoading = true
                        issueActionError = null
                        try {
                            val nextState = if (issue.state == "open") "closed" else "open"
                            val updated = GitHubApiFactory.create(TokenStore(context).getToken())
                                .updateIssue(parts[0], parts[1], issue.number, mapOf("state" to nextState))
                            issues = issues.map { if (it.number == issue.number) updated else it }
                            selectedIssue = updated
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            issueActionError = failure.message ?: "Unable to update issue"
                        } finally {
                            issueManageLoading = false
                        }
                    }
                }) { Text(if (issue.state == "open") "Close Issue" else "Reopen Issue") }
            },
            dismissButton = { TextButton(enabled = !issueManageLoading, onClick = { selectedIssue = null }) { Text("Done") } }
        )
    }

    if (createIssueDialog) AlertDialog(
        onDismissRequest = { if (!issueSubmitting) createIssueDialog = false },
        title = { Text("New Issue") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = newIssueTitle, onValueChange = { newIssueTitle = it }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = newIssueBody, onValueChange = { newIssueBody = it }, label = { Text("Details") }, minLines = 3, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(enabled = newIssueTitle.isNotBlank() && !issueSubmitting, onClick = {
                scope.launch {
                    issueSubmitting = true
                    try {
                        val api = GitHubApiFactory.create(runCatching { TokenStore(context).getToken() }.getOrNull())
                        val created = api.createIssue(parts[0], parts[1], CreateIssueRequest(newIssueTitle.trim(), newIssueBody.trim()))
                        issues = listOf(IssueInfo(created.number, created.title, "open", created.html_url, null, 0, null, null)) + issues
                        newIssueTitle = ""; newIssueBody = ""; createIssueDialog = false
                        Toast.makeText(context, "Issue #${created.number} created", Toast.LENGTH_LONG).show()
                        created.html_url?.let { openUrl(it) }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (t: Throwable) {
                        error = when (t) {
                            is retrofit2.HttpException -> "Could not create issue (HTTP ${t.code()})."
                            else -> t.message ?: "Unable to create issue"
                        }
                    } finally {
                        issueSubmitting = false
                    }
                }
            }) { Text(if (issueSubmitting) "Creating…" else "Create") }
        },
        dismissButton = { TextButton(enabled = !issueSubmitting, onClick = { createIssueDialog = false }) { Text("Cancel") } }
    )

    if (logContent != null) AlertDialog(
        onDismissRequest = { logContent = null; logTitle = null },
        title = { Text(logTitle ?: "Build Log") },
        text = {
            Text(
                logContent.orEmpty(),
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodySmall
            )
        },
        confirmButton = { TextButton(onClick = { logContent = null; logTitle = null }) { Text("Close") } }
    )

    if (comparePicker) AlertDialog(
        onDismissRequest = { comparePicker = false },
        title = { Text("Compare with Branch") },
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
                                compareResult = api.compareBranches(
                                    parts[0], parts[1],
                                    Uri.encode(branch, "/"),
                                    Uri.encode(candidate.name, "/")
                                )
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (t: Throwable) {
                                error = t.message ?: "Unable to compare branches"
                            } finally {
                                loading = false
                            }
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(candidate.name) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { comparePicker = false }) { Text("Close") } }
    )

    if (branchPicker) AlertDialog(
        onDismissRequest = { branchPicker = false },
        title = { Text("Switch Branch") },
        text = {
            LazyColumn {
                items(branches, key = { it.name }) { item ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = {
                                branch = item.name
                                prefs.edit().putString("branch:$repository", branch).apply()
                                compareBranch = null; compareResult = null
                                expandedRun = null; jobs = emptyList(); artifacts = emptyList()
                                branchPicker = false
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                if (item.name == branch) "✓  ${item.name}" else item.name,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (item.name != defaultBranch) {
                            IconButton(
                                onClick = { branchToDelete = item.name },
                                modifier = Modifier.size(34.dp)
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = "Delete ${item.name}",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
                if (hasMoreBranches) item {
                    TextButton(
                        enabled = loadingMore == null,
                        onClick = { scope.launch { loadNextPage("branches") } },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (loadingMore == "branches") "Loading…" else "Load more branches")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { branchPicker = false }) { Text("Close") } }
    )

    branchToDelete?.let { targetBranch ->
        AlertDialog(
            onDismissRequest = { if (!branchDeleteLoading) branchToDelete = null },
            title = { Text("Delete branch '$targetBranch'?") },
            text = { Text("This permanently deletes '$targetBranch' from $repository on GitHub.") },
            confirmButton = {
                TextButton(enabled = !branchDeleteLoading, onClick = {
                    branchDeleteLoading = true
                    scope.launch {
                        try {
                            val response = GitHubApiFactory.create(TokenStore(context).getToken())
                                .deleteBranch(parts[0], parts[1], Uri.encode(targetBranch, "/"))
                            if (response.isSuccessful) {
                                branches = branches.filterNot { it.name == targetBranch }
                                if (branch == targetBranch) {
                                    branch = defaultBranch.ifBlank { "main" }
                                    prefs.edit().putString("branch:$repository", branch).apply()
                                }
                                Toast.makeText(context, "Deleted branch '$targetBranch'", Toast.LENGTH_SHORT).show()
                                branchToDelete = null
                            } else {
                                error = githubWorkflowHttpError("deleting branch", response.code(), response.errorBody()?.string())
                                branchToDelete = null
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (t: Throwable) {
                            error = t.message ?: "Unable to delete branch"
                            branchToDelete = null
                        } finally {
                            branchDeleteLoading = false
                        }
                    }
                }) { Text(if (branchDeleteLoading) "Deleting…" else "Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(enabled = !branchDeleteLoading, onClick = { branchToDelete = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun WorkspaceMetric(label: String, value: Int, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(
            Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(value.toString(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

private fun workflowBrowserUrl(repository: String, workflowPath: String): String {
    val fileName = workflowPath.substringAfterLast('/').ifBlank { workflowPath }
    return "https://github.com/${repository.trim('/')}/actions/workflows/${Uri.encode(fileName)}"
}
