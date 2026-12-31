package io.github.xgl34222220.ziyu.ui.settings

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xgl34222220.ziyu.RootReplyJson
import io.github.xgl34222220.ziyu.RootShell
import io.github.xgl34222220.ziyu.ui.design.ZiyuAlertDialog
import io.github.xgl34222220.ziyu.ui.design.ZiyuButton
import io.github.xgl34222220.ziyu.ui.design.ZiyuOutlinedButton
import io.github.xgl34222220.ziyu.ui.design.ZiyuOutlinedTextField
import io.github.xgl34222220.ziyu.ui.design.ZiyuSwitch
import io.github.xgl34222220.ziyu.ui.design.ZiyuText
import io.github.xgl34222220.ziyu.ui.design.ZiyuTextButton
import io.github.xgl34222220.ziyu.ui.theme.LocalZiyuPaletteTokens
import io.github.xgl34222220.ziyu.ui.theme.ZiyuSegmentedTabs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private const val APP_RULE_PREFS = "ziyu_app_font_rules"
private const val PREF_LOCKSCREEN_CLOCK_ENABLED = "lockscreen_clock_hook_enabled"
private const val APP_RULE_BRIDGE = "/data/adb/modules/ziyu/common/app_bridge.sh"
internal const val SYSTEMUI_PACKAGE = "com.android.systemui"

internal data class SystemLspAppPreset(
    val packageName: String,
    val label: String,
    val summary: String,
    val isPersistentSystemUi: Boolean = false,
    val relaunchAfterRestart: Boolean = true,
)

