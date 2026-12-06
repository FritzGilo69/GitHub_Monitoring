package com.fritz.gilomonitor

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fritz.gilomonitor.github.GitHubApiFactory
import com.fritz.gilomonitor.github.githubWorkflowTokenType
import com.fritz.gilomonitor.github.inspectGitHubToken
import com.fritz.gilomonitor.security.TokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

const val CLASSIC_PAT_URL =
    "https://github.com/settings/tokens/new?scopes=repo,workflow&description=GitMon"

data class FriendlyStatusUi(
    val label: String,
    val description: String,
    val isError: Boolean,
    val icon: ImageVector
)

fun friendlyStatusUi(state: String): FriendlyStatusUi = when (state) {
    "PASSED" -> FriendlyStatusUi(
        label = "Passed",
        description = "Latest build finished without errors",
        isError = false,
        icon = Icons.Default.CheckCircle
    )
    "BUILDING" -> FriendlyStatusUi(
        label = "Building",
        description = "A build is currently running on GitHub",
        isError = false,
        icon = Icons.Default.HourglassTop
    )
    "FAILED" -> FriendlyStatusUi(
        label = "Failed",
        description = "The latest build failed",
        isError = true,
        icon = Icons.Default.ErrorOutline
    )
    "CANCELLED" -> FriendlyStatusUi(
        label = "Cancelled",
        description = "The latest build was stopped before finishing",
        isError = false,
        icon = Icons.Default.Cancel
    )
    "AUTH_REQUIRED" -> FriendlyStatusUi(
        label = "Sign-in needed",
        description = "Connect a GitHub token to check this repo",
        isError = true,
        icon = Icons.Default.Key
    )
    "PERMISSION_DENIED" -> FriendlyStatusUi(
        label = "No access",
        description = "Your GitHub token needs permission for this repo",
        isError = true,
        icon = Icons.Default.Key
    )
    "RATE_LIMITED" -> FriendlyStatusUi(
        label = "Paused",
        description = "GitHub asked GitMon to wait before checking again",
        isError = true,
        icon = Icons.Default.HourglassTop
    )
    "OFFLINE" -> FriendlyStatusUi(
        label = "Offline",
        description = "Could not reach GitHub — check internet connection",
        isError = true,
        icon = Icons.Default.CloudOff
    )
    "SYNC_ERROR" -> FriendlyStatusUi(
        label = "Sync error",
        description = "GitHub returned an error while checking this repo",
        isError = true,
        icon = Icons.Default.ErrorOutline
    )
    "NO_RECENT_BUILDS" -> FriendlyStatusUi(
        label = "No builds yet",
        description = "No GitHub Actions builds found on this branch",
        isError = false,
        icon = Icons.Default.HourglassTop
    )
    else -> FriendlyStatusUi(
        label = "Ready",
        description = "Tap Open to view repo details and build options",
        isError = false,
        icon = Icons.Default.CheckCircle
    )
}

fun isProblemState(state: String): Boolean = state in setOf(
    "FAILED", "OFFLINE", "SYNC_ERROR", "AUTH_REQUIRED", "PERMISSION_DENIED", "RATE_LIMITED"
)

@Composable
fun statusTintColor(state: String): Color = when {
    state == "PASSED" -> MaterialTheme.colorScheme.primary
    state == "BUILDING" -> MaterialTheme.colorScheme.secondary
    isProblemState(state) -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
fun RepoIconBadge(
    isAndroid: Boolean,
    iconPath: String? = null,
    size: Dp = 36.dp,
    modifier: Modifier = Modifier
) {
    val iconModified = remember(iconPath) {
        iconPath?.let { runCatching { File(it).takeIf { f -> f.exists() && f.length() > 0L }?.lastModified() }.getOrNull() }
    }
    var bitmap by remember(iconPath, iconModified) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(iconPath, iconModified) {
        bitmap = if (!iconPath.isNullOrBlank() && iconModified != null) {
            withContext(Dispatchers.IO) {
                runCatching { BitmapFactory.decodeFile(iconPath)?.asImageBitmap() }.getOrNull()
            }
        } else null
    }

    val tint = if (isAndroid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
    Surface(
        modifier = modifier.size(size),
        shape = MaterialTheme.shapes.medium,
        color = if (bitmap != null) Color.Transparent else tint.copy(alpha = 0.14f)
    ) {
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = "Repository app icon",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(MaterialTheme.shapes.medium)
            )
        } else {
            Icon(
                imageVector = if (isAndroid) Icons.Default.Android else Icons.Default.AccountTree,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.padding(size * 0.22f)
            )
        }
    }
}

@Composable
fun VisibilityBadge(isPrivate: Boolean, modifier: Modifier = Modifier) {
    val tint = if (isPrivate) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = tint.copy(alpha = 0.12f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                if (isPrivate) Icons.Default.Lock else Icons.Default.Public,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(12.dp)
            )
            Text(
                if (isPrivate) "Private" else "Public",
                style = MaterialTheme.typography.labelSmall,
                color = tint
            )
        }
    }
}

