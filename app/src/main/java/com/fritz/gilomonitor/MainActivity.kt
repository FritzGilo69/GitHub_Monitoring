package com.fritz.gilomonitor

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Shapes
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fritz.gilomonitor.data.GitMonDatabase
import com.fritz.gilomonitor.data.RepositoryStore
import com.fritz.gilomonitor.github.ArtifactDownloader
import com.fritz.gilomonitor.github.GitHubApiFactory
import com.fritz.gilomonitor.github.LocalRepoCopy
import com.fritz.gilomonitor.github.RepoAppIconFetcher
import com.fritz.gilomonitor.github.UpdateRepositoryRequest
import com.fritz.gilomonitor.github.UserRepositoryInfo
import com.fritz.gilomonitor.github.githubWorkflowHttpError
import com.fritz.gilomonitor.security.TokenStore
import com.fritz.gilomonitor.sync.SyncScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var selectedRepository by rememberSaveable { mutableStateOf<String?>(null) }
            var selectedInitialPullMergeTab by remember { mutableStateOf<Int?>(null) }
            var settingsOpen by rememberSaveable { mutableStateOf(false) }
            var themeMode by remember { mutableStateOf(GitMonUiPreferences.loadTheme(this@MainActivity)) }
            var compactLayout by remember { mutableStateOf(GitMonUiPreferences.loadCompact(this@MainActivity)) }
            BackHandler(enabled = settingsOpen || selectedRepository != null) {
                if (settingsOpen) {
                    settingsOpen = false
                } else {
                    selectedInitialPullMergeTab = null
                    selectedRepository = null
                }
            }
            GitMonTheme(themeMode = themeMode, compactLayout = compactLayout) {
                when {
                    settingsOpen -> SettingsScreen(
                        themeMode = themeMode,
                        compactLayout = compactLayout,
                        onThemeModeChange = { mode ->
                            themeMode = mode
                            GitMonUiPreferences.saveTheme(this@MainActivity, mode)
                        },
                        onCompactLayoutChange = { enabled ->
                            compactLayout = enabled
                            GitMonUiPreferences.saveCompact(this@MainActivity, enabled)
                        },
                        onBack = { settingsOpen = false }
                    )
                    selectedRepository == null -> Dashboard(
                        onRepositoryClick = {
                            selectedInitialPullMergeTab = null
                            selectedRepository = it
                        },
                        onPullMergeClick = { repoName, tab ->
                            selectedInitialPullMergeTab = tab
                            selectedRepository = repoName
                        },
                        onSettings = { settingsOpen = true }
                    )
                    else -> RepositoryDetailScreen(
                        repository = selectedRepository!!,
                        onBack = {
                            selectedInitialPullMergeTab = null
                            selectedRepository = null
                        },
                        onSettings = { settingsOpen = true },
                        onOpenRepository = {
                            selectedInitialPullMergeTab = null
                            selectedRepository = it
                        },
                        initialPullMergeTab = selectedInitialPullMergeTab
                    )
                }
            }
        }
    }
}

