package com.fritz.gilomonitor.github

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.net.Uri
import android.util.Base64
import android.util.Xml
import androidx.core.graphics.PathParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.FileOutputStream
import java.io.StringReader
import java.util.concurrent.TimeUnit

internal data class ManifestIconRef(
    val type: String, // "mipmap" or "drawable"
    val name: String
)

internal data class AdaptiveIconRefs(
    val background: String?,
    val foreground: String?
)

internal data class VectorPathSpec(
    val pathData: String,
    val fillColor: String? = null,
    val fillAlpha: Float = 1f,
    val fillType: String? = null,
    val strokeColor: String? = null,
    val strokeAlpha: Float = 1f,
    val strokeWidth: Float = 0f,
    val strokeLineCap: String? = null,
    val strokeLineJoin: String? = null,
    val gradientColors: List<String> = emptyList()
)

object RepoAppIconFetcher {
    private val httpClient = OkHttpClient.Builder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    fun iconFile(context: Context, repository: String): File {
        val safeRepo = repository.replace('/', '_').replace(Regex("""[^A-Za-z0-9._-]"""), "_").ifBlank { "repo" }
        val dir = File(context.filesDir, "repo_icons").apply { mkdirs() }
        return File(dir, "$safeRepo.png")
    }

    internal fun parseManifestIconRef(manifestXml: String): ManifestIconRef? {
        val iconAttr = Regex("""android:icon\s*=\s*["']@(mipmap|drawable)/([A-Za-z0-9_.-]+)["']""")
            .find(manifestXml)
            ?: Regex("""android:roundIcon\s*=\s*["']@(mipmap|drawable)/([A-Za-z0-9_.-]+)["']""")
                .find(manifestXml)
            ?: return null
        return ManifestIconRef(iconAttr.groupValues[1], iconAttr.groupValues[2])
    }

    internal fun parseColorsXml(colorsXml: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        Regex("""<color\s+name\s*=\s*["']([^"']+)["']\s*>([^<]+)</color>""")
            .findAll(colorsXml)
            .forEach { match ->
                val value = match.groupValues[2].trim()
                if (value.isNotEmpty()) map[match.groupValues[1].trim()] = value
            }
        return map
    }

    internal fun parseAdaptiveIconRefs(xml: String): AdaptiveIconRefs? {
        if (!xml.contains("<adaptive-icon", ignoreCase = true)) return null
        val bg = Regex("""<background\b[^>]*android:drawable\s*=\s*["']([^"']+)["']""")
            .find(xml)?.groupValues?.getOrNull(1)
        val fg = Regex("""<foreground\b[^>]*android:drawable\s*=\s*["']([^"']+)["']""")
            .find(xml)?.groupValues?.getOrNull(1)
        return if (bg != null || fg != null) AdaptiveIconRefs(bg, fg) else null
    }

    internal fun parseColorValue(raw: String?, colors: Map<String, String> = emptyMap()): Int? {
        var value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (value.startsWith("@color/")) {
            value = colors[value.removePrefix("@color/")]?.trim() ?: return null
        }
        return when {
            value.equals("@android:color/white", ignoreCase = true) -> Color.WHITE
            value.equals("@android:color/black", ignoreCase = true) -> Color.BLACK
            value.equals("@android:color/transparent", ignoreCase = true) -> Color.TRANSPARENT
            value.startsWith("#") -> {
                val hex = value.substring(1)
                val normalized = when (hex.length) {
                    3 -> "#FF${hex[0]}${hex[0]}${hex[1]}${hex[1]}${hex[2]}${hex[2]}"
                    4 -> "#${hex[0]}${hex[0]}${hex[1]}${hex[1]}${hex[2]}${hex[2]}${hex[3]}${hex[3]}"
                    6 -> "#FF$hex"
                    8 -> "#$hex"
                    else -> value
                }
                runCatching { Color.parseColor(normalized) }.getOrNull()
            }
            else -> null
        }
    }

