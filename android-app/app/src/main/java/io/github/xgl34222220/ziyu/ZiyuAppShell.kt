package io.github.xgl34222220.ziyu

import android.os.Build
import io.github.xgl34222220.ziyu.ui.navigation.rememberPredictiveBack
import io.github.xgl34222220.ziyu.ui.navigation.predictiveBackMotion
import io.github.xgl34222220.ziyu.ui.navigation.predictiveBackPreviewMotion
import io.github.xgl34222220.ziyu.ui.navigation.backDestinationPreview
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import io.github.xgl34222220.ziyu.ui.theme.ZiyuMotionTokens
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import android.graphics.ImageDecoder
import io.github.xgl34222220.ziyu.ui.appearance.BottomBarIconSlot
import io.github.xgl34222220.ziyu.ui.appearance.DynamicWallpaperBackground
import io.github.xgl34222220.ziyu.ui.appearance.ThemeTrialManager
import io.github.xgl34222220.ziyu.ui.appearance.backgroundScrimColor
import io.github.xgl34222220.ziyu.ui.design.ZiyuTextButton
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.ListAlt
import androidx.compose.material.icons.rounded.Settings
import io.github.xgl34222220.ziyu.ui.design.ZiyuIcon as Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar as MaterialNavigationBar
import androidx.compose.material3.NavigationBarItem as MaterialNavigationBarItem
import io.github.xgl34222220.ziyu.ui.design.ZiyuSurface as Surface
import io.github.xgl34222220.ziyu.ui.design.ZiyuText as Text
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.xgl34222220.ziyu.ui.settings.SystemCenterViewModel
import io.github.xgl34222220.ziyu.ui.settings.ModuleUpdateDialogRoute
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.xgl34222220.ziyu.ui.appearance.themeText
import io.github.xgl34222220.ziyu.ui.appearance.AppearanceSettings
import io.github.xgl34222220.ziyu.ui.appearance.AppearanceViewModel
import io.github.xgl34222220.ziyu.ui.appearance.UiStyle
import io.github.suqi8.coui.kmp.basic.NavigationBar as CouiNavigationBar
import io.github.suqi8.coui.kmp.basic.NavigationBarItem as CouiNavigationBarItem
import top.yukonga.miuix.kmp.basic.NavigationBar as MiuixNavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem as MiuixNavigationBarItem
import top.yukonga.miuix.kmp.theme.MiuixTheme
import io.github.suqi8.coui.kmp.theme.COUITheme
import io.github.xgl34222220.ziyu.ui.dialogs.FontActionDialogRoute
import io.github.xgl34222220.ziyu.ui.dialogs.FontActionKind
import io.github.xgl34222220.ziyu.ui.dialogs.FontPickerDialogRoute
import io.github.xgl34222220.ziyu.ui.font.fontNormalizedWeight
import io.github.xgl34222220.ziyu.ui.font.selectedFontId
import io.github.xgl34222220.ziyu.ui.home.HomeActions
import io.github.xgl34222220.ziyu.ui.home.HomeRoute
import io.github.xgl34222220.ziyu.ui.home.toHomeUiState
import io.github.xgl34222220.ziyu.ui.library.FontLibraryActions
import io.github.xgl34222220.ziyu.ui.library.FontLibraryRoute
import io.github.xgl34222220.ziyu.ui.library.FontLibraryTools
import io.github.xgl34222220.ziyu.ui.library.toFontLibraryUiState
import io.github.xgl34222220.ziyu.ui.logs.LogsActions
import io.github.xgl34222220.ziyu.ui.logs.LogsRoute
import io.github.xgl34222220.ziyu.ui.logs.toLogsUiState
import io.github.xgl34222220.ziyu.ui.navigation.kernelsu.FloatingBottomBar
import io.github.xgl34222220.ziyu.ui.navigation.kernelsu.FloatingBottomBarItem
import io.github.xgl34222220.ziyu.ui.settings.AppearanceActions
import io.github.xgl34222220.ziyu.ui.settings.AppearanceSettingsRoute
import io.github.xgl34222220.ziyu.ui.settings.SettingsSection
import io.github.xgl34222220.ziyu.ui.studio.FontStudioActions
import io.github.xgl34222220.ziyu.ui.studio.FontStudioRoute
import io.github.xgl34222220.ziyu.ui.studio.toFontStudioUiState
import io.github.xgl34222220.ziyu.ui.theme.LocalDockContentPadding
import io.github.xgl34222220.ziyu.ui.theme.LocalZiyuPaletteTokens
import io.github.xgl34222220.ziyu.ui.theme.LocalZiyuThemeTokens
import io.github.xgl34222220.ziyu.ui.theme.ZiyuTheme
import io.github.xgl34222220.ziyu.ui.theme.ZiyuGlassDockSurface
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt

internal enum class AppPage(
    val label: String,
    val icon: ImageVector,
    val dockOpticalScale: Float = 1f,
) {
    Home("首页", Icons.Rounded.Home, .94f),
    Library("字体库", Icons.Rounded.ListAlt, 1.00f),
    Studio("组合", Icons.Rounded.Layers, .96f),
    Logs("任务", Icons.Rounded.Description, .96f),
    Settings("设置", Icons.Rounded.Settings, .94f),
}

private val dockPages = listOf(
    AppPage.Home,
    AppPage.Library,
    AppPage.Studio,
    AppPage.Settings,
)

