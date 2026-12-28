#!/usr/bin/env python3
"""Build HyperOS physical aliases in one process, without recompiling glyph outlines.

Only isolated staging trees may be passed here. Source anchors are pinned before any
alias is replaced, so neither iteration order nor a second partition changes inputs.
"""
from __future__ import annotations

import argparse
import json
import os
from pathlib import Path
import shutil
import struct
import sys
import tempfile
import time

from fontTools.ttLib import TTFont, TTLibError
from fontTools import subset
from font_metrics_normalize import _device_build_key, _pick_face, _promote_os2_for_typo_metrics
from font_slot_coverage import (is_han, is_cjk_routing_codepoint, remove_cjk_mappings,
                                preferred_unicode_codepoints, valid_coverage)
from hyperos_physical_policy import preserved_dynamic_alias, safe_physical_font_name, _EXCLUDED
from font_role_policy import (is_code_monospace, is_clock_slot, slot_for,
                              protected_aliases, record_preserved, assert_isolated)
import font_slot_weight as slot_weight
from font_config_overlay import is_safe_family
from font_metrics_io import FontMetricsIO
from font_digest_cache import file_identity

try:
    import font_color_compat as _color_compat
except ImportError:
    _color_compat = None

PARTS = ("system", "system_ext", "product", "mi_ext", "vendor", "odm", "oem",
         "my_product", "hw_product", "cust")


def weight_for_name(name: str) -> int:
    return slot_weight.named_weight(name) or 400


def nonempty(path: Path) -> bool:
    return path.is_file() and path.stat().st_size > 0


def pick_source(fonts: Path, name: str, weight: int | None = None) -> Path:
    return slot_weight.source_for(fonts, name, weight or weight_for_name(name))


def read_inventory(module: Path) -> dict:
    try:
        data = json.loads((module / 'config/device_font_inventory.json').read_text())
        build = _device_build_key()
        if (data.get('schema') != 'device-font-inventory-v1' or
                data.get('state') != 'ready' or data.get('inventoryRevision') != 1 or
                (build and data.get('buildKey') != build)):
            return {}
        return data
    except (OSError, ValueError, AttributeError):
        return {}


def contract_for_slot(data: dict, logical: str) -> tuple:
    """Cache line metrics and the stock Skia top/bottom layout frame separately."""
    try:
        slot = (data.get('slots') or {}).get(logical, {})
        metrics = slot.get('metrics', {})
        upem = int(metrics['upem'])
        hhea = metrics['hhea']
        ascent, descent = int(hhea['ascent']), int(hhea['descent'])
        gap = int(hhea.get('lineGap', 0))
        if not (16 <= upem <= 16384 and 0 < ascent <= 32767 and
                -32768 <= descent <= 0 and 0 <= gap <= 32767):
            raise ValueError('invalid stock line metrics')
        os2 = metrics.get('os2', {})
        typo = (int(os2.get('typoAscender', ascent)),
                int(os2.get('typoDescender', descent)),
                int(os2.get('typoLineGap', gap)))
        win = (int(os2.get('winAscent', ascent)), int(os2.get('winDescent', -descent)))
        use_typo = bool(int(os2.get('fsSelection', 0)) & 128)
        if not (typo[0] > 0 and typo[1] <= 0 and typo[2] >= 0):
            if use_typo:
                raise ValueError('invalid stock typo metrics')
            typo = (ascent, descent, gap)
        values = (ascent, descent, gap, *typo, *win)
        if any(abs(v) > 4 * upem for v in values) or min(win) < 0:
            raise ValueError('invalid stock metrics')
        # Skia/FreeType reads SFNT head for top/bottom, independently of hhea
        # and OS/2. Old inventories have no head: retain their line contract,
        # but explicitly report that the padded layout frame remains unaligned.
        frame = None
        head = metrics.get('head', {})
        try:
            ymin, ymax = int(head['yMin']), int(head['yMax'])
            if -32768 <= ymin < ymax <= 32767 and ymax > 0:
                frame = (ymin, ymax)
        except (KeyError, TypeError, ValueError):
            pass
        return (upem, *values, use_typo, frame, 'stock')
    except (KeyError, TypeError, ValueError, ZeroDivisionError, AttributeError):
        # Older installations can lack a trustworthy inventory. Keep the known
        # compact fallback explicit in the report; never read the mounted overlay
        # as stock and never silently use an unnormalized raw font on errors.
        return (1000, 980, -300, 0, 980, -300, 0, 980, 350, True, None, 'fallback')


