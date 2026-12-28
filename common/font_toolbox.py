#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Ziyu offline font toolbox using the bundled CPython, FontTools and HarfBuzz."""
from __future__ import annotations

import argparse
import json
import math
import os
from pathlib import Path
import re
import struct
import sys
import tempfile
from typing import Any

from fontTools import subset
from fontTools.pens.boundsPen import BoundsPen
from fontTools.pens.recordingPen import DecomposingRecordingPen
from fontTools.pens.transformPen import TransformPen
from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.ttLib import TTCollection, TTFont, newTable
from fontTools.ttLib.tables._c_o_l_r import LayerRecord
from fontTools.varLib.instancer import instantiateVariableFont

try:
    import font_native_instance
except ImportError:
    font_native_instance = None

MAX_FACES = 32
CJK_SAMPLE = tuple(map(ord, "的一是在不了有和人这中大为上个国我以要他时来用们生到作地于出就分对成会可主发年动同工也能下过子说产种面而方后多定行学法所民得经十三之进着等部度家电力里如水化高自二理起小物现实加量都两体制机当使点从业本去把性好应开它合还因由其些然前外天政四日那社义事平形相全表间样与关各重新线内数正心反你明看原又么利比或但质气第向道命此变条只没结解问意建月公无系军很情者最立代想已通并提直题党程展五果料象员革位入常文总次品式活设及管特件长求老头基资边流路级少图山统接知较将组见计别她手角期根论运农指几九区强放决西被干做必战先回则任取据处队南给色光门即保治北造百规热领七海口东导器压志世金增争济阶油思术极交受联什认六共权收证改清己美再采转更单风切打白教速花带安场身车例真务具万每目至达走积示议声报斗完类八离华名确才科张信马节话米整空元况今集温传土许步群广石记需段研界拉林律叫且究观越织装影算低持音众书布复容儿须际商非验连断深难近矿千周委素技备半办青省列习响约支般史感劳便团往酸历市克何除消构府称太准精值号率族维划选标写存候毛亲快效斯院查江型眼王按格养易置派层片始却专状育厂京识适属圆包火住调满县局照参红细引听该铁价严"))
LATIN_SET = set(range(0x20, 0x7F))
DIGIT_SET = set(range(0x30, 0x3A))
COLOR_UNSUPPORTED_TAGS = ("CBDT", "CBLC", "sbix", "SVG ")


def _unique_output(directory: Path, stem: str, suffix: str) -> Path:
    directory.mkdir(parents=True, exist_ok=True)
    safe_stem = re.sub(r'[\\/:*?"<>|\r\n\0]+', "_", stem).strip(" .")[:80] or "ziyu-font"
    candidate = directory / f"{safe_stem}{suffix}"
    index = 1
    while candidate.exists():
        candidate = directory / f"{safe_stem}-{index}{suffix}"
        index += 1
    return candidate


def _atomic_save(font: TTFont, output: Path) -> None:
    output.parent.mkdir(parents=True, exist_ok=True)
    fd, temp_name = tempfile.mkstemp(prefix=".ziyu-tb-", dir=output.parent)
    os.close(fd)
    temp_path = Path(temp_name)
    try:
        font.save(temp_path, reorderTables=False)
        if temp_path.stat().st_size < 128:
            raise ValueError("生成字体文件异常为空")
        os.chmod(temp_path, 0o644)
        os.replace(temp_path, output)
    finally:
        temp_path.unlink(missing_ok=True)


def _open_single(path: Path, lazy: bool = False) -> tuple[TTFont, int]:
    if not path.is_file() or path.stat().st_size < 12:
        raise ValueError(f"字体文件不可用：{path.name}")
    with path.open("rb") as stream:
        is_ttc = stream.read(4) == b"ttcf"
    face = 0 if is_ttc else -1
    kwargs: dict[str, Any] = {"lazy": lazy, "recalcTimestamp": False, "recalcBBoxes": False}
    if face >= 0:
        kwargs["fontNumber"] = face
    return TTFont(str(path), **kwargs), face


