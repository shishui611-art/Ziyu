package io.github.xgl34222220.ziyu

import android.app.Application
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.xgl34222220.ziyu.ui.studio.StudioProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.roundToInt

internal data class ModuleSnapshot(
    val loading: Boolean = true,
    val detailsPending: Boolean = false,
    val rootGranted: Boolean = false,
    val installed: Boolean = false,
    val version: String = "检测中…",
    val versionCode: Int = 0,
    val activeFont: String = "default",
    val activeFontName: String = "",
    val effectiveFont: String = "unknown",
    val fontEffectState: String = "unknown",
    val verificationState: String = "unknown",
    val verificationGrade: String = "PENDING",
    val verificationMode: String = "unknown",
    val verificationReason: String = "",
    val mountState: String = "unknown",
    val mountFailure: String = "",
    val cutoverState: String = "idle",
    val cutoverDecision: String = "none",
    val rollbackState: String = "none",
    val rollbackPending: Boolean = false,
    val rollbackTargetFont: String = "",
    val rollbackTargetMode: String = "",
    val taskType: String = "none",
    val taskId: String = "",
    val taskFont: String = "",
    val taskState: String = "idle",
    val taskMessage: String = "暂无后台任务",
    val taskProgress: Int = 0,
    val rebootRequired: Boolean = false,
    val rootManager: String = "未知",
    val mountEngine: String = "未知",
    val slotTotal: Int = 0,
    val slotCjk: Int = 0,
    val slotDigit: Int = 0,
    val slotRom: String = "",
    val softRebootState: String = "",
    val temporaryRootMode: Boolean = false,
    val error: String = "",
) {
    val otaRecoveryRequired: Boolean
        get() = mountState == "blocked" &&
            (verificationReason == "ota-stock-scan-required" || verificationReason == "ota-font-reapply-required")

    val fontBootBlocked: Boolean
        get() = otaRecoveryRequired || (mountState == "blocked" && verificationReason == "module-disabled")

    // A consumed reboot queue can still be waiting for the bounded boot verifier.
    // Poll that transition only; an unconsumed queue still needs a real reboot.
    val awaitingBootVerification: Boolean
        get() = rootGranted && installed && error.isBlank() && !loading && !detailsPending &&
            activeFont !in setOf("", "default") && !rebootRequired && !rollbackPending &&
            taskState !in setOf("queued", "running") &&
            (fontEffectState in setOf("pending", "unverified", "unknown") ||
                (fontEffectState in setOf("verified", "partial") && effectiveFont != activeFont))

    val activeLabel: String
        get() = when (activeFont) {
            "mix" -> "完整复合字体"
            "default", "" -> "系统默认字体"
            else -> activeFontName.ifBlank { activeFont }
        }

    val rollbackTargetLabel: String
        get() = when (rollbackTargetFont) {
            "", "unknown" -> "上一份可用字体"
            "default" -> "系统默认字体"
            else -> rollbackTargetFont
        }

    val effectiveLabel: String
        get() = when {
            !rootGranted || !installed -> if (activeFont !in setOf("", "default")) "${activeLabel}（上次记录）" else "尚未读取"
            error.isNotBlank() -> "${activeLabel}（状态未更新）"
            detailsPending -> "${activeLabel}（待核对）"
            fontBootBlocked -> "${activeLabel}（暂停加载）"
            verificationReason == "ota-generation-prepared" -> "${activeLabel}（新系统负载已准备，待完整重启）"
            verificationReason in setOf("safe-mode", "boot-safety-safe-mode") -> "${activeLabel}（开机保护暂停加载）"
            verificationReason in setOf("ota-fingerprint", "ota-fingerprint-change") -> "${activeLabel}（系统更新后需重新应用）"
            rollbackPending || fontEffectState == "rollback-pending" ->
                "${activeLabel}（验证失败，待重启恢复 ${rollbackTargetLabel}）"
            (activeFont in setOf("", "default") && fontEffectState != "pending-reboot") || fontEffectState == "system" -> "系统默认字体"
            fontEffectState == "live" && effectiveFont == activeFont -> "${activeLabel}（已热挂载）"
            fontEffectState == "live-partial" && effectiveFont == activeFont -> "${activeLabel}（已热挂载，有提示）"
            fontEffectState == "verified" && effectiveFont == activeFont -> activeLabel
            fontEffectState == "partial" && effectiveFont == activeFont -> "${activeLabel}（已应用，有提示）"
            fontEffectState == "failed" && verificationMode.startsWith("universal") ->
                "${activeLabel}（运行验证失败）"
            fontEffectState == "failed" && effectiveFont == "unknown" ->
                "${activeLabel}（挂载失败，回滚待检查）"
            fontEffectState == "failed" -> "系统默认字体（${activeLabel}未生效）"
            fontEffectState == "pending-reboot" -> "${activeLabel}（等待完整重启）"
            else -> "${activeLabel}（已准备，待本次启动验证）"
        }

    val effectFailed: Boolean
        get() = activeFont !in setOf("", "default") &&
            (fontEffectState == "failed" || fontEffectState == "rollback-pending" || rollbackPending)

    val effectFailureMessage: String
        get() = when {
            verificationReason in setOf("safe-mode", "boot-safety-safe-mode") -> "开机保护已暂停字体加载，文件和选择仍保留；请在设置的开机保护页面核对，必要时先恢复默认字体。"
            verificationReason in setOf("ota-fingerprint", "ota-fingerprint-change") -> "系统更新后旧字体负载已暂缓加载；完成原厂字体重扫后，请重新应用字体或恢复默认字体。"
            rollbackPending || fontEffectState == "rollback-pending" ->
                "通用字体运行验证失败，已准备安全回退到 ${rollbackTargetLabel}；完整重启后恢复"
            fontEffectState == "failed" && verificationMode.startsWith("universal") ->
                "通用字体运行验证失败，当前启动的实际字体效果无法安全确认；请查看运行日志并重新选择字体或恢复系统字体"
            fontEffectState == "failed" && effectiveFont == "unknown" ->
                "本次挂载失败且安全回滚尚未确认，实际字体效果无法安全确认；请查看运行日志"
            mountFailure.isNotBlank() -> "自挂载失败（${mountFailure}），已安全回滚到系统字体"
            else -> when (verificationReason) {
                "self-mount-not-visible" -> "开机挂载未完整生效，系统已安全使用默认字体"
                "self-mount-failed" -> "本次启动的原子挂载事务失败，已完整回滚到系统字体"
                "self-mount-invalid-backend" -> "检测到不受支持的挂载后端，字域没有提交字体负载"
                "self-mount-manifest-missing" -> "本次启动的字体与配置挂载清单缺失，已回滚到系统字体"
                "aligned-manifest-missing" -> "字体负载清单缺失，系统已安全使用默认字体"
                "dynamic-config-overridden" -> "系统动态字体配置覆盖了字域负载，已安全回到系统字体"
                "dynamic-config-mount-failed" -> "系统动态字体配置挂载失败，已完整回滚到系统字体"
                else -> "开机字体验证失败，系统已安全使用默认字体"
            }
        }
}

internal data class FontItem(
    val id: String,
    val name: String,
    val format: String,
    val size: String,
    val date: String,
    val variable: Boolean,
    val valid: Boolean,
    val error: String,
    val weights: List<String>,
    val supportsCjk: Boolean = true,
    val combination: Boolean = false,
    val cjkSourceName: String = "",
    val latinSourceName: String = "",
    val digitSourceName: String = "",
    val color: Boolean = false,
) {
    val weightLabel: String
        get() = when {
            variable -> "可变字体"
            weights.isEmpty() -> "单字重"
            else -> weights.joinToString(" · ") { role ->
                when (role) {
                    "thin" -> "极细"
                    "extralight" -> "超细"
                    "light" -> "细体"
                    "regular" -> "常规"
                    "medium" -> "中等"
                    "semibold" -> "半粗"
                    "bold" -> "粗体"
                    "extrabold" -> "特粗"
                    "black" -> "黑体"
                    else -> role
                }
            }
        }
}

internal enum class MixSlot { Cjk, Latin, Digit }

internal const val MIX_LATIN_SIZE_LIMIT = 15
internal const val MIX_LATIN_OFFSET_LIMIT = 10
internal const val MIX_WEIGHT_OFFSET_LIMIT = 200
internal val MIX_STANDARD_WEIGHTS = listOf(100, 200, 300, 400, 500, 600, 700, 800, 900)
internal val MIX_DEFAULT_MULTI_WEIGHTS = listOf(300, 400, 500, 700)

internal data class MixState(
    val loading: Boolean = false,
    val cjk: String = "",
    val latin: String = "",
    val digit: String = "",
    val cjkWeight: Int = 400,
    val latinWeight: Int = 400,
    val digitWeight: Int = 400,
    val cjkAxes: Map<String, Float> = mapOf("wght" to 400f),
    val latinAxes: Map<String, Float> = mapOf("wght" to 400f),
    val digitAxes: Map<String, Float> = mapOf("wght" to 400f),
    val latinSize: Int = 0,
    val latinOffset: Int = 0,
    val manualTuneSupported: Boolean = false,
    val multiWeightEnabled: Boolean = false,
    val targetWeights: List<Int> = MIX_DEFAULT_MULTI_WEIGHTS,
    val latinWeightOffset: Int = 0,
    val digitWeightOffset: Int = 0,
    val previewWeight: Int = 400,
    val multiWeightSupported: Boolean = false,
    val enabled: Boolean = false,
    val busy: Boolean = false,
    val taskId: String = "",
    val taskState: String = "idle",
    val message: String = "请选择中文、英文和数字字体",
    val progress: Int = 0,
    val error: String = "",
)

private data class FontFingerprint(
    val value: String,
    val currentFont: String,
)

internal class ZiyuViewModel(application: Application) : AndroidViewModel(application) {
    private val bridge = "/data/adb/modules/ziyu/common/app_bridge.sh"
    private val fingerprintBridge = "/data/adb/modules/ziyu/common/font_library_cache.sh"
    private var romCheckSupported = false
    var romCheckMessage by mutableStateOf("")
        private set
    private val fontIndexStore = FontIndexStore(application)
    private val completionPrefs = application.getSharedPreferences("combination-completion", 0)
    private val mixTunePrefs = application.getSharedPreferences("combination-tune", 0)
    private var restartJob: Job? = null
    private var restoredCombinationTask = ""
    private val mountPreferenceMutex = Mutex()
    private var typographyJob: Job? = null
    private var typographyModuleRevision = ""
    private var typographyRequestKey = ""
    var displayTypography by mutableStateOf(DisplayTypographyState())
        private set

    fun loadDisplayTypography() = readDisplayTypography(forceSystem = false)

    fun refreshDisplayTypography() = readDisplayTypography(forceSystem = true)

