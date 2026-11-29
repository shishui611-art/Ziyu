#!/usr/bin/env python3
"""Shared codepoint definitions and glyph-safety guards for Ziyu composite fonts.

Centralizes Latin/digit/supplemental symbol ranges, TTC face scoring, empty-outline
detection, cmap empty-placeholder pruning, shared-alias isolation, TrueType
composite-component dependency protection, and safe static glyph appending.
"""
from __future__ import annotations

from copy import deepcopy
import struct
import unicodedata
from typing import Any, Callable, Iterable

from fontTools.pens.boundsPen import BoundsPen
from fontTools.ttLib import TTFont

LATIN_CODEPOINTS: frozenset[int] = frozenset(
    set(range(0x0020, 0x0030))
    | set(range(0x003A, 0x007F))
    | set(range(0x00A0, 0x0250))
    | set(range(0x0300, 0x0370))
    | set(range(0x1E00, 0x1F00))
    | set(range(0x2000, 0x2070))
    | set(range(0x20A0, 0x20D0))
    | set(range(0x2100, 0x2150))
    | set(range(0xFB00, 0xFB07))
)

DIGIT_CODEPOINTS: frozenset[int] = frozenset(
    set(range(0x0030, 0x003A))
    | set(range(0xFF10, 0xFF1A))
    | {0x00B2, 0x00B3, 0x00B9}
    | set(range(0x2070, 0x207A))
    | set(range(0x2080, 0x208A))
)

LATIN_CODEPOINTS = LATIN_CODEPOINTS - DIGIT_CODEPOINTS

# Symbols filled ONLY when absent (or empty placeholder) in the CJK base so the
# CJK base keeps its own harmonious punctuation/symbol design when present.
SUPPLEMENTAL_DIGIT_SYMBOLS: frozenset[int] = frozenset(
    (
        set(range(0x2150, 0x2190))  # Number Forms (fractions, Roman numerals)
        | {0x2212, 0x2215, 0x2219, 0x2236}  # minus, division slash, bullet op, ratio/time colon
    )
    - LATIN_CODEPOINTS
    - DIGIT_CODEPOINTS
)

SUPPLEMENTAL_LATIN_SYMBOLS: frozenset[int] = frozenset(
    (
        set(range(0x2190, 0x2200))  # Arrows
        | set(range(0x2200, 0x2300))  # Mathematical Operators
        | set(range(0x2460, 0x2500))  # Enclosed Alphanumerics (circled numbers/letters)
        | set(range(0x25A0, 0x2600))  # Geometric Shapes
        | set(range(0x2600, 0x2700))  # Miscellaneous Symbols
        | set(range(0x2700, 0x27C0))  # Dingbats
        | set(range(0xFF01, 0xFF10))  # Fullwidth ASCII punctuation
        | set(range(0xFF1A, 0xFF21))
        | set(range(0xFF3B, 0xFF41))
        | set(range(0xFF5B, 0xFF66))
    )
    - LATIN_CODEPOINTS
    - DIGIT_CODEPOINTS
)

SUPPLEMENTAL_SYMBOL_CODEPOINTS: frozenset[int] = SUPPLEMENTAL_DIGIT_SYMBOLS | SUPPLEMENTAL_LATIN_SYMBOLS
DONOR_SUBSET_CODEPOINTS: frozenset[int] = LATIN_CODEPOINTS | DIGIT_CODEPOINTS | SUPPLEMENTAL_SYMBOL_CODEPOINTS

CJK_PROBES: tuple[int, ...] = tuple(map(ord, "中文字体系统默认洛书汉字国一的。"))
LATIN_PROBES: tuple[int, ...] = tuple(map(ord, "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"))
DIGIT_PROBES: tuple[int, ...] = tuple(map(ord, "0123456789"))
CORE_ASCII_ALNUM: frozenset[int] = frozenset(LATIN_PROBES) | frozenset(DIGIT_PROBES)

# Printable/mark codepoints that are legitimately blank by Unicode specification.
BLANK_PRINTABLE_CODEPOINTS: frozenset[int] = frozenset(
    {
        0x034F,  # COMBINING GRAPHEME JOINER
        0x115F,
        0x1160,
        0x3164,
        0xFFA0,  # Hangul fillers
        0x17B4,
        0x17B5,  # Khmer inherent vowels
        0x180B,
        0x180C,
        0x180D,
        0x180F,  # Mongolian free variation selectors
        0x2800,  # BRAILLE PATTERN BLANK
        *range(0xFE00, 0xFE10),  # Variation Selectors
        *range(0xE0100, 0xE01F0),  # Variation Selectors Supplement
    }
)

_BITMAP_OR_SVG_TABLES = ("CBDT", "CBLC", "sbix", "EBDT", "EBLC", "SVG ")
MAX_SAFE_GLYPH_COUNT = 0xFFF0


