package io.github.xgl34222220.ziyu.ui.library

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.xgl34222220.ziyu.FontItem
import io.github.xgl34222220.ziyu.ui.appearance.UiStyle
import io.github.xgl34222220.ziyu.ui.design.ZiyuAlertDialog
import io.github.xgl34222220.ziyu.ui.design.ZiyuButton
import io.github.xgl34222220.ziyu.ui.design.ZiyuCircularProgressIndicator
import io.github.xgl34222220.ziyu.ui.design.ZiyuDropdownMenu
import io.github.xgl34222220.ziyu.ui.design.ZiyuDropdownMenuItem
import io.github.xgl34222220.ziyu.ui.design.ZiyuIcon
import io.github.xgl34222220.ziyu.ui.design.ZiyuIconButton
import io.github.xgl34222220.ziyu.ui.design.ZiyuLinearProgressIndicator
import io.github.xgl34222220.ziyu.ui.design.ZiyuOutlinedButton
import io.github.xgl34222220.ziyu.ui.design.ZiyuOutlinedTextField
import io.github.xgl34222220.ziyu.ui.design.ZiyuSearchIconSlot
import io.github.xgl34222220.ziyu.ui.design.ZiyuSurface
import io.github.xgl34222220.ziyu.ui.design.ZiyuText
import io.github.xgl34222220.ziyu.ui.design.ZiyuTextButton
import io.github.xgl34222220.ziyu.ui.design.ZiyuTextField
import io.github.xgl34222220.ziyu.ui.theme.LocalDockContentPadding
import io.github.xgl34222220.ziyu.ui.theme.LocalUiStyle
import io.github.xgl34222220.ziyu.ui.theme.LocalZiyuPaletteTokens
import io.github.xgl34222220.ziyu.ui.theme.LocalZiyuThemeTokens
import io.github.xgl34222220.ziyu.ui.theme.ZiyuCard
import io.github.xgl34222220.ziyu.ui.theme.ZiyuHeaderAction
import io.github.xgl34222220.ziyu.ui.theme.ZiyuSegmentedTabs
import io.github.xgl34222220.ziyu.ui.theme.ZiyuTopBar
import java.util.Locale

private enum class OnlineFontFilter(val label: String) {
    ALL("全部"),
    CJK("中文"),
    LATIN("英文 / 数字"),
    VARIABLE("可变"),
    MULTI_WEIGHT("多字重"),
    IMPORTED("已导入"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OnlineFontStoreContent(
    model: OnlineFontStoreViewModel,
    localFonts: List<FontItem>,
    operationBusy: Boolean,
    libraryTab: Int,
    onSelectLibraryTab: (Int) -> Unit,
    onApplyLocal: (FontItem) -> Unit,
    onImported: (OnlineFontImportResult, Boolean) -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current.applicationContext
    val layoutPreferences = remember(context) { context.getSharedPreferences("font-library-layout-v1", Context.MODE_PRIVATE) }
    val tokens = LocalZiyuPaletteTokens.current
    val layout = LocalZiyuThemeTokens.current.layout
    val style = LocalUiStyle.current
    val scheme = MaterialTheme.colorScheme
    val darkPreview = scheme.background.luminance() < 0.5f
    val fontScale = LocalDensity.current.fontScale.coerceIn(1f, 1.6f)

    var columns by rememberSaveable { mutableStateOf(layoutPreferences.getInt("columns", 0).coerceIn(0, 4)) }
    var showColumns by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(OnlineFontFilter.ALL) }
    var detailFont by remember { mutableStateOf<OnlineFontItem?>(null) }
    var showMirrorDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        model.ensureLoaded()
    }

    val matchedLocalByOnlineId = remember(state.fonts, localFonts) {
        state.fonts.associate { online ->
            online.id to findMatchingLocalFont(online, localFonts)
        }
    }

