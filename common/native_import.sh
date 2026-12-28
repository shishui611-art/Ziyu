#!/system/bin/sh
# 字域 v2.0.0：原生 App 文件选择器导入桥。
# 只接受 App 私有缓存中的字体、ZIP/MTZ；网页字体先安全转换为 SFNT。
set +e

MODDIR="${MODDIR:-}"
if [ -z "$MODDIR" ]; then
    if [ -f "${0%/*}/../module.prop" ]; then
        MODDIR="$(CDPATH= cd -- "${0%/*}/.." 2>/dev/null && pwd)"
    else
        MODDIR="/data/adb/modules/ziyu"
    fi
fi
MODULE_DIR="$MODDIR"
[ ! -f "${MODDIR:-${MODULE_DIR:-/data/adb/modules/ziyu}}/common/user_storage.sh" ] || {
    . "${MODDIR:-${MODULE_DIR:-/data/adb/modules/ziyu}}/common/user_storage.sh"
    ziyu_user_storage_environment "${MODDIR:-${MODULE_DIR:-/data/adb/modules/ziyu}}"
}
USER_FONTS_DIR="${ZIYU_PUBLIC_DIR:-/sdcard/ziyu}/fonts"
USER_IMPORT_DIR="${ZIYU_PUBLIC_DIR:-/sdcard/ziyu}/import"
PYROOT="$MODDIR/common/python"
PYBIN="$PYROOT/bin/ziyu-python"
WEB_CONVERTER="$MODDIR/common/font_web_convert.py"
MAX_BYTES=268435456
# 单字体上限跟随设置页的“字体大小上限”（默认 256 MB）。
if [ -f "$MODDIR/common/import_limit.sh" ]; then
    IMPORT_LIMIT_LIBRARY_ONLY=1 . "$MODDIR/common/import_limit.sh"
    MAX_BYTES=$(import_limit_get_bytes)
fi

[ -f "$MODDIR/common/util_functions.sh" ] && . "$MODDIR/common/util_functions.sh"
[ -f "$MODDIR/common/font_check.sh" ] && . "$MODDIR/common/font_check.sh"
[ -f "$MODDIR/common/font_import.sh" ] && . "$MODDIR/common/font_import.sh"
[ -f "$MODDIR/common/font_import_compat.sh" ] && . "$MODDIR/common/font_import_compat.sh"

json_escape() {
    printf '%s' "$1" | sed 's/\\/\\\\/g; s/"/\\"/g' | tr '\n\r' '  '
}

fail_json() {
    printf '{"status":"error","message":"%s"}\n' "$(json_escape "$1")"
    return 1
}

trusted_source() {
    case "$1" in
        /data/user/0/io.github.shishui611_art.ziyu/cache/native_import/*|\
        /data/data/io.github.shishui611_art.ziyu/cache/native_import/*|\
        /data/user/0/io.github.shishui611_art.ziyu.debug/cache/native_import/*|\
        /data/data/io.github.shishui611_art.ziyu.debug/cache/native_import/*) return 0 ;;
    esac
    return 1
}

file_hash() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$1" 2>/dev/null | awk '{print $1}'
    elif command -v busybox >/dev/null 2>&1; then
        busybox sha256sum "$1" 2>/dev/null | awk '{print $1}'
    else
        return 1
    fi
}

safe_stem() {
    _name=$(basename "$1" 2>/dev/null)
    _name="${_name%.*}"
    _name=$(printf '%s' "$_name" | tr -d '\r\n' | sed -E '
        s/[[:cntrl:]]//g;
        s#[\\/:*?"<>|]+#-#g;
        s/[[:space:]]+/ /g;
        s/^[ .-]+//;
        s/[ .-]+$//')
    _name=$(printf '%s' "$_name" | cut -c1-80)
    [ -n "$_name" ] || _name="ImportedFont"
    printf '%s\n' "$_name"
}

invalidate_font_cache() {
    rm -f "$MODDIR/config/native_font_index.json" \
          "$MODDIR/config/native_font_index.key" \
          "$MODDIR/config/recent_fonts.conf" 2>/dev/null || true
    rm -rf "$MODDIR/config/source-font-profiles" 2>/dev/null || true
    rm -rf "$MODDIR/config/universal-font-plans" 2>/dev/null || true
}

schedule_font_prewarm() {
    _sfp_family="$1"
    [ -n "$_sfp_family" ] || return 0
    _sfp_switch="$MODDIR/common/legacy_v14_4/font_switch_safe.sh"
    [ -f "$_sfp_switch" ] || return 0
    MODDIR="$MODDIR" ZIYU_PUBLIC_DIR="${ZIYU_PUBLIC_DIR:-/sdcard/ziyu}" \
        sh "$_sfp_switch" action prewarm-start "$_sfp_family" >/dev/null 2>&1 || true
    return 0
}

find_duplicate() {
    _source="$1"
    _hash="$2"
    _source_size=$(stat -c %s "$_source" 2>/dev/null)
    case "$_source_size" in ''|*[!0-9]*) _source_size=0 ;; esac
    for _file in "$USER_FONTS_DIR"/*.ttf "$USER_FONTS_DIR"/*.otf "$USER_FONTS_DIR"/*.ttc \
                 "$USER_FONTS_DIR"/*.TTF "$USER_FONTS_DIR"/*.OTF "$USER_FONTS_DIR"/*.TTC; do
        [ -f "$_file" ] || continue
        _candidate_size=$(stat -c %s "$_file" 2>/dev/null)
        [ "$_candidate_size" = "$_source_size" ] || continue
        [ "$(file_hash "$_file")" = "$_hash" ] && { printf '%s\n' "$_file"; return 0; }
    done
    return 1
}

remove_stale_ttc_faces() {
    _rst_prefix="$1"
    _rst_removed=false
    [ -n "$_rst_prefix" ] || return 0
    for _rst_file in "$USER_FONTS_DIR"/*-TTCFace*-"$_rst_prefix".ttf \
                     "$USER_FONTS_DIR"/*-TTCFace*-"$_rst_prefix".otf; do
        [ -f "$_rst_file" ] || continue
        case "$(basename "$_rst_file")" in
            *-TTCFace[0-9]*-"$_rst_prefix".ttf|*-TTCFace[0-9]*-"$_rst_prefix".otf)
                rm -f "$_rst_file" 2>/dev/null && _rst_removed=true
                ;;
        esac
    done
    if [ "${_rst_removed:-false}" = true ]; then invalidate_font_cache; fi
    return 0
}

import_font_file() {
    _src="$1"
    _display="$2"
    _format=""
    if type font_detect_format >/dev/null 2>&1; then
        _format=$(font_detect_format "$_src" 2>/dev/null)
    fi
    case "$_format" in
        TTF) _ext=ttf ;;
        OTF) _ext=otf ;;
        TTC) _ext=ttc ;;
        *) fail_json "文件不是受支持的 TTF、OTF 或 TTC 字体"; return ;;
    esac

    if type font_validate >/dev/null 2>&1 && ! font_validate "$_src" text >/dev/null 2>&1; then
        fail_json "${FONT_CHECK_ERROR:-字体文件校验失败}"
        return
    fi

    _hash=$(file_hash "$_src")
    [ -n "$_hash" ] || { fail_json "无法计算字体 SHA-256"; return; }
    mkdir -p "$USER_FONTS_DIR" 2>/dev/null || { fail_json "无法创建字体目录"; return; }

    _duplicate=$(find_duplicate "$_src" "$_hash")
    if [ -f "$_duplicate" ]; then
        [ "$_format" = TTC ] && remove_stale_ttc_faces "$(printf '%s' "$_hash" | cut -c1-10)"
        _family=$(detect_font_family "$(basename "$_duplicate")")
        schedule_font_prewarm "$_family"
        printf '{"status":"ok","data":{"kind":"font","id":"%s","name":"%s","format":"%s","duplicate":true,"message":"字体已存在，未重复导入"}}\n' \
            "$(json_escape "$_family")" "$(json_escape "$(safe_stem "$_display")")" "$_format"
        return
    fi

    _stem=$(safe_stem "$_display")
    _target="$USER_FONTS_DIR/${_stem}.${_ext}"
    if [ -e "$_target" ]; then
        _target="$USER_FONTS_DIR/${_stem}-$(printf '%s' "$_hash" | cut -c1-10).${_ext}"
    fi
    cp -f "$_src" "$_target" 2>/dev/null || { fail_json "无法复制字体到用户字体目录"; return; }
    chmod 0644 "$_target" 2>/dev/null || true
    [ "$_format" = TTC ] && remove_stale_ttc_faces "$(printf '%s' "$_hash" | cut -c1-10)"
    invalidate_font_cache
    _family=$(detect_font_family "$(basename "$_target")")
    _supports_cjk=false
    _probe=$(import_probe_metadata "$_target" 2>/dev/null)
    if [ -n "$_probe" ]; then
        IFS='|' read -r _probe_family _probe_subfamily _probe_weight _probe_italic _probe_variable _probe_supports_cjk <<EOF_RAW_PROBE
$_probe
EOF_RAW_PROBE
        [ "$_probe_supports_cjk" = true ] && _supports_cjk=true
    fi
    _is_color="${FONT_CHECK_COLOR:-false}"
    {
        printf 'name=%s\n' "$_stem"
        printf 'description=直接导入字体文件\n'
        printf 'supports_cjk=%s\n' "$_supports_cjk"
        printf 'is_variable=%s\n' "${_probe_variable:-false}"
        printf 'is_color=%s\n' "$_is_color"
    } > "$USER_FONTS_DIR/${_family}.conf" 2>/dev/null || true
    schedule_font_prewarm "$_family" "$_hash"
    printf '{"status":"ok","data":{"kind":"font","id":"%s","name":"%s","format":"%s","supportsCjk":%s,"color":%s,"duplicate":false,"message":"字体已导入"}}\n' \
        "$(json_escape "$_family")" "$(json_escape "$_stem")" "$_format" "$_supports_cjk" "$_is_color"
}

import_web_font_file() {
    _iwf_src="$1"
    _iwf_display="$2"
    [ -x "$PYBIN" ] && [ -f "$WEB_CONVERTER" ] || {
        fail_json "网页字体转换组件不可用"
        return
    }
    _iwf_tmp="$MODDIR/cache/web-font-import.$$"
    rm -rf "$_iwf_tmp" 2>/dev/null || true
    mkdir -p "$_iwf_tmp" 2>/dev/null || { fail_json "无法创建网页字体转换目录"; return; }

    _iwf_result=$(
        PYTHONHOME="$PYROOT" \
        PYTHONPATH="$MODDIR/common:$PYROOT/lib/python3.14:$PYROOT/lib/python3.14/site-packages" \
        LD_LIBRARY_PATH="$PYROOT/lib:$PYROOT/lib/python3.14/lib-dynload${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
        "$PYBIN" "$WEB_CONVERTER" --input "$_iwf_src" --output-dir "$_iwf_tmp" 2>/dev/null
    )
    _iwf_rc=$?
    if [ "$_iwf_rc" -ne 0 ]; then
        _iwf_message=$(printf '%s\n' "$_iwf_result" | sed -n 's/.*"message":"\([^"]*\)".*/\1/p' | tail -n1)
        rm -rf "$_iwf_tmp" 2>/dev/null || true
        [ -n "$_iwf_message" ] || _iwf_message="网页字体转换失败"
        fail_json "$_iwf_message"
        return
    fi

    _iwf_converted=$(find "$_iwf_tmp" -maxdepth 1 -type f \( -name '*.ttf' -o -name '*.otf' \) -print 2>/dev/null | head -n1)
    if [ ! -f "$_iwf_converted" ]; then
        rm -rf "$_iwf_tmp" 2>/dev/null || true
        fail_json "网页字体转换没有生成可用 SFNT"
        return
    fi

    _iwf_import=$(import_font_file "$_iwf_converted" "$_iwf_display")
    _iwf_import_rc=$?
    rm -rf "$_iwf_tmp" 2>/dev/null || true
    printf '%s\n' "$_iwf_import"
    return "$_iwf_import_rc"
}