def is_invisible_codepoint(cp: int) -> bool:
    """Return True if cp is legitimately whitespace, control, format, or blank-by-design."""
    if cp < 0 or cp > 0x10FFFF:
        return True
    if cp in BLANK_PRINTABLE_CODEPOINTS:
        return True
    cat = unicodedata.category(chr(cp))
    return cat in ("Cc", "Cf", "Zs", "Zl", "Zp")


def is_prunable_visible_codepoint(cp: int) -> bool:
    """Return True if cp is an assigned visible character that must not stay mapped to an empty glyph."""
    if cp < 0 or cp > 0x10FFFF or cp in BLANK_PRINTABLE_CODEPOINTS:
        return False
    cat = unicodedata.category(chr(cp))
    return bool(cat) and cat[0] in ("L", "M", "N", "P", "S")


def count_core_han_in_cmap(cmap: dict[int, str] | Iterable[int]) -> int:
    return sum(1 for cp in cmap if 0x3400 <= cp <= 0x4DBF or 0x4E00 <= cp <= 0x9FFF)


def score_face_for_role(font: TTFont, role: str, target_weight: int) -> tuple[int, int, int, int, int]:
    """Score a TTC face by probe coverage, CJK breadth, weight match, and total cmap size."""
    from font_face_weight import weight_distance

    cmap = font.getBestCmap() or {}
    if role == "cjk":
        hits = sum(1 for cp in CJK_PROBES if cp in cmap)
        han = count_core_han_in_cmap(cmap)
        # Prefer substantial CJK faces over tiny UI subsets before comparing weight distance.
        substantial = 1 if han >= 3000 else 0
        return (hits, substantial, -weight_distance(font, target_weight), han, len(cmap))
    probes = LATIN_PROBES if role == "latin" else DIGIT_PROBES
    hits = sum(1 for cp in probes if cp in cmap)
    return (hits, 1, -weight_distance(font, target_weight), len(cmap), 0)


def _has_opaque_color_or_bitmap(font: TTFont) -> bool:
    if any(tag in font for tag in _BITMAP_OR_SVG_TABLES):
        return True
    if "COLR" in font and getattr(font["COLR"], "version", 0) != 0:
        return True
    return False


def _colr_v0_has_glyph(font: TTFont, glyph_name: str) -> bool:
    if "COLR" not in font or getattr(font["COLR"], "version", 0) != 0:
        return False
    layers = getattr(font["COLR"], "ColorLayers", None)
    return isinstance(layers, dict) and bool(layers.get(glyph_name))


def _bounds_have_ink(bounds: tuple[float, float, float, float] | None) -> bool:
    if bounds is None:
        return False
    return bounds[2] > bounds[0] or bounds[3] > bounds[1]


def glyph_has_ink(
    font: TTFont,
    glyph_name: str | None,
    glyph_set: Any = None,
    *,
    _seen: set[str] | None = None,
    _lazy_glyph_set: list[Any] | None = None,
) -> bool:
    """Return True if glyph_name renders visible ink (outline, color layer, or bitmap).

    Fast-paths packed TrueType glyf headers and long CFF CharStrings so scanning
    30k+ CJK glyphs avoids unnecessary curve decompression.
    """
    if not glyph_name or glyph_name == ".notdef":
        return False
    if _has_opaque_color_or_bitmap(font) or _colr_v0_has_glyph(font, glyph_name):
        return True

    if glyph_set is not None:
        if glyph_name not in glyph_set:
            return False
        try:
            pen = BoundsPen(glyph_set)
            glyph_set[glyph_name].draw(pen)
            return _bounds_have_ink(pen.bounds)
        except Exception:
            return False

    if "glyf" in font:
        glyf = font["glyf"]
        if glyph_name not in glyf.glyphs:
            return False
        raw_glyph = glyf.glyphs[glyph_name]
        raw = getattr(raw_glyph, "data", None)
        if raw is not None:
            if len(raw) < 2:
                return False
            num_contours = struct.unpack_from(">h", raw, 0)[0]
            if num_contours > 0:
                return True
            if num_contours == 0:
                return False
        else:
            num_contours = getattr(raw_glyph, "numberOfContours", 0)
            if num_contours > 0:
                return True
            if num_contours == 0:
                return False

        seen = set() if _seen is None else _seen
        if glyph_name in seen:
            return False
        seen.add(glyph_name)
        try:
            unpacked = glyf[glyph_name]
            if unpacked.isComposite():
                return any(
                    glyph_has_ink(font, comp.glyphName, _seen=seen)
                    for comp in unpacked.components
                )
            return getattr(unpacked, "numberOfContours", 0) > 0
        except Exception:
            return False

    cff_tag = "CFF " if "CFF " in font else "CFF2" if "CFF2" in font else None
    if cff_tag is not None:
        char_strings = font[cff_tag].cff.topDictIndex[0].CharStrings
        if glyph_name not in char_strings:
            return False
        try:
            cs = char_strings[glyph_name]
            bytecode = getattr(cs, "bytecode", None)
            if bytecode is not None:
                if len(bytecode) <= 1:
                    return False
                if len(bytecode) > 24:
                    return True
            if _lazy_glyph_set is None:
                gs = font.getGlyphSet()
            else:
                if not _lazy_glyph_set:
                    _lazy_glyph_set.append(font.getGlyphSet())
                gs = _lazy_glyph_set[0]
            pen = BoundsPen(gs)
            gs[glyph_name].draw(pen)
            return _bounds_have_ink(pen.bounds)
        except Exception:
            return False

    return False


