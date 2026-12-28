#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Color text font classification, lossless radical-cmap recovery and COLR v0 helpers.

Third-party Chinese color-accent fonts (COLR/CPAL or SVG with vector outlines)
often lose duplicate cmap entries during editing, leaving ~200+ common CJK
Unified Ideographs mapped only at their Kangxi Radical (U+2F00..2FD5),
standalone CJK Radicals Supplement (U+2E80..2EFF), or CJK Compatibility
Ideographs (U+F900..FAFF) codepoints, and dropping U+00A0/U+2005 space aliases.

This module keeps user source files untouched, restores only missing standard
codepoints to glyphs already present in the font, preserves COLR/CPAL/glyf
tables byte-for-byte via FontMetricsIO, and distinguishes color text fonts from
bitmap/emoji-only fonts.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import struct
import sys
import tempfile
import unicodedata
from typing import Any

PREVIEW_CACHE_SCHEMA = 'ziyu-preview-compat-cache-v1'
PREVIEW_MAX_CACHE_BYTES = 16 * 1024

VECTOR_COLOR_TABLES = frozenset(('COLR', 'SVG '))
BITMAP_COLOR_TABLES = frozenset(('CBDT', 'CBLC', 'sbix'))
ALL_COLOR_TABLES = frozenset(('COLR', 'CPAL', 'CBDT', 'CBLC', 'sbix', 'SVG '))
OUTLINE_TABLES = frozenset(('glyf', 'CFF ', 'CFF2'))

# Only standalone full-character equivalents from CJK Radicals Supplement
# (U+2E80..2EFF) whose glyphs match full CJK Unified Ideographs in PingFang /
# SourceHan / Noto CJK fonts. Compressed side/top component radicals (such as
# U+2E85 ⺅, U+2E8C ⺌, U+2EA1 ⺡, U+2EAE ⺮, U+2EC3 ⻃, U+2ED7 ⻗) are
# deliberately excluded.
STANDALONE_RADICAL_TO_UNIFIED: dict[int, int] = {
    0x2E81: 0x5382,  # ⺁ -> 厂
    0x2E84: 0x4E59,  # ⺄ -> 乙
    0x2E92: 0x5DF3,  # ⺒ -> 巳
    0x2E93: 0x5E7A,  # ⺓ -> 幺
    0x2E94: 0x5F51,  # ⺔ -> 彑
    0x2E9B: 0x65E1,  # ⺛ -> 旡
    0x2E9F: 0x6BCD,  # ⺟ -> 母
    0x2EA0: 0x6C11,  # ⺠ -> 民
    0x2EC1: 0x864E,  # ⻁ -> 虎
    0x2EC4: 0x897F,  # ⻄ -> 西
    0x2EC5: 0x89C1,  # ⻅ -> 见
    0x2EC9: 0x8D1D,  # ⻉ -> 贝
    0x2ECB: 0x8F66,  # ⻋ -> 车
    0x2ECC: 0x8FB6,  # ⻌ -> 辶
    0x2ED1: 0x9577,  # ⻑ -> 長
    0x2ED2: 0x9578,  # ⻒ -> 镸
    0x2ED3: 0x957F,  # ⻓ -> 长
    0x2ED4: 0x95E8,  # ⻔ -> 门
    0x2ED8: 0x9752,  # ⻘ -> 青
    0x2ED9: 0x97E6,  # ⻙ -> 韦
    0x2EDA: 0x9875,  # ⻚ -> 页
    0x2EDB: 0x98CE,  # ⻛ -> 风
    0x2EDC: 0x98DE,  # ⻜ -> 飞
    0x2EDD: 0x98DF,  # ⻝ -> 食
    0x2EE1: 0x9996,  # ⻡ -> 首
    0x2EE2: 0x9A6C,  # ⻢ -> 马
    0x2EE3: 0x9AA8,  # ⻣ -> 骨
    0x2EE4: 0x9B3C,  # ⻤ -> 鬼
    0x2EE5: 0x9C7C,  # ⻥ -> 鱼
    0x2EE6: 0x9E1F,  # ⻦ -> 鸟
    0x2EE7: 0x5364,  # ⻧ -> 卤
    0x2EE8: 0x9EA6,  # ⻨ -> 麦
    0x2EE9: 0x9EC4,  # ⻩ -> 黄
    0x2EEA: 0x9EFE,  # ⻪ -> 黾
    0x2EEB: 0x6589,  # ⻫ -> 斉
    0x2EEC: 0x9F50,  # ⻬ -> 齐
    0x2EED: 0x6B6F,  # ⻭ -> 歯
    0x2EEE: 0x9F7F,  # ⻮ -> 齿
    0x2EEF: 0x7ADC,  # ⻯ -> 竜
    0x2EF0: 0x9F99,  # ⻰ -> 龙
    0x2EF1: 0x9F9C,  # ⻱ -> 龜
    0x2EF2: 0x4E80,  # ⻲ -> 亀
    0x2EF3: 0x9F9F,  # ⻳ -> 龟
}