import_zip_file() {
    _src="$1"
    _display="$2"
    _archive_ext=$(printf '%s' "${_display##*.}" | tr '[:upper:]' '[:lower:]')
    [ "$_archive_ext" = mtz ] || command -v unzip >/dev/null 2>&1 || command -v busybox >/dev/null 2>&1 || {
        fail_json "系统缺少 unzip，无法导入字体模块 ZIP"
        return
    }
    type import_zip_package >/dev/null 2>&1 || {
        fail_json "安全字体模块导入器不可用"
        return
    }
    mkdir -p "$USER_IMPORT_DIR" 2>/dev/null || { fail_json "无法创建导入目录"; return; }
    _hash=$(file_hash "$_src")
    [ -n "$_hash" ] || { fail_json "无法计算 ZIP SHA-256"; return; }
    _stem=$(safe_stem "$_display")
    _target="$USER_IMPORT_DIR/${_stem}.${_archive_ext}"
    [ ! -e "$_target" ] || _target="$USER_IMPORT_DIR/${_stem}-$(printf '%s' "$_hash" | cut -c1-10).${_archive_ext}"
    cp -f "$_src" "$_target" 2>/dev/null || { fail_json "无法复制 ZIP 到安全导入目录"; return; }
    chmod 0644 "$_target" 2>/dev/null || true

    _error_file="$MODDIR/cache/native-import-zip-error.$$"
    mkdir -p "${_error_file%/*}" 2>/dev/null || true
    _result=$(import_zip_package "$(basename "$_target")" 2>"$_error_file")
    _rc=$?
    _stderr=$(tail -n 6 "$_error_file" 2>/dev/null | tr '\n\r' '  ')
    rm -f "$_error_file" "$_target" 2>/dev/null || true
    invalidate_font_cache

    _json=$(printf '%s\n' "$_result" | sed -n '/^[[:space:]]*{/p' | tail -n1)
    if [ -n "$_json" ]; then
        printf '%s\n' "$_json"
    else
        _detail=$(printf '%s' "${_stderr:-$_result}" | sed -E 's/[[:space:]]+/ /g; s/^ //; s/ $//' | cut -c1-180)
        [ -n "$_detail" ] || _detail="安全导入器没有返回结果（代码 $_rc）"
        fail_json "字体包导入失败：$_detail"
    fi
}