def _latin_ink_bottom(font: TTFont) -> int | None:
    """Bound Latin descenders without scanning or recompiling CJK outlines."""
    if 'fvar' in font:
        return None  # Default-axis bounds cannot prove other variable instances.
    cmap = font.getBestCmap() or {}
    names = {name for cp, name in cmap.items()
             if 0x20 <= cp <= 0x24f or 0x300 <= cp <= 0x36f}
    if not names:
        return None
    bottom = 0
    if 'glyf' in font:
        offsets, raw = font['loca'].locations, font.reader['glyf']
        for name in names:
            gid = font.getGlyphID(name)
            start, end = offsets[gid], offsets[gid + 1]
            if start == end:
                continue
            if not 0 <= start <= end - 10 <= len(raw) - 10:
                raise ValueError('invalid glyph header')
            bottom = min(bottom, struct.unpack_from('>hhhhh', raw, start)[2])
    else:
        from fontTools.pens.boundsPen import BoundsPen
        glyphs = font.getGlyphSet()
        for name in names:
            pen = BoundsPen(glyphs)
            glyphs[name].draw(pen)
            if pen.bounds is not None:
                bottom = min(bottom, pen.bounds[1])
    return bottom


def compact_routed_source(source: Path, output: Path, routing: frozenset[int],
                          stock_punctuation: frozenset[int]) -> tuple[Path, int]:
    """Drop unreachable CJK outlines once per donor, before per-slot metrics.

    Cmap-only removal left the entire donor in every Latin alias. Keep all
    remaining mappings, variation sequences and layout closure; CJK coverage is
    removed only where the staged fallback has already proved it can serve it.
    """
    face = _pick_face(source)
    kwargs = {'fontNumber': face} if face >= 0 else {}
    with TTFont(source, lazy=True, recalcBBoxes=False, recalcTimestamp=False, **kwargs) as font:
        # The bundled Android runtime has no lxml. An SVG table uses glyph IDs;
        # dropping it or passing it unchanged through a renumbering subset can
        # silently corrupt decorative glyphs. Keep this donor intact instead.
        # write_metrics still prunes ONLY its routed cmap and preserves glyph IDs,
        # SVG documents and outlines. This path trades size for fidelity.
        if any(tag in font for tag in ('SVG ', 'CBDT', 'CBLC', 'sbix')):
            return source, 0
        removed = remove_cjk_mappings(font, routing, stock_punctuation)
        if not removed:
            return source, 0
        points = set()
        glyphs = set()
        for table in font['cmap'].tables:
            if table.format == 14:
                points.update(table.uvsDict)
                points.update(cp for entries in table.uvsDict.values() for cp, _ in entries)
                glyphs.update(name for entries in table.uvsDict.values()
                              for _, name in entries if name is not None)
            elif table.isUnicode():
                points.update(table.cmap)
            else:
                glyphs.update(table.cmap.values())
        # The native subsetter takes an unmodified disk source and retains
        # glyph IDs/layout closure. Use it only for plain Unicode cmaps: UVS
        # and legacy/symbol mappings need the explicit glyph closure below.
        # Keep font as the fallback if the native helper cannot prove output.
        plain_unicode = all(table.format != 14 and table.isUnicode()
                            for table in font['cmap'].tables)
        if points and plain_unicode:
            from font_native_instance import subset_instance
            from font_instance import check_mix_cancellation
            native, _engine = subset_instance(font, source, face, points, {}, check_mix_cancellation)
            if native is not None:
                try:
                    native.save(output, reorderTables=False)
                finally:
                    native.close()
                return output, removed
        def _run_subset(target_font: TTFont, extra_drop: tuple[str, ...] = ()) -> None:
            opts = subset.Options()
            opts.legacy_cmap = True
            opts.symbol_cmap = True
            opts.name_IDs = ['*']
            opts.name_languages = ['*']
            opts.name_legacy = True
            opts.layout_features = ['*']
            opts.glyph_names = True
            opts.notdef_outline = True
            if extra_drop:
                opts.drop_tables = list(opts.drop_tables) + list(extra_drop)
            worker = subset.Subsetter(options=opts)
            worker.populate(unicodes=points, glyphs=glyphs)
            worker.subset(target_font)
            target_font.save(output, reorderTables=False)

        has_vertical = any(tag in font for tag in ('vhea', 'vmtx'))
        try:
            _run_subset(font)
        except (AssertionError, ValueError, KeyError, IndexError, struct.error, TTLibError) as first_error:
            output.unlink(missing_ok=True)
            msg = str(first_error).lower()
            if has_vertical or 'vmtx' in msg or 'vhea' in msg:
                try:
                    with TTFont(source, lazy=True, recalcBBoxes=False, recalcTimestamp=False, **kwargs) as retry_font:
                        remove_cjk_mappings(retry_font, routing, stock_punctuation)
                        _run_subset(retry_font, ('vhea', 'vmtx', 'VORG', 'VVAR'))
                    return output, removed
                except (AssertionError, ValueError, KeyError, IndexError, struct.error, TTLibError) as retry_error:
                    output.unlink(missing_ok=True)
                    print(f'[HYPEROS-COMPACT] 跳过供体精简，保留完整供体继续处理：{retry_error}', file=sys.stderr)
                    return source, 0
            print(f'[HYPEROS-COMPACT] 跳过供体精简，保留完整供体继续处理：{first_error}', file=sys.stderr)
            return source, 0
    return output, removed