def prune_empty_cmap_entries(font: TTFont) -> dict[str, Any]:
    """Drop cmap entries for visible printable characters mapped to empty outlines.

    Removing broken blank-placeholder mappings lets Android's font fallback chain
    fall back cleanly to system OEM fonts instead of rendering blanks/tofu.
    """
    if "cmap" not in font:
        return {"pruned": 0, "sample": []}
    if _has_opaque_color_or_bitmap(font):
        return {"pruned": 0, "sample": [], "skippedReason": "color-or-bitmap-font"}

    uvs_bases: set[int] = set()
    for table in font["cmap"].tables:
        if table.format == 14:
            for entries in getattr(table, "uvsDict", {}).values():
                for cp, _glyph in entries:
                    uvs_bases.add(cp)

    ink_cache: dict[str, bool] = {}
    lazy_gs: list[Any] = []
    pruned: set[int] = set()

    for table in font["cmap"].tables:
        if table.format == 14 or not table.isUnicode() or not hasattr(table, "cmap"):
            continue
        to_remove: list[int] = []
        for cp, gname in table.cmap.items():
            if not is_prunable_visible_codepoint(cp):
                continue
            if cp in uvs_bases and gname != ".notdef":
                continue
            has_ink = ink_cache.get(gname)
            if has_ink is None:
                has_ink = glyph_has_ink(font, gname, _lazy_glyph_set=lazy_gs)
                ink_cache[gname] = has_ink
            if not has_ink:
                to_remove.append(cp)
        for cp in to_remove:
            del table.cmap[cp]
            pruned.add(cp)

    return {
        "pruned": len(pruned),
        "sample": [f"U+{cp:04X}" for cp in sorted(pruned)[:16]],
    }


def can_append_static_glyphs(font: TTFont, needed: int = 1) -> bool:
    if "fvar" in font or "CFF2" in font:
        return False
    if "glyf" not in font and "CFF " not in font:
        return False
    return len(font.getGlyphOrder()) + needed <= MAX_SAFE_GLYPH_COUNT


def allocate_glyph_name(font: TTFont, prefix: str, occupied: set[str]) -> str:
    """Allocate a collision-free glyph name respecting CID-keyed CFF naming."""
    top = font["CFF "].cff.topDictIndex[0] if "CFF " in font else None
    if top is not None and hasattr(top, "ROS"):
        max_cid = -1
        for name in occupied:
            if name.startswith("cid"):
                try:
                    val = int(name[3:])
                    if val > max_cid:
                        max_cid = val
                except ValueError:
                    pass
        cid = max_cid + 1
        while cid <= 0xFFFF and f"cid{cid:05d}" in occupied:
            cid += 1
        if cid > 0xFFFF:
            raise ValueError("CID 字体没有可用的字形编号")
        name = f"cid{cid:05d}"
        occupied.add(name)
        return name

    candidate = prefix
    suffix = 1
    while candidate in occupied:
        candidate = f"{prefix}_{suffix}"
        suffix += 1
    occupied.add(candidate)
    return candidate


def _ensure_post_supports_new_names(font: TTFont) -> None:
    if "post" in font and float(font["post"].formatType) not in (2.0, 3.0):
        font["post"].formatType = 2.0
        font["post"].extraNames = []
        font["post"].mapping = {}


def _unindex_cff_charstrings(char_strings: Any, old_order: list[str]) -> None:
    """Switch FontTools CFF CharStrings to name-keyed dict while preserving FDSelect."""
    if not char_strings.charStringsAreIndexed:
        return
    unindexed = {}
    for name in old_order:
        cs, sel = char_strings.getItemAndSelector(name)
        if sel is not None:
            cs.fdSelectIndex = sel
        unindexed[name] = cs
    char_strings.charStrings = unindexed
    char_strings.charStringsAreIndexed = 0


