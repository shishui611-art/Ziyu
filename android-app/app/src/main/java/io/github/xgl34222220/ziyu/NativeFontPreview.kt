package io.github.xgl34222220.ziyu

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.widget.TextView
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

private const val APP_BRIDGE = "/data/adb/modules/ziyu/common/app_bridge.sh"
private const val PREVIEW_CACHE_MAX_FILES = 32
private const val PREVIEW_CACHE_MAX_BYTES = 384L * 1024L * 1024L
private const val PREVIEW_MEMORY_MAX_ENTRIES = 24
private const val PREVIEW_EXPORT_CONCURRENCY = 2

private data class PreviewTypefaceState(
    val typeface: Typeface? = null,
    val file: File? = null,
    val error: String = "",
)

private data class PreviewMemoryEntry(
    val typeface: Typeface,
    val file: File,
)

private class PreviewTextView(context: Context) : TextView(context) {
    private var lastText: String? = null
    private var lastTypeface: Typeface? = null
    private var lastGravity: Int = Int.MIN_VALUE
    private var lastMaxLines: Int = Int.MIN_VALUE
    private var lastColor: Int = Int.MIN_VALUE
    private var lastSizeSp: Float = Float.NaN
    private var lastFontPadding: Boolean = false

    init {
        includeFontPadding = false
        setSingleLine(false)
        // Compose supplies the exact theme color; Android must not recolor it.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) isForceDarkAllowed = false
    }

    fun render(
        value: String,
        font: Typeface,
        gravityValue: Int,
        maxLinesValue: Int,
        color: Int,
        sizeSp: Float,
        fontPadding: Boolean,
    ) {
        if (lastText != value) {
            text = value
            lastText = value
        }
        if (lastTypeface !== font) {
            typeface = font
            lastTypeface = font
        }
        if (lastGravity != gravityValue) {
            gravity = gravityValue
            lastGravity = gravityValue
        }
        if (lastMaxLines != maxLinesValue) {
            maxLines = maxLinesValue
            lastMaxLines = maxLinesValue
        }
        if (lastColor != color) {
            setTextColor(color)
            lastColor = color
        }
        if (lastSizeSp != sizeSp) {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            lastSizeSp = sizeSp
        }
        if (lastFontPadding != fontPadding) {
            includeFontPadding = fontPadding
            lastFontPadding = fontPadding
        }
    }
}

private val previewMemoryCache = object : LruCache<String, PreviewMemoryEntry>(PREVIEW_MEMORY_MAX_ENTRIES) {}
private val variableTypefaceCache = object : LruCache<String, Typeface>(24) {}
private val previewLocks = ConcurrentHashMap<String, Mutex>()
private val previewExportSemaphore = Semaphore(PREVIEW_EXPORT_CONCURRENCY)
internal val fontAxisRepository = FontAxisRepository()

internal suspend fun resolveFontAxisInfo(font: FontItem): WeightAxisInfo =
    fontAxisRepository.resolve(font.sourceRevision) { loadWeightAxisInfo(font) }

private fun previewMemoryGet(key: String): PreviewMemoryEntry? = synchronized(previewMemoryCache) {
    previewMemoryCache.get(key)
}

private fun previewMemoryPut(key: String, entry: PreviewMemoryEntry) = synchronized(previewMemoryCache) {
    previewMemoryCache.put(key, entry)
}

@Composable
internal fun rememberWeightAxisInfo(font: FontItem?): WeightAxisInfo {
    val revision = font?.sourceRevision
    val cachedEntryFlow = remember(revision) {
        fontAxisRepository.successes.map { if (revision == null) null else it[revision] }.distinctUntilChanged()
    }
    val cached = cachedEntryFlow.collectAsState(initial = revision?.let(fontAxisRepository::cached)).value
    val info by produceState(
        initialValue = cached ?: WeightAxisInfo(loading = font?.variable == true),
        key1 = revision,
        key2 = font?.variable,
    ) {
        value = cached ?: WeightAxisInfo(loading = font?.variable == true)
        value = when {
            font == null -> WeightAxisInfo(loading = false, error = "未选择字体")
            !font.variable -> WeightAxisInfo(loading = false, hasWeight = false)
            cached != null -> cached
            else -> resolveFontAxisInfo(font)
        }
    }
    // A picker or another control may finish a retry after this control failed.
    // Prefer that real success without another read or a deadline extension.
    return cached ?: info
}