MIN_CORE_HAN_FOR_ALIAS_RECOVERY = 1000


def color_tables(font: TTFont) -> list[str]:
    return sorted(str(tag) for tag in font.keys() if str(tag) in ALL_COLOR_TABLES)


def is_color_font(font: TTFont) -> bool:
    return any(tag in font for tag in ALL_COLOR_TABLES)


def is_bitmap_color_font(font: TTFont) -> bool:
    return any(tag in font for tag in BITMAP_COLOR_TABLES)


def has_vector_outlines(font: TTFont) -> bool:
    return any(tag in font for tag in OUTLINE_TABLES)


def _count_core_han(cmap: dict[int, str]) -> int:
    return sum(
        1
        for cp, glyph in cmap.items()
        if glyph and glyph != '.notdef' and (0x3400 <= cp <= 0x4DBF or 0x4E00 <= cp <= 0x9FFF)
    )


def missing_radical_aliases(
    cmap: dict[int, str],
    glyph_names: set[str] | None = None,
) -> dict[int, str]:
    """Return missing U+4E00..9FFF (+ space) aliases backed by existing glyphs."""
    if not cmap or _count_core_han(cmap) < MIN_CORE_HAN_FOR_ALIAS_RECOVERY:
        return {}

    def valid(name: str | None) -> bool:
        if not name or name == '.notdef':
            return False
        return glyph_names is None or name in glyph_names

    additions: dict[int, str] = {}

    # 1. Kangxi Radicals (U+2F00..2FD5) -> exact NFKC Unified Ideograph
    for src_cp in range(0x2F00, 0x2FD6):
        glyph = cmap.get(src_cp)
        if not valid(glyph):
            continue
        norm = unicodedata.normalize('NFKC', chr(src_cp))
        if len(norm) != 1:
            continue
        dst_cp = ord(norm)
        if 0x4E00 <= dst_cp <= 0x9FFF and not valid(cmap.get(dst_cp)) and dst_cp not in additions:
            additions[dst_cp] = glyph

    # 2. Verified standalone CJK Radicals Supplement (U+2E80..2EFF)
    for src_cp, dst_cp in STANDALONE_RADICAL_TO_UNIFIED.items():
        glyph = cmap.get(src_cp)
        if not valid(glyph):
            continue
        if not valid(cmap.get(dst_cp)) and dst_cp not in additions:
            additions[dst_cp] = glyph

    # 3. CJK Compatibility Ideographs (U+F900..FAFF) -> canonical NFC Unified Ideograph
    for src_cp in range(0xF900, 0xFB00):
        glyph = cmap.get(src_cp)
        if not valid(glyph):
            continue
        norm = unicodedata.normalize('NFC', chr(src_cp))
        if len(norm) != 1:
            continue
        dst_cp = ord(norm)
        if 0x4E00 <= dst_cp <= 0x9FFF and not valid(cmap.get(dst_cp)) and dst_cp not in additions:
            additions[dst_cp] = glyph

    # Only recover missing space aliases (NBSP / four-per-em space) when the font
    # shows single-codepoint-per-glyph cmap stripping. Untouched fonts stay raw.
    if additions:
        space_glyph = cmap.get(0x0020)
        if valid(space_glyph):
            for space_cp in (0x00A0, 0x2005):
                if not valid(cmap.get(space_cp)):
                    additions[space_cp] = space_glyph

    return additions