def _font_metrics_dict(font: TTFont) -> dict[str, Any]:
    head = font["head"]
    hhea = font["hhea"]
    upem = int(head.unitsPerEm) or 1000
    line_box = int(hhea.ascent) - int(hhea.descent) + int(hhea.lineGap)
    os2 = font["OS/2"] if "OS/2" in font else None
    return {
        "upem": upem,
        "headYMin": int(head.yMin),
        "headYMax": int(head.yMax),
        "hheaAscent": int(hhea.ascent),
        "hheaDescent": int(hhea.descent),
        "hheaLineGap": int(hhea.lineGap),
        "lineHeightRatio": round(line_box / upem, 3),
        "typoAscender": int(getattr(os2, "sTypoAscender", 0)) if os2 else 0,
        "typoDescender": int(getattr(os2, "sTypoDescender", 0)) if os2 else 0,
        "typoLineGap": int(getattr(os2, "sTypoLineGap", 0)) if os2 else 0,
        "winAscent": int(getattr(os2, "usWinAscent", 0)) if os2 else 0,
        "winDescent": int(getattr(os2, "usWinDescent", 0)) if os2 else 0,
        "useTypoMetrics": bool(int(getattr(os2, "fsSelection", 0)) & 128) if os2 else False,
        "weightClass": int(getattr(os2, "usWeightClass", 400)) if os2 else 400,
    }


def _axes_list(font: TTFont) -> list[dict[str, Any]]:
    if "fvar" not in font:
        return []
    return [
        {
            "tag": str(axis.axisTag),
            "min": round(float(axis.minValue), 2),
            "default": round(float(axis.defaultValue), 2),
            "max": round(float(axis.maxValue), 2),
        }
        for axis in font["fvar"].axes
    ]


def _color_tables(font: TTFont) -> list[str]:
    return [tag.strip() for tag in ("COLR", "CPAL", "CBDT", "CBLC", "sbix", "SVG ") if tag in font]


def _table_sizes(path: Path, font: TTFont) -> list[dict[str, Any]]:
    total = max(path.stat().st_size, 1)
    rows = []
    entries = getattr(getattr(font, "reader", None), "tables", {}) or {}
    for tag, entry in entries.items():
        length = int(getattr(entry, "length", 0))
        rows.append({"tag": str(tag).strip(), "bytes": length, "percent": round(length * 100.0 / total, 1)})
    rows.sort(key=lambda item: item["bytes"], reverse=True)
    return rows[:10]


def cmd_inspect(args: argparse.Namespace) -> dict[str, Any]:
    path = Path(args.font)
    with path.open("rb") as stream:
        magic = stream.read(4)
    face_count = 1
    if magic == b"ttcf":
        coll = TTCollection(str(path), lazy=True)
        try:
            face_count = len(coll.fonts)
        finally:
            coll.close()
    font, _face = _open_single(path, lazy=True)
    try:
        cmap = font.getBestCmap() or {}
        codepoints = set(cmap.keys())
        cjk_hits = sum(1 for cp in CJK_SAMPLE if cp in codepoints)
        latin_hits = sum(1 for cp in LATIN_SET if cp in codepoints)
        digit_hits = sum(1 for cp in DIGIT_SET if cp in codepoints)
        result: dict[str, Any] = {
            "file": path.name,
            "bytes": path.stat().st_size,
            "format": "TTC" if magic == b"ttcf" else ("OTF" if magic == b"OTTO" else "TTF"),
            "faceCount": face_count,
            "glyphCount": int(font["maxp"].numGlyphs) if "maxp" in font else 0,
            "unicodeCount": len(codepoints),
            "metrics": _font_metrics_dict(font),
            "axes": _axes_list(font),
            "colorTables": _color_tables(font),
            "topTables": _table_sizes(path, font),
            "coverage": {
                "cjkSample": f"{cjk_hits}/{len(CJK_SAMPLE)}",
                "latin": f"{latin_hits}/{len(LATIN_SET)}",
                "digits": f"{digit_hits}/{len(DIGIT_SET)}",
            },
        }
        if args.corpus and Path(args.corpus).is_file():
            text = Path(args.corpus).read_text(encoding="utf-8", errors="ignore")
            chars = {ord(ch) for ch in text if not ch.isspace() and not (0xE000 <= ord(ch) <= 0xF8FF)}
            missing = sorted(cp for cp in chars if cp not in codepoints)
            result["corpus"] = {
                "total": len(chars),
                "covered": len(chars) - len(missing),
                "missingCount": len(missing),
                "missingSample": "".join(chr(cp) for cp in missing[:40]),
            }
        return {"ok": True, "message": "体检完成", "data": result}
    finally:
        font.close()