internal val SYSTEM_LSP_APP_PRESETS: List<SystemLspAppPreset> = listOf(
    // Common / AOSP
    SystemLspAppPreset(SYSTEMUI_PACKAGE, "系统界面", "锁屏时钟、状态栏、灵动岛与通知中心", isPersistentSystemUi = true, relaunchAfterRestart = false),
    SystemLspAppPreset("com.android.incallui", "来电与通话界面", "来电号码与通话计时数字", relaunchAfterRestart = false),
    SystemLspAppPreset("com.android.settings", "系统设置", "系统设置与个性化菜单", relaunchAfterRestart = true),
    SystemLspAppPreset("com.android.deskclock", "时钟（AOSP）", "系统时钟界面", relaunchAfterRestart = true),
    SystemLspAppPreset("com.android.wallpaper.livepicker", "动态壁纸", "壁纸预览时钟数字", relaunchAfterRestart = false),
    // ColorOS / Realme UI / OxygenOS
    SystemLspAppPreset("com.android.launcher", "系统桌面", "锁屏到桌面过渡时钟与桌面文字", relaunchAfterRestart = false),
    SystemLspAppPreset("com.oplus.wallpapers", "壁纸与个性化", "灵感主题与锁屏时钟编辑预览", relaunchAfterRestart = false),
    SystemLspAppPreset("com.oplus.aod", "息屏显示", "息屏时钟数字字体", relaunchAfterRestart = false),
    SystemLspAppPreset("com.coloros.alarmclock", "时钟", "闹钟与世界时钟界面", relaunchAfterRestart = true),
    SystemLspAppPreset("com.oplus.pantanal.ums", "流体云 / 泛在服务", "流体云卡片与实况组件", relaunchAfterRestart = false),
    SystemLspAppPreset("com.coloros.weather2", "天气", "温度与整点天气数字", relaunchAfterRestart = true),
    SystemLspAppPreset("com.oplus.battery", "电池", "电量百分比与耗电统计数字", relaunchAfterRestart = true),
    SystemLspAppPreset("com.coloros.assistantscreen", "负一屏 / 速览", "速览卡片数字与标题", relaunchAfterRestart = true),
    SystemLspAppPreset("com.coloros.calendar", "日历", "日期与日程数字", relaunchAfterRestart = true),
    SystemLspAppPreset("com.coloros.phonemanager", "手机管家", "体检评分与清理数字", relaunchAfterRestart = true),
    SystemLspAppPreset("com.coloros.compass2", "指南针", "方位角度数字", relaunchAfterRestart = true),
    SystemLspAppPreset("com.oplus.games", "游戏助手", "帧率与性能浮窗数字", relaunchAfterRestart = true),
    SystemLspAppPreset("com.heytap.themestore", "主题商店", "主题与字体预览界面", relaunchAfterRestart = true),
    SystemLspAppPreset("com.oplus.themestore", "主题商店（系统）", "系统内置主题预览", relaunchAfterRestart = true),
    // HyperOS / MIUI
    SystemLspAppPreset("com.miui.home", "系统桌面（HyperOS）", "桌面与锁屏过渡文字", relaunchAfterRestart = false),
    SystemLspAppPreset("com.miui.aod", "息屏显示（HyperOS）", "息屏时钟字体", relaunchAfterRestart = false),
    SystemLspAppPreset("com.android.thememanager", "主题壁纸（HyperOS）", "主题与锁屏预览", relaunchAfterRestart = true),
    SystemLspAppPreset("com.miui.weather2", "天气（HyperOS）", "温度与天气数字", relaunchAfterRestart = true),
    SystemLspAppPreset("com.miui.securitycenter", "手机管家（HyperOS）", "系统评分与统计数字", relaunchAfterRestart = true),
    // OriginOS / vivo / iQOO
    SystemLspAppPreset("com.bbk.launcher2", "系统桌面（OriginOS）", "桌面与原子组件文字", relaunchAfterRestart = false),
    SystemLspAppPreset("com.vivo.aod", "息屏显示（OriginOS）", "息屏时钟字体", relaunchAfterRestart = false),
    SystemLspAppPreset("com.android.BBKClock", "闹钟时钟（OriginOS）", "闹钟与计时器数字", relaunchAfterRestart = true),
    SystemLspAppPreset("com.bbk.theme", "i 主题（OriginOS）", "主题与锁屏预览", relaunchAfterRestart = true),
    SystemLspAppPreset("com.vivo.weather", "天气（OriginOS）", "温度与天气数字", relaunchAfterRestart = true),
    // One UI
    SystemLspAppPreset("com.sec.android.app.launcher", "One UI 主屏幕", "桌面与锁屏过渡文字", relaunchAfterRestart = false),
    SystemLspAppPreset("com.samsung.android.app.aodservice", "息屏提醒（One UI）", "息屏时钟字体", relaunchAfterRestart = false),
    SystemLspAppPreset("com.sec.android.app.clockpackage", "时钟（One UI）", "闹钟与计时数字", relaunchAfterRestart = true),
    SystemLspAppPreset("com.samsung.android.incallui", "通话界面（One UI）", "来电与通话数字", relaunchAfterRestart = false),
    // Flyme / MagicOS / Pixel
    SystemLspAppPreset("com.meizu.flyme.launcher", "系统桌面（Flyme）", "桌面与锁屏文字", relaunchAfterRestart = false),
    SystemLspAppPreset("com.meizu.flyme.aod", "息屏显示（Flyme）", "息屏时钟字体", relaunchAfterRestart = false),
    SystemLspAppPreset("com.android.alarmclock", "时钟（Flyme）", "闹钟与计时数字", relaunchAfterRestart = true),
    SystemLspAppPreset("com.hihonor.android.launcher", "系统桌面（MagicOS）", "桌面与锁屏文字", relaunchAfterRestart = false),
    SystemLspAppPreset("com.hihonor.aod", "息屏显示（MagicOS）", "息屏时钟字体", relaunchAfterRestart = false),
    SystemLspAppPreset("com.hihonor.deskclock", "时钟（MagicOS）", "闹钟与计时数字", relaunchAfterRestart = true),
    SystemLspAppPreset("com.google.android.apps.nexuslauncher", "Pixel 启动器", "桌面与锁屏文字", relaunchAfterRestart = false),
    SystemLspAppPreset("com.google.android.deskclock", "Google 时钟", "闹钟与计时数字", relaunchAfterRestart = true),
    SystemLspAppPreset("com.google.android.dialer", "Google 电话", "来电与通话数字", relaunchAfterRestart = false),
)

internal suspend fun loadInstalledSystemLspApps(manager: PackageManager): List<SystemLspAppPreset> = withContext(Dispatchers.IO) {
    SYSTEM_LSP_APP_PRESETS.filter { preset ->
        runCatching { manager.getApplicationInfo(preset.packageName, 0) }.isSuccess
    }
}