    val visibleFonts = remember(state.fonts, query, filter, matchedLocalByOnlineId) {
        val needle = query.trim().lowercase(Locale.ROOT)
        state.fonts.filter { font ->
            val matchQuery = needle.isBlank() || font.searchText.contains(needle)
            val matchFilter = when (filter) {
                OnlineFontFilter.ALL -> true
                OnlineFontFilter.CJK -> font.supportsCjk
                OnlineFontFilter.LATIN -> !font.supportsCjk
                OnlineFontFilter.VARIABLE -> font.variable
                OnlineFontFilter.MULTI_WEIGHT -> !font.variable && font.weights.size >= 2
                OnlineFontFilter.IMPORTED -> matchedLocalByOnlineId[font.id] != null
            }
            matchQuery && matchFilter
        }
    }

    val busy = operationBusy || state.transfer != null

    LazyVerticalGrid(
        columns = if (columns == 0) GridCells.Adaptive(140.dp * fontScale) else GridCells.Fixed(columns),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = layout.pageHorizontal,
            end = layout.pageHorizontal,
            bottom = maxOf(LocalDockContentPadding.current, layout.dockSafeBottom),
        ),
        verticalArrangement = Arrangement.spacedBy(maxOf(layout.itemGap, 16.dp)),
        horizontalArrangement = Arrangement.spacedBy(maxOf(layout.itemGap, 16.dp)),
    ) {
        item(key = "online_header", span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ZiyuTopBar(title = "字体库") {
                    ZiyuHeaderAction(
                        icon = Icons.Rounded.Speed,
                        contentDescription = "加速线路设置",
                        onClick = { showMirrorDialog = true },
                        containerColor = if (style == UiStyle.MATERIAL) scheme.surfaceContainerHigh.copy(alpha = .84f) else Color.Transparent,
                        contentColor = scheme.primary,
                    )
                    ZiyuHeaderAction(
                        icon = Icons.Rounded.Refresh,
                        contentDescription = "刷新在线字体库",
                        onClick = { model.refresh(force = true) },
                        enabled = !state.loading,
                        loading = state.loading,
                        containerColor = if (style == UiStyle.MATERIAL) scheme.surfaceContainerHigh.copy(alpha = .84f) else Color.Transparent,
                        contentColor = scheme.primary,
                    )
                }
                ZiyuSegmentedTabs(
                    labels = fontLibraryTabLabels,
                    selectedIndex = libraryTab,
                    onSelected = onSelectLibraryTab,
                )
                ZiyuTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(20.dp),
                    leadingIcon = { ZiyuSearchIconSlot { ZiyuIcon(Icons.Rounded.Search, null) } },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            ZiyuIconButton(onClick = { query = "" }) {
                                ZiyuIcon(Icons.Rounded.Close, "清空搜索")
                            }
                        }
                    },
                    placeholder = { ZiyuText("搜索开源字体、风格或作者") },
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = tokens.elevatedCardBackground,
                        unfocusedContainerColor = tokens.elevatedCardBackground,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                )
                ZiyuSegmentedTabs(
                    labels = OnlineFontFilter.entries.map { it.label },
                    selectedIndex = OnlineFontFilter.entries.indexOf(filter),
                    onSelected = { OnlineFontFilter.entries.getOrNull(it)?.let { next -> filter = next } },
                )
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val routeHint = state.routeLabel.ifBlank { state.mirrorSettings.mode.label }
                    ZiyuText(
                        "${visibleFonts.size} 款开源字体 · $routeHint",
                        color = tokens.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box {
                            ZiyuTextButton(onClick = { showColumns = true }) {
                                ZiyuText(if (columns == 0) "自动列数" else "每行 $columns 列", fontSize = 12.sp)
                                ZiyuIcon(Icons.Rounded.ExpandMore, null, modifier = Modifier.size(18.dp))
                            }
                            ZiyuDropdownMenu(expanded = showColumns, onDismissRequest = { showColumns = false }) {
                                (0..4).forEach { option ->
                                    ZiyuDropdownMenuItem(
                                        text = { ZiyuText(if (option == 0) "自动" else "每行 $option 列") },
                                        trailingIcon = { if (columns == option) ZiyuIcon(Icons.Rounded.Check, "已选择") },
                                        onClick = {
                                            columns = option
                                            layoutPreferences.edit().putInt("columns", option).apply()
                                            showColumns = false
                                        },
                                    )
                                }
                            }
                        }
                        ZiyuTextButton(onClick = { showMirrorDialog = true }) {
                            ZiyuText("切换加速", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        if (state.loading) {
            item(key = "online_loading", span = { GridItemSpan(maxLineSpan) }) {
                ZiyuLinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp))
            }
        }

        state.transfer?.let { transfer ->
            item(key = "online_transfer", span = { GridItemSpan(maxLineSpan) }) {
                OnlineTransferCard(transfer = transfer, onCancel = model::cancelTransfer)
            }
        }

        if (state.message.isNotBlank()) {
            item(key = "online_message", span = { GridItemSpan(maxLineSpan) }) {
                ZiyuSurface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (state.isError) scheme.errorContainer else scheme.primaryContainer,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ZiyuText(
                            state.message,
                            modifier = Modifier.weight(1f),
                            color = if (state.isError) scheme.onErrorContainer else scheme.onPrimaryContainer,
                            fontSize = 13.sp,
                        )
                        ZiyuIconButton(onClick = model::clearMessage) {
                            ZiyuIcon(Icons.Rounded.Close, "关闭提示", Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        if (!state.loading && visibleFonts.isEmpty()) {
            item(key = "online_empty", span = { GridItemSpan(maxLineSpan) }) {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ZiyuText(
                        if (state.fonts.isEmpty()) "暂未获取到在线开源字体清单" else "没有符合条件的字体",
                        color = tokens.textSecondary,
                    )
                    if (state.fonts.isEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ZiyuOutlinedButton(onClick = { model.refresh(force = true) }) { ZiyuText("重试") }
                            ZiyuOutlinedButton(onClick = { showMirrorDialog = true }) { ZiyuText("切换加速线路") }
                        }
                    } else if (query.isNotBlank() || filter != OnlineFontFilter.ALL) {
                        ZiyuTextButton(onClick = { query = ""; filter = OnlineFontFilter.ALL }) { ZiyuText("清空筛选") }
                    }
                }
            }
        }

        items(visibleFonts, key = { it.id }, contentType = { "online_font" }) { font ->
            val localMatch = matchedLocalByOnlineId[font.id]
            val downloading = state.transfer?.fontId == font.id
            OnlineFontCard(
                font = font,
                model = model,
                darkPreview = darkPreview,
                localMatch = localMatch,
                downloading = downloading,
                enabled = !busy,
                onDetails = { detailFont = font },
                onQuickApply = {
                    if (localMatch != null) {
                        onApplyLocal(localMatch)
                    } else {
                        model.downloadAndImport(font, applyAfterImport = true, onCompleted = onImported)
                    }
                },
            )
        }
    }

    detailFont?.let { font ->
        val localMatch = matchedLocalByOnlineId[font.id]
        OnlineFontDetailDialog(
            font = font,
            model = model,
            initialDark = darkPreview,
            localMatch = localMatch,
            busy = busy,
            downloading = state.transfer?.fontId == font.id,
            onDismiss = { detailFont = null },
            onApply = {
                detailFont = null
                if (localMatch != null) onApplyLocal(localMatch)
                else model.downloadAndImport(font, applyAfterImport = true, onCompleted = onImported)
            },
            onImportOnly = {
                detailFont = null
                model.downloadAndImport(font, applyAfterImport = false, onCompleted = onImported)
            },
        )
    }

    if (showMirrorDialog) {
        OnlineFontMirrorDialog(
            state = state,
            onProbe = model::probeRoute,
            onSave = model::saveMirrorSettings,
            onDismiss = { showMirrorDialog = false },
        )
    }
}

@Composable
private fun OnlineTransferCard(
    transfer: OnlineFontTransferState,
    onCancel: () -> Unit,
) {
    val tokens = LocalZiyuPaletteTokens.current
    val progress = if (transfer.totalBytes > 0L) {
        (transfer.doneBytes.toFloat() / transfer.totalBytes.toFloat()).coerceIn(0f, 1f)
    } else 0f
    ZiyuCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = tokens.cardBackground),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    ZiyuText(transfer.fontName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val speedText = if (transfer.bytesPerSecond > 0L) " · ${formatBytes(transfer.bytesPerSecond)}/s" else ""
                    ZiyuText(
                        "${transfer.phase.label} · ${formatBytes(transfer.doneBytes)} / ${formatBytes(transfer.totalBytes)}$speedText",
                        color = tokens.textSecondary,
                        fontSize = 12.sp,
                    )
                }
                ZiyuTextButton(onClick = onCancel) { ZiyuText("取消") }
            }
            if (transfer.phase == OnlineFontTransferPhase.IMPORTING) {
                ZiyuLinearProgressIndicator(Modifier.fillMaxWidth().height(5.dp))
            } else {
                ZiyuLinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(5.dp))
            }
        }
    }
}