@Composable
internal fun ZiyuAppShell(
    viewModel: ZiyuViewModel,
    features: Alpha15FeatureViewModel,
    appearanceViewModel: AppearanceViewModel,
) {
    val systemCenter: SystemCenterViewModel = viewModel()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, systemCenter) {
        val lifecycle = lifecycleOwner.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) systemCenter.enterApp()
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) systemCenter.enterApp()
        onDispose { lifecycle.removeObserver(observer) }
    }
    val appearance by appearanceViewModel.settings.collectAsStateWithLifecycle()
    var page by rememberSaveable { mutableStateOf(AppPage.Home) }
    var navigationHistory by rememberSaveable { mutableStateOf(listOf(AppPage.Home)) }
    var settingsDetailVisible by rememberSaveable { mutableStateOf(false) }
    var requestedSettingsSection by rememberSaveable { mutableStateOf<SettingsSection?>(null) }
    var logsReturnPage by rememberSaveable { mutableStateOf(AppPage.Home) }
    var pendingApply by remember { mutableStateOf<FontItem?>(null) }
    var pendingDelete by remember { mutableStateOf<FontItem?>(null) }
    var restoreDefault by remember { mutableStateOf(false) }
    var pickerSlot by remember { mutableStateOf<MixSlot?>(null) }

    fun navigate(destination: AppPage) {
        if (destination == page) return
        val current = navigationHistory.let { if (it.lastOrNull() == page) it else listOf(AppPage.Home, page).distinct() }
        val existing = current.indexOf(destination)
        navigationHistory = if (existing >= 0) current.take(existing + 1) else current + destination
        page = destination
    }

    fun returnToPreviousPage() {
        val destination = navigationHistory.dropLast(1).lastOrNull()
            ?: if (page == AppPage.Logs) logsReturnPage else AppPage.Home
        navigationHistory = navigationHistory.dropLast(1).ifEmpty { listOf(destination) }
        page = destination
    }

    LaunchedEffect(lifecycleOwner, viewModel) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.refresh()
            launch { viewModel.checkRomOnForeground() }
            snapshotFlow { viewModel.snapshot.awaitingBootVerification }.collectLatest { pending ->
                if (pending) {
                    // Stay read-only and stop on success, failure, background,
                    // a new apply request, or the bounded verification window.
                    withTimeoutOrNull(120_000L) {
                        while (viewModel.snapshot.awaitingBootVerification) {
                            delay(5_000L)
                            viewModel.refreshFontRuntime()
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(page) {
        when (page) {
            // Returning from the font library or studio should show the font
            // that was just applied without waiting for a manual refresh.
            AppPage.Home -> viewModel.refreshFontRuntime()
            AppPage.Library -> viewModel.ensureFonts()
            AppPage.Studio -> {
                viewModel.ensureFonts()
                viewModel.refreshMixConfig()
            }
            AppPage.Logs -> viewModel.refreshLogs()
            AppPage.Settings -> Unit
        }
    }
    LaunchedEffect(page) {
        if (page != AppPage.Settings) settingsDetailVisible = false
    }

    val homeActions = remember(viewModel, features) {
        HomeActions(
            refresh = {
                viewModel.refresh()
            },
            openFontLibrary = { navigate(AppPage.Library) },
            openFontStudio = { navigate(AppPage.Studio) },
            openLogs = {
                logsReturnPage = AppPage.Home
                navigate(AppPage.Logs)
            },
            openSettings = { navigate(AppPage.Settings) },
            openBootSafety = {
                requestedSettingsSection = SettingsSection.BOOT_SAFETY
                navigate(AppPage.Settings)
            },
            restoreDefault = { restoreDefault = true },
            reboot = viewModel::rebootDevice,
            restart = viewModel::chooseRestart,
            mountSettings = viewModel::loadMountPreferences,
            setMountBackend = viewModel::setMountPreference,
            dismissMountBackendRebootPrompt = viewModel::dismissMountBackendRebootPrompt,
            cancelMountChange = viewModel::cancelMountPreference,
            undoApply = viewModel::undoFontApplication,
            cancelTask = viewModel::cancelCurrentTask,
            loadTypography = viewModel::loadDisplayTypography,
            refreshTypography = viewModel::refreshDisplayTypography,
            applyDensity = viewModel::applyDisplayDensity,
        )
    }
    val libraryActions = remember(viewModel) {
        FontLibraryActions(
            refresh = { viewModel.refreshFonts(force = true) },
            setQuery = viewModel::setSearchQuery,
            apply = {
                pendingApply = it
                viewModel.prewarmFont(it.id)
            },
            delete = { pendingDelete = it },
            deleteMany = viewModel::deleteFonts,
            restoreDefault = { restoreDefault = true },
            importSystemFonts = viewModel::importSystemFonts,
            onOnlineFontImported = { fontId, displayName, supportsCjk, applyAfter ->
                viewModel.handleOnlineFontImported(fontId, displayName, supportsCjk) { item ->
                    if (applyAfter) {
                        pendingApply = item
                        viewModel.prewarmFont(item.id)
                    }
                }
            },
        )
    }
    val studioActions = remember(viewModel, features) {
        FontStudioActions(
            refresh = viewModel::refreshMixConfig,
            pickSlot = { pickerSlot = it },
            updateFont = viewModel::updateMixFont,
            updateWeight = viewModel::updateMixWeight,
            updateAxis = viewModel::updateMixAxis,
            updateTune = viewModel::updateMixTune,
            setMultiWeightEnabled = viewModel::setMixMultiWeightEnabled,
            toggleTargetWeight = viewModel::toggleMixTargetWeight,
            setTargetWeights = viewModel::setMixTargetWeights,
            updateWeightOffsets = viewModel::setMixWeightOffsets,
            setPreviewWeight = viewModel::setMixPreviewWeight,
            applyProfile = viewModel::applyMixProfile,
            inspectCoverage = features::inspectCoverage,
            startMix = viewModel::startMix,
            applyDirect = { id ->
                val target = viewModel.fonts.firstOrNull { it.id == id && it.valid }
                // A just-published combination can precede the library refresh.
                // It still needs the same comparison/confirmation entry point.
                pendingApply = target ?: FontItem(id, id, "TTF", "", "", false, true, "", listOf("regular"))
            },
            cancel = viewModel::cancelCurrentTask,
        )
    }
    val logsActions = remember(viewModel) { LogsActions(refresh = viewModel::refreshLogs, cancelTask = viewModel::cancelTask, undoApply = viewModel::undoFontApplication, markViewed = viewModel::markLogsViewed, clearLogs = viewModel::clearLogs, ignoreWarnings = viewModel::ignoreCurrentWarnings) }
    val appearanceActions = remember(appearanceViewModel) {
        AppearanceActions(
            setUiStyle = appearanceViewModel::setUiStyle,
            setThemeMode = appearanceViewModel::setThemeMode,
            setSeedArgb = appearanceViewModel::setSeedArgb,
            setKolorStyle = appearanceViewModel::setKolorStyle,
            setColorStandard = appearanceViewModel::setColorStandard,
            setMonetEnabled = appearanceViewModel::setMonetEnabled,
            setAmoledBlack = appearanceViewModel::setAmoledBlack,
            setBlurEnabled = appearanceViewModel::setBlurEnabled,
            setGlassEnabled = appearanceViewModel::setGlassEnabled,
            setFloatingDock = appearanceViewModel::setFloatingDock,
            setHighRefreshRate = appearanceViewModel::setHighRefreshRate,
            setBackgroundPath = appearanceViewModel::setBackgroundPath,
            setThemeDisplay = appearanceViewModel::setThemeDisplay,
            setPredictiveBack = appearanceViewModel::setPredictiveBack,
            setCardTransparency = appearanceViewModel::setCardTransparency,
            setAppearanceOverrides = appearanceViewModel::setAppearanceOverrides,
            setBackgroundEffects = appearanceViewModel::setBackgroundEffects,
            setAppIcon = appearanceViewModel::setAppIcon,
            setBottomBarIcons = appearanceViewModel::setBottomBarIcons,
            setDynamicWallpaper = appearanceViewModel::setDynamicWallpaper,
            setDynamicHomeCard = appearanceViewModel::setDynamicHomeCard,
            resetTheme = appearanceViewModel::resetTheme,
        )
    }
    val homeLibraryCount by remember(viewModel) { derivedStateOf {
        if(viewModel.fontIndexKnown) viewModel.fonts.asSequence()
            .filter {it.id.isNotBlank() && it.id != "default" && it.id !in viewModel.pendingFontDeletionIds}
            .distinctBy {it.id}.count() else null
    } }
    val validFonts = remember(viewModel.fonts) { viewModel.fonts.filter { it.valid } }

    ZiyuTheme(appearance) {
        val showDock = page != AppPage.Logs && !(page == AppPage.Settings && settingsDetailVisible)
        val quickReturnEnabled = appearance.uiStyle == UiStyle.MIUIX && appearance.floatingDock &&
            showDock &&
            page in listOf(AppPage.Library, AppPage.Studio, AppPage.Settings)
        var dockHiddenByScroll by remember(page) { mutableStateOf(false) }
        var dockScrollAccumulator by remember(page) { mutableFloatStateOf(0f) }
        val density = LocalDensity.current
        val pagerState = rememberPagerState(
            initialPage = dockPages.indexOf(if (page == AppPage.Logs) logsReturnPage else page).coerceAtLeast(0),
            pageCount = { dockPages.size },
        )
        var programmaticPageTarget by remember { mutableStateOf<Int?>(null) }
        val previousPage = navigationHistory.dropLast(1).lastOrNull()
            ?: if (page == AppPage.Logs) logsReturnPage else AppPage.Home
        var gestureDestination by remember { mutableStateOf<AppPage?>(null) }
        val rootBack = rememberPredictiveBack(
            page != AppPage.Home && !(page == AppPage.Settings && settingsDetailVisible), appearance.predictiveBack,
        ) { gesture ->
            val destination = previousPage
            gestureDestination = destination
            if (gesture) {
                val target = dockPages.indexOf(destination)
                if (target >= 0) {
                    programmaticPageTarget = target
                    // Apply with the next layout, rather than forcing a full
                    // pager remeasure inside the predictive commit callback.
                    pagerState.requestScrollToPage(target)
                }
            }
            returnToPreviousPage()
        }
        LaunchedEffect(page, pagerState, rootBack.active) {
            val target = dockPages.indexOf(page)
            if (!rootBack.active && target >= 0) {
                if (pagerState.settledPage != target || pagerState.currentPage != target ||
                    kotlin.math.abs(pagerState.currentPageOffsetFraction) > .001f) {
                    programmaticPageTarget = target
                    try {
                        pagerState.animateScrollToPage(
                            target,
                            animationSpec = tween(ZiyuMotionTokens.Emphasized, easing = FastOutSlowInEasing),
                        )
                    } finally {
                        programmaticPageTarget = null
                    }
                } else if (programmaticPageTarget == target) {
                    programmaticPageTarget = null
                }
            }
        }
        LaunchedEffect(pagerState) {
            snapshotFlow {
                if (!rootBack.active && programmaticPageTarget == null && !pagerState.isScrollInProgress &&
                    kotlin.math.abs(pagerState.currentPageOffsetFraction) <= .001f) pagerState.settledPage else null
            }
                .distinctUntilChanged()
                .collect { index ->
                    if (index != null && page != AppPage.Logs) {
                        val selected = dockPages[index]
                        if (page != selected) navigate(selected)
                    }
                }
        }
        val dockHideThresholdPx = with(density) { 34.dp.toPx() }
        val dockShowThresholdPx = with(density) { 20.dp.toPx() }
        val dockScrollConnection = remember(page, quickReturnEnabled, dockHideThresholdPx, dockShowThresholdPx) {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    if (!quickReturnEnabled) return Offset.Zero
                    when {
                        available.y < -1f -> {
                            if (dockScrollAccumulator < 0f) dockScrollAccumulator = 0f
                            dockScrollAccumulator += -available.y
                            if (dockScrollAccumulator >= dockHideThresholdPx) {
                                dockHiddenByScroll = true
                                dockScrollAccumulator = 0f
                            }
                        }
                        available.y > 1f -> {
                            if (dockScrollAccumulator > 0f) dockScrollAccumulator = 0f
                            dockScrollAccumulator -= available.y
                            if (-dockScrollAccumulator >= dockShowThresholdPx) {
                                dockHiddenByScroll = false
                                dockScrollAccumulator = 0f
                            }
                        }
                    }
                    return Offset.Zero
                }
            }
        }
        LaunchedEffect(quickReturnEnabled, showDock) {
            if (!quickReturnEnabled || !showDock) {
                dockHiddenByScroll = false
                dockScrollAccumulator = 0f
            }
        }
        val dockActuallyVisible = showDock && !dockHiddenByScroll
        val dockVisibility = remember { MutableTransitionState(dockActuallyVisible) }
        dockVisibility.targetState = dockActuallyVisible
        val liquidGlassSupported = appearance.floatingDock && appearance.glassEnabled &&
            (dockVisibility.currentState || dockVisibility.targetState) && Build.VERSION.SDK_INT >= 33 &&
            isRuntimeShaderSupported()
        var dynamicFailed by remember(appearance.dynamicWallpaperPath) { mutableStateOf(false) }
        val dynamicActive = appearance.dynamicWallpaperPath.isNotBlank() && !dynamicFailed
        val dynamicFrame = remember { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(appearance.dynamicWallpaperPath, dynamicActive, liquidGlassSupported) {
            if (!dynamicActive || !liquidGlassSupported) dynamicFrame.value = null
        }
        val currentBackgroundColor = MaterialTheme.colorScheme.background
        val dynamicScrimState = rememberUpdatedState(
            if (dynamicActive) backgroundScrimColor(appearance, currentBackgroundColor) else Color.Transparent,
        )
        val dynamicActiveState = rememberUpdatedState(dynamicActive)
        val liquidBackdrop = rememberLayerBackdrop {
            if (dynamicActiveState.value) {
                val frame = dynamicFrame.value
                val w = size.width.roundToInt()
                val h = size.height.roundToInt()
                if (frame != null && w > 0 && h > 0) {
                    drawImage(image = frame, dstSize = IntSize(w, h))
                    val scrim = dynamicScrimState.value
                    if (scrim.alpha > 0f) drawRect(scrim)
                }
            }
            drawContent()
        }
        val customBottomIcons = rememberBottomBarIconBitmaps(appearance.bottomBarIcons)
        val navigationBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        // Every primary page owns its scrollable bottom clearance. Keep one inset source so
        // switching glass, floating, gesture and three-button modes never stacks blank space.
        val dockClearance = 0.dp
        val dockPaddingTarget = if (showDock) {
            navigationBottom + when {
                dockHiddenByScroll -> 28.dp
                appearance.uiStyle == UiStyle.MATERIAL -> 80.dp + if (appearance.floatingDock) LocalZiyuThemeTokens.current.layout.dockBottomGap else 0.dp
                appearance.floatingDock -> 72.dp
                else -> 56.dp
            }
        } else 0.dp
        val dockContentPadding by animateDpAsState(
            targetValue = dockPaddingTarget,
            animationSpec = tween(180, easing = FastOutSlowInEasing),
            label = "dockContentPadding",
        )
        val contentModifier = Modifier
            .fillMaxSize()
            .then(if (quickReturnEnabled) Modifier.nestedScroll(dockScrollConnection) else Modifier)

        // Page state belongs to a stable scene slot, never to a movable pager item.
        val pageContent: @Composable (AppPage) -> Unit = { visiblePage ->
            when (visiblePage) {
                AppPage.Home -> Box(
                    modifier = Modifier.fillMaxSize().padding(bottom = dockClearance),
                ) {
                    CompositionLocalProvider(LocalDockContentPadding provides dockContentPadding) {
                        HomeRoute(
                            style = appearance.uiStyle,
                            state = viewModel.snapshot.toHomeUiState().copy(
                                mountPreferences = viewModel.mountPreferences,
                                mountPreferencePending = viewModel.mountPreferencePending,
                                mountBackendPreference = viewModel.mountBackendPreference,
                                mountBackendRebootPrompt = viewModel.mountBackendRebootPrompt,
                                mountPreferenceSaving = viewModel.mountPreferenceSaving,
                                mountPreferenceLoaded = viewModel.mountPreferenceLoaded,
                                undoAvailable = viewModel.undoAvailable,
                                taskRunning = viewModel.operationBusy || viewModel.mixState.busy ||
                                    viewModel.snapshot.taskState in setOf("queued", "running"),
                                currentFontRevision = viewModel.fonts.firstOrNull { it.id == viewModel.snapshot.activeFont }?.sourceRevision.orEmpty(),
                                libraryCount = homeLibraryCount,
                                libraryCountStale = !viewModel.fontIndexCurrent || !viewModel.snapshot.rootGranted || !viewModel.snapshot.installed,
                                libraryCountLoading = !viewModel.fontCacheReady || viewModel.fontLoading || viewModel.fontRefreshing,
                                typographyVisible = true,
                                typography = viewModel.displayTypography,
                                romCheckMessage = viewModel.romCheckMessage,
                            ),
                            actions = homeActions,
                        )
                    }
                }
                AppPage.Library -> Box(
                    modifier = Modifier.fillMaxSize().padding(bottom = dockClearance),
                ) {
                    CompositionLocalProvider(LocalDockContentPadding provides dockContentPadding) {
                        FontLibraryRoute(
                            style = appearance.uiStyle,
                            state = viewModel.toFontLibraryUiState(pageActive = page == AppPage.Library),
                            actions = libraryActions,
                            topActions = {
                                NativeImportOverlay(
                                    viewModel = viewModel,
                                    style = appearance.uiStyle,
                                    modifier = Modifier.fillMaxWidth(),
                                    embedded = true,
                                    active = page == AppPage.Library,
                                )
                            },
                        )
                    }
                }
                AppPage.Studio -> Box(
                    modifier = Modifier.fillMaxSize().padding(bottom = dockClearance),
                ) {
                    CompositionLocalProvider(LocalDockContentPadding provides dockContentPadding) {
                        FontStudioRoute(
                            style = appearance.uiStyle,
                            state = viewModel.toFontStudioUiState(features),
                            actions = studioActions,
                        )
                    }
                }
                AppPage.Logs -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (appearance.uiStyle == UiStyle.MIUIX) {
                                    Modifier
                                        .background(LocalZiyuPaletteTokens.current.pageBackground)
                                } else {
                                    Modifier
                                },
                            )
                            .padding(bottom = dockClearance),
                    ) {
                        CompositionLocalProvider(LocalDockContentPadding provides dockContentPadding) {
                            LogsRoute(
                                style = appearance.uiStyle,
                                state = viewModel.toLogsUiState(),
                                actions = logsActions,
                                onBack = { returnToPreviousPage() },
                            )
                        }
                    }
                }
                AppPage.Settings -> Box(
                    modifier = Modifier.fillMaxSize().padding(bottom = dockClearance),
                ) {
                    CompositionLocalProvider(LocalDockContentPadding provides dockContentPadding) {
                        AppearanceSettingsRoute(
                            settings = appearance,
                            currentFontLabel = viewModel.snapshot.effectiveLabel,
                            fonts = viewModel.fonts,
                            currentFontId = viewModel.snapshot.activeFont,
                            fontBusy = viewModel.operationBusy || viewModel.mixState.busy,
                            fontLoading = viewModel.fontLoading,
                            onLoadFonts = { viewModel.ensureFonts() },
                            active = page == AppPage.Settings,
                            actions = appearanceActions,
                            onOpenTasks = {
                                logsReturnPage = AppPage.Settings
                                navigate(AppPage.Logs)
                            },
                            onDetailChanged = { settingsDetailVisible = it },
                            requestedSection = requestedSettingsSection,
                            onSectionOpened = { requestedSettingsSection = null },
                            otaRecoveryRequired = viewModel.snapshot.otaRecoveryRequired,
                            onTemporaryRootChanged = viewModel::setTemporaryRootModeCached,
                            onOpenFontLibrary = { navigate(AppPage.Library) },
                            fontLibraryTools = {
                                FontLibraryTools(
                                    style = appearance.uiStyle,
                                    state = viewModel.toFontLibraryUiState(pageActive = page == AppPage.Settings),
                                    actions = libraryActions,
                                    fileTools = {
                                        NativeImportOverlay(
                                            viewModel = viewModel,
                                            style = appearance.uiStyle,
                                            filePreview = true,
                                            active = page == AppPage.Settings,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text("分析已导入字体", modifier = Modifier.weight(1f))
                                            FontMetadataInspector(viewModel, appearance.uiStyle)
                                        }
                                    },
                                )
                            },
                        )
                    }
                }
            }
        }
        val pageStateHolder = rememberSaveableStateHolder()
        val previewDestination = if (rootBack.committing) gestureDestination ?: previousPage else previousPage
        val pagerAtCurrentRoute = page == AppPage.Logs ||
            (!pagerState.isScrollInProgress && pagerState.currentPage == dockPages.indexOf(page) &&
                kotlin.math.abs(pagerState.currentPageOffsetFraction) <= .001f)
        val prepareRootPreview = appearance.predictiveBack && Build.VERSION.SDK_INT >= 34 &&
            (page != AppPage.Home && !(page == AppPage.Settings && settingsDetailVisible) || rootBack.active) &&
            (pagerAtCurrentRoute || rootBack.active)

        val pagerFling = PagerDefaults.flingBehavior(
            state = pagerState,
            snapAnimationSpec = tween(ZiyuMotionTokens.Normal, easing = FastOutSlowInEasing),
        )
        val layoutDirection = LocalLayoutDirection.current
        val scenePages by remember(pagerState, page, prepareRootPreview, previewDestination) {
            derivedStateOf {
                buildSet {
                    if (page == AppPage.Logs) add(AppPage.Logs) else {
                        // A bounded adjacent window keeps page setup off the drag frame.
                        for (index in (pagerState.currentPage - 1)..(pagerState.currentPage + 1)) {
                            dockPages.getOrNull(index)?.let { add(it) }
                        }
                    }
                    if (prepareRootPreview) {
                        add(previewDestination)
                        // Prepare the destination's bounded pager window before
                        // the gesture, so commit does not introduce new scenes.
                        val destinationIndex = dockPages.indexOf(previewDestination)
                        if (destinationIndex >= 0) {
                            for (index in (destinationIndex - 1)..(destinationIndex + 1)) {
                                dockPages.getOrNull(index)?.let { add(it) }
                            }
                        }
                    }
                }
            }
        }

        val contentViewConfiguration = LocalViewConfiguration.current
        val pagerGestureEnabled = page != AppPage.Logs && !settingsDetailVisible && !rootBack.active
        val verticalGestureYieldsPager = remember(pagerState) { mutableStateOf(false) }
        val pagerViewConfiguration = remember(contentViewConfiguration) {
            object : ViewConfiguration by contentViewConfiguration {
                override val touchSlop = contentViewConfiguration.touchSlop * 2f
            }
        }
        Box(Modifier.fillMaxSize()) {
            // Live dynamic wallpaper stays strictly outside layerBackdrop so vendor WebViews
            // are never captured into a GraphicsLayer; low-res frame snapshots feed the glass dock.
            if (dynamicActive) {
                Box(Modifier.fillMaxSize().background(currentBackgroundColor)) {
                    DynamicWallpaperBackground(
                        path = appearance.dynamicWallpaperPath,
                        muted = appearance.dynamicWallpaperMuted,
                        transform = appearance.dynamicWallpaperTransform,
                        fps = appearance.dynamicWallpaperFps,
                        speed = appearance.dynamicWallpaperSpeed,
                        blurPercent = appearance.backgroundBlur,
                        modifier = Modifier.fillMaxSize(),
                        onError = { dynamicFailed = true },
                        onFrameSnapshot = if (liquidGlassSupported) { bmp ->
                            dynamicFrame.value = bmp.asImageBitmap()
                        } else null,
                    )
                    Box(Modifier.fillMaxSize().background(dynamicScrimState.value))
                }
            }
            // Stable coordinates and an opaque base keep glass sampling valid while
            // either page moves. The dock is outside its own backdrop recording.
            // Only the parent horizontal pager needs a more deliberate drag.
            // Child lists/sliders keep the system threshold and get first claim
            // on vertical or control gestures, preserving fling and RTL behavior.
            CompositionLocalProvider(LocalViewConfiguration provides pagerViewConfiguration) {
            Box(contentModifier
                .then(
                    if (liquidGlassSupported) {
                        Modifier
                            .drawWithContent {
                                if (dynamicActive) {
                                    dynamicFrame.value
                                    dynamicScrimState.value
                                }
                                drawContent()
                            }
                            .layerBackdrop(liquidBackdrop)
                    } else Modifier,
                )
                .background(LocalZiyuPaletteTokens.current.pageBackground)
                .clipToBounds()
                .pointerInput(pagerGestureEnabled, contentViewConfiguration.touchSlop) {
                    if (!pagerGestureEnabled) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                val delta = change.position - down.position
                                val dx = kotlin.math.abs(delta.x)
                                val dy = kotlin.math.abs(delta.y)
                                // Once a gesture has moved vertically, require a clear horizontal
                                // lead before the parent pager is allowed to claim it. This leaves
                                // the event unconsumed so the page's own vertical list can scroll.
                                if (dy >= contentViewConfiguration.touchSlop && dy >= dx * .75f) {
                                    verticalGestureYieldsPager.value = true
                                }
                            }
                        } finally {
                            verticalGestureYieldsPager.value = false
                        }
                    }
                }
                .scrollable(
                    state = pagerState,
                    orientation = Orientation.Horizontal,
                    enabled = pagerGestureEnabled && !verticalGestureYieldsPager.value,
                    reverseDirection = layoutDirection == LayoutDirection.Ltr,
                    flingBehavior = pagerFling,
                )) {
                CompositionLocalProvider(LocalViewConfiguration provides contentViewConfiguration) {
                // Pager supplies measurement, scroll position and the existing snap
                // physics only. Stateful pages are composed once, in fixed keyed slots
                // below, outside its asynchronously retained lazy subcompositions.
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize().clearAndSetSemantics { },
                    userScrollEnabled = false,
                    key = { dockPages[it] },
                ) { Box(Modifier.fillMaxSize()) }

                for (destination in AppPage.entries) key(destination) {
                    if (destination in scenePages) {
                        val preview = prepareRootPreview && destination == previewDestination
                        val index = dockPages.indexOf(destination)
                        val motion = if (preview) Modifier.predictiveBackPreviewMotion(rootBack) else {
                            Modifier.predictiveBackMotion(rootBack).graphicsLayer {
                                // Adjacent pager scenes are warm, but must not
                                // slide over the actual history destination.
                                alpha = if (rootBack.active && destination != page) 0f else 1f
                                if (destination != AppPage.Logs) {
                                    val position = pagerState.currentPage + pagerState.currentPageOffsetFraction
                                    val direction = if (layoutDirection == LayoutDirection.Ltr) 1f else -1f
                                    translationX = direction * (index - position) * size.width
                                }
                            }
                        }
                        Box(Modifier.fillMaxSize()
                            .zIndex(if (preview) 0f else 1f)
                            .then(motion)
                            .background(LocalZiyuPaletteTokens.current.pageBackground)
                            .then(if (preview) Modifier.backDestinationPreview() else Modifier)) {
                            // Paint the full window first; only controls consume safe insets.
                            AppBackdrop(dynamicWallpaperActive = dynamicActive)
                            Box(Modifier.fillMaxSize().windowInsetsPadding(
                                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                            )) {
                                pageStateHolder.SaveableStateProvider(destination) { pageContent(destination) }
                            }
                        }
                    }
                }
                }
            }
            }

            // The settled route is committed after the swipe. targetPage changes while the
            // finger is still moving, so the dock can follow the pager immediately.
            val dockPage = when {
                page == AppPage.Logs -> logsReturnPage
                pagerState.isScrollInProgress -> dockPages[pagerState.targetPage]
                else -> page
            }
            val trialActive by ThemeTrialManager.active.collectAsStateWithLifecycle()
            Column(
                modifier = Modifier.align(Alignment.BottomCenter),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (trialActive) {
                    ThemeTrialFloatingPill(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
                AnimatedVisibility(
                    visibleState = dockVisibility,
                    enter = fadeIn(tween(180)) + slideInVertically(tween(210, easing = FastOutSlowInEasing)) { it / 2 },
                    exit = fadeOut(tween(150)) + slideOutVertically(tween(190, easing = FastOutSlowInEasing)) { it },
                ) {
                    when (appearance.uiStyle) {
                        UiStyle.MATERIAL -> MaterialAppDock(
                            current = dockPage,
                            onSelect = { navigate(it) },
                            appearance = appearance,
                            backdrop = liquidBackdrop,
                            customIcons = customBottomIcons,
                        )
                        UiStyle.MIUIX -> MiuixAppDock(
                            current = dockPage,
                            onSelect = { navigate(it) },
                            appearance = appearance,
                            backdrop = liquidBackdrop,
                            customIcons = customBottomIcons,
                        )
                        UiStyle.COUI -> CouiAppDock(
                            current = dockPage,
                            onSelect = { navigate(it) },
                            appearance = appearance,
                            backdrop = liquidBackdrop,
                            customIcons = customBottomIcons,
                        )
                    }
                }
            }

        }

        ModuleUpdateDialogRoute(systemCenter, viewModel.operationBusy || viewModel.mixState.busy, viewModel::rebootDevice)
        CombinationResultDialogs(viewModel)

        pendingApply?.let { font ->
            FontActionDialogRoute(
                style = appearance.uiStyle,
                kind = FontActionKind.APPLY,
                message = if (font.supportsCjk) {
                    "直接应用「${font.name}」。完成后显示挂载结果，以及系统字体缓存是否需要重启刷新。"
                } else {
                    "「${font.name}」不包含完整中文字形。直接应用后中文会继续使用系统默认字体，看起来可能没有变化；建议在组合页把它作为英文字体使用。"
                },
                onDismiss = { pendingApply = null },
                onConfirm = {
                    pendingApply = null
                    viewModel.applyFont(font.id)
                },
            )
        }

        pendingDelete?.let { font ->
            FontActionDialogRoute(
                style = appearance.uiStyle,
                kind = FontActionKind.DELETE,
                message = buildString {
                    append("确定删除「${font.name}」吗？字体文件和相关缓存将永久移除。")
                    if (viewModel.snapshot.activeFont == font.id) append(" 正在使用的字体会先恢复为系统默认字体。")
                },
                onDismiss = { pendingDelete = null },
                onConfirm = {
                    pendingDelete = null
                    viewModel.deleteFont(font.id)
                },
            )
        }

        if (restoreDefault) {
            FontActionDialogRoute(
                style = appearance.uiStyle,
                kind = FontActionKind.RESTORE,
                message = "恢复 ROM 自带字体映射。完成后需要完整重启手机。",
                onDismiss = { restoreDefault = false },
                onConfirm = {
                    restoreDefault = false
                    viewModel.applyFont("default")
                },
            )
        }

        pickerSlot?.let { slot ->
            FontPickerDialogRoute(
                style = appearance.uiStyle,
                slot = slot,
                fonts = validFonts,
                selected = selectedFontId(viewModel.mixState, slot),
                onDismiss = { pickerSlot = null },
                onChoose = { font ->
                    viewModel.updateMixFont(slot, font.id)
                    viewModel.updateMixWeight(
                        slot,
                        fontNormalizedWeight(
                            font,
                            when (slot) {
                                MixSlot.Cjk -> viewModel.mixState.cjkWeight
                                MixSlot.Latin -> viewModel.mixState.latinWeight
                                MixSlot.Digit -> viewModel.mixState.digitWeight
                            },
                        ),
                    )
                    pickerSlot = null
                },
            )
        }
    }
}