def write_metrics(source: Path, output: Path, contract: tuple,
                  cjk_fallback_codepoints: frozenset[int] | None = None,
                  stock_cjk_punctuation: frozenset[int] = frozenset(), *,
                  align_bitmap_bottom: bool = False,
                  metrics_io: FontMetricsIO | None = None) -> dict:
    # lazy + recalcBBoxes=False retains glyf/CFF/gvar as raw tables. Loading glyph
    # bounds just to change hhea/OS2 used to recompile entire CJK fonts per slot.
    face = _pick_face(source)
    options = {'fontNumber': face} if face >= 0 else {}
    with source.open('rb') as stream, TTFont(
            stream, lazy=True, recalcBBoxes=False, recalcTimestamp=False, **options) as font:
        identity = file_identity(os.fstat(stream.fileno()))
        if metrics_io is not None and not cjk_fallback_codepoints:
            metrics_io.seed(font, identity)
        head, hhea, os2 = font['head'], font['hhea'], font['OS/2']
        upem = int(head.unitsPerEm)
        if not 16 <= upem <= 16384:
            raise ValueError('源字体 unitsPerEm 无效')
        preserve_line = os.environ.get('ZIYU_PRESERVE_LINE_METRICS') == '1'
        source_frame = (int(head.yMin), int(head.yMax))
        bottom_reason = 'stock-preserved'
        bottom_correction = 0
        if preserve_line:
            bottom_reason = 'source-metrics-preserved'
        else:
            scale = upem / contract[0]
            values = [round(v * scale) for v in contract[1:9]]
            if any(not -32768 <= v <= 32767 for v in values[:6]):
                raise ValueError('原厂度量超出源字体数值范围')
            if any(not 0 <= v <= 65535 for v in values[6:]):
                raise ValueError('原厂 Win 度量超出源字体数值范围')
            hhea.ascent, hhea.descent, hhea.lineGap = values[:3]
            _promote_os2_for_typo_metrics(os2)
            (os2.sTypoAscender, os2.sTypoDescender, os2.sTypoLineGap,
             os2.usWinAscent, os2.usWinDescent) = values[3:]
            os2.fsSelection = (os2.fsSelection & ~128) | (128 if contract[9] else 0)
            if contract[10] is not None:
                frame = tuple(round(v * scale) for v in contract[10])
                if not all(-32768 <= v <= 32767 for v in frame):
                    raise ValueError('原厂上下边界超出源字体数值范围')
                # Android UI compatibility envelope, deliberately not a recomputed
                # outline union. Filling a small Clock/Roboto slot with a full CJK
                # font otherwise changes includeFontPadding and vertical centering.
                # The user's font and glyf/CFF/gvar remain untouched. Only staged
                # HyperOS aliases receive this envelope; old/no stock stays explicit.
                head.yMin, head.yMax = frame
            if align_bitmap_bottom and contract[-1] == 'stock' and contract[10] is not None:
                # QQ draws @names at -fm.top into a ceil(bottom-top) bitmap. Its
                # ALIGN_BOTTOM span does not extend the line's metrics, so excess
                # (fm.bottom-fm.descent) shifts the name above the normal baseline.
                # Change only the Latin layout envelope, never the glyph baseline.
                descent = values[4] if contract[9] else values[1]
                if descent < 0 and head.yMin < descent:
                    try:
                        ink_bottom = _latin_ink_bottom(font)
                    except (KeyError, ValueError, IndexError, TypeError, struct.error):
                        ink_bottom = None
                    if ink_bottom is None:
                        bottom_reason = 'unproven-latin-ink-bounds'
                    elif ink_bottom < descent:
                        bottom_reason = 'latin-descender-would-clip'
                    else:
                        bottom_correction = descent - head.yMin
                        head.yMin = descent
                        bottom_reason = 'latin-ui-bottom-to-descent'
                else:
                    bottom_reason = 'no-excess-bottom-padding'
            # MVAR can restore source line metrics at non-default variable weights.
            if 'MVAR' in font:
                del font['MVAR']
        cmap_repair = _color_compat.repair_cmap_aliases(font) if _color_compat is not None else {'repaired': 0}
        cmap_repaired = int(cmap_repair.get('repaired', 0))
        removed = (remove_cjk_mappings(font, cjk_fallback_codepoints, stock_cjk_punctuation)
                   if cjk_fallback_codepoints else 0)
        # cmap glyph-name resolution can lazily load CFF to learn the glyph
        # order. Discard only those unmodified decoded tables so save copies
        # their original reader bytes instead of reserializing the outlines.
        for tag in ('glyf', 'CFF ', 'CFF2', 'gvar', 'COLR', 'CPAL', 'SVG '):
            font.tables.pop(tag, None)
        if metrics_io is None:
            font.save(output, reorderTables=False)
        else:
            changed = [] if preserve_line else ['head', 'hhea', 'OS/2']
            if removed or cmap_repaired:
                changed.append('cmap')
            if not changed:
                font.save(output, reorderTables=False)
            else:
                metrics_io.save(font, output, identity, changed)
                if not cjk_fallback_codepoints:
                    metrics_io.remember(font, identity)
        if (file_identity(os.fstat(stream.fileno())) != identity
                or file_identity(source.stat()) != identity):
            raise ValueError('源字体在度量处理过程中发生变化')
        color_preserved = bool(_color_compat.is_color_font(font)) if _color_compat is not None else ('SVG ' in font)
        report = {'sourceUpem': upem, 'sourceHead': list(source_frame),
                  'outputHead': [int(head.yMin), int(head.yMax)],
                  'layoutBoundsSource': ('preserved' if preserve_line else
                                         'stock-line-descent' if bottom_correction else
                                         'stock' if contract[10] is not None else 'source'),
                  'bitmapBaselineCorrection': bottom_correction,
                  'bitmapBaselineReason': bottom_reason,
                  'layoutBoundsDifferFromSource': source_frame != (head.yMin, head.yMax),
                  'removedCjkMappings': removed,
                  'cmapAliasesRepaired': cmap_repaired,
                  'colorPreserved': color_preserved,
                  'svgPreserved': 'SVG ' in font}
    os.chmod(output, 0o644)
    return report