def cmd_diff(args: argparse.Namespace) -> dict[str, Any]:
    path_a, path_b = Path(args.font_a), Path(args.font_b)
    font_a, _ = _open_single(path_a, lazy=True)
    font_b, _ = _open_single(path_b, lazy=True)
    try:
        cmap_a = set((font_a.getBestCmap() or {}).keys())
        cmap_b = set((font_b.getBestCmap() or {}).keys())
        only_a = sorted(cmap_a - cmap_b)
        only_b = sorted(cmap_b - cmap_a)
        return {
            "ok": True,
            "message": "对比完成",
            "data": {
                "a": {"file": path_a.name, "bytes": path_a.stat().st_size, "metrics": _font_metrics_dict(font_a), "axes": _axes_list(font_a)},
                "b": {"file": path_b.name, "bytes": path_b.stat().st_size, "metrics": _font_metrics_dict(font_b), "axes": _axes_list(font_b)},
                "sizeDelta": path_b.stat().st_size - path_a.stat().st_size,
                "onlyInACount": len(only_a),
                "onlyInBCount": len(only_b),
                "onlyInASample": "".join(chr(cp) for cp in only_a[:30] if 32 <= cp < 0xE000),
                "onlyInBSample": "".join(chr(cp) for cp in only_b[:30] if 32 <= cp < 0xE000),
            },
        }
    finally:
        font_a.close()
        font_b.close()


def _glyph_y_bounds(glyph_set: Any, glyph_name: str) -> tuple[float, float] | None:
    pen = BoundsPen(glyph_set)
    try:
        glyph_set[glyph_name].draw(pen)
    except Exception:
        return None
    if pen.bounds is None:
        return None
    return float(pen.bounds[1]), float(pen.bounds[3])


def _shift_glyf_vertical(font: TTFont, glyph_name: str, dy: int) -> bool:
    if dy == 0 or "glyf" not in font:
        return False
    glyf = font["glyf"]
    if glyph_name not in glyf.glyphs:
        return False
    glyph_set = font.getGlyphSet()
    recorder = DecomposingRecordingPen(glyph_set)
    glyph_set[glyph_name].draw(recorder)
    pen = TTGlyphPen(None)
    recorder.replay(TransformPen(pen, (1, 0, 0, 1, 0, dy)))
    new_glyph = pen.glyph()
    new_glyph.recalcBounds(glyf)
    glyf.glyphs[glyph_name] = new_glyph
    return True


def _colr_v0_layers(font: TTFont, base_name: str) -> list[str]:
    if "COLR" not in font:
        return []
    colr = font["COLR"]
    if getattr(colr, "version", 0) != 0:
        raise ValueError("暂不支持修改 COLRv1 彩色字体")
    layers = getattr(colr, "ColorLayers", {}).get(base_name, [])
    return [layer.name for layer in layers]


