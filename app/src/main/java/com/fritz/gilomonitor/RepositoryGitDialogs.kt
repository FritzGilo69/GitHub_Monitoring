package com.fritz.gilomonitor

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.fritz.gilomonitor.data.RepositoryStore
import com.fritz.gilomonitor.github.BranchInfo
import com.fritz.gilomonitor.github.CreateGitRefRequest
import com.fritz.gilomonitor.github.CreatePullRequestRequest
import com.fritz.gilomonitor.github.DownloadedRepoFile
import com.fritz.gilomonitor.github.GitHubApi
import com.fritz.gilomonitor.github.GitHubApiFactory
import com.fritz.gilomonitor.github.LocalRepoCopy
import com.fritz.gilomonitor.github.PullRequestInfo
import com.fritz.gilomonitor.github.RepositoryFileDeleteRequest
import com.fritz.gilomonitor.github.RepositoryFileWriteRequest
import com.fritz.gilomonitor.github.githubWorkflowHttpError
import com.fritz.gilomonitor.security.TokenStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal fun normalizeBranchName(raw: String): String =
    raw.trim().replace(" ", "-").trim('/')

internal fun validateBranchName(clean: String): String? {
    if (clean.isBlank()) return "Please enter a branch name."
    if (clean.contains("..") || clean.contains("@{") || clean.any { it in "~^:?*[\\" } || clean.endsWith(".lock")) {
        return "Branch name '$clean' contains invalid Git characters."
    }
    return null
}

private fun orderedBranchChoices(
    currentBranch: String,
    defaultBranch: String,
    branches: List<BranchInfo>
): List<String> = buildList {
    if (currentBranch.isNotBlank()) add(currentBranch)
    if (defaultBranch.isNotBlank()) add(defaultBranch)
    branches.forEach { if (it.name.isNotBlank()) add(it.name) }
}.distinct()

private suspend fun resolveSourceCommitSha(
    api: GitHubApi,
    owner: String,
    repo: String,
    sourceBranch: String,
    branches: List<BranchInfo>
): String {
    val cleanSource = sourceBranch.trim()
    require(cleanSource.isNotBlank()) { "Please pick or enter a source branch." }
    branches.firstOrNull { it.name == cleanSource }?.commit?.sha?.let { return it }
    if (Regex("^[0-9a-fA-F]{40}$").matches(cleanSource)) return cleanSource

    val branchInfo = runCatching {
        api.branchDetail(owner, repo, Uri.encode(cleanSource, "/"))
    }.getOrNull()
    branchInfo?.commit?.sha?.let { return it }

    val refSha = api.branchRef(owner, repo, Uri.encode(cleanSource, "/")).`object`?.sha
    return refSha ?: throw IllegalStateException("Could not find commit SHA for source branch '$cleanSource'.")
}

private suspend fun createRemoteBranchFromSource(
    api: GitHubApi,
    owner: String,
    repo: String,
    newBranchRaw: String,
    sourceBranch: String,
    branches: List<BranchInfo>
): String {
    val clean = normalizeBranchName(newBranchRaw)
    validateBranchName(clean)?.let { throw IllegalArgumentException(it) }
    val baseSha = resolveSourceCommitSha(api, owner, repo, sourceBranch, branches)
    val response = api.createGitRef(owner, repo, CreateGitRefRequest(ref = "refs/heads/$clean", sha = baseSha))
    val errBody = withContext(Dispatchers.IO) {
        response.body()
        if (!response.isSuccessful) response.errorBody()?.string() else null
    }
    if (!response.isSuccessful) {
        throw IllegalStateException(githubWorkflowHttpError("creating branch '$clean'", response.code(), errBody))
    }
    return clean
}