def link_copy(source: Path, dest: Path) -> None:
    dest.parent.mkdir(parents=True, exist_ok=True)
    temporary = dest.with_name(dest.name + f'.tmp.{os.getpid()}')
    try:
        try:
            os.link(source, temporary)
        except OSError:
            shutil.copyfile(source, temporary)
        os.chmod(temporary, 0o644)
        os.replace(temporary, dest)
    finally:
        temporary.unlink(missing_ok=True)


def _specialized_slot(logical: str, slot: dict) -> bool:
    label = ' '.join([Path(logical).name, *slot.get('families', [])]).lower()
    return any(token in label for token in
               ('clock', 'mitype', 'mono', 'symbol', 'icon', 'emoji', 'math', 'music'))


def _latin_ui_slot(logical: str, slot: dict) -> bool:
    name = Path(logical).name.lower()
    families = [str(family).lower().replace('_', '-') for family in slot.get('families', [])]
    return (name in {'notosans.ttf', 'notosans.otf', 'notosansui.ttf', 'notosansui.otf'}
            or any(family.startswith(('sans-serif', 'system-ui', 'system-sans', 'roboto',
                                  'google-sans', 'misans', 'mi-sans', 'sys-sans', 'oppo-sans',
                                  'oplus-sans')) for family in families)
            or name.startswith(('roboto', 'misanslatin', 'googlesans', 'syssans', 'sysfont',
                                'sourcesanspro', 'opposans', 'oplussans', 'opsans',
                                'notosans-', 'notosansui-', 'droidsans')))