@Composable
private fun AppBackdrop(dynamicWallpaperActive: Boolean = false) {
    io.github.xgl34222220.ziyu.ui.appearance.BackgroundBackdrop(dynamicWallpaperActive)
}

private fun AppPage.bottomBarSlot(): BottomBarIconSlot? = when (this) {
    AppPage.Home -> BottomBarIconSlot.HOME
    AppPage.Library -> BottomBarIconSlot.LIBRARY
    AppPage.Studio -> BottomBarIconSlot.STUDIO
    AppPage.Settings -> BottomBarIconSlot.SETTINGS
    AppPage.Logs -> null
}

@Composable
private fun rememberBottomBarIconBitmaps(paths: Map<String, String>): Map<String, ImageBitmap> {
    val result by produceState(emptyMap<String, ImageBitmap>(), paths) {
        if (paths.isEmpty()) {
            value = emptyMap()
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            buildMap {
                paths.forEach { (slot, path) ->
                    val file = File(path)
                    if (path.isNotBlank() && file.isFile) {
                        runCatching {
                            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                                val scale = minOf(1.0, 192.0 / maxOf(info.size.width, info.size.height))
                                decoder.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
                                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                            }.asImageBitmap()
                        }.getOrNull()?.let { put(slot, it) }
                    }
                }
            }
        }
    }
    return result
}