def cmd_colon_align(args: argparse.Namespace) -> dict[str, Any]:
    src = Path(args.font)
    offset_pct = max(-25.0, min(25.0, float(args.offset_percent)))
    font, _ = _open_single(src, lazy=False)
    try:
        if any(tag in font for tag in COLOR_UNSUPPORTED_TAGS):
            raise ValueError("位图或 SVG 彩色字体暂不支持冒号居中")
        if "glyf" not in font:
            raise ValueError("当前冒号居中仅支持 TrueType（TTF）字体")
        if "COLR" in font and getattr(font["COLR"], "version", 0) != 0:
            raise ValueError("暂不支持修改 COLRv1 彩色字体")
        cmap = font.getBestCmap() or {}
        glyph_set = font.getGlyphSet()
        digit_boxes = []
        for cp in DIGIT_SET:
            gname = cmap.get(cp)
            if gname and gname in glyph_set:
                box = _glyph_y_bounds(glyph_set, gname)
                if box is not None:
                    digit_boxes.append(box)
        if not digit_boxes:
            raise ValueError("字体缺少数字 0-9，无法计算对齐基准")
        d_min = min(b[0] for b in digit_boxes)
        d_max = max(b[1] for b in digit_boxes)
        d_center = (d_min + d_max) / 2.0
        d_height = max(d_max - d_min, 1.0)
        targets = (0x003A, 0xFF1A, 0x2236)
        moved_names: set[str] = set()
        details = []
        for cp in targets:
            base = cmap.get(cp)
            if not base or base not in glyph_set or base in moved_names:
                continue
            box = _glyph_y_bounds(glyph_set, base)
            if box is None:
                continue
            current_center = (box[0] + box[1]) / 2.0
            desired_center = d_center + d_height * (offset_pct / 100.0)
            desired_center = max(d_min + (box[1] - box[0]) / 2.0, min(d_max - (box[1] - box[0]) / 2.0, desired_center))
            dy = int(round(desired_center - current_center))
            if dy == 0:
                continue
            layers = _colr_v0_layers(font, base)
            for name in [base, *layers]:
                if name in moved_names:
                    continue
                if _shift_glyf_vertical(font, name, dy):
                    moved_names.add(name)
            details.append({"codepoint": f"U+{cp:04X}", "glyph": base, "shiftY": dy})
        if not moved_names:
            return {"ok": True, "message": "冒号已在合适位置，无需调整", "data": {"output": "", "adjusted": []}}
        out_dir = Path(args.output_dir)
        suffix = src.suffix.lower() if src.suffix.lower() in (".ttf", ".otf") else ".ttf"
        output = _unique_output(out_dir, f"{src.stem}_冒号居中", suffix)
        _atomic_save(font, output)
        return {"ok": True, "message": f"已生成 {output.name}", "data": {"output": str(output), "fileName": output.name, "adjusted": details}}
    finally:
        font.close()


def cmd_visual_tune(args: argparse.Namespace) -> dict[str, Any]:
    src = Path(args.font)
    line_scale = max(0.80, min(1.50, float(args.line_scale)))
    size_pct = max(85.0, min(115.0, float(args.size_percent)))
    default_wght = float(args.default_weight) if args.default_weight is not None else None
    font, _ = _open_single(src, lazy=True)
    try:
        head = font["head"]
        hhea = font["hhea"]
        os2 = font["OS/2"] if "OS/2" in font else None
        changes = []
        if abs(line_scale - 1.0) >= 0.005:
            hhea.ascent = max(-32768, min(32767, int(round(hhea.ascent * line_scale))))
            hhea.descent = max(-32768, min(32767, int(round(hhea.descent * line_scale))))
            hhea.lineGap = max(0, min(32767, int(round(hhea.lineGap * line_scale))))
            if os2 is not None:
                os2.sTypoAscender = max(-32768, min(32767, int(round(os2.sTypoAscender * line_scale))))
                os2.sTypoDescender = max(-32768, min(32767, int(round(os2.sTypoDescender * line_scale))))
                os2.sTypoLineGap = max(0, min(32767, int(round(os2.sTypoLineGap * line_scale))))
                os2.usWinAscent = max(0, min(65535, int(round(os2.usWinAscent * line_scale))))
                os2.usWinDescent = max(0, min(65535, int(round(os2.usWinDescent * line_scale))))
            head.yMin = max(-32768, min(32767, int(round(head.yMin * line_scale))))
            head.yMax = max(-32768, min(32767, int(round(head.yMax * line_scale))))
            changes.append(f"行高 {round(line_scale * 100)}%")
        if abs(size_pct - 100.0) >= 0.5:
            new_upem = int(round(int(head.unitsPerEm) * (100.0 / size_pct)))
            new_upem = max(16, min(16384, new_upem))
            head.unitsPerEm = new_upem
            changes.append(f"字号 {round(size_pct)}%")
        if default_wght is not None:
            if "fvar" not in font:
                raise ValueError("该字体不是可变字体，无法修改默认字重轴")
            found = False
            for axis in font["fvar"].axes:
                if axis.axisTag == "wght":
                    clamped = max(float(axis.minValue), min(float(axis.maxValue), default_wght))
                    axis.defaultValue = clamped
                    if os2 is not None:
                        os2.usWeightClass = max(100, min(900, int(round(clamped))))
                    found = True
                    changes.append(f"默认字重 {int(round(clamped))}")
                    break
            if not found:
                raise ValueError("可变字体不包含 wght 字重轴")
        if not changes:
            raise ValueError("未调整任何参数")
        out_dir = Path(args.output_dir)
        suffix = src.suffix.lower() if src.suffix.lower() in (".ttf", ".otf") else ".ttf"
        output = _unique_output(out_dir, f"{src.stem}_微调", suffix)
        _atomic_save(font, output)
        return {"ok": True, "message": f"已生成 {output.name}（{' / '.join(changes)}）", "data": {"output": str(output), "fileName": output.name, "changes": changes}}
    finally:
        font.close()


