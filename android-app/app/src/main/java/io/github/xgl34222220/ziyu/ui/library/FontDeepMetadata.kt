package io.github.xgl34222220.ziyu.ui.library

import io.github.xgl34222220.ziyu.FontItem
import io.github.xgl34222220.ziyu.RootShell
import io.github.xgl34222220.ziyu.fontMetadataWeightLabel
import org.json.JSONObject

private const val DETAILS_BRIDGE = "/data/adb/modules/ziyu/common/font_details.sh"

internal data class FontDeepMetadata(
    val title: String,
    val text: String,
    val error: String = "",
    val languages: Set<String> = emptySet(),
    val applicationLanguages: List<String> = emptyList(),
    val applicationMode: String = "",
    val colorFont: Boolean = false,
    val cjkPercent: Int? = null,
    val punctPercent: Int? = null,
    val kanaPercent: Int? = null,
    val latinPercent: Int? = null,
    val digitPercent: Int? = null,
    val hasLatin: Boolean = false,
    val hasDigit: Boolean = false,
)

internal suspend fun loadFontDeepMetadata(font: FontItem): FontDeepMetadata {
    return try {
        val result = RootShell.exec(
            "sh ${RootShell.quote(DETAILS_BRIDGE)} ${RootShell.quote(font.id)}",
            timeoutMs = 60_000L,
        )
        if (result.code != 0) error(result.stderr.ifBlank { "字体详情读取失败" })
        val root = firstMetadataJson(result.stdout)
        if (root.optString("status") != "ok") error(root.optString("message", "字体详情读取失败"))
        formatFontDeepMetadata(root.getJSONObject("data"), font.name)
    } catch (error: Throwable) {
        FontDeepMetadata(
            title = font.name,
            text = "",
            error = error.message ?: "字体详情读取失败",
        )
    }
}

