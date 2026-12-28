package io.github.xgl34222220.ziyu.ui.library

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.xgl34222220.ziyu.FontItem
import io.github.xgl34222220.ziyu.ui.appearance.UiStyle

@Composable
internal fun FontLibraryRoute(
    style: UiStyle,
    state: FontLibraryUiState,
    actions: FontLibraryActions,
    topActions: @Composable () -> Unit = {},
) {
    val context = LocalContext.current.applicationContext
    val previewPreferences = remember(context) { context.getSharedPreferences("font-preview-v1", Context.MODE_PRIVATE) }
    var customPreviewText by remember { mutableStateOf(previewPreferences.getString("text", "").orEmpty()) }
    val collectionStore = remember(context) { FontLibraryCollectionStore(context) }
    var collections by remember { mutableStateOf(collectionStore.load()) }
    var libraryTab by rememberSaveable { mutableIntStateOf(0) }
    val onlineStoreViewModel: OnlineFontStoreViewModel = viewModel(key = "ziyu-online-font-store")
    var filter by rememberSaveable { mutableStateOf(FontLibraryFilter.ALL) }
    var sort by rememberSaveable { mutableStateOf(FontLibrarySort.ACTIVE_FIRST) }
    var detailFont by remember { mutableStateOf<FontItem?>(null) }
    var previewFont by remember { mutableStateOf<FontItem?>(null) }
    val conflicts = remember(state.allFonts) { analyzeFontLibraryConflicts(state.allFonts) }
    val displayFonts = remember(state.fonts, state.activeFontId, filter, sort, collections.favoriteIds, conflicts) {
        state.forDisplay(filter, sort, collections.favoriteIds, conflicts.issueIds).fonts
    }
    val displayState = state.copy(
        fonts = displayFonts, visibleCount = displayFonts.size,
        filter = filter, sort = sort, previewText = customPreviewText,
    )
    LaunchedEffect(state.allFonts, state.loading, state.pendingDeletionIds, state.pageActive, state.indexReady) {
        if (!state.pageActive) {
            detailFont = null
            return@LaunchedEffect
        }
        customPreviewText = previewPreferences.getString("text", "").orEmpty()
        collections = collectionStore.load()
        if (!state.loading && state.indexReady) {
            val existing = state.allFonts.map { it.id }.toSet() + state.pendingDeletionIds
            val cleaned = FontLibraryCollections(
                favoriteIds = collections.favoriteIds.intersect(existing),
                tags = collections.tags.filterKeys { it in existing },
            )
            if (cleaned != collections) {
                collections = cleaned
                collectionStore.save(cleaned)
            }
        }
        if (detailFont?.id in state.pendingDeletionIds) detailFont = null
        if (previewFont?.id in state.pendingDeletionIds) previewFont = null
    }
    val displayActions = actions.copy(
        preview = { previewFont = it },
        details = { detailFont = it },
        openMenu = { detailFont = it },
        setFilter = { filter = it },
        setSort = { sort = it },
    )
    when (libraryTab) {
        1 -> EmojiFontLibraryContent(
            libraryTab = libraryTab,
            onSelectLibraryTab = { libraryTab = it },
        )
        2 -> OnlineFontStoreContent(
            model = onlineStoreViewModel,
            localFonts = state.allFonts,
            operationBusy = state.operationBusy,
            libraryTab = libraryTab,
            onSelectLibraryTab = { libraryTab = it },
            onApplyLocal = actions.apply,
            onImported = { imported, applyAfter ->
                actions.onOnlineFontImported(
                    imported.fontId,
                    imported.displayName,
                    imported.supportsCjk,
                    applyAfter,
                )
            },
        )
        else -> when (style) {
            UiStyle.MATERIAL -> FontLibraryScreenMaterial(displayState, displayActions, topActions, libraryTab) { libraryTab = it }
            UiStyle.MIUIX -> FontLibraryScreenMiuix(displayState, displayActions, topActions, libraryTab) { libraryTab = it }
            UiStyle.COUI -> FontLibraryScreenCoui(displayState, displayActions, topActions, libraryTab) { libraryTab = it }
        }
    }
    detailFont?.takeIf { state.pageActive }?.let { font ->
        FontDetailsDialogRoute(
            style = style,
            font = font,
            active = state.activeFontId == font.id,
            pending = state.activeFontPending,
            busy = state.operationBusy,
            customPreviewText = customPreviewText,
            applyFailedMessage = state.failedApplyMessages[font.id].orEmpty(),
            onGlyphPreview = { detailFont = null; previewFont = font },
            onDismiss = { detailFont = null },
            onApply = { detailFont = null; actions.apply(font) },
            onDelete = { detailFont = null; actions.delete(font) },
        )
    }
    previewFont?.let { font ->
        FontGlyphPreviewSheet(font = font, onDismiss = { previewFont = null })
    }
}
