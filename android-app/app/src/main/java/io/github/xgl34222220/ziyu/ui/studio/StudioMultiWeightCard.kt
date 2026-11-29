package io.github.xgl34222220.ziyu.ui.studio

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xgl34222220.ziyu.MIX_STANDARD_WEIGHTS
import io.github.xgl34222220.ziyu.ui.appearance.UiStyle
import io.github.xgl34222220.ziyu.ui.design.ZiyuSurface
import io.github.xgl34222220.ziyu.ui.design.ZiyuText
import io.github.xgl34222220.ziyu.ui.font.fontWeightName
import io.github.xgl34222220.ziyu.ui.theme.LocalUiStyle
import io.github.xgl34222220.ziyu.ui.theme.LocalZiyuPaletteTokens
import io.github.xgl34222220.ziyu.ui.theme.ZiyuCard
import io.github.xgl34222220.ziyu.ui.theme.ZiyuSegmentedTabs

private data class MultiWeightPreset(val label: String, val weights: List<Int>)

private val multiWeightPresets = listOf(
    MultiWeightPreset("常用 3 档", listOf(300, 400, 700)),
    MultiWeightPreset("标准 5 档", listOf(300, 400, 500, 600, 700)),
    MultiWeightPreset("全套 9 档", MIX_STANDARD_WEIGHTS),
)

private val weightOffsetSteps = listOf(-200, -100, 0, 100, 200)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StudioMultiWeightCard(state: FontStudioUiState, actions: FontStudioActions) {
    val palette = LocalZiyuPaletteTokens.current
    val style = LocalUiStyle.current
    val material = style == UiStyle.MATERIAL
    val idle = !state.loading && !state.busy && !state.operationBusy
    val chipShape = when (style) {
        UiStyle.MATERIAL -> RoundedCornerShape(999.dp)
        UiStyle.MIUIX -> RoundedCornerShape(15.dp)
        UiStyle.COUI -> RoundedCornerShape(12.dp)
    }
    ZiyuCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (material) MaterialTheme.colorScheme.surfaceContainerLow else palette.cardBackground,
            contentColor = palette.textPrimary,
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ZiyuText("字重模式", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                ZiyuText(
                    if (state.multiWeightEnabled) "一次生成勾选的多个字重档位，系统粗细层级更完整。"
                    else "每个部分选一个字重，生成速度更快。",
                    color = palette.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            ZiyuSegmentedTabs(
                labels = listOf("单字重", "多字重"),
                selectedIndex = if (state.multiWeightEnabled) 1 else 0,
                onSelected = { index ->
                    if (idle) actions.setMultiWeightEnabled(index == 1)
                },
            )
            if (state.multiWeightEnabled) {
                if (!state.loading && !state.multiWeightSupported) {
                    ZiyuText(
                        "请更新配套模块以使用多字重组合。",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ZiyuText("快捷档位", color = palette.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        multiWeightPresets.forEach { preset ->
                            val matched = state.targetWeights == preset.weights
                            StudioChoicePill(
                                label = preset.label,
                                selected = matched,
                                enabled = idle,
                                shape = chipShape,
                                onClick = { actions.setTargetWeights(preset.weights) },
                            )
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        ZiyuText("目标字重（多选）", color = palette.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        ZiyuText(
                            "已选 ${state.targetWeights.size} 档",
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MIX_STANDARD_WEIGHTS.forEach { weight ->
                            val checked = weight in state.targetWeights
                            val canToggle = idle && (!checked || state.targetWeights.size > 2)
                            StudioTogglePill(
                                label = fontWeightName(weight),
                                checked = checked,
                                enabled = canToggle,
                                shape = chipShape,
                                onToggle = { actions.toggleTargetWeight(weight) },
                            )
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ZiyuText("当前预览档位", color = palette.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.targetWeights.forEach { weight ->
                            StudioChoicePill(
                                label = "$weight",
                                selected = state.previewWeight == weight,
                                enabled = true,
                                shape = chipShape,
                                onClick = { actions.setPreviewWeight(weight) },
                            )
                        }
                    }
                }
                WeightOffsetSelector(
                    label = "英文字重偏移",
                    value = state.latinWeightOffset,
                    enabled = idle,
                    shape = chipShape,
                    onSelect = { actions.updateWeightOffsets(it, state.digitWeightOffset) },
                )
                WeightOffsetSelector(
                    label = "数字字重偏移",
                    value = state.digitWeightOffset,
                    enabled = idle,
                    shape = chipShape,
                    onSelect = { actions.updateWeightOffsets(state.latinWeightOffset, it) },
                )
            }
        }
    }
}

@Composable
private fun WeightOffsetSelector(
    label: String,
    value: Int,
    enabled: Boolean,
    shape: RoundedCornerShape,
    onSelect: (Int) -> Unit,
) {
    val palette = LocalZiyuPaletteTokens.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ZiyuText(label, color = palette.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            ZiyuText(
                formatWeightOffset(value),
                color = if (value == 0) palette.textSecondary else MaterialTheme.colorScheme.primary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            weightOffsetSteps.forEach { step ->
                StudioChoicePill(
                    label = formatWeightOffset(step),
                    selected = value == step,
                    enabled = enabled,
                    shape = shape,
                    onClick = { onSelect(step) },
                )
            }
        }
    }
}

internal fun formatWeightOffset(offset: Int): String = when {
    offset > 0 -> "+$offset"
    offset < 0 -> "$offset"
    else -> "不变"
}

@Composable
private fun StudioTogglePill(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    shape: RoundedCornerShape,
    onToggle: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    ZiyuSurface(
        modifier = Modifier.clip(shape).toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Checkbox,
            onValueChange = { onToggle() },
        ),
        shape = shape,
        color = if (checked) scheme.primary else scheme.surfaceContainerHigh,
        contentColor = (if (checked) scheme.onPrimary else scheme.onSurface)
            .copy(alpha = if (enabled || checked) 1f else .45f),
    ) {
        Box(
            Modifier.heightIn(min = 40.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            ZiyuText(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun StudioChoicePill(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    shape: RoundedCornerShape,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    ZiyuSurface(
        modifier = Modifier.clip(shape).selectable(
            selected = selected,
            enabled = enabled,
            role = Role.RadioButton,
            onClick = onClick,
        ),
        shape = shape,
        color = if (selected) scheme.primaryContainer else scheme.surfaceContainerHigh,
        contentColor = (if (selected) scheme.onPrimaryContainer else scheme.onSurface)
            .copy(alpha = if (enabled) 1f else .45f),
    ) {
        Box(
            Modifier.heightIn(min = 40.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            ZiyuText(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