    private fun readDisplayTypography(forceSystem: Boolean) {
        if (displayTypography.saving) return
        val fontId = snapshot.activeFont
        val font = fonts.firstOrNull { it.id == fontId }
        val revision = font?.sourceRevision.orEmpty()
        val moduleRevision = "${snapshot.versionCode}:${snapshot.version}"
        val requestKey = "$moduleRevision|$fontId|$revision"
        if (!forceSystem && typographyRequestKey == requestKey &&
            (typographyJob?.isActive == true || displayTypography.values != null && displayTypography.error.isBlank())) return
        typographyJob?.cancel()
        val previousValues = displayTypography.values.takeIf { !forceSystem && typographyModuleRevision == moduleRevision }
        typographyRequestKey = requestKey
        displayTypography = DisplayTypographyState(fontId = fontId, sourceRevision = revision, values = previousValues)
        typographyJob = viewModelScope.launch {
            try {
                val (values, displayMessage) = if (previousValues != null) previousValues to "" else {
                    val action = if (forceSystem) "refresh" else "status"
                    parseDisplayTypography(RootShell.exec(
                        "sh ${RootShell.quote(bridge)} display_typography $action " +
                            "${RootShell.quote(android.os.Build.FINGERPRINT)} ${android.os.Build.VERSION.SDK_INT}",
                        timeoutMs = 15_000L,
                    ))
                }
                if (snapshot.activeFont == fontId && fonts.firstOrNull { it.id == fontId }?.sourceRevision.orEmpty() == revision) {
                    typographyModuleRevision = moduleRevision
                    displayTypography = DisplayTypographyState(
                        fontId = fontId, sourceRevision = revision, loading = false, values = values,
                        message = displayMessage,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                displayTypography = DisplayTypographyState(fontId = fontId, sourceRevision = revision, loading = false, error = error.message ?: "读取显示设置失败")
            }
        }
    }

    fun applyDisplayDensity(density: Int) {
        val current = displayTypography
        val old = current.values ?: return
        val font = fonts.firstOrNull { it.id == snapshot.activeFont }
        if (current.fontId != snapshot.activeFont || current.sourceRevision != font?.sourceRevision.orEmpty() ||
            current.loading || current.saving || operationBusy || mixState.busy ||
            snapshot.taskState in setOf("queued", "running")) return
        if (density !in old.densityMin..old.densityMax) return
        displayTypography = current.copy(saving = true, error = "", message = "")
        typographyJob = viewModelScope.launch {
            try {
                val command = "sh ${RootShell.quote(bridge)} display_typography density " +
                    "${old.user} ${old.density} $density " +
                    "${RootShell.quote(android.os.Build.FINGERPRINT)} ${android.os.Build.VERSION.SDK_INT}"
                val (values, message) = parseDisplayTypography(RootShell.exec(command, timeoutMs = 25_000L))
                displayTypography = current.copy(values = values, saving = false, message = message)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                // Keep the failed draft visible; the next explicit read obtains
                // the real state even if the shell could not confirm rollback.
                displayTypography = current.copy(saving = false, error = error.message ?: "应用显示设置失败")
            }
        }
    }
    var restartCountdown by mutableStateOf(0)
        private set
    var preparedCombination by mutableStateOf<PreparedCombination?>(null)
        private set
    var mountPreferences by mutableStateOf("尚未读取挂载状态")
        private set
    var mountBackendPreference by mutableStateOf("auto")
        private set
    var mountBackendRebootPrompt by mutableStateOf<String?>(null)
        private set
    var mountPreferenceSaving by mutableStateOf(false)
        private set
    var mountPreferenceLoaded by mutableStateOf(false)
        private set
    var mountPreferencePending by mutableStateOf(false)
        private set
    var logsViewed by mutableStateOf(false)
        private set
    var warningsIgnored by mutableStateOf(false)
        private set
    var undoAvailable by mutableStateOf(false)
        private set
    var undoRebootRequired by mutableStateOf(false)
        private set

    private fun refreshActionStatus() {
        viewModelScope.launch {
            val result = RootShell.exec("sh ${RootShell.quote(bridge)} action_status", timeoutMs = 10_000L)
            applyActionStatusResult(result)
        }
    }

    fun dismissPreparedCombination() {
        preparedCombination?.let { completionPrefs.edit().putString("acknowledged", it.taskId).apply() }
        preparedCombination = null
    }

    fun applyPreparedCombination(restart: Boolean) {
        val result = preparedCombination ?: return
        dismissPreparedCombination()
        startApplyFont(result.fontId, restart)
    }

    fun cancelTask(kind: String, taskId: String) {
        if (kind !in setOf("mix", "switch") || taskId.isBlank()) return
        viewModelScope.launch {
            operationMessage = "正在终止任务并清理本次临时状态…"
            val result = RootShell.exec("sh ${RootShell.quote(bridge)} action_cancel ${RootShell.quote(kind)} ${RootShell.quote(taskId)}", timeoutMs = 40_000L)
            operationMessage = runCatching { val root = firstJson(result.stdout); (root.optJSONObject("data") ?: root).optString("message") }.getOrNull()
                .orEmpty().ifBlank { result.stderr.ifBlank { "取消请求已提交" } }
            refresh()
        }
    }

    fun cancelCurrentTask() {
        if (mixState.busy) cancelTask("mix", mixState.taskId)
        else cancelTask("switch", snapshot.taskId)
    }

    fun undoFontApplication() {
        restartJob?.cancel()
        restartCountdown = 0
        viewModelScope.launch {
            operationBusy = true
            try {
                val result = RootShell.exec("sh ${RootShell.quote(bridge)} action_undo", timeoutMs = 40_000L)
                val root = firstJson(result.stdout)
                val data = root.optJSONObject("data") ?: root
                if (result.code != 0 || root.optString("status") == "error") error(root.optString("message", result.stderr))
                operationMessage = data.optString("message", "已准备恢复上一次字体")
                rebootRequired = data.optBoolean("rebootRequired", false)
                refresh()
            } catch (error: Throwable) {
                operationMessage = error.message ?: "回退失败，请查看日志"
            } finally { operationBusy = false }
        }
    }

    fun markLogsViewed() = logReview("mark")
    fun ignoreCurrentWarnings() = logReview("ignore-warnings")
    fun clearLogs() = logReview("clear")
    private fun logReview(action: String) {
        viewModelScope.launch {
            val result = RootShell.exec("sh ${RootShell.quote(bridge)} log_review $action", timeoutMs = 20_000L)
            operationMessage = runCatching { val root = firstJson(result.stdout); (root.optJSONObject("data") ?: root).optString("message") }.getOrNull()
                .orEmpty().ifBlank { result.stderr.ifBlank { "日志操作完成" } }
            runCatching {
                val root = firstJson(result.stdout)
                val data = root.optJSONObject("data") ?: root
                logsViewed = data.optBoolean("viewed")
                warningsIgnored = data.optBoolean("warningsIgnored")
            }
            refreshLogs()
        }
    }

    fun loadMountPreferences() = mountPreferenceRequest("get")
    fun setMountPreference(value: String) {
        if (!mountPreferenceSaving && value != mountBackendPreference && value in setOf("auto", "magic", "overlayfs", "self_mount")) mountPreferenceRequest("set $value")
    }
    fun dismissMountBackendRebootPrompt() { mountBackendRebootPrompt = null }
    fun cancelMountPreference() = mountPreferenceRequest("cancel")
    private fun mountPreferenceRequest(action: String) {
        val saving = action != "get"
        if (saving) mountPreferenceSaving = true
        viewModelScope.launch {
            try {
            mountPreferenceMutex.withLock {
            val result = RootShell.exec("sh ${RootShell.quote(bridge)} mount_preferences $action", timeoutMs = 15_000L)
            applyMountPreferenceResult(action, result)
            }
            } finally {
                if (saving) mountPreferenceSaving = false
            }
        }
    }

    private fun applyActionStatusResult(result: ShellResult) {
        runCatching {
            val root = firstJson(result.stdout)
            val data = root.optJSONObject("data") ?: root
            undoAvailable = data.optBoolean("undoAvailable")
            undoRebootRequired = data.optBoolean("undoRebootRequired")
        }
    }

    private fun applyMountPreferenceResult(action: String, result: ShellResult) {
        val previousPreference = mountBackendPreference
        val preferenceResult = runCatching {
            if (result.code != 0) error(result.stderr.ifBlank { result.stdout }.ifBlank { "挂载方式保存或读取失败" })
            val data = firstJson(result.stdout)
            if (!data.optBoolean("ok")) error(data.optString("message").ifBlank { data.optString("error", result.stderr) })
            if (action.startsWith("set ") && data.optString("preferredBackend") != action.removePrefix("set ")) error("保存的挂载方式与本次选择不一致，请重新读取挂载设置")
            mountBackendPreference = data.optString("preferredBackend", "auto")
                .takeIf { it in setOf("auto", "magic", "overlayfs", "self_mount", "manager") } ?: "auto"
            mountPreferenceLoaded = true
            mountPreferencePending = data.optBoolean("pending")
            fun label(value: String) = when (value) {
                "external", "meta" -> "外部提供者"
                "self" -> "字域兼容挂载"
                "manager" -> "根管理器挂载"
                "unresolved" -> "等待确认"
                else -> "未启用"
            }
            val modeLabel = when (mountBackendPreference) {
                "magic" -> "Magic Mount（字域 bind 挂载，别名冲突时使用目录镜像）"
                "overlayfs" -> "OverlayFS（仅使用 OverlayFS）"
                "self_mount" -> "字域自挂载（OverlayFS / bind / 目录镜像）"
                else -> "自动挂载"
            }
            val selfModeLabel = when (data.optString("selectedSelfBackend")) {
                "magic" -> "Magic Mount（逐文件挂载）"
                "overlayfs" -> "OverlayFS"
                "self_mount" -> "字域自挂载（含独立别名目录镜像）"
                "legacy" -> "兼容自挂载"
                else -> ""
            }
            if (action.startsWith("set ") && mountBackendPreference != previousPreference) {
                mountBackendRebootPrompt = mountBackendPreference
            }
            buildString {
                append("挂载模式：$modeLabel")
                if (selfModeLabel.isNotBlank()) append("\n本次自挂载策略：$selfModeLabel")
                append("\nRoot：${data.optString("rootManager", "尚未确认")} ${data.optString("rootVersion")}")
                append("\n提供者：${data.optString("providerName", "尚未确认")} ${data.optString("providerVersion")}")
                append("\n实现方式：${data.optString("mountMethod", "尚未确认")}")
                append("\n判断依据：${data.optString("mountMethodEvidence")}")
                append("\n计划：${label(data.optString("plannedBackend"))}")
                append("\n实际生效：${label(data.optString("activeBackend"))}")
                append("\n验证结果：${data.optString("verification", "pending")}")
                val adjustmentReason = data.optString("adjustmentReason")
                if (adjustmentReason.isNotBlank() && adjustmentReason != "none") {
                    append("\n自动调整原因：$adjustmentReason")
                }
                val lastError = data.optString("lastError")
                if (lastError.isNotBlank() && lastError != "none" && lastError != "provider-scan-pending") {
                    val reason = when {
                        lastError == "auto-self-mount-no-provider" -> "已自动选择字域自挂载，等待启动阶段核验。"
                        lastError == "boot-safety-safe-mode" -> "开机保护已暂停加载，请在设置中查看开机保护。"
                        lastError == "ota-fingerprint-change" -> "系统更新后旧负载暂缓加载，请完成原厂重扫并重新应用。"
                        lastError.contains("mountify-soft-reload-unavailable") ->
                            "Mountify 未重新扫描字体，提供者重载检查未通过；待应用字体已保留。"
                        lastError == "provider-published-payload-invalid" ->
                            "交给元模块的字体文件与本次负载不一致，请导出日志联系维护者。"
                        lastError == "provider-publish-failed" ->
                            "字体负载未能交给元模块，请导出日志查看具体原因。"
                        lastError == "external-route-verification-failed" ->
                            "元模块已被检测到，但系统实际字体路径未通过验证。"
                        else -> lastError
                    }
                    append("\n状态原因：$reason")
                }
                if (data.optBoolean("pending")) append("\n等待完整重启后的挂载验证。")
            }
        }
        mountPreferences = preferenceResult.getOrElse {
            mountPreferenceLoaded = false
            it.message ?: "挂载状态读取失败"
        }
        if (action != "get") operationMessage = if (preferenceResult.isSuccess) {
            if (mountPreferencePending) "挂载方式已保存，重启后生效" else "挂载方式已保存"
        } else mountPreferences
    }


    private suspend fun readAuxiliaryBatch(group: String): Map<String, ShellResult>? {
        val result = RootShell.exec("sh ${RootShell.quote(bridge)} app_reads $group", timeoutMs = 22_000L)
        if (result.code != 0) return null
        return withContext(Dispatchers.Default) {
            runCatching {
                val root = firstJson(result.stdout)
                require(root.getString("schema") == "ziyu-app-reads-v1")
                val reads = root.getJSONObject("reads")
                val keys = if (group == "settings") listOf("action", "preferences") else listOf("review", "action")
                keys.associateWith { key ->
                    val value = reads.getJSONObject(key)
                    ShellResult(value.getInt("code"), value.getString("stdout"), value.getString("stderr"))
                }
            }.getOrNull()
        }
    }

    private fun refreshReadExtras() {
        auxiliaryReadJob?.takeIf { it.isActive }?.let { return }
        auxiliaryReadJob = viewModelScope.launch {
            val loaded = mountPreferenceMutex.withLock {
                val reads = readAuxiliaryBatch("settings") ?: return@withLock false
                applyActionStatusResult(reads.getValue("action"))
                applyMountPreferenceResult("get", reads.getValue("preferences"))
                true
            }
            if (!loaded) {
                refreshActionStatus()
                loadMountPreferences()
            }
        }
    }

    private fun acceptPreparedResult(taskId: String, result: JSONObject) {
        restoredCombinationTask = taskId
        val fontId = result.optString("generatedFontId")
        if (CombinationCompletion.shouldPreview(result.optString("state"), result.optString("result"), fontId, taskId, completionPrefs.getString("acknowledged", "").orEmpty())) {
            preparedCombination = PreparedCombination(taskId, fontId, result.optString("generatedFontName", fontId))
        }
    }

    private fun scheduleConfirmedRestart() {
        if (fontCompatibilityNotice != null) {
            restartAfterCompatibilityNotice = true
            return
        }
        restartJob?.cancel()
        restartJob = viewModelScope.launch {
            rebootDevice()
        }
    }
    private var watchedTaskId: String = ""
    private var cachedFingerprint: String = ""
    private var fontRequestJob: Job? = null
    private var refreshJob: Job? = null
    private var auxiliaryReadJob: Job? = null
    // A module status read that started before a font switch committed must not
    // overwrite the new selection when it lands afterwards; only the newest read
    // is allowed to publish into `snapshot`.
    private var moduleStateReadGeneration = 0
    private var logsJob: Job? = null
    private var mixConfigJob: Job? = null
    private var mixEditRevision = 0L
    private var pendingForceRefresh = false
    private var prewarmRequested = false

    var snapshot by mutableStateOf(ModuleSnapshot())
        private set

    var logs by mutableStateOf("尚未读取日志")
        private set

    var fonts by mutableStateOf<List<FontItem>>(emptyList())
        private set

    var pendingFontDeletionIds by mutableStateOf<Set<String>>(emptySet())
        private set
    val fontDeletionInProgress: Boolean get() = pendingFontDeletionIds.isNotEmpty()
    private var fontIndexMutationGeneration = 0L
    private val fontDeletionQueue = java.util.ArrayDeque<List<String>>()
    private var fontDeletionJob: Job? = null

    var fontLoading by mutableStateOf(false)
        private set

    var fontRefreshing by mutableStateOf(false)
        private set

    var fontIndexKnown by mutableStateOf(false)
        private set

    var fontIndexCurrent by mutableStateOf(false)
        private set

    var fontCacheReady by mutableStateOf(false)
        private set

    var fontError by mutableStateOf("")
        private set

    var failedFontApplications by mutableStateOf<Map<String, String>>(emptyMap())
        private set

    private val systemTypographyObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            typographyRequestKey = ""
            if (!displayTypography.saving) {
                refreshDisplayTypography()
            }
        }
    }