@Composable
private fun DockItemIcon(
    destination: AppPage,
    customIcons: Map<String, ImageBitmap>,
    contentDescription: String? = null,
    tint: Color = Color.Unspecified,
) {
    val custom = destination.bottomBarSlot()?.key?.let(customIcons::get)
    if (custom != null) {
        Image(
            bitmap = custom,
            contentDescription = contentDescription,
            modifier = Modifier.size(24.dp),
            contentScale = ContentScale.Fit,
        )
    } else if (tint != Color.Unspecified) {
        Icon(destination.icon, contentDescription = contentDescription, tint = tint)
    } else {
        Icon(destination.icon, contentDescription = contentDescription)
    }
}

@Composable
private fun RowScope.CustomNativeNavItem(
    selected: Boolean,
    bitmap: ImageBitmap,
    label: String,
    activeColor: Color,
    inactiveColor: Color,
    onClick: () -> Unit,
) {
    val textColor by animateColorAsState(if (selected) activeColor else inactiveColor, tween(180), label = "customNavColor")
    Column(
        modifier = Modifier
            .weight(1f)
            .heightIn(min = 52.dp)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier.size(24.dp).graphicsLayer { alpha = if (selected) 1f else 0.72f },
            contentScale = ContentScale.Fit,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            color = textColor,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ThemeTrialFloatingPill(modifier: Modifier = Modifier) {
    val trialName by ThemeTrialManager.trialThemeName.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var restoring by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = scheme.secondaryContainer.copy(alpha = 0.96f),
        contentColor = scheme.onSecondaryContainer,
        shadowElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = if (trialName.isNotBlank()) "试用：$trialName" else "正在试用主题",
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            ZiyuTextButton(
                onClick = {
                    if (restoring) return@ZiyuTextButton
                    restoring = true
                    scope.launch {
                        try { ThemeTrialManager.restoreNow(context) } finally { restoring = false }
                    }
                },
                enabled = !restoring,
            ) { Text(if (restoring) "恢复中…" else "恢复") }
            ZiyuTextButton(
                onClick = { ThemeTrialManager.keepCurrent(context) },
                enabled = !restoring,
            ) { Text("保留") }
        }
    }
}

