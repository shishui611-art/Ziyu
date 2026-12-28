package io.github.xgl34222220.ziyu.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xgl34222220.ziyu.FontItem
import io.github.xgl34222220.ziyu.RootReplyJson
import io.github.xgl34222220.ziyu.RootShell
import io.github.xgl34222220.ziyu.ui.design.ZiyuButton
import io.github.xgl34222220.ziyu.ui.design.ZiyuModalBottomSheet
import io.github.xgl34222220.ziyu.ui.design.ZiyuOutlinedButton
import io.github.xgl34222220.ziyu.ui.design.ZiyuOutlinedTextField
import io.github.xgl34222220.ziyu.ui.design.ZiyuSlider
import io.github.xgl34222220.ziyu.ui.design.ZiyuSwitch
import io.github.xgl34222220.ziyu.ui.design.ZiyuText
import io.github.xgl34222220.ziyu.ui.design.ZiyuTextButton
import io.github.xgl34222220.ziyu.ui.design.rememberZiyuModalBottomSheetState
import io.github.xgl34222220.ziyu.ui.theme.LocalZiyuPaletteTokens
import io.github.xgl34222220.ziyu.ui.theme.ZiyuSegmentedTabs
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.roundToInt

private const val TOOLBOX_BRIDGE = "/data/adb/modules/ziyu/common/app_bridge.sh"