    init {
        runCatching {
            val resolver = getApplication<Application>().contentResolver
            Settings.System.getUriFor("font_scale")?.let { resolver.registerContentObserver(it, false, systemTypographyObserver) }
            Settings.Secure.getUriFor("font_weight_adjustment")?.let { resolver.registerContentObserver(it, false, systemTypographyObserver) }
        }
    }

    override fun onCleared() {
        runCatching { getApplication<Application>().contentResolver.unregisterContentObserver(systemTypographyObserver) }
        super.onCleared()
    }

    private var _searchQuery by mutableStateOf("")
    val searchQuery: String get() = _searchQuery
    private val fontFilterMemo = FontFilterMemo()

    var operationBusy by mutableStateOf(false)
        private set

    var operationMessage by mutableStateOf("")
        private set
    var fontCompatibilityNotice by mutableStateOf<String?>(null)
        private set
    private var compatibilityNoticeTask = ""
    private var restartAfterCompatibilityNotice = false

    fun dismissFontCompatibilityNotice() {
        fontCompatibilityNotice = null
        if (restartAfterCompatibilityNotice) {
            restartAfterCompatibilityNotice = false
            if (rebootRequired) scheduleConfirmedRestart()
        }
    }

    private fun acceptFontCompatibilityNotice(taskId: String, data: JSONObject) {
        if (data.optString("state") in setOf("failed", "cancelled")) {
            fontCompatibilityNotice = null
            restartAfterCompatibilityNotice = false
            return
        }
        val notice = data.optString("warningMessage").take(2000)
        if (data.optString("warningCode") == "compatibility-engine" &&
            notice.isNotBlank() && compatibilityNoticeTask != taskId) {
            compatibilityNoticeTask = taskId
            fontCompatibilityNotice = notice
        }
    }

    var fontTaskNotification by mutableStateOf<FontTaskNotificationSpec?>(null)
        private set

    var rebootRequired by mutableStateOf(false)
        private set

    var mixState by mutableStateOf(MixState(
        latinSize = mixTunePrefs.getInt("latinSize", 0).coerceIn(-MIX_LATIN_SIZE_LIMIT, MIX_LATIN_SIZE_LIMIT),
        latinOffset = mixTunePrefs.getInt("latinOffset", 0).coerceIn(-MIX_LATIN_OFFSET_LIMIT, MIX_LATIN_OFFSET_LIMIT),
    ))
        private set

    private val cacheLoadJob = viewModelScope.launch {
        val cached = withContext(Dispatchers.IO) { fontIndexStore.load() }
        if (cached != null && cached.fonts.isNotEmpty()) {
            fonts = cached.fonts
            cachedFingerprint = cached.fingerprint
            normalizeMixSelections()
        }
        fontIndexKnown = cached != null
        fontCacheReady = true
        if (snapshot.installed) requestFontPrewarm()
    }

    // Keep these reads snapshot-observed; the memo only skips repeated filtering between updates.
    val filteredFonts: List<FontItem>
        get() = fontFilterMemo.filter(fonts, searchQuery)

    fun setSearchQuery(value: String) {
        _searchQuery = value
    }

    private fun updateFontTaskNotification(kind: String, state: String, message: String, progress: Int? = null) {
        val wasOngoing = fontTaskNotification?.ongoing == true
        val spec = FontTaskNotificationSpec(kind, state, message, progress)
        fontTaskNotification = spec
        // Publish before service creation or Root work so an immediate Home press has a notification.
        FontTaskNotificationController.notify(getApplication(), spec)
        if (spec.ongoing && !wasOngoing) {
            FontTaskNotificationController.start(getApplication())
        }
    }

    fun refresh() {
        refreshModuleState(includeExtras = true)
    }

    /**
     * Read the module status without the expensive extras.
     *
     * [force] drops an in-flight read first. Callers that just committed a
     * font selection need that: reusing a read that was issued before the
     * commit would publish the previous font back into the home card.
     */
    internal suspend fun refreshFontRuntime(force: Boolean = false) {
        if (force) invalidateModuleStateRead()
        refreshModuleState(includeExtras = false).join()
    }

    private fun invalidateModuleStateRead() {
        ++moduleStateReadGeneration
        refreshJob?.cancel()
        refreshJob = null
    }

    private fun refreshModuleState(includeExtras: Boolean): Job {
        refreshJob?.takeIf { it.isActive }?.let { return it }
        if (includeExtras) snapshot = snapshot.copy(loading = true, error = "")
        val readGeneration = ++moduleStateReadGeneration
        refreshJob = viewModelScope.launch {
            // Once a newer read starts, this one must not publish anything: a
            // read issued before a font switch would otherwise restore the old
            // selection after the switch already committed the new one.
            fun superseded(): Boolean = readGeneration != moduleStateReadGeneration
            // 先做轻量握手：快速确认 Root/模块身份并先点亮首页；
            // 随后再读完整状态刷新主页细节，避免首屏干等重状态脚本。
            if (!snapshot.rootGranted || !snapshot.installed) {
                val hello = ModuleHandshake.read()
                if (superseded()) return@launch
                if (hello.code != 0) {
                    if (!superseded()) snapshot = snapshot.copy(loading = false,
                        error = ModuleHandshake.failure(hello, "模块连接失败，请检查 Root 授权与模块安装"))
                    return@launch
                }
                val helloJson = try { ModuleHandshake.parse(hello.stdout) } catch (error: Exception) {
                    if (!superseded()) snapshot = snapshot.copy(loading = false,
                        error = error.message ?: ModuleHandshake.failure(hello, "模块回复不完整"))
                    return@launch
                }
                if (helloJson.optString("schema") == "ziyu-app-handshake-v1") {
                    val data = helloJson.optJSONObject("data")
                    if (data == null || !data.optBoolean("root") || !data.optBoolean("installed")) {
                        if (!superseded()) snapshot = snapshot.copy(loading = false, rootGranted = data?.optBoolean("root") == true,
                            error = "模块身份未通过握手核对，请检查模块安装")
                        return@launch
                    }
                    if (data.optBoolean("installed")) {
                        RootShell.rememberModule(data.optString("moduleDir"))
                        romCheckSupported = data.optBoolean("romCheck", false)
                        if (!superseded()) snapshot = parseSnapshot(helloJson.toString()).copy(detailsPending = true)
                    }
                } else if (helloJson.optString("status") != "legacy") {
                    if (!superseded()) snapshot = snapshot.copy(loading = false,
                        error = helloJson.optString("message").ifBlank { "模块握手未通过核对" })
                    return@launch
                }
            }
            val result = ModuleStatus.read()
            if (result.code != 0) {
                if (!superseded()) snapshot = snapshot.copy(
                    loading = false,
                    error = ModuleHandshake.failure(result, "模块详细状态读取失败，请重新检测"),
                )
                return@launch
            }
            val parsed = try {
                parseSnapshot(ModuleStatus.parse(result.stdout).toString())
            } catch (error: Exception) {
                snapshot.copy(loading = false, detailsPending = snapshot.installed,
                    error = error.message ?: "模块状态未读取完整")
            }
            if (superseded()) return@launch
            snapshot = parsed
            rebootRequired = parsed.rebootRequired
            if (parsed.taskType == "switch" && parsed.taskFont.isNotBlank() && parsed.taskFont != "default") {
                if (parsed.taskState == "failed") {
                    failedFontApplications = failedFontApplications + (
                        parsed.taskFont to parsed.taskMessage.ifBlank { "应用失败" }
                    )
                } else if (parsed.taskState == "success") {
                    failedFontApplications = failedFontApplications - parsed.taskFont
                }
            }
            if (parsed.effectFailed && parsed.activeFont !in setOf("", "default")) {
                failedFontApplications = failedFontApplications + (
                    parsed.activeFont to parsed.effectFailureMessage.ifBlank { "应用失败" }
                )
            }
            // An incomplete state reply must not fan out into more Root reads
            // and font prewarming while the connection still needs recovery.
            if (parsed.error.isNotBlank()) return@launch
            if (parsed.installed && includeExtras) {
                refreshReadExtras()
            }
            if (superseded()) return@launch
            resumePendingTask(parsed)
            if (parsed.installed && includeExtras) requestFontPrewarm()
        }
        return checkNotNull(refreshJob)
    }