@Composable
private fun MaterialAppDock(
    current: AppPage,
    onSelect: (AppPage) -> Unit,
    appearance: AppearanceSettings,
    backdrop: LayerBackdrop,
    customIcons: Map<String, ImageBitmap>,
    modifier: Modifier = Modifier,
) {
    val navigationItems: @Composable RowScope.() -> Unit = {
        dockPages.forEach { destination ->
            val selected = current == destination
            MaterialNavigationBarItem(
                selected = selected,
                onClick = { if (!selected) onSelect(destination) },
                icon = { DockItemIcon(destination, customIcons) },
                label = { Text(themeText(destination.label), maxLines = 1) },
            )
        }
    }
    if (appearance.floatingDock) {
        val layout = LocalZiyuThemeTokens.current.layout
        val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        ZiyuGlassDockSurface(
            appearance=appearance, backdrop=backdrop, shape=RoundedCornerShape(50),
            color=MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier=modifier.padding(start=layout.dockHorizontal,end=layout.dockHorizontal,bottom=bottomInset+layout.dockBottomGap),
        ) {
            MaterialExpandingTabs(current, onSelect, customIcons)
        }
    } else {
        MaterialNavigationBar(
            modifier = modifier.fillMaxWidth(),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 0.dp,
            windowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout).only(
                WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom,
            ),
            content = navigationItems,
        )
    }
}

