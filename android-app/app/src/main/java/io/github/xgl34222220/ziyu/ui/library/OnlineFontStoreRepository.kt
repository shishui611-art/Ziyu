package io.github.xgl34222220.ziyu.ui.library

import android.content.Context
import android.util.AtomicFile
import io.github.xgl34222220.ziyu.RootReplyJson
import io.github.xgl34222220.ziyu.RootShell
import io.github.xgl34222220.ziyu.ui.appearance.ThemeStoreDefaults
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal enum class OnlineFontMirrorMode(
    val id: String,
    val label: String,
    val prefix: String,
) {
    AUTO("auto", "自动选路", ""),
    DIRECT("direct", "GitHub 直连", ""),
    GHFAST("ghfast", "加速节点 1（ghfast）", "https://ghfast.top/"),
    GH_PROXY("ghproxy", "加速节点 2（gh-proxy）", "https://gh-proxy.com/"),
    GHPROXY_NET("ghproxynet", "加速节点 3（ghproxy.net）", "https://ghproxy.net/"),
    CUSTOM("custom", "自定义加速前缀", "");

    companion object {
        fun fromId(raw: String): OnlineFontMirrorMode =
            entries.firstOrNull { it.id == raw } ?: AUTO
    }
}

internal data class OnlineFontMirrorSettings(
    val mode: OnlineFontMirrorMode = OnlineFontMirrorMode.AUTO,
    val customPrefix: String = "",
)

internal data class OnlineFontItem(
    val id: String,
    val name: String,
    val englishName: String,
    val author: String,
    val category: String,
    val style: String,
    val description: String,
    val license: String,
    val repo: String,
    val stars: Int,
    val version: String,
    val supportsCjk: Boolean,
    val variable: Boolean,
    val weights: List<String>,
    val format: String,
    val preview: String,
    val previewDark: String,
    val downloadPath: String,
    val size: Long,
    val sha256: String,
    val tags: List<String>,
) {
    val searchText: String = buildString {
        append(id).append(' ').append(name).append(' ').append(englishName).append(' ')
        append(author).append(' ').append(style).append(' ').append(description).append(' ')
        append(license).append(' ').append(tags.joinToString(" "))
    }.lowercase(Locale.ROOT)

    val weightSummary: String
        get() = when {
            variable -> "可变字体"
            weights.size >= 2 -> "多字重 · ${weights.size} 档"
            else -> "单字重"
        }

    val categoryLabel: String
        get() = if (supportsCjk) "中文" else "英文 / 数字"
}

internal data class OnlineFontCatalogResult(
    val fonts: List<OnlineFontItem>,
    val updatedAt: String,
    val notice: String,
    val fromCache: Boolean,
    val routeLabel: String,
)

internal data class OnlineFontDownloadProgress(
    val doneBytes: Long,
    val totalBytes: Long,
    val bytesPerSecond: Long = 0L,
)

internal data class OnlineFontImportResult(
    val fontId: String,
    val displayName: String,
    val supportsCjk: Boolean,
    val duplicate: Boolean,
)

internal data class OnlineFontRouteProbe(
    val ok: Boolean,
    val routeLabel: String,
    val latencyMs: Long,
    val fontCount: Int = 0,
    val error: String = "",
)

private data class MirrorCandidate(
    val label: String,
    val prefix: String,
    val usePagesForStatic: Boolean,
)

internal class OnlineFontStoreRepository(private val context: Context) {
    private val configFile = File(context.noBackupFilesDir, "online-font-store.json")
    private val cacheDir = File(context.cacheDir, "online-font-store").apply { mkdirs() }
    private val previewDir = File(cacheDir, "previews").apply { mkdirs() }
    private val packageDir = File(cacheDir, "packages").apply { mkdirs() }
    private val previewSemaphore = Semaphore(4)
    private val previewLocks = Array(16) { Mutex() }

    fun settings(): OnlineFontMirrorSettings = runCatching {
        val obj = JSONObject(configFile.readText())
        OnlineFontMirrorSettings(
            mode = OnlineFontMirrorMode.fromId(obj.optString("mode", "auto")),
            customPrefix = obj.optString("customPrefix", ""),
        )
    }.getOrElse { OnlineFontMirrorSettings() }