private enum class ToolboxKind(val title: String, val summary: String) {
    INSPECT("体检与对比", "查看行高比、表体积占比与缺字，支持两款对比"),
    COLON("冒号垂直居中", "对齐数字上下边界，改善时钟 12:34 冒号偏低"),
    VISUAL("视觉微调", "直接调整单款字体的行距、字号比例与默认字重"),
    SLIM("字体瘦身", "裁掉不需要的语种与冗余旧表，减小体积"),
    SPLIT("拆分合集 / 可变", "拆解 TTC 字面，或将可变字体导出为静态字重"),
    PUNCT_COLOR("标点与字符上色", "居中/收紧中文标点，或给指定字符叠加单色"),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun FontToolboxCard(
    fonts: List<FontItem>,
    onFontsChanged: () -> Unit,
) {
    val tokens = LocalZiyuPaletteTokens.current
    val scope = rememberCoroutineScope()
    var activeTool by remember { mutableStateOf<ToolboxKind?>(null) }
    var selectedId by remember(fonts) { mutableStateOf(fonts.firstOrNull { it.valid }?.id.orEmpty()) }
    var secondId by remember(fonts) { mutableStateOf(fonts.filter { it.valid }.getOrNull(1)?.id.orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var detailText by remember { mutableStateOf("") }

    var colonOffset by remember { mutableFloatStateOf(0f) }
    var lineScale by remember { mutableFloatStateOf(100f) }
    var sizePercent by remember { mutableFloatStateOf(100f) }
    var defaultWeightText by remember { mutableStateOf("") }
    var slimScripts by remember { mutableStateOf(0) }
    var slimDropLegacy by remember { mutableStateOf(true) }
    var splitWeights by remember { mutableStateOf("300,400,500,700") }
    var punctMode by remember { mutableStateOf(0) }
    var colorChars by remember { mutableStateOf(":：") }
    var colorHex by remember { mutableStateOf("#FF5722") }

    val validFonts = remember(fonts) { fonts.filter { it.valid } }
    val selectedFont = validFonts.firstOrNull { it.id == selectedId }

    fun runTool(args: List<String>, mutatesLibrary: Boolean) {
        if (busy) return
        busy = true
        message = "正在处理…"
        detailText = ""
        scope.launch {
            val command = buildString {
                append("sh ").append(RootShell.quote(TOOLBOX_BRIDGE)).append(" toolbox")
                args.forEach { append(' ').append(RootShell.quote(it)) }
            }
            val reply = RootShell.exec(command, timeoutMs = 180_000L)
            val root = runCatching { RootReplyJson.firstObject(reply.stdout) }.getOrNull()
            busy = false
            if (reply.code == 0 && root?.optString("status") == "ok") {
                message = root.optString("message", "处理完成")
                root.optJSONObject("data")?.let { data ->
                    detailText = formatToolboxResult(activeTool, data)
                }
                if (mutatesLibrary) onFontsChanged()
            } else {
                message = root?.optString("message").orEmpty().ifBlank {
                    reply.stderr.ifBlank { "处理失败，请检查所选字体是否受支持。" }
                }
            }
        }
    }

    SettingCard("字体加工工具箱") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ZiyuText(
                "所有加工均另存为新字体，不改动原始文件。",
                color = tokens.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
            ToolboxKind.entries.forEach { tool ->
                ZiyuOutlinedButton(
                    onClick = {
                        activeTool = tool
                        message = ""
                        detailText = ""
                        if (selectedId.isBlank()) selectedId = validFonts.firstOrNull()?.id.orEmpty()
                    },
                    enabled = validFonts.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        ZiyuText(tool.title, fontWeight = FontWeight.Medium)
                        ZiyuText(tool.summary, color = tokens.textSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (validFonts.isEmpty()) {
                ZiyuText("字体库暂无可用字体，请先导入。", color = tokens.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    activeTool?.let { tool ->
        val sheetState = rememberZiyuModalBottomSheetState(skipPartiallyExpanded = true)
        ZiyuModalBottomSheet(
            onDismissRequest = { if (!busy) activeTool = null },
            sheetState = sheetState,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ZiyuText(tool.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                ZiyuText("选择字体", style = MaterialTheme.typography.labelLarge, color = tokens.textSecondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    validFonts.take(20).forEach { item ->
                        if (item.id == selectedId) {
                            ZiyuButton(onClick = { selectedId = item.id }) { ZiyuText(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp) }
                        } else {
                            ZiyuOutlinedButton(onClick = { selectedId = item.id }) { ZiyuText(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 12.sp) }
                        }
                    }
                }

                when (tool) {
                    ToolboxKind.INSPECT -> {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ZiyuButton(onClick = { runTool(listOf("inspect", selectedId), false) }, enabled = !busy && selectedId.isNotBlank()) {
                                ZiyuText("一键体检")
                            }
                            if (validFonts.size >= 2) {
                                ZiyuOutlinedButton(
                                    onClick = {
                                        val other = secondId.takeIf { it.isNotBlank() && it != selectedId }
                                            ?: validFonts.firstOrNull { it.id != selectedId }?.id.orEmpty()
                                        if (other.isNotBlank()) runTool(listOf("diff", selectedId, other), false)
                                    },
                                    enabled = !busy && selectedId.isNotBlank(),
                                ) { ZiyuText("与第二款对比") }
                            }
                        }
                        if (validFonts.size >= 2) {
                            ZiyuText("对比目标", style = MaterialTheme.typography.labelMedium, color = tokens.textSecondary)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                validFonts.filter { it.id != selectedId }.take(12).forEach { item ->
                                    if (item.id == secondId) {
                                        ZiyuButton(onClick = { secondId = item.id }) { ZiyuText(item.name, maxLines = 1, fontSize = 11.sp) }
                                    } else {
                                        ZiyuOutlinedButton(onClick = { secondId = item.id }) { ZiyuText(item.name, maxLines = 1, fontSize = 11.sp) }
                                    }
                                }
                            }
                        }
                    }
                    ToolboxKind.COLON -> {
                        ZiyuText("垂直偏移：${colonOffset.roundToInt()}%", style = MaterialTheme.typography.bodyMedium)
                        ZiyuSlider(value = colonOffset, onValueChange = { colonOffset = it }, valueRange = -25f..25f)
                        ZiyuButton(
                            onClick = { runTool(listOf("colon_align", selectedId, colonOffset.roundToInt().toString()), true) },
                            enabled = !busy && selectedId.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        ) { ZiyuText(if (busy) "处理中…" else "生成冒号居中版本") }
                    }
                    ToolboxKind.VISUAL -> {
                        ZiyuText("行高倍率：${lineScale.roundToInt()}%", style = MaterialTheme.typography.bodyMedium)
                        ZiyuSlider(value = lineScale, onValueChange = { lineScale = it }, valueRange = 80f..150f)
                        ZiyuText("视觉字号：${sizePercent.roundToInt()}%", style = MaterialTheme.typography.bodyMedium)
                        ZiyuSlider(value = sizePercent, onValueChange = { sizePercent = it }, valueRange = 85f..115f)
                        if (selectedFont?.variable == true) {
                            ZiyuOutlinedTextField(
                                value = defaultWeightText,
                                onValueChange = { defaultWeightText = it.filter(Char::isDigit).take(3) },
                                label = { ZiyuText("默认字重（可选，100–900）") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        ZiyuButton(
                            onClick = {
                                val lineArg = String.format("%.2f", lineScale / 100f)
                                val sizeArg = sizePercent.roundToInt().toString()
                                val args = mutableListOf("visual_tune", selectedId, lineArg, sizeArg)
                                if (selectedFont?.variable == true && defaultWeightText.isNotBlank()) {
                                    args.add(defaultWeightText)
                                }
                                runTool(args, true)
                            },
                            enabled = !busy && selectedId.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        ) { ZiyuText(if (busy) "处理中…" else "生成微调版本") }
                    }
                    ToolboxKind.SLIM -> {
                        ZiyuSegmentedTabs(
                            labels = listOf("中英标点", "仅英文数字"),
                            selectedIndex = slimScripts,
                            onSelected = { slimScripts = it },
                        )
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            ZiyuText("移除冗余旧表（DSIG/LTSH/hdmx/VDMX）", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            ZiyuSwitch(checked = slimDropLegacy, onCheckedChange = { slimDropLegacy = it })
                        }
                        ZiyuButton(
                            onClick = {
                                val scripts = if (slimScripts == 1) "latin_only" else "cjk_latin"
                                runTool(listOf("slim", selectedId, scripts, if (slimDropLegacy) "1" else "0"), true)
                            },
                            enabled = !busy && selectedId.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        ) { ZiyuText(if (busy) "处理中…" else "生成瘦身版本") }
                    }
                    ToolboxKind.SPLIT -> {
                        ZiyuOutlinedTextField(
                            value = splitWeights,
                            onValueChange = { splitWeights = it },
                            label = { ZiyuText("可变拆静态字重（逗号分隔）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ZiyuButton(
                                onClick = { runTool(listOf("vf_split", selectedId, splitWeights), true) },
                                enabled = !busy && selectedFont?.variable == true,
                            ) { ZiyuText("可变拆静态") }
                            ZiyuOutlinedButton(
                                onClick = { runTool(listOf("ttc_split", selectedId), true) },
                                enabled = !busy && selectedId.isNotBlank(),
                            ) { ZiyuText("拆分 TTC") }
                        }
                    }
                    ToolboxKind.PUNCT_COLOR -> {
                        ZiyuSegmentedTabs(
                            labels = listOf("标点居中", "标点收紧"),
                            selectedIndex = punctMode,
                            onSelected = { punctMode = it },
                        )
                        ZiyuButton(
                            onClick = { runTool(listOf("punct_tune", selectedId, if (punctMode == 1) "squeeze" else "center"), true) },
                            enabled = !busy && selectedId.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        ) { ZiyuText("调整中文标点") }
                        ZiyuOutlinedTextField(
                            value = colorChars,
                            onValueChange = { colorChars = it.take(32) },
                            label = { ZiyuText("着色字符") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        ZiyuOutlinedTextField(
                            value = colorHex,
                            onValueChange = { colorHex = it.take(9) },
                            label = { ZiyuText("色值（如 #FF5722）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        ZiyuOutlinedButton(
                            onClick = { runTool(listOf("char_color", selectedId, colorChars, colorHex), true) },
                            enabled = !busy && selectedId.isNotBlank() && colorChars.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                        ) { ZiyuText("生成着色版本") }
                    }
                }

                if (message.isNotBlank()) {
                    ZiyuText(message, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                }
                if (detailText.isNotBlank()) {
                    ZiyuText(detailText, color = tokens.textSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                }
                ZiyuTextButton(onClick = { activeTool = null }, enabled = !busy, modifier = Modifier.align(Alignment.End)) {
                    ZiyuText("关闭")
                }
            }
        }
    }
}

private fun formatToolboxResult(tool: ToolboxKind?, data: JSONObject): String = when (tool) {
    ToolboxKind.INSPECT -> {
        if (data.has("onlyInACount")) {
            val deltaKb = data.optLong("sizeDelta") / 1024
            "体积差：${if (deltaKb >= 0) "+" else ""}${deltaKb} KB\n仅第一款有：${data.optInt("onlyInACount")} 字\n仅第二款有：${data.optInt("onlyInBCount")} 字"
        } else {
            val m = data.optJSONObject("metrics")
            val cov = data.optJSONObject("coverage")
            val corpus = data.optJSONObject("corpus")
            val tables = data.optJSONArray("topTables")
            val top = buildString {
                if (tables != null) {
                    for (i in 0 until minOf(tables.length(), 5)) {
                        val row = tables.optJSONObject(i) ?: continue
                        if (isNotEmpty()) append("、")
                        append("${row.optString("tag")} ${row.optDouble("percent")}%")
                    }
                }
            }
            buildString {
                append("格式：${data.optString("format")} · ${data.optLong("bytes") / 1024} KB · ${data.optInt("unicodeCount")} 码位")
                if (m != null) append("\n行高比：${m.optDouble("lineHeightRatio")}（UPEM ${m.optInt("upem")}，hhea ${m.optInt("hheaAscent")}/${m.optInt("hheaDescent")}）")
                if (cov != null) append("\n覆盖：中文 ${cov.optString("cjkSample")} · 拉丁 ${cov.optString("latin")} · 数字 ${cov.optString("digits")}")
                if (corpus != null) append("\n基准语料：${corpus.optInt("covered")}/${corpus.optInt("total")}（缺 ${corpus.optInt("missingCount")}）")
                if (top.isNotBlank()) append("\n主要表：$top")
            }
        }
    }
    ToolboxKind.SLIM -> "裁剪前 ${data.optLong("beforeBytes") / 1024} KB → 裁剪后 ${data.optLong("afterBytes") / 1024} KB（节省 ${data.optDouble("savedPercent")}%）"
    ToolboxKind.SPLIT -> data.optJSONArray("files")?.let { arr ->
        (0 until arr.length()).joinToString("\n") { arr.optString(it) }
    }.orEmpty()
    else -> data.optString("fileName").takeIf { it.isNotBlank() }?.let { "已保存：$it" }.orEmpty()
}
