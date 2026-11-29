package io.github.xgl34222220.ziyu.ui.library

import android.app.Application
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class OnlineFontTransferPhase(val label: String) {
    DOWNLOADING("正在下载字体包"),
    IMPORTING("正在校验并导入字体库"),
}

internal data class OnlineFontTransferState(
    val fontId: String,
    val fontName: String,
    val phase: OnlineFontTransferPhase,
    val doneBytes: Long,
    val totalBytes: Long,
    val bytesPerSecond: Long = 0L,
    val applyAfterImport: Boolean = false,
)

internal data class OnlineFontStoreUiState(
    val loading: Boolean = false,
    val loadedOnce: Boolean = false,
    val fonts: List<OnlineFontItem> = emptyList(),
    val updatedAt: String = "",
    val notice: String = "",
    val fromCache: Boolean = false,
    val routeLabel: String = "",
    val mirrorSettings: OnlineFontMirrorSettings = OnlineFontMirrorSettings(),
    val probingRoute: Boolean = false,
    val routeProbe: OnlineFontRouteProbe? = null,
    val transfer: OnlineFontTransferState? = null,
    val message: String = "",
    val isError: Boolean = false,
)

internal class OnlineFontStoreViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = OnlineFontStoreRepository(application.applicationContext)
    private val _state = MutableStateFlow(
        OnlineFontStoreUiState(mirrorSettings = repository.settings()),
    )
    val state: StateFlow<OnlineFontStoreUiState> = _state.asStateFlow()

    private val previewCache = object : LinkedHashMap<String, ImageBitmap>(48, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?): Boolean = size > 48
    }
    private var catalogJob: Job? = null
    private var transferJob: Job? = null
    private var probeJob: Job? = null

    fun ensureLoaded() {
        val current = _state.value
        if (!current.loadedOnce && !current.loading) refresh(force = false)
    }

    fun refresh(force: Boolean = true) {
        if (catalogJob?.isActive == true) return
        _state.update { it.copy(loading = true, message = if (it.isError) "" else it.message, isError = false) }
        catalogJob = viewModelScope.launch {
            try {
                val result = repository.loadCatalog(forceRefresh = force)
                _state.update {
                    it.copy(
                        loading = false,
                        loadedOnce = true,
                        fonts = result.fonts,
                        updatedAt = result.updatedAt,
                        notice = result.notice,
                        fromCache = result.fromCache,
                        routeLabel = result.routeLabel,
                        isError = false,
                    )
                }
            } catch (cancelled: CancellationException) {
                _state.update { it.copy(loading = false) }
                throw cancelled
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        loading = false,
                        loadedOnce = true,
                        message = error.message ?: "在线字体库加载失败",
                        isError = true,
                    )
                }
            } finally {
                catalogJob = null
            }
        }
    }

    fun saveMirrorSettings(mode: OnlineFontMirrorMode, customPrefix: String): String? {
        return try {
            val saved = repository.saveSettings(OnlineFontMirrorSettings(mode, customPrefix))
            _state.update {
                it.copy(
                    mirrorSettings = saved,
                    routeProbe = null,
                    message = "已切换为：${saved.mode.label}",
                    isError = false,
                )
            }
            refresh(force = true)
            null
        } catch (error: Exception) {
            error.message ?: "加速设置无效"
        }
    }

    fun probeRoute(mode: OnlineFontMirrorMode, customPrefix: String) {
        probeJob?.cancel()
        val candidate = try {
            val clean = if (mode == OnlineFontMirrorMode.CUSTOM) repository.normalizeProxyPrefix(customPrefix) else customPrefix
            OnlineFontMirrorSettings(mode, clean)
        } catch (error: Exception) {
            _state.update {
                it.copy(
                    probingRoute = false,
                    routeProbe = OnlineFontRouteProbe(false, mode.label, 0L, error = error.message ?: "前缀格式无效"),
                )
            }
            return
        }
        _state.update { it.copy(probingRoute = true, routeProbe = null) }
        probeJob = viewModelScope.launch {
            val result = repository.probeRoute(candidate)
            _state.update { it.copy(probingRoute = false, routeProbe = result) }
        }
    }

    suspend fun loadPreview(font: OnlineFontItem, dark: Boolean): ImageBitmap? {
        val path = if (dark && font.previewDark.isNotBlank()) font.previewDark else font.preview
        if (path.isBlank()) return null
        synchronized(previewCache) {
            previewCache[path]?.let { return it }
        }
        val file = repository.fetchPreview(path) ?: return null
        val bitmap = withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap() }.getOrNull()
        } ?: return null
        synchronized(previewCache) {
            previewCache[path] = bitmap
        }
        return bitmap
    }

    fun downloadAndImport(
        font: OnlineFontItem,
        applyAfterImport: Boolean,
        onCompleted: (OnlineFontImportResult, Boolean) -> Unit,
    ) {
        if (transferJob?.isActive == true) return
        _state.update {
            it.copy(
                transfer = OnlineFontTransferState(
                    fontId = font.id,
                    fontName = font.name,
                    phase = OnlineFontTransferPhase.DOWNLOADING,
                    doneBytes = 0L,
                    totalBytes = font.size,
                    applyAfterImport = applyAfterImport,
                ),
                message = "",
                isError = false,
            )
        }
        transferJob = viewModelScope.launch {
            try {
                val zipFile = repository.downloadPackage(font) { progress ->
                    _state.update { current ->
                        current.copy(
                            transfer = current.transfer?.copy(
                                phase = OnlineFontTransferPhase.DOWNLOADING,
                                doneBytes = progress.doneBytes,
                                totalBytes = progress.totalBytes,
                                bytesPerSecond = progress.bytesPerSecond,
                            ),
                        )
                    }
                }
                _state.update { current ->
                    current.copy(
                        transfer = current.transfer?.copy(
                            phase = OnlineFontTransferPhase.IMPORTING,
                            doneBytes = font.size,
                            totalBytes = font.size,
                            bytesPerSecond = 0L,
                        ),
                    )
                }
                val imported = repository.importDownloadedPackage(font, zipFile)
                _state.update {
                    it.copy(
                        transfer = null,
                        message = if (applyAfterImport) "已导入「${imported.displayName}」，请确认应用"
                        else "已导入到字体库：${imported.displayName}",
                        isError = false,
                    )
                }
                onCompleted(imported, applyAfterImport)
            } catch (cancelled: CancellationException) {
                _state.update {
                    it.copy(transfer = null, message = "已取消下载", isError = false)
                }
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        transfer = null,
                        message = error.message ?: "下载或导入失败",
                        isError = true,
                    )
                }
            } finally {
                transferJob = null
            }
        }
    }

    fun cancelTransfer() {
        transferJob?.cancel()
    }

    fun clearMessage() {
        _state.update { it.copy(message = "", isError = false) }
    }
}
