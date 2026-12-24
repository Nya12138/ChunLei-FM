package com.chunlei.radio.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile
import kotlin.coroutines.coroutineContext

/**
 * GitHub Release 版本更新：
 *  - 检测仓库最新正式 Release（releases/latest），读取 tag_name 与 https 的 .apk 资产；
 *  - 版本比较为纯函数 [isNewerVersion] / [sanitizeApkName]（忽略前导 v、按数字段比较，可 JVM 单测）；
 *  - 下载到 filesDir/updates/<apk 名>：.part → 校验总长度一致 + ZIP 可解析含 AndroidManifest.xml → 原子改名；
 *  - 通过 FileProvider 把 APK 交给系统安装器；Android 8+ 未授权「安装未知应用」时先跳系统设置页。
 */
object GitHubUpdate {
    private const val OWNER = "Nya12138"
    private const val REPO = "ChunLei-FM"
    private const val API_LATEST = "https://api.github.com/repos/$OWNER/$REPO/releases/latest"
    private const val UA = "ChunLeiRadio-Updater"
    private const val MAX_APK_BYTES = 200L * 1024 * 1024

    data class ReleaseInfo(
        val tag: String,
        val name: String,
        val body: String,
        val apkUrl: String,
        val apkName: String,
        val sizeBytes: Long,
    )

    enum class InstallResult { LAUNCHED, NEED_PERMISSION, MISSING, FAILED }

