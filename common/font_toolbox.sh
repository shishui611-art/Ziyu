#!/system/bin/sh
# 离线字体加工工具箱入口：解析用户字体库文件，调用内置 Python/FontTools/HarfBuzz。
set +e

MODDIR="${MODDIR:-${MODULE_DIR:-}}"
if [ -z "$MODDIR" ]; then
    if [ -f "${0%/*}/../module.prop" ]; then
        MODDIR="$(CDPATH= cd -- "${0%/*}/.." 2>/dev/null && pwd)"
    else
        MODDIR="/data/adb/modules/ziyu"
    fi
fi
export MODDIR

[ ! -f "$MODDIR/common/user_storage.sh" ] || {
    . "$MODDIR/common/user_storage.sh"
    ziyu_user_storage_environment "$MODDIR"
}
ZIYU_PUBLIC_DIR="${ZIYU_PUBLIC_DIR:-/sdcard/ziyu}"
FONTS_DIR="$ZIYU_PUBLIC_DIR/fonts"
PYROOT="$MODDIR/common/python"
PYBIN="$PYROOT/bin/ziyu-python"
TOOL_PY="$MODDIR/common/font_toolbox.py"

[ -x "$PYBIN" ] && [ -f "$TOOL_PY" ] || {
    printf '{"status":"error","message":"字体工具箱运行时不可用"}\n'
    exit 1
}

_tb_resolve() {
    _tbr_id="$1"
    [ -n "$_tbr_id" ] && [ "$_tbr_id" != default ] || return 1
    case "$_tbr_id" in */*|*\\*|..*|\.*|*'
'*) return 1 ;; esac
    for _tbr_ext in "" .ttf .otf .ttc .otc .TTF .OTF .TTC .OTC; do
        _tbr_cand="$FONTS_DIR/${_tbr_id}${_tbr_ext}"
        if [ -f "$_tbr_cand" ] && [ ! -L "$_tbr_cand" ]; then
            printf '%s\n' "$_tbr_cand"
            return 0
        fi
    done
    for _tbr_f in "$FONTS_DIR"/*; do
        [ -f "$_tbr_f" ] && [ ! -L "$_tbr_f" ] || continue
        _tbr_base="${_tbr_f##*/}"
        _tbr_stem="${_tbr_base%.*}"
        if [ "$_tbr_stem" = "$_tbr_id" ]; then
            printf '%s\n' "$_tbr_f"
            return 0
        fi
    done
    return 1
}

_tb_py() {
    PYTHONHOME="$PYROOT" \
    PYTHONPATH="$MODDIR/common:$PYROOT/lib/python3.14:$PYROOT/lib/python3.14/site-packages" \
    LD_LIBRARY_PATH="$PYROOT/lib:$PYROOT/lib/python3.14/lib-dynload${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
        "$PYBIN" "$TOOL_PY" "$@"
}

_tb_invalidate() {
    rm -f "$MODDIR/config/native_font_index.json" "$MODDIR/config/native_font_index.key" \
        "$MODDIR/config/webui_font_list.json" "$MODDIR/config/webui_font_list.key" 2>/dev/null || true
}

_tb_cmd="${1:-}"
[ -n "$_tb_cmd" ] || { printf '{"status":"error","message":"缺少工具命令"}\n'; exit 2; }
shift