def effective_cmap(font: TTFont) -> dict[int, str]:
    """Read-only cmap augmented with lossless recoverable radical/compat aliases."""
    raw = dict(font.getBestCmap() or {})
    if not raw:
        return raw
    additions = missing_radical_aliases(raw)
    if additions:
        raw.update(additions)
    return raw


def is_vector_color_text_font(font: TTFont) -> bool:
    """True for COLR/CPAL or SVG color fonts that also carry vector text glyphs."""
    if not is_color_font(font) or is_bitmap_color_font(font) or not has_vector_outlines(font):
        return False
    if 'COLR' in font and 'CPAL' not in font and 'SVG ' not in font:
        return False
    cmap = effective_cmap(font)
    latin_hits = sum(
        1 for cp in range(0x41, 0x5B)
        if cmap.get(cp) and cmap.get(cp) != '.notdef'
    ) + sum(
        1 for cp in range(0x61, 0x7B)
        if cmap.get(cp) and cmap.get(cp) != '.notdef'
    )
    han_hits = _count_core_han(cmap)
    return latin_hits >= 26 or han_hits >= 64


def color_summary(font: TTFont) -> dict[str, Any]:
    tables = color_tables(font)
    if not tables:
        return {
            'isColor': False,
            'colorKind': 'none',
            'colorTables': [],
            'colorGlyphCount': 0,
            'paletteCount': 0,
            'colrVersion': None,
            'textCapable': False,
        }

    colr_version: int | None = None
    color_glyphs = 0
    palette_count = 0
    kinds: list[str] = []

    if 'COLR' in font:
        kinds.append('colr')
        try:
            colr = font['COLR']
            colr_version = int(getattr(colr, 'version', 0))
            if colr_version == 0:
                color_glyphs += len(getattr(colr, 'ColorLayers', {}) or {})
            else:
                table = getattr(colr, 'table', None)
                base_list = getattr(table, 'BaseGlyphList', None)
                paint_records = getattr(base_list, 'BaseGlyphPaintRecord', None) or []
                v0_records = getattr(table, 'BaseGlyphRecordArray', None)
                v0_list = getattr(v0_records, 'BaseGlyphRecord', None) or []
                names = {rec.BaseGlyph for rec in paint_records} | {rec.BaseGlyph for rec in v0_list}
                color_glyphs += len(names)
        except Exception:
            pass

    if 'CPAL' in font:
        try:
            palette_count = len(getattr(font['CPAL'], 'palettes', []) or [])
        except Exception:
            pass

    if 'SVG ' in font:
        kinds.append('svg')
        try:
            doc_list = getattr(font['SVG '], 'docList', []) or []
            svg_gids: set[int] = set()
            for item in doc_list:
                start = getattr(item, 'startGlyphID', None)
                end = getattr(item, 'endGlyphID', None)
                if start is None and isinstance(item, tuple) and len(item) >= 3:
                    start, end = item[1], item[2]
                if isinstance(start, int) and isinstance(end, int) and 0 <= start <= end:
                    svg_gids.update(range(start, end + 1))
            color_glyphs += len(svg_gids)
        except Exception:
            pass

    if is_bitmap_color_font(font):
        kinds.append('bitmap')

    color_kind = 'mixed' if len(kinds) > 1 else (kinds[0] if kinds else 'colr')
    return {
        'isColor': True,
        'colorKind': color_kind,
        'colorTables': tables,
        'colorGlyphCount': color_glyphs,
        'paletteCount': palette_count,
        'colrVersion': colr_version,
        'textCapable': is_vector_color_text_font(font),
    }