def cmd_slim(args: argparse.Namespace) -> dict[str, Any]:
    src = Path(args.font)
    before_bytes = src.stat().st_size
    font, _ = _open_single(src, lazy=False)
    try:
        opts = subset.Options()
        opts.name_IDs = ["*"]
        opts.name_languages = ["*"]
        opts.name_legacy = True
        opts.layout_features = ["*"]
        opts.notdef_outline = True
        if args.drop_legacy_tables:
            opts.drop_tables = list(opts.drop_tables) + ["DSIG", "LTSH", "hdmx", "VDMX"]
        points = set(LATIN_SET) | set(range(0x00A0, 0x0250)) | {0x2013, 0x2014, 0x2018, 0x2019, 0x201C, 0x201D, 0x2026}
        if args.keep_scripts != "latin_only":
            points |= set(range(0x2E80, 0x303F)) | set(range(0x3400, 0x4DBF)) | set(range(0x4E00, 0x9FFF)) | set(range(0xFF00, 0xFFEF))
        worker = subset.Subsetter(options=opts)
        worker.populate(unicodes=points)
        worker.subset(font)
        out_dir = Path(args.output_dir)
        suffix = src.suffix.lower() if src.suffix.lower() in (".ttf", ".otf") else ".ttf"
        output = _unique_output(out_dir, f"{src.stem}_瘦身", suffix)
        _atomic_save(font, output)
        after_bytes = output.stat().st_size
        saved_pct = round(max(0.0, (before_bytes - after_bytes) * 100.0 / max(before_bytes, 1)), 1)
        return {
            "ok": True,
            "message": f"已生成 {output.name}（节省 {saved_pct}%）",
            "data": {"output": str(output), "fileName": output.name, "beforeBytes": before_bytes, "afterBytes": after_bytes, "savedPercent": saved_pct},
        }
    finally:
        font.close()


def cmd_ttc_split(args: argparse.Namespace) -> dict[str, Any]:
    src = Path(args.font)
    out_dir = Path(args.output_dir)
    with src.open("rb") as stream:
        if stream.read(4) != b"ttcf":
            raise ValueError("所选文件不是 TTC/OTC 字体合集")
    coll = TTCollection(str(src), lazy=False)
    outputs = []
    try:
        count = len(coll.fonts)
        if not 1 <= count <= MAX_FACES:
            raise ValueError(f"字面数量异常：{count}")
        for index, font in enumerate(coll.fonts):
            ext = ".otf" if ("CFF " in font or "CFF2" in font) else ".ttf"
            out = _unique_output(out_dir, f"{src.stem}_face{index}", ext)
            _atomic_save(font, out)
            outputs.append(out.name)
    finally:
        coll.close()
    return {"ok": True, "message": f"已拆出 {len(outputs)} 个字体文件", "data": {"files": outputs}}


def cmd_vf_split(args: argparse.Namespace) -> dict[str, Any]:
    src = Path(args.font)
    out_dir = Path(args.output_dir)
    weights = sorted({int(w.strip()) for w in args.weights.split(",") if w.strip().isdigit() and 100 <= int(w.strip()) <= 900})
    if not weights:
        raise ValueError("请指定有效字重（如 300,400,500,700）")
    base_font, face = _open_single(src, lazy=True)
    try:
        if "fvar" not in base_font:
            raise ValueError("所选字体不是可变字体")
        wght_axis = next((a for a in base_font["fvar"].axes if a.axisTag == "wght"), None)
        if wght_axis is None:
            raise ValueError("所选字体不包含 wght 字重轴")
        outputs = []
        engines = []
        for weight in weights:
            target_w = max(float(wght_axis.minValue), min(float(wght_axis.maxValue), float(weight)))
            instance_font = None
            engine_used = "fonttools"
            if font_native_instance is not None:
                instance_font, detail = font_native_instance.attempt(
                    base_font, src, max(face, 0), {"wght": target_w}, "cjk", lambda: None
                )
                if instance_font is not None:
                    engine_used = detail.get("engine", "harfbuzz")
            if instance_font is None:
                full, _ = _open_single(src, lazy=False)
                instance_font = instantiateVariableFont(full, {"wght": target_w}, inplace=False)
                full.close()
            try:
                ext = ".otf" if ("CFF " in instance_font or "CFF2" in instance_font) else ".ttf"
                out = _unique_output(out_dir, f"{src.stem}_W{int(round(target_w))}", ext)
                _atomic_save(instance_font, out)
                outputs.append(out.name)
                engines.append(engine_used)
            finally:
                instance_font.close()
        return {"ok": True, "message": f"已导出 {len(outputs)} 个静态字重", "data": {"files": outputs, "engines": sorted(set(engines))}}
    finally:
        base_font.close()