/** Material owns its expanding selection even when the backdrop is glass. */
@Composable
private fun MaterialExpandingTabs(
    current: AppPage,
    onSelect: (AppPage) -> Unit,
    customIcons: Map<String, ImageBitmap>,
) {
    val targets=remember {mutableMapOf<AppPage,LayoutCoordinates>()}
    val coordinates=remember {arrayOfNulls<LayoutCoordinates>(1)}
    val latestSelect by rememberUpdatedState(onSelect)
    val latestCurrent by rememberUpdatedState(current)
    Row(
        Modifier.fillMaxWidth().heightIn(min=64.dp).padding(horizontal=8.dp,vertical=8.dp)
            .onGloballyPositioned {coordinates[0]=it}.selectableGroup().pointerInput(Unit) {
                detectHorizontalDragGestures { change,_ ->
                    change.consume()
                    val parent=coordinates[0]
                    if(parent?.isAttached==true) targets.entries.firstOrNull { (_,child) ->
                        if(!child.isAttached) false else {
                            val bounds=parent.localBoundingBoxOf(child,clipBounds=false)
                            change.position.x >= bounds.left && change.position.x <= bounds.right
                        }
                    }?.key?.takeIf {it!=latestCurrent}?.let(latestSelect)
                }
            },
        verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween,
    ) {
        dockPages.forEach {destination ->
            val selected=current==destination
            val widthWeight by animateFloatAsState(if(selected)1.9f else 1f,tween(260,easing=FastOutSlowInEasing),label="materialTabWidth")
            val padding by animateDpAsState(if(selected)14.dp else 10.dp,tween(260,easing=FastOutSlowInEasing),label="materialTabPadding")
            val container by animateColorAsState(if(selected)MaterialTheme.colorScheme.primary else Color.Transparent,tween(220),label="materialTabContainer")
            val foreground by animateColorAsState(if(selected)MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,tween(220),label="materialTabContent")
            val label=themeText(destination.label)
            Row(
                Modifier.weight(widthWeight).heightIn(min=48.dp).onGloballyPositioned {child ->
                    targets[destination]=child
                }.clip(RoundedCornerShape(50)).background(container)
                    .selectable(selected,role=Role.Tab,onClick={if(!selected)onSelect(destination)})
                    .padding(horizontal=padding,vertical=10.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center,
            ) {
                DockItemIcon(destination, customIcons, contentDescription = if (selected) null else label, tint = foreground)
                AnimatedVisibility(selected,modifier=Modifier.weight(1f,fill=false),
                    enter=fadeIn(tween(180))+expandHorizontally(tween(260,easing=FastOutSlowInEasing),expandFrom=Alignment.Start),
                    exit=fadeOut(tween(100))+shrinkHorizontally(tween(260,easing=FastOutSlowInEasing),shrinkTowards=Alignment.Start)) {
                    Text(label,Modifier.padding(start=7.dp),color=foreground,maxLines=1,softWrap=false,overflow=TextOverflow.Ellipsis,
                        fontSize=14.sp,fontWeight=androidx.compose.ui.text.font.FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun MiuixAppDock(
    current: AppPage,
    onSelect: (AppPage) -> Unit,
    appearance: AppearanceSettings,
    backdrop: LayerBackdrop,
    customIcons: Map<String, ImageBitmap>,
    modifier: Modifier = Modifier,
) {
    if (appearance.floatingDock) {
        val layout = LocalZiyuThemeTokens.current.layout
        val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val bottomPadding = if (bottomInset != 0.dp) layout.dockBottomGap + bottomInset else 28.dp
        FloatingBottomBar(
            modifier = modifier
                .padding(start = layout.dockHorizontal, end = layout.dockHorizontal, bottom = bottomPadding),
            selectedIndex = dockPages.indexOf(current).coerceIn(dockPages.indices),
            onSelected = { index -> dockPages.getOrNull(index)?.let(onSelect) },
            backdrop = backdrop,
            tabsCount = dockPages.size,
            isBlurEnabled = appearance.blurEnabled,
            isGlassEnabled = appearance.glassEnabled,
        ) { activateTab ->
            dockPages.forEachIndexed { index, destination ->
                FloatingBottomBarItem(
                    selected = current == destination,
                    onClick = { activateTab(index) },
                    modifier = Modifier.defaultMinSize(minWidth = 76.dp),
                ) {
                    DockItemIcon(destination, customIcons)
                    Text(
                        text = themeText(destination.label),
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Visible,
                    )
                }
            }
        }
    } else {
        MiuixNavigationBar(
            modifier = modifier.fillMaxWidth(),
            color = MiuixTheme.colorScheme.surfaceContainer,
        ) {
            dockPages.forEach { destination ->
                val selected = current == destination
                val custom = destination.bottomBarSlot()?.key?.let(customIcons::get)
                if (custom != null) {
                    CustomNativeNavItem(
                        selected = selected,
                        bitmap = custom,
                        label = themeText(destination.label),
                        activeColor = MiuixTheme.colorScheme.primary,
                        inactiveColor = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        onClick = { if (!selected) onSelect(destination) },
                    )
                } else {
                    MiuixNavigationBarItem(
                        selected = selected,
                        onClick = { if (!selected) onSelect(destination) },
                        icon = destination.icon,
                        label = themeText(destination.label),
                    )
                }
            }
        }
    }
}

@Composable
private fun CouiAppDock(
    current: AppPage,
    onSelect: (AppPage) -> Unit,
    appearance: AppearanceSettings,
    backdrop: LayerBackdrop,
    customIcons: Map<String, ImageBitmap>,
    modifier: Modifier = Modifier,
) {
    if (appearance.floatingDock) {
        val layout = LocalZiyuThemeTokens.current.layout
        val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val bottomPadding = if (bottomInset != 0.dp) layout.dockBottomGap + bottomInset else 28.dp
        ZiyuGlassDockSurface(
            appearance = appearance,
            backdrop = backdrop,
            modifier = modifier.padding(start = layout.dockHorizontal, end = layout.dockHorizontal, bottom = bottomPadding),
            shape = RoundedCornerShape(28.dp),
            color = COUITheme.colorScheme.surfaceContainer,
        ) {
            CouiNavigationBar(
                color = Color.Transparent,
                showDivider = false,
                defaultWindowInsetsPadding = false,
            ) {
                dockPages.forEach { destination ->
                    val selected = current == destination
                    val custom = destination.bottomBarSlot()?.key?.let(customIcons::get)
                    if (custom != null) {
                        CustomNativeNavItem(
                            selected = selected,
                            bitmap = custom,
                            label = themeText(destination.label),
                            activeColor = COUITheme.colorScheme.primary,
                            inactiveColor = COUITheme.colorScheme.onSurfaceVariantSummary,
                            onClick = { if (!selected) onSelect(destination) },
                        )
                    } else {
                        CouiNavigationBarItem(
                            selected = selected,
                            onClick = { if (!selected) onSelect(destination) },
                            icon = destination.icon,
                            label = themeText(destination.label),
                        )
                    }
                }
            }
        }
    } else {
        CouiNavigationBar(
            modifier = modifier.fillMaxWidth(),
            color = COUITheme.colorScheme.surfaceContainer,
            defaultWindowInsetsPadding = true,
        ) {
            dockPages.forEach { destination ->
                val selected = current == destination
                val custom = destination.bottomBarSlot()?.key?.let(customIcons::get)
                if (custom != null) {
                    CustomNativeNavItem(
                        selected = selected,
                        bitmap = custom,
                        label = themeText(destination.label),
                        activeColor = COUITheme.colorScheme.primary,
                        inactiveColor = COUITheme.colorScheme.onSurfaceVariantSummary,
                        onClick = { if (!selected) onSelect(destination) },
                    )
                } else {
                    CouiNavigationBarItem(
                        selected = selected,
                        onClick = { if (!selected) onSelect(destination) },
                        icon = destination.icon,
                        label = themeText(destination.label),
                    )
                }
            }
        }
    }
}
