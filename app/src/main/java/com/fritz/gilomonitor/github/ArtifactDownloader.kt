package com.fritz.gilomonitor.github

import android.content.Context
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.ensureActive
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
    ): File = suspendCancellableCoroutine { continuation ->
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
                        if (total <= 0L) onProgress(-1)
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
                                    if (total > 0L) onProgress(((copied * 100L) / total).toInt().coerceIn(0, 100))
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
                        onProgress(100)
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

    suspend fun extractFirstApk(context: Context, archive: File): File? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val outputDirectory = File(context.cacheDir, "artifacts").apply { mkdirs() }
            ZipFile(archive).use { zip ->
                val entry = zip.entries().asSequence()
                    .firstOrNull { !it.isDirectory && it.name.endsWith(".apk", ignoreCase = true) }
                    ?: return@withContext null
                if (entry.size > 512L * 1024L * 1024L) throw IllegalStateException("APK entry exceeds the 512 MB safety limit")
                val output = File(outputDirectory, "artifact-${archive.nameWithoutExtension}.apk")
                val temp = File(outputDirectory, output.name + ".part")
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
            }
        }
}