source_path="${1:-}"
display_name="${2:-}"
# The source regression harness loads these functions to exercise direct font imports.
if [ "${NATIVE_IMPORT_LIBRARY_ONLY:-false}" = true ]; then
    return 0 2>/dev/null || exit 0
fi
[ -n "$source_path" ] || { fail_json "未指定待导入文件"; exit 0; }
trusted_source "$source_path" || { fail_json "导入来源目录不受信任"; exit 0; }
[ -f "$source_path" ] || { fail_json "待导入文件不存在"; exit 0; }
_bytes=$(stat -c '%s' "$source_path" 2>/dev/null || wc -c < "$source_path" 2>/dev/null | tr -d '[:space:]')
case "$_bytes" in ''|*[!0-9]*) _bytes=0 ;; esac
[ "$_bytes" -gt 0 ] && [ "$_bytes" -le "$MAX_BYTES" ] || { fail_json "文件为空或超过 $((MAX_BYTES / 1024 / 1024)) MB 限制"; exit 0; }
[ -n "$display_name" ] || display_name=$(basename "$source_path")
_ext=$(printf '%s' "${display_name##*.}" | tr '[:upper:]' '[:lower:]')
case "$_ext" in
    ttf|otf|ttc) import_font_file "$source_path" "$display_name" ;;
    woff|woff2) import_web_font_file "$source_path" "$display_name" ;;
    zip|mtz) import_zip_file "$source_path" "$display_name" ;;
    *) fail_json "请选择字体文件、ZIP 或 MTZ 字体包" ;;
esac
exit 0