def bitmap_bottom_slot(data: dict, logical: str, contract: tuple) -> bool:
    """Limit the correction to Latin UI; preserve the working OEM main/clock."""
    slot = (data.get('slots') or {}).get(logical, {})
    if (contract[-1] != 'stock' or contract[10] is None or
            logical == data.get('mainSlotPath') or _specialized_slot(logical, slot)):
        return False
    coverage = slot.get('metrics', {}).get('coverage')
    if valid_coverage(coverage) and (_stock_has_cjk_ideographs(coverage) or not coverage['hasLatin']):
        return False
    name = Path(logical).name.lower()
    return name.startswith(('roboto', 'misanslatin', 'googlesans', 'sysfont-regular',
                            'sysfont-static', 'syssans-en-', 'sysfont-en-',
                            'opposans-en-', 'opsans-en-', 'sourcesanspro',
                            'notosans-', 'notosansui-', 'droidsans'))


def _stock_has_cjk_ideographs(coverage: dict) -> bool:
    # summarize_coverage correctly counts U+3007 IDEOGRAPHIC NUMBER ZERO as Han.
    # Stock MiSansLatinVF includes that numeral, but no CJK ideographs. Treating
    # this one shared numeral as a Chinese font lets the replacement's whole Han
    # repertoire take over Latin UI slots. Original U+3007 stays protected by the
    # stock cjkPunctuation set when new Han mappings are pruned below.
    shared_zero = int(0x3007 in coverage['cjkPunctuation'])
    return coverage['hanCount'] > shared_zero