    fun saveSettings(value: OnlineFontMirrorSettings): OnlineFontMirrorSettings {
        val cleanCustom = if (value.customPrefix.isBlank()) "" else normalizeProxyPrefix(value.customPrefix)
        val effectiveMode = if (value.mode == OnlineFontMirrorMode.CUSTOM && cleanCustom.isBlank()) {
            OnlineFontMirrorMode.AUTO
        } else {
            value.mode
        }
        val payload = JSONObject()
            .put("schema", 1)
            .put("mode", effectiveMode.id)
            .put("customPrefix", cleanCustom)
        writeAtomic(configFile, payload.toString())
        return OnlineFontMirrorSettings(effectiveMode, cleanCustom)
    }

    fun normalizeProxyPrefix(raw: String): String {
        val trimmed = raw.trim()
        require(trimmed.isNotEmpty()) { "请输入加速前缀地址" }
        require(trimmed.length <= 256 && trimmed.none { it.isWhitespace() || it.code < 32 }) {
            "加速前缀格式无效"
        }
        val withSlash = if (trimmed.endsWith('/')) trimmed else "$trimmed/"
        val uri = runCatching { URI(withSlash) }.getOrElse { throw IllegalArgumentException("加速前缀格式无效") }
        require(uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()) {
            "加速前缀仅支持 HTTPS 地址"
        }
        require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null) {
            "加速前缀不能包含账号或查询参数"
        }
        return withSlash
    }

    private fun candidates(settings: OnlineFontMirrorSettings = settings()): List<MirrorCandidate> {
        val proxies = listOf(
            MirrorCandidate(OnlineFontMirrorMode.GHFAST.label, OnlineFontMirrorMode.GHFAST.prefix, false),
            MirrorCandidate(OnlineFontMirrorMode.GH_PROXY.label, OnlineFontMirrorMode.GH_PROXY.prefix, false),
            MirrorCandidate(OnlineFontMirrorMode.GHPROXY_NET.label, OnlineFontMirrorMode.GHPROXY_NET.prefix, false),
        )
        val directPages = MirrorCandidate("GitHub Pages", "", true)
        val directRaw = MirrorCandidate("GitHub 直连", "", false)
        return when (settings.mode) {
            OnlineFontMirrorMode.AUTO -> {
                if (ThemeStoreDefaults.isMainlandChina() && !ThemeStoreDefaults.isVpnActive(context)) {
                    proxies + listOf(directPages, directRaw)
                } else {
                    listOf(directPages, directRaw) + proxies
                }
            }
            OnlineFontMirrorMode.DIRECT -> listOf(directPages, directRaw)
            OnlineFontMirrorMode.GHFAST -> listOf(proxies[0], directPages, directRaw)
            OnlineFontMirrorMode.GH_PROXY -> listOf(proxies[1], directPages, directRaw)
            OnlineFontMirrorMode.GHPROXY_NET -> listOf(proxies[2], directPages, directRaw)
            OnlineFontMirrorMode.CUSTOM -> {
                val clean = runCatching { normalizeProxyPrefix(settings.customPrefix) }.getOrNull()
                if (clean != null) listOf(MirrorCandidate("自定义加速", clean, false), directPages, directRaw)
                else listOf(directPages, directRaw) + proxies
            }
        }
    }

    private fun staticUrl(candidate: MirrorCandidate, relativePath: String): String {
        val cleanPath = validateRelativePath(relativePath)
        return when {
            candidate.prefix.isNotEmpty() -> "${candidate.prefix}$RAW_BASE_URL$cleanPath"
            candidate.usePagesForStatic -> "$PAGES_BASE_URL$cleanPath"
            else -> "$RAW_BASE_URL$cleanPath"
        }
    }

    private fun releaseUrl(candidate: MirrorCandidate, downloadPath: String): String {
        val cleanPath = validateRelativePath(downloadPath)
        require(cleanPath.startsWith("releases/download/")) { "字体下载地址不在官方 Releases 范围内" }
        val canonical = "$REPO_BASE_URL$cleanPath"
        return if (candidate.prefix.isNotEmpty()) "${candidate.prefix}$canonical" else canonical
    }

    suspend fun loadCatalog(forceRefresh: Boolean = false): OnlineFontCatalogResult = withContext(Dispatchers.IO) {
        trimCaches()
        val catalogFile = File(cacheDir, "fonts.json")
        val etagFile = File(cacheDir, "fonts.etag")
        val cachedRaw = catalogFile.takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }
        val cachedEtag = if (forceRefresh) null else etagFile.takeIf { it.isFile }?.let { runCatching { it.readText().trim() }.getOrNull() }?.takeIf { it.isNotEmpty() }

        var lastError: Exception? = null
        for (candidate in candidates()) {
            currentCoroutineContext().ensureActive()
            val url = staticUrl(candidate, "fonts.json")
            try {
                val headers = if (cachedRaw != null && cachedEtag != null) mapOf("If-None-Match" to cachedEtag) else emptyMap()
                openHttpsConnection(url, extraHeaders = headers, connectMs = 8_000, readMs = 15_000).useConnection { conn ->
                    val code = conn.responseCode
                    if (code == 304 && cachedRaw != null) {
                        val parsed = parseCatalog(cachedRaw, fromCache = false, routeLabel = candidate.label)
                        return@withContext parsed
                    }
                    require(code == 200) { "HTTP $code" }
                    val raw = conn.inputStream.use { readLimited(it, MAX_CATALOG_BYTES).toString(Charsets.UTF_8) }
                    val parsed = parseCatalog(raw, fromCache = false, routeLabel = candidate.label)
                    writeAtomic(catalogFile, raw)
                    conn.getHeaderField("ETag")?.trim()?.takeIf { it.isNotEmpty() }?.let { writeAtomic(etagFile, it) }
                    return@withContext parsed
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                lastError = error
            }
        }

        if (cachedRaw != null && System.currentTimeMillis() - catalogFile.lastModified() < CACHE_TTL_MS) {
            return@withContext parseCatalog(cachedRaw, fromCache = true, routeLabel = "离线缓存")
        }
        throw IOException(friendlyNetworkError(lastError, "无法连接在线字体库，请切换加速线路后重试"))
    }

    suspend fun probeRoute(settings: OnlineFontMirrorSettings): OnlineFontRouteProbe = withContext(Dispatchers.IO) {
        val candidate = candidates(settings).first()
        val url = staticUrl(candidate, "fonts.json")
        val started = System.nanoTime()
        try {
            openHttpsConnection(url, connectMs = 7_000, readMs = 10_000).useConnection { conn ->
                val code = conn.responseCode
                val latencyMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
                require(code == 200) { "HTTP $code" }
                val raw = conn.inputStream.use { readLimited(it, MAX_CATALOG_BYTES).toString(Charsets.UTF_8) }
                val parsed = parseCatalog(raw, fromCache = false, routeLabel = candidate.label)
                OnlineFontRouteProbe(
                    ok = true,
                    routeLabel = candidate.label,
                    latencyMs = latencyMs,
                    fontCount = parsed.fonts.size,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val latencyMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
            OnlineFontRouteProbe(
                ok = false,
                routeLabel = candidate.label,
                latencyMs = latencyMs,
                error = friendlyNetworkError(error, "线路不可达"),
            )
        }
    }

    suspend fun fetchPreview(relativePath: String): File? = previewSemaphore.withPermit {
        withContext(Dispatchers.IO) {
            if (relativePath.isBlank()) return@withContext null
            val cleanPath = runCatching { validateRelativePath(relativePath) }.getOrNull() ?: return@withContext null
            val key = sha256Hex(cleanPath.toByteArray()).take(32)
            previewLocks[(key.hashCode().ushr(1)) % previewLocks.size].withLock {
                val target = File(previewDir, "$key.png")
                if (target.isFile && target.length() in 64..MAX_PREVIEW_BYTES) return@withContext target
                val temp = File(previewDir, "$key.part")
                try {
                    for (candidate in candidates()) {
                        currentCoroutineContext().ensureActive()
                        val url = staticUrl(candidate, cleanPath)
                        val bytes = runCatching {
                            openHttpsConnection(url, connectMs = 8_000, readMs = 12_000).useConnection { conn ->
                                require(conn.responseCode == 200) { "HTTP ${conn.responseCode}" }
                                conn.inputStream.use { readLimited(it, MAX_PREVIEW_BYTES) }
                            }
                        }.getOrNull()
                        if (bytes != null && isValidImageHeader(bytes)) {
                            temp.writeBytes(bytes)
                            if (!temp.renameTo(target)) {
                                temp.copyTo(target, overwrite = true)
                                temp.delete()
                            }
                            return@withLock target
                        }
                    }
                    null
                } finally {
                    temp.delete()
                }
            }
        }
    }

    suspend fun downloadPackage(
        font: OnlineFontItem,
        onProgress: (OnlineFontDownloadProgress) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        require(font.size in 1L..MAX_PACKAGE_BYTES) { "字体包体积信息无效" }
        require(SHA256_REGEX.matches(font.sha256)) { "字体包校验摘要无效" }
        val target = File(packageDir, "${font.id}-${font.sha256.take(16)}.zip")
        if (target.isFile && target.length() == font.size && sha256File(target) == font.sha256) {
            onProgress(OnlineFontDownloadProgress(font.size, font.size, 0L))
            return@withContext target
        }
        target.delete()
        val temp = File(packageDir, "${target.name}.part")
        var lastError: Exception? = null
        for (candidate in candidates()) {
            currentCoroutineContext().ensureActive()
            val url = releaseUrl(candidate, font.downloadPath)
            temp.delete()
            try {
                openHttpsConnection(url, connectMs = 12_000, readMs = 30_000).useConnection { conn ->
                    val code = conn.responseCode
                    require(code == 200) { "HTTP $code" }
                    val digest = MessageDigest.getInstance("SHA-256")
                    val started = System.nanoTime()
                    var lastReport = 0L
                    var downloaded = 0L
                    conn.inputStream.use { input ->
                        temp.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                downloaded += count
                                require(downloaded <= font.size && downloaded <= MAX_PACKAGE_BYTES) {
                                    "下载大小超出记录"
                                }
                                output.write(buffer, 0, count)
                                digest.update(buffer, 0, count)
                                val now = System.nanoTime()
                                if (now - lastReport >= 140_000_000L || downloaded == font.size) {
                                    lastReport = now
                                    val elapsedSec = ((now - started) / 1_000_000_000.0).coerceAtLeast(0.05)
                                    val speed = (downloaded / elapsedSec).toLong().coerceAtLeast(0L)
                                    onProgress(OnlineFontDownloadProgress(downloaded, font.size, speed))
                                }
                            }
                            output.fd.sync()
                        }
                    }
                    require(downloaded == font.size) { "字体包下载不完整" }
                    val actualSha = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
                    require(actualSha == font.sha256) { "字体包 SHA-256 校验不匹配" }
                }
                if (!temp.renameTo(target)) {
                    temp.copyTo(target, overwrite = true)
                    temp.delete()
                }
                onProgress(OnlineFontDownloadProgress(font.size, font.size, 0L))
                return@withContext target
            } catch (cancelled: CancellationException) {
                temp.delete()
                throw cancelled
            } catch (error: Exception) {
                temp.delete()
                lastError = error
            }
        }
        throw IOException(friendlyNetworkError(lastError, "字体包下载失败，请切换加速线路重试"))
    }

    suspend fun importDownloadedPackage(font: OnlineFontItem, zipFile: File): OnlineFontImportResult =
        withContext(Dispatchers.IO) {
            val importCacheDir = File(context.cacheDir, "native_import").apply { mkdirs() }
            val tempZip = File(importCacheDir, "online-${System.currentTimeMillis()}-${UUID.randomUUID()}.zip")
            try {
                zipFile.copyTo(tempZip, overwrite = true)
                val displayName = "${font.name.replace(Regex("[\\\\/:*?\"<>|\\r\\n]+"), "-").ifBlank { font.id }}.zip"
                val result = RootShell.exec(
                    "sh ${RootShell.quote(BRIDGE_SCRIPT)} import_file " +
                        "${RootShell.quote(tempZip.absolutePath)} ${RootShell.quote(displayName)}",
                    timeoutMs = 180_000L,
                )
                if (result.code != 0) error(result.stderr.ifBlank { "导入字体包失败" })
                val root = RootReplyJson.firstObject(result.stdout)
                if (root.optString("status") != "ok") {
                    error(root.optString("message", "导入字体包失败"))
                }
                val data = root.optJSONObject("data") ?: error("未收到导入结果")
                val fontId = data.optString("id").trim()
                require(fontId.isNotBlank()) { "导入成功但未返回字体标识" }
                OnlineFontImportResult(
                    fontId = fontId,
                    displayName = data.optString("displayName", data.optString("name", font.name)).ifBlank { font.name },
                    supportsCjk = data.optBoolean("supportsCjk", font.supportsCjk),
                    duplicate = data.optBoolean("duplicate", false),
                )
            } finally {
                tempZip.delete()
            }
        }

    private fun parseCatalog(raw: String, fromCache: Boolean, routeLabel: String): OnlineFontCatalogResult {
        val root = JSONObject(raw)
        require(root.optInt("schema", 0) == 1) { "不支持的在线字体库清单版本" }
        val entries = root.optJSONArray("fonts") ?: error("在线字体清单缺失 fonts 字段")
        require(entries.length() <= 500) { "在线字体清单条目过多" }
        val items = buildList {
            for (i in 0 until entries.length()) {
                val item = entries.optJSONObject(i) ?: continue
                val id = item.optString("id").trim()
                if (!ID_REGEX.matches(id)) continue
                val license = item.optString("license").trim()
                if (!isAllowedOpenSourceLicense(license)) continue
                val downloadPath = resolveDownloadPath(item) ?: continue
                val sha = item.optString("sha256").trim().lowercase(Locale.ROOT)
                val size = item.optLong("size", 0L)
                if (!SHA256_REGEX.matches(sha) || size !in 1L..MAX_PACKAGE_BYTES) continue
                val preview = item.optString("preview").trim().takeIf { runCatching { validateRelativePath(it) }.isSuccess }.orEmpty()
                val previewDark = item.optString("previewDark").trim().takeIf { runCatching { validateRelativePath(it) }.isSuccess }.orEmpty()
                val repo = item.optString("repo").trim().takeIf { it.startsWith("https://") }.orEmpty()
                val weights = readStringList(item.optJSONArray("weights"), 12, 32)
                val tags = readStringList(item.optJSONArray("tags"), 12, 32)
                add(
                    OnlineFontItem(
                        id = id,
                        name = item.optString("name", id).trim().take(80).ifBlank { id },
                        englishName = item.optString("englishName").trim().take(80),
                        author = item.optString("author").trim().take(80),
                        category = item.optString("category", if (item.optBoolean("supportsCjk", true)) "cjk" else "latin").trim(),
                        style = item.optString("style").trim().take(40),
                        description = item.optString("description").trim().take(240),
                        license = license.take(80),
                        repo = repo,
                        stars = item.optInt("stars", 0).coerceAtLeast(0),
                        version = item.optString("version").trim().take(40),
                        supportsCjk = item.optBoolean("supportsCjk", true),
                        variable = item.optBoolean("variable", false),
                        weights = weights,
                        format = item.optString("format", "TTF").trim().take(16).ifBlank { "TTF" },
                        preview = preview,
                        previewDark = previewDark,
                        downloadPath = downloadPath,
                        size = size,
                        sha256 = sha,
                        tags = tags,
                    ),
                )
            }
        }.distinctBy { it.id }
        return OnlineFontCatalogResult(
            fonts = items,
            updatedAt = root.optString("updatedAt").trim(),
            notice = root.optString("notice").trim(),
            fromCache = fromCache,
            routeLabel = routeLabel,
        )
    }

    private fun resolveDownloadPath(item: JSONObject): String? {
        val rawPath = item.optString("downloadPath").trim()
        if (rawPath.isNotEmpty()) {
            val clean = runCatching { validateRelativePath(rawPath) }.getOrNull() ?: return null
            return clean.takeIf { it.startsWith("releases/download/") }
        }
        val rawUrl = item.optString("downloadUrl").trim()
        if (rawUrl.startsWith(REPO_BASE_URL + "releases/download/")) {
            val relative = rawUrl.removePrefix(REPO_BASE_URL)
            return runCatching { validateRelativePath(relative) }.getOrNull()
        }
        return null
    }

    private fun openHttpsConnection(
        initialUrl: String,
        extraHeaders: Map<String, String> = emptyMap(),
        connectMs: Int = 10_000,
        readMs: Int = 20_000,
    ): HttpURLConnection {
        var current = URI(initialUrl)
        repeat(6) { hop ->
            require(current.scheme.equals("https", ignoreCase = true) && !current.host.isNullOrBlank()) {
                "仅允许 HTTPS 连接"
            }
            val conn = current.toURL().openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = connectMs
            conn.readTimeout = readMs
            conn.setRequestProperty("User-Agent", "Ziyu/online-font-store")
            conn.setRequestProperty("Accept-Encoding", "identity")
            extraHeaders.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            try {
                if (conn.responseCode !in setOf(301, 302, 303, 307, 308)) return conn
                require(hop < 5) { "跳转次数过多" }
                val location = conn.getHeaderField("Location") ?: error("重定向地址缺失")
                current = current.resolve(location)
            } catch (error: Exception) {
                conn.disconnect()
                throw error
            }
            conn.disconnect()
        }
        error("跳转次数过多")
    }

    private fun validateRelativePath(raw: String): String {
        val clean = raw.trim().removePrefix("./")
        require(
            clean.isNotEmpty() && !clean.startsWith('/') && '\\' !in clean &&
                '?' !in clean && '#' !in clean &&
                clean.split('/').none { it.isEmpty() || it == "." || it == ".." },
        ) { "文件路径无效" }
        return clean
    }

    private fun isAllowedOpenSourceLicense(license: String): Boolean {
        val lower = license.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty()) return false
        return ALLOWED_LICENSE_KEYWORDS.any { it in lower }
    }

    private fun isValidImageHeader(bytes: ByteArray): Boolean {
        if (bytes.size < 16) return false
        val png = bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        val jpg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
        val webp = bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte()
        return png || jpg || webp
    }

    private suspend fun readLimited(input: InputStream, maxBytes: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(32 * 1024)
        var total = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = input.read(buf)
            if (n < 0) break
            total += n
            require(total <= maxBytes) { "返回内容超出大小限制" }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private suspend fun sha256File(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun readStringList(arr: JSONArray?, maxCount: Int, maxLen: Int): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until minOf(arr.length(), maxCount)) {
                arr.optString(i).trim().take(maxLen).takeIf { it.isNotEmpty() }?.let(::add)
            }
        }.distinct()
    }

    private fun writeAtomic(file: File, text: String) {
        file.parentFile?.mkdirs()
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        try {
            out.write(text.toByteArray(Charsets.UTF_8))
            atomic.finishWrite(out)
        } catch (error: Exception) {
            atomic.failWrite(out)
            throw error
        }
    }

    private fun trimCaches() {
        runCatching {
            val packages = packageDir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }.orEmpty()
            var bytes = 0L
            packages.forEachIndexed { index, file ->
                bytes += file.length()
                if (index >= 6 || bytes > 180L * 1024 * 1024) file.delete()
            }
            val previews = previewDir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }.orEmpty()
            var previewBytes = 0L
            previews.forEachIndexed { index, file ->
                previewBytes += file.length()
                if (index >= 120 || previewBytes > 32L * 1024 * 1024) file.delete()
            }
        }
    }

    private fun friendlyNetworkError(error: Exception?, fallback: String): String {
        val raw = error?.message.orEmpty()
        return when {
            raw.contains("HTTP 404") -> "在线字体清单尚未发布或文件不存在（HTTP 404）"
            raw.contains("SHA-256") -> raw
            raw.contains("timeout", ignoreCase = true) || raw.contains("timed out", ignoreCase = true) ->
                "连接超时，请切换 GitHub 加速线路重试"
            raw.contains("Unable to resolve host", ignoreCase = true) ->
                "无法解析服务器域名，请检查网络或切换加速线路"
            raw.isNotBlank() -> "$fallback：$raw"
            else -> fallback
        }
    }

    private inline fun <T> HttpURLConnection.useConnection(block: (HttpURLConnection) -> T): T =
        try {
            block(this)
        } finally {
            disconnect()
        }

    companion object {
        const val REPOSITORY_SLUG = "shishui611-art/Ziyu-Fonts"
        const val PAGES_BASE_URL = "https://shishui611-art.github.io/Ziyu-Fonts/"
        const val RAW_BASE_URL = "https://raw.githubusercontent.com/shishui611-art/Ziyu-Fonts/main/"
        const val REPO_BASE_URL = "https://github.com/shishui611-art/Ziyu-Fonts/"
        private const val BRIDGE_SCRIPT = "/data/adb/modules/ziyu/common/app_bridge.sh"
        private const val MAX_CATALOG_BYTES = 2L * 1024 * 1024
        private const val MAX_PREVIEW_BYTES = 4L * 1024 * 1024
        private const val MAX_PACKAGE_BYTES = 268_435_456L
        private const val CACHE_TTL_MS = 7L * 24 * 60 * 60 * 1000L
        private val ID_REGEX = Regex("[a-z0-9][a-z0-9-]{0,63}")
        private val SHA256_REGEX = Regex("[0-9a-f]{64}")
        private val ALLOWED_LICENSE_KEYWORDS = listOf(
            "ofl",
            "open font license",
            "apache",
            "mit",
            "bsd",
            "gpl",
            "mpl",
            "cc0",
            "ubuntu font license",
            "ipa",
        )
    }
}