def _safe_update_format4(font: TTFont, table: Any, additions: dict[int, str], has_format12: bool) -> None:
    bmp = {cp: glyph for cp, glyph in additions.items() if cp <= 0xFFFF}
    if not bmp:
        return
    # Some huge CJK fonts (such as PingFang) intentionally keep a tiny format-4
    # subtable (ASCII/Latin-1 only) because a full BMP format-4 overflows the
    # 16-bit subtable length field. Preserve that structure and only add U+00A0
    # to a truncated format-4 when a canonical format-12 subtable exists.
    if has_format12 and len(table.cmap) < 1000:
        subset_add = {cp: glyph for cp, glyph in bmp.items() if cp <= 0x00FF}
    else:
        subset_add = bmp
    if not subset_add:
        return
    added_keys = [cp for cp in subset_add if cp not in table.cmap]
    if not added_keys:
        return
    for cp in added_keys:
        table.cmap[cp] = subset_add[cp]
    try:
        data = table.compile(font)
        if len(data) > 0xFFFF:
            raise OverflowError('cmap format 4 overflow')
    except (OverflowError, struct.error):
        for cp in added_keys:
            table.cmap.pop(cp, None)
        if not has_format12:
            # Create a Unicode full-repertoire format-12 subtable so all BMP
            # mappings remain reachable when format-4 cannot grow further.
            from fontTools.ttLib.tables._c_m_a_p import CmapSubtable

            f12 = CmapSubtable.newSubtable(12)
            f12.platformID = 3
            f12.platEncID = 10
            f12.language = 0
            f12.cmap = dict(table.cmap)
            f12.cmap.update(additions)
            font['cmap'].tables.append(f12)


def repair_cmap_aliases(font: TTFont) -> dict[str, int]:
    """Restore missing radical/compat Han + space aliases in-memory on TTFont."""
    if 'cmap' not in font:
        return {'repaired': 0, 'hanRepaired': 0, 'spaceRepaired': 0}

    cmap_table = font['cmap']
    prior = int(getattr(cmap_table, '_ziyu_cmap_repaired', 0) or 0)
    if prior > 0:
        return {
            'repaired': prior,
            'hanRepaired': int(getattr(cmap_table, '_ziyu_han_repaired', prior) or 0),
            'spaceRepaired': int(getattr(cmap_table, '_ziyu_space_repaired', 0) or 0),
        }

    raw = font.getBestCmap() or {}
    if not raw:
        return {'repaired': 0, 'hanRepaired': 0, 'spaceRepaired': 0}
    glyph_names = set(font.getGlyphOrder())
    additions = missing_radical_aliases(raw, glyph_names)
    if not additions:
        return {'repaired': 0, 'hanRepaired': 0, 'spaceRepaired': 0}

    tables = list(cmap_table.tables)
    f12_tables = [t for t in tables if t.format == 12 and t.isUnicode() and hasattr(t, 'cmap')]
    f4_tables = [t for t in tables if t.format == 4 and t.isUnicode() and hasattr(t, 'cmap')]
    has_format12 = bool(f12_tables)

    for table in f12_tables:
        for cp, glyph in additions.items():
            table.cmap.setdefault(cp, glyph)
    for table in f4_tables:
        _safe_update_format4(font, table, additions, has_format12)

    if not f12_tables and not f4_tables:
        other_unicode = [
            t for t in tables
            if t.format != 14 and t.isUnicode() and hasattr(t, 'cmap')
        ]
        for table in other_unicode:
            for cp, glyph in additions.items():
                if table.format in (4, 6) and cp > 0xFFFF:
                    continue
                table.cmap.setdefault(cp, glyph)

    repaired_cmap = font.getBestCmap() or {}
    verified = sum(1 for cp, glyph in additions.items() if repaired_cmap.get(cp) == glyph)
    han_count = sum(
        1 for cp, glyph in additions.items()
        if 0x4E00 <= cp <= 0x9FFF and repaired_cmap.get(cp) == glyph
    )
    space_count = verified - han_count
    cmap_table._ziyu_cmap_repaired = verified
    cmap_table._ziyu_han_repaired = han_count
    cmap_table._ziyu_space_repaired = space_count
    return {'repaired': verified, 'hanRepaired': han_count, 'spaceRepaired': space_count}


