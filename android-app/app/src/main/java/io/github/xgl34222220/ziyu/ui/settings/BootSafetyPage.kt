package io.github.xgl34222220.ziyu.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.xgl34222220.ziyu.RootShell
import io.github.xgl34222220.ziyu.ui.design.ZiyuAlertDialog as AlertDialog
import io.github.xgl34222220.ziyu.ui.design.ZiyuButton as Button
import io.github.xgl34222220.ziyu.ui.design.ZiyuOutlinedButton as OutlinedButton
import io.github.xgl34222220.ziyu.ui.design.ZiyuSwitch as Switch
import io.github.xgl34222220.ziyu.ui.design.ZiyuText as Text
import io.github.xgl34222220.ziyu.ui.design.ZiyuTextButton as TextButton
import io.github.xgl34222220.ziyu.ui.theme.LocalZiyuPaletteTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val BOOT_SAFETY_BRIDGE = "/data/adb/modules/ziyu/common/app_bridge.sh"

private fun scanFailure(values: Map<String, String>): String =
    values["scan_message"].orEmpty().ifBlank { values["message"].orEmpty() }.ifBlank {
        val reason = values["scan_reason"].orEmpty().ifBlank { values["reason"].orEmpty() }
        when (reason) {
            "boot-not-completed" -> "系统尚未完成开机，请完整进入桌面后再扫描。"
            "scan-request-busy" -> "扫描请求正在处理，请稍后重试。"
            "rescan-lock-cleanup-unconfirmed" -> "旧扫描任务的退出或锁归属尚未确认，请导出诊断日志。"
            "task-supervisor-unavailable", "helper-missing", "font-manager-unavailable" ->
                "模块扫描组件不完整，请检查模块安装是否完成，并使用配套版本 App。"
            "default-ota-finalize-failed" -> "原厂字体已扫描，但恢复默认字体后的核验收尾失败，请导出诊断日志。"
            "rescan-launch-failed" -> "原厂字体扫描任务未能启动，请导出诊断日志。"
            else -> "原厂字体扫描未完成，请导出诊断日志。" + if (reason.isBlank()) "" else "（$reason）"
        }
    }