private suspend fun loadWeightAxisInfo(font: FontItem): WeightAxisInfo = try {
    val command = "sh ${RootShell.quote(APP_BRIDGE)} weight_axis ${RootShell.quote(font.id)}"
    val result = RootShell.exec(command, timeoutMs = 25_000L)
    if (result.code != 0) {
        error(result.stderr.ifBlank { bridgeError(result.stdout, "字体轴读取失败") })
    }
    val jsonLine = result.stdout.lineSequence()
        .firstOrNull { it.trimStart().startsWith("{") }
        ?: error("未收到字体轴数据")
    parseWeightAxisInfo(JSONObject(jsonLine.trim()))
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Throwable) {
    WeightAxisInfo(
        loading = false,
        hasWeight = false,
        error = error.message ?: "字体轴读取失败",
    )
}

@Composable
internal fun NativeFontPreview(
    font: FontItem?,
    text: String,
    axes: Map<String, Float> = emptyMap(),
    modifier: Modifier = Modifier,
    textSizeSp: Float = 25f,
    gravity: Int = Gravity.START or Gravity.CENTER_VERTICAL,
    maxLines: Int = 2,
    onReady: (Boolean) -> Unit = {},
    refreshKey: String = "",
    color: Color = MaterialTheme.colorScheme.onSurface,
    includeFontPadding: Boolean = false,
) {
    val context = LocalContext.current.applicationContext
    val textColor = color.toArgb()
    val errorColor = MaterialTheme.colorScheme.error.toArgb()
    val cleanAxes = remember(axes) { normalizePreviewAxes(axes) }
    val axisKey = remember(cleanAxes) {
        cleanAxes.entries
            .sortedBy { it.key }
            .joinToString(",") { "${it.key}=${formatAxisValue(it.value)}" }
    }
    val requestedWeight = remember(cleanAxes, font?.id, font?.weights) {
        val fallback = font?.let {
            io.github.xgl34222220.ziyu.ui.font.fontPreviewWeight(it).toFloat()
        } ?: 400f
        (cleanAxes["wght"] ?: fallback).roundToInt().coerceIn(1, 1000)
    }
    val sourceRevision = remember(font, requestedWeight, refreshKey) {
        font?.let {
            val staticRevision = if (it.variable) "" else "|wght=$requestedWeight"
            "${it.id}|${it.size}|${it.date}$staticRevision|$refreshKey"
        }
    }
    val extension = remember(font?.format) {
        font?.format?.lowercase()
            ?.takeIf { it in setOf("ttf", "otf", "ttc") }
            ?: "ttf"
    }
    val cacheDir = remember(context.cacheDir) {
        File(context.cacheDir, "native-font-preview").apply { mkdirs() }
    }
    val target = remember(sourceRevision, extension) {
        sourceRevision?.let { File(cacheDir, "${stableKey(it)}.$extension") }
    }
    val memoryEntry = remember(sourceRevision) { sourceRevision?.let(::previewMemoryGet) }
    val previewKey = remember(sourceRevision, font?.valid, font?.error) {
        "${sourceRevision.orEmpty()}|${font?.valid}|${font?.error.orEmpty()}"
    }

    val preview by produceState(
        initialValue = memoryEntry?.let { PreviewTypefaceState(it.typeface, it.file) }
            ?: PreviewTypefaceState(),
        key1 = previewKey,
    ) {
        value = withContext(Dispatchers.IO) {
            when {
                font == null -> PreviewTypefaceState(error = "未选择字体")
                !font.valid -> PreviewTypefaceState(error = font.error.ifBlank { "字体无效" })
                sourceRevision == null || target == null -> PreviewTypefaceState(error = "字体索引无效")
                else -> {
                    val lock = previewLocks.computeIfAbsent(sourceRevision) { Mutex() }
                    lock.withLock {
                        previewMemoryGet(sourceRevision)?.let { cachedEntry ->
                            return@withLock PreviewTypefaceState(cachedEntry.typeface, cachedEntry.file)
                        }
                        previewExportSemaphore.withPermit {
                            try {
                                var exported = false
                                if (!target.isFile || target.length() == 0L) {
                                    val command = "sh ${RootShell.quote(APP_BRIDGE)} preview_export " +
                                        "${RootShell.quote(font.id)} ${RootShell.quote(target.absolutePath)} $requestedWeight"
                                    val result = RootShell.exec(command, timeoutMs = 25_000L)
                                    val jsonLine = result.stdout.lineSequence()
                                        .firstOrNull { it.trimStart().startsWith("{") }
                                    val root = jsonLine?.let { JSONObject(it.trim()) }
                                    if (result.code != 0 || root?.optString("status") != "ok") {
                                        error(
                                            root?.optString("message").orEmpty().ifBlank {
                                                result.stderr.ifBlank { "预览字体导出失败" }
                                            },
                                        )
                                    }
                                    if (!target.isFile || target.length() == 0L) {
                                        error("预览字体文件为空")
                                    }
                                    val expected = root.getJSONObject("data").optString("sha256")
                                    val digest = MessageDigest.getInstance("SHA-256")
                                    target.inputStream().use { input ->
                                        val buffer = ByteArray(1024 * 1024)
                                        while (true) {
                                            val count = input.read(buffer)
                                            if (count < 0) break
                                            digest.update(buffer, 0, count)
                                        }
                                    }
                                    if (expected.length != 64 || digest.digest().joinToString("") { "%02x".format(it) } != expected) {
                                        target.delete()
                                        error("字体已变化，请重新打开预览")
                                    }
                                    exported = true
                                }
                                val loaded = Typeface.createFromFile(target)
                                target.setLastModified(System.currentTimeMillis())
                                if (exported) trimPreviewCache(cacheDir, target)
                                previewMemoryPut(
                                    sourceRevision,
                                    PreviewMemoryEntry(typeface = loaded, file = target),
                                )
                                PreviewTypefaceState(typeface = loaded, file = target)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Throwable) {
                                PreviewTypefaceState(error = error.message ?: "预览字体加载失败")
                            }
                        }
                    }
                }
            }
        }
    }

    val previewFile = preview.file
    val variationSettings = remember(axisKey) {
        cleanAxes.takeIf { it.isNotEmpty() }?.let(::toAndroidVariationSettings).orEmpty()
    }
    val needsVariation = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        font?.variable == true &&
        previewFile != null &&
        variationSettings.isNotBlank()
    val variationCacheKey = if (needsVariation) {
        "${previewFile!!.absolutePath}|${previewFile.lastModified()}|$variationSettings"
    } else {
        null
    }
    val cachedVariationFace = variationCacheKey?.let { key ->
        synchronized(variableTypefaceCache) { variableTypefaceCache.get(key) }
    }
    var variableTypeface by remember(previewFile?.absolutePath) {
        mutableStateOf<Typeface?>(cachedVariationFace ?: preview.typeface)
    }
    var variationError by remember(variationCacheKey, preview.typeface) {
        mutableStateOf("")
    }
    LaunchedEffect(variationCacheKey, preview.typeface) {
        if (!needsVariation || variationCacheKey == null) {
            variableTypeface = preview.typeface
            variationError = ""
            return@LaunchedEffect
        }
        val hit = synchronized(variableTypefaceCache) { variableTypefaceCache.get(variationCacheKey) }
        if (hit != null) {
            variableTypeface = hit
            variationError = ""
            return@LaunchedEffect
        }
        val result = withContext(Dispatchers.IO) {
            runCatching {
                Typeface.Builder(previewFile!!)
                    .setFontVariationSettings(variationSettings)
                    .build()
            }
        }
        result.onSuccess { built ->
            synchronized(variableTypefaceCache) { variableTypefaceCache.put(variationCacheKey, built) }
            variableTypeface = built
            variationError = ""
        }.onFailure { err ->
            if (variableTypeface == null) variableTypeface = preview.typeface
            variationError = err.message.orEmpty()
        }
    }
    val renderedTypeface = (if (needsVariation) (cachedVariationFace ?: variableTypeface ?: preview.typeface) else preview.typeface)
        ?: Typeface.DEFAULT
    val failure = preview.error.ifBlank { variationError }
    val failed = failure.isNotBlank()
    val ready = preview.typeface != null && !failed
    LaunchedEffect(ready) { onReady(ready) }
    val renderedText = if (failed) "预览失败 · $failure" else if (!ready) "正在加载字体样例…" else text
    val renderedColor = if (failed) errorColor else textColor
    val renderedSize = if (failed) minOf(textSizeSp, 12f) else textSizeSp

    NativePreviewSurface(renderedText, renderedTypeface, modifier, gravity, maxLines, renderedColor, renderedSize, includeFontPadding)
}