def _sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(block)
    return digest.hexdigest()


def _source_stat_identity(path: Path) -> tuple[int, int, int, int, int]:
    st = path.stat()
    return (st.st_dev, st.st_ino, st.st_size, st.st_mtime_ns, st.st_ctime_ns)


def repair_file_cmap(source: Path, output: Path) -> dict[str, Any]:
    """Write a cmap-repaired copy via FontMetricsIO, keeping COLR/CPAL/glyf raw."""
    from fontTools.ttLib import TTFont
    from font_digest_cache import file_identity
    from font_metrics_io import FontMetricsIO

    source, output = Path(source), Path(output)
    with source.open('rb') as stream:
        if stream.read(4) == b'ttcf':
            return {'repaired': 0, 'hanRepaired': 0, 'spaceRepaired': 0, 'written': False}

    metrics_io = FontMetricsIO()
    with source.open('rb') as stream, TTFont(
        stream, lazy=True, recalcBBoxes=False, recalcTimestamp=False
    ) as font:
        ident = file_identity(os.fstat(stream.fileno()))
        info = repair_cmap_aliases(font)
        if not info['repaired']:
            return {**info, 'written': False}
        preserved_hashes = {
            tag: hashlib.sha256(font.reader[tag]).hexdigest()
            for tag in ('COLR', 'CPAL', 'SVG ', 'glyf', 'CFF ', 'CFF2', 'fvar', 'gvar')
            if tag in font.reader
        }
        output.parent.mkdir(parents=True, exist_ok=True)
        fd, tmp_name = tempfile.mkstemp(prefix=f'.{output.name}.', dir=output.parent)
        os.close(fd)
        tmp_path = Path(tmp_name)
        try:
            metrics_io.save(font, tmp_path, ident, ['cmap'])
            with TTFont(tmp_path, lazy=True, recalcBBoxes=False, recalcTimestamp=False) as check:
                for tag, expected in preserved_hashes.items():
                    if tag not in check.reader or hashlib.sha256(check.reader[tag]).hexdigest() != expected:
                        raise ValueError(f'映射补齐输出校验失败：{tag} 表发生变化')
            os.chmod(tmp_path, 0o644)
            os.replace(tmp_path, output)
        except BaseException:
            tmp_path.unlink(missing_ok=True)
            raise
    return {**info, 'written': True, 'sha256': _sha256(output)}


def repair_file_cmap_cached(
    source: Path, output: Path, cache: Path | None = None
) -> dict[str, Any]:
    """Skip fontTools import and cmap scan when unchanged source needs no repair."""
    source = Path(source)
    before = _source_stat_identity(source)
    cache_file: Path | None = None
    abs_source = str(source.absolute())
    if cache is not None and not cache.is_symlink() and not cache.parent.is_symlink():
        key = hashlib.sha256(abs_source.encode('utf-8')).hexdigest()
        cache_file = cache / (key + '.json')
        try:
            if not cache_file.is_symlink() and cache_file.stat().st_size <= PREVIEW_MAX_CACHE_BYTES:
                saved = json.loads(cache_file.read_text(encoding='utf-8'))
                if (
                    saved.get('schema') == PREVIEW_CACHE_SCHEMA
                    and saved.get('source') == abs_source
                    and saved.get('identity') == list(before)
                    and saved.get('needsRepair') is False
                    and _source_stat_identity(source) == before
                ):
                    return {
                        'repaired': 0,
                        'hanRepaired': 0,
                        'spaceRepaired': 0,
                        'written': False,
                        'cached': True,
                    }
        except (OSError, ValueError, AttributeError):
            pass

    result = repair_file_cmap(source, output)
    if (
        cache_file is not None
        and not result.get('written')
        and result.get('repaired', 0) == 0
        and _source_stat_identity(source) == before
    ):
        temporary: Path | None = None
        try:
            cache.mkdir(parents=True, exist_ok=True)
            payload = json.dumps(
                {
                    'schema': PREVIEW_CACHE_SCHEMA,
                    'source': abs_source,
                    'identity': before,
                    'needsRepair': False,
                },
                ensure_ascii=False,
            ).encode('utf-8')
            if len(payload) <= PREVIEW_MAX_CACHE_BYTES and not cache_file.is_symlink():
                fd, name = tempfile.mkstemp(prefix='.preview-', dir=cache)
                temporary = Path(name)
                with os.fdopen(fd, 'wb') as stream:
                    stream.write(payload)
                if _source_stat_identity(source) == before:
                    os.replace(temporary, cache_file)
                entries = [p for p in cache.glob('*.json') if p.is_file() and not p.is_symlink()]
                if len(entries) > 256:
                    for old in sorted(entries, key=lambda p: p.stat().st_mtime_ns)[: len(entries) - 256]:
                        if old != cache_file:
                            old.unlink(missing_ok=True)
        except OSError:
            pass
        finally:
            if temporary is not None:
                try:
                    temporary.unlink(missing_ok=True)
                except OSError:
                    pass
    return result