def _extend_variation_maps_for_clones(font: TTFont, old_order: list[str], helper_sources: dict[str, str]) -> None:
    if not helper_sources:
        return
    from fontTools.varLib.builder import buildVarIdxMap

    new_order = font.getGlyphOrder()
    for tag, fields in (
        ("HVAR", ("AdvWidthMap", "LsbMap", "RsbMap")),
        ("VVAR", ("AdvHeightMap", "TsbMap", "BsbMap", "VOrgMap")),
    ):
        if tag not in font:
            continue
        table = font[tag].table
        for field in fields:
            old = getattr(table, field, None)
            if old is None and field not in {"AdvWidthMap", "AdvHeightMap"}:
                continue
            original = {
                name: old.mapping[name] if old is not None else index
                for index, name in enumerate(old_order)
            }
            indices = [original[name] for name in old_order]
            indices.extend(original[src_name] for src_name in helper_sources.values())
            setattr(table, field, buildVarIdxMap(indices, new_order))


def append_placeholder_glyph(font: TTFont, new_name: str, *, reference_name: str | None = None) -> None:
    """Append an empty glyph slot into a static glyf or CFF font ready to be filled."""
    old_order = list(font.getGlyphOrder())
    new_order = old_order + [new_name]

    if "glyf" in font:
        from fontTools.pens.ttGlyphPen import TTGlyphPen

        glyph = TTGlyphPen(None).glyph()
        glyph.numberOfContours = 0
        glyph.xMin = glyph.yMin = glyph.xMax = glyph.yMax = 0
        font["glyf"][new_name] = glyph
        font.setGlyphOrder(new_order)
    elif "CFF " in font:
        from fontTools.pens.t2CharStringPen import T2CharStringPen

        cff = font["CFF "].cff
        top = cff.topDictIndex[0]
        char_strings = top.CharStrings
        _unindex_cff_charstrings(char_strings, old_order)
        selector = None
        if hasattr(top, "FDArray"):
            if reference_name and reference_name in char_strings:
                _, selector = char_strings.getItemAndSelector(reference_name)
            selector = selector or 0
            private = getattr(top.FDArray[selector], "Private", None)
        else:
            private = top.Private
        pen = T2CharStringPen(0, None, CFF2=False)
        cs = pen.getCharString(private=private, globalSubrs=cff.GlobalSubrs)
        if selector is not None:
            cs.fdSelectIndex = selector
        char_strings.charStrings[new_name] = cs
        if hasattr(top, "charset"):
            top.charset = new_order
        if hasattr(top, "FDSelect") and len(top.FDSelect) > 0:
            top.FDSelect.append(selector or 0)
        font.setGlyphOrder(new_order)
    else:
        raise ValueError("当前字体轮廓格式不支持新增字形槽")

    upem = int(font["head"].unitsPerEm) if "head" in font else 1000
    font["hmtx"].metrics[new_name] = (0, 0)
    if "vmtx" in font:
        font["vmtx"].metrics[new_name] = (upem, 0)
    if "maxp" in font:
        font["maxp"].numGlyphs = len(new_order)
    _ensure_post_supports_new_names(font)


def clone_existing_glyph(font: TTFont, orig_name: str, new_name: str) -> None:
    """Append an exact private copy of orig_name to keep unreplaced aliases/components intact."""
    old_order = list(font.getGlyphOrder())
    new_order = old_order + [new_name]

    if "glyf" in font:
        glyph = deepcopy(font["glyf"][orig_name])
        font["glyf"][new_name] = glyph
        font.setGlyphOrder(new_order)
        if "gvar" in font:
            font["gvar"].variations[new_name] = deepcopy(font["gvar"].variations.get(orig_name, []))
        _extend_variation_maps_for_clones(font, old_order, {new_name: orig_name})
    elif "CFF " in font:
        from fontTools.misc.psCharStrings import T2CharString

        cff = font["CFF "].cff
        top = cff.topDictIndex[0]
        char_strings = top.CharStrings
        _unindex_cff_charstrings(char_strings, old_order)
        orig_cs, selector = char_strings.getItemAndSelector(orig_name)
        if getattr(orig_cs, "bytecode", None) is None:
            orig_cs.compile()
        private = (
            getattr(top.FDArray[selector or 0], "Private", None)
            if hasattr(top, "FDArray")
            else top.Private
        )
        cloned = T2CharString(
            bytecode=bytes(orig_cs.bytecode),
            private=getattr(orig_cs, "private", private),
            globalSubrs=cff.GlobalSubrs,
        )
        if selector is not None:
            cloned.fdSelectIndex = selector
        char_strings.charStrings[new_name] = cloned
        if hasattr(top, "charset"):
            top.charset = new_order
        if hasattr(top, "FDSelect") and len(top.FDSelect) > 0:
            top.FDSelect.append(selector or 0)
        font.setGlyphOrder(new_order)
    else:
        raise ValueError("当前字体轮廓格式不支持复制保留字形")

    font["hmtx"].metrics[new_name] = font["hmtx"].metrics[orig_name]
    if "vmtx" in font and orig_name in font["vmtx"].metrics:
        font["vmtx"].metrics[new_name] = font["vmtx"].metrics[orig_name]
    if "COLR" in font and getattr(font["COLR"], "version", 0) == 0:
        layers = getattr(font["COLR"], "ColorLayers", None)
        if isinstance(layers, dict) and orig_name in layers:
            layers[new_name] = deepcopy(layers[orig_name])
    if "maxp" in font:
        font["maxp"].numGlyphs = len(new_order)
    _ensure_post_supports_new_names(font)


