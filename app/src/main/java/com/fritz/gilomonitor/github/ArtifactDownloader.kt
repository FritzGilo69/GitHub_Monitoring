package com.fritz.gilomonitor.github

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipFile

object ArtifactDownloader {
    private val client = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    suspend fun download(
        context: Context,
        url: String,
        token: String?,
        artifactId: Long,
        onProgress: (Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(url)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "GitMon-Android")
            .apply {
                if (url.startsWith("https://api.github.com/")) {
                    token?.takeIf { it.isNotBlank() }?.let { header("Authorization", "Bearer $it") }
                }
            }.build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("GitHub artifact download failed: HTTP ${response.code}")
            val body = response.body ?: throw IllegalStateException("GitHub returned an empty artifact")
            val directory = File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS)
                ?: context.filesDir, "gitmon-artifacts").apply { mkdirs() }
            val target = File(directory, "artifact-$artifactId.zip")
            val temp = File(directory, "artifact-$artifactId.zip.part")
            val total = body.contentLength()
            body.byteStream().use { input ->
                FileOutputStream(temp).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var copied = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        copied += count
                        if (total > 0L) onProgress(((copied * 100L) / total).toInt().coerceIn(0, 100))
                    }
                    output.fd.sync()
                }
            }
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            onProgress(100)
            target
        }
    }

    suspend fun extractFirstApk(context: Context, archive: File): File? = withContext(Dispatchers.IO) {
        val outputDirectory = File(context.cacheDir, "artifacts").apply { mkdirs() }
        ZipFile(archive).use { zip ->
            val entry = zip.entries().asSequence()
                .firstOrNull { !it.isDirectory && it.name.endsWith(".apk", ignoreCase = true) }
                ?: return@withContext null
            if (entry.size > 512L * 1024L * 1024L) throw IllegalStateException("APK entry exceeds the 512 MB safety limit")
            val output = File(outputDirectory, "artifact-${archive.nameWithoutExtension}.apk")
            zip.getInputStream(entry).use { input ->
                FileOutputStream(output).use { stream ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > 512L * 1024L * 1024L) throw IllegalStateException("Extracted APK exceeds the 512 MB safety limit")
                        stream.write(buffer, 0, count)
                    }
                    stream.fd.sync()
                }
            }
            output
        }
    }
}
