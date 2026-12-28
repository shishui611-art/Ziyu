package io.github.xgl34222220.ziyu.ui.settings

import android.content.Context
import android.content.SharedPreferences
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
import io.github.xgl34222220.ziyu.ui.design.ZiyuButton
import io.github.xgl34222220.ziyu.ui.design.ZiyuOutlinedButton
import io.github.xgl34222220.ziyu.ui.design.ZiyuOutlinedTextField
import io.github.xgl34222220.ziyu.ui.design.ZiyuSwitch
import io.github.xgl34222220.ziyu.ui.design.ZiyuText
import io.github.xgl34222220.ziyu.ui.design.ZiyuTextButton
import io.github.xgl34222220.ziyu.ui.theme.LocalZiyuPaletteTokens
import io.github.xgl34222220.ziyu.ui.theme.ZiyuSegmentedTabs
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private const val APP_RULE_PREFS = "ziyu_app_font_rules"
private const val APP_RULE_BRIDGE = "/data/adb/modules/ziyu/common/app_bridge.sh"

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

    LaunchedEffect(packageName) {
        val loaded = store.load(packageName)
        rule = loaded
        keywordText = loaded.keywords.joinToString("\n")
    }

    val modeOrder = listOf("off", "all", "keywords")
    val modeLabels = listOf("关闭", "全部接管", "按关键词")

    fun persist(next: AppFontRule, tip: String = "已保存，强行停止并重开目标应用后生效。") {
        rule = next
        store.save(packageName, next)
        message = tip
    }

    CoverageCard("应用内接管规则（LSPosed）") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ZiyuText(
                "需在 LSPosed 中启用字域并勾选该应用；修改后强行停止目标应用再打开。",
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
}
