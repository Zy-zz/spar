package app.spar

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale
import kotlin.coroutines.coroutineContext

@Serializable
internal data class GitHubAsset(
    val name: String,
    @SerialName("browser_download_url") val downloadUrl: String,
    val size: Long = 0L,
)

@Serializable
internal data class GitHubRelease(
    @SerialName("tag_name") val tagName: String,
    val name: String? = null,
    val body: String? = null,
    @SerialName("html_url") val htmlUrl: String = "",
    val assets: List<GitHubAsset> = emptyList(),
)

internal data class ReleaseInfo(
    val version: String,
    val tag: String,
    val title: String,
    val notes: String,
    val pageUrl: String,
    val apkUrl: String?,
    val apkSize: Long,
)

internal sealed interface UpdateStatus {
    data object Idle : UpdateStatus
    data object Checking : UpdateStatus
    data class UpToDate(val latest: ReleaseInfo) : UpdateStatus
    data object NoRelease : UpdateStatus
    data class Available(val release: ReleaseInfo) : UpdateStatus
    data class Downloading(val release: ReleaseInfo, val progress: Float?) : UpdateStatus
    data class ReadyToInstall(val release: ReleaseInfo, val apkPath: String, val needsPermission: Boolean) : UpdateStatus
    data class Failed(val message: String) : UpdateStatus
}

private data class SemVer(val major: Int, val minor: Int, val patch: Int, val pre: String?) : Comparable<SemVer> {
    override fun compareTo(other: SemVer): Int {
        compareValues(major, other.major).let { if (it != 0) return it }
        compareValues(minor, other.minor).let { if (it != 0) return it }
        compareValues(patch, other.patch).let { if (it != 0) return it }
        if (pre == null && other.pre == null) return 0
        if (pre == null) return 1
        if (other.pre == null) return -1
        val a = pre.split('.')
        val b = other.pre.split('.')
        val count = maxOf(a.size, b.size)
        for (i in 0 until count) {
            if (i >= a.size) return -1
            if (i >= b.size) return 1
            val left = a[i]
            val right = b[i]
            val leftNum = left.toIntOrNull()
            val rightNum = right.toIntOrNull()
            val cmp = when {
                leftNum != null && rightNum != null -> leftNum.compareTo(rightNum)
                leftNum != null -> -1
                rightNum != null -> 1
                else -> left.compareTo(right)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }

    companion object {
        fun parse(raw: String): SemVer? {
            val cleaned = SparUpdater.normalizeVersion(raw).substringBefore('+')
            if (cleaned.isEmpty()) return null
            val dash = cleaned.indexOf('-')
            val coreText = if (dash >= 0) cleaned.substring(0, dash) else cleaned
            val pre = if (dash >= 0) cleaned.substring(dash + 1).takeIf { it.isNotEmpty() } else null
            val parts = coreText.split('.')
            if (parts.size !in 2..3) return null
            val numbers = parts.map { part -> part.toIntOrNull()?.takeIf { it >= 0 } ?: return null }
            return SemVer(numbers[0], numbers[1], numbers.getOrElse(2) { 0 }, pre)
        }
    }
}

internal object SparUpdater {
    const val REPO = "Zy-zz/spar"
    const val API_URL = "https://api.github.com/repos/$REPO/releases/latest"
    const val RELEASES_URL = "https://github.com/$REPO/releases/latest"

    fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V")

    fun isNewerVersion(remote: String, current: String): Boolean {
        val remoteVer = SemVer.parse(remote) ?: return false
        val currentVer = SemVer.parse(current) ?: return false
        return remoteVer > currentVer
    }

    fun parseRelease(json: String): ReleaseInfo {
        val dto = ledgerJson.decodeFromString<GitHubRelease>(json)
        val version = normalizeVersion(dto.tagName)
        val apk = dto.assets.firstOrNull {
            it.name.lowercase(Locale.ROOT).endsWith(".apk") && it.downloadUrl.startsWith("https://")
        }
        val safePage = dto.htmlUrl.takeIf { it.startsWith("https://") } ?: RELEASES_URL
        return ReleaseInfo(
            version = version.ifBlank { dto.tagName.trim() },
            tag = dto.tagName.trim(),
            title = dto.name?.trim().orEmpty().ifBlank { dto.tagName.trim() },
            notes = dto.body.orEmpty().trim(),
            pageUrl = safePage,
            apkUrl = apk?.downloadUrl,
            apkSize = apk?.size ?: 0L,
        )
    }

    suspend fun checkLatest(currentVersion: String = BuildConfig.VERSION_NAME): UpdateStatus = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            connection = (URI(API_URL).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                setRequestProperty("User-Agent", "Spar-Android/$currentVersion")
            }
            val code = connection.responseCode
            when (code) {
                HttpURLConnection.HTTP_NOT_FOUND -> UpdateStatus.NoRelease
                HttpURLConnection.HTTP_FORBIDDEN, 429 -> UpdateStatus.Failed("GitHub 请求过于频繁，请稍后再试或前往发布页")
                in 200..299 -> {
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    val release = parseRelease(body)
                    if (isNewerVersion(release.version, currentVersion)) UpdateStatus.Available(release)
                    else UpdateStatus.UpToDate(release)
                }
                else -> UpdateStatus.Failed("检查更新失败（$code）")
            }
        } catch (_: IOException) {
            UpdateStatus.Failed("暂时无法连接 GitHub，请检查网络或前往发布页")
        } catch (_: Exception) {
            UpdateStatus.Failed("版本信息解析失败，请稍后重试")
        } finally {
            connection?.disconnect()
        }
    }