def repair_staged_aliases(stage: Path) -> dict[str, int]:
    """Repair any untouched staged font anchors/aliases needing radical cmap recovery.

    Normal fonts have 0 missing radical aliases and finish immediately without
    rewriting any file. Fonts like single-codepoint-per-glyph modded color fonts
    have their untouched staged copies repaired once per unique inode and
    hard-linked across aliases sharing that inode.
    """
    from font_digest_cache import file_identity

    stage = Path(stage)
    if not stage.is_dir():
        return {'checked': 0, 'repairedFiles': 0, 'repairedMappings': 0}

    groups: dict[tuple[int, int, int, int, int, int], list[Path]] = {}
    seen_paths: set[str] = set()
    for root in (
        stage / 'system/fonts/.ziyu-font-store',
        *stage.glob('*/fonts'),
        *stage.glob('system/*/fonts'),
    ):
        if not root.is_dir() or root.is_symlink():
            continue
        for entry in sorted(root.iterdir()):
            if entry.is_symlink() or not entry.is_file():
                continue
            if entry.suffix.lower() not in ('.ttf', '.otf', '.font'):
                continue
            norm = os.path.normpath(os.fspath(entry))
            if norm in seen_paths:
                continue
            seen_paths.add(norm)
            try:
                ident = file_identity(entry.stat())
            except OSError:
                continue
            if ident[2] < 12:
                continue
            groups.setdefault(ident, []).append(entry)

    repaired_files = 0
    repaired_mappings = 0
    for ident, paths in groups.items():
        first = paths[0]
        try:
            with first.open('rb') as stream:
                if stream.read(4) == b'ttcf':
                    continue
        except OSError:
            continue
        fd, tmp_name = tempfile.mkstemp(prefix='.ziyu-cmap-repair-', dir=first.parent)
        os.close(fd)
        tmp_path = Path(tmp_name)
        tmp_path.unlink(missing_ok=True)
        try:
            result = repair_file_cmap(first, tmp_path)
            if not result.get('written'):
                continue
            repaired_mappings += int(result['repaired'])
            os.chmod(tmp_path, 0o644)
            # Verify every hard-linked alias against the full file_identity before
            # replacing any link. Once the first os.replace unlinks a hard link to
            # this inode, Linux/f2fs decrements st_nlink and advances st_ctime_ns on
            # the shared inode for all remaining aliases.
            for target in paths:
                if file_identity(target.stat()) != ident:
                    raise ValueError(f'暂存字体在映射补齐期间发生变化：{target.name}')
            expected_content_ident = (ident[0], ident[1], ident[2], ident[3], ident[5])
            for target in paths:
                current = target.stat()
                if (
                    current.st_dev,
                    current.st_ino,
                    current.st_size,
                    current.st_mtime_ns,
                    current.st_mode,
                ) != expected_content_ident or current.st_ctime_ns < ident[4]:
                    raise ValueError(f'暂存字体在映射补齐期间发生变化：{target.name}')
                alias_tmp = target.with_name(f'.{target.name}.cmap.{os.getpid()}.tmp')
                try:
                    try:
                        os.link(tmp_path, alias_tmp)
                    except OSError:
                        import shutil
                        shutil.copyfile(tmp_path, alias_tmp)
                        os.chmod(alias_tmp, 0o644)
                    os.replace(alias_tmp, target)
                    repaired_files += 1
                finally:
                    alias_tmp.unlink(missing_ok=True)
        finally:
            tmp_path.unlink(missing_ok=True)
    return {'checked': len(groups), 'repairedFiles': repaired_files, 'repairedMappings': repaired_mappings}


