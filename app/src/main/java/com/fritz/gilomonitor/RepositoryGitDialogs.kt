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

@Composable
fun FileEditorDialog(
    context: Context,
    owner: String,
    repo: String,
    branch: String,
    filePath: String,
    initialContent: String?,
    fileSha: String?,
    canEdit: Boolean,
    loading: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onPushed: (newContent: String, newSha: String?) -> Unit,
    onDeleted: () -> Unit,
    onDownload: () -> Unit,
    onOpenOnGitHub: () -> Unit,
    onNeedToken: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var editMode by remember(filePath) { mutableStateOf(false) }
    var editedText by remember(filePath, initialContent) { mutableStateOf(initialContent.orEmpty()) }
    var commitMessage by remember(filePath) { mutableStateOf("Update ${filePath.substringAfterLast('/')}") }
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
                    "Branch: $branch",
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
                        maxLines = 16,
                        enabled = !pushing,
                        modifier = Modifier.fillMaxWidth()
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
                    enabled = !pushing && commitMessage.isNotBlank(),
                    onClick = {
                        pushing = true
                        actionError = null
                        scope.launch {
                            try {
                                val token = TokenStore(context).getToken()
                                    ?: throw IllegalStateException("Please sign in to GitHub first to push changes.")
                                val api = GitHubApiFactory.create(token)
                                val encoded = Base64.encodeToString(editedText.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                                val currentSha = fileSha ?: runCatching {
                                    api.fileContent(owner, repo, Uri.encode(filePath, "/"), branch).sha
                                }.getOrNull()
                                val response = api.createOrUpdateFile(
                                    owner,
                                    repo,
                                    Uri.encode(filePath, "/"),
                                    RepositoryFileWriteRequest(
                                        message = commitMessage.trim(),
                                        content = encoded,
                                        branch = branch,
                                        sha = currentSha
                                    )
                                )
                                val responseText = withContext(Dispatchers.IO) { response.body()?.use { it.string() } }
                                if (!response.isSuccessful) {
                                    val errBody = response.errorBody()?.string()
                                    actionError = githubWorkflowHttpError("pushing file changes", response.code(), errBody)
                                    return@launch
                                }
                                val nextSha = Regex(""""sha"\s*:\s*"([a-fA-F0-9]{40})"""").find(responseText.orEmpty())
                                    ?.groupValues?.getOrNull(1)
                                editMode = false
                                Toast.makeText(context, "Pushed changes to $branch!", Toast.LENGTH_SHORT).show()
                                onPushed(editedText, nextSha)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Throwable) {
                                actionError = if (failure is retrofit2.HttpException) {
                                    githubWorkflowHttpError("pushing file changes", failure.code(), failure.response()?.errorBody()?.string())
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
                            response.body()?.close()
                            if (!response.isSuccessful) {
                                actionError = githubWorkflowHttpError("deleting the file", response.code(), response.errorBody()?.string())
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
    currentFolder: String,
    onDismiss: () -> Unit,
    onCreated: () -> Unit,
    onNeedToken: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var fileName by remember { mutableStateOf("") }
    var fileBody by remember { mutableStateOf("") }
    var commitMessage by remember { mutableStateOf("Add new file") }
    var pushing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!pushing) onDismiss() },
        title = { Text("Create & Push File") },
        text = {
            Column(
                Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Folder: ${if (currentFolder.isBlank()) "Root" else currentFolder} · Branch: $branch",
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
                    minLines = 6,
                    maxLines = 12,
                    enabled = !pushing,
                    modifier = Modifier.fillMaxWidth()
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
                enabled = fileName.isNotBlank() && commitMessage.isNotBlank() && !pushing,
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
                            val existingSha = runCatching {
                                api.fileContent(owner, repo, Uri.encode(targetPath, "/"), branch).sha
                            }.getOrNull()
                            val encoded = Base64.encodeToString(fileBody.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                            val response = api.createOrUpdateFile(
                                owner,
                                repo,
                                Uri.encode(targetPath, "/"),
                                RepositoryFileWriteRequest(
                                    message = commitMessage.trim(),
                                    content = encoded,
                                    branch = branch,
                                    sha = existingSha
                                )
                            )
                            response.body()?.close()
                            if (!response.isSuccessful) {
                                error = githubWorkflowHttpError("creating file", response.code(), response.errorBody()?.string())
                                return@launch
                            }
                            Toast.makeText(context, "Pushed $targetPath to $branch!", Toast.LENGTH_SHORT).show()
                            onCreated()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            error = failure.message ?: "Unable to push file"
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
    currentFolder: String,
    pickedUri: Uri,
    onDismiss: () -> Unit,
    onUploaded: () -> Unit,
    onNeedToken: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val pickedName = remember(pickedUri) { queryDisplayName(context, pickedUri) ?: "upload.bin" }
    var targetPath by remember(pickedUri, currentFolder) {
        mutableStateOf(if (currentFolder.isBlank()) pickedName else "$currentFolder/$pickedName")
    }
    var commitMessage by remember(pickedName) { mutableStateOf("Upload $pickedName") }
    var uploading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!uploading) onDismiss() },
        title = { Text("Upload & Push File") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Picked: $pickedName · Branch: $branch",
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
                enabled = targetPath.isNotBlank() && commitMessage.isNotBlank() && !uploading,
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
                            val existingSha = runCatching {
                                api.fileContent(owner, repo, Uri.encode(cleanPath, "/"), branch).sha
                            }.getOrNull()
                            val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
                            val response = api.createOrUpdateFile(
                                owner,
                                repo,
                                Uri.encode(cleanPath, "/"),
                                RepositoryFileWriteRequest(
                                    message = commitMessage.trim(),
                                    content = encoded,
                                    branch = branch,
                                    sha = existingSha
                                )
                            )
                            response.body()?.close()
                            if (!response.isSuccessful) {
                                error = githubWorkflowHttpError("uploading file", response.code(), response.errorBody()?.string())
                                return@launch
                            }
                            Toast.makeText(context, "Uploaded $cleanPath to $branch!", Toast.LENGTH_SHORT).show()
                            onUploaded()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            error = failure.message ?: "Unable to upload file"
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
    branches: List<BranchInfo>,
    onDismiss: () -> Unit,
    onCreated: (newBranch: String) -> Unit,
    onNeedToken: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var newBranchName by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!creating) onDismiss() },
        title = { Text("Create New Branch") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "New branch will be copied from '$sourceBranch'.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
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
                enabled = newBranchName.isNotBlank() && !creating,
                onClick = {
                    val clean = newBranchName.trim().replace(" ", "-")
                    creating = true
                    error = null
                    scope.launch {
                        try {
                            val token = TokenStore(context).getToken()
                                ?: throw IllegalStateException("Please sign in to GitHub first.")
                            val api = GitHubApiFactory.create(token)
                            val baseSha = branches.firstOrNull { it.name == sourceBranch }?.commit?.sha
                                ?: api.branchRef(owner, repo, Uri.encode(sourceBranch, "/")).`object`?.sha
                                ?: throw IllegalStateException("Could not find commit SHA for '$sourceBranch'.")
                            val response = api.createGitRef(
                                owner,
                                repo,
                                CreateGitRefRequest(ref = "refs/heads/$clean", sha = baseSha)
                            )
                            if (!response.isSuccessful) {
                                error = githubWorkflowHttpError("creating branch", response.code(), response.errorBody()?.string())
                                return@launch
                            }
                            Toast.makeText(context, "Created branch '$clean'!", Toast.LENGTH_SHORT).show()
                            onCreated(clean)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Throwable) {
                            error = failure.message ?: "Unable to create branch"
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
                            if (!response.isSuccessful) {
                                error = githubWorkflowHttpError("forking repository", response.code(), response.errorBody()?.string())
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
                                githubWorkflowHttpError("creating pull request", failure.code(), failure.response()?.errorBody()?.string())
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
    localDirPath: String,
    fileCount: Int,
    zipLocation: String?,
    zipUri: Uri?,
    onDismiss: () -> Unit,
    onRefreshCopy: () -> Unit,
    onDeleteCopy: (() -> Unit)? = null
) {
    val rootDir = remember(localDirPath) { java.io.File(localDirPath) }
    var currentDir by remember(localDirPath) { mutableStateOf(rootDir) }
    var query by remember(localDirPath) { mutableStateOf("") }
    var viewingFile by remember { mutableStateOf<Pair<String, String>?>(null) }
    val entries = remember(currentDir, query) {
        currentDir.listFiles()
            ?.filter { query.isBlank() || it.name.contains(query, ignoreCase = true) }
            ?.sortedWith(compareBy<java.io.File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            .orEmpty()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Local Copy (${repository.substringAfter('/', repository)})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Branch: $branch · $fileCount files saved on your phone",
                    style = MaterialTheme.typography.bodySmall
                )
                zipLocation?.let {
                    Text(
                        "ZIP saved in: $it",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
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
                                        if (content != null) viewingFile = entry.name to content.take(60000)
                                    }
                                }
                                .padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                if (entry.isDirectory) "${entry.name}/" else entry.name,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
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

    viewingFile?.let { (name, text) ->
        AlertDialog(
            onDismissRequest = { viewingFile = null },
            title = { Text(name) },
            text = {
                Text(
                    text,
                    modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                )
            },
            confirmButton = { TextButton(onClick = { viewingFile = null }) { Text("Close") } }
        )
    }
}

private fun isLikelyTextFile(file: java.io.File): Boolean {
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