def _staged_cjk_fallback(data: dict, jobs: list, stage: Path) -> frozenset[int]:
    """Coverage proven to survive in generated, stock-Han UI fallback slots.

    These jobs will be written before any alias is switched. Never count a stock
    file outside staging or an unverified old inventory as a usable fallback.
    """
    points = set()
    seen = set()
    for source, dest, contract in jobs:
        logical = '/' + dest.relative_to(stage).as_posix()
        slot = (data.get('slots') or {}).get(logical, {})
        coverage = slot.get('metrics', {}).get('coverage')
        if (contract[-1] != 'stock' or not valid_coverage(coverage)
                or not _stock_has_cjk_ideographs(coverage) or _specialized_slot(logical, slot)):
            continue
        # A private, named display family is not proof that sans-serif can
        # reach it. Count the scanner's selected system main face or the core
        # HyperOS CJK faces already covered by the OEM adapter.
        if (logical != data.get('mainSlotPath') and Path(logical).name not in
                {'MiSansVF.ttf', 'MiSansVF_Overlay.ttf', 'MiSansTCVF.ttf', 'MiSansL3.otf'}):
            continue
        stat = source.stat()
        key = (stat.st_dev, stat.st_ino, stat.st_size, stat.st_mtime_ns)
        if key in seen:
            continue
        seen.add(key)
        face = _pick_face(source)
        options = {'fontNumber': face} if face >= 0 else {}
        with TTFont(source, lazy=True, recalcBBoxes=False, **options) as font:
            source_points = preferred_unicode_codepoints(font)
            if _color_compat is not None:
                source_points |= set(_color_compat.missing_radical_aliases(font.getBestCmap() or {}).keys())
            if any(is_han(cp) for cp in source_points):
                points.update(cp for cp in source_points if is_cjk_routing_codepoint(cp))
    return frozenset(points)


def _cjk_routing(data: dict, logical: str, fallback: frozenset[int]) -> tuple:
    slot = (data.get('slots') or {}).get(logical, {})
    coverage = slot.get('metrics', {}).get('coverage')
    if not valid_coverage(coverage):
        return None, frozenset(), 'stock-coverage-refresh-pending'
    if _specialized_slot(logical, slot):
        return None, frozenset(), 'specialized-slot'
    if _stock_has_cjk_ideographs(coverage):
        return None, frozenset(), 'stock-han-slot'
    if not coverage['hasLatin'] or not _latin_ui_slot(logical, slot):
        return None, frozenset(), 'not-latin-ui-slot'
    if not fallback:
        return None, frozenset(), 'no-staged-cjk-fallback'
    return fallback, frozenset(coverage['cjkPunctuation']), 'stock-latin-primary'


def inventory_target(data: dict, logical: str) -> bool:
    """Accept a trusted, single-face text slot even with an unknown OEM name."""
    path = Path(logical)
    if (len(path.parts) != 4 or path.parts[0] != '/' or path.parts[1] not in PARTS
            or path.parts[2] != 'fonts' or path.suffix not in ('.ttf', '.otf')
            or '..' in path.parts):
        return False
    slot = slot_for(data, logical)
    if not slot or slot.get('path', logical) != logical:
        return False
    if is_code_monospace(path.name, slot) or slot.get('style', 'normal') != 'normal':
        return False
    if slot.get('format', slot.get('validatedFormat')) in ('TTC', 'OTC'):
        return False
    try:
        if int(slot.get('faceIndex', 0)) != 0:
            return False
    except (ValueError, TypeError):
        return False
    lower = path.name.lower().replace('semicondensed', '')
    if 'icon' in lower or any(token in lower for token in _EXCLUDED):
        return False
    coverage = slot.get('metrics', {}).get('coverage')
    if not valid_coverage(coverage) or contract_for_slot(data, logical)[-1] != 'stock':
        return False
    role = (any(is_safe_family(f) for f in slot.get('families', []) if isinstance(f, str))
            or logical == data.get('mainSlotPath')
            or is_clock_slot(path.name, slot)
            or (slot.get('source') == 'verified-scan' and
                (coverage['hanCount'] >= 512 or
                 (coverage['latinCount'] >= 52 and coverage['unicodeCount'] >= 96))))
    return role and (coverage['hasLatin'] or coverage['hasHan']
                     or (coverage.get('hasDigits', False) and is_clock_slot(path.name, slot)))