@Composable
fun StatusBadge(state: String, modifier: Modifier = Modifier) {
    val info = friendlyStatusUi(state)
    val tint = statusTintColor(state)
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = tint.copy(alpha = 0.14f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(info.icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
            Text(info.label, style = MaterialTheme.typography.labelMedium, color = tint, maxLines = 1)
        }
    }
}

fun friendlyEventLabel(event: String?): String = when (event) {
    "workflow_dispatch" -> "Manual build"
    "push" -> "Code pushed"
    "pull_request" -> "Pull request"
    "schedule" -> "Scheduled"
    null, "" -> "Build"
    else -> event.replace('_', ' ')
}

private val detailedDateFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MMM d, yyyy, h:mm a", Locale.getDefault())

fun formatRelativeAge(epochMillis: Long, nowMillis: Long = System.currentTimeMillis()): String {
    val diffMs = (nowMillis - epochMillis).coerceAtLeast(0L)
    val minutes = TimeUnit.MILLISECONDS.toMinutes(diffMs)
    val hours = TimeUnit.MILLISECONDS.toHours(diffMs)
    val days = TimeUnit.MILLISECONDS.toDays(diffMs)
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "${minutes}m ago"
        hours < 24 -> "${hours}h ago"
        days < 30 -> "${days}d ago"
        days < 365 -> "${days / 30}mo ago"
        else -> "${days / 365}y ago"
    }
}

fun formatEpochTimestamp(
    epochMillis: Long,
    nowMillis: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault()
): String? {
    if (epochMillis <= 0L) return null
    val formatted = runCatching {
        Instant.ofEpochMilli(epochMillis).atZone(zoneId).format(detailedDateFormatter)
    }.getOrNull() ?: return null
    return "$formatted (${formatRelativeAge(epochMillis, nowMillis)})"
}

fun formatGitHubTimestamp(
    iso8601: String?,
    nowMillis: Long = System.currentTimeMillis(),
    zoneId: ZoneId = ZoneId.systemDefault()
): String? {
    val raw = iso8601?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val epochMillis = runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }
        .recoverCatching { Instant.parse(raw).toEpochMilli() }
        .getOrNull() ?: return raw
    return formatEpochTimestamp(epochMillis, nowMillis, zoneId)
}

@Composable
fun ConnectGitHubDialog(
    context: Context,
    currentlyConnected: Boolean,
    onDismiss: () -> Unit,
    onConnected: (warningMessage: String?) -> Unit,
    onDisconnected: () -> Unit = {}
) {
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var validating by remember { mutableStateOf(false) }
    var diagnostic by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!validating) onDismiss() },
        title = { Text(if (currentlyConnected) "GitHub Account" else "Connect to GitHub") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "To build APKs and view private repos, tap the button below to create a GitHub Classic token (the permissions are pre-selected for you), then paste it here.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(
                    onClick = {
                        runCatching { uriHandler.openUri(CLASSIC_PAT_URL) }
                            .onFailure { diagnostic = "Unable to open browser: ${it.message ?: "no browser found"}" }
                    },
                    enabled = !validating,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("1. Create GitHub Token") }
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it.trim(); diagnostic = null },
                    label = { Text("2. Paste token here") },
                    placeholder = { Text("ghp_… or github_pat_…") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    enabled = !validating,
                    modifier = Modifier.fillMaxWidth()
                )
                diagnostic?.let { text ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(text, modifier = Modifier.padding(10.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (validating) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("Checking your token with GitHub…", style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (currentlyConnected) {
                    Text(
                        "A GitHub token is currently saved on this phone.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = token.isNotBlank() && !validating,
                onClick = {
                    val candidate = token.trim()
                    validating = true
                    diagnostic = "Checking token with GitHub…"
                    scope.launch {
                        val result = inspectGitHubToken(GitHubApiFactory.create(candidate))
                        if (result.valid) {
                            val saved = runCatching { TokenStore(context).saveToken(candidate); true }.getOrDefault(false)
                            if (saved) {
                                val warning = if (result.scopes.isNotEmpty() && "repo" !in result.scopes) {
                                    "Saved, but token is missing 'repo' permission for Build APK."
                                } else null
                                diagnostic = "Signed in" + (result.login?.let { " as @$it" } ?: "") +
                                    " (${githubWorkflowTokenType(candidate)})."
                                onConnected(warning)
                            } else {
                                diagnostic = "GitHub accepted the token, but GitMon could not save it on this device."
                            }
                        } else {
                            diagnostic = result.message + "\nToken was not saved."
                        }
                        validating = false
                    }
                }
            ) { Text(if (validating) "Checking…" else "Save & Connect") }
        },
        dismissButton = {
            Row {
                if (currentlyConnected) {
                    TextButton(
                        enabled = !validating,
                        onClick = {
                            runCatching { TokenStore(context).clearToken() }
                            onDisconnected()
                        }
                    ) { Text("Sign Out") }
                }
                TextButton(enabled = !validating, onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}