internal fun formatFontDeepMetadata(data: JSONObject, fallbackName: String): FontDeepMetadata {
    val faces = data.getJSONArray("faces")
    val title = faces.optJSONObject(0)
        ?.optString("fullName", fallbackName)
        .orEmpty()
        .ifBlank { fallbackName }
    val text = buildString {
        append("文件：").append(data.optString("fileName", "未知")).append('\n')
        append("SHA-256：").append(data.optString("sha256", "未知")).append('\n')
        append("稳定文件 ID：").append(data.optString("fileUid", "未知")).append('\n')
        append("字体面数量：").append(data.optInt("faceCount", faces.length())).append('\n')
        append("文件大小：").append(formatMetadataBytes(data.optLong("bytes"))).append("\n\n")

        for (index in 0 until faces.length()) {
            val face = faces.optJSONObject(index) ?: continue
            val coverage = face.optJSONObject("coverage")
            val roles = coverage?.optJSONObject("roles")
            append("字体面 #").append(face.optInt("faceIndex", index)).append('\n')
            append("  名称：").append(face.optString("fullName", face.optString("family"))).append('\n')
            append("  Family：").append(face.optString("family", "未知")).append('\n')
            append("  Subfamily：").append(face.optString("subfamily", "未知")).append('\n')
            face.optString("postScriptName").takeIf { it.isNotBlank() }?.let {
                append("  PostScript：").append(it).append('\n')
            }
            append("  稳定 ID：").append(face.optString("uid", "未知")).append('\n')
            append("  格式：").append(face.optString("format", "未知"))
                .append(" · ").append(fontMetadataWeightLabel(face))
                .append(if (face.optBoolean("italic")) " · 斜体" else " · 正体")
                .append('\n')
            append("  字形：").append(face.optInt("glyphs"))
                .append(" · Unicode：").append(coverage?.optInt("codepoints") ?: 0)
                .append(" · CJK：").append(coverage?.optInt("cjkCount") ?: 0)
                .append('\n')

            val roleLabels = buildList {
                if (roles?.optBoolean("cjk") == true) add("中文基底")
                if (roles?.optBoolean("latin") == true) add("英文")
                if (roles?.optBoolean("digit") == true) add("数字")
            }
            append("  推荐角色：")
                .append(if (roleLabels.isEmpty()) "不满足完整角色门禁" else roleLabels.joinToString("、"))
                .append('\n')

            val color = face.optJSONObject("color")
            if (color?.optBoolean("isColor") == true) {
                val colorTables = color.optJSONArray("colorTables")
                val tableNames = List(colorTables?.length() ?: 0) { colorTables!!.optString(it) }
                    .filter { it.isNotBlank() }
                    .joinToString(" / ")
                val colorGlyphs = color.optInt("colorGlyphCount", 0)
                val palettes = color.optInt("paletteCount", 0)
                val details = buildList {
                    if (tableNames.isNotBlank()) add(tableNames)
                    if (colorGlyphs > 0) add("$colorGlyphs 个彩色字形")
                    if (palettes > 0) add("$palettes 套调色板")
                }
                append("  彩色字形：")
                    .append(if (details.isEmpty()) "支持" else details.joinToString(" · "))
                    .append('\n')
            }
            val repairedAliases = coverage?.optInt("radicalAliasesRecoverable", 0) ?: 0
            if (repairedAliases > 0) {
                append("  部首映射：自动补齐 ").append(repairedAliases).append(" 个常用汉字映射\n")
            }

            val axes = face.optJSONArray("axes")
            if (axes != null && axes.length() > 0) {
                append("  可变轴：")
                for (axisIndex in 0 until axes.length()) {
                    val axis = axes.optJSONObject(axisIndex) ?: continue
                    if (axisIndex > 0) append("；")
                    append(axis.optString("tag"))
                        .append(' ')
                        .append(trimMetadataNumber(axis.optDouble("min")))
                        .append('–')
                        .append(trimMetadataNumber(axis.optDouble("max")))
                        .append("，默认 ")
                        .append(trimMetadataNumber(axis.optDouble("default")))
                }
                append('\n')
            } else {
                append("  可变轴：无\n")
            }
            if (index < faces.length() - 1) append('\n')
        }
    }.trimEnd()
    val languages = buildSet {
        for (index in 0 until faces.length()) {
            val values = faces.optJSONObject(index)?.optJSONObject("coverage")?.optJSONArray("scriptLanguages") ?: continue
            for (item in 0 until values.length()) add(values.optString(item))
        }
    }
    val application = data.optJSONArray("applicationLanguages")
    val appCoverage = data.optJSONObject("applicationCoverage")
    val primaryCoverage = faces.optJSONObject(0)?.optJSONObject("coverage")
    val primaryRoles = primaryCoverage?.optJSONObject("roles")
    fun probePct(obj: JSONObject?, key: String): Int? {
        val probe = obj?.optJSONObject(key) ?: return null
        val req = probe.optInt("required", 0)
        if (req <= 0) return null
        return ((probe.optInt("present", 0) * 100.0) / req).toInt().coerceIn(0, 100)
    }
    fun covInt(key: String): Int? =
        if (appCoverage != null && appCoverage.has(key) && !appCoverage.isNull(key)) {
            appCoverage.optInt(key, -1).takeIf { it in 0..100 }
        } else null
    val cjkPct = covInt("cjk") ?: probePct(primaryCoverage, "cjkProbe")
    val punctPct = covInt("punctuation") ?: probePct(primaryCoverage, "punctProbe")
    val kanaPct = probePct(primaryCoverage, "kanaProbe")
        ?: if ("japanese" in languages) 100 else null
    val latinPct = covInt("latin") ?: probePct(primaryCoverage, "latinProbe")
    val digitPct = covInt("digits") ?: probePct(primaryCoverage, "digitProbe")
    return FontDeepMetadata(
        title = title,
        text = text,
        languages = languages,
        applicationMode = data.optString("applicationMode"),
        applicationLanguages = List(application?.length() ?: 0) { application!!.optString(it) },
        colorFont = data.optBoolean("colorFont", false),
        cjkPercent = cjkPct,
        punctPercent = punctPct,
        kanaPercent = kanaPct,
        latinPercent = latinPct,
        digitPercent = digitPct,
        hasLatin = primaryRoles?.optBoolean("latin") == true || (latinPct ?: 0) >= 80,
        hasDigit = primaryRoles?.optBoolean("digit") == true || (digitPct ?: 0) >= 80,
    )
}

private fun firstMetadataJson(raw: String): JSONObject {
    val line = raw.lineSequence().firstOrNull { it.trimStart().startsWith("{") }
        ?: error("模块没有返回 JSON 数据")
    return JSONObject(line.trim())
}

private fun formatMetadataBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
    else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
}

private fun trimMetadataNumber(value: Double): String {
    if (!value.isFinite()) return "0"
    val integer = value.toLong()
    return if (value == integer.toDouble()) integer.toString() else "%.2f".format(value).trimEnd('0').trimEnd('.')
}