    internal suspend fun checkRomOnForeground() {
        refreshJob?.join()
        if (!snapshot.rootGranted || !snapshot.installed || !romCheckSupported) return
        var action = "check"
        var polls = 0
        while (true) {
            val result = RootShell.exec("sh ${RootShell.quote(bridge)} rom_check $action", timeoutMs = 12_000L)
            val values = result.stdout.lineSequence().mapNotNull { line ->
                val split = line.indexOf('=')
                if (split > 0) line.substring(0, split) to line.substring(split + 1).trimEnd('\r') else null
            }.toMap()
            if (result.code != 0 || values["status"] != "ok") {
                romCheckMessage = "ROM 自动检查暂未完成，未请求模块重刷；可到设置 → 开机保护查看状态"
                return
            }
            val state = values["rom_state"].orEmpty()
            romCheckMessage = if (state in setOf("unchanged", "initialized", "deferred")) "" else values["message"].orEmpty()
            if (state !in setOf("running", "queued") || polls >= 160) {
                if (state == "complete") refreshFontRuntime()
                return
            }
            // Only the first request can launch work. Follow-up polls are
            // read-only, stop with the lifecycle, and never retry a failure.
            action = "status"
            polls++
            delay(4_000L)
        }
    }

    fun ensureFonts(force: Boolean = false) {
        if (force) {
            refreshFonts(force = true)
            return
        }
        requestFontPrewarm()
    }

    fun refreshFonts(force: Boolean = false) {
        if (fontDeletionInProgress) {
            if (force) pendingForceRefresh = true
            return
        }
        if (fontRequestJob?.isActive == true) {
            if (force) pendingForceRefresh = true
            return
        }
        launchFontWork(force = force, showErrors = force)
    }

    fun importSystemFonts() {
        if (operationBusy || mixState.busy || !snapshot.installed) return
        operationBusy = true
        operationMessage = "正在读取并添加系统原厂字体…"
        fontError = ""
        viewModelScope.launch {
            try {
                val start = RootShell.exec(
                    "sh ${RootShell.quote(bridge)} import_system_fonts start",
                    timeoutMs = 20_000L,
                )
                if (start.code != 0) {
                    error(start.stderr.trim().ifBlank { "系统字体导出启动失败" })
                    operationMessage = ""
                    return@launch
                }
                operationMessage = "系统字体正在后台导出（约 1~3 分钟），完成后自动刷新字体库…"
                var polls = 0
                while (polls < 80) {
                    delay(3_000L)
                    polls += 1
                    val status = RootShell.exec(
                        "sh ${RootShell.quote(bridge)} import_system_fonts status",
                        timeoutMs = 15_000L,
                    )
                    val root = runCatching { firstJson(status.stdout) }.getOrNull() ?: continue
                    val state = root.optString("state")
                    if (state == "running") continue
                    if (root.optString("status") == "ok") {
                        operationMessage = "已添加系统默认中文、英文和数字字体，可在组合页选择"
                        refreshFonts(force = true)
                    } else {
                        error(root.optString("message", "系统字体添加失败"))
                        operationMessage = ""
                    }
                    return@launch
                }
                operationMessage = "系统字体仍在后台导出，稍后打开字体库刷新即可"
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                fontError = error.message ?: "系统字体添加失败"
                operationMessage = ""
            } finally {
                operationBusy = false
            }
        }
    }

    private fun requestFontPrewarm() {
        if (prewarmRequested && fonts.isNotEmpty()) return
        prewarmRequested = true
        if (fontRequestJob?.isActive == true) return
        launchFontWork(force = false, showErrors = false)
    }

    private fun launchFontWork(force: Boolean, showErrors: Boolean) {
        fontRequestJob = viewModelScope.launch {
            cacheLoadJob.join()
            if (!snapshot.installed && snapshot.versionCode == 0) return@launch
            val hadFonts = fonts.isNotEmpty()
            fontIndexCurrent = false
            fontLoading = !hadFonts
            fontRefreshing = hadFonts
            if (showErrors) fontError = ""
            try {
                when {
                    force -> rebuildFontIndex(showErrors = true)
                    fonts.isEmpty() -> rebuildFontIndex(showErrors = showErrors)
                    else -> refreshOnlyWhenChanged(showErrors = showErrors)
                }
            } finally {
                fontLoading = false
                fontRefreshing = false
                fontRequestJob = null
                if (pendingForceRefresh && currentCoroutineContext().isActive) {
                    pendingForceRefresh = false
                    refreshFonts(force = true)
                }
            }
        }
    }

    private suspend fun refreshOnlyWhenChanged(showErrors: Boolean) {
        val fingerprint = readFontFingerprint()
        if (fingerprint == null) {
            if (showErrors) fontError = "无法检查字体目录变化，已继续使用本地索引"
            return
        }
        if (fingerprint.currentFont.isNotBlank()) {
            snapshot = snapshot.copy(activeFont = fingerprint.currentFont, activeFontName = resolvedFontName(fingerprint.currentFont))
        }
        if (fingerprint.value.isNotBlank() && fingerprint.value == cachedFingerprint) {
            persistFontIndex(currentFont = fingerprint.currentFont)
            fontIndexCurrent = true
            return
        }
        rebuildFontIndex(
            showErrors = showErrors,
            knownFingerprint = fingerprint,
        )
    }

    private suspend fun rebuildFontIndex(
        showErrors: Boolean,
        knownFingerprint: FontFingerprint? = null,
    ) {
        val mutationGeneration = fontIndexMutationGeneration
        val suffix = if (knownFingerprint != null || fonts.isNotEmpty()) " refresh" else ""
        val result = RootShell.exec(
            "sh ${RootShell.quote(bridge)} fonts$suffix",
            timeoutMs = 60_000L,
        )
        if (result.code != 0) {
            if (fonts.isEmpty() || showErrors) {
                fontError = result.stderr.ifBlank { "字体库读取失败" }
            }
            return
        }
        try {
            val fallbackCurrent = knownFingerprint?.currentFont ?: snapshot.activeFont
            val (parsedFonts, current) = withContext(Dispatchers.Default) {
                val root = firstJson(result.stdout)
                if (root.optString("status") != "ok") error(root.optString("message", "字体库读取失败"))
                val data = root.getJSONObject("data")
                parseFonts(data.optJSONArray("fonts") ?: JSONArray()) to data.optString("current", fallbackCurrent)
            }
            val fingerprint = knownFingerprint ?: readFontFingerprint()
            // A scan started before/during deletion must not resurrect its cards
            // or overwrite the confirmed result. Queue one current scan instead.
            if (mutationGeneration != fontIndexMutationGeneration || fontDeletionInProgress) {
                pendingForceRefresh = true
                return
            }
            fonts = parsedFonts
            fontIndexKnown = true
            fontIndexCurrent = true
            snapshot = snapshot.copy(activeFont = current, activeFontName = resolvedFontName(current))
            cachedFingerprint = fingerprint?.value.orEmpty()
            normalizeMixSelections()
            persistFontIndex(currentFont = current)
            fontError = ""
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            if (fonts.isEmpty() || showErrors) {
                fontError = error.message ?: "字体库解析失败"
            }
        }
    }

    private suspend fun readFontFingerprint(): FontFingerprint? {
        val result = RootShell.exec(
            "if [ -f ${RootShell.quote(fingerprintBridge)} ]; then " +
                "sh ${RootShell.quote(fingerprintBridge)} fingerprint; else exit 127; fi",
            timeoutMs = 8_000L,
        )
        if (result.code != 0) return null
        return runCatching {
            val root = firstJson(result.stdout)
            if (root.optString("status") != "ok") return@runCatching null
            val data = root.optJSONObject("data") ?: return@runCatching null
            FontFingerprint(
                value = data.optString("fingerprint", ""),
                currentFont = data.optString("current", snapshot.activeFont),
            )
        }.getOrNull()
    }

    private suspend fun persistFontIndex(currentFont: String = snapshot.activeFont) {
        val index = CachedFontIndex(
            fingerprint = cachedFingerprint,
            currentFont = currentFont.ifBlank { "default" },
            fonts = fonts,
            savedAt = System.currentTimeMillis(),
        )
        withContext(Dispatchers.IO) {
            runCatching { fontIndexStore.save(index) }
        }
    }

    fun refreshMixConfig() {
        if (mixState.loading || mixState.busy) return
        val editRevision = mixEditRevision
        val keepSelection = editRevision > 0L
        mixState = mixState.copy(loading = true, error = "")
        mixConfigJob?.cancel()
        mixConfigJob = viewModelScope.launch {
            val result = RootShell.exec(
                "sh ${RootShell.quote(bridge)} mix_config",
                timeoutMs = 25_000L,
            )
            try {
                if (result.code != 0) error(result.stderr.ifBlank { "组合配置读取失败" })
                val root = firstJson(result.stdout)
                if (root.optString("status") != "ok") error(root.optString("message", "组合配置读取失败"))
                val data = root.getJSONObject("data")
                // The response describes the last generated combination. A user
                // may have loaded/edited a different profile while it was in flight,
                // or left and returned to the page with an ungenerated selection.
                if (keepSelection || editRevision != mixEditRevision) {
                    mixState = mixState.copy(
                        loading = false,
                        enabled = data.optBoolean("enabled", false),
                        manualTuneSupported = data.optBoolean("manualTuneSupported", false),
                        multiWeightSupported = data.optBoolean("multiWeightSupported", false),
                    )
                    return@launch
                }
                val cjkWeight = data.optInt("cjkWeight", mixState.cjkWeight).coerceIn(1, 1000)
                val latinWeight = data.optInt("latinWeight", mixState.latinWeight).coerceIn(1, 1000)
                val digitWeight = data.optInt("digitWeight", mixState.digitWeight).coerceIn(1, 1000)
                val parsedTargetWeights = parseTargetWeights(data.optString("targetWeights"))
                val remoteMultiWeight = parsedTargetWeights.size >= 2
                val restoredWeights = if (remoteMultiWeight) parsedTargetWeights else mixState.targetWeights
                val restoredPreviewWeight = restoredWeights.minByOrNull { kotlin.math.abs(it - 400) } ?: 400
                mixState = mixState.copy(
                    loading = false,
                    enabled = data.optBoolean("enabled", false),
                    cjk = data.optString("cjk", mixState.cjk),
                    latin = data.optString("latin", mixState.latin),
                    digit = data.optString("digit", mixState.digit),
                    cjkWeight = cjkWeight,
                    latinWeight = latinWeight,
                    digitWeight = digitWeight,
                    cjkAxes = parseAxes(data.optString("cjkAxes"), cjkWeight),
                    latinAxes = parseAxes(data.optString("latinAxes"), latinWeight),
                    digitAxes = parseAxes(data.optString("digitAxes"), digitWeight),
                    manualTuneSupported = data.optBoolean("manualTuneSupported", false),
                    multiWeightSupported = data.optBoolean("multiWeightSupported", false),
                    multiWeightEnabled = remoteMultiWeight,
                    targetWeights = restoredWeights,
                    latinWeightOffset = data.optInt("latinWeightOffset", 0).coerceIn(-MIX_WEIGHT_OFFSET_LIMIT, MIX_WEIGHT_OFFSET_LIMIT),
                    digitWeightOffset = data.optInt("digitWeightOffset", 0).coerceIn(-MIX_WEIGHT_OFFSET_LIMIT, MIX_WEIGHT_OFFSET_LIMIT),
                    previewWeight = restoredPreviewWeight,
                    latinSize = (if (mixTunePrefs.contains("latinSize")) mixState.latinSize
                        else data.optInt("latinSize", 0)).coerceIn(-MIX_LATIN_SIZE_LIMIT, MIX_LATIN_SIZE_LIMIT),
                    latinOffset = (if (mixTunePrefs.contains("latinOffset")) mixState.latinOffset
                        else data.optInt("latinOffset", 0)).coerceIn(-MIX_LATIN_OFFSET_LIMIT, MIX_LATIN_OFFSET_LIMIT),
                    message = if (data.optBoolean("enabled", false)) "当前正在使用复合字体" else "可直接生成新的复合字体",
                    error = "",
                )
                normalizeMixSelections()
            } catch (error: Throwable) {
                val message = error.message.orEmpty()
                mixState = if (message.contains("interrupted by close", ignoreCase = true)) {
                    mixState.copy(loading = false, error = "")
                } else {
                    mixState.copy(loading = false, error = message.ifBlank { "组合配置读取失败" })
                }
            }
        }
    }

