#!/usr/bin/env python3
"""Ziyu full composite font builder.

The CJK font is kept as the complete base. Latin and digit glyph outlines are
copied into glyph slots which already exist in the base font, so the output
retains one complete cmap and does not depend on Android fallback behavior.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import gc
import os
import sys
import tempfile
import time
from pathlib import Path
from typing import Iterable

from font_ligatures import plan_latin_ligatures

from fontTools.pens.boundsPen import BoundsPen
from fontTools.pens.cu2quPen import Cu2QuPen
from fontTools.pens.qu2cuPen import Qu2CuPen
from fontTools.pens.recordingPen import DecomposingRecordingPen
from fontTools.pens.t2CharStringPen import T2CharStringPen
from fontTools.pens.transformPen import TransformPen
from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.ttLib import TTCollection, TTFont

from composite_layout import (LayoutProbes, _role_transform, clear_imported_metric_variations,
                              enclose_imported_bounds, manual_tune)

_parent_common = str(Path(__file__).resolve().parents[1])
if _parent_common not in sys.path:
    sys.path.append(_parent_common)

from composite_charset import (
    CJK_PROBES,
    DIGIT_CODEPOINTS,
    DIGIT_PROBES,
    LATIN_CODEPOINTS,
    LATIN_PROBES,
    SUPPLEMENTAL_DIGIT_SYMBOLS,
    SUPPLEMENTAL_LATIN_SYMBOLS,
    apply_role_glyphs,
    prune_empty_cmap_entries,
    score_face_for_role,
)
from font_space_compat import ensure_space_glyphs

try:
    import font_color_compat as _color_compat
except ImportError:
    _color_compat = None

REQUIRED_LATIN = set(LATIN_PROBES)
REQUIRED_DIGITS = set(DIGIT_PROBES)


def _progress(path: str | None, stage: str, message: str, percent: int) -> None:
    task = os.environ.get("ZIYU_MIX_PARENT_TASK")
    marker = os.environ.get("ZIYU_MIX_CANCEL_FILE")
    if task and marker and Path(marker).is_file():
        if f"task={task}" in Path(marker).read_text(encoding="utf-8").splitlines():
            raise CompositeError("组合任务已取消")
    if not path:
        return
    target = Path(path)
    target.parent.mkdir(parents=True, exist_ok=True)
    temp = target.with_name(target.name + f".{os.getpid()}.tmp")
    payload = {"stage": stage, "message": message, "percent": int(percent), "time": int(time.time())}
    temp.write_text(json.dumps(payload, ensure_ascii=False, separators=(",", ":")), encoding="utf-8")
    os.replace(temp, target)


class CompositeError(RuntimeError):
    pass


def _sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fp:
        for block in iter(lambda: fp.read(1024 * 1024), b""):
            h.update(block)
    return h.hexdigest()


def _is_collection(path: Path) -> bool:
    with path.open("rb") as fp:
        return fp.read(4) == b"ttcf"


def _font_weight(font: TTFont) -> int:
    try:
        return int(font["OS/2"].usWeightClass)
    except Exception:
        return 400


def _score_face(font: TTFont, role: str, target_weight: int) -> tuple[int, int, int, int, int]:
    return score_face_for_role(font, role, target_weight)


def _pick_face(path: Path, role: str, target_weight: int, requested: int | None) -> int:
    if not _is_collection(path):
        return -1
    coll = TTCollection(str(path), lazy=True)
    try:
        count = len(coll.fonts)
    finally:
        coll.close()
    if requested is not None:
        if requested < 0 or requested >= count:
            raise CompositeError(f"{path.name} 的字体面索引 {requested} 超出范围（共 {count} 个）")
        return requested
    best: tuple[tuple[int, int], int] | None = None
    for index in range(count):
        font = TTFont(str(path), fontNumber=index, lazy=True, recalcTimestamp=False)
        try:
            score = _score_face(font, role, target_weight)
        finally:
            font.close()
        if best is None or score > best[0]:
            best = (score, index)
    if best is None or best[0][0] == 0:
        raise CompositeError(f"无法从 {path.name} 中找到适合的{role}字体面")
    return best[1]


def _load_font(
    path: Path, role: str, target_weight: int, requested_face: int | None
) -> tuple[TTFont, int, dict[str, float] | None]:
    face = _pick_face(path, role, target_weight, requested_face)
    kwargs = {"lazy": True, "recalcTimestamp": False, "recalcBBoxes": False}
    if face >= 0:
        kwargs["fontNumber"] = face
    font = TTFont(str(path), **kwargs)
    location: dict[str, float] | None = None
    if "fvar" in font:
        location = {}
        for axis in font["fvar"].axes:
            value = axis.defaultValue
            if axis.axisTag == "wght":
                value = max(axis.minValue, min(axis.maxValue, target_weight))
            location[axis.axisTag] = float(value)
    return font, face, location


def _outline_kind(font: TTFont) -> str:
    if "glyf" in font:
        return "glyf"
    if "CFF " in font:
        return "cff"
    if "CFF2" in font:
        return "cff2"
    raise CompositeError("字体不包含受支持的 glyf、CFF 或 CFF2 轮廓")


def _draw_decomposed(glyph_set, glyph_name: str, destination_pen, scale: float, y_shift: float) -> None:
    recorder = DecomposingRecordingPen(glyph_set)
    glyph_set[glyph_name].draw(recorder)
    recorder.replay(TransformPen(destination_pen, (scale, 0, 0, scale, 0, y_shift)))


def _replace_glyf(base: TTFont, src: TTFont, src_glyph_set, base_name: str, src_name: str, scale: float, y_shift: float) -> None:
    pen = TTGlyphPen(None)
    source_kind = _outline_kind(src)
    output_pen = Cu2QuPen(
        pen,
        max_err=max(0.5, base["head"].unitsPerEm / 2000),
        reverse_direction=source_kind in {"cff", "cff2"},
    )
    _draw_decomposed(src_glyph_set, src_name, output_pen, scale, y_shift)
    # TTGlyphPen 生成的新 glyph 默认没有 xMin/yMin/xMax/yMax。
    # 当 TTFont 以 recalcBBoxes=False 保存时，FontTools 会直接读取这些字段；
    # glyf 中文基底因此会在保存阶段抛出 KeyError("xMin")。
    glyph = pen.glyph()
    base["glyf"][base_name] = glyph
    glyph.recalcBounds(base["glyf"])
    if not hasattr(glyph, "xMin"):
        # 空格等空轮廓不会产生边界，显式补零以保证序列化安全。
        glyph.xMin = glyph.yMin = glyph.xMax = glyph.yMax = 0
    enclose_imported_bounds(base, (glyph.xMin, glyph.yMin, glyph.xMax, glyph.yMax))
    if "gvar" in base:
        base["gvar"].variations.pop(base_name, None)


def _replace_cff(base: TTFont, src: TTFont, src_glyph_set, base_name: str, src_name: str, scale: float, y_shift: float, width: int) -> None:
    tag = "CFF " if "CFF " in base else "CFF2"
    cff = base[tag].cff
    top = cff.topDictIndex[0]
    _old, selector = top.CharStrings.getItemAndSelector(base_name)
    if hasattr(top, "FDArray"):
        private = top.FDArray[selector or 0].Private
    else:
        private = top.Private
    is_cff2 = tag == "CFF2"
    pen = T2CharStringPen(None if is_cff2 else width, None, CFF2=is_cff2)
    source_kind = _outline_kind(src)
    output_pen = Qu2CuPen(
        pen,
        max_err=max(0.5, base["head"].unitsPerEm / 2000),
        all_cubic=True,
        reverse_direction=source_kind == "glyf",
    )
    _draw_decomposed(src_glyph_set, src_name, output_pen, scale, y_shift)
    char_string = pen.getCharString(private=private, globalSubrs=cff.GlobalSubrs)
    if selector is not None:
        char_string.fdSelectIndex = selector
    top.CharStrings[base_name] = char_string
    enclose_imported_bounds(base, char_string.calcBounds(top.CharStrings))


def _replace_codepoints(
    base: TTFont,
    src: TTFont,
    codepoints: Iterable[int],
    role: str,
    location: dict[str, float] | None = None,
    required: set[int] | None = None,
    transform: tuple[float, float] | None = None,
    tune: tuple[int, int] = (0, 0),
    *,
    fill_only: bool = False,
    allow_ligatures: bool = True,
    return_stats: bool = False,
):
    count, missing, stats = apply_role_glyphs(
        base,
        src,
        codepoints,
        role,
        location=location,
        required=required,
        transform=transform,
        tune=tune,
        outline_kind_fn=_outline_kind,
        role_transform_fn=_role_transform,
        replace_glyf_fn=_replace_glyf,
        replace_cff_fn=_replace_cff,
        clear_variations_fn=clear_imported_metric_variations,
        plan_ligatures_fn=plan_latin_ligatures,
        color_compat=_color_compat,
        error_cls=CompositeError,
        fill_only=fill_only,
        allow_ligatures=allow_ligatures,
    )
    if return_stats:
        return count, missing, stats
    return count, missing


_WEIGHT_ROLES = {
    100: "Thin",
    200: "ExtraLight",
    300: "Light",
    400: "Regular",
    500: "Medium",
    600: "SemiBold",
    700: "Bold",
    800: "ExtraBold",
    900: "Black",
}


def _apply_weight_class(font: TTFont, weight_class: int | None) -> None:
    if weight_class is None:
        return
    clamped = max(1, min(1000, int(weight_class)))
    if "OS/2" in font:
        os2 = font["OS/2"]
        os2.usWeightClass = clamped
        fs = int(getattr(os2, "fsSelection", 0))
        if clamped >= 700:
            fs = (fs | 0x20) & ~0x40
        else:
            fs &= ~0x20
            if clamped == 400 and not (fs & 0x01):
                fs |= 0x40
            else:
                fs &= ~0x40
        os2.fsSelection = fs
    if "head" in font:
        mac = int(getattr(font["head"], "macStyle", 0))
        if clamped >= 700:
            mac |= 0x01
        else:
            mac &= ~0x01
        font["head"].macStyle = mac


def _set_names(font: TTFont, weight_class: int | None = None) -> None:
    if weight_class is not None:
        role = _WEIGHT_ROLES.get(int(weight_class), "Regular")
        full = "Ziyu Composite" if role == "Regular" else f"Ziyu Composite {role}"
        ps = f"ZiyuComposite-{role}"
        replacements = {1: "Ziyu Composite", 2: role, 4: full, 6: ps, 16: "Ziyu Composite", 17: role}
    else:
        replacements = {1: "Ziyu Composite", 4: "Ziyu Composite", 6: "ZiyuComposite"}
    if "name" not in font:
        return
    for record in font["name"].names:
        if record.nameID not in replacements:
            continue
        text = replacements[record.nameID]
        try:
            record.string = text.encode(record.getEncoding())
        except Exception:
            record.string = text.encode("utf-16-be")


def _validate_output(path: Path) -> dict[str, object]:
    file_size = path.stat().st_size
    font = TTFont(str(path), lazy=True, recalcTimestamp=False)
    try:
        required_tables = {"head", "maxp", "cmap", "hhea", "hmtx"}
        if not required_tables.issubset(font.keys()):
            raise CompositeError("复合字体缺少必要的 SFNT 表")
        for entry in font.reader.tables.values():
            if entry.offset < 0 or entry.length < 0 or entry.offset + entry.length > file_size:
                raise CompositeError("复合字体表目录越过文件边界")
        num_glyphs = int(font["maxp"].numGlyphs)
        if num_glyphs <= 0 or num_glyphs != len(font.getGlyphOrder()):
            raise CompositeError("复合字体字形数量无效")
        cmap = font.getBestCmap() or {}
        required = {"cjk": ord("中"), "latin": ord("A"), "digit": ord("1")}
        missing = [role for role, cp in required.items() if cp not in cmap]
        if missing:
            raise CompositeError("复合字体缺少必要字符：" + ", ".join(missing))
        glyph_set = font.getGlyphSet()
        bounds = {}
        for role, cp in required.items():
            glyph_name = cmap[cp]
            if glyph_name == ".notdef" or glyph_name not in glyph_set:
                raise CompositeError(f"复合字体的 {role} 字形映射无效")
            pen = BoundsPen(glyph_set)
            glyph_set[glyph_name].draw(pen)
            if pen.bounds is None:
                raise CompositeError(f"复合字体的 {role} 字形为空")
            bounds[role] = list(pen.bounds)
        return {
            "tables": list(font.keys()),
            "glyphs": num_glyphs,
            "coverage": len(cmap),
            "bounds": bounds,
            "upem": int(font["head"].unitsPerEm),
        }
    finally:
        font.close()


def build(args: argparse.Namespace) -> dict[str, object]:
    cjk_path, latin_path, digit_path, output = map(Path, (args.cjk, args.latin, args.digit, args.output))
    for path, label in ((cjk_path, "中文"), (latin_path, "英文"), (digit_path, "数字")):
        if not path.is_file() or path.stat().st_size < 12:
            raise CompositeError(f"{label}字体文件不可用：{path}")
    _progress(args.progress, "load-cjk", "正在读取中文基底", 5)
    base, cjk_face, _cjk_location = _load_font(cjk_path, "cjk", args.weight, args.cjk_face)
    tune = manual_tune(getattr(args, "latin_size", 0), getattr(args, "latin_offset", 0))
    latin = digit = None
    latin_face = digit_face = -1
    try:
        if _color_compat is not None:
            _color_compat.repair_cmap_aliases(base)
        base_probes = LayoutProbes(base)
        if not all(cp in base_probes.cmap for cp in (ord("中"), ord("A"), ord("1"))):
            raise CompositeError("中文基础字体必须同时包含中文、英文字母和数字，才能安全生成完整复合字体")
        _progress(args.progress, "latin", "正在导入英文字形", 20)
        latin, latin_face, latin_location = _load_font(latin_path, "latin", args.weight, args.latin_face)
        latin_glyph_set = latin.getGlyphSet(location=latin_location) if latin_location else latin.getGlyphSet()
        latin_transform = _role_transform(base, latin, latin_glyph_set, "latin", tune, base_probes)
        digit, digit_face, digit_location = _load_font(digit_path, "digit", args.weight, args.digit_face)
        same_donor = (digit_face == latin_face and digit_location == latin_location
                      and digit_path.stat().st_size == latin_path.stat().st_size
                      and _sha256(digit_path) == _sha256(latin_path))
        if same_donor:
            digit_transform = latin_transform
        else:
            digit_glyph_set = digit.getGlyphSet(location=digit_location) if digit_location else digit.getGlyphSet()
            digit_transform = _role_transform(base, digit, digit_glyph_set, "digit", tune, base_probes)
            del digit_glyph_set
        # All measurements describe the original base; release before mutation.
        del latin_glyph_set, base_probes
        latin_replaced, latin_missing, latin_stats = _replace_codepoints(
            base, latin, LATIN_CODEPOINTS, "latin", latin_location, REQUIRED_LATIN, latin_transform, tune,
            return_stats=True)
        latin_sup_filled, _latin_sup_missing, latin_sup_stats = _replace_codepoints(
            base, latin, SUPPLEMENTAL_LATIN_SYMBOLS - SUPPLEMENTAL_DIGIT_SYMBOLS, "latin",
            latin_location, None, latin_transform, tune,
            fill_only=True, allow_ligatures=False, return_stats=True)
        latin.close(); latin = None; gc.collect()
        _progress(args.progress, "digit", "正在导入数字字形", 52)
        digit_replaced, digit_missing, digit_stats = _replace_codepoints(
            base, digit, DIGIT_CODEPOINTS, "digit", digit_location, REQUIRED_DIGITS, digit_transform, tune,
            return_stats=True)
        digit_sup_filled, _digit_sup_missing, digit_sup_stats = _replace_codepoints(
            base, digit, SUPPLEMENTAL_DIGIT_SYMBOLS | SUPPLEMENTAL_LATIN_SYMBOLS, "digit",
            digit_location, None, digit_transform, tune,
            fill_only=True, allow_ligatures=False, return_stats=True)
        digit.close(); digit = None; gc.collect()
        if latin_replaced < 52:
            raise CompositeError(f"英文替换数量异常（仅 {latin_replaced} 个）")
        if digit_replaced < 10:
            raise CompositeError(f"数字替换数量异常（仅 {digit_replaced} 个）")
        empty_cmap_pruned = prune_empty_cmap_entries(base)
        space_compatibility = ensure_space_glyphs(base)
        for tag in ("DSIG", "LTSH", "hdmx", "VDMX"):
            if tag in base:
                del base[tag]
        set_weight_class = getattr(args, "set_weight_class", None)
        _apply_weight_class(base, set_weight_class)
        _set_names(base, set_weight_class)
        _progress(args.progress, "save", "正在写入完整复合字体", 68)
        output.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.NamedTemporaryFile(prefix=output.name + ".", suffix=".tmp", dir=output.parent, delete=False) as temp:
            temp_path = Path(temp.name)
        try:
            base.save(str(temp_path), reorderTables=False)
            base.close()
            base = None
            gc.collect()
            _progress(args.progress, "validate", "正在验证复合字体", 90)
            validation = _validate_output(temp_path)
            os.chmod(temp_path, 0o644)
            os.replace(temp_path, output)
            _progress(args.progress, "done", "完整复合字体已生成", 100)
        finally:
            temp_path.unlink(missing_ok=True)
        all_stats = (latin_stats, latin_sup_stats, digit_stats, digit_sup_stats)
        result = {
            "status": "ok",
            "output": str(output),
            "sha256": _sha256(output),
            "size": output.stat().st_size,
            "faces": {"cjk": cjk_face, "latin": latin_face, "digit": digit_face},
            "replaced": {"latin": latin_replaced, "digit": digit_replaced},
            "added": {"latin": latin_stats["added"], "digit": digit_stats["added"]},
            "symbolsFilled": {"latin": latin_sup_filled, "digit": digit_sup_filled},
            "skippedEmptyDonor": sum(item["skippedEmptyDonor"] for item in all_stats),
            "aliasesIsolated": sum(item["aliasesIsolated"] for item in all_stats),
            "dependenciesProtected": sum(item["dependenciesProtected"] for item in all_stats),
            "emptyCmapPruned": empty_cmap_pruned,
            "spaceCompatibility": space_compatibility,
            "missingCounts": {"latin": len(latin_missing), "digit": len(digit_missing)},
            "validation": validation,
        }
        if any(tune):
            result["manualTune"] = {"latinSizePercent": tune[0], "latinOffsetPercent": tune[1]}
        return result
    finally:
        if base is not None: base.close()
        if latin is not None: latin.close()
        if digit is not None: digit.close()


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument("--cjk", required=True)
    parser.add_argument("--latin", required=True)
    parser.add_argument("--digit", required=True)
    parser.add_argument("--output", required=True)
    parser.add_argument("--weight", type=int, default=400)
    parser.add_argument("--set-weight-class", type=int)
    parser.add_argument("--cjk-face", type=int)
    parser.add_argument("--latin-face", type=int)
    parser.add_argument("--digit-face", type=int)
    parser.add_argument("--progress")
    parser.add_argument("--latin-size", type=int, default=0)
    parser.add_argument("--latin-offset", type=int, default=0)
    return parser.parse_args()


def main() -> int:
    from font_instance import report_error
    args = None
    try:
        args = parse_args()
        result = build(args)
        print(json.dumps(result, ensure_ascii=False, separators=(",", ":")))
        return 0
    except MemoryError as exc:
        return report_error(exc, "生成复合字体时内存不足，请更换体积较小的中文字体后重试",
                            "FONT_COMPOSITE_MEMORY", 12, args, stage="font-composite")
    except Exception as exc:
        return report_error(exc, str(exc) or exc.__class__.__name__,
                            "FONT_COMPOSITE_ERROR", 1, args, stage="font-composite")


if __name__ == "__main__":
    raise SystemExit(main())