def remap_cmap_codepoint(font: TTFont, cp: int, glyph_name: str) -> None:
    """Point cp to glyph_name across all compatible Unicode cmap subtables."""
    for table in font["cmap"].tables:
        if table.format == 14 or not table.isUnicode() or not hasattr(table, "cmap"):
            continue
        if table.format in (4, 6) and cp > 0xFFFF:
            continue
        table.cmap[cp] = glyph_name


def collect_unicode_aliases(font: TTFont) -> tuple[dict[str, set[int]], set[str]]:
    """Return (glyph_name -> unicode codepoints, non-default UVS target glyph names)."""
    aliases: dict[str, set[int]] = {}
    uvs_targets: set[str] = set()
    if "cmap" not in font:
        return aliases, uvs_targets
    for table in font["cmap"].tables:
        if table.format == 14:
            for entries in getattr(table, "uvsDict", {}).values():
                for _cp, gname in entries:
                    if gname:
                        uvs_targets.add(gname)
        elif table.isUnicode() and hasattr(table, "cmap"):
            for cp, gname in table.cmap.items():
                aliases.setdefault(gname, set()).add(cp)
    return aliases, uvs_targets


def protect_glyf_composite_dependencies(
    font: TTFont,
    replacing_names: set[str],
    protected_required: frozenset[str] = frozenset(),
) -> tuple[int, set[str]]:
    """Clone components used by untouched TrueType composite glyphs before in-place replacement.

    Prevents overwriting ASCII/digit base slots from distorting or breaking untouched
    circled numbers, fractions, accented letters, Roman numerals, or unit symbols.
    Returns (helpers_created, skipped_names_when_glyph_table_full).
    """
    if "glyf" not in font or not replacing_names:
        return 0, set()
    glyf = font["glyf"]
    old_order = list(font.getGlyphOrder())
    retained: dict[str, Any] = {}
    for name in old_order:
        if name in replacing_names:
            continue
        raw = getattr(glyf.glyphs[name], "data", None)
        if raw is not None and (len(raw) < 2 or int.from_bytes(raw[:2], "big", signed=True) >= 0):
            continue
        glyph = glyf[name]
        if glyph.isComposite() and any(c.glyphName in replacing_names for c in glyph.components):
            retained[name] = deepcopy(glyph)
    if not retained:
        return 0, set()

    needed: set[str] = set()
    pending = [c.glyphName for glyph in retained.values() for c in glyph.components if c.glyphName in replacing_names]
    while pending:
        name = pending.pop()
        if name in needed:
            continue
        needed.add(name)
        glyph = glyf[name]
        if glyph.isComposite():
            pending.extend(c.glyphName for c in glyph.components if c.glyphName in replacing_names)

    if len(old_order) + len(needed) > MAX_SAFE_GLYPH_COUNT:
        return 0, {name for name in needed if name not in protected_required}

    occupied = set(old_order)
    copies: dict[str, str] = {}
    helpers: dict[str, str] = {}
    visiting: set[str] = set()

    def clone(name: str) -> str:
        if name in copies:
            return copies[name]
        if name in visiting:
            return name
        visiting.add(name)
        helper = allocate_glyph_name(font, f"ziyuDep_{len(copies)}", occupied)
        copies[name] = helper
        helpers[helper] = name
        glyph = deepcopy(glyf[name])
        if glyph.isComposite():
            for comp in glyph.components:
                if comp.glyphName in replacing_names:
                    comp.glyphName = clone(comp.glyphName)
        glyf[helper] = glyph
        font["hmtx"].metrics[helper] = font["hmtx"].metrics[name]
        if "vmtx" in font and name in font["vmtx"].metrics:
            font["vmtx"].metrics[helper] = font["vmtx"].metrics[name]
        if "gvar" in font:
            font["gvar"].variations[helper] = deepcopy(font["gvar"].variations.get(name, []))
        visiting.remove(name)
        return helper

    for glyph in retained.values():
        for comp in glyph.components:
            if comp.glyphName in replacing_names:
                comp.glyphName = clone(comp.glyphName)

    new_order = old_order + list(helpers)
    font.setGlyphOrder(new_order)
    _ensure_post_supports_new_names(font)
    _extend_variation_maps_for_clones(font, old_order, helpers)
    for name, glyph in retained.items():
        glyf[name] = glyph
    if "maxp" in font:
        font["maxp"].numGlyphs = len(new_order)
    return len(helpers), set()


