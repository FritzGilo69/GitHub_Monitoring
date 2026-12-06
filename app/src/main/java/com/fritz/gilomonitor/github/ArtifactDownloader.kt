package com.fritz.gilomonitor.github

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipFile
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class DownloadedRepoFile(
    val displayLocation: String,
    val uri: Uri,
    val mimeType: String
)

data class LocalRepoCopy(
    val localDir: File,
    val fileCount: Int,
    val zipLocation: String,
    val zipUri: Uri,
    val preservedCount: Int = 0
)

object ArtifactDownloader {
    private const val MAX_ARCHIVE_BYTES = 1024L * 1024L * 1024L

    private val client = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    suspend fun download(
        context: Context,
        url: String,
        token: String?,
        artifactId: Long,
        onProgress: (Int) -> Unit
    ): File = coroutineScope {
        val progressChannel = Channel<Int>(Channel.CONFLATED)
        val progressJob = launch {
            for (progress in progressChannel) {
                onProgress(progress)
            }
        }
        try {
            val file = suspendCancellableCoroutine { continuation ->
                val request = Request.Builder().url(url)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "GitMon-Android")
                    .apply {
                        // GitHub authentication must never be forwarded to object-storage redirects.
                        if (url.startsWith("https://api.github.com/")) {
                            token?.takeIf { it.isNotBlank() }?.let { header("Authorization", "Bearer $it") }
                        }
                    }.build()
                val call = client.newCall(request)
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, error: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        var lastProgress = Int.MIN_VALUE
                        fun emitProgress(value: Int) {
                            if (value != lastProgress) {
                                lastProgress = value
                                progressChannel.trySend(value)
                            }
                        }
                        try {
                            response.use {
                                if (!it.isSuccessful) throw IOException("GitHub artifact download failed: HTTP ${it.code}")
                                val body = it.body ?: throw IOException("GitHub returned an empty artifact")
                                val directory = File(
                                    context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS)
                                        ?: context.filesDir, "gitmon-artifacts"
                                ).apply { mkdirs() }
                                val target = File(directory, "artifact-$artifactId.zip")
                                val temp = File(directory, "artifact-$artifactId.zip.part")
                                val total = body.contentLength()
                                if (total > MAX_ARCHIVE_BYTES) {
                                    throw IOException("Artifact is too large to download safely (limit: 1 GB)")
                                }
                                if (total <= 0L) emitProgress(-1)
                                body.byteStream().use { input ->
                                    FileOutputStream(temp).use { output ->
                                        val buffer = ByteArray(64 * 1024)
                                        var copied = 0L
                                        while (true) {
                                            if (!continuation.isActive || call.isCanceled()) throw IOException("Artifact download cancelled")
                                            val count = input.read(buffer)
                                            if (count < 0) break
                                            output.write(buffer, 0, count)
                                            copied += count
                                            if (copied > MAX_ARCHIVE_BYTES) {
                                                throw IOException("Artifact is too large to download safely (limit: 1 GB)")
                                            }
                                            if (total > 0L) emitProgress(((copied * 100L) / total).toInt().coerceIn(0, 100))
                                        }
                                        output.fd.sync()
                                    }
                                }
                                if (!continuation.isActive || call.isCanceled()) {
                                    temp.delete()
                                    throw IOException("Artifact download cancelled")
                                }
                                if (!temp.renameTo(target)) {
                                    temp.copyTo(target, overwrite = true)
                                    temp.delete()
                                }
                                emitProgress(100)
                                if (continuation.isActive) continuation.resume(target)
                            }
                        } catch (error: Throwable) {
                            File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS)
                                ?: context.filesDir, "gitmon-artifacts/artifact-$artifactId.zip.part").delete()
                            if (continuation.isActive) continuation.resumeWithException(error)
                        }
                    }
                })
            }
            progressChannel.close()
            progressJob.join()
            file
        } finally {
            progressChannel.close()
            progressJob.cancel()
        }
    }

    internal fun selectPrimaryApkEntryName(entryNames: Sequence<String>): String? {
        val apkNames = entryNames.filter { it.endsWith(".apk", ignoreCase = true) }.toList()
        return apkNames.firstOrNull { name ->
            val lower = name.lowercase()
            !lower.contains("androidtest") && !lower.endsWith("-test.apk")
        } ?: apkNames.firstOrNull()
    }

    suspend fun extractFirstApk(context: Context, archive: File): File? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val outputDirectory = File(context.cacheDir, "artifacts").apply { mkdirs() }
            ZipFile(archive).use { zip ->
                val entries = zip.entries().asSequence().filter { !it.isDirectory }.toList()
                val preferredName = selectPrimaryApkEntryName(entries.asSequence().map { it.name })
                val entry = entries.firstOrNull { it.name == preferredName } ?: return@withContext null
                if (entry.size > 512L * 1024L * 1024L) throw IllegalStateException("APK entry exceeds the 512 MB safety limit")
                val output = File(outputDirectory, "artifact-${archive.nameWithoutExtension}.apk")
                val temp = File(outputDirectory, output.name + ".part")
                try {
                    zip.getInputStream(entry).use { input ->
                        FileOutputStream(temp).use { stream ->
                            val buffer = ByteArray(64 * 1024)
                            var total = 0L
                            while (true) {
                                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                if (total > 512L * 1024L * 1024L) throw IllegalStateException("Extracted APK exceeds the 512 MB safety limit")
                                stream.write(buffer, 0, count)
                            }
                            stream.fd.sync()
                        }
                    }
                    if (!temp.renameTo(output)) {
                        temp.copyTo(output, overwrite = true)
                        temp.delete()
                    }
                    output
                } catch (error: Throwable) {
                    temp.delete()
                    throw error
                }
            }
        }

    suspend fun downloadToDeviceDownloads(
        context: Context,
        url: String,
        acceptHeader: String,
        token: String?,
        repository: String,
        fileName: String
    ): DownloadedRepoFile = withContext(Dispatchers.IO) {
        val safeName = fileName.substringAfterLast('/').replace(Regex("""[\\/:*?"<>|]"""), "_").ifBlank { "download" }
        val safeRepo = repository.replace('/', '_').replace(Regex("""[^A-Za-z0-9._-]"""), "_").ifBlank { "repo" }
        val extension = safeName.substringAfterLast('.', "").lowercase()
        val mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"

        val request = Request.Builder().url(url)
            .header("Accept", acceptHeader)
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "GitMon-Android")
            .apply {
                if (url.startsWith("https://api.github.com/")) {
                    token?.takeIf { it.isNotBlank() }?.let { header("Authorization", "Bearer $it") }
                }
            }.build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("GitHub download failed: HTTP ${response.code}")
            val body = response.body ?: throw IOException("GitHub returned an empty file")
            val total = body.contentLength()
            if (total > MAX_ARCHIVE_BYTES) throw IOException("File exceeds 1 GB safety limit")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/GitMon/$safeRepo")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("Unable to create file in Downloads")
                try {
                    resolver.openOutputStream(uri)?.use { output ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            var copied = 0L
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                copied += count
                                if (copied > MAX_ARCHIVE_BYTES) throw IOException("File exceeds 1 GB safety limit")
                                output.write(buffer, 0, count)
                            }
                        }
                    } ?: throw IOException("Unable to write to Downloads")
                    resolver.update(
                        uri,
                        ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                        null,
                        null
                    )
                    val actualName = runCatching {
                        resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) c.getString(0) else null
                        }
                    }.getOrNull() ?: safeName
                    DownloadedRepoFile(
                        displayLocation = "Downloads/GitMon/$safeRepo/$actualName",
                        uri = uri,
                        mimeType = mimeType
                    )
                } catch (error: Throwable) {
                    resolver.delete(uri, null, null)
                    throw error
                }
            } else {
                val dir = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir,
                    "gitmon-files/$safeRepo"
                ).apply { mkdirs() }
                val target = File(dir, safeName)
                FileOutputStream(target).use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        var copied = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            copied += count
                            if (copied > MAX_ARCHIVE_BYTES) throw IOException("File exceeds 1 GB safety limit")
                            output.write(buffer, 0, count)
                        }
                        output.fd.sync()
                    }
                }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", target)
                DownloadedRepoFile(
                    displayLocation = target.absolutePath,
                    uri = uri,
                    mimeType = mimeType
                )
            }
        }
    }

    suspend fun downloadRepoLocally(
        context: Context,
        token: String?,
        owner: String,
        repo: String,
        branch: String,
        preserveRelativePaths: Set<String> = emptySet()
    ): LocalRepoCopy = withContext(Dispatchers.IO) {
        val repository = "$owner/$repo"
        val safeRepo = repository.replace('/', '_').replace(Regex("""[^A-Za-z0-9._-]"""), "_").ifBlank { "repo" }
        val safeBranch = branch.replace('/', '_').replace(Regex("""[^A-Za-z0-9._-]"""), "_").ifBlank { "main" }
        val zipName = "${repo.replace(Regex("""[^A-Za-z0-9._-]"""), "_")}-$safeBranch.zip"
        val zipUrl = "https://api.github.com/repos/$owner/$repo/zipball/${Uri.encode(branch, "/")}"

        val baseReposDir = File(
            context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir,
            "repos"
        ).apply { mkdirs() }
        val targetDir = File(baseReposDir, "$safeRepo/$safeBranch")
        val targetCanonical = targetDir.canonicalPath + File.separator
        val backups = mutableMapOf<String, ByteArray>()
        if (targetDir.exists() && preserveRelativePaths.isNotEmpty()) {
            preserveRelativePaths.forEach { rel ->
                val cleanRel = rel.trim().trimStart('/').replace('\\', '/')
                if (cleanRel.isBlank() || cleanRel.contains("..")) return@forEach
                val src = File(targetDir, cleanRel)
                if (src.exists() && src.isFile && src.length() <= 5L * 1024L * 1024L &&
                    src.canonicalPath.startsWith(targetCanonical)
                ) {
                    runCatching { src.readBytes() }.getOrNull()?.let { backups[cleanRel] = it }
                }
            }
        }

        val downloadedZip = downloadToDeviceDownloads(
            context = context,
            url = zipUrl,
            acceptHeader = "application/vnd.github+json",
            token = token,
            repository = repository,
            fileName = zipName
        )

        if (targetDir.exists()) targetDir.deleteRecursively()
        targetDir.mkdirs()

        val destCanonical = targetDir.canonicalPath + File.separator
        var extractedCount = 0
        var totalExtractedBytes = 0L

        context.contentResolver.openInputStream(downloadedZip.uri)?.use { stream ->
            java.util.zip.ZipInputStream(stream).use { zip ->
                val buffer = ByteArray(64 * 1024)
                var entry = zip.nextEntry
                while (entry != null) {
                    currentCoroutineContext().ensureActive()
                    if (!entry.isDirectory) {
                        // GitHub zipballs wrap everything inside a single top-level `<owner>-<repo>-<sha>/` folder.
                        val relative = entry.name.substringAfter('/', entry.name).trimStart('/')
                        if (relative.isNotBlank()) {
                            val outFile = File(targetDir, relative)
                            val outCanonical = outFile.canonicalPath
                            if (!outCanonical.startsWith(destCanonical)) {
                                throw IOException("Blocked unsafe path in archive: ${entry.name}")
                            }
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { out ->
                                var count = zip.read(buffer)
                                while (count > 0) {
                                    currentCoroutineContext().ensureActive()
                                    totalExtractedBytes += count
                                    if (totalExtractedBytes > MAX_ARCHIVE_BYTES) {
                                        throw IOException("Extracted repository exceeds 1 GB safety limit")
                                    }
                                    out.write(buffer, 0, count)
                                    count = zip.read(buffer)
                                }
                            }
                            extractedCount++
                        }
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        } ?: throw IOException("Unable to read downloaded repository ZIP")

        var restoredCount = 0
        backups.forEach { (rel, bytes) ->
            val dst = File(targetDir, rel)
            if (dst.canonicalPath.startsWith(destCanonical)) {
                runCatching {
                    dst.parentFile?.mkdirs()
                    dst.writeBytes(bytes)
                    restoredCount++
                }
            }
        }

        LocalRepoCopy(
            localDir = targetDir,
            fileCount = extractedCount,
            zipLocation = downloadedZip.displayLocation,
            zipUri = downloadedZip.uri,
            preservedCount = restoredCount
        )
    }
}