    fun currentVersion(ctx: Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty()

    /** latestTag 是否比 currentVersion 新（忽略前导 v，按数字段逐段比较，缺位补 0；当前版本未知则不提示更新） */
    fun isNewerVersion(latestTag: String, currentVersion: String): Boolean {
        val a = parseVersion(latestTag)
        val b = parseVersion(currentVersion)
        if (b.isEmpty()) return false
        val n = maxOf(a.size, b.size)
        for (i in 0 until n) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    internal fun parseVersion(s: String): List<Int> =
        s.trim().trimStart('v', 'V').split('.', '-', '+', '_', ' ')
            .mapNotNull { part -> Regex("^\\d+").find(part)?.value?.toIntOrNull() }

    /** APK 文件名安全化：只留字母数字 . _ -；非法/不以 .apk 结尾时用 ChunLei-radio-<tag>.apk */
    internal fun sanitizeApkName(name: String, tag: String): String {
        val base = name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_")
        return if (base.isNotBlank() && base.endsWith(".apk", ignoreCase = true)) base
        else "ChunLei-radio-${tag.trimStart('v', 'V').replace(Regex("[^A-Za-z0-9._-]"), "_")}.apk"
    }

    suspend fun fetchLatest(): ReleaseInfo? = withContext(Dispatchers.IO) {
        coroutineContext.ensureActive()
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(API_LATEST).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 20_000
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", UA)
            }
            if (conn.responseCode != 200) return@withContext null
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            coroutineContext.ensureActive()
            val o = JSONObject(text)
            val tag = o.optString("tag_name", "").trim()
            if (tag.isBlank()) return@withContext null
            val assets = o.optJSONArray("assets")
            var apkUrl = ""
            var apkName = ""
            var size = 0L
            if (assets != null) {
                for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    val n = a.optString("name", "")
                    val u = a.optString("browser_download_url", "")
                    if (n.endsWith(".apk", ignoreCase = true) && u.startsWith("https://")) {
                        apkUrl = u
                        apkName = n
                        size = a.optLong("size", 0L)
                        if (n.contains("radio", ignoreCase = true)) break
                    }
                }
            }
            if (apkUrl.isBlank()) return@withContext null
            ReleaseInfo(
                tag = tag,
                name = o.optString("name", tag),
                body = o.optString("body", ""),
                apkUrl = apkUrl,
                apkName = sanitizeApkName(apkName, tag),
                sizeBytes = size,
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    fun updatesDir(ctx: Context): File = File(ctx.applicationContext.filesDir, "updates").apply { mkdirs() }

    /** 本地是否已有与 Release 匹配的完整 APK（长度匹配 + ZIP 可解析且含 AndroidManifest.xml） */
    fun cachedApk(ctx: Context, rel: ReleaseInfo): File? {
        val f = File(updatesDir(ctx), rel.apkName)
        if (!f.isFile || f.length() <= 100_000L) return null
        if (rel.sizeBytes > 0 && f.length() != rel.sizeBytes) return null
        return f.takeIf { isValidApk(it) }
    }

    /** 清掉已下载包与临时文件（当前已是新版时可回收空间） */
    fun clearDownloads(ctx: Context) {
        runCatching {
            updatesDir(ctx).listFiles()?.forEach { f ->
                val n = f.name.lowercase()
                if (n.endsWith(".apk") || n.endsWith(".part")) f.delete()
            }
        }
    }

    /** 下载 APK 到 filesDir/updates：清理旧包/残留 .part，下载完校验总长度 + ZIP 可解析再原子改名；失败/取消清理 */
    suspend fun download(
        ctx: Context,
        rel: ReleaseInfo,
        onProgress: (done: Long, total: Long) -> Unit,
    ): File? = withContext(Dispatchers.IO) {
        coroutineContext.ensureActive()
        val dir = updatesDir(ctx)
        runCatching {
            dir.listFiles()?.forEach { f ->
                val n = f.name.lowercase()
                if (f.name != rel.apkName && (n.endsWith(".apk") || n.endsWith(".part"))) f.delete()
            }
        }
        val dst = File(dir, rel.apkName)
        val part = File(dir, rel.apkName + ".part")
        runCatching { part.delete() }
        var conn: HttpURLConnection? = null
        var ok = false
        try {
            conn = (URL(rel.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "application/octet-stream")
            }
            if (conn.responseCode != 200) return@withContext null
            val total = when {
                conn.contentLengthLong > 0 -> conn.contentLengthLong
                rel.sizeBytes > 0 -> rel.sizeBytes
                else -> -1L
            }
            if (total > MAX_APK_BYTES) return@withContext null
            var done = 0L
            var lastNotified = 0L
            conn.inputStream.use { input ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive() // 取消（如离开/重复点击）尽快停止并清理 .part
                        val n = input.read(buf)
                        if (n < 0) break
                        done += n
                        if (done > MAX_APK_BYTES) return@withContext null
                        out.write(buf, 0, n)
                        if (done - lastNotified >= 128 * 1024 || done == total) {
                            lastNotified = done
                            onProgress(done, total)
                        }
                    }
                    out.flush()
                    runCatching { out.fd.sync() }
                }
            }
            if (done <= 100_000L) return@withContext null
            // 完整性：总长度必须与 Content-Length / Release asset size 一致（防无长度/分块/代理下截断）
            if (total > 0L && done != total) return@withContext null
            if (rel.sizeBytes > 0L && done != rel.sizeBytes) return@withContext null
            if (!isValidApk(part)) return@withContext null
            if (dst.exists()) dst.delete()
            if (!part.renameTo(dst)) return@withContext null
            onProgress(done, total.coerceAtLeast(done))
            ok = true
            dst
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { conn?.disconnect() }
            if (!ok) {
                runCatching { part.delete() }
                runCatching { if (dst.length() <= 0L) dst.delete() }
            }
        }
    }

    /** ZIP 校验：前 4 字节 PK 魔数 + ZipFile 可解析且包含 AndroidManifest.xml（比仅魔数更能识别截断/损坏） */
    private fun isValidApk(f: File): Boolean = runCatching {
        if (!f.isFile || f.length() < 4) return false
        val h = ByteArray(4)
        f.inputStream().use { it.read(h) }
        if (h[0] != 0x50.toByte() || h[1] != 0x4B.toByte()) return false
        ZipFile(f).use { z ->
            z.getEntry("AndroidManifest.xml") != null && z.size() > 0
        }
    }.getOrDefault(false)

    /** 调起系统安装器；Android 8+ 未授权「安装未知应用」时先跳系统设置页并返回 NEED_PERMISSION */
    fun launchInstall(ctx: Context, apk: File): InstallResult {
        if (!apk.isFile || apk.length() <= 100_000L) return InstallResult.MISSING
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            runCatching {
                val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(i)
            }
            return InstallResult.NEED_PERMISSION
        }
        return try {
            val uri: Uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
            InstallResult.LAUNCHED
        } catch (_: Throwable) {
            InstallResult.FAILED
        }
    }
}