@Composable
private fun GitMonTheme(
    themeMode: GitMonThemeMode,
    compactLayout: Boolean,
    content: @Composable () -> Unit
) {
    val darkColors = darkColorScheme(
        primary = Color(0xFF63D6B2),
        onPrimary = Color(0xFF062B23),
        secondary = Color(0xFF9DB7FF),
        background = Color(0xFF0B1018),
        surface = Color(0xFF121B27),
        surfaceVariant = Color(0xFF1B2938),
        onSurface = Color(0xFFE7EEF7),
        onSurfaceVariant = Color(0xFFA2B1C2),
        error = Color(0xFFFF7B82),
        outline = Color(0xFF344457)
    )
    val lightColors = lightColorScheme(
        primary = Color(0xFF006B58),
        onPrimary = Color.White,
        primaryContainer = Color(0xFF9CF2D8),
        onPrimaryContainer = Color(0xFF002019),
        secondary = Color(0xFF4C5F90),
        background = Color(0xFFF7FAF8),
        surface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFFE0E8E4),
        onSurface = Color(0xFF18201D),
        onSurfaceVariant = Color(0xFF56615C),
        error = Color(0xFFBA1A1A),
        outline = Color(0xFF737D78)
    )
    val darkTheme = when (themeMode) {
        GitMonThemeMode.SYSTEM -> isSystemInDarkTheme()
        GitMonThemeMode.LIGHT -> false
        GitMonThemeMode.DARK -> true
    }
    val baseTypography = Typography()
    val typography = baseTypography.copy(
        headlineMedium = baseTypography.headlineMedium.copy(
            fontSize = if (compactLayout) 22.sp else 26.sp,
            lineHeight = if (compactLayout) 28.sp else 32.sp
        ),
        headlineSmall = baseTypography.headlineSmall.copy(
            fontSize = if (compactLayout) 19.sp else 22.sp,
            lineHeight = if (compactLayout) 24.sp else 28.sp
        ),
        titleLarge = baseTypography.titleLarge.copy(fontSize = if (compactLayout) 18.sp else 21.sp),
        titleMedium = baseTypography.titleMedium.copy(fontSize = if (compactLayout) 15.sp else 16.sp),
        bodyLarge = baseTypography.bodyLarge.copy(fontSize = if (compactLayout) 14.sp else 16.sp),
        bodyMedium = baseTypography.bodyMedium.copy(fontSize = if (compactLayout) 13.sp else 14.sp),
        bodySmall = baseTypography.bodySmall.copy(fontSize = if (compactLayout) 12.sp else 13.sp),
        labelLarge = baseTypography.labelLarge.copy(fontSize = if (compactLayout) 12.sp else 14.sp),
        labelMedium = baseTypography.labelMedium.copy(fontSize = if (compactLayout) 11.sp else 12.sp),
        labelSmall = baseTypography.labelSmall.copy(fontSize = if (compactLayout) 10.sp else 11.sp)
    )
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalGitMonCompact provides compactLayout,
        LocalDensity provides Density(
            density = density.density,
            fontScale = density.fontScale * if (compactLayout) 0.94f else 1f
        )
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) darkColors else lightColors,
            typography = typography,
            shapes = Shapes(
                extraSmall = RoundedCornerShape(6.dp),
                small = RoundedCornerShape(if (compactLayout) 9.dp else 12.dp),
                medium = RoundedCornerShape(if (compactLayout) 12.dp else 16.dp),
                large = RoundedCornerShape(if (compactLayout) 16.dp else 20.dp),
                extraLarge = RoundedCornerShape(if (compactLayout) 20.dp else 26.dp)
            ),
            content = content
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Dashboard(
    onRepositoryClick: (String) -> Unit,
    onPullMergeClick: (String, Int) -> Unit,
    onSettings: () -> Unit
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val cache = remember { context.getSharedPreferences("gitmon_repositories", android.content.Context.MODE_PRIVATE) }
    var repositories by remember { mutableStateOf(RepositoryStore.all(context)) }
    var adding by remember { mutableStateOf(false) }
    var browseRepositories by remember { mutableStateOf(false) }
    var browseLoading by remember { mutableStateOf(false) }
    var browseError by remember { mutableStateOf<String?>(null) }
    var browsePage by remember { mutableIntStateOf(1) }
    var browseHasMore by remember { mutableStateOf(false) }
    var accountRepositories by remember { mutableStateOf<List<UserRepositoryInfo>>(emptyList()) }
    var repositorySearch by remember { mutableStateOf("") }
    var authOpen by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }
    var repositoryToRemove by remember { mutableStateOf<String?>(null) }
    val syncHistory by remember(context) {
        GitMonDatabase.get(context).syncHistoryDao().observeRecent(100)
    }.collectAsState(initial = emptyList())
    var input by remember { mutableStateOf("") }
    var connected by remember { mutableStateOf(runCatching { TokenStore(context).isConnected() }.getOrDefault(false)) }
    var message by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("All") }
    var refreshVersion by remember { mutableIntStateOf(0) }
    var downloadingRepoName by remember { mutableStateOf<String?>(null) }
    var localCopyViewer by remember { mutableStateOf<Triple<String, String, LocalRepoCopy>?>(null) }
    var visibilityTarget by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var visibilityBusy by remember { mutableStateOf(false) }
    val compactLayout = LocalGitMonCompact.current

    LaunchedEffect(repositories, connected) {
        val missing = repositories.filter { repoName ->
            val path = cache.getString("repo_icon_path:$repoName", null)
            path.isNullOrBlank() || !File(path).exists()
        }
        if (missing.isEmpty()) return@LaunchedEffect
        try {
            val savedToken = runCatching { TokenStore(context).getToken() }.getOrNull()
            val api = GitHubApiFactory.create(savedToken)
            for (repoName in missing) {
                val repoParts = repoName.split("/")
                if (repoParts.size != 2) continue
                val repoBranch = cache.getString("branch:$repoName", null) ?: runCatching {
                    api.repository(repoParts[0], repoParts[1]).also { info ->
                        cache.edit()
                            .putString("repo_visibility:$repoName", if (info.`private`) "Private" else "Public")
                            .putString("branch:$repoName", info.default_branch.ifBlank { "main" })
                            .apply()
                    }.default_branch
                }.getOrDefault("main")
                val localPath = cache.getString("local_repo_path:$repoName", null)
                val resolved = runCatching {
                    RepoAppIconFetcher.ensureRepoIcon(
                        context = context,
                        api = api,
                        owner = repoParts[0],
                        repo = repoParts[1],
                        branch = repoBranch,
                        localDirPath = localPath
                    )
                }.getOrNull()
                if (resolved != null) refreshVersion++
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
        }
    }

    LaunchedEffect(message) {
        message?.let {
            snackbarHostState.showSnackbar(it)
            message = null
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        message = if (granted) "Build alerts are enabled."
        else "Notifications are off. You can enable them in Android Settings."
    }

    DisposableEffect(cache) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "names") repositories = RepositoryStore.all(context)
            refreshVersion++
        }
        cache.registerOnSharedPreferenceChangeListener(listener)
        onDispose { cache.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    fun reload() {
        repositories = RepositoryStore.all(context)
        refreshVersion++
    }

    fun openMyGitHubRepositories() {
        browseRepositories = true
        browseLoading = true
        browseError = null
        browsePage = 1
        browseHasMore = false
        accountRepositories = emptyList()
        repositorySearch = ""
        scope.launch {
            try {
                val savedToken = TokenStore(context).getToken()
                    ?: throw IllegalStateException("Please connect your GitHub account first.")
                val firstPage = GitHubApiFactory.create(savedToken).userRepositories(perPage = 100, page = 1)
                accountRepositories = firstPage
                browseHasMore = firstPage.size == 100
                if (accountRepositories.isEmpty()) {
                    browseError = "No repositories are visible to this token."
                }
            } catch (failure: Throwable) {
                browseError = when (failure) {
                    is retrofit2.HttpException -> when (failure.code()) {
                        401 -> "GitHub rejected your token. Please reconnect your account."
                        403 -> "Token does not have permission to list repositories."
                        else -> "Unable to load repositories (HTTP ${failure.code()})."
                    }
                    else -> failure.message ?: "Unable to list GitHub repositories."
                }
            } finally {
                browseLoading = false
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                        ) {
                            Icon(
                                Icons.Default.AccountTree,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(8.dp).size(20.dp)
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text("GitMon", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Your GitHub Apps & Builds",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = {
                        SyncScheduler.refresh(context)
                        message = "Checking GitHub for updates…"
                    }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh all")
                    }
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { adding = true },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("Add Repo") },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            )
        }
    ) { padding ->
        val currentRefreshVersion = refreshVersion
        val runningCount = remember(repositories, currentRefreshVersion) {
            repositories.count { RepositoryStore.state(context, it) == "BUILDING" }
        }
        val failedCount = remember(repositories, currentRefreshVersion) {
            repositories.count { isProblemState(RepositoryStore.state(context, it)) }
        }
        val passedCount = remember(repositories, currentRefreshVersion) {
            repositories.count { RepositoryStore.state(context, it) == "PASSED" }
        }
        val visibleRepositories = remember(repositories, searchQuery, statusFilter, currentRefreshVersion) {
            repositories.filter { name ->
                val state = RepositoryStore.state(context, name)
                name.contains(searchQuery, ignoreCase = true) && when (statusFilter) {
                    "Building" -> state == "BUILDING"
                    "Failed" -> isProblemState(state)
                    "Passed" -> state == "PASSED"
                    else -> true
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(
                start = if (compactLayout) 12.dp else 16.dp,
                end = if (compactLayout) 12.dp else 16.dp,
                top = 8.dp,
                bottom = 96.dp
            ),
            verticalArrangement = Arrangement.spacedBy(if (compactLayout) 10.dp else 14.dp)
        ) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                if (connected) Icons.Default.CloudDone else Icons.Default.CloudOff,
                                contentDescription = null,
                                tint = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    if (connected) "Connected to GitHub" else "Not signed in to GitHub",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    if (connected) "Ready to view private repos and build APKs"
                                    else "Sign in to build APKs or view private repos",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (connected) {
                                TextButton(onClick = { authOpen = true }) { Text("Account") }
                            } else {
                                Button(onClick = { authOpen = true }) { Text("Sign In") }
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { historyOpen = true },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text(" Activity Log", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = {
                                    if (Build.VERSION.SDK_INT >= 33) {
                                        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                                            message = "Build alerts are already turned on."
                                        } else {
                                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                    } else {
                                        message = "Build alerts are enabled."
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Notifications, contentDescription = null, modifier = Modifier.size(16.dp))
                                Text(" Build Alerts", maxLines = 1)
                            }
                        }
                    }
                }
            }

            if (repositories.isNotEmpty()) {
                item {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text("Search your repositories…") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        shape = MaterialTheme.shapes.large,
                        colors = OutlinedTextFieldDefaults.colors(
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                            focusedContainerColor = MaterialTheme.colorScheme.surface
                        )
                    )
                }
                item {
                    val filters = listOf(
                        "All" to repositories.size,
                        "Passed" to passedCount,
                        "Failed" to failedCount,
                        "Building" to runningCount
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(filters, key = { it.first }) { (filter, count) ->
                            FilterChip(
                                selected = statusFilter == filter,
                                onClick = { statusFilter = filter },
                                label = { Text("$filter ($count)") },
                                shape = MaterialTheme.shapes.large
                            )
                        }
                    }
                }
            }

            if (repositories.isEmpty()) {
                item {
                    Surface(
                        Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.extraLarge,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                Icons.Default.AccountTree,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(42.dp)
                            )
                            Text("No repositories added yet", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Add a GitHub project to check its build status, build new APKs, and install updates right on your phone.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) {
                                Text("Add Repo by Name or Link")
                            }
                            if (connected) {
                                OutlinedButton(
                                    onClick = { openMyGitHubRepositories() },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Pick from My GitHub")
                                }
                            }
                        }
                    }
                }
            } else if (visibleRepositories.isEmpty()) {
                item {
                    Text(
                        "No repositories match \"$searchQuery\" under $statusFilter.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 20.dp)
                    )
                }
            } else {
                items(visibleRepositories, key = { it }) { name ->
                    val itemRefreshVersion = refreshVersion
                    val state = remember(name, itemRefreshVersion) { RepositoryStore.state(context, name) }
                    val branch = remember(name, itemRefreshVersion) { cache.getString("branch:$name", "main") ?: "main" }
                    val runName = remember(name, itemRefreshVersion) { cache.getString("run_name:$name", null) }
                    val url = remember(name, itemRefreshVersion) { cache.getString("run:$name", null) }
                    val failedJobCount = remember(name, itemRefreshVersion) { cache.getInt("job_failed_count:$name", 0) }
                    val artifactCount = remember(name, itemRefreshVersion) { cache.getInt("artifact_count:$name", 0) }
                    val commitMessage = remember(name, itemRefreshVersion) { cache.getString("run_message:$name", null) }
                    val notificationsEnabled = remember(name, itemRefreshVersion) { cache.getBoolean("notifications:$name", true) }
                    val monitorAllBranches = remember(name, itemRefreshVersion) { cache.getBoolean("monitor_all_branches:$name", false) }
                    val isAndroidRepo = remember(name, itemRefreshVersion) { cache.getBoolean("is_android:$name", false) }
                    val repoIconPath = remember(name, itemRefreshVersion) { cache.getString("repo_icon_path:$name", null) }
                    val repoVisibility = remember(name, itemRefreshVersion) { cache.getString("repo_visibility:$name", null) }
                    val localRepoPath = remember(name, itemRefreshVersion) { cache.getString("local_repo_path:$name", null) }
                    val localRepoFiles = remember(name, itemRefreshVersion) { cache.getInt("local_repo_files:$name", 0) }
                    val localRepoBranch = remember(name, itemRefreshVersion) { cache.getString("local_repo_branch:$name", branch) ?: branch }
                    val localRepoPulledAt = remember(name, itemRefreshVersion) { cache.getLong("local_repo_pulled_at:$name", 0L) }

                    val owner = name.substringBefore('/', "")
                    val shortName = name.substringAfter('/', name)
                    var menuExpanded by remember { mutableStateOf(false) }
                    var detailsExpanded by rememberSaveable(name, compactLayout) { mutableStateOf(!compactLayout) }

                    val summaryLine = buildString {
                        append(friendlyStatusUi(state).description)
                        if (failedJobCount > 0) append(" · $failedJobCount failed")
                        if (artifactCount > 0) append(" · $artifactCount downloadable file(s)")
                        if (!localRepoPath.isNullOrBlank() && localRepoFiles > 0) {
                            val pulledTime = formatEpochTimestamp(localRepoPulledAt)
                            append(" · Saved locally ($localRepoFiles files")
                            if (pulledTime != null) append(" · $pulledTime")
                            append(")")
                        }
                    }

                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable { onRepositoryClick(name) },
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                RepoIconBadge(isAndroid = isAndroidRepo, iconPath = repoIconPath, size = 38.dp)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        shortName,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val subLine = listOfNotNull(owner.takeIf { it.isNotBlank() }, repoVisibility, branch).joinToString(" · ")
                                    Text(
                                        subLine,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                StatusBadge(state)
                                IconButton(
                                    onClick = { detailsExpanded = !detailsExpanded },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        if (detailsExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = if (detailsExpanded) "Hide details for $shortName" else "Show details for $shortName"
                                    )
                                }
                                Box {
                                    IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Default.MoreVert, contentDescription = "More options for $shortName")
                                    }
                                    DropdownMenu(
                                        expanded = menuExpanded,
                                        onDismissRequest = { menuExpanded = false }
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Pull Updates (AI Sync)") },
                                            onClick = {
                                                menuExpanded = false
                                                onPullMergeClick(name, 0)
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Merge Branches / PR") },
                                            onClick = {
                                                menuExpanded = false
                                                onPullMergeClick(name, 1)
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    if (downloadingRepoName == name) "Downloading locally…"
                                                    else if (!localRepoPath.isNullOrBlank()) "Update Local Copy"
                                                    else "Download Repo Locally"
                                                )
                                            },
                                            onClick = {
                                                menuExpanded = false
                                                val repoParts = name.split("/")
                                                if (repoParts.size == 2 && downloadingRepoName == null) {
                                                    downloadingRepoName = name
                                                    message = "Downloading $shortName ($branch) locally…"
                                                    scope.launch {
                                                        try {
                                                            val savedToken = runCatching { TokenStore(context).getToken() }.getOrNull()
                                                            val preserveSet = if (!localRepoPath.isNullOrBlank() && File(localRepoPath).exists()) {
                                                                cache.getStringSet("local_edited_paths:$name", emptySet()).orEmpty()
                                                            } else emptySet()
                                                            val remoteSha = runCatching {
                                                                GitHubApiFactory.create(savedToken)
                                                                    .branchDetail(repoParts[0], repoParts[1], android.net.Uri.encode(branch, "/"))
                                                                    .commit?.sha
                                                            }.getOrNull()
                                                            val copy = ArtifactDownloader.downloadRepoLocally(
                                                                context, savedToken, repoParts[0], repoParts[1], branch, preserveSet
                                                            )
                                                            val editor = cache.edit()
                                                                .putString("local_repo_path:$name", copy.localDir.absolutePath)
                                                                .putInt("local_repo_files:$name", copy.fileCount)
                                                                .putString("local_repo_branch:$name", branch)
                                                                .putString("local_repo_zip_uri:$name", copy.zipUri.toString())
                                                                .putString("local_repo_zip_loc:$name", copy.zipLocation)
                                                                .putLong("local_repo_pulled_at:$name", System.currentTimeMillis())
                                                            if (!remoteSha.isNullOrBlank()) {
                                                                editor.putString("local_repo_sha:$name", remoteSha)
                                                            }
                                                            editor.apply()
                                                            refreshVersion++
                                                            localCopyViewer = Triple(name, branch, copy)
                                                        } catch (failure: Throwable) {
                                                            message = failure.message ?: "Unable to download repository locally"
                                                        } finally {
                                                            downloadingRepoName = null
                                                        }
                                                    }
                                                }
                                            }
                                        )
                                        if (!localRepoPath.isNullOrBlank() && java.io.File(localRepoPath).exists()) {
                                            DropdownMenuItem(
                                                text = { Text("Browse Local Copy ($localRepoFiles files)") },
                                                onClick = {
                                                    menuExpanded = false
                                                    val savedZipUri = cache.getString("local_repo_zip_uri:$name", null)
                                                        ?.let { runCatching { android.net.Uri.parse(it) }.getOrNull() }
                                                        ?: android.net.Uri.EMPTY
                                                    val savedZipLoc = cache.getString("local_repo_zip_loc:$name", null)
                                                        ?: "Downloads/GitMon/"
                                                    localCopyViewer = Triple(
                                                        name,
                                                        localRepoBranch,
                                                        LocalRepoCopy(
                                                            localDir = java.io.File(localRepoPath),
                                                            fileCount = localRepoFiles,
                                                            zipLocation = savedZipLoc,
                                                            zipUri = savedZipUri
                                                        )
                                                    )
                                                }
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = {
                                                Text(if (notificationsEnabled) "Build Alerts: ON" else "Build Alerts: OFF")
                                            },
                                            onClick = {
                                                cache.edit().putBoolean("notifications:$name", !notificationsEnabled).apply()
                                                refreshVersion++
                                                menuExpanded = false
                                                message = if (!notificationsEnabled) "Alerts turned on for $shortName"
                                                else "Alerts muted for $shortName"
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = {
                                                Text(if (monitorAllBranches) "Watching: All branches" else "Watching: $branch only")
                                            },
                                            onClick = {
                                                val next = !monitorAllBranches
                                                cache.edit().putBoolean("monitor_all_branches:$name", next).apply()
                                                SyncScheduler.refresh(context)
                                                refreshVersion++
                                                menuExpanded = false
                                                message = if (next) "Checking all branches for $shortName"
                                                else "Checking $branch only for $shortName"
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = {
                                                val currentlyPrivate = repoVisibility == "Private"
                                                Text(if (currentlyPrivate) "Make Repo Public" else "Make Repo Private")
                                            },
                                            onClick = {
                                                menuExpanded = false
                                                visibilityTarget = name to (repoVisibility != "Private")
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Remove Repo", color = MaterialTheme.colorScheme.error) },
                                            onClick = {
                                                menuExpanded = false
                                                repositoryToRemove = name
                                            }
                                        )
                                    }
                                }
                            }

                            if (detailsExpanded) {
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        runName?.let { "$it · $summaryLine" } ?: summaryLine,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    commitMessage?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { headline ->
                                        Text(
                                            "Last change: $headline",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Button(
                                        onClick = { onRepositoryClick(name) },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Open")
                                    }
                                    if (!url.isNullOrBlank()) {
                                        OutlinedButton(
                                            onClick = { runCatching { uriHandler.openUri(url) } },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("GitHub")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (historyOpen) AlertDialog(
        onDismissRequest = { historyOpen = false },
        title = { Text("Recent Activity") },
        text = {
            if (syncHistory.isEmpty()) {
                Text("No checks have run yet. Tap the Refresh button at the top to check your repos.")
            } else {
                LazyColumn(Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(syncHistory, key = { it.id }) { event ->
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(event.repository, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                                Text(
                                    friendlyStatusUi(event.status).label,
                                    color = statusTintColor(event.status),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            Text(event.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                DateFormat.getDateTimeInstance().format(Date(event.timestamp)),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { historyOpen = false }) { Text("Close") } }
    )

    repositoryToRemove?.let { name ->
        AlertDialog(
            onDismissRequest = { repositoryToRemove = null },
            title = { Text("Remove ${name.substringAfter('/', name)}?") },
            text = { Text("This removes $name from GitMon on your phone. Nothing on GitHub will be deleted.") },
            confirmButton = {
                TextButton(onClick = {
                    RepositoryStore.remove(context, name)
                    repositoryToRemove = null
                    reload()
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { repositoryToRemove = null }) { Text("Cancel") } }
        )
    }

    if (adding) AlertDialog(
        onDismissRequest = { adding = false },
        title = { Text("Add a Repository") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Paste a GitHub link or type owner/repo (for example: FritzGilo69/KeepAwake).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("owner/repo or GitHub URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (connected) {
                    OutlinedButton(
                        onClick = {
                            adding = false
                            openMyGitHubRepositories()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Or Pick from My GitHub") }
                } else {
                    Text(
                        "Tip: Sign in to GitHub first if you want to pick from your private repositories.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val normalized = RepositoryStore.normalize(input)
                val added = normalized != null && RepositoryStore.add(context, input)
                message = when {
                    normalized == null -> "Please enter a valid owner/repo or GitHub link."
                    added -> "$normalized added."
                    else -> "$normalized is already in your list."
                }
                if (added) {
                    reload()
                    SyncScheduler.refresh(context)
                    adding = false
                    input = ""
                }
            }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } }
    )

    if (browseRepositories) AlertDialog(
        onDismissRequest = { if (!browseLoading) browseRepositories = false },
        title = { Text("Pick a GitHub Repo") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = repositorySearch,
                    onValueChange = { repositorySearch = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Filter by name…") }
                )
                if (browseLoading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Loading your GitHub repositories…", style = MaterialTheme.typography.bodySmall)
                }
                browseError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                val filteredRepositories = accountRepositories.filter {
                    it.full_name.contains(repositorySearch, ignoreCase = true)
                }
                if (!browseLoading && filteredRepositories.isEmpty() && browseError == null) {
                    Text("No matching repositories found.", style = MaterialTheme.typography.bodySmall)
                }
                LazyColumn(
                    modifier = Modifier.heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(filteredRepositories, key = { it.full_name }) { repository ->
                        TextButton(
                            onClick = {
                                val added = RepositoryStore.add(context, repository.full_name)
                                cache.edit()
                                    .putString("repo_visibility:${repository.full_name}", if (repository.`private`) "Private" else "Public")
                                    .apply()
                                message = if (added) "${repository.full_name} added."
                                else "${repository.full_name} is already in your list."
                                if (added) {
                                    reload()
                                    SyncScheduler.refresh(context)
                                }
                                browseRepositories = false
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(repository.full_name)
                                Text(
                                    if (repository.`private`) "Private" else "Public",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    if (browseHasMore) item {
                        OutlinedButton(
                            enabled = !browseLoading,
                            onClick = {
                                browseLoading = true
                                browseError = null
                                scope.launch {
                                    try {
                                        val savedToken = TokenStore(context).getToken()
                                            ?: throw IllegalStateException("Please sign in again to load more.")
                                        val nextPage = browsePage + 1
                                        val next = GitHubApiFactory.create(savedToken)
                                            .userRepositories(perPage = 100, page = nextPage)
                                        accountRepositories = (accountRepositories + next).distinctBy { it.full_name }
                                        browsePage = nextPage
                                        browseHasMore = next.size == 100
                                    } catch (failure: Throwable) {
                                        browseError = if (failure is retrofit2.HttpException)
                                            "Unable to load page ${browsePage + 1} (HTTP ${failure.code()})."
                                        else failure.message ?: "Unable to load more repositories."
                                    } finally {
                                        browseLoading = false
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Load more") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { browseRepositories = false }) { Text("Close") } }
    )

    if (authOpen) {
        ConnectGitHubDialog(
            context = context,
            currentlyConnected = connected,
            onDismiss = { authOpen = false },
            onConnected = { warning ->
                connected = true
                authOpen = false
                SyncScheduler.refresh(context)
                message = warning ?: "Connected to GitHub! Checking your repos…"
            },
            onDisconnected = {
                connected = false
                authOpen = false
                message = "Signed out of GitHub."
            }
        )
    }

    localCopyViewer?.let { (repoName, repoBranch, copy) ->
        LocalRepoCopyDialog(
            context = context,
            repository = repoName,
            branch = repoBranch,
            localDirPath = copy.localDir.absolutePath,
            fileCount = copy.fileCount,
            zipLocation = copy.zipLocation,
            zipUri = copy.zipUri.takeIf { it != android.net.Uri.EMPTY },
            onDismiss = { localCopyViewer = null },
            onRefreshCopy = {
                localCopyViewer = null
                val repoParts = repoName.split("/")
                if (repoParts.size == 2 && downloadingRepoName == null) {
                    downloadingRepoName = repoName
                    message = "Updating local copy of $repoName…"
                    scope.launch {
                        try {
                            val savedToken = runCatching { TokenStore(context).getToken() }.getOrNull()
                            val preserveSet = cache.getStringSet("local_edited_paths:$repoName", emptySet()).orEmpty()
                            val remoteSha = runCatching {
                                GitHubApiFactory.create(savedToken)
                                    .branchDetail(repoParts[0], repoParts[1], android.net.Uri.encode(repoBranch, "/"))
                                    .commit?.sha
                            }.getOrNull()
                            val updated = ArtifactDownloader.downloadRepoLocally(
                                context, savedToken, repoParts[0], repoParts[1], repoBranch, preserveSet
                            )
                            val editor = cache.edit()
                                .putString("local_repo_path:$repoName", updated.localDir.absolutePath)
                                .putInt("local_repo_files:$repoName", updated.fileCount)
                                .putString("local_repo_branch:$repoName", repoBranch)
                                .putString("local_repo_zip_uri:$repoName", updated.zipUri.toString())
                                .putString("local_repo_zip_loc:$repoName", updated.zipLocation)
                                .putLong("local_repo_pulled_at:$repoName", System.currentTimeMillis())
                            if (!remoteSha.isNullOrBlank()) {
                                editor.putString("local_repo_sha:$repoName", remoteSha)
                            }
                            editor.apply()
                            refreshVersion++
                            localCopyViewer = Triple(repoName, repoBranch, updated)
                        } catch (failure: Throwable) {
                            message = failure.message ?: "Unable to update local copy"
                        } finally {
                            downloadingRepoName = null
                        }
                    }
                }
            },
            onDeleteCopy = {
                runCatching { copy.localDir.deleteRecursively() }
                cache.edit()
                    .remove("local_repo_path:$repoName")
                    .remove("local_repo_files:$repoName")
                    .remove("local_repo_branch:$repoName")
                    .remove("local_repo_zip_uri:$repoName")
                    .remove("local_repo_zip_loc:$repoName")
                    .remove("local_edited_paths:$repoName")
                    .remove("local_repo_sha:$repoName")
                    .remove("local_repo_pulled_at:$repoName")
                    .apply()
                localCopyViewer = null
                refreshVersion++
                message = "Deleted local copy of $repoName"
            },
            onPushedToBranch = { pushedBranch ->
                cache.edit().putString("branch:$repoName", pushedBranch).apply()
                refreshVersion++
                SyncScheduler.refresh(context)
            },
            onOpenPullMerge = {
                localCopyViewer = null
                onPullMergeClick(repoName, 0)
            },
            onNeedToken = {
                localCopyViewer = null
                authOpen = true
            }
        )
    }

    visibilityTarget?.let { (repoName, nextPrivate) ->
        AlertDialog(
            onDismissRequest = { if (!visibilityBusy) visibilityTarget = null },
            title = { Text(if (nextPrivate) "Make ${repoName.substringAfter('/', repoName)} private?" else "Make ${repoName.substringAfter('/', repoName)} public?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (nextPrivate) {
                            "Only you and collaborators will be able to see $repoName on GitHub."
                        } else {
                            "Anyone on the internet will be able to view $repoName on GitHub."
                        }
                    )
                    if (visibilityBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(
                    enabled = !visibilityBusy,
                    onClick = {
                        val repoParts = repoName.split("/")
                        if (repoParts.size != 2) {
                            visibilityTarget = null
                            return@Button
                        }
                        visibilityBusy = true
                        scope.launch {
                            try {
                                val savedToken = TokenStore(context).getToken()
                                    ?: throw IllegalStateException("Please sign in to GitHub first.")
                                val response = GitHubApiFactory.create(savedToken)
                                    .updateRepository(repoParts[0], repoParts[1], UpdateRepositoryRequest(`private` = nextPrivate))
                                val errBody = withContext(Dispatchers.IO) {
                                    if (!response.isSuccessful) response.errorBody()?.string() else null
                                }
                                if (!response.isSuccessful) {
                                    message = githubWorkflowHttpError("changing repository visibility", response.code(), errBody)
                                    visibilityTarget = null
                                    return@launch
                                }
                                val updated = response.body()
                                val actualPrivate = updated?.`private` ?: nextPrivate
                                cache.edit()
                                    .putString("repo_visibility:$repoName", if (actualPrivate) "Private" else "Public")
                                    .apply()
                                refreshVersion++
                                visibilityTarget = null
                                message = if (actualPrivate) "$repoName is now Private." else "$repoName is now Public."
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Throwable) {
                                visibilityTarget = null
                                message = failure.message ?: "Unable to change repository visibility"
                            } finally {
                                visibilityBusy = false
                            }
                        }
                    }
                ) { Text(if (nextPrivate) "Make Private" else "Make Public") }
            },
            dismissButton = {
                TextButton(enabled = !visibilityBusy, onClick = { visibilityTarget = null }) { Text("Cancel") }
            }
        )
    }
}