def cmd_punct_tune(args: argparse.Namespace) -> dict[str, Any]:
    src = Path(args.font)
    mode = args.mode
    font, _ = _open_single(src, lazy=False)
    try:
        if any(tag in font for tag in COLOR_UNSUPPORTED_TAGS) or "glyf" not in font:
            raise ValueError("当前标点微调仅支持普通 TrueType（TTF）字体")
        cmap = font.getBestCmap() or {}
        hmtx = font["hmtx"].metrics
        glyf = font["glyf"]
        glyph_set = font.getGlyphSet()
        targets = tuple(map(ord, "，。！？；："))
        adjusted = 0
        for cp in targets:
            name = cmap.get(cp)
            if not name or name not in hmtx or name not in glyf.glyphs:
                continue
            adv, _lsb = hmtx[name]
            pen = BoundsPen(glyph_set)
            glyph_set[name].draw(pen)
            if pen.bounds is None:
                continue
            x0, _y0, x1, _y1 = pen.bounds
            ink_w = x1 - x0
            new_adv = int(round(max(ink_w * 1.15, adv * 0.78))) if mode == "squeeze" else int(adv)
            target_x0 = (new_adv - ink_w) / 2.0
            dx = int(round(target_x0 - x0))
            if dx != 0 or new_adv != adv:
                recorder = DecomposingRecordingPen(glyph_set)
                glyph_set[name].draw(recorder)
                tpen = TTGlyphPen(None)
                recorder.replay(TransformPen(tpen, (1, 0, 0, 1, dx, 0)))
                new_glyph = tpen.glyph()
                new_glyph.recalcBounds(glyf)
                glyf.glyphs[name] = new_glyph
                hmtx[name] = (new_adv, int(new_glyph.xMin))
                adjusted += 1
        if not adjusted:
            return {"ok": True, "message": "未找到可调整的中文标点", "data": {"output": "", "adjusted": 0}}
        out_dir = Path(args.output_dir)
        suffix = src.suffix.lower() if src.suffix.lower() in (".ttf", ".otf") else ".ttf"
        output = _unique_output(out_dir, f"{src.stem}_标点微调", suffix)
        _atomic_save(font, output)
        return {"ok": True, "message": f"已生成 {output.name}（调整 {adjusted} 个标点）", "data": {"output": str(output), "fileName": output.name, "adjusted": adjusted}}
    finally:
        font.close()


def _parse_hex_rgba(raw: str) -> tuple[int, int, int, int]:
    cleaned = raw.strip().lstrip("#")
    if len(cleaned) == 6:
        r, g, b = int(cleaned[0:2], 16), int(cleaned[2:4], 16), int(cleaned[4:6], 16)
        return r, g, b, 255
    if len(cleaned) == 8:
        a, r, g, b = int(cleaned[0:2], 16), int(cleaned[2:4], 16), int(cleaned[4:6], 16), int(cleaned[6:8], 16)
        return r, g, b, a
    raise ValueError("颜色格式需为 #RRGGBB 或 #AARRGGBB")