def build(module: Path, stage: Path, names: list[str]) -> dict:
    assert_isolated(module, stage)
    fonts = stage / 'system/fonts'
    data = read_inventory(module)
    jobs = []
    preserved_aliases = []
    excluded_aliases = protected_aliases(stage, data)
    trusted = {logical for logical in data.get('slots', {}) if inventory_target(data, logical)}
    names = list(dict.fromkeys([*names, *(Path(logical).name for logical in sorted(trusted)
                                                if not safe_physical_font_name(Path(logical).name))]))
    for part in PARTS:
        root = Path(os.environ.get(f'ZIYU_{part.upper()}_FONTS_ROOT', f'/{part}/fonts'))
        staged_fonts = stage / part / 'fonts'
        if staged_fonts.is_dir():
            for alias in staged_fonts.iterdir():
                if (alias.name.startswith(('NotoSans', 'MiSans', 'DroidSans'))
                        and alias.suffix in ('.ttf', '.otf')
                        and not safe_physical_font_name(alias.name)
                        and '/' + alias.relative_to(stage).as_posix() not in trusted):
                    excluded_aliases.append(alias)
        for name in dict.fromkeys(names):
            if Path(name).name != name or not name.endswith(('.ttf', '.otf')):
                raise ValueError(f'不安全的字体槽位：{name}')
            logical = f'/{part}/fonts/{name}'
            original = slot_for(data, logical)
            # A filename can conceal a collection used at a nonzero XML face.
            # Never replace that stock container with our single-face output.
            collection_target = (original.get('format', original.get('validatedFormat')) in ('TTC', 'OTC')
                                 or str(original.get('faceIndex', 0)) not in ('0', 'None'))
            if (collection_target or is_code_monospace(name, original) or
                    (not safe_physical_font_name(name) and logical not in trusted)):
                # Never let a stale inventory/target list recreate obsolete
                # language aliases. Removing only its isolated staged alias
                # exposes the untouched ROM font when the payload is mounted.
                excluded_aliases.append(stage / part / 'fonts' / name)
                continue
            if preserved_dynamic_alias(data, logical):
                preserved_aliases.append(stage / part / 'fonts' / name)
                continue
            if (root / name).exists():
                jobs.append((pick_source(fonts, name, slot_weight.requested_weight(data, logical)), stage / part / 'fonts' / name,
                             contract_for_slot(data, logical)))
    if not jobs:
        raise ValueError('没有找到当前 ROM 的 HyperOS 字体目标')
    cjk_fallback = _staged_cjk_fallback(data, jobs, stage)
    store = fonts / '.ziyu-font-store'
    store.mkdir(parents=True, exist_ok=True)
    outputs = Path(tempfile.mkdtemp(prefix='hyperos-metrics-', dir=store))
    cache = {}
    compact_sources = {}
    weight_sources = {}
    output_reports = {}
    # Generate every distinct source/contract before replacing even one alias.
    # Thus subsequent sources cannot accidentally refer to earlier outputs.
    prepared = []
    slot_report = []
    fallback = 0
    metrics_io = FontMetricsIO()
    try:
        for source, dest, contract in jobs:
            logical = '/' + dest.relative_to(stage).as_posix()
            donor_stat = source.stat()
            weight = slot_weight.requested_weight(data, logical)
            keep_variable = slot_weight.variable_target(data, logical)
            weight_key = (donor_stat.st_dev, donor_stat.st_ino, donor_stat.st_size,
                          donor_stat.st_mtime_ns, weight, keep_variable)
            if weight_key not in weight_sources:
                weight_sources[weight_key] = slot_weight.prepare(
                    source, outputs / f'weight-{len(weight_sources)}.font', weight, keep_variable)
            source, weight_report = weight_sources[weight_key]
            stat = source.stat()
            routing, stock_punctuation, routing_reason = _cjk_routing(data, logical, cjk_fallback)
            if contract[-1] != 'stock':
                routing, stock_punctuation, routing_reason = None, frozenset(), 'invalid-stock-contract'
            align_bottom = bitmap_bottom_slot(data, logical, contract)
            key = (stat.st_dev, stat.st_ino, stat.st_size, stat.st_mtime_ns, contract,
                   routing, stock_punctuation, align_bottom)
            if key not in cache:
                output = outputs / f'{len(cache)}.font'
                metric_source, compact_removed = source, 0
                if routing:
                    source_key = (stat.st_dev, stat.st_ino, stat.st_size, stat.st_mtime_ns,
                                  routing, stock_punctuation)
                    if source_key not in compact_sources:
                        compact_sources[source_key] = compact_routed_source(
                            source, outputs / f'source-{len(compact_sources)}.font',
                            routing, stock_punctuation)
                    metric_source, compact_removed = compact_sources[source_key]
                write_started = time.perf_counter()
                output_reports[key] = write_metrics(metric_source, output, contract, routing, stock_punctuation,
                                                    align_bitmap_bottom=align_bottom, metrics_io=metrics_io)
                output_reports[key]['metricsWriteSeconds'] = round(time.perf_counter() - write_started, 3)
                output_reports[key]['removedCjkMappings'] += compact_removed
                cache[key] = output
            prepared.append((cache[key], dest))
            fallback += contract[-1] == 'fallback'
            slot_report.append({'slot': '/' + dest.relative_to(stage).as_posix(),
                                'metricsSource': contract[-1],
                                'referenceUpem': contract[0],
                                'hhea': list(contract[1:4]),
                                'typo': list(contract[4:7]),
                                'win': list(contract[7:9]),
                                'useTypoMetrics': contract[9],
                                'cjkRoutingSource': 'stock-fallback' if routing else 'source',
                                'cjkRoutingReason': routing_reason,
                                **output_reports[key], **weight_report,
                                'targetDiscovery': 'inventory' if logical in trusted else 'physical-policy'})
        for output, dest in prepared:
            link_copy(output, dest)
        if _color_compat is not None:
            _color_compat.repair_staged_aliases(stage)
        record_preserved(stage, ['/' + alias.relative_to(stage).as_posix()
                                 for alias in excluded_aliases])
        for alias in preserved_aliases + excluded_aliases:
            # Initial generic mapping creates the alias as a regular font. Its
            # absence exposes the ROM lower symlink in OverlayFS and leaves it
            # untouched in per-file bind mode. Framework changes keep working.
            alias.unlink(missing_ok=True)
        report = stage / '.ziyu-metrics-report.json'
        report.write_text(json.dumps({'schema': 'ziyu-slot-metrics-v1',
                                      'slots': slot_report,
                                      'preservedDynamicAliases': [
                                          '/' + alias.relative_to(stage).as_posix()
                                          for alias in preserved_aliases],
                                      'preservedStockAliases': sorted({
                                          '/' + alias.relative_to(stage).as_posix()
                                          for alias in excluded_aliases if alias.parent.is_dir()})}, ensure_ascii=False), encoding='utf-8')
        report.chmod(0o644)
    finally:
        # Every prepared result has its own hard link (or copy) in the final
        # alias. Keeping these temporary names after success only enlarges
        # cached payload copies and accumulates on repeated stage completion.
        shutil.rmtree(outputs, ignore_errors=True)
    return {'mapped': len(jobs), 'generated': len(cache), 'fallbackSlots': fallback,
            **metrics_io.stats()}


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument('module', type=Path)
    parser.add_argument('stage', type=Path)
    args = parser.parse_args()
    try:
        report = build(args.module, args.stage, sys.stdin.read().split())
        print(json.dumps(report, ensure_ascii=False))
        if report['fallbackSlots']:
            print(f"HyperOS：{report['fallbackSlots']} 个槽位缺少有效原厂度量，使用紧凑回退；可重新扫描原厂字体", file=sys.stderr)
        return 0
    except Exception as error:
        print(f'HyperOS 字体处理失败：{error}', file=sys.stderr)
        return 1


if __name__ == '__main__':
    raise SystemExit(main())