def update_glyf_maxp_and_hhea(font: TTFont, glyph: Any, advance: int) -> None:
    """Keep maxp point/contour ceilings and hhea advanceWidthMax valid with recalcBBoxes=False."""
    if "hhea" in font and advance > font["hhea"].advanceWidthMax:
        font["hhea"].advanceWidthMax = int(advance)
    if "maxp" in font and hasattr(font["maxp"], "maxPoints") and "glyf" in font:
        contours = int(getattr(glyph, "numberOfContours", 0))
        if contours > 0:
            pts = len(glyph.getCoordinates(font["glyf"])[0])
            font["maxp"].maxPoints = max(int(font["maxp"].maxPoints), pts)
            font["maxp"].maxContours = max(int(font["maxp"].maxContours), contours)


def apply_role_glyphs(
    base: TTFont,
    src: TTFont,
    codepoints: Iterable[int],
    role: str,
    *,
    location: dict[str, float] | None,
    required: set[int] | None,
    transform: tuple[float, float] | None,
    tune: tuple[int, int],
    outline_kind_fn: Callable[[TTFont], str],
    role_transform_fn: Callable[..., tuple[float, float]],
    replace_glyf_fn: Callable[..., None],
    replace_cff_fn: Callable[..., None],
    clear_variations_fn: Callable[[TTFont, str], None],
    plan_ligatures_fn: Callable[..., tuple[dict[str, str], Any, Any]],
    color_compat: Any,
    error_cls: type[Exception],
    fill_only: bool = False,
    allow_ligatures: bool = True,
    allow_append: bool = True,
) -> tuple[int, list[int], dict[str, int]]:
    """Safely replace existing slots and fill missing symbols with full alias/dependency guards."""
    required = required or set()
    base_cmap = base.getBestCmap() or {}
    src_cmap = src.getBestCmap() or {}
    src_glyph_set = src.getGlyphSet(location=location) if location else src.getGlyphSet()
    base_kind = outline_kind_fn(base)
    scale, y_shift = transform or role_transform_fn(base, src, src_glyph_set, role, tune)

    aliases, uvs_targets = collect_unicode_aliases(base)
    donor_ink_cache: dict[str, bool] = {}
    base_ink_cache: dict[str, bool] = {}
    base_lazy_gs: list[Any] = []

    def donor_has_ink(gname: str) -> bool:
        val = donor_ink_cache.get(gname)
        if val is None:
            val = glyph_has_ink(src, gname, src_glyph_set)
            donor_ink_cache[gname] = val
        return val

    def base_has_ink(gname: str) -> bool:
        val = base_ink_cache.get(gname)
        if val is None:
            val = glyph_has_ink(base, gname, _lazy_glyph_set=base_lazy_gs)
            base_ink_cache[gname] = val
        return val

    missing: list[int] = []
    skipped_empty_donor = 0
    aliases_isolated = 0
    dependencies_protected = 0
    added_count = 0

    # Candidate entries: (cp, base_name_or_None, src_name, advance, lsb)
    candidates: list[tuple[int, str | None, str, int, int]] = []
    for cp in sorted(codepoints):
        src_name = src_cmap.get(cp)
        if not src_name or src_name == ".notdef":
            if cp in required:
                raise error_cls(f"源字体缺少必要字符 U+{cp:04X}")
            missing.append(cp)
            continue
        if not is_invisible_codepoint(cp) and not donor_has_ink(src_name):
            if cp in required:
                raise error_cls(f"源字体必要字符 U+{cp:04X} 的字形轮廓为空")
            skipped_empty_donor += 1
            missing.append(cp)
            continue
        base_name = base_cmap.get(cp)
        if base_name == ".notdef":
            base_name = None
        if fill_only and base_name is not None:
            if is_invisible_codepoint(cp) or base_has_ink(base_name):
                continue
        try:
            advance, lsb = src["hmtx"].metrics[src_name]
            variable_width = getattr(src_glyph_set[src_name], "width", None)
            if isinstance(variable_width, (int, float)):
                advance = variable_width
        except (KeyError, TypeError):
            if cp in required:
                raise error_cls(f"源字体缺少必要字符 U+{cp:04X} 的宽度度量")
            missing.append(cp)
            continue
        candidates.append((cp, base_name, src_name, int(round(float(advance) * scale)), int(round(float(lsb) * scale))))

    # Separate in-place writes vs appended slots, isolating shared base aliases first.
    by_base_name: dict[str, list[tuple[int, str, int, int]]] = {}
    missing_base_candidates: list[tuple[int, str, int, int]] = []
    for cp, base_name, src_name, advance, lsb in candidates:
        if base_name is None:
            missing_base_candidates.append((cp, src_name, advance, lsb))
        else:
            by_base_name.setdefault(base_name, []).append((cp, src_name, advance, lsb))

    # in_place_ops: base_name -> (rep_cp, src_name, advance, lsb, cps_in_slot)
    in_place_ops: dict[str, tuple[int, str, int, int, list[int]]] = {}
    # append_ops: list of (cp, src_name, advance, lsb, reference_base_name, is_new_missing)
    append_ops: list[tuple[int, str, int, int, str | None, bool]] = []
    occupied = set(base.getGlyphOrder())

    for base_name, group in by_base_name.items():
        # Prioritize required / core ASCII alnum to retain the original glyph slot (GSUB/kern).
        group.sort(key=lambda item: (0 if item[0] in required else 1 if item[0] in CORE_ASCII_ALNUM else 2, item[0]))
        group_cps = {item[0] for item in group}
        all_alias_cps = aliases.get(base_name, set())
        unreplaced_cps = all_alias_cps - group_cps
        has_core_alnum = any(item[0] in required or item[0] in CORE_ASCII_ALNUM for item in group)

        if base_name in uvs_targets:
            if allow_append and can_append_static_glyphs(base, 1):
                for cp, src_name, advance, lsb in group:
                    append_ops.append((cp, src_name, advance, lsb, base_name, False))
                aliases_isolated += 1
            else:
                primary = group[0]
                if primary[0] in required:
                    in_place_ops[base_name] = (primary[0], primary[1], primary[2], primary[3], [primary[0]])
                else:
                    missing.extend(item[0] for item in group)
            continue

        if unreplaced_cps:
            if has_core_alnum:
                if can_append_static_glyphs(base, 1) or ("glyf" in base and len(occupied) < MAX_SAFE_GLYPH_COUNT):
                    helper = allocate_glyph_name(base, f"ziyuAlias_{base_name}", occupied)
                    try:
                        clone_existing_glyph(base, base_name, helper)
                        for other_cp in sorted(unreplaced_cps):
                            remap_cmap_codepoint(base, other_cp, helper)
                        aliases_isolated += 1
                    except Exception:
                        if not any(item[0] in required for item in group):
                            missing.extend(item[0] for item in group)
                            continue
                elif not any(item[0] in required for item in group):
                    missing.extend(item[0] for item in group)
                    continue
            else:
                # Non-core symbol/punctuation sharing a slot with an unreplaced codepoint:
                # keep base_name untouched for the unreplaced codepoint and append a fresh slot.
                if allow_append and can_append_static_glyphs(base, 1):
                    for cp, src_name, advance, lsb in group:
                        append_ops.append((cp, src_name, advance, lsb, base_name, False))
                    aliases_isolated += 1
                else:
                    missing.extend(item[0] for item in group)
                continue

        # Assign base_name to the primary src_name; split any conflicting second src_name into a new slot.
        primary_cp, primary_src, primary_adv, primary_lsb = group[0]
        primary_cps = [primary_cp]
        secondary: list[tuple[int, str, int, int]] = []
        for cp, src_name, advance, lsb in group[1:]:
            if src_name == primary_src:
                primary_cps.append(cp)
            else:
                secondary.append((cp, src_name, advance, lsb))
        in_place_ops[base_name] = (primary_cp, primary_src, primary_adv, primary_lsb, primary_cps)
        if secondary:
            if allow_append and can_append_static_glyphs(base, 1):
                for cp, src_name, advance, lsb in secondary:
                    append_ops.append((cp, src_name, advance, lsb, base_name, False))
                aliases_isolated += 1
            else:
                for cp, _src_name, _adv, _lsb in secondary:
                    if cp in required:
                        raise error_cls(f"必要字符 U+{cp:04X} 与其他字符共享字形槽且无法拆分")
                    missing.append(cp)

    # Queue codepoints that are missing from the CJK base for safe appending on static bases.
    ref_base_name = base_cmap.get(ord("A")) or base_cmap.get(ord("0"))
    for cp, src_name, advance, lsb in missing_base_candidates:
        if allow_append and can_append_static_glyphs(base, 1):
            append_ops.append((cp, src_name, advance, lsb, ref_base_name, True))
        else:
            if cp in required:
                raise error_cls(f"中文基底缺少必要字符 U+{cp:04X}")
            missing.append(cp)

    # Protect untouched TrueType composite glyphs whose components are about to be replaced in-place.
    required_base_names = frozenset(
        bname for bname, (_cp, _sn, _a, _l, cps) in in_place_ops.items() if any(c in required for c in cps)
    )
    dep_helpers, blocked_capacity = protect_glyf_composite_dependencies(
        base, set(in_place_ops.keys()), protected_required=required_base_names
    )
    dependencies_protected += dep_helpers
    for blocked_name in blocked_capacity:
        op = in_place_ops.pop(blocked_name, None)
        if op is not None:
            missing.extend(op[4])

    replaced = 0
    imported: dict[str, str] = {}

    def _write_slot(target_name: str, src_name: str, advance: int, lsb: int, rep_cp: int) -> None:
        if base_kind == "glyf":
            replace_glyf_fn(base, src, src_glyph_set, target_name, src_name, scale, y_shift)
            update_glyf_maxp_and_hhea(base, base["glyf"][target_name], advance)
        else:
            replace_cff_fn(base, src, src_glyph_set, target_name, src_name, scale, y_shift, advance)
            if "hhea" in base and advance > base["hhea"].advanceWidthMax:
                base["hhea"].advanceWidthMax = int(advance)
        base["hmtx"].metrics[target_name] = (advance, lsb)
        clear_variations_fn(base, target_name)
        if color_compat is not None:
            color_compat.transfer_colr_v0_glyph(
                base, src, src_glyph_set, target_name, src_name, scale, y_shift, replace_glyf_fn
            )

    for base_name, (rep_cp, src_name, advance, lsb, cps) in in_place_ops.items():
        try:
            _write_slot(base_name, src_name, advance, lsb, rep_cp)
        except Exception as exc:
            if any(c in required for c in cps):
                raise error_cls(f"必要字符 U+{rep_cp:04X} 的字形转换失败：{exc}") from exc
            missing.extend(cps)
            continue
        imported[base_name] = src_name
        replaced += len(cps)

    # Deduplicate appended glyphs by src_name so two codepoints sharing a donor glyph share one new slot.
    occupied = set(base.getGlyphOrder())
    appended_by_src: dict[str, str] = {}
    for cp, src_name, advance, lsb, ref_name, is_new_missing in append_ops:
        existing_new = appended_by_src.get(src_name)
        if existing_new is not None:
            remap_cmap_codepoint(base, cp, existing_new)
            imported[existing_new] = src_name
            if is_new_missing:
                added_count += 1
            else:
                replaced += 1
            continue
        if not can_append_static_glyphs(base, 1):
            if cp in required:
                raise error_cls(f"字形数量达到上限，无法补写必要字符 U+{cp:04X}")
            missing.append(cp)
            continue
        try:
            new_name = allocate_glyph_name(base, f"ziyuMix_u{cp:04X}", occupied)
            append_placeholder_glyph(base, new_name, reference_name=ref_name)
            _write_slot(new_name, src_name, advance, lsb, cp)
            remap_cmap_codepoint(base, cp, new_name)
        except Exception as exc:
            if cp in required:
                raise error_cls(f"必要字符 U+{cp:04X} 的补写失败：{exc}") from exc
            missing.append(cp)
            continue
        appended_by_src[src_name] = new_name
        imported[new_name] = src_name
        if is_new_missing:
            added_count += 1
        else:
            replaced += 1

    if allow_ligatures and role == "latin":
        ligatures, ligature_glyphs, metrics = plan_ligatures_fn(
            base, src, imported, src_glyph_set, blocked=uvs_targets
        )
        valid_ligatures = {
            bname: sname
            for bname, sname in ligatures.items()
            if glyph_has_ink(src, sname, ligature_glyphs)
        }
        if valid_ligatures:
            lig_dep_helpers, lig_blocked = protect_glyf_composite_dependencies(base, set(valid_ligatures.keys()))
            dependencies_protected += lig_dep_helpers
            for bname in lig_blocked:
                valid_ligatures.pop(bname, None)
        for base_name, src_name in valid_ligatures.items():
            try:
                advance, lsb = metrics[src_name]
                advance = round(ligature_glyphs[src_name].width * scale)
                scaled_lsb = round(lsb * scale)
                if base_kind == "glyf":
                    replace_glyf_fn(base, src, ligature_glyphs, base_name, src_name, scale, y_shift)
                    update_glyf_maxp_and_hhea(base, base["glyf"][base_name], advance)
                else:
                    replace_cff_fn(base, src, ligature_glyphs, base_name, src_name, scale, y_shift, advance)
                    if "hhea" in base and advance > base["hhea"].advanceWidthMax:
                        base["hhea"].advanceWidthMax = int(advance)
                base["hmtx"].metrics[base_name] = (advance, scaled_lsb)
                clear_variations_fn(base, base_name)
                replaced += 1
            except Exception:
                continue

    stats = {
        "replaced": replaced,
        "added": added_count,
        "skippedEmptyDonor": skipped_empty_donor,
        "aliasesIsolated": aliases_isolated,
        "dependenciesProtected": dependencies_protected,
    }
    return replaced + added_count, missing, stats
