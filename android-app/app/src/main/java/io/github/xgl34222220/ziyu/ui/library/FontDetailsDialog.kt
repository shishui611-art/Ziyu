package io.github.xgl34222220.ziyu.ui.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xgl34222220.ziyu.FontItem
import io.github.xgl34222220.ziyu.NativeFontPreview
import io.github.xgl34222220.ziyu.ui.appearance.UiStyle
import io.github.xgl34222220.ziyu.ui.design.ZiyuButton as Button
import io.github.xgl34222220.ziyu.ui.design.ZiyuHorizontalDivider as HorizontalDivider
import io.github.xgl34222220.ziyu.ui.design.ZiyuIcon as Icon
import io.github.xgl34222220.ziyu.ui.design.ZiyuIconButton as IconButton
import io.github.xgl34222220.ziyu.ui.design.ZiyuModalBottomSheet as ModalBottomSheet
import io.github.xgl34222220.ziyu.ui.design.ZiyuOutlinedButton
import io.github.xgl34222220.ziyu.ui.design.ZiyuOutlinedTextField
import io.github.xgl34222220.ziyu.ui.design.ZiyuSurface as Surface
import io.github.xgl34222220.ziyu.ui.design.ZiyuText as Text
import io.github.xgl34222220.ziyu.ui.design.ZiyuTextButton as TextButton
import io.github.xgl34222220.ziyu.ui.design.rememberZiyuModalBottomSheetState as rememberModalBottomSheetState
import io.github.xgl34222220.ziyu.ui.font.fontCapabilityLabel
import io.github.xgl34222220.ziyu.ui.theme.LocalZiyuPaletteTokens
import io.github.xgl34222220.ziyu.ui.theme.ZiyuLoadingSkeleton

