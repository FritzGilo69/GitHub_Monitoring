package com.fritz.gilomonitor

import android.os.Bundle
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import kotlinx.coroutines.launch
import com.fritz.gilomonitor.github.GitHubApiFactory
import com.fritz.gilomonitor.github.UserRepositoryInfo
import com.fritz.gilomonitor.github.inspectGitHubToken
import com.fritz.gilomonitor.data.RepositoryStore
import com.fritz.gilomonitor.data.GitMonDatabase
import com.fritz.gilomonitor.security.TokenStore
import com.fritz.gilomonitor.sync.SyncScheduler

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var selectedRepository by remember { mutableStateOf<String?>(null) }
            var settingsOpen by remember { mutableStateOf(false) }
            var themeMode by remember { mutableStateOf(GitMonUiPreferences.loadTheme(this@MainActivity)) }
            var compactLayout by remember { mutableStateOf(GitMonUiPreferences.loadCompact(this@MainActivity)) }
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
                        onRepositoryClick = { selectedRepository = it },
                        onSettings = { settingsOpen = true }
                    )
                    else -> RepositoryDetailScreen(
                        repository = selectedRepository!!,
                        onBack = { selectedRepository = null },
                        onSettings = { settingsOpen = true }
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
        primary = androidx.compose.ui.graphics.Color(0xFF63D6B2),
        onPrimary = androidx.compose.ui.graphics.Color(0xFF062B23),
        secondary = androidx.compose.ui.graphics.Color(0xFF9DB7FF),
        background = androidx.compose.ui.graphics.Color(0xFF0B1018),
        surface = androidx.compose.ui.graphics.Color(0xFF121B27),
        surfaceVariant = androidx.compose.ui.graphics.Color(0xFF1B2938),
        onSurface = androidx.compose.ui.graphics.Color(0xFFE7EEF7),
        onSurfaceVariant = androidx.compose.ui.graphics.Color(0xFFA2B1C2),
        error = androidx.compose.ui.graphics.Color(0xFFFF7B82),
        outline = androidx.compose.ui.graphics.Color(0xFF344457)
    )
    val lightColors = lightColorScheme(
        primary = androidx.compose.ui.graphics.Color(0xFF006B58),
        onPrimary = androidx.compose.ui.graphics.Color.White,
        primaryContainer = androidx.compose.ui.graphics.Color(0xFF9CF2D8),
        onPrimaryContainer = androidx.compose.ui.graphics.Color(0xFF002019),
        secondary = androidx.compose.ui.graphics.Color(0xFF4C5F90),
        background = androidx.compose.ui.graphics.Color(0xFFF7FAF8),
        surface = androidx.compose.ui.graphics.Color(0xFFFFFFFF),
        surfaceVariant = androidx.compose.ui.graphics.Color(0xFFE0E8E4),
        onSurface = androidx.compose.ui.graphics.Color(0xFF18201D),
        onSurfaceVariant = androidx.compose.ui.graphics.Color(0xFF56615C),
        error = androidx.compose.ui.graphics.Color(0xFFBA1A1A),
        outline = androidx.compose.ui.graphics.Color(0xFF737D78)
    )
    val darkTheme = when (themeMode) {
        GitMonThemeMode.SYSTEM -> isSystemInDarkTheme()
        GitMonThemeMode.LIGHT -> false
        GitMonThemeMode.DARK -> true
    }
    val baseTypography = Typography()
    val typography = baseTypography.copy(
        headlineMedium = baseTypography.headlineMedium.copy(
            fontSize = if (compactLayout) 23.sp else 28.sp,
            lineHeight = if (compactLayout) 28.sp else 34.sp
        ),
        headlineSmall = baseTypography.headlineSmall.copy(
            fontSize = if (compactLayout) 20.sp else 24.sp,
            lineHeight = if (compactLayout) 24.sp else 30.sp
        ),
        titleLarge = baseTypography.titleLarge.copy(fontSize = if (compactLayout) 19.sp else 22.sp),
        titleMedium = baseTypography.titleMedium.copy(fontSize = if (compactLayout) 15.sp else 16.sp),
        bodyLarge = baseTypography.bodyLarge.copy(fontSize = if (compactLayout) 14.sp else 16.sp),
        bodyMedium = baseTypography.bodyMedium.copy(fontSize = if (compactLayout) 13.sp else 14.sp),
        bodySmall = baseTypography.bodySmall.copy(fontSize = if (compactLayout) 11.sp else 12.sp),
        labelLarge = baseTypography.labelLarge.copy(fontSize = if (compactLayout) 12.sp else 14.sp),
        labelMedium = baseTypography.labelMedium.copy(fontSize = if (compactLayout) 11.sp else 12.sp),
        labelSmall = baseTypography.labelSmall.copy(fontSize = if (compactLayout) 10.sp else 11.sp)
    )
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalGitMonCompact provides compactLayout,
        LocalDensity provides androidx.compose.ui.unit.Density(
            density = density.density,
            fontScale = density.fontScale * if (compactLayout) 0.92f else 1f
        )
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) darkColors else lightColors,
            typography = typography,
            shapes = Shapes(
                extraSmall = RoundedCornerShape(6.dp),
                small = RoundedCornerShape(if (compactLayout) 9.dp else 12.dp),
                medium = RoundedCornerShape(if (compactLayout) 12.dp else 16.dp),
                large = RoundedCornerShape(if (compactLayout) 16.dp else 22.dp),
                extraLarge = RoundedCornerShape(if (compactLayout) 20.dp else 28.dp)
            ),
            content = content
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Dashboard(onRepositoryClick: (String) -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val cache = context.getSharedPreferences("gitmon_repositories", android.content.Context.MODE_PRIVATE)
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
    val syncHistory by remember(context) { GitMonDatabase.get(context).syncHistoryDao().observeRecent(100) }.collectAsState(initial = emptyList())
    var input by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var connected by remember { mutableStateOf(runCatching { TokenStore(context).isConnected() }.getOrDefault(false)) }
    var message by remember { mutableStateOf<String?>(null) }
    var validatingAuth by remember { mutableStateOf(false) }
    var authDiagnostic by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("All") }
    var refreshVersion by remember { mutableIntStateOf(0) }
    val compactLayout = LocalGitMonCompact.current
    LaunchedEffect(message) {
        message?.let {
            snackbarHostState.showSnackbar(it)
            message = null
        }
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        message = if (granted) "Build failure and recovery notifications enabled."
            else "Notifications are disabled. Enable them in Android app settings to receive build alerts."
    }
    DisposableEffect(cache) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "names") repositories = RepositoryStore.all(context)
            refreshVersion++
        }
        cache.registerOnSharedPreferenceChangeListener(listener)
        onDispose { cache.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    fun reload() { repositories = RepositoryStore.all(context); refreshVersion++ }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)) {
                            Icon(Icons.Default.AccountTree, contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(9.dp).size(21.dp))
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text("GitMon", style = MaterialTheme.typography.titleLarge)
                            Text("DEVELOPER WORKSPACE", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { historyOpen = true }) { Icon(Icons.Default.History, contentDescription = "Sync history") }
                    IconButton(onClick = { authOpen = true }) { Icon(Icons.Default.Key, contentDescription = "GitHub authentication") }
                    IconButton(onClick = { SyncScheduler.refresh(context); message = "Sync queued" }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Synchronize now")
                    }
                    IconButton(onClick = {
                        if (Build.VERSION.SDK_INT >= 33) {
                            if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                                message = "Build notifications are already enabled."
                            } else notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else message = "Build notifications are enabled by Android system settings."
                    }) { Icon(Icons.Default.Notifications, contentDescription = "Notification settings") }
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, contentDescription = "Settings") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { adding = true }, icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("Add repository") }, containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary)
        }
    ) { padding ->
        val runningCount = repositories.count { RepositoryStore.state(context, it) == "BUILDING" }
        val failedCount = repositories.count { RepositoryStore.state(context, it) in setOf("FAILED", "OFFLINE", "SYNC_ERROR", "AUTH_REQUIRED", "PERMISSION_DENIED") }
        val passedCount = repositories.count { RepositoryStore.state(context, it) == "PASSED" }
        val visibleRepositories = repositories.filter { name ->
            val state = RepositoryStore.state(context, name)
            name.contains(searchQuery, ignoreCase = true) && when (statusFilter) {
                "Running" -> state == "BUILDING"
                "Failed" -> state in setOf("FAILED", "OFFLINE", "SYNC_ERROR", "AUTH_REQUIRED", "PERMISSION_DENIED")
                "Passed" -> state == "PASSED"
                else -> true
            }
        }
        Column(Modifier.fillMaxSize().padding(padding)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = if (compactLayout) 12.dp else 18.dp,
                    end = if (compactLayout) 12.dp else 18.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(if (compactLayout) 8.dp else 14.dp)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("Overview", style = MaterialTheme.typography.headlineMedium)
                        Text("Your repositories, workflows and build health in one place.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(if (connected) Icons.Default.CloudDone else Icons.Default.CloudOff,
                                    contentDescription = null,
                                    tint = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                                Column(Modifier.weight(1f)) {
                                    Text(if (connected) "GitHub connected" else "Public repository access",
                                        style = MaterialTheme.typography.titleSmall)
                                    Text(if (connected) "Private and public repositories available" else "Connect an account to monitor private repositories",
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick = { authOpen = true }) { Text(if (connected) "Manage" else "Connect") }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                MetricCard("Tracked", repositories.size.toString(), Modifier.weight(1f), MaterialTheme.colorScheme.onSurface)
                                MetricCard("Running", runningCount.toString(), Modifier.weight(1f), MaterialTheme.colorScheme.secondary)
                                MetricCard("Failed", failedCount.toString(), Modifier.weight(1f), MaterialTheme.colorScheme.error)
                                MetricCard("Passed", passedCount.toString(), Modifier.weight(1f), MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
                item {
                    Column {
                        Text("Repositories", style = MaterialTheme.typography.titleLarge)
                        Text("${visibleRepositories.size} of ${repositories.size} repositories",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item {
                    OutlinedTextField(
                        value = searchQuery, onValueChange = { searchQuery = it },
                        modifier = Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text("Search repositories") },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        shape = MaterialTheme.shapes.large,
                        colors = OutlinedTextFieldDefaults.colors(
                            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                            focusedContainerColor = MaterialTheme.colorScheme.surface
                        )
                    )
                }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(listOf("All", "Running", "Failed", "Passed")) { filter ->
                            FilterChip(selected = statusFilter == filter, onClick = { statusFilter = filter },
                                label = { Text(filter) }, shape = MaterialTheme.shapes.large)
                        }
                    }
                }
                if (repositories.isEmpty()) item {
                    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
                        color = MaterialTheme.colorScheme.surface, border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
                        Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Default.AccountTree, contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(42.dp))
                            Text("Start monitoring your code", style = MaterialTheme.typography.titleMedium)
                            Text("Add a GitHub repository to see workflow activity, build results, commits and artifacts.",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Button(onClick = { adding = true }) { Text("Add your first repository") }
                        }
                    }
                }
                else if (visibleRepositories.isEmpty()) item {
                    Text("No repositories match this filter.", color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp))
                }
                else items(visibleRepositories, key = { it }) { name ->
                    val state = RepositoryStore.state(context, name)
                    val branch = cache.getString("branch:$name", "main") ?: "main"
                    val runName = cache.getString("run_name:$name", null)
                    val sha = cache.getString("run_sha:$name", null)
                    val url = cache.getString("run:$name", null)
                    val jobCount = cache.getInt("job_count:$name", 0)
                    val failedJobCount = cache.getInt("job_failed_count:$name", 0)
                    val failedJobNames = cache.getString("job_failed_names:$name", "").orEmpty()
                    val artifactCount = cache.getInt("artifact_count:$name", 0)
                    val artifactNames = cache.getString("artifact_names:$name", "").orEmpty()
                    val commitMessage = cache.getString("run_message:$name", null)
                    val statusColor = when (state) {
                        "FAILED", "OFFLINE", "SYNC_ERROR" -> MaterialTheme.colorScheme.error
                        "PASSED" -> MaterialTheme.colorScheme.primary
                        "BUILDING" -> MaterialTheme.colorScheme.secondary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable { onRepositoryClick(name) },
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.surface,
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
                    ) {
                        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant) {
                                    Icon(Icons.Default.AccountTree, contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(9.dp).size(20.dp))
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(name, style = MaterialTheme.typography.titleMedium)
                                    Text("Branch  ·  $branch", style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Surface(shape = MaterialTheme.shapes.small, color = statusColor.copy(alpha = 0.13f)) {
                                    Row(Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Icon(when (state) {
                                            "PASSED" -> Icons.Default.CheckCircle
                                            "FAILED", "OFFLINE", "SYNC_ERROR" -> Icons.Default.ErrorOutline
                                            else -> Icons.Default.AccountTree
                                        }, contentDescription = null, tint = statusColor, modifier = Modifier.size(14.dp))
                                        Text(state.replace('_', ' '), style = MaterialTheme.typography.labelSmall, color = statusColor)
                                    }
                                }
                            }
                            if (!runName.isNullOrBlank() || !commitMessage.isNullOrBlank()) {
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    runName?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                                    commitMessage?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1)
                                    }
                                }
                            }
                            if (jobCount > 0 || artifactCount > 0) {
                                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (jobCount > 0) Text("$jobCount jobs · $failedJobCount failed",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (failedJobCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (artifactCount > 0) Text("$artifactCount artifacts",
                                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                            if (failedJobNames.isNotBlank()) Text(failedJobNames, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error, maxLines = 2)
                            if (artifactNames.isNotBlank()) Text(artifactNames, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (!sha.isNullOrBlank()) Text(sha.take(10), style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = { onRepositoryClick(name) }) { Text("Open repository") }
                                if (!url.isNullOrBlank()) TextButton(onClick = { uriHandler.openUri(url) }) { Text("Workflow") }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                        Switch(checked = cache.getBoolean("notifications:$name", true), onCheckedChange = { enabled ->
                                            cache.edit().putBoolean("notifications:$name", enabled).apply()
                                            refreshVersion++
                                        })
                                        Text("Alerts", style = MaterialTheme.typography.labelMedium)
                                    }
                                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                        Switch(checked = cache.getBoolean("monitor_all_branches:$name", false), onCheckedChange = { enabled ->
                                            cache.edit().putBoolean("monitor_all_branches:$name", enabled).apply()
                                            SyncScheduler.refresh(context)
                                            message = if (enabled) "Monitoring all discovered branches (up to 100)." else "Monitoring selected branch only."
                                            refreshVersion++
                                        })
                                        Text("All branches", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    TextButton(onClick = { repositoryToRemove = name }) { Text("Remove repository") }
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
        title = { Text("Sync history") },
        text = {
            if (syncHistory.isEmpty()) Text("No sync history yet. Run a sync to start recording repository health and API errors.")
            else LazyColumn(Modifier.heightIn(max = 440.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(syncHistory, key = { it.id }) { event ->
                    Column(Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(event.repository, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                            Text(event.status.replace('_', ' '), color = when (event.status) {
                                "FAILED", "OFFLINE", "SYNC_ERROR", "AUTH_REQUIRED", "PERMISSION_DENIED" -> MaterialTheme.colorScheme.error
                                "PASSED" -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }, style = MaterialTheme.typography.labelSmall)
                        }
                        Text(event.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(java.text.DateFormat.getDateTimeInstance().format(java.util.Date(event.timestamp)), style = MaterialTheme.typography.labelSmall)
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = { TextButton(onClick = { historyOpen = false }) { Text("Close") } }
    )
    repositoryToRemove?.let { name -> AlertDialog(
        onDismissRequest = { repositoryToRemove = null },
        title = { Text("Remove repository?") },
        text = { Text("Remove $name from GitMon and clear its locally cached monitoring data? This does not delete anything on GitHub.") },
        confirmButton = { TextButton(onClick = { RepositoryStore.remove(context, name); repositoryToRemove = null; reload() }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { repositoryToRemove = null }) { Text("Cancel") } }
    ) }
    if (adding) AlertDialog(
        onDismissRequest = { adding = false },
        title = { Text("Add repository") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text("owner/repository or GitHub URL") },
                    modifier = Modifier.fillMaxWidth()
                )
                if (connected) {
                    OutlinedButton(
                        onClick = {
                            adding = false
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
                                        ?: throw IllegalStateException("Connect GitHub with a token that has Metadata: read access first.")
                                    val firstPage = GitHubApiFactory.create(savedToken)
                                        .userRepositories(perPage = 100, page = 1)
                                    accountRepositories = firstPage
                                    browseHasMore = firstPage.size == 100
                                    if (accountRepositories.isEmpty()) {
                                        browseError = "No repositories are visible to this token. Check its repository access and Metadata: read permission."
                                    }
                                } catch (failure: Throwable) {
                                    browseError = when (failure) {
                                        is retrofit2.HttpException -> when (failure.code()) {
                                            401 -> "GitHub rejected the saved token. Reconnect with a valid token."
                                            403 -> "GitHub denied repository listing. Grant Metadata: read access and include the repositories you want to monitor."
                                            else -> "GitHub repository listing failed (HTTP ${failure.code()})."
                                        }
                                        else -> failure.message ?: "Unable to list GitHub repositories."
                                    }
                                } finally {
                                    browseLoading = false
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Browse my GitHub repositories") }
                } else {
                    Text("Connect a GitHub token to browse your repositories, or add a public repository by URL.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = { TextButton(onClick = {
            val normalized = RepositoryStore.normalize(input)
            val added = normalized != null && RepositoryStore.add(context, input)
            message = when {
                normalized == null -> "Enter owner/repository or a valid GitHub repository URL."
                added -> "Repository $normalized added."
                else -> "$normalized is already being monitored."
            }
            if (added) { reload(); SyncScheduler.refresh(context); adding = false; input = "" }
        }) { Text("Add") } },
        dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } }
    )
    if (browseRepositories) AlertDialog(
        onDismissRequest = { if (!browseLoading) browseRepositories = false },
        title = { Text("Your GitHub repositories") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = repositorySearch,
                    onValueChange = { repositorySearch = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Filter repositories") }
                )
                if (browseLoading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Loading repositories from GitHub…", style = MaterialTheme.typography.bodySmall)
                }
                browseError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                val filteredRepositories = accountRepositories.filter {
                    it.full_name.contains(repositorySearch, ignoreCase = true)
                }
                if (!browseLoading && filteredRepositories.isEmpty() && browseError == null) {
                    Text("No matching repositories.", style = MaterialTheme.typography.bodySmall)
                }
                LazyColumn(
                    modifier = Modifier.heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(filteredRepositories, key = { it.full_name }) { repository ->
                        TextButton(
                            onClick = {
                                val added = RepositoryStore.add(context, repository.full_name)
                                message = if (added) "Repository ${repository.full_name} added."
                                    else "${repository.full_name} is already being monitored."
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
                                            ?: throw IllegalStateException("Reconnect GitHub to continue browsing repositories.")
                                        val nextPage = browsePage + 1
                                        val next = GitHubApiFactory.create(savedToken)
                                            .userRepositories(perPage = 100, page = nextPage)
                                        accountRepositories = (accountRepositories + next).distinctBy { it.full_name }
                                        browsePage = nextPage
                                        browseHasMore = next.size == 100
                                    } catch (failure: Throwable) {
                                        browseError = if (failure is retrofit2.HttpException)
                                            "Unable to load repository page ${browsePage + 1} (HTTP ${failure.code()}). Check token access and try again."
                                        else failure.message ?: "Unable to load more repositories."
                                    } finally {
                                        browseLoading = false
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Load more repositories") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { browseRepositories = false }) { Text("Close") } }
    )
    if (authOpen) AlertDialog(
        onDismissRequest = { if (!validatingAuth) { authOpen = false; token = "" } },
        title = { Text("Connect GitHub") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "For monitoring, use a fine-grained token with Metadata: read-only, Contents: read-only, and Actions: read-only for the repositories you want to access. Build APK and workflow controls need Actions: Read and write. A classic token needs the repo scope to read and dispatch workflows. If GitMon creates a workflow file, it also needs Workflows: write and Contents: write.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it.trim(); authDiagnostic = null },
                    label = { Text("Personal access token") },
                    placeholder = { Text("github_pat_… or ghp_…") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    enabled = !validatingAuth,
                    modifier = Modifier.fillMaxWidth()
                )
                authDiagnostic?.let { diagnostic ->
                    Surface(color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
                        Text(diagnostic, modifier = Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (validatingAuth) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("Contacting GitHub and checking the token…", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (connected) Text("A token is currently saved on this device.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        },
        confirmButton = {
            Button(enabled = token.isNotBlank() && !validatingAuth, onClick = {
                val candidate = token.trim()
                validatingAuth = true
                authDiagnostic = "Checking token with GitHub…"
                scope.launch {
                    val result = inspectGitHubToken(GitHubApiFactory.create(candidate))
                    if (result.valid) {
                        val saved = runCatching { TokenStore(context).saveToken(candidate); true }.getOrDefault(false)
                        connected = saved
                        if (saved) {
                            authDiagnostic = "Verified" + (result.login?.let { " as @$it" } ?: "") + " (${com.fritz.gilomonitor.github.githubWorkflowTokenType(candidate)}). Token saved securely."
                            message = "GitHub connected. Repository sync queued."
                            authOpen = false
                            token = ""
                            SyncScheduler.refresh(context)
                        } else {
                            authDiagnostic = "GitHub accepted the token, but GitMon could not save it securely. Check device security storage and try again."
                        }
                    } else {
                        authDiagnostic = result.message + "\nThe token was not saved."
                    }
                    validatingAuth = false
                }
            }) { Text(if (validatingAuth) "Verifying…" else "Verify and connect") }
        },
        dismissButton = {
            Row {
                if (connected) TextButton(enabled = !validatingAuth, onClick = {
                    runCatching { TokenStore(context).clearToken() }
                    connected = false; token = ""; authOpen = false
                    message = "GitHub token disconnected"
                }) { Text("Disconnect") }
                TextButton(enabled = !validatingAuth, onClick = { authOpen = false; token = "" }) { Text("Cancel") }
            }
        }
    )
}

@Composable
private fun MetricCard(label: String, value: String, modifier: Modifier, valueColor: androidx.compose.ui.graphics.Color) {
    Surface(modifier, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(value, style = MaterialTheme.typography.headlineSmall, color = valueColor)
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1)
        }
    }
}