case "$_tb_cmd" in
    inspect)
        _tb_src=$(_tb_resolve "${1:-}") || { printf '{"status":"error","message":"未找到对应字体文件"}\n'; exit 1; }
        _tb_corpus="$MODDIR/docs/font-test-baseline/coolapk-53620096-r1.txt"
        if [ -f "$_tb_corpus" ]; then _tb_py inspect "$_tb_src" --corpus "$_tb_corpus"
        else _tb_py inspect "$_tb_src"; fi
        ;;
    diff)
        _tb_a=$(_tb_resolve "${1:-}") || { printf '{"status":"error","message":"未找到第一款字体"}\n'; exit 1; }
        _tb_b=$(_tb_resolve "${2:-}") || { printf '{"status":"error","message":"未找到第二款字体"}\n'; exit 1; }
        _tb_py diff "$_tb_a" "$_tb_b"
        ;;
    colon_align)
        _tb_src=$(_tb_resolve "${1:-}") || { printf '{"status":"error","message":"未找到对应字体文件"}\n'; exit 1; }
        _tb_out=$(_tb_py colon-align "$_tb_src" "$FONTS_DIR" --offset-percent "${2:-0}")
        _tb_rc=$?
        [ "$_tb_rc" -eq 0 ] && _tb_invalidate
        printf '%s\n' "$_tb_out"
        exit "$_tb_rc"
        ;;
    visual_tune)
        _tb_src=$(_tb_resolve "${1:-}") || { printf '{"status":"error","message":"未找到对应字体文件"}\n'; exit 1; }
        _tb_line="${2:-1.0}"
        _tb_size="${3:-100}"
        _tb_wght="${4:-}"
        if [ -n "$_tb_wght" ]; then
            _tb_out=$(_tb_py visual-tune "$_tb_src" "$FONTS_DIR" --line-scale "$_tb_line" --size-percent "$_tb_size" --default-weight "$_tb_wght")
        else
            _tb_out=$(_tb_py visual-tune "$_tb_src" "$FONTS_DIR" --line-scale "$_tb_line" --size-percent "$_tb_size")
        fi
        _tb_rc=$?
        [ "$_tb_rc" -eq 0 ] && _tb_invalidate
        printf '%s\n' "$_tb_out"
        exit "$_tb_rc"
        ;;
    slim)
        _tb_src=$(_tb_resolve "${1:-}") || { printf '{"status":"error","message":"未找到对应字体文件"}\n'; exit 1; }
        _tb_scripts="${2:-cjk_latin}"
        _tb_drop="${3:-1}"
        if [ "$_tb_drop" = 1 ]; then
            _tb_out=$(_tb_py slim "$_tb_src" "$FONTS_DIR" --keep-scripts "$_tb_scripts" --drop-legacy-tables)
        else
            _tb_out=$(_tb_py slim "$_tb_src" "$FONTS_DIR" --keep-scripts "$_tb_scripts")
        fi
        _tb_rc=$?
        [ "$_tb_rc" -eq 0 ] && _tb_invalidate
        printf '%s\n' "$_tb_out"
        exit "$_tb_rc"
        ;;
    ttc_split)
        _tb_src=$(_tb_resolve "${1:-}") || { printf '{"status":"error","message":"未找到对应字体文件"}\n'; exit 1; }
        _tb_out=$(_tb_py ttc-split "$_tb_src" "$FONTS_DIR")
        _tb_rc=$?
        [ "$_tb_rc" -eq 0 ] && _tb_invalidate
        printf '%s\n' "$_tb_out"
        exit "$_tb_rc"
        ;;
    vf_split)
        _tb_src=$(_tb_resolve "${1:-}") || { printf '{"status":"error","message":"未找到对应字体文件"}\n'; exit 1; }
        _tb_out=$(_tb_py vf-split "$_tb_src" "$FONTS_DIR" "${2:-300,400,500,700}")
        _tb_rc=$?
        [ "$_tb_rc" -eq 0 ] && _tb_invalidate
        printf '%s\n' "$_tb_out"
        exit "$_tb_rc"
        ;;
    punct_tune)
        _tb_src=$(_tb_resolve "${1:-}") || { printf '{"status":"error","message":"未找到对应字体文件"}\n'; exit 1; }
        _tb_out=$(_tb_py punct-tune "$_tb_src" "$FONTS_DIR" --mode "${2:-center}")
        _tb_rc=$?
        [ "$_tb_rc" -eq 0 ] && _tb_invalidate
        printf '%s\n' "$_tb_out"
        exit "$_tb_rc"
        ;;
    char_color)
        _tb_src=$(_tb_resolve "${1:-}") || { printf '{"status":"error","message":"未找到对应字体文件"}\n'; exit 1; }
        _tb_out=$(_tb_py char-color "$_tb_src" "$FONTS_DIR" "${2:-}" "${3:-#FF5722}")
        _tb_rc=$?
        [ "$_tb_rc" -eq 0 ] && _tb_invalidate
        printf '%s\n' "$_tb_out"
        exit "$_tb_rc"
        ;;
    *)
        printf '{"status":"error","message":"未知工具命令"}\n'
        exit 2
        ;;
esac
