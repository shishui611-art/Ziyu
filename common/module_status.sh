#!/system/bin/sh
# 字域：在 Root 管理器中显示简洁的当前字体状态。
# module.prop 的“当前字体”只描述用户实际选择/挂载结果，不承担设备可信验证 UI。
set +e

MODDIR="${MODDIR:-}"
if [ -z "$MODDIR" ]; then
    if [ -f "${0%/*}/../module.prop" ]; then
        MODDIR="$(CDPATH= cd -- "${0%/*}/.." 2>/dev/null && pwd)"
    else
        MODDIR="/data/adb/modules/ziyu"
    fi
fi

PROP="$MODDIR/module.prop"
ACTIVE="${1:-}"
[ -n "$ACTIVE" ] || ACTIVE=$(head -n1 "$MODDIR/config/active_font.conf" 2>/dev/null | tr -d '\r\n')
[ -n "$ACTIVE" ] || ACTIVE="default"

case "$ACTIVE" in
    default) DISPLAY="系统默认字体" ;;
    mix)
        CJK=$(sed -n 's/^cjk=//p' "$MODDIR/config/font_mix.conf" 2>/dev/null | head -n1 | tr -d '\r\n')
        LATIN=$(sed -n 's/^latin=//p' "$MODDIR/config/font_mix.conf" 2>/dev/null | head -n1 | tr -d '\r\n')
        DIGIT=$(sed -n 's/^digit=//p' "$MODDIR/config/font_mix.conf" 2>/dev/null | head -n1 | tr -d '\r\n')
        if [ -n "$CJK$LATIN$DIGIT" ]; then
            DISPLAY="组合：${CJK:-默认} / ${LATIN:-默认} / ${DIGIT:-默认}"
        else
            DISPLAY="组合字体"
        fi
        ;;
    *) DISPLAY=$(printf '%s' "$ACTIVE" | tr '\r\n' '  ') ;;
esac

EFFECTIVE_DISPLAY="$DISPLAY"
_ms_prefix='[已生效]'
_ms_extra=''
[ ! -f "$MODDIR/common/font_live_state.sh" ] || . "$MODDIR/common/font_live_state.sh"
if type ziyu_pending_physical >/dev/null 2>&1 && ziyu_pending_physical "$MODDIR"; then
    _ms_prefix='[待重启]'
    EFFECTIVE_DISPLAY="$DISPLAY"
elif [ "$ACTIVE" = default ]; then
    _ms_prefix='[默认字体]'
    EFFECTIVE_DISPLAY="系统默认字体"
else
    VERIFY="$MODDIR/config/device-font-load-verification.conf"
    VERIFY_STATE=$(sed -n 's/^state=//p' "$VERIFY" 2>/dev/null | head -n1)
    MOUNT_STATE=$(sed -n 's/^state=//p' "$MODDIR/config/self-mount.conf" 2>/dev/null | head -n1)
    if [ -f "$MODDIR/config/text_reboot_required.conf" ]; then
        _ms_prefix='[待重启]'
        EFFECTIVE_DISPLAY="$DISPLAY"
    elif [ "$MOUNT_STATE" = failed ] || [ "$VERIFY_STATE" = failed ]; then
        _ms_prefix='[未生效]'
        EFFECTIVE_DISPLAY="$DISPLAY（当前使用系统默认）"
    else
        _ms_slots=0
        if [ -d "$MODDIR/.ziyu-payload" ]; then
            for _ms_f in "$MODDIR/.ziyu-payload"/*/fonts/*.ttf "$MODDIR/.ziyu-payload"/*/fonts/*.otf "$MODDIR/.ziyu-payload"/*/fonts/*.ttc; do
                [ -f "$_ms_f" ] && _ms_slots=$((_ms_slots + 1))
            done
        fi
        _ms_backend=''
        _ms_mb="$MODDIR/config/mount-backend.conf"
        if [ -f "$_ms_mb" ]; then
            _ms_act=$(sed -n 's/^active_backend=//p' "$_ms_mb" 2>/dev/null | head -n1 | tr -d '\r')
            _ms_prov=$(sed -n 's/^provider_id=//p' "$_ms_mb" 2>/dev/null | head -n1 | tr -d '\r')
            case "$_ms_act:$_ms_prov" in
                external:nomount) _ms_backend='NoMount' ;;
                external:hybrid-mount|external:hybrid_mount) _ms_backend='Hybrid Mount' ;;
                external:mountify) _ms_backend='Mountify' ;;
                external:meta-overlayfs) _ms_backend='meta-overlayfs' ;;
                self:*) _ms_backend='自挂载' ;;
                manager:*) _ms_backend='管理器挂载' ;;
            esac
        fi
        [ "$_ms_slots" -gt 0 ] && _ms_extra="${_ms_extra} · ${_ms_slots} 槽位"
        [ -n "$_ms_backend" ] && _ms_extra="${_ms_extra} · ${_ms_backend}"
    fi
fi

DESCRIPTION="${_ms_prefix} ${EFFECTIVE_DISPLAY}${_ms_extra}"
[ -f "$PROP" ] || exit 0
# Status polling must not rewrite the version/properties file every second.
if grep -Fxq "description=$DESCRIPTION" "$PROP" 2>/dev/null; then
    printf '%s\n' "$DESCRIPTION"
    exit 0
fi
TMP="$PROP.tmp.$$"
awk -v description="$DESCRIPTION" '
BEGIN { replaced=0 }
/^description=/ { print "description=" description; replaced=1; next }
{ print }
END { if (!replaced) print "description=" description }
' "$PROP" > "$TMP" 2>/dev/null && mv -f "$TMP" "$PROP" 2>/dev/null
chmod 0644 "$PROP" 2>/dev/null || true
printf '%s\n' "$DESCRIPTION"
exit 0