private suspend fun pushFileBytesToBranch(
    api: GitHubApi,
    owner: String,
    repo: String,
    targetBranch: String,
    filePath: String,
    bytes: ByteArray,
    commitMessage: String,
    knownShaForTargetBranch: String? = null
): String? {
    val encodedPath = Uri.encode(filePath.trim().trimStart('/'), "/")
    val encodedContent = Base64.encodeToString(bytes, Base64.NO_WRAP)

    suspend fun fetchRemoteSha(): String? = try {
        api.fileContent(owner, repo, encodedPath, targetBranch).sha
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Throwable) {
        null
    }

    var currentSha = knownShaForTargetBranch ?: fetchRemoteSha()
    var response = api.createOrUpdateFile(
        owner,
        repo,
        encodedPath,
        RepositoryFileWriteRequest(
            message = commitMessage.trim(),
            content = encodedContent,
            branch = targetBranch,
            sha = currentSha
        )
    )
    // Retry once with the latest remote SHA if the editor held a stale SHA (HTTP 409/422).
    if (!response.isSuccessful && (response.code() == 409 || response.code() == 422)) {
        withContext(Dispatchers.IO) {
            response.body()?.close()
            response.errorBody()?.close()
        }
        val refreshedSha = fetchRemoteSha()
        if (refreshedSha != null && refreshedSha != currentSha) {
            currentSha = refreshedSha
            response = api.createOrUpdateFile(
                owner,
                repo,
                encodedPath,
                RepositoryFileWriteRequest(
                    message = commitMessage.trim(),
                    content = encodedContent,
                    branch = targetBranch,
                    sha = currentSha
                )
            )
        }
    }

    val responseText = withContext(Dispatchers.IO) { response.body()?.use { it.string() } }
    if (!response.isSuccessful) {
        val errBody = withContext(Dispatchers.IO) { response.errorBody()?.string() }
        throw IllegalStateException(
            githubWorkflowHttpError("pushing '$filePath' to branch '$targetBranch'", response.code(), errBody)
        )
    }
    return Regex(""""sha"\s*:\s*"([a-fA-F0-9]{40})"""").find(responseText.orEmpty())?.groupValues?.getOrNull(1)
}

@Composable
private fun PushTargetBranchSection(
    currentBranch: String,
    defaultBranch: String,
    branches: List<BranchInfo>,
    createNewBranch: Boolean,
    onCreateNewBranchChange: (Boolean) -> Unit,
    targetExistingBranch: String,
    onTargetExistingBranchChange: (String) -> Unit,
    newBranchName: String,
    onNewBranchNameChange: (String) -> Unit,
    sourceBranch: String,
    onSourceBranchChange: (String) -> Unit,
    enabled: Boolean
) {
    val choices = remember(currentBranch, defaultBranch, branches) {
        orderedBranchChoices(currentBranch, defaultBranch, branches)
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Push destination", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !createNewBranch,
                onClick = { if (enabled) onCreateNewBranchChange(false) },
                label = { Text("Existing branch") }
            )
            FilterChip(
                selected = createNewBranch,
                onClick = { if (enabled) onCreateNewBranchChange(true) },
                label = { Text("New branch") }
            )
        }
        if (!createNewBranch) {
            if (choices.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(choices.take(25), key = { "push-target-$it" }) { b ->
                        FilterChip(
                            selected = targetExistingBranch == b,
                            onClick = { if (enabled) onTargetExistingBranchChange(b) },
                            label = { Text(b) }
                        )
                    }
                }
            }
            OutlinedTextField(
                value = targetExistingBranch,
                onValueChange = onTargetExistingBranchChange,
                label = { Text("Target branch") },
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            OutlinedTextField(
                value = newBranchName,
                onValueChange = onNewBranchNameChange,
                label = { Text("New branch name") },
                placeholder = { Text("e.g. patch-1") },
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth()
            )
            Text("Source branch (copy from)", style = MaterialTheme.typography.labelMedium)
            if (choices.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(choices.take(25), key = { "push-src-$it" }) { b ->
                        FilterChip(
                            selected = sourceBranch == b,
                            onClick = { if (enabled) onSourceBranchChange(b) },
                            label = { Text(b) }
                        )
                    }
                }
            }
            OutlinedTextField(
                value = sourceBranch,
                onValueChange = onSourceBranchChange,
                label = { Text("Source branch") },
                singleLine = true,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
fun FileEditorDialog(
    context: Context,
    owner: String,
    repo: String,
    branch: String,
    defaultBranch: String = branch,
    branches: List<BranchInfo> = emptyList(),
    filePath: String,
    initialContent: String?,
    fileSha: String?,
    canEdit: Boolean,
    loading: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onPushed: (targetBranch: String, newContent: String, newSha: String?) -> Unit,
    onDeleted: () -> Unit,
    onDownload: () -> Unit,
    onOpenOnGitHub: () -> Unit,
    onNeedToken: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var editMode by remember(filePath) { mutableStateOf(false) }
    var editedText by remember(filePath, initialContent) { mutableStateOf(initialContent.orEmpty()) }
    var commitMessage by remember(filePath) { mutableStateOf("Update ${filePath.substringAfterLast('/')}") }
    var createNewBranch by remember(branch) { mutableStateOf(false) }
    var targetBranch by remember(branch) { mutableStateOf(branch) }
    var newBranchName by remember(branch) { mutableStateOf("") }
    var sourceBranch by remember(branch, defaultBranch) { mutableStateOf(branch.ifBlank { defaultBranch }) }
    var pushing by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!pushing) onDismiss() },
        title = { Text(if (editMode) "Edit: ${filePath.substringAfterLast('/')}" else filePath, maxLines = 2) },
        text = {
            Column(
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Viewing branch: $branch",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (loading || pushing) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                actionError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    if (it.contains("401") || it.contains("403") || it.contains("token", ignoreCase = true)) {
                        OutlinedButton(onClick = onNeedToken, modifier = Modifier.fillMaxWidth()) {
                            Text("Update GitHub Token")
                        }
                    }
                }
                if (editMode) {
                    OutlinedTextField(
                        value = editedText,
                        onValueChange = { editedText = it },
                        label = { Text("File contents") },
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        minLines = 8,
                        maxLines = 14,
                        enabled = !pushing,
                        modifier = Modifier.fillMaxWidth()
                    )
                    PushTargetBranchSection(
                        currentBranch = branch,
                        defaultBranch = defaultBranch,
                        branches = branches,
                        createNewBranch = createNewBranch,
                        onCreateNewBranchChange = { createNewBranch = it; actionError = null },
                        targetExistingBranch = targetBranch,
                        onTargetExistingBranchChange = { targetBranch = it; actionError = null },
                        newBranchName = newBranchName,
                        onNewBranchNameChange = { newBranchName = it; actionError = null },
                        sourceBranch = sourceBranch,
                        onSourceBranchChange = { sourceBranch = it; actionError = null },
                        enabled = !pushing
                    )
                    OutlinedTextField(
                        value = commitMessage,
                        onValueChange = { commitMessage = it },
                        label = { Text("Commit message") },
                        singleLine = true,
                        enabled = !pushing,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (fileSha != null) {
                        TextButton(
                            enabled = !pushing,
                            onClick = { confirmDelete = true }
                        ) { Text("Delete this file", color = MaterialTheme.colorScheme.error) }
                    }
                } else {
                    initialContent?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (editMode) {
                Button(
                    enabled = !pushing && commitMessage.isNotBlank() &&
                        (!createNewBranch || newBranchName.isNotBlank()) &&
                        (createNewBranch || targetBranch.isNotBlank()),
                    onClick = {
                        pushing = true
                        actionError = null
                        scope.launch {
                            try {
                                val token = TokenStore(context).getToken()
                                    ?: throw IllegalStateException("Please sign in to GitHub first to push changes.")
                                val api = GitHubApiFactory.create(token)
                                val destinationBranch = if (createNewBranch) {
                                    createRemoteBranchFromSource(api, owner, repo, newBranchName, sourceBranch, branches)
                                } else {
                                    targetBranch.trim()
                                }
                                val knownSha = if (destinationBranch == branch) fileSha else null
                                val nextSha = pushFileBytesToBranch(
                                    api = api,
                                    owner = owner,
                                    repo = repo,
                                    targetBranch = destinationBranch,
                                    filePath = filePath,
                                    bytes = editedText.toByteArray(Charsets.UTF_8),
                                    commitMessage = commitMessage,
                                    knownShaForTargetBranch = knownSha
                                )
                                editMode = false
                                Toast.makeText(context, "Pushed changes to $destinationBranch!", Toast.LENGTH_SHORT).show()
                                onPushed(destinationBranch, editedText, nextSha)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Throwable) {
                                actionError = if (failure is retrofit2.HttpException) {
                                    val errBody = withContext(Dispatchers.IO) { failure.response()?.errorBody()?.string() }
                                    githubWorkflowHttpError("pushing file changes", failure.code(), errBody)
                                } else failure.message ?: "Unable to push file changes"
                            } finally {
                                pushing = false
                            }
                        }
                    }
                ) { Text(if (pushing) "Pushing…" else "Push Changes") }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (initialContent != null && !loading && canEdit) {
                        Button(onClick = {
                            editedText = initialContent
                            editMode = true
                        }) { Text("Edit & Push") }
                    }
                    TextButton(onClick = onDownload) { Text("Download") }
                }
            }
        },
        dismissButton = {
            Row {
                if (editMode) {
                    TextButton(enabled = !pushing, onClick = { editMode = false; actionError = null }) { Text("Cancel Edit") }
                } else {
                    TextButton(onClick = onOpenOnGitHub) { Text("GitHub") }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
            }
        }
    )

    if (confirmDelete && fileSha != null) {
        AlertDialog(
            onDismissRequest = { if (!pushing) confirmDelete = false },
            title = { Text("Delete file?") },
            text = { Text("Delete $filePath from branch '$branch'? This will commit the deletion to GitHub.") },
            confirmButton = {
                TextButton(enabled = !pushing, onClick = {
                    pushing = true
                    actionError = null
                    scope.launch {
                        try {
                            val token = TokenStore(context).getToken()
                                ?: throw IllegalStateException("Sign in to GitHub first.")
                            val response = GitHubApiFactory.create(token).deleteFile(
                                owner,
                                repo,
                                Uri.encode(filePath, "/"),
                                RepositoryFileDeleteRequest(
                                    message = "Delete ${filePath.substringAfterLast('/')}",
                                    sha = fileSha,
                                    branch = branch
                                )
                            )
                            val errBody = withContext(Dispatchers.IO) {
                                response.body()?.close()
                                if (!response.isSuccessful) response.errorBody()?.string() else null
                            }
                            if (!response.isSuccessful) {
                                actionError = githubWorkflowHttpError("deleting the file", response.code(), errBody)
                                confirmDelete = false
                                return@launch
                            }
                            confirmDelete = false
                            Toast.makeText(context, "Deleted $filePath", Toast.LENGTH_SHORT).show()
                            onDeleted()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            confirmDelete = false
                            actionError = failure.message ?: "Unable to delete file"
                        } finally {
                            pushing = false
                        }
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(enabled = !pushing, onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
}

@Composable
fun NewFilePushDialog(
    context: Context,
    owner: String,
    repo: String,
    branch: String,
    defaultBranch: String = branch,
    branches: List<BranchInfo> = emptyList(),
    currentFolder: String,
    onDismiss: () -> Unit,
    onCreated: (targetBranch: String) -> Unit,
    onNeedToken: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var fileName by remember { mutableStateOf("") }
    var fileBody by remember { mutableStateOf("") }
    var commitMessage by remember { mutableStateOf("Add new file") }
    var createNewBranch by remember(branch) { mutableStateOf(false) }
    var targetBranch by remember(branch) { mutableStateOf(branch) }
    var newBranchName by remember(branch) { mutableStateOf("") }
    var sourceBranch by remember(branch, defaultBranch) { mutableStateOf(branch.ifBlank { defaultBranch }) }
    var pushing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!pushing) onDismiss() },
        title = { Text("Create & Push File") },
        text = {
            Column(
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Folder: ${if (currentFolder.isBlank()) "Root" else currentFolder}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = fileName,
                    onValueChange = { fileName = it; error = null },
                    label = { Text("File name (e.g. notes.md)") },
                    singleLine = true,
                    enabled = !pushing,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = fileBody,
                    onValueChange = { fileBody = it },
                    label = { Text("File contents") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    minLines = 5,
                    maxLines = 10,
                    enabled = !pushing,
                    modifier = Modifier.fillMaxWidth()
                )
                PushTargetBranchSection(
                    currentBranch = branch,
                    defaultBranch = defaultBranch,
                    branches = branches,
                    createNewBranch = createNewBranch,
                    onCreateNewBranchChange = { createNewBranch = it; error = null },
                    targetExistingBranch = targetBranch,
                    onTargetExistingBranchChange = { targetBranch = it; error = null },
                    newBranchName = newBranchName,
                    onNewBranchNameChange = { newBranchName = it; error = null },
                    sourceBranch = sourceBranch,
                    onSourceBranchChange = { sourceBranch = it; error = null },
                    enabled = !pushing
                )
                OutlinedTextField(
                    value = commitMessage,
                    onValueChange = { commitMessage = it },
                    label = { Text("Commit message") },
                    singleLine = true,
                    enabled = !pushing,
                    modifier = Modifier.fillMaxWidth()
                )
                if (pushing) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    if (it.contains("401") || it.contains("403") || it.contains("token", ignoreCase = true)) {
                        OutlinedButton(onClick = onNeedToken, modifier = Modifier.fillMaxWidth()) {
                            Text("Update GitHub Token")
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = fileName.isNotBlank() && commitMessage.isNotBlank() && !pushing &&
                    (!createNewBranch || newBranchName.isNotBlank()) &&
                    (createNewBranch || targetBranch.isNotBlank()),
                onClick = {
                    val cleanName = fileName.trim().trimStart('/')
                    val targetPath = if (currentFolder.isBlank()) cleanName else "$currentFolder/$cleanName"
                    pushing = true
                    error = null
                    scope.launch {
                        try {
                            val token = TokenStore(context).getToken()
                                ?: throw IllegalStateException("Please sign in to GitHub first.")
                            val api = GitHubApiFactory.create(token)
                            val destinationBranch = if (createNewBranch) {
                                createRemoteBranchFromSource(api, owner, repo, newBranchName, sourceBranch, branches)
                            } else {
                                targetBranch.trim()
                            }
                            pushFileBytesToBranch(
                                api = api,
                                owner = owner,
                                repo = repo,
                                targetBranch = destinationBranch,
                                filePath = targetPath,
                                bytes = fileBody.toByteArray(Charsets.UTF_8),
                                commitMessage = commitMessage
                            )
                            Toast.makeText(context, "Pushed $targetPath to $destinationBranch!", Toast.LENGTH_SHORT).show()
                            onCreated(destinationBranch)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            error = if (failure is retrofit2.HttpException) {
                                val errBody = withContext(Dispatchers.IO) { failure.response()?.errorBody()?.string() }
                                githubWorkflowHttpError("creating file", failure.code(), errBody)
                            } else failure.message ?: "Unable to push file"
                        } finally {
                            pushing = false
                        }
                    }
                }
            ) { Text(if (pushing) "Pushing…" else "Create & Push") }
        },
        dismissButton = { TextButton(enabled = !pushing, onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun UploadFilePushDialog(
    context: Context,
    owner: String,
    repo: String,
    branch: String,
    defaultBranch: String = branch,
    branches: List<BranchInfo> = emptyList(),
    currentFolder: String,
    pickedUri: Uri,
    onDismiss: () -> Unit,
    onUploaded: (targetBranch: String) -> Unit,
    onNeedToken: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val pickedName = remember(pickedUri) { queryDisplayName(context, pickedUri) ?: "upload.bin" }
    var targetPath by remember(pickedUri, currentFolder) {
        mutableStateOf(if (currentFolder.isBlank()) pickedName else "$currentFolder/$pickedName")
    }
    var commitMessage by remember(pickedName) { mutableStateOf("Upload $pickedName") }
    var createNewBranch by remember(branch) { mutableStateOf(false) }
    var targetBranch by remember(branch) { mutableStateOf(branch) }
    var newBranchName by remember(branch) { mutableStateOf("") }
    var sourceBranch by remember(branch, defaultBranch) { mutableStateOf(branch.ifBlank { defaultBranch }) }
    var uploading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!uploading) onDismiss() },
        title = { Text("Upload & Push File") },
        text = {
            Column(
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Picked: $pickedName",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = targetPath,
                    onValueChange = { targetPath = it; error = null },
                    label = { Text("Save path in repository") },
                    singleLine = true,
                    enabled = !uploading,
                    modifier = Modifier.fillMaxWidth()
                )
                PushTargetBranchSection(
                    currentBranch = branch,
                    defaultBranch = defaultBranch,
                    branches = branches,
                    createNewBranch = createNewBranch,
                    onCreateNewBranchChange = { createNewBranch = it; error = null },
                    targetExistingBranch = targetBranch,
                    onTargetExistingBranchChange = { targetBranch = it; error = null },
                    newBranchName = newBranchName,
                    onNewBranchNameChange = { newBranchName = it; error = null },
                    sourceBranch = sourceBranch,
                    onSourceBranchChange = { sourceBranch = it; error = null },
                    enabled = !uploading
                )
                OutlinedTextField(
                    value = commitMessage,
                    onValueChange = { commitMessage = it },
                    label = { Text("Commit message") },
                    singleLine = true,
                    enabled = !uploading,
                    modifier = Modifier.fillMaxWidth()
                )
                if (uploading) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    if (it.contains("401") || it.contains("403") || it.contains("token", ignoreCase = true)) {
                        OutlinedButton(onClick = onNeedToken, modifier = Modifier.fillMaxWidth()) {
                            Text("Update GitHub Token")
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = targetPath.isNotBlank() && commitMessage.isNotBlank() && !uploading &&
                    (!createNewBranch || newBranchName.isNotBlank()) &&
                    (createNewBranch || targetBranch.isNotBlank()),
                onClick = {
                    val cleanPath = targetPath.trim().trimStart('/')
                    uploading = true
                    error = null
                    scope.launch {
                        try {
                            val token = TokenStore(context).getToken()
                                ?: throw IllegalStateException("Please sign in to GitHub first.")
                            val bytes = withContext(Dispatchers.IO) {
                                context.contentResolver.openInputStream(pickedUri)?.use { input ->
                                    val data = input.readBytes()
                                    if (data.size > 5 * 1024 * 1024) {
                                        throw IllegalStateException("File is over 5 MB. Use Git on desktop for very large files.")
                                    }
                                    data
                                } ?: throw IllegalStateException("Could not read selected file.")
                            }
                            val api = GitHubApiFactory.create(token)
                            val destinationBranch = if (createNewBranch) {
                                createRemoteBranchFromSource(api, owner, repo, newBranchName, sourceBranch, branches)
                            } else {
                                targetBranch.trim()
                            }
                            pushFileBytesToBranch(
                                api = api,
                                owner = owner,
                                repo = repo,
                                targetBranch = destinationBranch,
                                filePath = cleanPath,
                                bytes = bytes,
                                commitMessage = commitMessage
                            )
                            Toast.makeText(context, "Uploaded $cleanPath to $destinationBranch!", Toast.LENGTH_SHORT).show()
                            onUploaded(destinationBranch)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            error = if (failure is retrofit2.HttpException) {
                                val errBody = withContext(Dispatchers.IO) { failure.response()?.errorBody()?.string() }
                                githubWorkflowHttpError("uploading file", failure.code(), errBody)
                            } else failure.message ?: "Unable to upload file"
                        } finally {
                            uploading = false
                        }
                    }
                }
            ) { Text(if (uploading) "Uploading…" else "Upload & Push") }
        },
        dismissButton = { TextButton(enabled = !uploading, onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun CreateBranchDialog(
    context: Context,
    owner: String,
    repo: String,
    sourceBranch: String,
    defaultBranch: String = sourceBranch,
    branches: List<BranchInfo>,
    onDismiss: () -> Unit,
    onCreated: (newBranch: String) -> Unit,
    onNeedToken: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val branchChoices = remember(sourceBranch, defaultBranch, branches) {
        orderedBranchChoices(sourceBranch, defaultBranch, branches)
    }
    var selectedSourceBranch by remember(sourceBranch, defaultBranch) {
        mutableStateOf(sourceBranch.ifBlank { defaultBranch }.ifBlank { "main" })
    }
    var newBranchName by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!creating) onDismiss() },
        title = { Text("Create New Branch") },
        text = {
            Column(
                Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Choose the source branch to copy from, then enter your new branch name.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text("Source branch (copy from)", style = MaterialTheme.typography.labelLarge)
                if (branchChoices.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(branchChoices.take(25), key = { "create-src-$it" }) { candidate ->
                            FilterChip(
                                selected = selectedSourceBranch == candidate,
                                onClick = { if (!creating) { selectedSourceBranch = candidate; error = null } },
                                label = { Text(candidate) }
                            )
                        }
                    }
                } else {
                    Text(
                        "No existing branches found yet. If this is an empty repository, push or upload a file first to initialize '${selectedSourceBranch}'.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedTextField(
                    value = selectedSourceBranch,
                    onValueChange = { selectedSourceBranch = it; error = null },
                    label = { Text("Source branch") },
                    singleLine = true,
                    enabled = !creating,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newBranchName,
                    onValueChange = { newBranchName = it; error = null },
                    label = { Text("New branch name") },
                    placeholder = { Text("e.g. feature-ui") },
                    singleLine = true,
                    enabled = !creating,
                    modifier = Modifier.fillMaxWidth()
                )
                if (creating) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    if (it.contains("401") || it.contains("403") || it.contains("token", ignoreCase = true)) {
                        OutlinedButton(onClick = onNeedToken, modifier = Modifier.fillMaxWidth()) {
                            Text("Update GitHub Token")
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = newBranchName.isNotBlank() && selectedSourceBranch.isNotBlank() && !creating,
                onClick = {
                    creating = true
                    error = null
                    scope.launch {
                        try {
                            val token = TokenStore(context).getToken()
                                ?: throw IllegalStateException("Please sign in to GitHub first.")
                            val api = GitHubApiFactory.create(token)
                            val clean = createRemoteBranchFromSource(
                                api = api,
                                owner = owner,
                                repo = repo,
                                newBranchRaw = newBranchName,
                                sourceBranch = selectedSourceBranch,
                                branches = branches
                            )
                            Toast.makeText(context, "Created branch '$clean' from '$selectedSourceBranch'!", Toast.LENGTH_SHORT).show()
                            onCreated(clean)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            error = if (failure is retrofit2.HttpException) {
                                val errBody = withContext(Dispatchers.IO) { failure.response()?.errorBody()?.string() }
                                githubWorkflowHttpError("creating branch", failure.code(), errBody)
                            } else failure.message ?: "Unable to create branch"
                        } finally {
                            creating = false
                        }
                    }
                }
            ) { Text(if (creating) "Creating…" else "Create & Switch") }
        },
        dismissButton = { TextButton(enabled = !creating, onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun ForkRepositoryDialog(
    context: Context,
    owner: String,
    repo: String,
    onDismiss: () -> Unit,
    onOpenFork: (fullName: String) -> Unit,
    onNeedToken: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var forking by remember { mutableStateOf(false) }
    var forkedRepo by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!forking) onDismiss() },
        title = { Text(if (forkedRepo != null) "Fork Ready!" else "Fork $owner/$repo?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (forkedRepo != null) {
                        "Created $forkedRepo under your GitHub account and added it to GitMon."
                    } else {
                        "This creates your own copy of $repo under your GitHub account so you can edit files, make branches, and run builds."
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                if (forking) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    if (it.contains("401") || it.contains("403") || it.contains("token", ignoreCase = true)) {
                        OutlinedButton(onClick = onNeedToken, modifier = Modifier.fillMaxWidth()) {
                            Text("Update GitHub Token")
                        }
                    }
                }
            }
        },
        confirmButton = {
            val ready = forkedRepo
            if (ready != null) {
                Button(onClick = { onOpenFork(ready) }) { Text("Open My Fork") }
            } else {
                Button(enabled = !forking, onClick = {
                    forking = true
                    error = null
                    scope.launch {
                        try {
                            val token = TokenStore(context).getToken()
                                ?: throw IllegalStateException("Please sign in to GitHub first.")
                            val response = GitHubApiFactory.create(token).forkRepository(owner, repo)
                            val errBody = withContext(Dispatchers.IO) {
                                if (!response.isSuccessful) response.errorBody()?.string() else null
                            }
                            if (!response.isSuccessful) {
                                error = githubWorkflowHttpError("forking repository", response.code(), errBody)
                                return@launch
                            }
                            val newFullName = response.body()?.full_name
                                ?: throw IllegalStateException("GitHub did not return the fork name.")
                            RepositoryStore.add(context, newFullName)
                            forkedRepo = newFullName
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            error = failure.message ?: "Unable to fork repository"
                        } finally {
                            forking = false
                        }
                    }
                }) { Text(if (forking) "Forking…" else "Fork Repo") }
            }
        },
        dismissButton = {
            TextButton(enabled = !forking, onClick = onDismiss) {
                Text(if (forkedRepo != null) "Stay Here" else "Cancel")
            }
        }
    )
}

@Composable
fun CreatePullRequestDialog(
    context: Context,
    owner: String,
    repo: String,
    currentBranch: String,
    defaultBranch: String,
    branches: List<BranchInfo>,
    onDismiss: () -> Unit,
    onCreated: (PullRequestInfo) -> Unit,
    onNeedToken: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var headBranch by remember { mutableStateOf(currentBranch) }
    var baseBranch by remember { mutableStateOf(defaultBranch) }
    var creating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!creating) onDismiss() },
        title = { Text("Create Pull Request") },
        text = {
            Column(
                Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Merge changes from '$headBranch' into '$baseBranch'.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (branches.size > 1) {
                    Text("From branch", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(branches.take(25), key = { "head-${it.name}" }) { b ->
                            FilterChip(
                                selected = headBranch == b.name,
                                onClick = { if (!creating) headBranch = b.name },
                                label = { Text(b.name) }
                            )
                        }
                    }
                    Text("Into branch", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(branches.take(25), key = { "base-${it.name}" }) { b ->
                            FilterChip(
                                selected = baseBranch == b.name,
                                onClick = { if (!creating) baseBranch = b.name },
                                label = { Text(b.name) }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it; error = null },
                    label = { Text("Title") },
                    singleLine = true,
                    enabled = !creating,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = { Text("Description (optional)") },
                    minLines = 3,
                    enabled = !creating,
                    modifier = Modifier.fillMaxWidth()
                )
                if (creating) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    if (it.contains("401") || it.contains("403") || it.contains("token", ignoreCase = true)) {
                        OutlinedButton(onClick = onNeedToken, modifier = Modifier.fillMaxWidth()) {
                            Text("Update GitHub Token")
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = title.isNotBlank() && headBranch.isNotBlank() && baseBranch.isNotBlank() && !creating,
                onClick = {
                    creating = true
                    error = null
                    scope.launch {
                        try {
                            val token = TokenStore(context).getToken()
                                ?: throw IllegalStateException("Please sign in to GitHub first.")
                            val created = GitHubApiFactory.create(token).createPullRequest(
                                owner,
                                repo,
                                CreatePullRequestRequest(
                                    title = title.trim(),
                                    head = headBranch.trim(),
                                    base = baseBranch.trim(),
                                    body = body.trim()
                                )
                            )
                            Toast.makeText(context, "Pull request #${created.number} created!", Toast.LENGTH_SHORT).show()
                            onCreated(created)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            error = if (failure is retrofit2.HttpException) {
                                val errBody = withContext(Dispatchers.IO) { failure.response()?.errorBody()?.string() }
                                githubWorkflowHttpError("creating pull request", failure.code(), errBody)
                            } else failure.message ?: "Unable to create pull request"
                        } finally {
                            creating = false
                        }
                    }
                }
            ) { Text(if (creating) "Creating…" else "Create PR") }
        },
        dismissButton = { TextButton(enabled = !creating, onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun DownloadedFileDialog(
    context: Context,
    downloaded: DownloadedRepoFile,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("File Downloaded") },
        text = { Text("Saved to:\n${downloaded.displayLocation}") },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    runCatching {
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = downloaded.mimeType
                            putExtra(Intent.EXTRA_STREAM, downloaded.uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(share, "Share downloaded file"))
                    }.onFailure { Toast.makeText(context, "Unable to share file", Toast.LENGTH_SHORT).show() }
                }) { Text("Share") }
                Button(onClick = {
                    runCatching {
                        val open = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(downloaded.uri, downloaded.mimeType)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(open)
                    }.onFailure {
                        Toast.makeText(context, "No app found to open this file type", Toast.LENGTH_SHORT).show()
                    }
                    onDismiss()
                }) { Text("Open") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}

@Composable
fun LocalRepoCopyDialog(
    context: Context,
    repository: String,
    branch: String,
    defaultBranch: String = branch,
    branches: List<BranchInfo> = emptyList(),
    localDirPath: String,
    fileCount: Int,
    zipLocation: String?,
    zipUri: Uri?,
    onDismiss: () -> Unit,
    onRefreshCopy: () -> Unit,
    onDeleteCopy: (() -> Unit)? = null,
    onPushedToBranch: (targetBranch: String) -> Unit = {},
    onOpenPullMerge: (() -> Unit)? = null,
    onNeedToken: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val owner = remember(repository) { repository.substringBefore('/', "") }
    val repo = remember(repository) { repository.substringAfter('/', repository) }
    val lastPulledSha = remember(localDirPath, repository) {
        context.getSharedPreferences("gitmon_repositories", Context.MODE_PRIVATE)
            .getString("local_repo_sha:$repository", null)
    }
    val lastPulledAt = remember(localDirPath, repository) {
        context.getSharedPreferences("gitmon_repositories", Context.MODE_PRIVATE)
            .getLong("local_repo_pulled_at:$repository", 0L)
    }
    val rootDir = remember(localDirPath) { File(localDirPath) }
    var currentDir by remember(localDirPath) { mutableStateOf(rootDir) }
    var query by remember(localDirPath) { mutableStateOf("") }
    var editingLocalFile by remember { mutableStateOf<Pair<File, String>?>(null) }
    var pushingChangesDialog by remember { mutableStateOf(false) }

    val editedPaths = remember(localDirPath) {
        val prefs = context.getSharedPreferences("gitmon_repositories", Context.MODE_PRIVATE)
        val stored = prefs.getStringSet("local_edited_paths:$repository", emptySet()).orEmpty()
        mutableStateListOf<String>().apply {
            addAll(stored.filter { File(rootDir, it).exists() }.sorted())
        }
    }

    fun persistEditedPath(relPath: String, add: Boolean) {
        if (add && relPath !in editedPaths) editedPaths.add(relPath)
        else if (!add) editedPaths.remove(relPath)
        context.getSharedPreferences("gitmon_repositories", Context.MODE_PRIVATE)
            .edit().putStringSet("local_edited_paths:$repository", editedPaths.toSet()).apply()
    }

    val entries = remember(currentDir, query) {
        currentDir.listFiles()
            ?.filter { query.isBlank() || it.name.contains(query, ignoreCase = true) }
            ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            .orEmpty()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Local Copy ($repo)") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Branch: $branch" + (lastPulledSha?.let { " (${it.take(7)})" }.orEmpty()) + " · $fileCount files saved on phone",
                    style = MaterialTheme.typography.bodySmall
                )
                formatEpochTimestamp(lastPulledAt)?.let { pulledText ->
                    Text(
                        "Pulled: $pulledText",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                zipLocation?.let {
                    Text(
                        "ZIP saved in: $it",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (onOpenPullMerge != null) {
                    OutlinedButton(
                        onClick = onOpenPullMerge,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Pull Updates or Merge Branches") }
                }
                if (editedPaths.isNotEmpty()) {
                    Button(
                        onClick = { pushingChangesDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Push ${editedPaths.size} Edited File(s) to Branch")
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Filter this folder") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    if (currentDir == rootDir) "Folder: /" else "Folder: /${currentDir.relativeTo(rootDir).path}",
                    style = MaterialTheme.typography.labelMedium
                )
                if (currentDir != rootDir) {
                    TextButton(onClick = {
                        currentDir.parentFile?.let { parent -> currentDir = parent }
                    }) { Text("↑ Up one folder") }
                }
                LazyColumn(Modifier.heightIn(max = 260.dp)) {
                    items(entries, key = { it.absolutePath }) { entry ->
                        val rel = remember(entry, rootDir) {
                            runCatching { entry.relativeTo(rootDir).path.replace('\\', '/') }.getOrDefault(entry.name)
                        }
                        val isEdited = rel in editedPaths
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable {
                                    if (entry.isDirectory) {
                                        currentDir = entry
                                        query = ""
                                    } else if (entry.length() > 256 * 1024) {
                                        Toast.makeText(context, "File is over 256 KB (${entry.length() / 1024} KB)", Toast.LENGTH_SHORT).show()
                                    } else if (!isLikelyTextFile(entry)) {
                                        Toast.makeText(context, "Binary file (${entry.name}) — use Share ZIP to open externally.", Toast.LENGTH_SHORT).show()
                                    } else {
                                        val content = runCatching { entry.readText(Charsets.UTF_8) }.getOrNull()
                                        if (content != null) editingLocalFile = entry to content
                                    }
                                }
                                .padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            val modTime = remember(entry) {
                                if (entry.isDirectory) null else formatEpochTimestamp(entry.lastModified())
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    (if (entry.isDirectory) "${entry.name}/" else entry.name) +
                                        if (isEdited) " (edited)" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isEdited) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                                if (modTime != null) {
                                    Text(
                                        modTime,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Text(
                                if (entry.isDirectory) "Folder" else "${(entry.length() / 1024).coerceAtLeast(1)} KB",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (zipUri != null) {
                    TextButton(onClick = {
                        runCatching {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "application/zip"
                                putExtra(Intent.EXTRA_STREAM, zipUri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(share, "Share repo ZIP"))
                        }
                    }) { Text("Share ZIP") }
                }
                Button(onClick = onRefreshCopy) { Text("Re-download") }
            }
        },
        dismissButton = {
            Row {
                if (onDeleteCopy != null) {
                    TextButton(onClick = onDeleteCopy) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    )

    editingLocalFile?.let { (localFile, initialText) ->
        val relPath = remember(localFile, rootDir) {
            runCatching { localFile.relativeTo(rootDir).path.replace('\\', '/') }.getOrDefault(localFile.name)
        }
        val canEditFull = initialText.length <= 80000
        var editedBody by remember(localFile) { mutableStateOf(initialText.take(80000)) }
        var createNewBranch by remember(branch) { mutableStateOf(false) }
        var targetBranch by remember(branch) { mutableStateOf(branch) }
        var newBranchName by remember(branch) { mutableStateOf("") }
        var sourceBranch by remember(branch, defaultBranch) { mutableStateOf(branch.ifBlank { defaultBranch }) }
        var commitMsg by remember(localFile) { mutableStateOf("Update ${localFile.name}") }
        var pushing by remember { mutableStateOf(false) }
        var pushErr by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { if (!pushing) editingLocalFile = null },
            title = { Text(relPath, maxLines = 2) },
            text = {
                Column(
                    Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!canEditFull) {
                        Text(
                            "Preview truncated at 80,000 characters. Editing disabled to avoid truncating file.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    OutlinedTextField(
                        value = editedBody,
                        onValueChange = { if (canEditFull) editedBody = it },
                        readOnly = !canEditFull || pushing,
                        label = { Text("Local file content") },
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        minLines = 7,
                        maxLines = 14,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (canEditFull && owner.isNotBlank()) {
                        PushTargetBranchSection(
                            currentBranch = branch,
                            defaultBranch = defaultBranch,
                            branches = branches,
                            createNewBranch = createNewBranch,
                            onCreateNewBranchChange = { createNewBranch = it; pushErr = null },
                            targetExistingBranch = targetBranch,
                            onTargetExistingBranchChange = { targetBranch = it; pushErr = null },
                            newBranchName = newBranchName,
                            onNewBranchNameChange = { newBranchName = it; pushErr = null },
                            sourceBranch = sourceBranch,
                            onSourceBranchChange = { sourceBranch = it; pushErr = null },
                            enabled = !pushing
                        )
                        OutlinedTextField(
                            value = commitMsg,
                            onValueChange = { commitMsg = it },
                            label = { Text("Commit message") },
                            singleLine = true,
                            enabled = !pushing,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (pushing) LinearProgressIndicator(Modifier.fillMaxWidth())
                    pushErr?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        if (it.contains("401") || it.contains("403") || it.contains("token", ignoreCase = true)) {
                            OutlinedButton(onClick = { editingLocalFile = null; onNeedToken() }, modifier = Modifier.fillMaxWidth()) {
                                Text("Update GitHub Token")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                if (canEditFull) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            enabled = !pushing,
                            onClick = {
                                scope.launch {
                                    withContext(Dispatchers.IO) { localFile.writeText(editedBody, Charsets.UTF_8) }
                                    persistEditedPath(relPath, add = true)
                                    Toast.makeText(context, "Saved locally", Toast.LENGTH_SHORT).show()
                                    editingLocalFile = null
                                }
                            }
                        ) { Text("Save Local") }
                        if (owner.isNotBlank()) {
                            Button(
                                enabled = !pushing && commitMsg.isNotBlank() &&
                                    (!createNewBranch || newBranchName.isNotBlank()) &&
                                    (createNewBranch || targetBranch.isNotBlank()),
                                onClick = {
                                    pushing = true
                                    pushErr = null
                                    scope.launch {
                                        try {
                                            withContext(Dispatchers.IO) { localFile.writeText(editedBody, Charsets.UTF_8) }
                                            val token = TokenStore(context).getToken()
                                                ?: throw IllegalStateException("Please sign in to GitHub first.")
                                            val api = GitHubApiFactory.create(token)
                                            val dest = if (createNewBranch) {
                                                createRemoteBranchFromSource(api, owner, repo, newBranchName, sourceBranch, branches)
                                            } else targetBranch.trim()
                                            pushFileBytesToBranch(
                                                api = api,
                                                owner = owner,
                                                repo = repo,
                                                targetBranch = dest,
                                                filePath = relPath,
                                                bytes = editedBody.toByteArray(Charsets.UTF_8),
                                                commitMessage = commitMsg
                                            )
                                            persistEditedPath(relPath, add = false)
                                            Toast.makeText(context, "Pushed $relPath to $dest!", Toast.LENGTH_SHORT).show()
                                            editingLocalFile = null
                                            onPushedToBranch(dest)
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (failure: Throwable) {
                                            pushErr = if (failure is retrofit2.HttpException) {
                                                val errBody = withContext(Dispatchers.IO) { failure.response()?.errorBody()?.string() }
                                                githubWorkflowHttpError("pushing local file", failure.code(), errBody)
                                            } else failure.message ?: "Unable to push local file"
                                        } finally {
                                            pushing = false
                                        }
                                    }
                                }
                            ) { Text(if (pushing) "Pushing…" else "Push Branch") }
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(enabled = !pushing, onClick = { editingLocalFile = null }) { Text("Close") }
            }
        )
    }

    if (pushingChangesDialog && owner.isNotBlank()) {
        var createNewBranch by remember(branch) { mutableStateOf(true) }
        var targetBranch by remember(branch) { mutableStateOf(branch) }
        var newBranchName by remember(branch) { mutableStateOf("") }
        var sourceBranch by remember(branch, defaultBranch) { mutableStateOf(branch.ifBlank { defaultBranch }) }
        var commitMsg by remember { mutableStateOf("Update files from local copy") }
        var pushing by remember { mutableStateOf(false) }
        var pushErr by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { if (!pushing) pushingChangesDialog = false },
            title = { Text("Push ${editedPaths.size} Edited File(s)") },
            text = {
                Column(
                    Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Files to push:\n" + editedPaths.joinToString("\n") { "• $it" },
                        style = MaterialTheme.typography.bodySmall
                    )
                    PushTargetBranchSection(
                        currentBranch = branch,
                        defaultBranch = defaultBranch,
                        branches = branches,
                        createNewBranch = createNewBranch,
                        onCreateNewBranchChange = { createNewBranch = it; pushErr = null },
                        targetExistingBranch = targetBranch,
                        onTargetExistingBranchChange = { targetBranch = it; pushErr = null },
                        newBranchName = newBranchName,
                        onNewBranchNameChange = { newBranchName = it; pushErr = null },
                        sourceBranch = sourceBranch,
                        onSourceBranchChange = { sourceBranch = it; pushErr = null },
                        enabled = !pushing
                    )
                    OutlinedTextField(
                        value = commitMsg,
                        onValueChange = { commitMsg = it },
                        label = { Text("Commit message") },
                        singleLine = true,
                        enabled = !pushing,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (pushing) LinearProgressIndicator(Modifier.fillMaxWidth())
                    pushErr?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        if (it.contains("401") || it.contains("403") || it.contains("token", ignoreCase = true)) {
                            OutlinedButton(onClick = { pushingChangesDialog = false; onNeedToken() }, modifier = Modifier.fillMaxWidth()) {
                                Text("Update GitHub Token")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !pushing && editedPaths.isNotEmpty() && commitMsg.isNotBlank() &&
                        (!createNewBranch || newBranchName.isNotBlank()) &&
                        (createNewBranch || targetBranch.isNotBlank()),
                    onClick = {
                        pushing = true
                        pushErr = null
                        scope.launch {
                            try {
                                val token = TokenStore(context).getToken()
                                    ?: throw IllegalStateException("Please sign in to GitHub first.")
                                val api = GitHubApiFactory.create(token)
                                val dest = if (createNewBranch) {
                                    createRemoteBranchFromSource(api, owner, repo, newBranchName, sourceBranch, branches)
                                } else targetBranch.trim()
                                val filesToPush = editedPaths.toList()
                                for (rel in filesToPush) {
                                    val file = File(rootDir, rel)
                                    if (!file.exists()) continue
                                    val bytes = withContext(Dispatchers.IO) { file.readBytes() }
                                    pushFileBytesToBranch(
                                        api = api,
                                        owner = owner,
                                        repo = repo,
                                        targetBranch = dest,
                                        filePath = rel,
                                        bytes = bytes,
                                        commitMessage = "${commitMsg.trim()} ($rel)"
                                    )
                                    persistEditedPath(rel, add = false)
                                }
                                Toast.makeText(context, "Pushed ${filesToPush.size} file(s) to $dest!", Toast.LENGTH_SHORT).show()
                                pushingChangesDialog = false
                                onPushedToBranch(dest)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Throwable) {
                                pushErr = if (failure is retrofit2.HttpException) {
                                    val errBody = withContext(Dispatchers.IO) { failure.response()?.errorBody()?.string() }
                                    githubWorkflowHttpError("pushing local changes", failure.code(), errBody)
                                } else failure.message ?: "Unable to push changes"
                            } finally {
                                pushing = false
                            }
                        }
                    }
                ) { Text(if (pushing) "Pushing…" else "Push All") }
            },
            dismissButton = {
                TextButton(enabled = !pushing, onClick = { pushingChangesDialog = false }) { Text("Cancel") }
            }
        )
    }
}

private fun isLikelyTextFile(file: File): Boolean {
    val ext = file.extension.lowercase()
    val binaryExts = setOf("png", "jpg", "jpeg", "webp", "gif", "ico", "jar", "apk", "aab", "so", "zip", "gz", "tar", "pdf", "dex", "class", "keystore", "jks", "ttf", "otf", "mp3", "mp4")
    if (ext in binaryExts) return false
    return runCatching {
        file.inputStream().use { stream ->
            val buf = ByteArray(512)
            val count = stream.read(buf)
            for (i in 0 until count) {
                if (buf[i].toInt() == 0) return false
            }
            true
        }
    }.getOrDefault(false)
}

private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
}.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