def _ensure_base_colr_v0(base: TTFont) -> tuple[Any, Any]:
    from fontTools.ttLib import newTable
    from fontTools.ttLib.tables.C_P_A_L_ import Color

    if 'CPAL' not in base:
        cpal = newTable('CPAL')
        cpal.version = 0
        cpal.numPaletteEntries = 0
        cpal.palettes = [[]]
        base['CPAL'] = cpal
    else:
        cpal = base['CPAL']
        if not getattr(cpal, 'palettes', None):
            cpal.palettes = [[]]

    if 'COLR' not in base:
        colr = newTable('COLR')
        colr.version = 0
        colr.ColorLayers = {}
        base['COLR'] = colr
    else:
        colr = base['COLR']
    return colr, cpal


def _intern_cpal_color(base_cpal: Any, color: Any) -> int:
    from fontTools.ttLib.tables.C_P_A_L_ import Color

    rgba = (int(color.blue), int(color.green), int(color.red), int(color.alpha))
    primary = base_cpal.palettes[0]
    for index, existing in enumerate(primary):
        if (int(existing.blue), int(existing.green), int(existing.red), int(existing.alpha)) == rgba:
            return index
    new_index = len(primary)
    for palette in base_cpal.palettes:
        palette.append(Color(*rgba))
    base_cpal.numPaletteEntries = len(base_cpal.palettes[0])
    return new_index


def prune_colr_v0_glyph(base: TTFont, base_name: str) -> None:
    """Drop stale COLR v0 entry on base_name when replaced by a monochrome donor."""
    if 'COLR' not in base or getattr(base['COLR'], 'version', 0) != 0:
        return
    layers = getattr(base['COLR'], 'ColorLayers', None)
    if isinstance(layers, dict) and base_name in layers:
        del layers[base_name]
        if not layers:
            del base['COLR']
            if 'CPAL' in base:
                del base['CPAL']