    fun updateMixFont(slot: MixSlot, fontId: String) {
        if (mixState.busy || operationBusy) return
        val font = fonts.firstOrNull { it.id == fontId }
        if (font == null || !font.valid) {
            mixState = mixState.copy(error = "所选字体不可用，请重新选择字体")
            return
        }
        if (font.combination) {
            mixState = mixState.copy(error = "组合字体不能作为新的组合源字体，请选择普通字体")
            return
        }
        mixEditRevision++
        mixState = when (slot) {
            MixSlot.Cjk -> mixState.copy(cjk = fontId, cjkAxes = mapOf("wght" to mixState.cjkWeight.toFloat()))
            MixSlot.Latin -> mixState.copy(latin = fontId, latinAxes = mapOf("wght" to mixState.latinWeight.toFloat()))
            MixSlot.Digit -> mixState.copy(digit = fontId, digitAxes = mapOf("wght" to mixState.digitWeight.toFloat()))
        }
    }

    fun updateMixWeight(slot: MixSlot, weight: Int) {
        updateMixAxis(slot, "wght", weight.coerceIn(1, 1000).toFloat())
    }

    fun updateMixAxis(slot: MixSlot, tag: String, value: Float) {
        if (mixState.busy || operationBusy) return
        val cleanTag = tag.trim()
        if (cleanTag.length != 4 || !value.isFinite()) return
        val safe = if (cleanTag == "wght") value.coerceIn(1f, 1000f) else value
        mixEditRevision++
        mixState = when (slot) {
            MixSlot.Cjk -> mixState.copy(
                cjkWeight = if (cleanTag == "wght") safe.roundToInt() else mixState.cjkWeight,
                cjkAxes = mixState.cjkAxes + (cleanTag to safe),
            )
            MixSlot.Latin -> mixState.copy(
                latinWeight = if (cleanTag == "wght") safe.roundToInt() else mixState.latinWeight,
                latinAxes = mixState.latinAxes + (cleanTag to safe),
            )
            MixSlot.Digit -> mixState.copy(
                digitWeight = if (cleanTag == "wght") safe.roundToInt() else mixState.digitWeight,
                digitAxes = mixState.digitAxes + (cleanTag to safe),
            )
        }
    }

    fun updateMixTune(size: Int, offset: Int) {
        if (mixState.busy || operationBusy) return
        val safeSize = size.coerceIn(-MIX_LATIN_SIZE_LIMIT, MIX_LATIN_SIZE_LIMIT)
        val safeOffset = offset.coerceIn(-MIX_LATIN_OFFSET_LIMIT, MIX_LATIN_OFFSET_LIMIT)
        if (mixState.latinSize == safeSize && mixState.latinOffset == safeOffset &&
            mixTunePrefs.contains("latinSize") && mixTunePrefs.contains("latinOffset")) return
        mixEditRevision++
        mixState = mixState.copy(latinSize = safeSize, latinOffset = safeOffset)
        mixTunePrefs.edit().putInt("latinSize", safeSize).putInt("latinOffset", safeOffset).apply()
    }

    fun setMixMultiWeightEnabled(enabled: Boolean) {
        if (mixState.busy || operationBusy) return
        if (mixState.multiWeightEnabled == enabled) return
        mixEditRevision++
        val weights = mixState.targetWeights.takeIf { it.size >= 2 } ?: MIX_DEFAULT_MULTI_WEIGHTS
        val preview = if (mixState.previewWeight in weights) mixState.previewWeight
        else weights.minByOrNull { kotlin.math.abs(it - 400) } ?: 400
        mixState = mixState.copy(
            multiWeightEnabled = enabled,
            targetWeights = weights,
            previewWeight = preview,
            error = "",
        )
    }

    fun toggleMixTargetWeight(weight: Int) {
        if (mixState.busy || operationBusy) return
        if (weight !in MIX_STANDARD_WEIGHTS) return
        val current = mixState.targetWeights
        val next = if (weight in current) {
            if (current.size <= 2) return
            current - weight
        } else {
            (current + weight).distinct().sorted()
        }
        mixEditRevision++
        val nextPreview = if (mixState.previewWeight in next) mixState.previewWeight
        else next.minByOrNull { kotlin.math.abs(it - 400) } ?: next.first()
        mixState = mixState.copy(targetWeights = next, previewWeight = nextPreview, error = "")
    }

    fun setMixTargetWeights(weights: List<Int>) {
        if (mixState.busy || operationBusy) return
        val clean = weights.filter { it in MIX_STANDARD_WEIGHTS }.distinct().sorted()
        if (clean.size < 2) return
        mixEditRevision++
        val nextPreview = if (mixState.previewWeight in clean) mixState.previewWeight
        else clean.minByOrNull { kotlin.math.abs(it - 400) } ?: clean.first()
        mixState = mixState.copy(targetWeights = clean, previewWeight = nextPreview, error = "")
    }

    fun setMixWeightOffsets(latinOffset: Int, digitOffset: Int) {
        if (mixState.busy || operationBusy) return
        val safeLatin = latinOffset.coerceIn(-MIX_WEIGHT_OFFSET_LIMIT, MIX_WEIGHT_OFFSET_LIMIT)
        val safeDigit = digitOffset.coerceIn(-MIX_WEIGHT_OFFSET_LIMIT, MIX_WEIGHT_OFFSET_LIMIT)
        if (mixState.latinWeightOffset == safeLatin && mixState.digitWeightOffset == safeDigit) return
        mixEditRevision++
        mixState = mixState.copy(latinWeightOffset = safeLatin, digitWeightOffset = safeDigit, error = "")
    }

    fun setMixPreviewWeight(weight: Int) {
        if (weight !in mixState.targetWeights) return
        mixState = mixState.copy(previewWeight = weight)
    }

    fun applyMixProfile(profile: StudioProfile): String? {
        if (mixState.busy || operationBusy) return "请等待当前任务完成"
        val sources = MixSlot.entries.map { slot ->
            val config = profile.slots[slot] ?: return "方案不完整"
            val font = fonts.firstOrNull { it.id == config.fontId }
                ?: return "找不到字体：${config.fontName}"
            if (!font.valid || font.combination) return "请选择可用的原字体：${font.name}"
            if (config.axes.size > 16 || config.axes.any { (tag, value) ->
                    tag.length != 4 || tag.any { it.code !in 33..126 } || !value.isFinite()
                }) return "方案中的字体参数无效"
            config
        }
        fun axes(index: Int) = sources[index].axes + ("wght" to
            (sources[index].axes["wght"] ?: sources[index].weight.toFloat()).coerceIn(1f, 1000f))
        val cjkAxes = axes(0)
        val latinAxes = axes(1)
        val digitAxes = axes(2)
        val size = profile.latinSize.coerceIn(-MIX_LATIN_SIZE_LIMIT, MIX_LATIN_SIZE_LIMIT)
        val offset = profile.latinOffset.coerceIn(-MIX_LATIN_OFFSET_LIMIT, MIX_LATIN_OFFSET_LIMIT)
        val profileWeights = profile.targetWeights.filter { it in MIX_STANDARD_WEIGHTS }.distinct().sorted()
        val multiWeight = profile.multiWeightEnabled && profileWeights.size >= 2
        val targetWeights = if (multiWeight) profileWeights else mixState.targetWeights
        val latinWeightOffset = profile.latinWeightOffset.coerceIn(-MIX_WEIGHT_OFFSET_LIMIT, MIX_WEIGHT_OFFSET_LIMIT)
        val digitWeightOffset = profile.digitWeightOffset.coerceIn(-MIX_WEIGHT_OFFSET_LIMIT, MIX_WEIGHT_OFFSET_LIMIT)
        // Validate all sources first, then publish the whole selection once.
        // Keep fractional axis coordinates; the integer label is display-only.
        mixEditRevision++
        mixState = mixState.copy(
            cjk = sources[0].fontId, latin = sources[1].fontId, digit = sources[2].fontId,
            cjkWeight = cjkAxes.getValue("wght").roundToInt(),
            latinWeight = latinAxes.getValue("wght").roundToInt(),
            digitWeight = digitAxes.getValue("wght").roundToInt(),
            cjkAxes = cjkAxes, latinAxes = latinAxes, digitAxes = digitAxes,
            latinSize = size, latinOffset = offset,
            multiWeightEnabled = multiWeight,
            targetWeights = targetWeights,
            latinWeightOffset = if (multiWeight) latinWeightOffset else 0,
            digitWeightOffset = if (multiWeight) digitWeightOffset else 0,
            previewWeight = targetWeights.minByOrNull { kotlin.math.abs(it - 400) } ?: 400,
            error = "", message = "方案已载入",
        )
        mixTunePrefs.edit().putInt("latinSize", size).putInt("latinOffset", offset).apply()
        return null
    }

