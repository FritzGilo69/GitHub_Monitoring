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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.fritz.gilomonitor.github.GitHubApiFactory
import com.fritz.gilomonitor.github.inspectGitHubToken
import com.fritz.gilomonitor.data.RepositoryStore
import com.fritz.gilomonitor.data.GitMonDatabase
import com.fritz.gilomonitor.security.TokenStore
import com.fritz.gilomonitor.sync.SyncScheduler

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { GitMonTheme {
            var selectedRepository by remember { mutableStateOf<String?>(null) }
            if (selectedRepository == null) Dashboard(onRepositoryClick = { selectedRepository = it })
            else RepositoryDetailScreen(repository = selectedRepository!!, onBack = { selectedRepository = null })
        } }
    }
}

@Composable
private fun GitMonTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(
        primary = androidx.compose.ui.graphics.Color(0xFF70E1B5),
        background = androidx.compose.ui.graphics.Color(0xFF10151D),
        surface = androidx.compose.ui.graphics.Color(0xFF1A222D)
    ), content = content)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Dashboard(onRepositoryClick: (String) -> Unit) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val cache = context.getSharedPreferences("gitmon_repositories", android.content.Context.MODE_PRIVATE)
    var repositories by remember { mutableStateOf(RepositoryStore.all(context)) }
    var adding by remember { mutableStateOf(false) }
    var authOpen by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }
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
        topBar = { TopAppBar(title = { Column {
            Text("GitMon")
            Text("Universal GitHub build monitor", style = MaterialTheme.typography.labelSmall)
        } }, actions = {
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
            }) {
                Icon(Icons.Default.Notifications, contentDescription = "Enable build notifications")
            }
        }) },
        floatingActionButton = { FloatingActionButton(onClick = { adding = true }) {
            Icon(Icons.Default.Add, contentDescription = "Add repository")
        } }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
            @Suppress("UNUSED_VARIABLE")
            val currentRefreshVersion = refreshVersion
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricCard("Repositories", repositories.size.toString(), Modifier.weight(1f))
                MetricCard("Running", repositories.count { RepositoryStore.state(context, it) == "BUILDING" }.toString(), Modifier.weight(1f))
                MetricCard("Failed", repositories.count { RepositoryStore.state(context, it) == "FAILED" }.toString(), Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            Text(if (connected) "GitHub account connected" else "Public repositories available · Sign in for private repositories",
                style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(20.dp))
            Text("Repositories", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(value = searchQuery, onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text("Search owner or repository") },
                leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("All", "Running", "Failed", "Passed").forEach { filter ->
                    FilterChip(selected = statusFilter == filter, onClick = { statusFilter = filter }, label = { Text(filter) })
                }
            }
            Spacer(Modifier.height(4.dp))
            if (repositories.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Nothing monitored yet", style = MaterialTheme.typography.titleMedium)
                    Text("Add any public GitHub repository to begin.")
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { adding = true }) { Text("Add repository") }
                }
            } else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(repositories.filter { name ->
                    val state = RepositoryStore.state(context, name)
                    name.contains(searchQuery, ignoreCase = true) && when (statusFilter) {
                        "Running" -> state == "BUILDING"
                        "Failed" -> state == "FAILED"
                        "Passed" -> state == "PASSED"
                        else -> true
                    }
                }, key = { it }) { name ->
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
                    Card(Modifier.fillMaxWidth().clickable { onRepositoryClick(name) }) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(name, style = MaterialTheme.typography.titleSmall)
                                Text("Branch: $branch", style = MaterialTheme.typography.labelSmall)
                                Text(state.replace('_', ' '), color = when (state) {
                                    "FAILED" -> MaterialTheme.colorScheme.error
                                    "PASSED" -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }, style = MaterialTheme.typography.bodyMedium)
                                runName?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                                commitMessage?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() }?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (jobCount > 0) {
                                    Text("$jobCount jobs · $failedJobCount failed",
                                        color = if (failedJobCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelSmall)
                                    if (failedJobNames.isNotBlank()) Text(failedJobNames, style = MaterialTheme.typography.labelSmall)
                                }
                                if (artifactCount > 0) {
                                    Text("$artifactCount downloadable artifact(s)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary)
                                    if (artifactNames.isNotBlank()) Text(artifactNames,
                                        style = MaterialTheme.typography.labelSmall)
                                }
                                sha?.let { Text(it.take(10), style = MaterialTheme.typography.labelSmall) }
                                if (!url.isNullOrBlank()) TextButton(onClick = { uriHandler.openUri(url) }) {
                                    Text("Open workflow on GitHub")
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("Alerts", style = MaterialTheme.typography.labelSmall)
                                Switch(
                                    checked = cache.getBoolean("notifications:$name", true),
                                    onCheckedChange = { enabled ->
                                        cache.edit().putBoolean("notifications:$name", enabled).apply()
                                        refreshVersion++
                                    }
                                )
                                Text("All branches", style = MaterialTheme.typography.labelSmall)
                                Switch(
                                    checked = cache.getBoolean("monitor_all_branches:$name", false),
                                    onCheckedChange = { enabled ->
                                        cache.edit().putBoolean("monitor_all_branches:$name", enabled).apply()
                                        SyncScheduler.refresh(context)
                                        message = if (enabled) "Monitoring all discovered branches (up to 100)." else "Monitoring selected branch only."
                                        refreshVersion++
                                    }
                                )
                                TextButton(onClick = { RepositoryStore.remove(context, name); reload() }) { Text("Remove") }
                            }
                        }
                    }
                }
            }
            message?.let { Text(it, style = MaterialTheme.typography.labelSmall) }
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
    if (adding) AlertDialog(
        onDismissRequest = { adding = false },
        title = { Text("Add repository") },
        text = { OutlinedTextField(input, { input = it }, label = { Text("owner/repository or GitHub URL") }) },
        confirmButton = { TextButton(onClick = {
            val added = RepositoryStore.add(context, input)
            message = if (added) "Repository added" else "Invalid or duplicate repository"
            if (added) { reload(); SyncScheduler.refresh(context); adding = false; input = "" }
        }) { Text("Add") } },
        dismissButton = { TextButton(onClick = { adding = false }) { Text("Cancel") } }
    )
    if (authOpen) AlertDialog(
        onDismissRequest = { authOpen = false; token = "" },
        title = { Text("GitHub access token") },
        text = { Column {
            Text("Use a fine-grained token with Metadata: read and Contents: read for repository data; Actions: read to monitor workflows and Actions: write to dispatch, cancel, or rerun workflows; Issues: write to create issues. Pull request and release browsing needs read access. Public read-only monitoring may work without a token.")
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(token, { token = it; authDiagnostic = null }, label = { Text("Personal access token") },
                visualTransformation = PasswordVisualTransformation(), singleLine = true)
            TextButton(enabled = !validatingAuth && (token.isNotBlank() || connected), onClick = {
                val candidate = token.takeIf { it.isNotBlank() } ?: runCatching { TokenStore(context).getToken() }.getOrNull().orEmpty()
                validatingAuth = true
                authDiagnostic = "Checking credentials with GitHub…"
                scope.launch {
                    val result = inspectGitHubToken(GitHubApiFactory.create(candidate))
                    authDiagnostic = buildString {
                        append(result.message)
                        result.login?.let { append("\nAccount: ").append(it) }
                        if (result.acceptedScopes.isNotEmpty()) append("\nEndpoint accepted scopes: ").append(result.acceptedScopes.joinToString())
                        result.rateLimitRemaining?.let { append("\nAPI requests remaining: ").append(it) }
                    }
                    validatingAuth = false
                }
            }) { Text(if (validatingAuth) "Validating…" else "Validate token and permissions") }
            authDiagnostic?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            if (connected) TextButton(onClick = {
                runCatching { TokenStore(context).clearToken() }
                connected = false; token = ""; authOpen = false
                message = "GitHub token cleared"
            }) { Text("Disconnect") }
        } },
        confirmButton = { TextButton(onClick = {
            val saved = runCatching { TokenStore(context).saveToken(token); true }.getOrDefault(false)
            connected = saved
            message = if (saved) "Token encrypted and saved" else "Unable to save token securely"
            token = ""; authOpen = false
            if (saved) SyncScheduler.refresh(context)
        }) { Text("Save securely") } },
        dismissButton = { TextButton(onClick = { authOpen = false; token = "" }) { Text("Cancel") } }
    )
}

@Composable
private fun MetricCard(label: String, value: String, modifier: Modifier) {
    Card(modifier) { Column(Modifier.padding(12.dp)) {
        Text(value, style = MaterialTheme.typography.headlineMedium)
        Text(label, style = MaterialTheme.typography.labelSmall)
    } }
}