def cmd_char_color(args: argparse.Namespace) -> dict[str, Any]:
    src = Path(args.font)
    chars = [ch for ch in args.chars if not ch.isspace()]
    if not chars:
        raise ValueError("请输入至少一个需要着色的字符")
    rgba = _parse_hex_rgba(args.color)
    font, _ = _open_single(src, lazy=False)
    try:
        if any(tag in font for tag in COLOR_UNSUPPORTED_TAGS):
            raise ValueError("位图或 SVG 彩色字体暂不支持叠加单色")
        if "COLR" in font and getattr(font["COLR"], "version", 0) != 0:
            raise ValueError("暂不支持修改 COLRv1 彩色字体")
        cmap = font.getBestCmap() or {}
        if "CPAL" not in font:
            cpal = newTable("CPAL")
            cpal.version = 0
            cpal.numPaletteEntries = 1
            from fontTools.ttLib.tables._c_p_a_l import Color
            cpal.palettes = [[Color(blue=rgba[2], green=rgba[1], red=rgba[0], alpha=rgba[3])]]
            font["CPAL"] = cpal
            color_idx = 0
        else:
            from fontTools.ttLib.tables._c_p_a_l import Color
            cpal = font["CPAL"]
            color_idx = len(cpal.palettes[0])
            for pal in cpal.palettes:
                pal.append(Color(blue=rgba[2], green=rgba[1], red=rgba[0], alpha=rgba[3]))
            cpal.numPaletteEntries = len(cpal.palettes[0])
        if "COLR" not in font:
            colr = newTable("COLR")
            colr.version = 0
            colr.ColorLayers = {}
            font["COLR"] = colr
        else:
            colr = font["COLR"]
        colored = 0
        for ch in dict.fromkeys(chars):
            gname = cmap.get(ord(ch))
            if not gname:
                continue
            colr.ColorLayers[gname] = [LayerRecord(name=gname, colorID=color_idx)]
            colored += 1
        if not colored:
            raise ValueError("字体中未包含所输入的字符")
        out_dir = Path(args.output_dir)
        suffix = src.suffix.lower() if src.suffix.lower() in (".ttf", ".otf") else ".ttf"
        output = _unique_output(out_dir, f"{src.stem}_着色", suffix)
        _atomic_save(font, output)
        return {"ok": True, "message": f"已生成 {output.name}（着色 {colored} 个字符）", "data": {"output": str(output), "fileName": output.name, "colored": colored}}
    finally:
        font.close()


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)

    p = sub.add_parser("inspect")
    p.add_argument("font")
    p.add_argument("--corpus", default="")

    p = sub.add_parser("diff")
    p.add_argument("font_a")
    p.add_argument("font_b")

    p = sub.add_parser("colon-align")
    p.add_argument("font")
    p.add_argument("output_dir")
    p.add_argument("--offset-percent", default="0")

    p = sub.add_parser("visual-tune")
    p.add_argument("font")
    p.add_argument("output_dir")
    p.add_argument("--line-scale", default="1.0")
    p.add_argument("--size-percent", default="100")
    p.add_argument("--default-weight", default=None)

    p = sub.add_parser("slim")
    p.add_argument("font")
    p.add_argument("output_dir")
    p.add_argument("--keep-scripts", choices=("cjk_latin", "latin_only"), default="cjk_latin")
    p.add_argument("--drop-legacy-tables", action="store_true")

    p = sub.add_parser("ttc-split")
    p.add_argument("font")
    p.add_argument("output_dir")

    p = sub.add_parser("vf-split")
    p.add_argument("font")
    p.add_argument("output_dir")
    p.add_argument("weights")

    p = sub.add_parser("punct-tune")
    p.add_argument("font")
    p.add_argument("output_dir")
    p.add_argument("--mode", choices=("center", "squeeze"), default="center")

    p = sub.add_parser("char-color")
    p.add_argument("font")
    p.add_argument("output_dir")
    p.add_argument("chars")
    p.add_argument("color")

    args = parser.parse_args()
    handlers = {
        "inspect": cmd_inspect,
        "diff": cmd_diff,
        "colon-align": cmd_colon_align,
        "visual-tune": cmd_visual_tune,
        "slim": cmd_slim,
        "ttc-split": cmd_ttc_split,
        "vf-split": cmd_vf_split,
        "punct-tune": cmd_punct_tune,
        "char-color": cmd_char_color,
    }
    try:
        res = handlers[args.command](args)
        print(json.dumps({"status": "ok", "message": res.get("message", ""), "data": res.get("data", {})}, ensure_ascii=False))
        return 0
    except Exception as error:
        print(json.dumps({"status": "error", "message": str(error)}, ensure_ascii=False))
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
