package io.github.xgl34222220.ziyu.ui.settings

import android.content.Context
import android.graphics.Paint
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xgl34222220.ziyu.ui.design.ZiyuButton
import io.github.xgl34222220.ziyu.ui.design.ZiyuHorizontalDivider
import io.github.xgl34222220.ziyu.ui.design.ZiyuModalBottomSheet
import io.github.xgl34222220.ziyu.ui.design.ZiyuOutlinedButton
import io.github.xgl34222220.ziyu.ui.design.ZiyuSlider
import io.github.xgl34222220.ziyu.ui.design.ZiyuText
import io.github.xgl34222220.ziyu.ui.design.ZiyuTextButton
import io.github.xgl34222220.ziyu.ui.design.rememberZiyuModalBottomSheetState
import io.github.xgl34222220.ziyu.ui.theme.LocalZiyuPaletteTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private data class GlyphCoverageRow(
    val label: String,
    val covered: Int,
    val total: Int,
    val missingSample: String,
)

private val renderWeightLevels = listOf(100, 200, 300, 400, 500, 600, 700, 800, 900)

private fun measureSystemGlyphCoverage(context: Context): List<GlyphCoverageRow> {
    val paint = Paint()
    fun probe(label: String, chars: Iterable<String>): GlyphCoverageRow {
        val unique = chars.distinct()
        val missing = mutableListOf<String>()
        var hit = 0
        for (ch in unique) {
            if (paint.hasGlyph(ch)) hit++
            else if (missing.size < 18) missing.add(ch)
        }
        return GlyphCoverageRow(label, hit, unique.size, missing.joinToString(" "))
    }

    fun codePoints(text: String): List<String> = buildList {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val step = Character.charCount(cp)
            if (!Character.isWhitespace(cp) && cp !in 0xE000..0xF8FF) {
                add(text.substring(i, i + step))
            }
            i += step
        }
    }

    val rows = mutableListOf(
        probe("常用汉字", codePoints("的一是在不了有和人这中大为上个国我以要他时来用们生到作地于出就分对成会可主发年动同工也能下过子说产种面而方后多定行学法所民得经十三之进着等部度家电力里如水化高自二理起小物现实加量都两体制机当使点从业本去把性好应开它合还因由其些然前外天政四日那社义事平形相全表间样与关各重新线内数正心反你明看原又么利比或但质气第向道命此变条只没结解问意建月公无系军很情者最立代想已通并提直题党程展五果料象员革位入常文总次品式活设及管特件长求老头基资边流路级少图山统接知较将组见计别她手角期根论运农指几九区强放决西被干做必战先回则任取据处队南给色光门即保治北造百规热领七海口东导器压志世金增争济阶油思术极交受联什认六共权收证改清己美再采转更单风切打白教速花带安场身车例真务具万每目至达走积示议声报斗完类八离华名确才科张信马节话米整空元况今集温传土许步群广石记需段研界拉林律叫且究观越织装影算低持音众书布复容儿须际商非验连断深难近矿千周委素技备半办青省列习响约支般史感劳便团往酸历市克何除消构府称太准精值号率族维划选标写存候毛亲快效斯院查江型眼王按格养易置派层片始却专状育厂京识适属圆包火住调满县局照参红细引听该铁价严")),
        probe("生僻扩展字", codePoints("𠮷𠀀𠀋𡃁𡨸𢅞𤆬𥕞𦰡𧁋𨰹𩓥𪚥䶮龘靐䨻麤")),
        probe("拉丁与数字", codePoints("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789")),
        probe("中文标点与符号", codePoints("，。！？；：“”‘’（）【】《》—…·、￥℃±×÷→←↑↓★☆✓✗")),
        probe("常用 Emoji", listOf("😀", "😂", "🥰", "🤔", "🎉", "🔥", "❤️", "👍", "✨", "🚀", "🌙", "📱")),
    )

    runCatching {
        val text = context.assets.open("font-preview/coolapk-53620096-r1.txt").bufferedReader().use { it.readText() }
        rows.add(probe("基准语料（酷安 53620096）", codePoints(text)))
    }
    return rows
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun FontRenderTestCard() {
    val tokens = LocalZiyuPaletteTokens.current
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var continuousWeight by remember { mutableFloatStateOf(400f) }
    var coverageRows by remember { mutableStateOf<List<GlyphCoverageRow>>(emptyList()) }
    var testing by remember { mutableStateOf(false) }

    SettingCard("真机渲染测试") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ZiyuText(
                "实测系统当前 100–900 字重、三族字体、时钟冒号与整条回退链覆盖率。",
                color = tokens.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
            ZiyuOutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
                ZiyuText("打开渲染测试")
            }
        }
    }

    if (open) {
        val sheetState = rememberZiyuModalBottomSheetState(skipPartiallyExpanded = true)
        ZiyuModalBottomSheet(
            onDismissRequest = { open = false },
            sheetState = sheetState,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 660.dp).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ZiyuText("真机渲染测试", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

                ZiyuText("九档字重对照（100–900）", style = MaterialTheme.typography.labelLarge, color = tokens.textSecondary)
                renderWeightLevels.forEach { weight ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        ZiyuText("W$weight", fontSize = 12.sp, color = tokens.textSecondary)
                        ZiyuText(
                            "山海有相逢 Aa 12:34",
                            fontSize = 15.sp,
                            fontWeight = FontWeight(weight),
                        )
                    }
                }

                ZiyuHorizontalDivider()
                ZiyuText("连续可变字重滑杆：${continuousWeight.roundToInt()}", style = MaterialTheme.typography.labelLarge, color = tokens.textSecondary)
                ZiyuSlider(value = continuousWeight, onValueChange = { continuousWeight = it }, valueRange = 100f..900f)
                ZiyuText(
                    "天地玄黄 宇宙洪荒 Ziyu 09:41",
                    fontSize = 18.sp,
                    fontWeight = FontWeight(continuousWeight.roundToInt()),
                )

                ZiyuHorizontalDivider()
                ZiyuText("字族与时钟冒号", style = MaterialTheme.typography.labelLarge, color = tokens.textSecondary)
                ZiyuText("无衬线：12:34 · 2026-12-27 · Ziyu", fontFamily = FontFamily.SansSerif, fontSize = 15.sp)
                ZiyuText("衬线体：12:34 · 2026-12-27 · Ziyu", fontFamily = FontFamily.Serif, fontSize = 15.sp)
                ZiyuText("等宽体：12:34 · 0O1lI · Ziyu", fontFamily = FontFamily.Monospace, fontSize = 15.sp)

                ZiyuHorizontalDivider()
                ZiyuText("整链字库覆盖率（Paint.hasGlyph）", style = MaterialTheme.typography.labelLarge, color = tokens.textSecondary)
                ZiyuButton(
                    onClick = {
                        if (testing) return@ZiyuButton
                        testing = true
                        scope.launch {
                            coverageRows = withContext(Dispatchers.Default) { measureSystemGlyphCoverage(context) }
                            testing = false
                        }
                    },
                    enabled = !testing,
                    modifier = Modifier.fillMaxWidth(),
                ) { ZiyuText(if (testing) "检测中…" else "开始检测") }

                coverageRows.forEach { row ->
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val pct = if (row.total > 0) (row.covered * 100.0 / row.total) else 100.0
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ZiyuText(row.label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            ZiyuText("${row.covered}/${row.total} (${String.format("%.1f", pct)}%)", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                        }
                        if (row.missingSample.isNotBlank()) {
                            ZiyuText("缺字：${row.missingSample}", fontSize = 11.sp, color = tokens.textSecondary)
                        }
                    }
                }

                ZiyuTextButton(onClick = { open = false }, modifier = Modifier.align(Alignment.End)) {
                    ZiyuText("关闭")
                }
            }
        }
    }
}