private enum class FontPreviewMode(val label: String) {
    Mixed("综合"),
    Cjk("中文"),
    StatusBar("状态栏"),
    Latin("英文"),
    JapaneseKorean("日韩"),
    Custom("自写"),
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun FontDetailsDialogRoute(
    style: UiStyle,
    font: FontItem,
    active: Boolean,
    pending: Boolean,
    busy: Boolean,
    onDismiss: () -> Unit,
    onApply: () -> Unit,
    customPreviewText: String = "",
    applyFailedMessage: String = "",
    onGlyphPreview: () -> Unit = {},
    onDelete: () -> Unit = {},
) {
    val scheme = MaterialTheme.colorScheme
    val tokens = LocalZiyuPaletteTokens.current
    val miuix = style == UiStyle.MIUIX
    val container = if (miuix) tokens.cardBackground else scheme.surface
    val elevated = if (miuix) tokens.elevatedCardBackground else scheme.surfaceContainerHigh
    val primaryText = if (miuix) tokens.textPrimary else scheme.onSurface
    val secondaryText = if (miuix) tokens.textSecondary else scheme.onSurfaceVariant
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val detailScrollState = rememberScrollState()
    var deepMetadata by remember(font.id) { mutableStateOf<FontDeepMetadata?>(null) }
    var deepLoading by remember(font.id) { mutableStateOf(true) }
    var metadataExpanded by rememberSaveable(font.id) { mutableStateOf(false) }
    var previewMode by remember(font.id) { mutableStateOf(FontPreviewMode.Mixed) }
    var compareSystem by remember(font.id) { mutableStateOf(false) }
    var customDraft by remember(font.id) { mutableStateOf(customPreviewText) }

    LaunchedEffect(font.id) {
        detailScrollState.scrollTo(0)
        deepLoading = true
        deepMetadata = loadFontDeepMetadata(font)
        deepLoading = false
    }

    val hasJpOrKr = deepMetadata?.languages?.any { it == "japanese" || it == "korean" } == true
    val previewModes = remember(font.id, font.supportsCjk, hasJpOrKr) {
        buildList {
            add(FontPreviewMode.Mixed)
            if (font.supportsCjk) add(FontPreviewMode.Cjk)
            add(FontPreviewMode.StatusBar)
            add(FontPreviewMode.Latin)
            if (hasJpOrKr) add(FontPreviewMode.JapaneseKorean)
            add(FontPreviewMode.Custom)
        }
    }

    val previewText = when (previewMode) {
        FontPreviewMode.Mixed -> customPreviewText.ifBlank {
            when {
                font.supportsCjk -> "花间一壶酒，岁在癸丑\nZiyu Aa 0123456789"
                deepMetadata?.applicationLanguages?.contains("japanese") == true -> "ひらがな カタカナ\n日本語のフォント"
                deepMetadata?.applicationLanguages?.contains("korean") == true -> "가나다라마바사\n한글 글꼴 미리보기"
                else -> "Ziyu Typeface\nAa 0123456789"
            }
        }
        FontPreviewMode.Cjk -> "花间一壶酒，岁在癸丑\n天地玄黄 宇宙洪荒"
        FontPreviewMode.StatusBar -> "09:41  5G  100%\n11月29日 周日 · 电量充足"
        FontPreviewMode.Latin -> "The quick brown fox\nZiyu Aa 0123456789"
        FontPreviewMode.JapaneseKorean -> buildString {
            val hasJp = deepMetadata?.languages?.contains("japanese") == true
            val hasKr = deepMetadata?.languages?.contains("korean") == true
            if (hasJp) append("ひらがな カタカナ 日本語")
            if (hasJp && hasKr) append('\n')
            if (hasKr) append("가나다라마바사 한글 미리보기")
            if (!hasJp && !hasKr) append("ひらがな · 한글")
        }
        FontPreviewMode.Custom -> customDraft.ifBlank {
            if (font.supportsCjk) "花间一壶酒，岁在癸丑\nZiyu Aa 0123456789"
            else "Ziyu Aa 0123456789"
        }
    }

    val formatAndCapability = remember(font, deepMetadata) {
        val fmt = font.format.ifBlank { "TTF" }
        val cap = when {
            font.combination -> "组合字体"
            font.color || deepMetadata?.colorFont == true -> "彩色字体"
            font.variable -> "可变字体"
            font.weights.size >= 2 -> "多字重 · ${font.weights.size} 档"
            else -> fontCapabilityLabel(font, false)
        }
        "$fmt · $cap"
    }

    val coverageScope = remember(font, deepMetadata) {
        val meta = deepMetadata
        buildList {
            val hasJp = meta?.languages?.contains("japanese") == true
            val hasKr = meta?.languages?.contains("korean") == true
            when {
                font.supportsCjk && (hasJp || hasKr) -> add("中日韩")
                font.supportsCjk -> add("中文")
                hasJp && hasKr -> add("日韩")
                hasJp -> add("日文")
                hasKr -> add("韩文")
            }
            if (meta == null || meta.hasLatin || !font.supportsCjk) add("拉丁")
            if (meta == null || meta.hasDigit || !font.supportsCjk) add("数字")
        }.joinToString(" / ").ifBlank { "见字库预览" }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetGesturesEnabled = true,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = container,
        scrimColor = Color.Black.copy(alpha = .24f),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.94f)
                .verticalScroll(detailScrollState)
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 1. Header: title + inline status pill + close button + subtitle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = font.name,
                            color = primaryText,
                            fontSize = 21.sp,
                            lineHeight = 26.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.align(Alignment.CenterVertically),
                        )
                        val statusText = when {
                            active && pending -> "待重启"
                            active -> "当前配置"
                            font.valid -> "可用"
                            else -> "需检查"
                        }
                        val statusColor = when {
                            !font.valid -> scheme.error
                            active -> scheme.primary
                            else -> tokens.success
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = statusColor.copy(alpha = 0.14f),
                            modifier = Modifier.align(Alignment.CenterVertically),
                        ) {
                            Text(
                                text = statusText,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                color = statusColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Text(
                        text = "快速查看这款字体的能力、字重与文件信息",
                        color = secondaryText,
                        fontSize = 12.sp,
                    )
                }
                IconButton(onClick = sheetState::dismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = secondaryText)
                }
            }

            if (applyFailedMessage.isNotBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = scheme.errorContainer,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "应用失败",
                            color = scheme.onErrorContainer,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        SelectionContainer {
                            Text(
                                text = applyFailedMessage,
                                color = scheme.onErrorContainer,
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                            )
                        }
                    }
                }
            }

            // 2. Unified Interactive Preview Card (modes + preview + coverage pills + system comparison)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = elevated,
                border = BorderStroke(0.5.dp, scheme.outlineVariant.copy(alpha = .42f)),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        color = container.copy(alpha = 0.55f),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            previewModes.forEach { mode ->
                                PreviewModeChip(
                                    label = mode.label,
                                    active = previewMode == mode,
                                    onClick = { previewMode = mode },
                                )
                            }
                        }
                    }

                    if (previewMode == FontPreviewMode.Custom) {
                        ZiyuOutlinedTextField(
                            value = customDraft,
                            onValueChange = { if (it.length <= 120) customDraft = it },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text("输入任意文字即时预览", fontSize = 13.sp) },
                            singleLine = false,
                            maxLines = 2,
                        )
                    }

                    NativeFontPreview(
                        font = font,
                        text = previewText,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 96.dp, max = 148.dp)
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        textSizeSp = 24f,
                        maxLines = 3,
                        color = primaryText,
                    )

                    if (compareSystem) {
                        HorizontalDivider(color = scheme.outlineVariant.copy(alpha = .35f))
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text("系统默认对照", color = secondaryText, fontSize = 11.sp)
                            Text(
                                text = previewText,
                                color = secondaryText,
                                fontSize = 20.sp,
                                lineHeight = 28.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val meta = deepMetadata
                        if (meta != null) {
                            if (font.supportsCjk) {
                                meta.cjkPercent?.let { CoverageBadge("常用汉字 $it%", tokens.success) }
                            } else {
                                meta.latinPercent?.let { CoverageBadge("拉丁 $it%", tokens.success) }
                                meta.digitPercent?.let { CoverageBadge("数字 $it%", tokens.success) }
                            }
                            meta.punctPercent?.let { CoverageBadge("标点 $it%", tokens.success) }
                            if (meta.kanaPercent != null && meta.kanaPercent > 0) {
                                CoverageBadge("假名 ${meta.kanaPercent}%", tokens.success)
                            }
                        } else if (deepLoading) {
                            CoverageBadge("正在检测覆盖…", secondaryText)
                        }
                        Surface(
                            modifier = Modifier.clickable { compareSystem = !compareSystem },
                            shape = RoundedCornerShape(999.dp),
                            color = if (compareSystem) scheme.primary else container.copy(alpha = 0.72f),
                            border = BorderStroke(
                                0.5.dp,
                                if (compareSystem) scheme.primary else scheme.outlineVariant.copy(alpha = .5f),
                            ),
                        ) {
                            Text(
                                text = if (compareSystem) "对照系统 ✓" else "对照系统",
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                color = if (compareSystem) scheme.onPrimary else primaryText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }

            // 3. 2x2 Summary Info Grid
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SummaryInfoTile(
                        label = "能力 · 格式",
                        value = formatAndCapability,
                        surfaceColor = elevated,
                        primaryText = primaryText,
                        secondaryText = secondaryText,
                        modifier = Modifier.weight(1f),
                    )
                    SummaryInfoTile(
                        label = "覆盖范围",
                        value = coverageScope,
                        surfaceColor = elevated,
                        primaryText = primaryText,
                        secondaryText = secondaryText,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SummaryInfoTile(
                        label = "文件大小",
                        value = font.size.ifBlank { "未知" },
                        surfaceColor = elevated,
                        primaryText = primaryText,
                        secondaryText = secondaryText,
                        modifier = Modifier.weight(1f),
                    )
                    SummaryInfoTile(
                        label = "稳定字体 ID",
                        value = font.id,
                        surfaceColor = elevated,
                        primaryText = primaryText,
                        secondaryText = secondaryText,
                        monospace = true,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            if (font.combination) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = elevated,
                ) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        FontDetailLine("中文源", font.cjkSourceName.ifBlank { "来源未记录" }, primaryText, secondaryText)
                        FontDetailLine("英文源", font.latinSourceName.ifBlank { "来源未记录" }, primaryText, secondaryText)
                        FontDetailLine("数字源", font.digitSourceName.ifBlank { "来源未记录" }, primaryText, secondaryText, divider = false)
                    }
                }
            }

            if (!font.valid && font.error.isNotBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = scheme.errorContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(Icons.Rounded.Warning, contentDescription = null, tint = scheme.error)
                        Spacer(Modifier.width(9.dp))
                        Text(
                            text = font.error,
                            modifier = Modifier.weight(1f),
                            color = scheme.onErrorContainer,
                            fontSize = 12.sp,
                        )
                    }
                }
            }

            // 4. Expandable "详细" section (renamed from 字体详情 / 字体内部信息)
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                color = elevated,
                border = BorderStroke(0.5.dp, scheme.outlineVariant.copy(alpha = .42f)),
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { metadataExpanded = !metadataExpanded }
                            .padding(horizontal = 15.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("详细", color = primaryText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "字重 ${font.weightLabel} · 导入 ${font.date.ifBlank { "未知" }} · SHA-256 / 可变轴",
                                color = secondaryText,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (metadataExpanded) "收起" else "展开",
                                color = secondaryText,
                                fontSize = 12.sp,
                            )
                            Icon(
                                if (metadataExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                tint = secondaryText,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    if (metadataExpanded) {
                        HorizontalDivider(color = scheme.outlineVariant.copy(alpha = .42f))
                        when {
                            deepLoading -> {
                                Column(
                                    modifier = Modifier.padding(15.dp),
                                    verticalArrangement = Arrangement.spacedBy(9.dp),
                                ) {
                                    ZiyuLoadingSkeleton(Modifier.fillMaxWidth(.46f).height(14.dp))
                                    ZiyuLoadingSkeleton(Modifier.fillMaxWidth().height(13.dp))
                                    ZiyuLoadingSkeleton(Modifier.fillMaxWidth(.78f).height(13.dp))
                                }
                            }
                            deepMetadata?.error?.isNotBlank() == true -> {
                                Row(
                                    modifier = Modifier.padding(15.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Icon(Icons.Rounded.Warning, contentDescription = null, tint = scheme.error)
                                    Spacer(Modifier.width(9.dp))
                                    Text(
                                        deepMetadata?.error.orEmpty(),
                                        modifier = Modifier.weight(1f),
                                        color = scheme.error,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                            else -> {
                                StructuredMetadata(
                                    text = deepMetadata?.text.orEmpty(),
                                    primaryText = primaryText,
                                    secondaryText = secondaryText,
                                )
                            }
                        }
                    }
                }
            }

            if (deepMetadata?.applicationMode == "fallback") {
                Text(
                    if (font.variable) "这款可变字体暂不支持缺字补齐。" else "替换支持的文字，缺字保留系统字体。",
                    color = secondaryText,
                    fontSize = 12.sp,
                )
            }
            if (active && pending) {
                Text("当前字体等待重启，完成后可删除。", color = secondaryText, fontSize = 12.sp)
            }

            // 5. Preserved secondary buttons (字库预览 / 导出 TTF / 删除)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ZiyuOutlinedButton(
                    onClick = onGlyphPreview,
                    enabled = font.valid,
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                ) {
                    Icon(Icons.Rounded.Visibility, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("字库预览", fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                FontTtfExportButton(font = font, enabled = font.valid && !busy)
                TextButton(
                    onClick = onDelete,
                    enabled = !busy && !(active && pending),
                    modifier = Modifier.heightIn(min = 44.dp),
                ) {
                    Text("删除", color = scheme.error, fontSize = 13.sp, maxLines = 1)
                }
            }

            // 6. Primary apply CTA
            Button(
                onClick = onApply,
                enabled = font.valid && !busy,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(17.dp),
                elevation = ButtonDefaults.buttonElevation(
                    defaultElevation = 0.dp,
                    pressedElevation = 0.dp,
                    focusedElevation = 0.dp,
                    hoveredElevation = 0.dp,
                    disabledElevation = 0.dp,
                ),
            ) {
                Text(if (active) "重新应用" else "应用字体", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun SummaryInfoTile(
    label: String,
    value: String,
    surfaceColor: Color,
    primaryText: Color,
    secondaryText: Color,
    monospace: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = surfaceColor,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = .32f)),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 13.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(label, color = secondaryText, fontSize = 11.sp, maxLines = 1)
            Text(
                text = value,
                color = primaryText,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CoverageBadge(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.13f),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

private data class MetadataDisplayRow(
    val label: String,
    val value: String = "",
    val section: Boolean = false,
)

private fun metadataDisplayRows(text: String): List<MetadataDisplayRow> = buildList {
    text.lineSequence().forEach { raw ->
        val line = raw.trim()
        if (line.isBlank()) return@forEach
        val separator = line.indexOf('：')
        if (separator > 0) {
            add(
                MetadataDisplayRow(
                    label = line.substring(0, separator).trim(),
                    value = line.substring(separator + 1).trim(),
                ),
            )
        } else {
            add(MetadataDisplayRow(label = line, section = true))
        }
    }
}

@Composable
private fun StructuredMetadata(
    text: String,
    primaryText: Color,
    secondaryText: Color,
) {
    val clipboard = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    val rows = remember(text) { metadataDisplayRows(text) }
    Column(Modifier.padding(horizontal = 15.dp, vertical = 9.dp)) {
        rows.forEachIndexed { index, row ->
            if (row.section) {
                if (index > 0) Spacer(Modifier.height(7.dp))
                Text(
                    row.label,
                    color = primaryText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(5.dp))
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        row.label,
                        modifier = Modifier.width(82.dp),
                        color = secondaryText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    SelectionContainer(Modifier.weight(1f)) {
                        Text(
                            row.value,
                            color = primaryText,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (row.label.equals("SHA-256", ignoreCase = true)) {
                        Spacer(Modifier.width(4.dp))
                        IconButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(row.value))
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                Icons.Rounded.ContentCopy,
                                contentDescription = "复制 SHA-256",
                                modifier = Modifier.size(17.dp),
                                tint = secondaryText,
                            )
                        }
                    }
                }
                if (index < rows.lastIndex && !rows[index + 1].section) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .26f))
                }
            }
        }
    }
}

@Composable
private fun PreviewModeChip(label: String, active: Boolean, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (active) MaterialTheme.colorScheme.primary else Color.Transparent,
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

@Composable
private fun FontDetailLine(
    label: String,
    value: String,
    primaryText: Color,
    secondaryText: Color,
    divider: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            modifier = Modifier.width(64.dp),
            color = secondaryText,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = value,
            modifier = Modifier.weight(1f),
            color = primaryText,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
    if (divider) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .32f))
    }
}