    fun startMix(name: String) {
        if (mixState.busy || operationBusy) return
        if (!mixState.manualTuneSupported && (mixState.latinSize != 0 || mixState.latinOffset != 0)) {
            mixState = mixState.copy(error = "当前模块不支持英数微调，请更新配套模块或恢复默认微调")
            return
        }
        val useMultiWeight = mixState.multiWeightEnabled
        val targetWeights = mixState.targetWeights.filter { it in MIX_STANDARD_WEIGHTS }.distinct().sorted()
        if (useMultiWeight) {
            if (!mixState.multiWeightSupported) {
                mixState = mixState.copy(error = "当前模块不支持多字重组合，请更新配套模块或切换单字重")
                return
            }
            if (targetWeights.size < 2) {
                mixState = mixState.copy(error = "多字重模式至少需要选择 2 个字重")
                return
            }
        }
        val combinationName = name.trim()
        if (combinationName.isBlank() || combinationName.length > 60 ||
            combinationName.any { it in "\r\n\t/\\\u0000|" }) {
            mixState = mixState.copy(error = "请输入 1–60 个字符的组合名称，不含路径分隔符或换行")
            return
        }
        val cjk = mixState.cjk
        val latin = mixState.latin
        val digit = mixState.digit
        if (cjk.isBlank() || latin.isBlank() || digit.isBlank()) {
            mixState = mixState.copy(error = "请先选择中文、英文和数字字体")
            return
        }
        val selectedFonts = listOf(cjk, latin, digit).map { id -> fonts.firstOrNull { it.id == id } }
        if (selectedFonts.any { it?.combination == true }) {
            mixState = mixState.copy(error = "组合字体不能再次参与组合，请选择普通字体")
            return
        }
        if (selectedFonts.any { it == null || !it.valid }) {
            mixState = mixState.copy(error = "所选字体不可用，请重新选择中文、英文和数字字体")
            return
        }

        val cjkAxes = serializeAxes(mixState.cjkAxes, mixState.cjkWeight)
        val latinAxes = serializeAxes(mixState.latinAxes, mixState.latinWeight)
        val digitAxes = serializeAxes(mixState.digitAxes, mixState.digitWeight)
        val latinSize = mixState.latinSize
        val latinOffset = mixState.latinOffset
        val targetWeightsArg = if (useMultiWeight) targetWeights.joinToString(",") else ""
        val latinWeightOffsetArg = if (useMultiWeight) mixState.latinWeightOffset.toString() else "0"
        val digitWeightOffsetArg = if (useMultiWeight) mixState.digitWeightOffset.toString() else "0"
        mixState = mixState.copy(
            busy = true,
            taskId = "",
            taskState = "queued",
            message = if (useMultiWeight) "正在提交 ${targetWeights.size} 档多字重组合任务…" else "正在提交复合字体任务…",
            progress = 1,
            error = "",
        )
        updateFontTaskNotification("mix", "queued", mixState.message)
        viewModelScope.launch {
            try {
                val command = buildString {
                    append("sh ${RootShell.quote(bridge)} mix_start ")
                    append(RootShell.quote(cjk)).append(' ')
                    append(RootShell.quote(latin)).append(' ')
                    append(RootShell.quote(digit)).append(' ')
                    append(RootShell.quote(cjkAxes)).append(' ')
                    append(RootShell.quote(latinAxes)).append(' ')
                    append(RootShell.quote(digitAxes)).append(' ')
                    append(RootShell.quote(combinationName)).append(' ')
                    selectedFonts[0]!!.sourceLabel().let { append(RootShell.quote(it)).append(' ') }
                    selectedFonts[1]!!.sourceLabel().let { append(RootShell.quote(it)).append(' ') }
                    append(RootShell.quote(selectedFonts[2]!!.sourceLabel()))
                    append(' ').append(RootShell.quote(latinSize.toString()))
                    append(' ').append(RootShell.quote(latinOffset.toString()))
                    append(' ').append(RootShell.quote(targetWeightsArg))
                    append(' ').append(RootShell.quote(latinWeightOffsetArg))
                    append(' ').append(RootShell.quote(digitWeightOffsetArg))
                }
                val start = RootShell.exec(command, timeoutMs = 20_000L)
                if (start.code != 0) error(start.stderr.ifBlank { "无法启动复合字体任务" })
                val root = firstJson(start.stdout)
                if (root.optString("status") != "ok") error(root.optString("message", "无法启动复合字体任务"))
                val taskId = root.optJSONObject("data")?.optString("task").orEmpty()
                if (taskId.isBlank()) error("复合字体任务 ID 缺失")
                watchMixTask(taskId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                finishMixFailure(error.message ?: "复合字体生成失败")
            }
        }
    }

    fun prewarmFont(fontId: String) {
        if (fontId.isBlank() || fontId == "default" || !snapshot.installed) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                RootShell.exec(
                    "sh ${RootShell.quote(bridge)} prewarm ${RootShell.quote(fontId)}",
                    timeoutMs = 6_000L,
                )
            }
        }
    }

    fun handleOnlineFontImported(
        fontId: String,
        displayName: String,
        supportsCjk: Boolean,
        onReady: (FontItem) -> Unit,
    ) {
        viewModelScope.launch {
            cachedFingerprint = ""
            refreshFonts(force = true)
            fontRequestJob?.join()
            val found = fonts.firstOrNull { it.id == fontId && it.valid }
                ?: FontItem(
                    id = fontId,
                    name = displayName.ifBlank { fontId },
                    format = "TTF",
                    size = "",
                    date = "",
                    variable = false,
                    valid = true,
                    error = "",
                    weights = listOf("regular"),
                    supportsCjk = supportsCjk,
                )
            onReady(found)
        }
    }

    fun applyFont(fontId: String) = startApplyFont(fontId, false)

    private fun startApplyFont(fontId: String, restartAfter: Boolean) {
        if (operationBusy || mixState.busy) return
        fontCompatibilityNotice = null
        restartAfterCompatibilityNotice = false
        operationBusy = true
        if (fontId != "default") {
            failedFontApplications = failedFontApplications - fontId
        }
        operationMessage = if (fontId == "default") "正在准备恢复系统字体…" else "正在验证并应用字体…"
        snapshot = snapshot.copy(taskType = "switch", taskFont = fontId, taskState = "queued", taskMessage = operationMessage, taskProgress = 0)
        updateFontTaskNotification("switch", "queued", operationMessage)
        viewModelScope.launch {
            try {
                if (fontId != "default") {
                    val validation = RootShell.exec(
                        "sh ${RootShell.quote(bridge)} validate ${RootShell.quote(fontId)}",
                        timeoutMs = 35_000L,
                    )
                    if (validation.code != 0) error(validation.stderr.ifBlank { "字体验证失败" })
                    val validationJson = firstJson(validation.stdout)
                    if (validationJson.optString("status") != "ok" ||
                        validationJson.optJSONObject("data")?.optBoolean("valid", true) == false
                    ) {
                        error(
                            validationJson.optString(
                                "message",
                                validationJson.optJSONObject("data")?.optString("error", "字体文件不可用")
                                    ?: "字体文件不可用",
                            ),
                        )
                    }
                }

                val start = RootShell.exec(
                    "sh ${RootShell.quote(bridge)} switch_start ${RootShell.quote(fontId)}",
                    timeoutMs = 20_000L,
                )
                if (start.code != 0) error(start.stderr.ifBlank { "无法启动字体切换" })
                val startJson = firstJson(start.stdout)
                if (startJson.optString("status") != "ok") error(startJson.optString("message", "无法启动字体切换"))
                val taskId = startJson.optJSONObject("data")?.optString("task").orEmpty()
                if (taskId.isBlank()) error("字体任务 ID 缺失")
                watchSwitchTask(taskId, fontId, restartAfter)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                operationMessage = error.message ?: "字体应用失败"
                snapshot = snapshot.copy(taskType = "switch", taskFont = fontId, taskState = "failed", taskMessage = operationMessage, taskProgress = 100)
                if (fontId.isNotBlank() && fontId != "default") {
                    failedFontApplications = failedFontApplications + (fontId to operationMessage)
                }
                updateFontTaskNotification("switch", "failed", operationMessage)
                operationBusy = false
            }
        }
    }

    fun deleteFont(fontId: String) {
        deleteFonts(setOf(fontId))
    }

    fun deleteFonts(fontIds: Set<String>) {
        val availableIds = fonts.map { it.id }.toSet() - pendingFontDeletionIds
        val selectedIds = fontIds
            .map(String::trim)
            .filter { it.isNotBlank() && it != "default" && it in availableIds }
            .distinct()
        if ((operationBusy && !fontDeletionInProgress) || mixState.busy || selectedIds.isEmpty()) return
        operationBusy = true
        fontIndexMutationGeneration++
        pendingFontDeletionIds = pendingFontDeletionIds + selectedIds
        fontDeletionQueue.addLast(selectedIds)
        operationMessage = "正在后台删除 ${pendingFontDeletionIds.size} 款字体…"
        updateFontTaskNotification("delete", "running", operationMessage)
        if (fontDeletionJob?.isActive == true) return
        fontDeletionJob = viewModelScope.launch {
            var deletedCount = 0
            val failures = linkedMapOf<String, String>()
            try {
                while (fontDeletionQueue.isNotEmpty()) {
                    val batch = fontDeletionQueue.removeFirst()
                    try {
                        val command = buildString {
                            append("sh ").append(RootShell.quote(bridge)).append(" delete_many")
                            batch.forEach { append(' ').append(RootShell.quote(it)) }
                        }
                        val result = RootShell.exec(command, timeoutMs = 90_000L)
                        val root = runCatching { firstJson(result.stdout) }.getOrNull()
                        val data = root?.optJSONObject("data") ?: root
                        val deletedIds = data?.optJSONArray("deletedIds")
                        // A failed batch may have completed a verified subset.
                        // Restore only unconfirmed cards and retain their metadata.
                        val confirmed = if (deletedIds != null) {
                            (0 until deletedIds.length()).map { deletedIds.optString(it) }
                                .filter { it in batch }.toSet()
                        } else emptySet()
                        fonts = fonts.filterNot { it.id in confirmed }
                        if (confirmed.isNotEmpty()) failedFontApplications = failedFontApplications - confirmed
                        deletedCount += confirmed.size
                        confirmed.forEach { failures.remove(it) }
                        if (result.code != 0 || root?.optString("status") != "ok") {
                            error(root?.optString("message").orEmpty().ifBlank {
                                result.stderr.ifBlank { "字体删除失败" }
                            })
                        }
                        if (deletedIds != null && !confirmed.containsAll(batch)) {
                            error("后台删除未全部完成，未删除的字体已恢复到列表")
                        }
                        if (deletedIds == null) {
                            // Older modules acknowledge only whole-batch success.
                            fonts = fonts.filterNot { it.id in batch }
                            failedFontApplications = failedFontApplications - batch.toSet()
                            deletedCount += batch.size
                            batch.forEach { failures.remove(it) }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Throwable) {
                        val remaining = batch.filter { id -> fonts.any { it.id == id } }
                        remaining.ifEmpty { listOf(batch.first()) }.forEach {
                            failures[it] = error.message ?: "请查看日志"
                        }
                    } finally {
                        fontIndexMutationGeneration++
                        pendingFontDeletionIds = pendingFontDeletionIds - batch.toSet()
                        cachedFingerprint = ""
                    }
                    normalizeMixSelections()
                    persistFontIndex()
                }
                operationMessage = if (failures.isEmpty()) "已删除 $deletedCount 款字体"
                else "已删除 $deletedCount 款字体。${failures.values.distinct().joinToString("\n")}"
                updateFontTaskNotification("delete", if (failures.isEmpty()) "success" else "failed", operationMessage, 100)
            } catch (cancelled: CancellationException) {
                operationMessage = "字体删除已取消，将重新核对字体库"
                updateFontTaskNotification("delete", "cancelled", operationMessage)
                throw cancelled
            } catch (error: Throwable) {
                operationMessage = "字体删除失败：${error.message ?: "请查看日志"}"
                updateFontTaskNotification("delete", "failed", operationMessage)
                normalizeMixSelections()
                persistFontIndex()
            } finally {
                fontIndexMutationGeneration++
                cachedFingerprint = ""
                pendingFontDeletionIds = emptySet()
                fontDeletionQueue.clear()
                fontDeletionJob = null
                operationBusy = false
                if (currentCoroutineContext().isActive) {
                    if (fontRequestJob?.isActive != true) pendingForceRefresh = false
                    refreshFonts(force = true)
                }
            }
        }
    }

    var rebootError by mutableStateOf("")
        private set
    var rebootErrorTitle by mutableStateOf("重启失败")
        private set
    fun dismissRebootError() { rebootError = "" }

    var rebootChoiceVisible by mutableStateOf(false)
        private set
    var rebootChoiceMessage by mutableStateOf("")
        private set
    var rebootChoiceMode by mutableStateOf("reboot")
        private set
    var rebootChoiceFinal by mutableStateOf(false)
        private set
    val rebootChoiceLabel: String get() = when (rebootChoiceMode) {
        "soft" -> "内核软重启"
        else -> "普通重启"
    }

    fun setTemporaryRootModeCached(enabled: Boolean) {
        if (snapshot.temporaryRootMode != enabled) {
            snapshot = snapshot.copy(temporaryRootMode = enabled)
        }
    }

    fun rebootDevice() {
        when {
            snapshot.temporaryRootMode && snapshot.softRebootState != "cleanup-failed" ->
                chooseRestart("soft")
            snapshot.rootManager == "FinaSU" ->
                showRestartOptions()
            else ->
                chooseRestart("reboot")
        }
    }

    var rebootOptionsVisible by mutableStateOf(false)
        private set
    var restartSoftSupported by mutableStateOf<Boolean?>(null)
        private set
    private var restartCapabilityJob: Job? = null

    fun showRestartOptions() {
        if (rebootRequestJob?.isActive == true || rebootChoiceVisible || rebootOptionsVisible) return
        val checkFinaSu = snapshot.rootManager == "FinaSU"
        restartSoftSupported = if (checkFinaSu) null else true
        rebootOptionsVisible = true
        if (checkFinaSu) {
            restartCapabilityJob = viewModelScope.launch {
                val result = RootShell.exec("sh ${RootShell.quote(bridge)} soft_reboot status", timeoutMs = 8_000L)
                val response = runCatching { firstJson(result.stdout) }.getOrNull()
                restartSoftSupported = result.code == 0 && response?.optString("status") == "ok" &&
                    response.optJSONObject("data")?.optBoolean("supported") == true
            }
        }
    }

    fun dismissRestartOptions() {
        restartCapabilityJob?.cancel()
        restartCapabilityJob = null
        rebootOptionsVisible = false
    }

    fun chooseRestartFromOptions(mode: String) {
        if (!rebootOptionsVisible || mode !in setOf("reboot", "soft")) return
        if (mode == "soft" && restartSoftSupported != true) return
        dismissRestartOptions()
        rebootChoiceMode = mode
        rebootChoiceFinal = true
        rebootChoiceMessage = when (mode) {
            "soft" -> "内核软重启会重新加载模块和字体，并核对重启后的 PPID。请先保存其他应用中的内容。"
            else -> "手机将完整重启，启动后自动核验字体。请先保存其他应用中的内容。"
        }
        rebootChoiceVisible = true
    }
    fun chooseRestart(mode: String) {
        if (mode !in setOf("reboot", "soft")) return
        if (rebootRequestJob?.isActive == true || rebootChoiceVisible) return
        rebootChoiceMode = mode
        rebootChoiceFinal = false
        rebootChoiceMessage = when (mode) {
            "soft" -> "重新加载模块和字体，请先保存其他应用中的内容。"
            else -> "重启手机，请先保存其他应用中的内容。"
        }
        rebootChoiceVisible = true
    }
    fun dismissRebootChoice() {
        rebootChoiceVisible = false
    }
    fun confirmReboot() {
        if (!rebootChoiceVisible) return
        if (!rebootChoiceFinal) {
            rebootChoiceFinal = true
            rebootChoiceMessage = "其他应用将关闭，请确认已保存内容。"
            return
        }
        dismissRebootChoice()
        requestDeviceReboot()
    }

    private fun requestDeviceReboot() {
        if (rebootRequestJob?.isActive == true) return
        // Complete reboot stays independent from font-task busy state. The
        // normal request has a nonce-scoped receipt and a detached worker.
        val mode = rebootChoiceMode
        val requestId = UUID.randomUUID().toString()
        rebootError = ""
        rebootErrorTitle = "重启失败"
        operationMessage = "正在请求${rebootChoiceLabel}…"
        rebootRequestJob = viewModelScope.launch {
            val command = when (mode) {
                "soft" -> "soft_reboot request"
                else -> "reboot ${RootShell.quote(requestId)}"
            }
            val result = RootShell.exec("sh ${RootShell.quote(bridge)} $command", timeoutMs = if (mode == "reboot") 15_000L else 60_000L)
            val response = runCatching { firstJson(result.stdout) }.getOrNull()
            if (mode == "reboot") {
                fun receipt(output: String): JSONObject? = runCatching {
                    val reply = firstJson(output)
                    val data = reply.optJSONObject("data")
                    data?.takeIf { reply.optString("status") == "ok" && it.optString("requestId") == requestId }
                }.getOrNull()
                suspend fun readReceipt(): JSONObject? {
                    val status = RootShell.exec(
                        "sh ${RootShell.quote(bridge)} reboot_status ${RootShell.quote(requestId)}",
                        timeoutMs = 8_000L,
                    )
                    return receipt(status.stdout)
                }
                var accepted = receipt(result.stdout)
                val legacyAccepted = result.code == 0 && response?.optString("status") == "ok" &&
                    response.optJSONObject("data")?.has("requestId") != true
                if (accepted == null && result.code in setOf(124, 74, 75)) accepted = readReceipt()
                if (accepted?.optString("state") in setOf("queued", "dispatching", "accepted", "rebooted") || legacyAccepted) {
                    operationMessage = "已提交普通重启请求"
                    if (legacyAccepted) return@launch
                    accepted = withTimeoutOrNull(130_000L) {
                        var latest = accepted
                        var interval = 1_500L
                        while (latest?.optString("state") in setOf("queued", "dispatching")) {
                            delay(interval)
                            latest = readReceipt() ?: latest
                            interval = 5_000L
                        }
                        latest
                    }
                    if (accepted?.optString("state") in setOf("accepted", "rebooted")) return@launch
                }
                operationMessage = when {
                    accepted?.optString("state") == "failed" ->
                        "重启请求执行失败（返回码 ${accepted.optInt("exitCode", 1)}），请导出日志。"
                    result.code in setOf(124, 74, 75) || (result.code == 0 && response?.optString("status") != "error") -> {
                        rebootErrorTitle = "重启请求待确认"
                        "重启结果暂未确认，请等待手机响应后再操作。"
                    }
                    else -> response?.optString("message")?.takeIf { it.isNotBlank() }
                        ?: result.stderr.ifBlank { "重启请求失败" }
                }
                rebootError = operationMessage
                return@launch
            }
            if (result.code != 0 || response?.optString("status") == "error") {
                operationMessage = response?.optString("message")?.takeIf { it.isNotBlank() }
                    ?: result.stderr.ifBlank { "重启请求失败" }
                rebootError = operationMessage
            } else {
                operationMessage = response?.optJSONObject("data")?.optString("message")?.takeIf { it.isNotBlank() }
                    ?: "已请求软重启，完成后请检查字体。"
            }
        }
    }
    private var rebootRequestJob: Job? = null

    fun refreshLogs() {
        if (logsJob?.isActive == true) return
        logsJob = viewModelScope.launch {
            val result = RootShell.exec(
                "if [ -f ${RootShell.quote(bridge)} ]; then sh ${RootShell.quote(bridge)} logs 180; " +
                    "else tail -n 180 /data/adb/modules/ziyu/logs/fontswitch.log 2>/dev/null; fi",
                timeoutMs = 20_000L,
            )
            logs = when {
                result.code != 0 -> result.stderr.ifBlank { "日志读取失败" }
                result.stdout.isBlank() -> "当前还没有字体任务日志。"
                else -> result.stdout.trimEnd()
            }
            val reads = readAuxiliaryBatch("logs")
            val review = reads?.getValue("review")
                ?: RootShell.exec("sh ${RootShell.quote(bridge)} log_review status", timeoutMs = 8_000L)
            warningsIgnored = false
            runCatching {
                val root = firstJson(review.stdout)
                val data = root.optJSONObject("data") ?: root
                logsViewed = data.optBoolean("viewed")
                warningsIgnored = data.optBoolean("warningsIgnored")
            }
            if (reads != null) applyActionStatusResult(reads.getValue("action"))
            else refreshActionStatus()
        }
    }

    private fun resumePendingTask(state: ModuleSnapshot) {
        if (state.taskId.isBlank() || state.taskId == watchedTaskId) return
        when {
            state.taskType == "mix" && state.taskState in setOf("queued", "running") -> {
                updateFontTaskNotification("mix", state.taskState, state.taskMessage, state.taskProgress)
                mixState = mixState.copy(
                    busy = true,
                    taskId = state.taskId,
                    taskState = state.taskState,
                    message = state.taskMessage,
                    progress = state.taskProgress,
                    error = "",
                )
                viewModelScope.launch { watchMixTask(state.taskId) }
            }
            state.taskType == "switch" && state.taskState in setOf("queued", "running") -> {
                updateFontTaskNotification("switch", state.taskState, state.taskMessage, state.taskProgress)
                operationBusy = true
                operationMessage = state.taskMessage
                viewModelScope.launch { watchSwitchTask(state.taskId, state.activeFont) }
            }
            state.taskType == "mix" && state.taskState == "success" -> {
                mixState = mixState.copy(
                    busy = false,
                    enabled = state.activeFont == "mix",
                    taskId = state.taskId,
                    taskState = "success",
                    message = state.taskMessage,
                    progress = 100,
                    error = "",
                )
                if (restoredCombinationTask != state.taskId) {
                    restoredCombinationTask = state.taskId
                    viewModelScope.launch {
                        val result = RootShell.exec("sh ${RootShell.quote(bridge)} mix_status ${RootShell.quote(state.taskId)}", timeoutMs = 15_000L)
                        runCatching { firstJson(result.stdout).optJSONObject("data")?.let { acceptPreparedResult(state.taskId, it) } }
                        refreshFonts(force = true)
                    }
                }
            }
            state.taskState in setOf("failed", "cancelled") -> {
                if (state.taskType == "mix") {
                    mixState = mixState.copy(
                        busy = false,
                        taskId = state.taskId,
                        taskState = state.taskState,
                        message = state.taskMessage,
                        progress = 100,
                        error = if (state.taskState == "failed") state.taskMessage else "",
                    )
                } else {
                    operationMessage = state.taskMessage
                }
            }
        }
    }

    private suspend fun watchSwitchTask(taskId: String, fontId: String, restartAfter: Boolean = false) {
        if (watchedTaskId == taskId) return
        watchedTaskId = taskId
        operationBusy = true
        try {
            val result = waitForTask("switch_status", taskId, timeoutSeconds = 390) { data ->
                acceptFontCompatibilityNotice(taskId, data)
                operationMessage = data.optString("message", "正在处理字体…")
                updateFontTaskNotification("switch", data.optString("state", "running"), operationMessage,
                    data.optInt("percent", snapshot.taskProgress).coerceIn(0, 100))
                snapshot = snapshot.copy(
                    taskType = "switch",
                    taskId = taskId,
                    taskState = data.optString("state", "running"),
                    taskMessage = operationMessage,
                    taskProgress = data.optInt("percent", snapshot.taskProgress).coerceIn(0, 100),
                )
            }
            if (result.optString("state") == "cancelled") {
                operationMessage = result.optString("message", "字体应用已终止")
                snapshot = snapshot.copy(taskState = "cancelled", taskMessage = operationMessage)
                updateFontTaskNotification("switch", "cancelled", operationMessage)
                return
            }
            if (result.optString("state") != "success") error(result.optString("message", "字体应用失败"))
            val applied = result.optString("font", fontId).ifBlank { fontId }
            val reused = result.optBoolean("reused", false)
            val liveApplied = result.optBoolean("liveApplied", false)
            val nextRebootRequired = when {
                result.has("rebootRequired") && !result.isNull("rebootRequired") -> result.optBoolean("rebootRequired", true)
                liveApplied -> false
                reused -> rebootRequired
                else -> true
            }
            operationMessage = when {
                liveApplied -> result.optString("message").ifBlank { "字体已准备完成，请重启后查看结果" }
                reused -> "当前字体负载已校验，请重启后查看结果"
                !nextRebootRequired -> result.optString("message").ifBlank { "字体已应用" }
                applied == "default" -> "已准备恢复系统字体，重启后生效"
                else -> "字体已准备完成；请完整重启后查看挂载结果"
            }
            rebootRequired = nextRebootRequired
            // Invalidate pre-commit reads before publishing or suspending again.
            invalidateModuleStateRead()
            val unchanged = reused && snapshot.activeFont == applied
            snapshot = snapshot.copy(
                activeFont = applied,
                activeFontName = resolvedFontName(applied),
                loading = false,
                error = "",
                detailsPending = false,
                fontEffectState = if (unchanged) snapshot.fontEffectState else if (nextRebootRequired) "pending-reboot" else "pending",
                verificationState = if (unchanged) snapshot.verificationState else "pending",
                verificationReason = if (unchanged) snapshot.verificationReason else "",
                mountState = if (unchanged) snapshot.mountState else "pending",
                mountFailure = if (unchanged) snapshot.mountFailure else "",
                rollbackPending = if (unchanged) snapshot.rollbackPending else false,
                taskType = "switch",
                taskId = taskId,
                taskFont = applied,
                taskState = "success",
                taskMessage = operationMessage,
                taskProgress = 100,
                rebootRequired = nextRebootRequired,
            )
            updateFontTaskNotification("switch", "success", operationMessage, 100)
            failedFontApplications = failedFontApplications - applied - fontId
            persistFontIndex(currentFont = applied)
            refreshActionStatus()
            // The task receipt describes preparation. Read the current mount
            // state separately, including a reboot completed during polling.
            // Accept fresh verification and real rollback results unchanged.
            refreshFontRuntime()
            if (rebootRequired && !reused &&
                (snapshot.temporaryRootMode || CombinationCompletion.shouldRestart(result.optString("state"), restartAfter))) {
                scheduleConfirmedRestart()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            fontCompatibilityNotice = null
            restartAfterCompatibilityNotice = false
            operationMessage = error.message ?: "字体应用失败"
            snapshot = snapshot.copy(taskType = "switch", taskFont = fontId, taskState = "failed", taskMessage = operationMessage, taskProgress = 100)
            if (fontId.isNotBlank() && fontId != "default") {
                failedFontApplications = failedFontApplications + (fontId to operationMessage)
            }
            updateFontTaskNotification("switch", "failed", operationMessage)
        } finally {
            operationBusy = false
            watchedTaskId = ""
        }
    }

    private suspend fun watchMixTask(taskId: String) {
        if (watchedTaskId == taskId) return
        watchedTaskId = taskId
        mixState = mixState.copy(
            busy = true,
            taskId = taskId,
            taskState = "running",
            message = "复合字体正在后台生成",
            error = "",
        )
        updateFontTaskNotification("mix", "running", "组合字体正在后台生成", mixState.progress)
        try {
            val result = waitForTask("mix_status", taskId, timeoutSeconds = if (mixState.multiWeightEnabled) 1800 else 720) { data ->
                val state = data.optString("state", "running")
                val progress = data.optJSONObject("progress")
                    ?.optInt("percent", data.optInt("percent", 0))
                    ?: data.optInt("percent", 0)
                val message = data.optString("message", "复合字体正在后台生成")
                updateFontTaskNotification("mix", state, message, progress.coerceIn(0, 100))
                mixState = mixState.copy(
                    taskId = taskId,
                    taskState = state,
                    message = message,
                    progress = progress.coerceIn(0, 100),
                )
                snapshot = snapshot.copy(
                    taskType = "mix",
                    taskId = taskId,
                    taskState = state,
                    taskMessage = message,
                    taskProgress = progress.coerceIn(0, 100),
                )
            }
            if (result.optString("state") == "cancelled") {
                mixState = mixState.copy(busy = false, taskState = "cancelled", message = result.optString("message", "组合生成已终止"), error = "")
                updateFontTaskNotification("mix", "cancelled", mixState.message)
                return
            }
            if (result.optString("state") != "success") error(result.optString("message", "复合字体生成失败"))
            val message = result.optString("message", "组合已保存到字体库，请预览后选择是否应用")
            mixState = mixState.copy(
                busy = false,
                enabled = false,
                taskId = taskId,
                taskState = "success",
                message = message,
                progress = 100,
                error = "",
            )
            snapshot = snapshot.copy(
                taskType = "mix",
                taskId = taskId,
                taskState = "success",
                taskMessage = message,
                taskProgress = 100,
            )
            updateFontTaskNotification("mix", "success", message, 100)
            acceptPreparedResult(taskId, result)
            refreshFonts(force = true)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            finishMixFailure(error.message ?: "复合字体生成失败")
        } finally {
            watchedTaskId = ""
        }
    }

    private suspend fun waitForTask(
        command: String,
        taskId: String,
        timeoutSeconds: Int,
        onProgress: (JSONObject) -> Unit,
    ): JSONObject {
        var failures = 0
        var unchangedPolls = 0
        var lastSignature = ""
        val budget = TaskPollBudget(timeoutSeconds.toLong() * 1_000L)
        val foreground = getApplication<ZiyuApplication>().processForeground
        while (budget.remainingMs > 0L) {
            val visibleAtStart = foreground.value
            val intervalMs = if (visibleAtStart) {
                taskPollIntervalMs(budget.elapsedMs, unchangedPolls)
            } else if (FontTaskNotificationController.isServiceExpected()) {
                4_000L
            } else {
                BACKGROUND_TASK_POLL_INTERVAL_MS
            }
            val pollNow = waitForTaskPoll(foreground, minOf(intervalMs, budget.remainingMs))
            if (!pollNow) continue
            val remainingMs = budget.remainingMs
            if (remainingMs <= 0L) break
            val status = RootShell.exec(
                "sh ${RootShell.quote(bridge)} $command ${RootShell.quote(taskId)}",
                timeoutMs = minOf(15_000L, remainingMs),
            )
            if (status.code != 0) {
                failures += 1
                if (failures >= 8) error(status.stderr.ifBlank { "连续无法读取任务状态" })
                continue
            }
            val root = runCatching { firstJson(status.stdout) }.getOrNull()
            val data = root?.optJSONObject("data")
            if (root?.optString("status") != "ok" || data == null) {
                failures += 1
                if (failures >= 8) error(root?.optString("message", "任务状态读取失败") ?: "任务状态读取失败")
                continue
            }
            failures = 0
            val signature = taskPollSignature(data)
            unchangedPolls = if (signature == lastSignature) unchangedPolls + 1 else 0
            lastSignature = signature
            val advertisedTimeout = data.optInt("timeout", 0)
            if (advertisedTimeout > 0) budget.extendTo((advertisedTimeout.toLong() + 30L) * 1_000L)
            onProgress(data)
            when (data.optString("state")) {
                "success", "failed", "cancelled" -> return data
            }
        }
        error("字体任务超时，请查看日志")
    }

    private fun taskPollSignature(data: JSONObject): String =
        "${data.optString("state")}|${data.optInt("percent", -1)}|${data.optJSONObject("progress")?.optInt("percent", -1)}|${data.optString("message")}"

    private suspend fun waitForTaskPoll(foreground: StateFlow<Boolean>, intervalMs: Long): Boolean {
        val visibleAtStart = foreground.value
        val changedVisibility = withTimeoutOrNull(intervalMs) {
            foreground.first { it != visibleAtStart }
        }
        if (changedVisibility == null) return true
        // Poll immediately if the app returned to the foreground during the wait.
        return foreground.value
    }

    private fun finishMixFailure(message: String) {
        updateFontTaskNotification("mix", "failed", message)
        mixState = mixState.copy(
            busy = false,
            taskState = "failed",
            message = message,
            error = message,
            progress = 100,
        )
        snapshot = snapshot.copy(taskState = "failed", taskMessage = message, taskProgress = 100)
    }

    private fun normalizeMixSelections() {
        val available = fonts.filter { it.valid && !it.combination }
        if (available.isEmpty()) {
            mixState = mixState.copy(cjk = "", latin = "", digit = "")
            return
        }
        val ids = available.map { it.id }.toSet()
        val first = available.first().id
        mixState = mixState.copy(
            cjk = mixState.cjk.takeIf { it in ids } ?: first,
            latin = mixState.latin.takeIf { it in ids } ?: available.getOrNull(1)?.id ?: first,
            digit = mixState.digit.takeIf { it in ids } ?: available.getOrNull(2)?.id ?: available.getOrNull(1)?.id ?: first,
        )
    }

    private fun parseSnapshot(raw: String): ModuleSnapshot {
        return try {
            val root = firstJson(raw)
            if (root.optString("status") != "ok") {
                return snapshot.copy(
                    loading = false,
                    error = root.optString("message", "模块状态读取失败"),
                )
            }
            val data = root.getJSONObject("data")
            if (data.optBoolean("installed", false)) RootShell.rememberModule(data.optString("moduleDir"))
            ModuleSnapshot(
                loading = false,
                rootGranted = data.optBoolean("root", true),
                installed = data.optBoolean("installed", false),
                version = data.optString("version", "未知版本"),
                versionCode = data.optInt("versionCode", 0),
                activeFont = data.optString("active", "default"),
                activeFontName = resolvedFontName(data.optString("active", "default")),
                effectiveFont = data.optString("effectiveActive", "unknown"),
                fontEffectState = data.optString("fontEffectState", "unknown"),
                verificationState = data.optString("verificationState", "unknown"),
                verificationGrade = data.optString("verificationGrade", "PENDING"),
                verificationMode = data.optString("verificationMode", "unknown"),
                verificationReason = data.optString("verificationReason", ""),
                mountState = data.optString("mountState", "unknown"),
                mountFailure = data.optString("mountFailure", ""),
                cutoverState = data.optString("cutoverState", "idle"),
                cutoverDecision = data.optString("cutoverDecision", "none"),
                rollbackState = data.optString("rollbackState", "none"),
                rollbackPending = data.optBoolean("rollbackPending", false),
                rollbackTargetFont = data.optString("rollbackTargetFont", ""),
                rollbackTargetMode = data.optString("rollbackTargetMode", ""),
                taskType = data.optString("taskType", "none"),
                taskId = data.optString("taskId", ""),
                taskFont = data.optString("taskFont", ""),
                taskState = data.optString("taskState", "idle"),
                taskMessage = data.optString("taskMessage", "暂无后台任务"),
                taskProgress = data.optInt("taskProgress", 0).coerceIn(0, 100),
                rebootRequired = data.optBoolean("rebootRequired", false),
                rootManager = data.optString("rootManager", "Root"),
                mountEngine = data.optString("mountEngine", "原生模块挂载"),
                slotTotal = data.optInt("slotTotal", 0),
                slotCjk = data.optInt("slotCjk", 0),
                slotDigit = data.optInt("slotDigit", 0),
                slotRom = data.optString("slotRom", ""),
                softRebootState = data.optString("softRebootState", ""),
                temporaryRootMode = data.optBoolean("temporaryRootMode", false),
            )
        } catch (error: Exception) {
            snapshot.copy(
                loading = false,
                detailsPending = snapshot.installed,
                error = error.message ?: "模块状态解析失败",
            )
        }
    }

    private fun parseFonts(array: JSONArray): List<FontItem> = buildList {
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val id = item.optString("id")
            if (id.isBlank() || id == "default") continue
            val weightsArray = item.optJSONArray("weights")
            val weights = buildList {
                if (weightsArray != null) {
                    for (weightIndex in 0 until weightsArray.length()) {
                        weightsArray.optString(weightIndex).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }
            }
            add(
                FontItem(
                    id = id,
                    name = item.optString("name", id),
                    format = item.optString("format", "TTF"),
                    size = item.optString("size", ""),
                    date = item.optString("date", ""),
                    variable = item.optBoolean("variable", weights.contains("variable")),
                    valid = item.optBoolean("valid", true),
                    error = item.optString("error", ""),
                    weights = weights,
                    supportsCjk = item.optBoolean("supportsCjk", true),
                    combination = item.optBoolean("combination", false),
                    cjkSourceName = item.optString("cjkSourceName", ""),
                    latinSourceName = item.optString("latinSourceName", ""),
                    digitSourceName = item.optString("digitSourceName", ""),
                    color = item.optBoolean("color", false),
                ),
            )
        }
    }

    private fun resolvedFontName(id: String): String =
        fonts.firstOrNull { it.id == id }?.name
            ?.takeIf { name -> name.isNotBlank() && name != id }
            .orEmpty()

    private fun FontItem.sourceLabel(): String = name
        .replace('\n', ' ')
        .replace('\r', ' ')
        .replace('\t', ' ')
        .trim()
        .take(100)
        .ifBlank { id }

    private fun parseTargetWeights(raw: String): List<Int> = raw
        .split(',', ';', ' ')
        .mapNotNull { it.trim().toIntOrNull() }
        .filter { it in MIX_STANDARD_WEIGHTS }
        .distinct()
        .sorted()

    private fun parseAxes(raw: String, fallbackWeight: Int): Map<String, Float> {
        val axes = linkedMapOf<String, Float>()
        raw.split(',').forEach { item ->
            val parts = item.split('=', limit = 2)
            if (parts.size != 2) return@forEach
            val tag = parts[0].trim()
            val value = parts[1].trim().toFloatOrNull()
            if (tag.length == 4 && value != null && value.isFinite()) axes[tag] = value
        }
        if ("wght" !in axes) axes["wght"] = fallbackWeight.toFloat()
        return axes.toMap()
    }

    private fun serializeAxes(axes: Map<String, Float>, fallbackWeight: Int): String {
        val normalized = axes.filter { (tag, value) -> tag.length == 4 && value.isFinite() }.toMutableMap()
        if ("wght" !in normalized) normalized["wght"] = fallbackWeight.toFloat()
        return normalized.toSortedMap().entries.joinToString(",") { (tag, value) ->
            val number = if (value % 1f == 0f) value.roundToInt().toString() else value.toString().trimEnd('0').trimEnd('.')
            "$tag=$number"
        }
    }

    private fun firstJson(raw: String): JSONObject {
        return RootReplyJson.firstObject(raw)
    }
}
