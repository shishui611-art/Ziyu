package io.github.xgl34222220.ziyu.ui.studio

import androidx.compose.runtime.Immutable
import io.github.xgl34222220.ziyu.Alpha15FeatureViewModel
import io.github.xgl34222220.ziyu.CoverageProbeState
import io.github.xgl34222220.ziyu.FontItem
import io.github.xgl34222220.ziyu.ZiyuViewModel
import io.github.xgl34222220.ziyu.MIX_DEFAULT_MULTI_WEIGHTS
import io.github.xgl34222220.ziyu.MixSlot
import io.github.xgl34222220.ziyu.ui.font.directApplyFontId
import io.github.xgl34222220.ziyu.ui.font.selectedAxes
import io.github.xgl34222220.ziyu.ui.font.selectedFontId
import io.github.xgl34222220.ziyu.ui.font.selectedWeight

@Immutable
internal data class StudioSlotUiState(
    val slot: MixSlot,
    val title: String,
    val subtitle: String,
    val sample: String,
    val font: FontItem? = null,
    val weight: Int = 400,
    val axes: Map<String, Float> = emptyMap(),
    val weightOffset: Int = 0,
)

@Immutable
internal data class FontStudioUiState(
    val loading: Boolean = false,
    val operationBusy: Boolean = false,
    val busy: Boolean = false,
    val taskState: String = "idle",
    val message: String = "请选择中文、英文和数字字体",
    val progress: Int = 0,
    val error: String = "",
    val slots: List<StudioSlotUiState> = emptyList(),
    val fonts: List<FontItem> = emptyList(),
    val coverage: CoverageProbeState = CoverageProbeState(),
    val directApplyFontId: String? = null,
    val hasFonts: Boolean = false,
    val latinSize: Int = 0,
    val latinOffset: Int = 0,
    val manualTuneSupported: Boolean = false,
    val multiWeightEnabled: Boolean = false,
    val targetWeights: List<Int> = MIX_DEFAULT_MULTI_WEIGHTS,
    val latinWeightOffset: Int = 0,
    val digitWeightOffset: Int = 0,
    val previewWeight: Int = 400,
    val multiWeightSupported: Boolean = false,
)

@Immutable
internal data class FontStudioActions(
    val refresh: () -> Unit,
    val pickSlot: (MixSlot) -> Unit,
    val updateFont: (MixSlot, String) -> Unit = { _, _ -> },
    val updateWeight: (MixSlot, Int) -> Unit,
    val updateAxis: (MixSlot, String, Float) -> Unit,
    val inspectCoverage: (String) -> Unit,
    val startMix: (String) -> Unit,
    val applyDirect: (String) -> Unit,
    val cancel: () -> Unit = {},
    val updateTune: (Int, Int) -> Unit = { _, _ -> },
    val setMultiWeightEnabled: (Boolean) -> Unit = {},
    val toggleTargetWeight: (Int) -> Unit = {},
    val setTargetWeights: (List<Int>) -> Unit = {},
    val updateWeightOffsets: (Int, Int) -> Unit = { _, _ -> },
    val setPreviewWeight: (Int) -> Unit = {},
    val applyProfile: (StudioProfile) -> String?,
)

internal fun ZiyuViewModel.toFontStudioUiState(features: Alpha15FeatureViewModel): FontStudioUiState {
    val current = mixState
    fun slotState(
        slot: MixSlot,
        title: String,
        subtitle: String,
        sample: String,
    ): StudioSlotUiState {
        val fontId = selectedFontId(current, slot)
        val slotOffset = when (slot) {
            MixSlot.Cjk -> 0
            MixSlot.Latin -> current.latinWeightOffset
            MixSlot.Digit -> current.digitWeightOffset
        }
        val baseWeight = selectedWeight(current, slot)
        val baseAxes = selectedAxes(current, slot)
        val effectiveWeight = if (current.multiWeightEnabled) {
            (current.previewWeight + slotOffset).coerceIn(100, 900)
        } else {
            baseWeight
        }
        val effectiveAxes = if (current.multiWeightEnabled) {
            baseAxes + ("wght" to effectiveWeight.toFloat())
        } else {
            baseAxes
        }
        return StudioSlotUiState(
            slot = slot,
            title = title,
            subtitle = subtitle,
            sample = sample,
            font = fonts.firstOrNull { it.id == fontId },
            weight = effectiveWeight,
            axes = effectiveAxes,
            weightOffset = if (current.multiWeightEnabled) slotOffset else 0,
        )
    }

    return FontStudioUiState(
        loading = fontLoading || current.loading,
        operationBusy = operationBusy,
        busy = current.busy,
        taskState = current.taskState,
        message = current.message,
        progress = current.progress,
        error = current.error,
        slots = listOf(
            slotState(MixSlot.Cjk, "中文", "设置中文与符号字体", "字域中文 Aa 0123"),
            slotState(MixSlot.Latin, "英文字形", "替换拉丁字母与英文标点轮廓", "Ziyu Typography 0123"),
            slotState(MixSlot.Digit, "数字字形", "替换数字与相关半角标点", "0123456789 Aa"),
        ),
        fonts = fonts,
        coverage = features.coverage,
        // Studio applications always create one named result using the selected weights.
        directApplyFontId = null,
        hasFonts = fonts.isNotEmpty(),
        latinSize = current.latinSize,
        latinOffset = current.latinOffset,
        manualTuneSupported = current.manualTuneSupported,
        multiWeightEnabled = current.multiWeightEnabled,
        targetWeights = current.targetWeights,
        latinWeightOffset = current.latinWeightOffset,
        digitWeightOffset = current.digitWeightOffset,
        previewWeight = current.previewWeight,
        multiWeightSupported = current.multiWeightSupported,
    )
}