internal suspend fun loadAllSystemPackagesViaRoot(manager: PackageManager): Result<List<AppChoice>> = withContext(Dispatchers.IO) {
    try {
        val reply = RootShell.exec("sh ${RootShell.quote(APP_RULE_BRIDGE)} list_system_apps", timeoutMs = 15_000L)
        val root = runCatching { RootReplyJson.firstObject(reply.stdout) }.getOrNull()
        if (reply.code != 0 || root?.optString("status") != "ok") {
            val msg = root?.optString("message").orEmpty().ifBlank {
                reply.stderr.trim().ifBlank { "读取系统应用列表失败（退出码 ${reply.code}）" }
            }
            return@withContext Result.failure(IllegalStateException(msg))
        }
        val arr = root.optJSONObject("data")?.optJSONArray("packages") ?: JSONArray()
        val presetLabels = SYSTEM_LSP_APP_PRESETS.associate { it.packageName to it.label }
        val result = buildList {
            for (i in 0 until arr.length()) {
                val pkg = arr.optString(i).trim()
                if (pkg.isBlank()) continue
                val label = presetLabels[pkg] ?: runCatching {
                    val info = manager.getApplicationInfo(pkg, 0)
                    manager.getApplicationLabel(info).toString().trim()
                }.getOrDefault(pkg).ifBlank { pkg }.take(120)
                add(AppChoice(pkg, label))
            }
        }.distinctBy { it.packageName }.sortedWith(compareBy({ it.label.lowercase() }, { it.packageName }))
        Result.success(result)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }
}

internal fun shouldRelaunchAfterRestart(packageName: String): Boolean {
    SYSTEM_LSP_APP_PRESETS.firstOrNull { it.packageName == packageName }?.let { return it.relaunchAfterRestart }
    return true
}

internal suspend fun restartAppPackage(packageName: String, relaunch: Boolean = shouldRelaunchAfterRestart(packageName)): Result<String> {
    val flag = if (relaunch) "1" else "0"
    return try {
        val reply = RootShell.exec(
            "sh ${RootShell.quote(APP_RULE_BRIDGE)} restart_app ${RootShell.quote(packageName)} $flag",
            timeoutMs = 15_000L,
        )
        val root = runCatching { RootReplyJson.firstObject(reply.stdout) }.getOrNull()
        if (reply.code != 0 || root?.optString("status") != "ok") {
            val msg = root?.optString("message").orEmpty().ifBlank {
                reply.stderr.trim().ifBlank { "重启未完成（退出码 ${reply.code}）" }
            }
            Result.failure(IllegalStateException(msg))
        } else {
            val msg = root.optJSONObject("data")?.optString("message").orEmpty()
                .ifBlank { if (packageName == SYSTEMUI_PACKAGE) "系统界面已重启。" else "已重启应用。" }
            Result.success(msg)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }
}

@Composable
internal fun SystemUiRestartConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ZiyuAlertDialog(
        onDismissRequest = onDismiss,
        title = { ZiyuText("重启系统界面？") },
        text = { ZiyuText("重启系统界面会短暂黑屏并回到锁屏，约 2 秒后自动恢复。") },
        dismissButton = { ZiyuTextButton(onClick = onDismiss) { ZiyuText("取消") } },
        confirmButton = { ZiyuButton(onClick = onConfirm) { ZiyuText("立即重启") } },
    )
}

internal data class AppFontRule(
    val mode: String = "off",
    val keywords: List<String> = emptyList(),
    val scan: Boolean = false,
)

internal class AppFontRulesStore(context: Context) {
    val worldReadableAvailable: Boolean
    private val prefs: SharedPreferences

    init {
        val opened = try {
            @Suppress("DEPRECATION")
            context.getSharedPreferences(APP_RULE_PREFS, Context.MODE_WORLD_READABLE) to true
        } catch (_: SecurityException) {
            context.getSharedPreferences(APP_RULE_PREFS, Context.MODE_PRIVATE) to false
        }
        prefs = opened.first
        worldReadableAvailable = opened.second
    }