    suspend fun downloadApk(
        context: Context,
        release: ReleaseInfo,
        onProgress: (Float?) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val url = release.apkUrl?.takeIf { it.startsWith("https://") }
            ?: throw IllegalStateException("该版本未提供可直接下载的 APK 文件")
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        updatesDir.listFiles()?.forEach { file ->
            if (file.name.endsWith(".apk") || file.name.endsWith(".part")) file.delete()
        }
        val safeName = "spar-${release.version.replace(Regex("[^A-Za-z0-9._-]"), "_")}.apk"
        val partFile = File(updatesDir, "$safeName.part")
        val finalFile = File(updatesDir, safeName)
        var connection: HttpURLConnection? = null
        var completed = false
        try {
            connection = openHttpsFollowingRedirects(url) {
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "Spar-Android/${BuildConfig.VERSION_NAME}")
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IOException("下载安装包失败（$code）")
            }
            val total = connection.contentLengthLong
            onProgress(if (total > 0) 0f else null)
            connection.inputStream.use { input ->
                partFile.outputStream().use { output ->
                    val buffer = ByteArray(16 * 1024)
                    var readTotal = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        readTotal += read
                        if (total > 0) {
                            onProgress((readTotal.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                    output.flush()
                }
            }
            if (finalFile.exists()) finalFile.delete()
            check(partFile.renameTo(finalFile)) { "无法保存安装包" }
            completed = true
            finalFile
        } finally {
            connection?.disconnect()
            if (!completed) partFile.delete()
        }
    }

    fun installApk(context: Context, apkFile: File): Boolean {
        if (!context.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        return true
    }

    fun openReleasePage(context: Context, url: String = RELEASES_URL) {
        val safeUrl = url.takeIf { it.startsWith("https://") } ?: RELEASES_URL
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            // 极简系统镜像无浏览器时静默忽略。
        }
    }

    private suspend fun openHttpsFollowingRedirects(
        startUrl: String,
        maxRedirects: Int = 5,
        configure: HttpURLConnection.() -> Unit,
    ): HttpURLConnection {
        var current = startUrl
        repeat(maxRedirects + 1) {
            coroutineContext.ensureActive()
            val uri = URI(current)
            if (!uri.scheme.equals("https", ignoreCase = true)) {
                throw IOException("仅允许通过 HTTPS 下载安装包")
            }
            val conn = (uri.toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                configure()
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) throw IOException("下载重定向无效")
                current = uri.resolve(location).toString()
            } else {
                return conn
            }
        }
        throw IOException("下载重定向次数过多")
    }

    fun formatSize(bytes: Long): String = when {
        bytes <= 0L -> ""
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    }
}
