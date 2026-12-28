package io.github.xgl34222220.ziyu.ui.library

import androidx.compose.runtime.Immutable
import io.github.xgl34222220.ziyu.FontItem
import io.github.xgl34222220.ziyu.ZiyuViewModel

internal enum class FontLibraryFilter(val label: String) {
    ALL("全部"),
    FAVORITE("收藏"),
    COMBINATION("组合"),
    VARIABLE("可变字体"),
    MULTI_WEIGHT("多字重"),
    CONFLICT("重复 / 冲突"),
    INVALID("需检查"),
}

internal enum class FontLibrarySort(val label: String) {
    ACTIVE_FIRST("使用优先"),
    FAVORITE_FIRST("收藏优先"),
    NAME("名称"),
    NEWEST("最近导入"),
}

@Immutable
internal data class FontLibraryUiState(
    val pageActive: Boolean = true,
    val indexReady: Boolean = false,
    val loading: Boolean = false,
    val operationBusy: Boolean = false,
    val deletionInProgress: Boolean = false,
    val pendingDeletionIds: Set<String> = emptySet(),
    val query: String = "",
    val error: String = "",
    val operationMessage: String = "",
    val activeFontId: String = "default",
    val activeFontPending: Boolean = false,
    val fonts: List<FontItem> = emptyList(),
    val allFonts: List<FontItem> = emptyList(),
    val totalCount: Int = 0,
    val validCount: Int = 0,
    val variableCount: Int = 0,
    val multiWeightCount: Int = 0,
    val visibleCount: Int = 0,
    val filter: FontLibraryFilter = FontLibraryFilter.ALL,
    val sort: FontLibrarySort = FontLibrarySort.ACTIVE_FIRST,
    val previewText: String = "",
    val failedApplyMessages: Map<String, String> = emptyMap(),
)

@Immutable
internal data class FontLibraryActions(
    val refresh: () -> Unit,
    val setQuery: (String) -> Unit,
    val apply: (FontItem) -> Unit,
    val delete: (FontItem) -> Unit,
    val deleteMany: (Set<String>) -> Unit = {},
    val restoreDefault: () -> Unit,
    val importSystemFonts: () -> Unit = {},
    val details: (FontItem) -> Unit = {},
    val openMenu: (FontItem) -> Unit = {},
    val setFilter: (FontLibraryFilter) -> Unit = {},
    val setSort: (FontLibrarySort) -> Unit = {},
    val preview: (FontItem) -> Unit = {},
    val onOnlineFontImported: (fontId: String, displayName: String, supportsCjk: Boolean, applyAfter: Boolean) -> Unit = { _, _, _, _ -> },
)

internal fun FontLibraryUiState.forDisplay(
    selectedFilter: FontLibraryFilter,
    selectedSort: FontLibrarySort,
    favoriteIds: Set<String> = emptySet(),
    issueIds: Set<String> = emptySet(),
): FontLibraryUiState {
    val filtered = fonts.filter { font ->
        when (selectedFilter) {
            FontLibraryFilter.ALL -> true
            FontLibraryFilter.FAVORITE -> font.id in favoriteIds
            FontLibraryFilter.COMBINATION -> font.valid && font.combination
            FontLibraryFilter.VARIABLE -> font.valid && font.variable
            FontLibraryFilter.MULTI_WEIGHT -> font.valid && !font.variable && font.weights.size >= 2
            FontLibraryFilter.CONFLICT -> font.id in issueIds
            FontLibraryFilter.INVALID -> !font.valid
        }
    }
    val sorted = when (selectedSort) {
        FontLibrarySort.ACTIVE_FIRST -> filtered.sortedWith(
            compareByDescending<FontItem> { it.id == activeFontId }
                .thenByDescending { it.id in favoriteIds }
                .thenBy { it.name.lowercase() }
                .thenBy { it.id },
        )
        FontLibrarySort.FAVORITE_FIRST -> filtered.sortedWith(
            compareByDescending<FontItem> { it.id in favoriteIds }
                .thenByDescending { it.id == activeFontId }
                .thenBy { it.name.lowercase() }
                .thenBy { it.id },
        )
        FontLibrarySort.NAME -> filtered.sortedWith(
            compareBy<FontItem> { it.name.lowercase() }
                .thenBy { it.id },
        )
        FontLibrarySort.NEWEST -> filtered.sortedWith(
            compareByDescending<FontItem> { it.date }
                .thenByDescending { it.id in favoriteIds }
                .thenBy { it.name.lowercase() }
                .thenBy { it.id },
        )
    }
    return copy(
        fonts = sorted,
        visibleCount = sorted.size,
        filter = selectedFilter,
        sort = selectedSort,
    )
}

internal fun ZiyuViewModel.toFontLibraryUiState(pageActive: Boolean = true): FontLibraryUiState {
    val allFonts = fonts.filterNot { it.id in pendingFontDeletionIds }
    val visibleFonts = filteredFonts.filterNot { it.id in pendingFontDeletionIds }
    val deletionNotice = fontTaskNotification?.takeIf { it.kind == "delete" && it.message == operationMessage }
    val failedSwitchMessage = snapshot.taskMessage.takeIf {
        snapshot.taskType == "switch" && snapshot.taskState == "failed" && it.isNotBlank()
    }.orEmpty()
    return FontLibraryUiState(
        pageActive = pageActive,
        indexReady = fontIndexKnown,
        loading = fontLoading || fontRefreshing,
        operationBusy = operationBusy || mixState.busy,
        deletionInProgress = fontDeletionInProgress,
        pendingDeletionIds = pendingFontDeletionIds,
        query = searchQuery,
        error = deletionNotice?.takeIf { it.state == "failed" }?.message
            ?: fontError.ifBlank { failedSwitchMessage },
        operationMessage = if (!fontDeletionInProgress && deletionNotice == null && failedSwitchMessage.isBlank()) operationMessage else "",
        activeFontId = snapshot.activeFont,
        activeFontPending = snapshot.rebootRequired || snapshot.fontEffectState == "pending-reboot",
        fonts = visibleFonts,
        allFonts = allFonts,
        totalCount = allFonts.size,
        validCount = allFonts.count { it.valid },
        variableCount = allFonts.count { it.variable },
        multiWeightCount = allFonts.count { !it.variable && it.weights.size >= 2 },
        visibleCount = visibleFonts.size,
        failedApplyMessages = failedFontApplications,
    )
}