@Composable
private fun NativePreviewSurface(value: String, typeface: Typeface, modifier: Modifier,
    gravity: Int, maxLines: Int, color: Int, size: Float, includeFontPadding: Boolean = false) {
    AndroidView(
        modifier = modifier,
        factory = { viewContext -> PreviewTextView(viewContext) },
        update = { view ->
            view.render(
                value = value,
                font = typeface,
                gravityValue = gravity,
                maxLinesValue = maxLines,
                color = color,
                sizeSp = size,
                fontPadding = includeFontPadding,
            )
        },
    )
}

/** App-private temporary fonts use the same TextView renderer as library fonts. */
@Composable
internal fun NativeLocalFontPreview(file: File, sha256: String, faceIndex: Int, text: String,
    weight: Float?, modifier: Modifier = Modifier, textSizeSp: Float = 25f,
    errorMessage: String = "当前系统无法预览，可继续导入。") {
    val preview by produceState<PreviewTypefaceState>(PreviewTypefaceState(), sha256, faceIndex, weight) {
        value = PreviewTypefaceState()
        value = withContext(Dispatchers.IO) {
            try {
                val builder = Typeface.Builder(file).setTtcIndex(faceIndex)
                if (weight != null) builder.setFontVariationSettings("'wght' $weight")
                PreviewTypefaceState(typeface = builder.build(), file = file)
            } catch (cancelled: CancellationException) { throw cancelled
            } catch (error: Exception) { PreviewTypefaceState(error = error.message ?: "系统无法预览此字体") }
        }
    }
    val error = preview.error
    NativePreviewSurface(if (error.isNotBlank()) "$errorMessage\n$error" else if (preview.typeface == null) "正在加载预览…" else text,
        preview.typeface ?: Typeface.DEFAULT, modifier, Gravity.START or Gravity.CENTER_VERTICAL, 6,
        (if (error.isNotBlank()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface).toArgb(),
        if (error.isNotBlank()) 13f else textSizeSp)
}

private fun normalizePreviewAxes(axes: Map<String, Float>): Map<String, Float> =
    axes.filter { (tag, value) -> tag.length == 4 && value.isFinite() }

private fun toAndroidVariationSettings(axes: Map<String, Float>): String = axes.entries
    .sortedBy { it.key }
    .joinToString(", ") { (tag, value) -> "'$tag' ${formatAxisValue(value)}" }

private fun formatAxisValue(value: Float): String = if (value % 1f == 0f) {
    value.roundToInt().toString()
} else {
    value.toString().trimEnd('0').trimEnd('.')
}

private fun bridgeError(raw: String, fallback: String): String {
    val line = raw.lineSequence().firstOrNull { it.trimStart().startsWith("{") }
        ?: return fallback
    return runCatching { JSONObject(line.trim()).optString("message", fallback) }
        .getOrDefault(fallback)
}

private fun stableKey(value: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    return bytes.take(12).joinToString("") { byte -> "%02x".format(byte) }
}

private fun trimPreviewCache(directory: File, keep: File) {
    val files = directory.listFiles()
        ?.filter { it.isFile }
        ?.sortedByDescending { it.lastModified() }
        .orEmpty()
    var keptFiles = 0
    var keptBytes = 0L
    files.forEach { file ->
        val required = file.absolutePath == keep.absolutePath
        val fits = keptFiles < PREVIEW_CACHE_MAX_FILES &&
            keptBytes + file.length() <= PREVIEW_CACHE_MAX_BYTES
        if (required || fits) {
            keptFiles += 1
            keptBytes += file.length()
        } else {
            file.delete()
        }
    }
}
