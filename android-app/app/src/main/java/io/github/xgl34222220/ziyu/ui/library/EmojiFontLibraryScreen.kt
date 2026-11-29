package io.github.xgl34222220.ziyu.ui.library

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xgl34222220.ziyu.NativeLocalFontPreview
import io.github.xgl34222220.ziyu.legacy.RootShell
import io.github.xgl34222220.ziyu.ui.appearance.UiStyle
import io.github.xgl34222220.ziyu.ui.design.ZiyuAlertDialog
import io.github.xgl34222220.ziyu.ui.design.ZiyuButton
import io.github.xgl34222220.ziyu.ui.design.ZiyuIcon
import io.github.xgl34222220.ziyu.ui.design.ZiyuLinearProgressIndicator
import io.github.xgl34222220.ziyu.ui.design.ZiyuOutlinedButton
import io.github.xgl34222220.ziyu.ui.design.ZiyuSurface
import io.github.xgl34222220.ziyu.ui.design.ZiyuText
import io.github.xgl34222220.ziyu.ui.design.ZiyuTextButton
import io.github.xgl34222220.ziyu.ui.theme.LocalDockContentPadding
import io.github.xgl34222220.ziyu.ui.theme.LocalUiStyle
import io.github.xgl34222220.ziyu.ui.theme.LocalZiyuPaletteTokens
import io.github.xgl34222220.ziyu.ui.theme.LocalZiyuThemeTokens
import io.github.xgl34222220.ziyu.ui.theme.ZiyuCard
import io.github.xgl34222220.ziyu.ui.theme.ZiyuHeaderAction
import io.github.xgl34222220.ziyu.ui.theme.ZiyuSegmentedTabs
import io.github.xgl34222220.ziyu.ui.theme.ZiyuTopBar
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal val fontLibraryTabLabels = listOf("本地字体", "Emoji 字体", "在线字体库")

private data class EmojiAsset(val id: String, val name: String)

private data class EmojiState(
    val items: List<EmojiAsset>,
    val selected: String,
    val active: String,
    val selectedName: String,
    val activeName: String,
    val pending: Boolean,
    val mounted: Boolean,
    val problem: String,
)

private suspend fun emojiCommand(action: String, vararg arguments: String): JSONObject {
    val command = listOf(action, *arguments).joinToString(" ", transform = RootShell::quote)
    val result = RootShell.exec("sh /data/adb/modules/ziyu/common/app_bridge.sh emoji $command", 180_000L)
    val reply = result.stdout.lineSequence().map(String::trim).lastOrNull { it.startsWith("{") }
        ?.let { runCatching { JSONObject(it) }.getOrNull() }
    check(result.code == 0 && reply?.optString("status") == "ok") {
        reply?.optString("message").orEmpty().ifBlank {
            result.stderr.trim().ifBlank { "Emoji 操作未完成，请确认模块已更新后重试" }
        }
    }
    return reply?.optJSONObject("data") ?: JSONObject()
}

private suspend fun loadEmojiState(): EmojiState {
    val data = emojiCommand("status")
    val entries = data.optJSONArray("items")
    val items = (0 until (entries?.length() ?: 0)).map { index ->
        val item = entries!!.getJSONObject(index)
        EmojiAsset(item.getString("id"), item.getString("name"))
    }
    return EmojiState(
        items = items,
        selected = data.getString("selected"),
        active = data.getString("active"),
        selectedName = data.getString("selectedName"),
        activeName = data.getString("activeName"),
        pending = data.getBoolean("pending"),
        mounted = data.getBoolean("mounted"),
        problem = data.optString("problem"),
    )
}