def transfer_colr_v0_glyph(
    base: TTFont,
    src: TTFont,
    src_glyph_set: Any,
    base_name: str,
    src_name: str,
    scale: float,
    y_shift: float,
    replace_outline_fn: Any,
) -> bool:
    """Transfer COLR v0 layers from src_name into base_name when supported.

    Handles single self-layered color glyphs (e.g. red-accent PingFang 1.ttf)
    without adding any glyphs, and multi-layer COLR v0 glyphs on non-variable
    glyf bases by appending transformed helper layer glyphs safely.
    """
    if 'COLR' not in src or 'CPAL' not in src or getattr(src['COLR'], 'version', 0) != 0:
        prune_colr_v0_glyph(base, base_name)
        return False
    src_layers = getattr(src['COLR'], 'ColorLayers', {}).get(src_name)
    if not src_layers:
        prune_colr_v0_glyph(base, base_name)
        return False
    # Never mutate COLR v1 base tables here; only COLR v0 or monochrome bases.
    if 'COLR' in base and getattr(base['COLR'], 'version', 0) != 0:
        return False

    from fontTools.ttLib.tables.C_O_L_R_ import LayerRecord

    src_palettes = getattr(src['CPAL'], 'palettes', None) or []
    if not src_palettes:
        prune_colr_v0_glyph(base, base_name)
        return False
    src_palette = src_palettes[0]

    needs_helper = any(layer.name != src_name for layer in src_layers)
    if needs_helper:
        if 'glyf' not in base or 'fvar' in base or len(base.getGlyphOrder()) + len(src_layers) >= 0xFFF0:
            prune_colr_v0_glyph(base, base_name)
            return False

    colr, cpal = _ensure_base_colr_v0(base)
    occupied = set(base.getGlyphOrder())
    mapped_layers: list[Any] = []
    helper_map: dict[str, str] = {}

    for idx, layer in enumerate(src_layers):
        if layer.colorID == 0xFFFF:
            color_id = 0xFFFF
        elif 0 <= layer.colorID < len(src_palette):
            color_id = _intern_cpal_color(cpal, src_palette[layer.colorID])
        else:
            prune_colr_v0_glyph(base, base_name)
            return False

        if layer.name == src_name:
            target_glyph = base_name
        else:
            target_glyph = helper_map.get(layer.name)
            if target_glyph is None:
                candidate = f'ziyuColr_{base_name}_{idx}'
                suffix = 1
                while candidate in occupied:
                    candidate = f'ziyuColr_{base_name}_{idx}_{suffix}'
                    suffix += 1
                occupied.add(candidate)
                order = list(base.getGlyphOrder())
                order.append(candidate)
                base.setGlyphOrder(order)
                replace_outline_fn(base, src, src_glyph_set, candidate, layer.name, scale, y_shift)
                adv, lsb = src['hmtx'].metrics.get(layer.name, (0, 0))
                base['hmtx'].metrics[candidate] = (int(round(adv * scale)), int(round(lsb * scale)))
                if 'maxp' in base:
                    base['maxp'].numGlyphs = len(order)
                if 'post' in base and float(base['post'].formatType) == 1.0:
                    base['post'].formatType = 2.0
                helper_map[layer.name] = candidate
                target_glyph = candidate
        mapped_layers.append(LayerRecord(name=target_glyph, colorID=color_id))

    colr.ColorLayers[base_name] = mapped_layers
    return True


def inspect_path(path: Path) -> dict[str, Any]:
    from fontTools.ttLib import TTFont

    with path.open('rb') as stream:
        is_ttc = stream.read(4) == b'ttcf'
    kwargs = {'fontNumber': 0} if is_ttc else {}
    with TTFont(path, lazy=True, recalcBBoxes=False, recalcTimestamp=False, **kwargs) as font:
        summary = color_summary(font)
        raw = font.getBestCmap() or {}
        aliases = missing_radical_aliases(raw)
        summary['radicalAliasesRecoverable'] = len(aliases)
        summary['collection'] = is_ttc
        return summary


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest='command', required=True)

    p_inspect = sub.add_parser('inspect')
    p_inspect.add_argument('font', type=Path)

    p_check = sub.add_parser('is-color-text')
    p_check.add_argument('font', type=Path)

    p_preview = sub.add_parser('repair-preview')
    p_preview.add_argument('source', type=Path)
    p_preview.add_argument('output', type=Path)
    p_preview.add_argument('--cache', type=Path, default=None)

    args = parser.parse_args()
    try:
        if args.command == 'inspect':
            print(json.dumps(inspect_path(args.font), ensure_ascii=False, separators=(',', ':')))
            return 0
        if args.command == 'is-color-text':
            info = inspect_path(args.font)
            if not info['isColor']:
                return 1
            return 0 if info['textCapable'] else 2
        if args.command == 'repair-preview':
            result = repair_file_cmap_cached(args.source, args.output, args.cache)
            print(json.dumps(result, ensure_ascii=False, separators=(',', ':')))
            return 0 if result.get('written') else 3
    except Exception as error:
        print(json.dumps({'status': 'error', 'message': str(error)}, ensure_ascii=False), file=sys.stderr)
        return 1
    return 1


if __name__ == '__main__':
    raise SystemExit(main())
