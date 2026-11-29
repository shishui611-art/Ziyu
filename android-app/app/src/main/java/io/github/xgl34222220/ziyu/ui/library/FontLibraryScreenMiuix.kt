package io.github.xgl34222220.ziyu.ui.library

import androidx.compose.runtime.Composable
import io.github.xgl34222220.ziyu.ui.appearance.UiStyle

@Composable
internal fun FontLibraryScreenMiuix(
    state: FontLibraryUiState,
    actions: FontLibraryActions,
    topActions: @Composable () -> Unit = {},
    libraryTab: Int = 0,
    onSelectLibraryTab: (Int) -> Unit = {},
) {
    FontLibraryPageContent(UiStyle.MIUIX, state, actions, topActions, libraryTab, onSelectLibraryTab)
}