@Composable
internal fun BootSafetyPage(fontBusy: Boolean, onOpenFontLibrary: () -> Unit, otaRecoveryRequired: Boolean = false) {
    val scope = rememberCoroutineScope()
    val palette = LocalZiyuPaletteTokens.current
    var busy by remember { mutableStateOf(false) }
    var state by remember { mutableStateOf(emptyMap<String, String>()) }
    var errorMessage by remember { mutableStateOf("") }
    var resultMessage by remember { mutableStateOf("") }
    var confirmRecovery by remember { mutableStateOf(false) }

    suspend fun read(action: String): Map<String, String> {
        val response = RootShell.exec(
            "sh ${RootShell.quote(BOOT_SAFETY_BRIDGE)} boot_safety $action",
            timeoutMs = 15_000L,
        )
        val values = linkedMapOf<String, String>()
        response.stdout.lineSequence().take(64).forEach { raw ->
            val line = raw.trimEnd('\r')
            val split = line.indexOf('=')
            if (split > 0) values.putIfAbsent(line.substring(0, split), line.substring(split + 1).take(512))
        }
        check(response.code == 0 && values["status"] != "error") {
            response.stderr.take(180).ifBlank { scanFailure(values) }
        }
        return values
    }

    fun perform(action: String) {
        if (busy) return
        scope.launch {
            busy = true
            errorMessage = ""
            resultMessage = ""
            try {
                val response = read(action)
                if (action == "recover") {
                    resultMessage = "保护已解除，请启用模块并完整重启。"
                    state = read("status")
                } else if (action == "rescan") {
                    resultMessage = "正在扫描原厂字体，可稍后查看。"
                    state = read("status")
                    // Poll only after an explicit manual request; status checks
                    // never start a scan and normal font switching is unchanged.
                    var polls = 0
                    while (state["scan_state"] in setOf("queued", "running") && polls < 320) {
                        delay(2_000L)
                        state = read("status")
                        polls++
                    }
                    check(state["scan_state"] == "complete" && state["scan_complete"] == "1") { scanFailure(state) }
                    resultMessage = if (state["ota_pending"] == "1") "" else "扫描完成，可以重新应用字体。"
                } else state = response
                check(state["safe_mode"] in setOf("0", "1")) { "保护状态格式无效，请确认模块与 App 版本一致。" }
                if (state["scan_state"] == "error") errorMessage = scanFailure(state)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                resultMessage = ""
                errorMessage = failure.message ?: "无法读取开机保护状态"
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) { perform("status") }
    val safe = state["safe_mode"] == "1"
    val otaPending = state["ota_pending"] == "1" || otaRecoveryRequired
    val nextReady = state["next_generation_ready"] == "1"
    val scanRunning = state["scan_state"] in setOf("queued", "running")
    // scan_complete is supplied only after the module verifies the current ROM.
    val scanComplete = state["scan_state"] == "complete" && state["scan_complete"] == "1" &&
        state["stock_scan_pending"] != "1"
    pageList {
        item { LightBootRescueCard() }
        item {
            SettingCard("开机保护") {
                Text(
                    when {
                        busy && state.isEmpty() -> "正在读取…"
                        state.isEmpty() -> "尚未读取保护状态"
                        safe -> "开机保护已启用"
                        otaPending && nextReady -> "字体已准备，请完整重启"
                        scanRunning -> "正在扫描原厂字体"
                        otaPending && scanComplete -> "请重新应用字体"
                        otaPending -> "需要扫描原厂字体"
                        else -> "未触发保护"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    if (safe) "字体加载已暂停。建议先恢复默认字体，再解除保护。"
                    else if (otaPending && nextReady) "重启后自动检查。"
                    else if (scanRunning) "扫描完成后可重新应用字体。"
                    else if (otaPending && scanComplete) "原厂字体已核验，重新应用后完整重启。"
                    else if (otaPending) "请扫描原厂字体，再重新应用字体。"
                    else "连续两次开机未完成时，自动暂停字体加载。",
                    color = palette.textSecondary,
                )
                state["unfinished_boots"]?.toIntOrNull()?.let { Text("未完成开机记录：$it 次", color = palette.textSecondary) }
                if (errorMessage.isNotBlank()) Text(errorMessage, color = MaterialTheme.colorScheme.error)
                if (resultMessage.isNotBlank()) Text(resultMessage, color = MaterialTheme.colorScheme.primary)
                if (otaPending && scanComplete && !nextReady && !safe) Button(
                    onClick = onOpenFontLibrary,
                    enabled = !busy && !fontBusy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("打开字体库") }
                OutlinedButton(onClick = { perform("status") }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("重新检测") }
                if (!nextReady) OutlinedButton(onClick = { perform("rescan") }, enabled = !busy && !fontBusy && !scanRunning, modifier = Modifier.fillMaxWidth()) { Text("重新扫描原厂字体") }
                Button(onClick = { confirmRecovery = true }, enabled = !busy && !fontBusy && safe, modifier = Modifier.fillMaxWidth()) { Text("解除开机保护") }
            }
        }
    }
    if (confirmRecovery) AlertDialog(
        onDismissRequest = { confirmRecovery = false },
        title = { Text("解除开机保护") },
        text = { Text("请先确认已恢复默认字体，或已完成原厂字体扫描。解除后需完整重启。") },
        confirmButton = { TextButton(onClick = { confirmRecovery = false; perform("recover") }) { Text("解除保护") } },
        dismissButton = { TextButton(onClick = { confirmRecovery = false }) { Text("取消") } },
    )
}

@Composable
private fun LightBootRescueCard() {
    val scope = rememberCoroutineScope()
    val palette = LocalZiyuPaletteTokens.current
    var enabled by remember { mutableStateOf(false) }
    var rescued by remember { mutableStateOf(false) }
    var rescueFont by remember { mutableStateOf("") }
    var rescueAction by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var tip by remember { mutableStateOf("") }

    fun parse(out: String) {
        val map = out.lineSequence().mapNotNull { raw ->
            val line = raw.trimEnd('\r')
            val idx = line.indexOf('=')
            if (idx > 0) line.substring(0, idx) to line.substring(idx + 1) else null
        }.toMap()
        enabled = map["enabled"] == "1"
        rescued = map["rescued"] == "1"
        rescueFont = map["rescueFont"].orEmpty()
        rescueAction = map["rescueAction"].orEmpty()
    }

    fun toggle(next: Boolean) {
        if (busy) return
        busy = true
        scope.launch {
            val res = RootShell.exec(
                "sh ${RootShell.quote(BOOT_SAFETY_BRIDGE)} boot_rescue set ${if (next) "on" else "off"}",
                timeoutMs = 8_000L,
            )
            if (res.code == 0) {
                parse(res.stdout)
                tip = if (next) "已开启，下次换新字体重启时生效。" else "已关闭，开机零额外开销。"
            } else {
                tip = "保存失败，请重试。"
            }
            busy = false
        }
    }

    LaunchedEffect(Unit) {
        val res = RootShell.exec("sh ${RootShell.quote(BOOT_SAFETY_BRIDGE)} boot_rescue get", timeoutMs = 8_000L)
        if (res.code == 0) parse(res.stdout)
        loaded = true
    }

    SettingCard("轻量开机救砖") {
        androidx.compose.foundation.layout.Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                Text("防卡死自动回退", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Text(
                    "仅开启后监控新字体首次开机；第 1 次失败回退默认，连续 2 次停用模块。默认关闭以保持低开机 PID。",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                )
            }
            Switch(checked = enabled, onCheckedChange = ::toggle, enabled = loaded && !busy)
        }
        if (rescued) {
            Text(
                "上次触发救援：${if (rescueAction == "disabled") "已暂停模块" else "已回退默认字体"}${if (rescueFont.isNotBlank()) "（$rescueFont）" else ""}",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(
                onClick = {
                    if (busy) return@OutlinedButton
                    busy = true
                    scope.launch {
                        val res = RootShell.exec("sh ${RootShell.quote(BOOT_SAFETY_BRIDGE)} boot_rescue clear_notice", 8_000L)
                        if (res.code == 0) parse(res.stdout)
                        busy = false
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("知道了") }
        }
        if (tip.isNotBlank()) Text(tip, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
    }
}