    suspend fun ensureRepoIcon(
        context: Context,
        api: GitHubApi,
        owner: String,
        repo: String,
        branch: String,
        ownerAvatarUrl: String? = null,
        localDirPath: String? = null,
        forceRefresh: Boolean = false
    ): String? = withContext(Dispatchers.IO) {
        val repository = "$owner/$repo"
        val prefs = context.getSharedPreferences("gitmon_repositories", Context.MODE_PRIVATE)
        val targetFile = iconFile(context, repository)
        val refStamp = "$branch:${ownerAvatarUrl.orEmpty()}"
        if (!forceRefresh &&
            targetFile.exists() &&
            targetFile.length() > 0L &&
            prefs.getString("repo_icon_ref:$repository", null) == refStamp
        ) {
            prefs.edit().putString("repo_icon_path:$repository", targetFile.absolutePath).apply()
            return@withContext targetFile.absolutePath
        }

        val localDir = localDirPath?.let(::File)?.takeIf { it.exists() && it.isDirectory }
        val fetcher = RepoResourceReader(api, owner, repo, branch, localDir)

        val bitmap = resolveAndroidAppIconBitmap(fetcher)
            ?: resolveCommonRepoAssetBitmap(fetcher)
            ?: downloadAvatarBitmap(ownerAvatarUrl ?: "https://github.com/$owner.png?size=128")

        if (bitmap != null) {
            runCatching {
                FileOutputStream(targetFile).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    out.fd.sync()
                }
            }.onSuccess {
                prefs.edit()
                    .putString("repo_icon_path:$repository", targetFile.absolutePath)
                    .putString("repo_icon_ref:$repository", refStamp)
                    .apply()
                return@withContext targetFile.absolutePath
            }
        }
        prefs.getString("repo_icon_path:$repository", null)
            ?.takeIf { File(it).exists() && File(it).length() > 0L }
    }

    private suspend fun resolveAndroidAppIconBitmap(fetcher: RepoResourceReader): Bitmap? {
        val modules = mutableListOf("app")
        for (settingsFile in listOf("settings.gradle.kts", "settings.gradle")) {
            val script = fetcher.readText(settingsFile) ?: continue
            AndroidProjectDetection.includedModulePaths(script)
                .filterNot { it in modules }
                .forEach { modules += it }
            break
        }
        val candidateModules = (modules + listOf("android", "mobile")).distinct()

        for (module in candidateModules.take(5)) {
            val manifestXml = fetcher.readText("$module/src/main/AndroidManifest.xml") ?: continue
            val resRoot = "$module/src/main/res"
            val colors = fetcher.readText("$resRoot/values/colors.xml")
                ?.let(::parseColorsXml).orEmpty()
            val iconRef = parseManifestIconRef(manifestXml) ?: ManifestIconRef("mipmap", "ic_launcher")

            val anyDpiCandidates = listOf(
                "$resRoot/${iconRef.type}-anydpi-v26/${iconRef.name}.xml",
                "$resRoot/${iconRef.type}-anydpi/${iconRef.name}.xml",
                "$resRoot/${iconRef.type}/${iconRef.name}.xml",
                "$resRoot/mipmap-anydpi-v26/ic_launcher.xml"
            ).distinct()

            for (path in anyDpiCandidates) {
                val xml = fetcher.readText(path) ?: continue
                val adaptive = parseAdaptiveIconRefs(xml)
                if (adaptive != null) {
                    val composed = renderAdaptiveIcon(fetcher, resRoot, adaptive, colors)
                    if (composed != null) return composed
                } else if (xml.contains("<vector", ignoreCase = true)) {
                    val vectorBitmap = renderVectorXmlToBitmap(xml, colors, sizePx = 192, cropAdaptiveSafeZone = false)
                    if (vectorBitmap != null) return vectorBitmap
                }
            }

            val rasterBitmap = loadResourceDrawableOrBitmap(
                fetcher = fetcher,
                resRoot = resRoot,
                reference = "@${iconRef.type}/${iconRef.name}",
                colors = colors,
                sizePx = 192,
                cropAdaptiveSafeZone = false
            )
            if (rasterBitmap != null) return rasterBitmap
        }
        return null
    }

    private suspend fun renderAdaptiveIcon(
        fetcher: RepoResourceReader,
        resRoot: String,
        adaptive: AdaptiveIconRefs,
        colors: Map<String, String>
    ): Bitmap? {
        val sizePx = 192
        val fgBitmap = adaptive.foreground?.let { fgRef ->
            loadResourceDrawableOrBitmap(fetcher, resRoot, fgRef, colors, sizePx, cropAdaptiveSafeZone = true)
        }
        val bgColor = parseColorValue(adaptive.background, colors)
        val bgBitmap = if (bgColor == null) {
            adaptive.background?.let { bgRef ->
                loadResourceDrawableOrBitmap(fetcher, resRoot, bgRef, colors, sizePx, cropAdaptiveSafeZone = false)
            }
        } else null

        if (fgBitmap == null && bgBitmap == null && bgColor == null) return null

        val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        if (bgColor != null) {
            canvas.drawColor(bgColor)
        } else if (bgBitmap != null) {
            canvas.drawBitmap(bgBitmap, null, RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        }
        if (fgBitmap != null) {
            canvas.drawBitmap(fgBitmap, null, RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        }
        return output
    }

    private suspend fun loadResourceDrawableOrBitmap(
        fetcher: RepoResourceReader,
        resRoot: String,
        reference: String,
        colors: Map<String, String>,
        sizePx: Int,
        cropAdaptiveSafeZone: Boolean
    ): Bitmap? {
        parseColorValue(reference, colors)?.let { colorInt ->
            return Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).also {
                Canvas(it).drawColor(colorInt)
            }
        }
        val cleaned = reference.trim().removePrefix("@")
        val type = cleaned.substringBefore('/', "drawable")
        val name = cleaned.substringAfter('/', cleaned)
        val xmlPath = "$resRoot/$type/$name.xml"
        val xml = fetcher.readText(xmlPath)
        if (xml != null) {
            if (xml.contains("<vector", ignoreCase = true)) {
                return renderVectorXmlToBitmap(xml, colors, sizePx, cropAdaptiveSafeZone)
            }
            if (xml.contains("<inset", ignoreCase = true)) {
                val innerRef = Regex("""android:drawable\s*=\s*["']([^"']+)["']""").find(xml)?.groupValues?.getOrNull(1)
                if (innerRef != null && innerRef != reference) {
                    return loadResourceDrawableOrBitmap(fetcher, resRoot, innerRef, colors, sizePx, cropAdaptiveSafeZone)
                }
            }
            if (xml.contains("<shape", ignoreCase = true)) {
                val solid = Regex("""<solid\b[^>]*android:color\s*=\s*["']([^"']+)["']""").find(xml)?.groupValues?.getOrNull(1)
                parseColorValue(solid, colors)?.let { colorInt ->
                    return Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).also {
                        Canvas(it).drawColor(colorInt)
                    }
                }
            }
        }

        val densityFolders = if (type == "mipmap") {
            listOf("mipmap-xxxhdpi", "mipmap-xxhdpi", "mipmap-xhdpi", "mipmap-hdpi", "mipmap-mdpi", "mipmap")
        } else {
            listOf("drawable-xxxhdpi", "drawable-xxhdpi", "drawable-xhdpi", "drawable-hdpi", "drawable")
        }
        for (folder in densityFolders) {
            for (ext in listOf("png", "webp", "jpg")) {
                val bytes = fetcher.readBytes("$resRoot/$folder/$name.$ext") ?: continue
                val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
                if (!cropAdaptiveSafeZone) return decoded
                val inset = (decoded.width * 0.10f).toInt()
                val cropW = (decoded.width - inset * 2).coerceAtLeast(1)
                val cropH = (decoded.height - inset * 2).coerceAtLeast(1)
                return runCatching { Bitmap.createBitmap(decoded, inset, inset, cropW, cropH) }.getOrDefault(decoded)
            }
        }
        return null
    }

    private suspend fun resolveCommonRepoAssetBitmap(fetcher: RepoResourceReader): Bitmap? {
        val candidates = listOf(
            "app/ic_launcher-playstore.png",
            "ic_launcher-playstore.png",
            "fastlane/metadata/android/en-US/images/icon.png",
            "assets/icon.png",
            "assets/images/icon.png",
            "icon.png",
            "logo.png"
        )
        for (path in candidates) {
            val bytes = fetcher.readBytes(path) ?: continue
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (decoded != null) return decoded
        }
        return null
    }

    private fun downloadAvatarBitmap(url: String): Bitmap? = runCatching {
        val request = Request.Builder().url(url).header("User-Agent", "GitMon-Android").build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@runCatching null
            val bytes = response.body?.bytes() ?: return@runCatching null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
    }.getOrNull()

    private fun renderVectorXmlToBitmap(
        xml: String,
        colors: Map<String, String>,
        sizePx: Int,
        cropAdaptiveSafeZone: Boolean
    ): Bitmap? = runCatching {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(xml))

        var viewportWidth = 108f
        var viewportHeight = 108f
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        var viewportApplied = false

        fun attr(name: String): String? {
            for (i in 0 until parser.attributeCount) {
                val attrName = parser.getAttributeName(i)
                if (attrName == name || attrName.endsWith(":$name")) {
                    return parser.getAttributeValue(i)
                }
            }
            return null
        }

        val groupStack = ArrayDeque<String>()
        var currentPathSpec: VectorPathSpec? = null
        val gradientColors = mutableListOf<String>()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "vector" -> {
                            viewportWidth = attr("viewportWidth")?.toFloatOrNull() ?: 108f
                            viewportHeight = attr("viewportHeight")?.toFloatOrNull() ?: 108f
                            if (!viewportApplied) {
                                if (cropAdaptiveSafeZone && viewportWidth >= 96f && viewportHeight >= 96f) {
                                    // Crop outer 10% bleed of adaptive-icon foregrounds so safe-zone icons frame cleanly.
                                    val marginX = viewportWidth * 0.10f
                                    val marginY = viewportHeight * 0.10f
                                    val visibleW = (viewportWidth - marginX * 2f).coerceAtLeast(1f)
                                    val visibleH = (viewportHeight - marginY * 2f).coerceAtLeast(1f)
                                    canvas.scale(sizePx / visibleW, sizePx / visibleH)
                                    canvas.translate(-marginX, -marginY)
                                } else {
                                    canvas.scale(sizePx / viewportWidth.coerceAtLeast(1f), sizePx / viewportHeight.coerceAtLeast(1f))
                                }
                                viewportApplied = true
                            }
                        }
                        "group" -> {
                            groupStack.addLast("group")
                            canvas.save()
                            val pivotX = attr("pivotX")?.toFloatOrNull() ?: 0f
                            val pivotY = attr("pivotY")?.toFloatOrNull() ?: 0f
                            val translateX = attr("translateX")?.toFloatOrNull() ?: 0f
                            val translateY = attr("translateY")?.toFloatOrNull() ?: 0f
                            val rotation = attr("rotation")?.toFloatOrNull() ?: 0f
                            val scaleX = attr("scaleX")?.toFloatOrNull() ?: 1f
                            val scaleY = attr("scaleY")?.toFloatOrNull() ?: 1f
                            canvas.translate(translateX, translateY)
                            if (rotation != 0f || scaleX != 1f || scaleY != 1f) {
                                canvas.translate(pivotX, pivotY)
                                if (rotation != 0f) canvas.rotate(rotation)
                                if (scaleX != 1f || scaleY != 1f) canvas.scale(scaleX, scaleY)
                                canvas.translate(-pivotX, -pivotY)
                            }
                        }
                        "path" -> {
                            gradientColors.clear()
                            val pathData = attr("pathData").orEmpty()
                            currentPathSpec = if (pathData.isNotBlank()) {
                                VectorPathSpec(
                                    pathData = pathData,
                                    fillColor = attr("fillColor"),
                                    fillAlpha = attr("fillAlpha")?.toFloatOrNull() ?: 1f,
                                    fillType = attr("fillType"),
                                    strokeColor = attr("strokeColor"),
                                    strokeAlpha = attr("strokeAlpha")?.toFloatOrNull() ?: 1f,
                                    strokeWidth = attr("strokeWidth")?.toFloatOrNull() ?: 0f,
                                    strokeLineCap = attr("strokeLineCap"),
                                    strokeLineJoin = attr("strokeLineJoin")
                                )
                            } else null
                        }
                        "item" -> {
                            if (currentPathSpec != null) {
                                attr("color")?.let { gradientColors += it }
                            }
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "path" -> {
                            currentPathSpec?.let { spec ->
                                drawVectorPath(canvas, spec.copy(gradientColors = gradientColors.toList()), colors)
                            }
                            currentPathSpec = null
                            gradientColors.clear()
                        }
                        "group" -> {
                            if (groupStack.isNotEmpty()) {
                                groupStack.removeLast()
                                canvas.restore()
                            }
                        }
                    }
                }
            }
            event = parser.next()
        }
        bitmap
    }.getOrNull()

    private fun drawVectorPath(canvas: Canvas, spec: VectorPathSpec, colors: Map<String, String>) {
        val path: Path = runCatching { PathParser.createPathFromPathData(spec.pathData) }.getOrNull() ?: return
        if (spec.fillType.equals("evenOdd", ignoreCase = true)) {
            path.fillType = Path.FillType.EVEN_ODD
        }

        val resolvedFill = parseColorValue(spec.fillColor, colors)
        if (resolvedFill != null && Color.alpha(resolvedFill) > 0) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = resolvedFill
                alpha = ((Color.alpha(resolvedFill) * spec.fillAlpha).toInt()).coerceIn(0, 255)
            }
            canvas.drawPath(path, paint)
        } else if (spec.gradientColors.size >= 2) {
            val parsedStops = spec.gradientColors.mapNotNull { parseColorValue(it, colors) }
            if (parsedStops.size >= 2) {
                val bounds = RectF()
                @Suppress("DEPRECATION")
                path.computeBounds(bounds, true)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    shader = LinearGradient(
                        bounds.left, bounds.top, bounds.right, bounds.bottom,
                        parsedStops.toIntArray(), null, Shader.TileMode.CLAMP
                    )
                    alpha = (255 * spec.fillAlpha).toInt().coerceIn(0, 255)
                }
                canvas.drawPath(path, paint)
            }
        }

        val resolvedStroke = parseColorValue(spec.strokeColor, colors)
        if (resolvedStroke != null && spec.strokeWidth > 0f && Color.alpha(resolvedStroke) > 0) {
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                color = resolvedStroke
                alpha = ((Color.alpha(resolvedStroke) * spec.strokeAlpha).toInt()).coerceIn(0, 255)
                strokeWidth = spec.strokeWidth
                strokeCap = when (spec.strokeLineCap?.lowercase()) {
                    "round" -> Paint.Cap.ROUND
                    "square" -> Paint.Cap.SQUARE
                    else -> Paint.Cap.BUTT
                }
                strokeJoin = when (spec.strokeLineJoin?.lowercase()) {
                    "round" -> Paint.Join.ROUND
                    "bevel" -> Paint.Join.BEVEL
                    else -> Paint.Join.MITER
                }
            }
            canvas.drawPath(path, strokePaint)
        }
    }

    private class RepoResourceReader(
        private val api: GitHubApi,
        private val owner: String,
        private val repo: String,
        private val branch: String,
        private val localDir: File?
    ) {
        private val missedPaths = mutableSetOf<String>()

        suspend fun readText(path: String): String? {
            localDir?.let { dir ->
                val local = File(dir, path)
                if (local.exists() && local.isFile) {
                    return runCatching { local.readText(Charsets.UTF_8) }.getOrNull()
                }
            }
            if (path in missedPaths) return null
            val bytes = fetchGitHubBytes(path) ?: run {
                missedPaths += path
                return null
            }
            return runCatching { bytes.toString(Charsets.UTF_8) }.getOrNull()
        }

        suspend fun readBytes(path: String): ByteArray? {
            localDir?.let { dir ->
                val local = File(dir, path)
                if (local.exists() && local.isFile) {
                    return runCatching { local.readBytes() }.getOrNull()
                }
            }
            if (path in missedPaths) return null
            return fetchGitHubBytes(path) ?: run {
                missedPaths += path
                null
            }
        }

        private suspend fun fetchGitHubBytes(path: String): ByteArray? = try {
            val response = api.fileContent(owner, repo, Uri.encode(path, "/"), branch)
            val content = response.content
            if (!content.isNullOrBlank() && response.encoding.equals("base64", true)) {
                Base64.decode(content.replace("\n", ""), Base64.DEFAULT)
            } else if (!response.download_url.isNullOrBlank()) {
                val request = Request.Builder().url(response.download_url)
                    .header("User-Agent", "GitMon-Android").build()
                httpClient.newCall(request).execute().use { dl ->
                    if (dl.isSuccessful) dl.body?.bytes() else null
                }
            } else {
                content?.toByteArray(Charsets.UTF_8)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
    }
}