@Composable
private fun OnlineFontCard(
    font: OnlineFontItem,
    model: OnlineFontStoreViewModel,
    darkPreview: Boolean,
    localMatch: FontItem?,
    downloading: Boolean,
    enabled: Boolean,
    onDetails: () -> Unit,
    onQuickApply: () -> Unit,
) {
    val tokens = LocalZiyuPaletteTokens.current
    val scheme = MaterialTheme.colorScheme
    ZiyuCard(
        onClick = onDetails,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = tokens.cardBackground),
        border = BorderStroke(0.5.dp, scheme.outlineVariant),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth()) {
                ZiyuSurface(color = scheme.primary.copy(alpha = .07f)) {
                    OnlineFontSpecimenImage(
                        font = font,
                        model = model,
                        dark = darkPreview,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1.6f),
                    )
                }
                if (localMatch != null) {
                    ZiyuSurface(
                        modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                        shape = RoundedCornerShape(999.dp),
                        color = scheme.primary.copy(alpha = 0.14f),
                        contentColor = scheme.primary,
                    ) {
                        ZiyuText(
                            "已导入",
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 11.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                ZiyuText(
                    font.name,
                    color = tokens.textPrimary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ZiyuText(
                    "${font.weightSummary} · ${formatBytes(font.size)}",
                    color = tokens.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ZiyuTextButton(
                onClick = onQuickApply,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp),
            ) {
                if (downloading) {
                    ZiyuCircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                    ZiyuText("下载中…", fontSize = 13.sp)
                } else {
                    ZiyuText(if (localMatch != null) "直接应用" else "一键应用", fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun OnlineFontSpecimenImage(
    font: OnlineFontItem,
    model: OnlineFontStoreViewModel,
    dark: Boolean,
    modifier: Modifier = Modifier,
    tintWithTheme: Boolean = true,
) {
    val tokens = LocalZiyuPaletteTokens.current
    val bitmap by produceState<ImageBitmap?>(null, font.id, font.preview, font.previewDark, dark) {
        value = model.loadPreview(font, dark)
    }
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        val current = bitmap
        if (current != null) {
            val isTransparentV2 = font.preview.contains("/v2/") || font.previewDark.contains("/v2/")
            Image(
                bitmap = current,
                contentDescription = "${font.name} 字体预览",
                modifier = Modifier.fillMaxSize(),
                contentScale = if (isTransparentV2) ContentScale.Fit else ContentScale.Crop,
                colorFilter = if (tintWithTheme && isTransparentV2) ColorFilter.tint(tokens.textPrimary) else null,
            )
        } else {
            ZiyuText(
                if (font.supportsCjk) "海上升明月" else "Hello 09:41",
                color = tokens.textPrimary.copy(alpha = 0.55f),
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
    }
}

@Composable
private fun OnlineFontDetailDialog(
    font: OnlineFontItem,
    model: OnlineFontStoreViewModel,
    initialDark: Boolean,
    localMatch: FontItem?,
    busy: Boolean,
    downloading: Boolean,
    onDismiss: () -> Unit,
    onApply: () -> Unit,
    onImportOnly: () -> Unit,
) {
    val context = LocalContext.current
    val tokens = LocalZiyuPaletteTokens.current
    val scheme = MaterialTheme.colorScheme
    var darkMode by remember(font.id) { mutableStateOf(initialDark) }
    ZiyuAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ZiyuText(font.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (font.englishName.isNotBlank() && font.englishName != font.name) {
                    ZiyuText(font.englishName, color = tokens.textSecondary, fontSize = 12.sp)
                }
            }
        },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ZiyuSurface(
                    shape = RoundedCornerShape(16.dp),
                    color = scheme.primary.copy(alpha = .07f),
                ) {
                    OnlineFontSpecimenImage(
                        font = font,
                        model = model,
                        dark = darkMode,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1.6f),
                    )
                }
                val isTransparentV2 = font.preview.contains("/v2/") || font.previewDark.contains("/v2/")
                if (!isTransparentV2 && font.previewDark.isNotBlank() && font.preview.isNotBlank()) {
                    ZiyuSegmentedTabs(
                        labels = listOf("浅色样张", "深色样张"),
                        selectedIndex = if (darkMode) 1 else 0,
                        onSelected = { darkMode = it == 1 },
                    )
                }
                if (font.description.isNotBlank()) {
                    ZiyuText(font.description, color = tokens.textPrimary, fontSize = 13.sp, lineHeight = 20.sp)
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DetailMetaRow("作者", font.author.ifBlank { "开源社区" })
                    DetailMetaRow("开源协议", font.license)
                    DetailMetaRow("类型与字重", "${font.categoryLabel} · ${font.weightSummary}")
                    DetailMetaRow("版本与体积", "${font.version.ifBlank { "最新版" }} · ${formatBytes(font.size)}")
                    if (font.stars > 0) DetailMetaRow("GitHub Stars", formatStars(font.stars))
                }
                if (font.repo.isNotBlank()) {
                    ZiyuTextButton(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(font.repo)))
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        ZiyuIcon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        ZiyuText("查看开源仓库与许可证", fontSize = 13.sp)
                    }
                }
                ZiyuButton(
                    onClick = onApply,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    ZiyuText(
                        when {
                            downloading -> "正在下载…"
                            localMatch != null -> "直接应用"
                            else -> "一键应用"
                        },
                    )
                }
                if (localMatch == null) {
                    ZiyuOutlinedButton(
                        onClick = onImportOnly,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) { ZiyuText("仅导入字体库") }
                }
            }
        },
        confirmButton = { ZiyuTextButton(onClick = onDismiss) { ZiyuText("关闭") } },
    )
}

@Composable
private fun DetailMetaRow(label: String, value: String) {
    val tokens = LocalZiyuPaletteTokens.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        ZiyuText(label, color = tokens.textSecondary, fontSize = 12.sp)
        Spacer(Modifier.width(12.dp))
        ZiyuText(value, color = tokens.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun OnlineFontMirrorDialog(
    state: OnlineFontStoreUiState,
    onProbe: (OnlineFontMirrorMode, String) -> Unit,
    onSave: (OnlineFontMirrorMode, String) -> String?,
    onDismiss: () -> Unit,
) {
    val tokens = LocalZiyuPaletteTokens.current
    val scheme = MaterialTheme.colorScheme
    var selectedMode by remember(state.mirrorSettings) { mutableStateOf(state.mirrorSettings.mode) }
    var customPrefix by remember(state.mirrorSettings) { mutableStateOf(state.mirrorSettings.customPrefix) }
    var validationError by remember { mutableStateOf("") }

    ZiyuAlertDialog(
        onDismissRequest = onDismiss,
        title = { ZiyuText("GitHub 加速线路") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ZiyuText(
                    "国内网络访问 GitHub 较慢时可切换公共加速前缀，或填写自建 HTTPS 前缀。",
                    color = tokens.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
                OnlineFontMirrorMode.entries.forEach { mode ->
                    val selected = selectedMode == mode
                    ZiyuSurface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .selectable(
                                selected = selected,
                                role = Role.RadioButton,
                                onClick = {
                                    selectedMode = mode
                                    validationError = ""
                                },
                            ),
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) scheme.primaryContainer else scheme.surfaceContainerHigh,
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                ZiyuText(
                                    mode.label,
                                    color = if (selected) scheme.onPrimaryContainer else tokens.textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                if (mode.prefix.isNotBlank()) {
                                    ZiyuText(
                                        mode.prefix,
                                        color = if (selected) scheme.onPrimaryContainer.copy(alpha = 0.8f) else tokens.textSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (selected) {
                                ZiyuIcon(Icons.Rounded.Check, "已选", Modifier.size(18.dp), tint = scheme.primary)
                            }
                        }
                    }
                }
                if (selectedMode == OnlineFontMirrorMode.CUSTOM) {
                    ZiyuOutlinedTextField(
                        value = customPrefix,
                        onValueChange = { customPrefix = it; validationError = "" },
                        label = { ZiyuText("自定义 HTTPS 前缀") },
                        placeholder = { ZiyuText("例如 https://ghfast.top/") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (validationError.isNotBlank()) {
                    ZiyuText(validationError, color = scheme.error, fontSize = 12.sp)
                }
                state.routeProbe?.let { probe ->
                    ZiyuSurface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (probe.ok) scheme.primaryContainer else scheme.errorContainer,
                    ) {
                        ZiyuText(
                            if (probe.ok) "${probe.routeLabel} 可用（${probe.latencyMs} ms · ${probe.fontCount} 款字体）"
                            else "${probe.routeLabel} 测速失败：${probe.error}",
                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                            color = if (probe.ok) scheme.onPrimaryContainer else scheme.onErrorContainer,
                            fontSize = 12.sp,
                        )
                    }
                }
                ZiyuOutlinedButton(
                    onClick = { onProbe(selectedMode, customPrefix) },
                    enabled = !state.probingRoute,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ZiyuText(if (state.probingRoute) "正在测速…" else "测试当前线路")
                }
            }
        },
        confirmButton = {
            ZiyuTextButton(
                onClick = {
                    val err = onSave(selectedMode, customPrefix)
                    if (err == null) onDismiss() else validationError = err
                },
            ) { ZiyuText("保存") }
        },
        dismissButton = {
            ZiyuTextButton(onClick = onDismiss) { ZiyuText("取消") }
        },
    )
}

private fun findMatchingLocalFont(online: OnlineFontItem, localFonts: List<FontItem>): FontItem? {
    val candidates = setOf(
        online.name.trim().lowercase(Locale.ROOT),
        online.englishName.trim().lowercase(Locale.ROOT),
        online.id.trim().lowercase(Locale.ROOT),
    ).filter { it.isNotEmpty() }.toSet()
    return localFonts.firstOrNull { local ->
        local.valid && !local.combination && (
            local.name.trim().lowercase(Locale.ROOT) in candidates ||
                local.id.trim().lowercase(Locale.ROOT) in candidates
            )
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatStars(stars: Int): String = when {
    stars >= 1000 -> String.format(Locale.US, "%.1fk", stars / 1000.0)
    else -> stars.toString()
}