private suspend fun importEmoji(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
    var temporary = File(context.cacheDir, "emoji-${UUID.randomUUID()}.ttf")
    try {
        context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "无法打开所选文件" }
            temporary.outputStream().use { output ->
                val buffer = ByteArray(1024 * 1024)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= 128L * 1024 * 1024) { "导入文件超过 128 MiB" }
                    output.write(buffer, 0, count)
                }
            }
        }
        val zipped = temporary.inputStream().use { input ->
            val header = ByteArray(4)
            input.read(header) == 4 && header.contentEquals(byteArrayOf(0x50, 0x4b, 0x03, 0x04))
        }
        if (zipped) {
            val archive = File(temporary.parentFile, temporary.nameWithoutExtension + ".zip")
            check(temporary.renameTo(archive)) { "导入临时文件保存失败" }
            temporary = archive
        }
        emojiCommand("import", temporary.absolutePath).getString("id")
    } finally {
        temporary.delete()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EmojiFontLibraryContent(
    libraryTab: Int,
    onSelectLibraryTab: (Int) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val tokens = LocalZiyuPaletteTokens.current
    val layout = LocalZiyuThemeTokens.current.layout
    val style = LocalUiStyle.current
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    var state by remember { mutableStateOf<EmojiState?>(null) }
    var chosen by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf("") }
    var isError by remember { mutableStateOf(false) }
    var confirmation by remember { mutableStateOf<String?>(null) }

    suspend fun refresh(preferred: String? = null) {
        val updated = loadEmojiState()
        state = updated
        chosen = preferred ?: chosen.takeIf { id -> updated.items.any { it.id == id } }
            ?: updated.selected.takeUnless { it == "default" }
            ?: updated.items.firstOrNull()?.id.orEmpty()
    }

    fun reload() {
        if (busy) return
        busy = true
        scope.launch {
            try {
                refresh()
                message = ""
                isError = false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                message = error.message ?: "Emoji 状态读取失败"
                isError = true
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) {
        try {
            refresh()
            isError = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            message = error.message ?: "Emoji 状态读取失败"
            isError = true
        } finally {
            busy = false
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !busy) {
            busy = true
            message = "正在导入 Emoji 字体…"
            isError = false
            scope.launch {
                try {
                    val imported = importEmoji(context, uri)
                    refresh(imported)
                    message = "Emoji 字体导入完成"
                    isError = false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    message = error.message ?: "Emoji 导入失败"
                    isError = true
                } finally {
                    busy = false
                }
            }
        }
    }

    val current = state
    val chosenItem = current?.items?.firstOrNull { it.id == chosen }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = layout.pageHorizontal,
            end = layout.pageHorizontal,
            bottom = maxOf(LocalDockContentPadding.current, layout.dockSafeBottom),
        ),
        verticalArrangement = Arrangement.spacedBy(maxOf(layout.itemGap, 14.dp)),
    ) {
        item(key = "emoji_header") {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ZiyuTopBar(title = "字体库") {
                    ZiyuHeaderAction(
                        icon = Icons.Rounded.Refresh,
                        contentDescription = "刷新 Emoji 字体库",
                        onClick = ::reload,
                        enabled = !busy,
                        loading = busy,
                        containerColor = if (style == UiStyle.MATERIAL) scheme.surfaceContainerHigh.copy(alpha = .84f) else Color.Transparent,
                        contentColor = scheme.primary,
                    )
                }
                ZiyuSegmentedTabs(
                    labels = fontLibraryTabLabels,
                    selectedIndex = libraryTab,
                    onSelected = onSelectLibraryTab,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ZiyuButton(
                        onClick = { picker.launch(arrayOf("*/*")) },
                        enabled = !busy,
                        modifier = Modifier.heightIn(min = 44.dp),
                    ) {
                        ZiyuIcon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        ZiyuText("导入 Emoji")
                    }
                    ZiyuOutlinedButton(
                        onClick = { confirmation = "default" },
                        enabled = !busy && current != null && (current.selected != "default" || current.active != "default"),
                        modifier = Modifier.heightIn(min = 44.dp),
                    ) {
                        ZiyuText("恢复默认")
                    }
                }
            }
        }

        if (busy) {
            item(key = "emoji_progress") {
                ZiyuLinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp))
            }
        }

        if (message.isNotBlank()) {
            item(key = "emoji_message") {
                ZiyuSurface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (isError) scheme.errorContainer else scheme.primaryContainer,
                ) {
                    ZiyuText(
                        message,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        color = if (isError) scheme.onErrorContainer else scheme.onPrimaryContainer,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                }
            }
        }

        item(key = "emoji_status") {
            ZiyuCard(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = tokens.cardBackground),
                border = BorderStroke(0.5.dp, scheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ZiyuText(
                        if (current != null) "当前生效：${current.activeName}" else "正在读取 Emoji 状态…",
                        color = tokens.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (current != null) {
                        when {
                            current.pending -> ZiyuText(
                                "待完整重启生效：${current.selectedName}",
                                color = scheme.primary,
                                fontSize = 12.sp,
                            )
                            current.problem.isNotBlank() -> ZiyuText(
                                current.problem,
                                color = scheme.error,
                                fontSize = 12.sp,
                            )
                            current.active != "default" && !current.mounted -> ZiyuText(
                                "Emoji 挂载尚未确认，请导出日志排查。",
                                color = scheme.error,
                                fontSize = 12.sp,
                            )
                        }
                    }
                    ZiyuText(
                        "支持 TTF、OTF 和 ZIP，保留文字字体选择；应用自带的图片表情由应用决定。",
                        color = tokens.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                }
            }
        }

        if (chosen.isNotBlank()) {
            item(key = "emoji_preview") {
                ZiyuCard(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = tokens.cardBackground),
                    border = BorderStroke(0.5.dp, scheme.outlineVariant),
                ) {
                    Column(Modifier.fillMaxWidth()) {
                        ZiyuSurface(color = scheme.primary.copy(alpha = .07f)) {
                            EmojiLibrarySample(
                                id = chosen,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                ZiyuText(
                                    chosenItem?.name ?: "已选 Emoji",
                                    color = tokens.textPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                ZiyuText(
                                    "完整重启后生效",
                                    color = tokens.textSecondary,
                                    fontSize = 11.sp,
                                )
                            }
                            ZiyuButton(
                                onClick = { confirmation = chosen },
                                enabled = !busy,
                                modifier = Modifier.heightIn(min = 42.dp),
                            ) {
                                ZiyuText(if (current?.selected == chosen) "重新应用" else "应用")
                            }
                        }
                    }
                }
            }
        }

        if (current != null && current.items.isEmpty()) {
            item(key = "emoji_empty") {
                ZiyuText(
                    "还没有导入彩色 Emoji 字体，点击上方「导入 Emoji」添加。",
                    color = tokens.textSecondary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        } else if (current != null) {
            item(key = "emoji_list_header") {
                ZiyuText(
                    "已导入 ${current.items.size} 款 Emoji 字体",
                    color = tokens.textSecondary,
                    fontSize = 12.sp,
                )
            }
            items(current.items, key = { it.id }) { item ->
                val isSelected = chosen == item.id
                val isActive = current.active == item.id
                val isPending = current.pending && current.selected == item.id
                ZiyuCard(
                    onClick = { if (!busy) chosen = item.id },
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = tokens.cardBackground),
                    border = BorderStroke(
                        if (isSelected) 1.5.dp else 0.5.dp,
                        if (isSelected) scheme.primary else scheme.outlineVariant,
                    ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            ZiyuText(
                                item.name,
                                color = tokens.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val badge = when {
                                isPending -> "待完整重启"
                                isActive -> "当前生效"
                                isSelected -> "正在预览"
                                else -> "点击预览"
                            }
                            ZiyuText(
                                badge,
                                color = if (isActive || isPending || isSelected) scheme.primary else tokens.textSecondary,
                                fontSize = 11.sp,
                            )
                        }
                        if (isSelected) {
                            ZiyuIcon(Icons.Rounded.Check, contentDescription = "已选中", tint = scheme.primary)
                        }
                    }
                }
            }
        }
    }

    confirmation?.let { target ->
        ZiyuAlertDialog(
            onDismissRequest = { confirmation = null },
            title = { ZiyuText(if (target == "default") "恢复默认 Emoji？" else "应用 Emoji？") },
            text = { ZiyuText("保留文字字体选择，完整重启后生效。") },
            confirmButton = {
                ZiyuButton(
                    onClick = {
                        confirmation = null
                        busy = true
                        message = "正在准备 Emoji…"
                        isError = false
                        scope.launch {
                            try {
                                emojiCommand("apply", target)
                                message = "Emoji 已准备，完整重启后生效"
                                isError = false
                                refresh()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                message = error.message ?: "Emoji 应用未完成"
                                isError = true
                                try {
                                    refresh()
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                }
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) {
                    ZiyuText(if (target == "default") "恢复默认" else "应用")
                }
            },
            dismissButton = {
                ZiyuTextButton(onClick = { confirmation = null }) { ZiyuText("取消") }
            },
        )
    }
}

private data class EmojiPreview(val file: File? = null, val error: String = "")

@Composable
private fun EmojiLibrarySample(id: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current.applicationContext
    val tokens = LocalZiyuPaletteTokens.current
    val preview by produceState(EmojiPreview(), id) {
        value = EmojiPreview()
        val file = File(context.cacheDir, "emoji-${UUID.randomUUID()}.ttf")
        try {
            withContext(Dispatchers.IO) { check(file.createNewFile()) { "无法创建 Emoji 预览" } }
            emojiCommand("preview", id, file.absolutePath)
            withContext(Dispatchers.IO) {
                val hash = MessageDigest.getInstance("SHA-256")
                file.inputStream().use { input ->
                    val buffer = ByteArray(1024 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        hash.update(buffer, 0, count)
                    }
                }
                check(hash.digest().joinToString("") { "%02x".format(it) } == id) { "Emoji 预览校验失败" }
            }
            value = EmojiPreview(file)
            awaitCancellation()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            value = EmojiPreview(error = error.message ?: "Emoji 预览失败")
            awaitCancellation()
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { file.delete() }
        }
    }
    val file = preview.file
    if (file != null) {
        NativeLocalFontPreview(
            file,
            id,
            0,
            "😀 😍 🥰 🤣 🫠\n👍🏽 ❤️ 1️⃣ 🇨🇳 👨‍👩‍👧‍👦",
            null,
            modifier.height(116.dp),
            textSizeSp = 27f,
            errorMessage = "当前系统无法预览这份 Emoji。",
        )
    } else {
        ZiyuText(
            preview.error.ifBlank { "正在读取 Emoji 预览…" },
            color = tokens.textSecondary,
            fontSize = 12.sp,
            modifier = modifier,
        )
    }
}