    fun load(packageName: String): AppFontRule {
        val raw = prefs.getString("rule_$packageName", "").orEmpty()
        if (raw.isBlank()) return AppFontRule()
        return runCatching {
            val obj = JSONObject(raw)
            val mode = obj.optString("mode", "off").takeIf { it in setOf("off", "all", "keywords") } ?: "off"
            val arr = obj.optJSONArray("keywords")
            val keys = buildList {
                if (arr != null) for (i in 0 until arr.length()) arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let(::add)
            }
            AppFontRule(mode = mode, keywords = keys, scan = obj.optBoolean("scan", false))
        }.getOrDefault(AppFontRule())
    }

    fun save(packageName: String, rule: AppFontRule) {
        val obj = JSONObject().apply {
            put("mode", rule.mode)
            put("scan", rule.scan)
            put("keywords", JSONArray(rule.keywords))
        }
        prefs.edit().putString("rule_$packageName", obj.toString()).apply()
    }

    fun isLockscreenClockHookEnabled(): Boolean = prefs.getBoolean(PREF_LOCKSCREEN_CLOCK_ENABLED, true)

    fun setLockscreenClockHookEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(PREF_LOCKSCREEN_CLOCK_ENABLED, enabled).apply()
    }

    fun exportAllJson(): String {
        val root = JSONObject()
        prefs.all.forEach { (key, value) ->
            if (key.startsWith("rule_") && value is String) {
                runCatching { root.put(key.removePrefix("rule_"), JSONObject(value)) }
            }
        }
        return root.toString(2)
    }

    fun importAllJson(raw: String): Int {
        val root = JSONObject(raw)
        val editor = prefs.edit()
        var count = 0
        val keys = root.keys()
        while (keys.hasNext()) {
            val pkg = keys.next()
            if (!Regex("^[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+$").matches(pkg)) continue
            val obj = root.optJSONObject(pkg) ?: continue
            editor.putString("rule_$pkg", obj.toString())
            count++
        }
        editor.apply()
        return count
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SystemLspAdaptCard(
    installedSystemApps: List<SystemLspAppPreset>,
    selectedPackage: String,
    onSelectPackage: (String) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val tokens = LocalZiyuPaletteTokens.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { AppFontRulesStore(context) }
    var clockEnabled by remember { mutableStateOf(store.isLockscreenClockHookEnabled()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var confirmSystemUi by remember { mutableStateOf(false) }
    val hasSystemUi = remember(installedSystemApps) {
        installedSystemApps.any { it.packageName == SYSTEMUI_PACKAGE }
    }

    LaunchedEffect(Unit) {
        val result = RootShell.exec(
            "sh ${RootShell.quote(APP_RULE_BRIDGE)} keep_lockscreen get",
            timeoutMs = 8_000L,
        )
        val actual = result.stdout.lineSequence().map(String::trim).firstOrNull {
            it == "enabled=1" || it == "enabled=0"
        }
        if (actual != null) {
            val hookEnabled = actual == "enabled=0"
            clockEnabled = hookEnabled
            store.setLockscreenClockHookEnabled(hookEnabled)
        }
    }

    fun toggleClockHook(enabled: Boolean) {
        if (busy) return
        busy = true
        store.setLockscreenClockHookEnabled(enabled)
        clockEnabled = enabled
        val keepValue = if (enabled) "off" else "on"
        scope.launch {
            val result = RootShell.exec(
                "sh ${RootShell.quote(APP_RULE_BRIDGE)} keep_lockscreen set $keepValue",
                timeoutMs = 8_000L,
            )
            busy = false
            message = if (result.code == 0) {
                if (enabled) "已开启接管，重启系统界面或对应应用后生效。"
                else "已关闭接管，重启系统界面后恢复原时钟字体。"
            } else {
                "开关已写入 LSPosed 配置；模块状态同步失败，请稍后重试。"
            }
        }
    }

    fun runRestartSystemUi() {
        if (busy) return
        busy = true
        scope.launch {
            val res = restartAppPackage(SYSTEMUI_PACKAGE, relaunch = false)
            busy = false
            message = res.getOrElse { it.message.orEmpty().ifBlank { "重启系统界面失败。" } }
        }
    }

    CoverageCard("锁屏与系统应用适配（LSPosed）") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ZiyuText(
                "在 LSPosed 勾选对应系统应用后，可接管锁屏、息屏与系统界面内嵌字体。",
                color = tokens.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
            if (!store.worldReadableAvailable) {
                ZiyuText(
                    "请先在 LSPosed 中启用字域模块。",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    ZiyuText("接管锁屏与息屏时钟", style = MaterialTheme.typography.bodyMedium)
                    ZiyuText(
                        if (clockEnabled) "开启后将自动替换内置时钟字体，保留字重变化。"
                        else "保持锁屏与息屏时钟原字体。",
                        color = tokens.textSecondary,
                        fontSize = 12.sp,
                    )
                }
                ZiyuSwitch(
                    checked = clockEnabled,
                    onCheckedChange = ::toggleClockHook,
                    enabled = !busy,
                )
            }
            if (installedSystemApps.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    installedSystemApps.forEach { preset ->
                        if (preset.packageName == selectedPackage) {
                            ZiyuButton(onClick = { onSelectPackage(preset.packageName) }) {
                                ZiyuText(preset.label, fontSize = 12.sp)
                            }
                        } else {
                            ZiyuOutlinedButton(onClick = { onSelectPackage(preset.packageName) }) {
                                ZiyuText(preset.label, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
            if (hasSystemUi) {
                ZiyuOutlinedButton(
                    onClick = { confirmSystemUi = true },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ZiyuText(if (busy) "处理中…" else "重启系统界面")
                }
            }
            if (message.isNotBlank()) {
                ZiyuText(message, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    if (confirmSystemUi) {
        SystemUiRestartConfirmDialog(
            onDismiss = { confirmSystemUi = false },
            onConfirm = {
                confirmSystemUi = false
                runRestartSystemUi()
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppFontRuleEditorCard(packageName: String) {
    val context = LocalContext.current.applicationContext
    val clipboard = LocalClipboardManager.current
    val tokens = LocalZiyuPaletteTokens.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { AppFontRulesStore(context) }
    var rule by remember(packageName) { mutableStateOf(store.load(packageName)) }
    var keywordText by remember(packageName) { mutableStateOf(rule.keywords.joinToString("\n")) }
    var scannedItems by remember(packageName) { mutableStateOf<List<String>>(emptyList()) }
    var message by remember(packageName) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var confirmSystemUi by remember { mutableStateOf(false) }

    LaunchedEffect(packageName) {
        val loaded = store.load(packageName)
        rule = loaded
        keywordText = loaded.keywords.joinToString("\n")
    }

    val modeOrder = listOf("off", "all", "keywords")
    val modeLabels = listOf("关闭", "全部接管", "按关键词")

    fun persist(next: AppFontRule, tip: String = "已保存，点下方重启即可生效。") {
        rule = next
        store.save(packageName, next)
        message = tip
    }

    fun executeRestart() {
        if (busy) return
        busy = true
        scope.launch {
            val res = restartAppPackage(packageName)
            busy = false
            message = res.getOrElse { it.message.orEmpty().ifBlank { "重启应用失败。" } }
        }
    }

    CoverageCard("应用内接管规则（LSPosed）") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ZiyuText(
                "在 LSPosed 勾选该应用，修改后点下方重启即可生效。",
                color = tokens.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
            if (!store.worldReadableAvailable) {
                ZiyuText(
                    "未检测到 LSPosed 共享配置权限，请先在 LSPosed 启用字域模块。",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            ZiyuSegmentedTabs(
                labels = modeLabels,
                selectedIndex = modeOrder.indexOf(rule.mode).coerceAtLeast(0),
                onSelected = { idx ->
                    val nextMode = modeOrder.getOrElse(idx) { "off" }
                    persist(rule.copy(mode = nextMode))
                },
            )
            if (rule.mode == "keywords") {
                ZiyuOutlinedTextField(
                    value = keywordText,
                    onValueChange = { keywordText = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { ZiyuText("拦截关键词（每行或逗号分隔）") },
                    singleLine = false,
                    maxLines = 4,
                )
                ZiyuButton(
                    onClick = {
                        val list = keywordText.split('\n', ',', '，').map(String::trim).filter(String::isNotEmpty).distinct().take(40)
                        persist(rule.copy(keywords = list))
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { ZiyuText("保存关键词规则") }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    ZiyuText("扫描字体调用", style = MaterialTheme.typography.bodyMedium)
                    ZiyuText("开启后打开目标应用操作几秒，再回来读取。", color = tokens.textSecondary, fontSize = 12.sp)
                }
                ZiyuSwitch(
                    checked = rule.scan,
                    onCheckedChange = { checked -> persist(rule.copy(scan = checked), if (checked) "已开启扫描，请打开目标应用操作几秒。" else "已关闭扫描。") },
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ZiyuButton(
                    onClick = {
                        if (packageName == SYSTEMUI_PACKAGE) confirmSystemUi = true else executeRestart()
                    },
                    enabled = !busy,
                ) { ZiyuText(if (packageName == SYSTEMUI_PACKAGE) "重启系统界面" else "重启此应用") }
                ZiyuOutlinedButton(
                    onClick = {
                        if (busy) return@ZiyuOutlinedButton
                        busy = true
                        scope.launch {
                            val reply = RootShell.exec("sh ${RootShell.quote(APP_RULE_BRIDGE)} app_font_scan read ${RootShell.quote(packageName)}", 10_000L)
                            val root = runCatching { RootReplyJson.firstObject(reply.stdout) }.getOrNull()
                            val arr = root?.optJSONObject("data")?.optJSONArray("items")
                            val items = buildList {
                                if (arr != null) for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                            }
                            scannedItems = items
                            busy = false
                            message = if (items.isEmpty()) "暂未扫到自定义字体调用。" else "共读到 ${items.size} 条记录，点击即可加入关键词。"
                        }
                    },
                    enabled = !busy,
                ) { ZiyuText("读取扫描结果") }
                ZiyuTextButton(
                    onClick = {
                        if (busy) return@ZiyuTextButton
                        busy = true
                        scope.launch {
                            RootShell.exec("sh ${RootShell.quote(APP_RULE_BRIDGE)} app_font_scan clear ${RootShell.quote(packageName)}", 10_000L)
                            scannedItems = emptyList()
                            busy = false
                            message = "已清空扫描记录。"
                        }
                    },
                    enabled = !busy,
                ) { ZiyuText("清空记录") }
            }
            if (scannedItems.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    scannedItems.take(24).forEach { item ->
                        ZiyuOutlinedButton(onClick = {
                            val token = item.substringAfter(':')
                            val merged = (keywordText.split('\n', ',', '，').map(String::trim).filter(String::isNotEmpty) + token).distinct().take(40)
                            keywordText = merged.joinToString("\n")
                            persist(rule.copy(mode = "keywords", keywords = merged), "已加入「$token」并保存。")
                        }) { ZiyuText(item, fontSize = 11.sp) }
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ZiyuTextButton(onClick = {
                    clipboard.setText(AnnotatedString(store.exportAllJson()))
                    message = "已复制全部规则 JSON 到剪贴板。"
                }) { ZiyuText("导出规则 JSON") }
                ZiyuTextButton(onClick = {
                    val text = clipboard.getText()?.text.orEmpty()
                    if (text.isBlank()) {
                        message = "剪贴板为空。"
                    } else {
                        val n = runCatching { store.importAllJson(text) }.getOrElse { -1 }
                        if (n >= 0) {
                            val reloaded = store.load(packageName)
                            rule = reloaded
                            keywordText = reloaded.keywords.joinToString("\n")
                            message = "已导入 $n 个应用规则。"
                        } else {
                            message = "剪贴板内容不是有效的规则 JSON。"
                        }
                    }
                }) { ZiyuText("导入规则 JSON") }
            }
            if (message.isNotBlank()) ZiyuText(message, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
        }
    }

    if (confirmSystemUi) {
        SystemUiRestartConfirmDialog(
            onDismiss = { confirmSystemUi = false },
            onConfirm = {
                confirmSystemUi = false
                executeRestart()
            },
        )
    }
}
