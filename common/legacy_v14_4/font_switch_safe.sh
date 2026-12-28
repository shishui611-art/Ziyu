#!/system/bin/sh
# Ziyu safe physical font switch core.
# Foreground switching never renames, deletes or rewrites the payload used by the
# current Android boot. It builds .ziyu-payload-next off-line; post-fs-data activates
# that tree before Ziyu mounts fonts on the following complete boot.
set +e

# Composite compatibility workers execute inside .legacy-v14-runtime and pass that
# directory as MODDIR. Their actual module is exported as ZIYU_REAL_MODDIR. Always
# commit next-boot payload/state to the real module when that trusted hint is present.
_REALMOD_HINT="${ZIYU_REAL_MODDIR:-}"
if [ -n "$_REALMOD_HINT" ] && [ -f "$_REALMOD_HINT/module.prop" ]; then
    MODDIR="$_REALMOD_HINT"
else
    MODDIR="${MODDIR:-}"
    if [ -z "$MODDIR" ]; then
        if [ -f "${0%/*}/../../module.prop" ]; then
            MODDIR="$(CDPATH= cd -- "${0%/*}/../.." 2>/dev/null && pwd)"
        else
            MODDIR="/data/adb/modules/ziyu"
        fi
    fi
fi
MODULE_DIR="$MODDIR"
CONFIG_DIR="$MODDIR/config"
LEGACY_DIR="$MODDIR/common/legacy_v14_4"
[ ! -f "${MODDIR:-${MODULE_DIR:-/data/adb/modules/ziyu}}/common/user_storage.sh" ] || {
    . "${MODDIR:-${MODULE_DIR:-/data/adb/modules/ziyu}}/common/user_storage.sh"
    ziyu_user_storage_environment "${MODDIR:-${MODULE_DIR:-/data/adb/modules/ziyu}}"
}
USER_ROOT="${ZIYU_PUBLIC_DIR:-/sdcard/ziyu}"
USER_FONTS_DIR="$USER_ROOT/fonts"
LIVE_PAYLOAD="$MODDIR/.ziyu-payload"
STAGE_PAYLOAD="$MODDIR/.ziyu-state/tmp/.ziyu-payload-stage.$$"
NEXT_PAYLOAD="$MODDIR/.ziyu-payload-next"
NEXT_STATE="$CONFIG_DIR/font-payload-next.conf"
SCHEMA_STATE="$CONFIG_DIR/font-payload-schema.conf"
ACTIVE_FONT_CONF="$CONFIG_DIR/active_font.conf"
LEGACY_MODE_CONF="$CONFIG_DIR/font_runtime_legacy_v14_4.conf"
TEXT_REBOOT_REQUIRED="$CONFIG_DIR/text_reboot_required.conf"
LOG_FILE="$MODDIR/logs/fontswitch.log"
SWITCH_LOCK="$MODDIR/.font_switch.lock"
PROGRESS_FILE="${ZIYU_SWITCH_PROGRESS_FILE:-}"
SWITCH_CACHE_ROOT="$CONFIG_DIR/safe-switch-cache"
SWITCH_VALIDATION_CACHE_ROOT="$CONFIG_DIR/safe-switch-validation"
SWITCH_CACHE_SCHEMA="safe-switch-metrics-v3-roles-real-weights"
SWITCH_CACHE_MAX_ENTRIES="${ZIYU_SWITCH_CACHE_MAX_ENTRIES:-3}"
SWITCH_CACHE_MAX_KB="${ZIYU_SWITCH_CACHE_MAX_KB:-786432}"
case "$SWITCH_CACHE_MAX_ENTRIES" in ''|*[!0-9]*) SWITCH_CACHE_MAX_ENTRIES=3 ;; esac
case "$SWITCH_CACHE_MAX_KB" in ''|*[!0-9]*) SWITCH_CACHE_MAX_KB=786432 ;; esac
[ "$SWITCH_CACHE_MAX_ENTRIES" -ge 1 ] 2>/dev/null || SWITCH_CACHE_MAX_ENTRIES=1
[ "$SWITCH_CACHE_MAX_KB" -ge 131072 ] 2>/dev/null || SWITCH_CACHE_MAX_KB=131072
LOCK_HELD=false

export MODULE_DIR ZIYU_PUBLIC_DIR="$USER_ROOT"
[ -f "$LEGACY_DIR/util_functions.sh" ] && . "$LEGACY_DIR/util_functions.sh"
[ -f "$LEGACY_DIR/font_check.sh" ] && . "$LEGACY_DIR/font_check.sh"
[ -f "$LEGACY_DIR/rom_adapters.sh" ] && . "$LEGACY_DIR/rom_adapters.sh"
[ -f "$MODDIR/common/font_switch_lock.sh" ] && . "$MODDIR/common/font_switch_lock.sh"
[ -f "$MODDIR/common/font_next_transaction.sh" ] && . "$MODDIR/common/font_next_transaction.sh"
[ -f "$MODDIR/common/background_task.sh" ] && . "$MODDIR/common/background_task.sh"
[ -f "$LEGACY_DIR/payload_clone.sh" ] && . "$LEGACY_DIR/payload_clone.sh"
HYPEROS_COMPAT="$LEGACY_DIR/hyperos_full_coverage.sh"
[ -f "$HYPEROS_COMPAT" ] && . "$HYPEROS_COMPAT"

type ensure_public_storage >/dev/null 2>&1 && ensure_public_storage
type check_coloros >/dev/null 2>&1 && check_coloros
type check_hyperos >/dev/null 2>&1 && check_hyperos
mkdir -p "$CONFIG_DIR" "$MODDIR/logs" "$USER_FONTS_DIR" 2>/dev/null || true

json_escape() {
    printf '%s' "$1" | sed 's/\\/\\\\/g; s/"/\\"/g' | tr '\n\r' '  '
}

_SAFE_SWITCH_CR="$(printf '\r')"
read_state_value() {
    [ -r "$1" ] || return 0
    while IFS= read -r _srv_line || [ -n "$_srv_line" ]; do
        case "$_srv_line" in "$2"=*) ;; *) continue ;; esac
        _srv_value=${_srv_line#*=}
        while :; do
            case "$_srv_value" in
                *"$_SAFE_SWITCH_CR"*) _srv_value=${_srv_value%%"$_SAFE_SWITCH_CR"*}${_srv_value#*"$_SAFE_SWITCH_CR"} ;;
                *) break ;;
            esac
        done
        printf '%s' "$_srv_value"
        return 0
    done < "$1"
    return 0
}

safe_hash_stream() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum | awk '{print $1}'
    elif command -v busybox >/dev/null 2>&1; then
        busybox sha256sum | awk '{print $1}'
    else
        cksum | awk '{print $1 "-" $2}'
    fi
}

safe_source_identity() {
    _ssi_file="$1"
    if command -v stat >/dev/null 2>&1; then
        stat -c '%d:%i:%s:%Y:%Z' "$_ssi_file" 2>/dev/null && return 0
    fi
    if command -v toybox >/dev/null 2>&1; then
        toybox stat -c '%d:%i:%s:%Y:%Z' "$_ssi_file" 2>/dev/null && return 0
    fi
    return 1
}

safe_inventory_identity() {
    _sii_file="$CONFIG_DIR/device_font_inventory.json"
    _sii_content='no-inventory'
    [ ! -s "$_sii_file" ] || _sii_content=''
    _sii_pyroot="$MODDIR/common/python"
    if [ -n "$_sii_content" ]; then
        :
    elif [ -x "$_sii_pyroot/bin/ziyu-python" ] && [ -f "$MODDIR/common/font_cache_identity.py" ]; then
        _sii_content=$(PYTHONHOME="$_sii_pyroot" \
            PYTHONPATH="$_sii_pyroot/lib/python3.14:$_sii_pyroot/lib/python3.14/site-packages" \
            LD_LIBRARY_PATH="$_sii_pyroot/lib:$_sii_pyroot/lib/python3.14/lib-dynload${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
            "$_sii_pyroot/bin/ziyu-python" "$MODDIR/common/font_cache_identity.py" "$_sii_file" 2>/dev/null)
        [ "$?" -eq 0 ] || _sii_content=''
    fi
    if [ -z "$_sii_content" ] && [ -s "$_sii_file" ]; then
        # If JSON/runtime is unavailable, retain the conservative byte identity.
        if command -v cksum >/dev/null 2>&1; then
            _sii_content=$(cksum "$_sii_file" 2>/dev/null | awk '{print $1 ":" $2}')
        elif command -v busybox >/dev/null 2>&1; then
            _sii_content=$(busybox cksum "$_sii_file" 2>/dev/null | awk '{print $1 ":" $2}')
        else
            _sii_content=$(safe_source_identity "$_sii_file")
        fi
    fi
    _sii_snapshot="$CONFIG_DIR/stock-font-snapshot/manifest.json"
    _sii_snapshot_identity='no-stock-snapshot'
    if [ -s "$_sii_snapshot" ] && [ ! -L "$_sii_snapshot" ]; then
        _sii_snapshot_identity=$(safe_hash_stream < "$_sii_snapshot")
    fi
    printf '%s|stock-snapshot:%s\n' "$_sii_content" "$_sii_snapshot_identity"
}

safe_mapper_identity() {
    {
        for _smi_file in "$LEGACY_DIR/rom_adapters.sh" \
                         "$LEGACY_DIR/util_functions.sh" \
                         "$MODDIR/common/hyperos_stage_complete.sh" \
                         "$MODDIR/common/coloros_stage_complete.sh" \
                         "$MODDIR/common/hyperos_metrics_batch.py" \
                         "$MODDIR/common/font_metrics_io.py" \
                         "$MODDIR/common/font_ui_width.py" \
                         "$MODDIR/common/font_parallel.py" \
                         "$MODDIR/common/font_metrics_normalize.py" \
                         "$MODDIR/common/coloros_metrics_batch.py" \
                         "$MODDIR/common/originos_stage_complete.py" \
                         "$MODDIR/common/font_scan_profile.py" \
                         "$MODDIR/common/hyperos_physical_policy.py" \
                         "$MODDIR/common/font_role_policy.py" \
                         "$MODDIR/common/font_expansion_guard.py" \
                         "$MODDIR/common/slot_coverage.sh" \
                         "$MODDIR/common/slot_discovery_cfs.sh" \
                         "$MODDIR/config/tools/keep-lockscreen.conf" \
                         "$MODDIR/config/tools/slot-coverage-enabled.conf" \
                         "$MODDIR/config/slot-coverage-enabled.conf" \
                         "$MODDIR/config/tools/slot-coverage-limit.conf" \
                         "$MODDIR/common/font_slot_overrides.py" \
                         "$MODDIR/common/font_slot_weight.py" \
                         "$MODDIR/common/font_slot_coverage.py" \
                         "$MODDIR/common/font_slot_compat.py" \
                         "$MODDIR/common/font_script_support.py" \
                         "$MODDIR/common/font_default_restore.py" \
                         "$MODDIR/common/font_clipping_compat.py" \
                         "$MODDIR/common/font_clipping_variable.py" \
                         "$MODDIR/common/font_clipping_stage.py" \
                         "$MODDIR/common/font_native_glyphs.py" \
                         "$MODDIR/common/font_native_cff.py" \
                         "$MODDIR/common/font_native_instance.py" \
                         "$MODDIR/common/font-native-instance" \
                         "$MODDIR/common/font_digest_cache.py" \
                         "$MODDIR/common/coloros_global.sh" \
                         "$MODDIR/common/device_font_payload_policy.sh" \
                         "$MODDIR/common/font_role_shadow.py" \
                         "$MODDIR/common/universal_font_plan.py" \
                         "$MODDIR/common/composite_collection_build.py" \
                         "$MODDIR/common/font_ligatures.py" \
                         "$MODDIR/common/composite_collection_build.sh" \
                         "$MODDIR/common/composite_collection_contract.py" \
                         "$MODDIR/common/stock_font_snapshot.py" \
                         "$MODDIR/common/erofs_readonly_reader.py" \
                         "$MODDIR/common/stock_readonly_view.py" \
                         "$MODDIR/common/font_live_payload.py" \
                         "$MODDIR/common/font_source_profile.py" \
                         "$MODDIR/common/font_inventory.py" \
                         "$MODDIR/common/font_coverage.py" \
                         "$MODDIR/common/font_color_compat.py" \
                         "$MODDIR/common/font_face_weight.py" \
                         "$MODDIR/common/legacy_v14_4/composite_font.py" \
                         "$MODDIR/common/legacy_v14_4/font_switch_safe.sh" \
                         "$CONFIG_DIR/coloros_slot_groups.conf"; do
            [ -f "$_smi_file" ] || continue
            if command -v cksum >/dev/null 2>&1; then
                cksum "$_smi_file" 2>/dev/null | awk -v p="$_smi_file" '{print p "|" $1 "|" $2}'
            elif command -v busybox >/dev/null 2>&1; then
                busybox cksum "$_smi_file" 2>/dev/null | awk -v p="$_smi_file" '{print p "|" $1 "|" $2}'
            else
                printf '%s|%s\n' "$_smi_file" "$(safe_source_identity "$_smi_file" 2>/dev/null)"
            fi
        done
        _smi_rules="${ZIYU_SLOT_RULES_DIGEST:-}"
        if [ -z "$_smi_rules" ]; then
            if [ -e "$MODDIR/config/font-slot-overrides.json" ] || [ -L "$MODDIR/config/font-slot-overrides.json" ]; then
                _smi_rules=$(MODDIR="$MODDIR" sh "$MODDIR/common/font_slot_overrides.sh" identity) || return 1
            else
                _smi_rules=86ffabcf8a7873705ed73ff058cabc0f4c5bac2e8d82ce0b6f33bc059d47d226
            fi
        fi
        printf 'font-slot-overrides-v1|%s\n' "$_smi_rules"
    } | safe_hash_stream
}

safe_rom_identity() {
    if [ "${IS_HYPEROS:-false}" = true ]; then
        printf 'hyperos\n'
    elif [ "${IS_COLOROS:-false}" = true ]; then
        printf 'coloros\n'
    else
        printf 'generic\n'
    fi
}

safe_partition_list() {
    _spl_base='system system_ext product vendor odm oem my_product my_engineering my_company my_preload my_region my_stock oplus_product oplus_engineering oplus_version oplus_region mi_ext cust hw_product'
    printf '%s\n' "$_spl_base"
    _spl_manifest="$CONFIG_DIR/device_font_partitions.conf"
    [ -f "$_spl_manifest" ] || return 0
    _spl_seen=" $_spl_base "
    while IFS= read -r _spl_part; do
        case "$_spl_part" in ''|*[!A-Za-z0-9_]*|[0-9]*|_*) continue ;; esac
        case "$_spl_seen" in *" $_spl_part "*) continue ;; esac
        printf '%s\n' "$_spl_part"
        _spl_seen="$_spl_seen$_spl_part "
    done < "$_spl_manifest"
}

safe_validation_key() {
    _svk_file="$1"
    _svk_identity=$(safe_source_identity "$_svk_file") || return 1
    {
        printf 'safe-validation-v4-color-cmap\n'
        printf '%s\n' "$_svk_file"
        printf '%s\n' "$_svk_identity"
    } | safe_hash_stream
}

safe_validation_restore() {
    _svr_file="$1"
    _svr_key=$(safe_validation_key "$_svr_file") || return 1
    _svr_conf="$SWITCH_VALIDATION_CACHE_ROOT/$_svr_key.conf"
    [ -s "$_svr_conf" ] || return 1
    _svr_identity=$(safe_source_identity "$_svr_file") || return 1
    [ "$(read_state_value "$_svr_conf" valid)" = true ] || return 1
    [ "$(read_state_value "$_svr_conf" identity)" = "$_svr_identity" ] || return 1
    FONT_APPLY_MODE=$(read_state_value "$_svr_conf" applyMode)
    case "$FONT_APPLY_MODE" in global|fallback) ;; *) return 1 ;; esac
    FONT_CHECK_COLOR=$(read_state_value "$_svr_conf" color)
    case "$FONT_CHECK_COLOR" in true|false) ;; *) FONT_CHECK_COLOR=false ;; esac
    return 0
}

safe_validation_store() {
    _svs_file="$1"
    _svs_key=$(safe_validation_key "$_svs_file") || return 1
    _svs_identity=$(safe_source_identity "$_svs_file") || return 1
    mkdir -p "$SWITCH_VALIDATION_CACHE_ROOT" 2>/dev/null || return 1
    _svs_conf="$SWITCH_VALIDATION_CACHE_ROOT/$_svs_key.conf"
    {
        printf 'valid=true\n'
        printf 'identity=%s\n' "$_svs_identity"
        printf 'applyMode=%s\n' "${FONT_APPLY_MODE:-global}"
        printf 'color=%s\n' "${FONT_CHECK_COLOR:-false}"
        printf 'time=%s\n' "$(date +%s 2>/dev/null || echo 0)"
    } > "$_svs_conf.tmp.$$" 2>/dev/null || return 1
    mv -f "$_svs_conf.tmp.$$" "$_svs_conf" 2>/dev/null || return 1
    chmod 0600 "$_svs_conf" 2>/dev/null || true
}

safe_family_identity() {
    [ "${_ffx_family:-}" = "$1" ] && [ "${_ffx_dir:-}" = "$USER_FONTS_DIR" ] || return 1
    [ "$(safe_source_identity "$USER_FONTS_DIR")" = "$_switch_family_directory_identity" ] || return 1
    _sfi_records=$(
        for _sfi_role in variable thin extralight light regular medium semibold bold extrabold black; do
            select_family_snapshot_file "$_sfi_role"
            _sfi_file=$_ffx_selected
            [ -n "$_sfi_file" ] || continue
            _sfi_identity=$(safe_source_identity "$_sfi_file") || return 1
            printf '%s:%s:%s:%s\n' "$_sfi_role" "${#_sfi_file}" "$_sfi_file" "$_sfi_identity"
        done
    ) || return 1
    _sfi_manifest="$USER_FONTS_DIR/$1.conf"
    if [ -f "$_sfi_manifest" ] && [ ! -L "$_sfi_manifest" ]; then
        _sfi_manifest_identity=$(safe_source_identity "$_sfi_manifest") || return 1
        _sfi_manifest_hash=$(safe_hash_stream < "$_sfi_manifest") || return 1
        _sfi_records="$_sfi_records
manifest:${_sfi_manifest_identity}:${_sfi_manifest_hash}"
    fi
    printf '%s\n' "$_sfi_records" | safe_hash_stream
}

safe_switch_sources_unchanged() {
    [ "$(safe_source_identity "$_source")" = "$_switch_source_identity" ] &&
        [ "$(safe_family_identity "$_font")" = "$_switch_family_identity" ] || return 1
    [ -z "${_switch_rules_identity:-}" ] ||
        [ "$(safe_source_identity "$CONFIG_DIR/font-slot-overrides.json" 2>/dev/null || printf missing)" = "$_switch_rules_identity" ]
}

safe_switch_cache_context() {
    _sck_file="$1"; _sck_font="$2"
    _sck_identity=$(safe_source_identity "$_sck_file") || return 1
    _sck_family=$(safe_family_identity "$_sck_font") || return 1
    _sck_inventory=$(safe_inventory_identity)
    _sck_rom=$(safe_rom_identity)
    _sck_mapper=$(safe_mapper_identity)
    _sck_key=$({
        printf '%s\n' "$SWITCH_CACHE_SCHEMA"
        printf '%s\n' "$_sck_font"
        printf '%s\n' "$_sck_file"
        printf '%s\n' "$_sck_identity"
        printf 'family-sources-v1:%s\n' "$_sck_family"
        printf '%s\n' "$_sck_inventory"
        printf '%s\n' "$_sck_rom"
        printf '%s\n' "$_sck_mapper"
        printf 'font-clipping:%s\n' "${ZIYU_FONT_CLIP_ENABLED:-0}"
        printf 'preserve-line-metrics:%s\n' "${ZIYU_PRESERVE_LINE_METRICS:-0}"
    } | safe_hash_stream) || return 1
    [ -n "$_sck_key" ]
}

safe_switch_cache_key() {
    safe_switch_cache_context "$1" "$2" || return 1
    printf '%s\n' "$_sck_key"
}

safe_switch_cache_restore() {
    _scr_file="$1"; _scr_font="$2"
    safe_switch_cache_context "$_scr_file" "$_scr_font" || return 1
    _scr_key="$_sck_key"
    _scr_root="$SWITCH_CACHE_ROOT/$_scr_key"
    _scr_conf="$_scr_root/cache.conf"
    [ -s "$_scr_conf" ] && [ -d "$_scr_root/tree" ] || return 1
    [ "$(read_state_value "$_scr_conf" schema)" = "$SWITCH_CACHE_SCHEMA" ] || return 1
    [ "$(read_state_value "$_scr_conf" font)" = "$_scr_font" ] || return 1
    [ "$(read_state_value "$_scr_conf" sourceIdentity)" = "$_sck_identity" ] || return 1
    [ "$(read_state_value "$_scr_conf" familyIdentity)" = "$_sck_family" ] || return 1
    [ "$(read_state_value "$_scr_conf" inventoryIdentity)" = "$_sck_inventory" ] || return 1
    [ "$(read_state_value "$_scr_conf" rom)" = "$_sck_rom" ] || return 1
    [ "$(read_state_value "$_scr_conf" mapperIdentity)" = "$_sck_mapper" ] || return 1

    rm -rf "$STAGE_PAYLOAD/.ziyu-collection-proofs" 2>/dev/null || true
    _scr_restored=0
    for _scr_part in $(safe_partition_list); do
        _scr_src="$_scr_root/tree/$_scr_part/fonts"
        [ -d "$_scr_src" ] || continue
        mkdir -p "$STAGE_PAYLOAD/$_scr_part" 2>/dev/null || return 1
        rm -rf "$STAGE_PAYLOAD/$_scr_part/fonts" 2>/dev/null || true
        if cp -al "$_scr_src" "$STAGE_PAYLOAD/$_scr_part/fonts" 2>/dev/null ||            cp -af "$_scr_src" "$STAGE_PAYLOAD/$_scr_part/fonts" 2>/dev/null; then
            _scr_restored=$((_scr_restored + 1))
        else
            return 1
        fi
    done
    [ "$_scr_restored" -gt 0 ] || return 1
    if [ "${_collection_mix:-false}" = true ]; then
        _scr_proofs="$_scr_root/tree/.ziyu-collection-proofs"
        [ -d "$_scr_proofs" ] && [ ! -L "$_scr_proofs" ] || return 1
        cp -a "$_scr_proofs" "$STAGE_PAYLOAD/.ziyu-collection-proofs" 2>/dev/null || return 1
    fi
    if [ "${FONT_APPLY_MODE:-global}" != global ]; then
        for _scr_sidecar in .ziyu-script-report.json .ziyu-stock-preserved.paths; do
            [ -f "$_scr_root/tree/$_scr_sidecar" ] && [ ! -L "$_scr_root/tree/$_scr_sidecar" ] || return 1
            cp -f "$_scr_root/tree/$_scr_sidecar" "$STAGE_PAYLOAD/$_scr_sidecar" || return 1
        done
    fi
    [ "$(safe_source_identity "$_scr_file")" = "$_sck_identity" ] || return 1
    [ "$(safe_family_identity "$_scr_font")" = "$_sck_family" ] || return 1
    # Pruning is ordered by directory mtime. A successful reuse is a use, too.
    touch "$_scr_root" 2>/dev/null || true
    [ ! -f "$_scr_root/tree/.ziyu-metrics-report.json" ] ||         cp -f "$_scr_root/tree/.ziyu-metrics-report.json" "$STAGE_PAYLOAD/.ziyu-metrics-report.json" 2>/dev/null || true
    printf '[%s] [SAFE-SWITCH] cache hit font=%s key=%s partitions=%s\n'         "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo unknown)" "$_scr_font" "$_scr_key" "$_scr_restored"         >> "$LOG_FILE" 2>/dev/null || true
    return 0
}

safe_switch_cache_dir_kb() {
    _scdk_dir="$1"
    if command -v du >/dev/null 2>&1; then
        _scdk_value=$(du -sk "$_scdk_dir" 2>/dev/null | awk 'NR==1 {print $1}')
    elif command -v busybox >/dev/null 2>&1; then
        _scdk_value=$(busybox du -sk "$_scdk_dir" 2>/dev/null | awk 'NR==1 {print $1}')
    else
        _scdk_value=0
    fi
    case "$_scdk_value" in ''|*[!0-9]*) _scdk_value=0 ;; esac
    printf '%s\n' "$_scdk_value"
}

safe_switch_cache_prune() {
    [ -d "$SWITCH_CACHE_ROOT" ] || return 0
    _scp_kept=0
    _scp_used=0
    for _scp_dir in $(ls -1dt "$SWITCH_CACHE_ROOT"/* 2>/dev/null); do
        [ -d "$_scp_dir" ] || continue
        _scp_kb=$(safe_switch_cache_dir_kb "$_scp_dir")
        _scp_next=$((_scp_used + _scp_kb))
        if [ "$_scp_kept" -eq 0 ] || {
            [ "$_scp_kept" -lt "$SWITCH_CACHE_MAX_ENTRIES" ] &&
            [ "$_scp_next" -le "$SWITCH_CACHE_MAX_KB" ]
        }; then
            _scp_kept=$((_scp_kept + 1))
            _scp_used=$_scp_next
            continue
        fi
        rm -rf "$_scp_dir" 2>/dev/null || true
    done
    printf '[%s] [SAFE-SWITCH] cache prune kept=%s budget_kb=%s used_kb=%s\n' \
        "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo unknown)" \
        "$_scp_kept" "$SWITCH_CACHE_MAX_KB" "$_scp_used" >> "$LOG_FILE" 2>/dev/null || true
}

safe_switch_cache_store() {
    _scs_file="$1"; _scs_font="$2"
    safe_switch_sources_unchanged || return 1
    safe_switch_cache_context "$_scs_file" "$_scs_font" || return 1
    _scs_key="$_sck_key"
    _scs_root="$SWITCH_CACHE_ROOT/$_scs_key"
    _scs_stage="$SWITCH_CACHE_ROOT/.stage.$_scs_key.$$"
    rm -rf "$_scs_stage" 2>/dev/null || true
    mkdir -p "$_scs_stage/tree" 2>/dev/null || return 1
    _scs_saved=0
    for _scs_part in $(safe_partition_list); do
        _scs_src="$STAGE_PAYLOAD/$_scs_part/fonts"
        [ -d "$_scs_src" ] || continue
        find "$_scs_src" -type f -print -quit 2>/dev/null | grep -q . || continue
        mkdir -p "$_scs_stage/tree/$_scs_part" 2>/dev/null || { rm -rf "$_scs_stage"; return 1; }
        cp -al "$_scs_src" "$_scs_stage/tree/$_scs_part/fonts" 2>/dev/null ||             cp -af "$_scs_src" "$_scs_stage/tree/$_scs_part/fonts" 2>/dev/null || {
                rm -rf "$_scs_stage" 2>/dev/null || true
                return 1
            }
        _scs_saved=$((_scs_saved + 1))
    done
    [ "$_scs_saved" -gt 0 ] || { rm -rf "$_scs_stage" 2>/dev/null || true; return 1; }
    if [ "${FONT_APPLY_MODE:-global}" != global ]; then
        for _scs_sidecar in .ziyu-script-report.json .ziyu-stock-preserved.paths; do
            [ -f "$STAGE_PAYLOAD/$_scs_sidecar" ] && [ ! -L "$STAGE_PAYLOAD/$_scs_sidecar" ] || return 1
            cp -f "$STAGE_PAYLOAD/$_scs_sidecar" "$_scs_stage/tree/$_scs_sidecar" || return 1
        done
    fi
    if [ -d "$STAGE_PAYLOAD/.ziyu-collection-proofs" ] &&
       [ ! -L "$STAGE_PAYLOAD/.ziyu-collection-proofs" ]; then
        cp -a "$STAGE_PAYLOAD/.ziyu-collection-proofs" "$_scs_stage/tree/.ziyu-collection-proofs" 2>/dev/null || {
            rm -rf "$_scs_stage" 2>/dev/null || true
            return 1
        }
    fi
    [ ! -f "$STAGE_PAYLOAD/.ziyu-metrics-report.json" ] ||         cp -f "$STAGE_PAYLOAD/.ziyu-metrics-report.json" "$_scs_stage/tree/.ziyu-metrics-report.json" 2>/dev/null || true
    _scs_identity=$(safe_source_identity "$_scs_file") || { rm -rf "$_scs_stage"; return 1; }
    [ "$_scs_identity" = "$_sck_identity" ] || { rm -rf "$_scs_stage"; return 1; }
    [ "$(safe_family_identity "$_scs_font")" = "$_sck_family" ] || { rm -rf "$_scs_stage"; return 1; }
    safe_switch_sources_unchanged || { rm -rf "$_scs_stage"; return 1; }
    {
        printf 'schema=%s\n' "$SWITCH_CACHE_SCHEMA"
        printf 'font=%s\n' "$_scs_font"
        printf 'sourceIdentity=%s\n' "$_scs_identity"
        printf 'familyIdentity=%s\n' "$_sck_family"
        printf 'inventoryIdentity=%s\n' "$_sck_inventory"
        printf 'rom=%s\n' "$_sck_rom"
        printf 'mapperIdentity=%s\n' "$_sck_mapper"
        printf 'time=%s\n' "$(date +%s 2>/dev/null || echo 0)"
    } > "$_scs_stage/cache.conf" 2>/dev/null || { rm -rf "$_scs_stage"; return 1; }
    mkdir -p "$SWITCH_CACHE_ROOT" 2>/dev/null || { rm -rf "$_scs_stage"; return 1; }
    rm -rf "$_scs_root" 2>/dev/null || true
    mv -f "$_scs_stage" "$_scs_root" 2>/dev/null || { rm -rf "$_scs_stage"; return 1; }
    safe_switch_cache_prune
    printf '[%s] [SAFE-SWITCH] cache store font=%s key=%s partitions=%s\n'         "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo unknown)" "$_scs_font" "$_scs_key" "$_scs_saved"         >> "$LOG_FILE" 2>/dev/null || true
    return 0
}

progress() {
    _p="$1"; shift; _m="$*"
    printf '[%s] [SAFE-SWITCH] stage=%s message=%s\n' \
        "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo unknown)" "$_p" "$_m" >> "$LOG_FILE" 2>/dev/null || true
    [ -n "$PROGRESS_FILE" ] || return 0
    _tmp="${PROGRESS_FILE}.tmp.$$"
    {
        printf 'percent=%s\n' "$_p"
        printf 'message=%s\n' "$_m"
    } > "$_tmp" 2>/dev/null && mv -f "$_tmp" "$PROGRESS_FILE" 2>/dev/null || true
    chmod 0644 "$PROGRESS_FILE" 2>/dev/null || true
}

safe_error() {
    progress 100 "$1"
    printf '{"status":"error","message":"%s","pipeline":"next-boot-stage"}\n' "$(json_escape "$1")"
    return 1
}

lock_cleanup() {
    [ "$LOCK_HELD" = true ] || return 0
    if type ziyu_font_lock_release >/dev/null 2>&1; then
        ziyu_font_lock_release "$SWITCH_LOCK" "$$" >/dev/null 2>&1 || \
            ziyu_font_lock_force_clear "$SWITCH_LOCK" "$$" >/dev/null 2>&1 || true
    fi
    LOCK_HELD=false
}



safe_switch_cache_ready() {
    _scrd_file="$1"; _scrd_font="$2"
    safe_switch_cache_context "$_scrd_file" "$_scrd_font" || return 1
    _scrd_key="$_sck_key"
    _scrd_root="$SWITCH_CACHE_ROOT/$_scrd_key"
    _scrd_conf="$_scrd_root/cache.conf"
    [ -s "$_scrd_conf" ] && [ -d "$_scrd_root/tree" ] || return 1
    [ "$(read_state_value "$_scrd_conf" schema)" = "$SWITCH_CACHE_SCHEMA" ] || return 1
    [ "$(read_state_value "$_scrd_conf" font)" = "$_scrd_font" ] || return 1
    [ "$(read_state_value "$_scrd_conf" sourceIdentity)" = "$_sck_identity" ] || return 1
    [ "$(read_state_value "$_scrd_conf" familyIdentity)" = "$_sck_family" ] || return 1
    [ "$(read_state_value "$_scrd_conf" inventoryIdentity)" = "$_sck_inventory" ] || return 1
    [ "$(read_state_value "$_scrd_conf" rom)" = "$_sck_rom" ] || return 1
    [ "$(read_state_value "$_scrd_conf" mapperIdentity)" = "$_sck_mapper" ] || return 1
    find "$_scrd_root/tree" -type f \( -iname '*.ttf' -o -iname '*.otf' -o -iname '*.ttc' \) \
        -print -quit 2>/dev/null | grep -q .
}

wait_for_prewarm_cache() {
    safe_switch_cache_ready "$1" "$2"
}

lock_acquire() {
    type ziyu_font_lock_acquire >/dev/null 2>&1 || { safe_error '缺少字体切换身份锁'; return 1; }
    ziyu_font_lock_acquire "$SWITCH_LOCK" "$$"
    _rc=$?
    case "$_rc" in
        0)
            LOCK_HELD=true
            _switch_rules_identity=$(safe_source_identity "$CONFIG_DIR/font-slot-overrides.json" 2>/dev/null || printf missing)
            if [ "${1:-}" != default ] && { [ -e "$CONFIG_DIR/font-slot-overrides.json" ] || [ -L "$CONFIG_DIR/font-slot-overrides.json" ]; }; then
                ZIYU_SLOT_RULES_DIGEST=$(MODDIR="$MODDIR" sh "$MODDIR/common/font_slot_overrides.sh" identity) || return 1
            else
                ZIYU_SLOT_RULES_DIGEST=86ffabcf8a7873705ed73ff058cabc0f4c5bac2e8d82ce0b6f33bc059d47d226
            fi
            export ZIYU_SLOT_RULES_DIGEST
            return 0 ;;
        2) safe_error '字体正在切换中，请稍后再试'; return 1 ;;
        *) safe_error '无法创建字体切换锁'; return 1 ;;
    esac
}

cleanup_stage() {
    if [ "$LOCK_HELD" = true ] && type ziyu_next_transaction_rollback >/dev/null 2>&1; then
        ziyu_next_transaction_rollback "$MODDIR" >/dev/null 2>&1 || true
    fi
    rm -rf "$STAGE_PAYLOAD" 2>/dev/null || true
    rm -f "$MODDIR/.ziyu-state/tmp/next-state.$$" 2>/dev/null || true
}

cleanup_stale_stages() {
    for _stale_stage in "$MODDIR"/.ziyu-payload-stage.* "$MODDIR"/.ziyu-state/tmp/.ziyu-payload-stage.*; do
        [ -e "$_stale_stage" ] || continue
        [ "$_stale_stage" = "$STAGE_PAYLOAD" ] && continue
        rm -rf "$_stale_stage" 2>/dev/null || true
    done
}

trap 'cleanup_stage; lock_cleanup' EXIT
trap 'cleanup_stage; lock_cleanup; exit 129' HUP
trap 'cleanup_stage; lock_cleanup; exit 130' INT
trap 'cleanup_stage; lock_cleanup; exit 143' TERM

find_text_font_file() {
    _wanted="$1"
    if [ "${_ffx_family:-}" = "$_wanted" ] && [ "${_ffx_dir:-}" = "$USER_FONTS_DIR" ]; then
        case "$_wanted" in SysFont*|SysSans*) return 1 ;; esac
        [ -f "$_ffx_first" ] || return 1
        printf '%s\n' "$_ffx_first"
        return 0
    fi
    for _file in "$USER_FONTS_DIR"/*.ttf "$USER_FONTS_DIR"/*.otf "$USER_FONTS_DIR"/*.ttc \
                 "$USER_FONTS_DIR"/*.TTF "$USER_FONTS_DIR"/*.OTF "$USER_FONTS_DIR"/*.TTC; do
        [ -f "$_file" ] || continue
        if type detect_font_family >/dev/null 2>&1; then
            _family="$(detect_font_family "$(basename "$_file")")"
        else
            _family="${_file##*/}"; _family="${_family%.*}"
        fi
        case "$_family" in SysFont*|SysSans*) continue ;; esac
        [ "$_family" = "$_wanted" ] && { printf '%s\n' "$_file"; return 0; }
    done
    return 1
}

validate_global() {
    _file="$1"
    FONT_APPLY_MODE=global
    if safe_validation_restore "$_file"; then
        printf '[%s] [SAFE-SWITCH] validation cache hit: %s\n' \
            "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo unknown)" "$_file" >> "$LOG_FILE" 2>/dev/null || true
        return 0
    fi
    if type font_validate >/dev/null 2>&1; then
        font_validate "$_file" text || return 1
    fi
    _python="$MODDIR/common/python/bin/ziyu-python"
    _checker="$LEGACY_DIR/font_coverage.py"
    if [ -x "$_python" ] && [ -f "$MODDIR/common/font_script_support.py" ]; then
        _pyroot="$MODDIR/common/python"
        _script_mode=$(PYTHONHOME="$_pyroot" \
            PYTHONPATH="$MODDIR/common:$_pyroot/lib/python3.14:$_pyroot/lib/python3.14/site-packages" \
            LD_LIBRARY_PATH="$_pyroot/lib:$_pyroot/lib/python3.14/lib-dynload${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
            "$_python" "$MODDIR/common/font_script_support.py" plan "$_file" 2>&1)
        if [ "$?" -ne 0 ]; then
            FONT_CHECK_ERROR="${_script_mode:-日韩字体检查失败}"
            return 1
        fi
        case "$_script_mode" in
            fallback)
                FONT_APPLY_MODE=$_script_mode
                safe_validation_store "$_file" >/dev/null 2>&1 || true
                return 0 ;;
            global) ;;
            *) FONT_CHECK_ERROR='字体应用范围检查失败'; return 1 ;;
        esac
    fi
    if [ -x "$_python" ] && [ -f "$_checker" ]; then
        _pyroot="$MODDIR/common/python"
        _coverage=$(PYTHONHOME="$_pyroot" \
            PYTHONPATH="$MODDIR/common:$_pyroot/lib/python3.14:$_pyroot/lib/python3.14/site-packages" \
            LD_LIBRARY_PATH="$_pyroot/lib:$_pyroot/lib/python3.14/lib-dynload${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
            "$_python" "$_checker" --brief "$_file" 2>/dev/null)
        _rc=$?
        if [ "$_rc" -ne 0 ]; then
            FONT_CHECK_ERROR="${_coverage:-字体缺少全局替换所需字形}"
            return 1
        fi
    fi
    safe_validation_store "$_file" >/dev/null 2>&1 || true
    return 0
}

stage_script_fonts() {
    _ssf_action="$1"
    _ssf_pyroot="$MODDIR/common/python"
    PYTHONHOME="$_ssf_pyroot" \
    PYTHONPATH="$MODDIR/common:$_ssf_pyroot/lib/python3.14:$_ssf_pyroot/lib/python3.14/site-packages" \
    LD_LIBRARY_PATH="$_ssf_pyroot/lib:$_ssf_pyroot/lib/python3.14/lib-dynload${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
        "$_ssf_pyroot/bin/ziyu-python" "$MODDIR/common/font_script_support.py" "$_ssf_action" "$_source" \
            --module "$MODDIR" --stage "$STAGE_PAYLOAD" >> "$LOG_FILE" 2>&1
}

stage_default_fonts() {
    _sdf_pyroot="$MODDIR/common/python"
    PYTHONHOME="$_sdf_pyroot" \
    PYTHONPATH="$MODDIR/common:$_sdf_pyroot/lib/python3.14:$_sdf_pyroot/lib/python3.14/site-packages" \
    LD_LIBRARY_PATH="$_sdf_pyroot/lib:$_sdf_pyroot/lib/python3.14/lib-dynload${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
        "$_sdf_pyroot/bin/ziyu-python" "$MODDIR/common/font_default_restore.py" "$1" "$MODDIR" "$STAGE_PAYLOAD" \
            >> "$LOG_FILE" 2>&1
}

payload_clone_source() {
    if [ -d "$LIVE_PAYLOAD" ]; then
        printf '%s\n' "$LIVE_PAYLOAD"
        return 0
    fi

    # If an early-boot activation was interrupted after retiring the previous tree,
    # recover from the activation record instead of permanently blocking future
    # switches. Only trust retired paths owned by this module.
    _activated="$CONFIG_DIR/font-payload-activated.conf"
    _retired=$(read_state_value "$_activated" retired)
    case "$_retired" in
        "$MODDIR"/.ziyu-retired/*)
            [ -d "$_retired" ] && { printf '%s\n' "$_retired"; return 0; }
            ;;
    esac
    return 1
}

clone_payload_tree() {
    _clone_source="$1"
    cleanup_stage
    mkdir -p "$STAGE_PAYLOAD" 2>/dev/null || return 1

    if ziyu_clone_payload_metadata "$_clone_source" "$STAGE_PAYLOAD"; then
        return 0
    fi
    cleanup_stage
    return 1
}

stage_clone_live() {
    _clone_source=$(payload_clone_source) || {
        # 空负载状态（恢复默认、卸载残留）没有可克隆的旧负载：用空骨架继续，
        # 不把用户卡死在“无法创建下一启动字体负载”。
        mkdir -p "$LIVE_PAYLOAD/system/fonts" 2>/dev/null || {
            safe_error '当前启动字体负载不可读取，请重新刷入当前字域版本'
            return 1
        }
        _clone_source="$LIVE_PAYLOAD"
    }
    if ! clone_payload_tree "$_clone_source"; then
        printf '[%s] [SAFE-SWITCH] clone failed source=%s live=%s next=%s\n' \
            "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo unknown)" \
            "$_clone_source" "$LIVE_PAYLOAD" "$NEXT_PAYLOAD" >> "$LOG_FILE" 2>/dev/null || true
        return 1
    fi
    return 0
}

stage_clear_text_payload() {
    # These sidecars describe one payload/inventory, not permanent device policy.
    # A new build must not inherit exclusions from a previous font/OTA state.
    rm -f "$STAGE_PAYLOAD/.ziyu-stock-preserved.paths"           "$STAGE_PAYLOAD/.ziyu-font-role-report.json"           "$STAGE_PAYLOAD/.ziyu-metrics-report.json" "$STAGE_PAYLOAD/.ziyu-clipping-report.json" 2>/dev/null || return 1
    rm -rf "$STAGE_PAYLOAD/.ziyu-collection-proofs" 2>/dev/null || true
    rm -f "$STAGE_PAYLOAD/.ziyu-script-report.json" 2>/dev/null || return 1
    for _part in $(safe_partition_list); do
        for _clear_root in "$STAGE_PAYLOAD/$_part" "$STAGE_PAYLOAD/system/$_part"; do
            [ ! -L "$_clear_root" ] || return 1
            rm -rf "$_clear_root/fonts" 2>/dev/null || return 1
            _etc="$_clear_root/etc"
            [ ! -L "$_etc" ] || return 1
            [ -d "$_etc" ] || continue
            rm -f "$_etc/fonts.xml" "$_etc/font_fallback.xml" \
                  "$_etc/fonts_customization.xml" "$_etc/font_customization.xml" 2>/dev/null || return 1
            for _xml in "$_etc"/*.xml; do
                [ -f "$_xml" ] || continue
                if grep -a -qE '(Ziyu|LuoShu)Slot-|(Ziyu|LuoShu)-|ziyu|luoshu' "$_xml" 2>/dev/null; then
                    rm -f "$_xml" 2>/dev/null || return 1
                fi
            done
        done
    done
    mkdir -p "$STAGE_PAYLOAD/system/fonts" 2>/dev/null || return 1
}

mirror_existing_targets() {
    _system_fonts="$STAGE_PAYLOAD/system/fonts"
    for _src in "$_system_fonts"/*; do
        [ -f "$_src" ] || continue
        _base="${_src##*/}"
        case "$_base" in *.ttf|*.otf|*.ttc) ;; *) continue ;; esac
        for _part in $(safe_partition_list); do
            [ "$_part" != system ] || continue
            [ -e "/$_part/fonts/$_base" ] || continue
            _dest="$STAGE_PAYLOAD/$_part/fonts/$_base"
            mkdir -p "${_dest%/*}" 2>/dev/null || continue
            if type link_or_copy_font >/dev/null 2>&1; then
                link_or_copy_font "$_src" "$_dest" >/dev/null 2>&1 || true
            else
                ln "$_src" "$_dest" 2>/dev/null || cp -f "$_src" "$_dest" 2>/dev/null || true
                chmod 0644 "$_dest" 2>/dev/null || true
            fi
        done
    done
}

stage_hyperos_complete() {
    [ "${IS_HYPEROS:-false}" = true ] || return 0

    # Use the current HyperOS target inventory to complete the isolated staged tree.
    # This covers current MiSans/Roboto/GoogleSans/NotoSans/Mitype/clock targets across
    # real partitions without ever touching the live payload used by this boot.
    _stage_bridge="$MODDIR/common/hyperos_stage_complete.sh"
    if [ -f "$_stage_bridge" ]; then
        ZIYU_REAL_MODDIR="$MODDIR" ZIYU_PUBLIC_DIR="$USER_ROOT" \
            sh "$_stage_bridge" "$STAGE_PAYLOAD" >> "$LOG_FILE" 2>&1 && return 0
    fi

    # A failed modern stage must not be replaced by raw aliases and reported OK.
    return 1
}

stage_coloros_complete() {
    [ "${IS_COLOROS:-false}" = true ] || return 0
    _stage_bridge="$MODDIR/common/coloros_stage_complete.sh"
    [ -f "$_stage_bridge" ] || return 1
    ZIYU_REAL_MODDIR="$MODDIR" sh "$_stage_bridge" "$STAGE_PAYLOAD" >> "$LOG_FILE" 2>&1
}

stage_originos_complete() {
    _pyroot="$MODDIR/common/python"
    _python="$_pyroot/bin/ziyu-python"
    [ -x "$_python" ] || return 1
    PYTHONHOME="$_pyroot" \
    PYTHONPATH="$MODDIR/common:$_pyroot/lib/python3.14:$_pyroot/lib/python3.14/site-packages" \
    LD_LIBRARY_PATH="$_pyroot/lib:$_pyroot/lib/python3.14/lib-dynload${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
        "$_python" "$MODDIR/common/originos_stage_complete.py" "$MODDIR" "$STAGE_PAYLOAD" >> "$LOG_FILE" 2>&1
}

stage_preserve_font_roles() {
    _pyroot="$MODDIR/common/python"
    _python="$_pyroot/bin/ziyu-python"
    [ -x "$_python" ] || return 1
    PYTHONHOME="$_pyroot" \
    PYTHONPATH="$MODDIR/common:$_pyroot/lib/python3.14:$_pyroot/lib/python3.14/site-packages" \
    LD_LIBRARY_PATH="$_pyroot/lib:$_pyroot/lib/python3.14/lib-dynload${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
        "$_python" "$MODDIR/common/font_role_policy.py" "$MODDIR" "$STAGE_PAYLOAD" >> "$LOG_FILE" 2>&1
}

stage_verify() {
    _font="$1"
    [ "$_font" = default ] && return 0
    [ "${FONT_APPLY_MODE:-global}" = global ] || { stage_script_fonts validate; return $?; }
    _count=$(find "$STAGE_PAYLOAD" -type f \( -iname '*.ttf' -o -iname '*.otf' -o -iname '*.ttc' \) \
        2>/dev/null | wc -l | tr -d '[:space:]')
    case "$_count" in ''|*[!0-9]*) _count=0 ;; esac
    [ "$_count" -gt 0 ] || return 1
    [ -s "$STAGE_PAYLOAD/system/fonts/.ziyu-font-store/regular.font" ] || \
        [ -s "$STAGE_PAYLOAD/system/fonts/.ziyu-font-store/mix-composite.font" ] || \
        find "$STAGE_PAYLOAD/system/fonts" -maxdepth 1 -type f \( -iname '*.ttf' -o -iname '*.otf' -o -iname '*.ttc' \) \
            -print -quit 2>/dev/null | grep -q .
}

resolve_previous_state() {
    PREVIOUS_FONT=$(head -n1 "$ACTIVE_FONT_CONF" 2>/dev/null | tr -d '\r\n')
    [ -n "$PREVIOUS_FONT" ] || PREVIOUS_FONT=default
    PREVIOUS_LEGACY=false
    [ -f "$LEGACY_MODE_CONF" ] && PREVIOUS_LEGACY=true
    if [ -s "$CONFIG_DIR/universal-font-next.conf" ]; then
        _queued_previous=$(read_state_value "$CONFIG_DIR/universal-font-next.conf" previousFont)
        _queued_legacy=$(read_state_value "$CONFIG_DIR/universal-font-next.conf" previousLegacy)
        [ -n "$_queued_previous" ] && PREVIOUS_FONT="$_queued_previous"
        [ "$_queued_legacy" = true ] && PREVIOUS_LEGACY=true || PREVIOUS_LEGACY=false
    elif [ -s "$NEXT_STATE" ]; then
        _queued_previous=$(read_state_value "$NEXT_STATE" previousFont)
        _queued_legacy=$(read_state_value "$NEXT_STATE" previousLegacy)
        [ -n "$_queued_previous" ] && PREVIOUS_FONT="$_queued_previous"
        [ "$_queued_legacy" = true ] && PREVIOUS_LEGACY=true || PREVIOUS_LEGACY=false
    fi
}

prepare_next_payload() {
    _font="$1"; _previous="$2"; _previous_legacy="$3"
    _next_carry="${4:-}"
    _next_tmp="$MODDIR/.ziyu-state/tmp/next-state.$$"
    _next_pyroot="$MODDIR/common/python"
    _next_digest=$(PYTHONHOME="$_next_pyroot" \
        PYTHONPATH="$_next_pyroot/lib/python3.14:$_next_pyroot/lib/python3.14/site-packages" \
        LD_LIBRARY_PATH="$_next_pyroot/lib:$_next_pyroot/lib/python3.14/lib-dynload${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
        "$_next_pyroot/bin/ziyu-python" "$MODDIR/common/font_live_payload.py" digest "$STAGE_PAYLOAD") || return 1
    case "$_next_digest" in ''|*[!0-9a-f]*) return 1 ;; esac
    [ "${#_next_digest}" = 64 ] || return 1
    _next_request="${ZIYU_MIX_REQUEST_ID:-${ZIYU_TASK_SCOPE_TASK:-${ZIYU_SWITCH_TASK_ID:-}}}"
    [ -n "$_next_request" ] || _next_request="$(cat /proc/sys/kernel/random/boot_id)-$$-$(date +%s)"
    {
        printf 'state=prepared\n'
        printf 'payloadDigest=%s\n' "$_next_digest"
        printf 'font=%s\n' "$_font"
        printf 'previousFont=%s\n' "$_previous"
        printf 'taskId=%s\n' "${ZIYU_TASK_SCOPE_TASK:-${ZIYU_SWITCH_TASK_ID:-}}"
        printf 'requestId=%s\n' "$_next_request"
        printf 'previousLegacy=%s\n' "$_previous_legacy"
        printf 'time=%s\n' "$(date +%s 2>/dev/null || echo 0)"
        if [ -n "$_next_carry" ] && [ -f "$_next_carry" ]; then
            for _next_key in cjk latin digit mixName publicRoot compositeHash; do
                _next_value=$(read_state_value "$_next_carry" "$_next_key")
                [ -z "$_next_value" ] || printf '%s=%s\n' "$_next_key" "$_next_value"
            done
        fi
    } > "$_next_tmp" || return 1
    ziyu_next_transaction_begin "$MODDIR" "$STAGE_PAYLOAD" "$_next_tmp" || return 1
    STAGE_PAYLOAD="$MODDIR/.ziyu-state/tmp/.ziyu-payload-stage.committed.$$"
    emoji_tool publish-request >> "$LOG_FILE" 2>&1 || return 1
    # Supersede Universal only after the new payload and rollback snapshot exist.
    rm -f "$CONFIG_DIR/universal-font-next.conf" || return 1
    {
        printf 'schema=legacy-physical-safe-v1\n'
        printf 'font=%s\n' "$_font"
        printf 'time=%s\n' "$(date +%s 2>/dev/null || echo 0)"
    } > "${SCHEMA_STATE}.tmp.$$" &&
        mv -f "${SCHEMA_STATE}.tmp.$$" "$SCHEMA_STATE" || return 1
    chmod 0644 "$SCHEMA_STATE" 2>/dev/null || true
}

cancel_next_payload() {
    ziyu_next_transaction_rollback "$MODDIR"
}

write_runtime_state() {
    _font="$1"
    _runtime_component="${2:-text}"
    if [ "$_runtime_component" = text ]; then
        _tmp_active="${ACTIVE_FONT_CONF}.tmp.$$"
        printf '%s\n' "$_font" > "$_tmp_active" 2>/dev/null && mv -f "$_tmp_active" "$ACTIVE_FONT_CONF" 2>/dev/null || return 1
        chmod 0644 "$ACTIVE_FONT_CONF" 2>/dev/null || true
    fi
    _boot_id=$(cat /proc/sys/kernel/random/boot_id 2>/dev/null | tr -d '\r\n')
    {
        printf 'font=%s\n' "$_font"
        printf 'reason=next-boot-payload-prepared\n'
        printf 'bootId=%s\n' "$_boot_id"
        printf 'time=%s\n' "$(date +%s 2>/dev/null || echo 0)"
    } > "$TEXT_REBOOT_REQUIRED.tmp.$$" 2>/dev/null &&
        mv -f "$TEXT_REBOOT_REQUIRED.tmp.$$" "$TEXT_REBOOT_REQUIRED" 2>/dev/null || return 1
    chmod 0644 "$TEXT_REBOOT_REQUIRED" 2>/dev/null || true
    [ "$_runtime_component" = text ] || return 0

    rm -f "$CONFIG_DIR/font-payload-rebuild-pending.conf" \
          "$CONFIG_DIR/font-payload-reapply-notified.conf" \
          "$CONFIG_DIR/device-font-cache-pending.conf" \
          "$CONFIG_DIR/device-font-engine.conf" \
          "$CONFIG_DIR/device-font-installed.conf" \
          "$CONFIG_DIR/device-font-dynamic-mount.conf" \
          "$CONFIG_DIR/device-font-load-verification.json" \
          "$CONFIG_DIR/native_font_index.json" "$CONFIG_DIR/native_font_index.key" \
          "$CONFIG_DIR/webui_font_list.json" "$CONFIG_DIR/webui_font_list.key" 2>/dev/null || true
    return 0
}

emoji_tool() {
    _emoji_pyroot="$MODDIR/common/python"
    PYTHONHOME="$_emoji_pyroot" \
    PYTHONPATH="$MODDIR/common:$_emoji_pyroot/lib/python3.14:$_emoji_pyroot/lib/python3.14/site-packages" \
    LD_LIBRARY_PATH="$_emoji_pyroot/lib:$_emoji_pyroot/lib/python3.14/lib-dynload${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
        "$_emoji_pyroot/bin/ziyu-python" "$MODDIR/common/emoji_manager.py" "$MODDIR" "$@"
}

switch_emoji() {
    _emoji_selection="$1"
    case "$_emoji_selection" in
        default) ;;
        ''|*[!0-9a-f]*) safe_error 'Emoji 标识无效'; return 1 ;;
        *) [ "${#_emoji_selection}" -eq 64 ] || { safe_error 'Emoji 标识无效'; return 1; } ;;
    esac
    lock_acquire default || return 1
    ziyu_next_transaction_recover "$MODDIR" || { safe_error '上一字体事务恢复未完成'; return 1; }
    ZIYU_LIVE_OWNER_PID="$$" sh "$MODDIR/common/font_live_switch.sh" recover >> "$LOG_FILE" 2>&1 || {
        safe_error '上一字体切换恢复未完成'; return 1;
    }
    resolve_previous_state
    _emoji_text=$(head -n1 "$ACTIVE_FONT_CONF" 2>/dev/null | tr -d '\r\n')
    [ -n "$_emoji_text" ] || _emoji_text=default
    [ ! -s "$CONFIG_DIR/universal-font-next.conf" ] && [ ! -s "$CONFIG_DIR/universal-font-runtime.conf" ] || {
        safe_error '请先重新应用文字字体，再设置 Emoji'; return 1;
    }
    if [ "$_emoji_text" != default ] && \
       [ "$(read_state_value "$SCHEMA_STATE" schema)" != legacy-physical-safe-v1 ]; then
        safe_error '当前文字字体来自旧版，请先重新应用文字字体'; return 1
    fi
    cleanup_stage
    mkdir -p "$STAGE_PAYLOAD" || { safe_error '无法创建 Emoji 暂存目录'; return 1; }
    emoji_tool clone "$STAGE_PAYLOAD" >> "$LOG_FILE" 2>&1 || { safe_error '无法读取现有字体负载，请导出日志'; return 1; }
    if [ "$_emoji_text" = default ]; then
        stage_default_fonts prepare && stage_default_fonts verify || {
            safe_error '默认文字字体负载清理未完成，请导出日志'; return 1;
        }
    fi
    # Keep the detailed import/source/target failure visible to the App.
    _emoji_reply=$(emoji_tool stage "$STAGE_PAYLOAD" "$_emoji_selection")
    _emoji_rc=$?
    printf '%s\n' "$_emoji_reply" >> "$LOG_FILE"
    if [ "$_emoji_rc" -ne 0 ]; then printf '%s\n' "$_emoji_reply"; return 1; fi
    if ! prepare_next_payload "$_emoji_text" "$PREVIOUS_FONT" "$PREVIOUS_LEGACY" "$NEXT_STATE"; then
        safe_error 'Emoji 提交失败，上一份字体选择已保留'; return 1
    fi
    if ! write_runtime_state "$_emoji_text" emoji; then
        cancel_next_payload || { safe_error 'Emoji 状态保存与回滚失败，请导出日志'; return 1; }
        safe_error 'Emoji 状态保存失败，已恢复上一份字体选择'; return 1
    fi
    if ! ziyu_next_transaction_commit "$MODDIR"; then
        cancel_next_payload || { safe_error 'Emoji 提交与回滚失败，请导出日志'; return 1; }
        safe_error 'Emoji 提交失败，已恢复上一份字体选择'; return 1
    fi
    printf '{"status":"ok","data":{"rebootRequired":true,"message":"Emoji 已准备，完整重启后生效"}}\n'
}

# Compatibility endpoints for the 1.1.1 App. Importing/opening a font must not
# launch a detached FontTools job. Cache entries are built by an explicit switch.
prewarm_start() { return 0; }
prewarm_font() { return 0; }

switch_font() {
    _font="$1"
    [ -n "$_font" ] || { safe_error '未指定字体'; return 1; }
    if [ "$_font" != default ]; then
        if [ -z "${ZIYU_FONT_CLIP_ENABLED:-}" ]; then
            ZIYU_FONT_CLIP_ENABLED=$(sh "$MODDIR/common/font_clipping_compat.sh" mode "$_font") || {
                safe_error '防裁切配置读取失败，未提交字体'; return 1;
            }
        fi
        case "$ZIYU_FONT_CLIP_ENABLED" in 0|1) ;; *) safe_error '防裁切配置无效'; return 1 ;; esac
        export ZIYU_FONT_CLIP_ENABLED
        if [ -z "${ZIYU_PRESERVE_LINE_METRICS:-}" ]; then
            ZIYU_PRESERVE_LINE_METRICS=0
            if [ -f "$MODDIR/config/tools/preserve-line-metrics.conf" ] && [ ! -L "$MODDIR/config/tools/preserve-line-metrics.conf" ]; then
                _plm_val=$(sed -n 's/^enabled=//p' "$MODDIR/config/tools/preserve-line-metrics.conf" 2>/dev/null | head -n1 | tr -d ' \r')
                [ "$_plm_val" = 1 ] && ZIYU_PRESERVE_LINE_METRICS=1
            fi
        fi
        case "$ZIYU_PRESERVE_LINE_METRICS" in 0|1) ;; *) ZIYU_PRESERVE_LINE_METRICS=0 ;; esac
        export ZIYU_PRESERVE_LINE_METRICS
    else
        ZIYU_FONT_CLIP_ENABLED=0; export ZIYU_FONT_CLIP_ENABLED
        ZIYU_PRESERVE_LINE_METRICS=0; export ZIYU_PRESERVE_LINE_METRICS
    fi
    _active_label="${ZIYU_SWITCH_ACTIVE_LABEL:-$_font}"
    [ -n "$_active_label" ] || _active_label="$_font"
    # A logical composite label must never turn a real default restoration
    # into a custom-font request at the safety gate or next-boot commit.
    [ "$_font" != default ] || _active_label=default
    if [ -f "$MODDIR/common/boot_ota_guard.sh" ]; then
        MODDIR="$MODDIR" MODULE_DIR="$MODDIR" sh "$MODDIR/common/boot_ota_guard.sh" \
            allow-apply "$MODDIR" "$_active_label" 2>>"$LOG_FILE"
        _safe_guard_rc=$?
        if [ "$_safe_guard_rc" -eq 21 ] && [ -f "$MODDIR/common/boot_ota_recover.sh" ]; then
            # A ROM update makes the previous OEM baseline stale; refresh it for
            # the current build and retry once instead of asking the user to
            # leave the flow and open the boot-safety page.
            progress 4 '系统更新后正在重新核验原厂字体'
            . "$MODDIR/common/boot_ota_recover.sh"
            if ziyu_boot_ota_refresh "$MODDIR" 240 2>>"$LOG_FILE"; then
                MODDIR="$MODDIR" MODULE_DIR="$MODDIR" sh "$MODDIR/common/boot_ota_guard.sh" \
                    allow-apply "$MODDIR" "$_active_label" 2>>"$LOG_FILE"
                _safe_guard_rc=$?
            fi
        fi
        if [ "$_safe_guard_rc" -ne 0 ]; then
            case "$_safe_guard_rc" in
                20) safe_error '开机保护已启用，当前仅允许恢复系统默认字体；请到设置 → 开机保护检查并解除保护' ;;
                21) safe_error '系统字体基准尚未核验，原厂字体扫描未完成；请到设置 → 开机保护查看原因后再应用' ;;
                *) safe_error '无法核对开机保护状态，请检查日志；本次没有提交字体负载' ;;
            esac
            return 1
        fi
    fi
    _collection_mix=false
    _collection_cache_hit=false
    _collection_config=''
    FONT_APPLY_MODE=global

    _source=''
    if [ "$_font" != default ]; then
        progress 6 '正在查找并校验字体文件'
        _switch_family_directory_identity=$(safe_source_identity "$USER_FONTS_DIR") || {
            safe_error '无法读取字体目录身份'; return 1;
        }
        prepare_family_weights "$_font"
        _source="$(find_text_font_file "$_font")"
        [ -f "$_source" ] || { safe_error "字体 $_font 不存在"; return 1; }
        _switch_source_identity=$(safe_source_identity "$_source") || {
            safe_error '无法读取源字体身份'; return 1;
        }
        _switch_family_identity=$(safe_family_identity "$_font") || {
            safe_error '字体目录已变化，请重新切换'; return 1;
        }
        _candidate_mix_config="$USER_FONTS_DIR/$_font.conf"
        if [ -f "$_candidate_mix_config" ] && [ ! -L "$_candidate_mix_config" ] && \
           [ "$(read_state_value "$_candidate_mix_config" combination)" = true ]; then
            _collection_mix=true
            _collection_config="$_candidate_mix_config"
        fi
        printf '[%s] [SAFE-SWITCH] family snapshot font=%s weights=%s\n' \
            "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo unknown)" "$_font" "$_ffx_weights" \
            >> "$LOG_FILE" 2>/dev/null || true
        if ! validate_global "$_source"; then
            safe_error "${FONT_CHECK_ERROR:-字体校验失败}"
            return 1
        fi
        if [ "$FONT_APPLY_MODE" != global ]; then
            _collection_mix=false
            _collection_config=''
        fi
        if [ "${FONT_CHECK_COLOR:-false}" = true ]; then
            # 彩色字体保留原 COLR/CPAL/SVG 表，不走单色轮廓移植集合与防裁切。
            _collection_mix=false
            _collection_config=''
            if [ "${ZIYU_FONT_CLIP_ENABLED:-0}" = 1 ]; then
                ZIYU_FONT_CLIP_FORCE_OFF=1
                ZIYU_FONT_CLIP_ENABLED=0
                export ZIYU_FONT_CLIP_FORCE_OFF ZIYU_FONT_CLIP_ENABLED
                printf '[%s] [SAFE-SWITCH] clipping skipped for color font=%s\n' \
                    "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo unknown)" "$_font" >> "$LOG_FILE" 2>/dev/null || true
            fi
        fi
        progress 14 '正在检查本机已生成的字体缓存'
    fi

    progress 20 '正在获取字体切换锁'
    lock_acquire "$_font" || return 1
    type ziyu_next_transaction_recover >/dev/null 2>&1 || {
        safe_error '缺少连续切换事务组件'; return 1;
    }
    ziyu_next_transaction_recover "$MODDIR" || {
        safe_error '上一字体提交尚未安全恢复，请导出诊断日志'; return 1;
    }
    ZIYU_LIVE_OWNER_PID="$$" sh "$MODDIR/common/font_live_switch.sh" recover >> "$LOG_FILE" 2>&1 || {
        safe_error '上一热切换事务恢复未确认，请导出诊断日志'; return 1;
    }
    cleanup_stale_stages
    resolve_previous_state
    . "$MODDIR/common/font_live_state.sh"
    if ziyu_live_current; then
        PREVIOUS_FONT=$_zlc_font
        PREVIOUS_LEGACY=true
        ZIYU_SELF_MOUNT_STATE_ROOT=$_zlc_root
        export ZIYU_SELF_MOUNT_STATE_ROOT
    fi

    progress 28 '正在保留非字体负载并建立安全暂存区'
    stage_clone_live || { safe_error '无法创建下一启动字体负载'; return 1; }
    progress 36 '正在清理暂存区旧文字映射'
    stage_clear_text_payload || { safe_error '无法准备下一启动字体负载'; return 1; }
    if [ "$_font" = default ]; then
        stage_default_fonts prepare || { safe_error '默认字体清理未完成，当前字体保持不变；请查看日志'; return 1; }
    fi

    if [ "$_font" != default ]; then
        PAYLOAD_ROOT="$STAGE_PAYLOAD"
        SYSTEM_FONTS_DIR="$STAGE_PAYLOAD/system/fonts"
        export PAYLOAD_ROOT SYSTEM_FONTS_DIR
        if [ "$FONT_APPLY_MODE" != global ]; then
            # Incomplete static donors use OEM faces with supported text
            # replaced and missing characters retained, never a whole-face map.
            # Reuse only a cache whose proof is independently checked below.
            if safe_switch_cache_restore "$_source" "$_font" && stage_script_fonts validate; then
                _collection_cache_hit=true
                progress 80 '已复用字体缓存'
            else
                stage_clear_text_payload || { safe_error '无法清理字体暂存区'; return 1; }
                progress 48 '正在替换文字并保留缺字'
                if ! stage_script_fonts build; then
                    safe_error '字体适配失败，当前字体保持不变；请查看日志'
                    return 1
                fi
            fi
        elif safe_switch_cache_restore "$_source" "$_font"; then
            _collection_cache_hit=true
            progress 80 '已复用本机字体对齐缓存'
        else
            progress 48 '正在生成 ROM 核心字体映射'
            type apply_font_by_rom >/dev/null 2>&1 || { safe_error '缺少 ROM 字体映射器'; return 1; }
            if ! apply_font_by_rom "$_source" "$SYSTEM_FONTS_DIR" quick "$_font" >> "$LOG_FILE" 2>&1; then
                safe_error 'ROM 字体映射失败，当前启动字体未被改动'
                return 1
            fi
            progress 66 '正在补齐系统分区同名字体槽位'
            mirror_existing_targets
            if [ "${IS_HYPEROS:-false}" = true ]; then
                progress 76 '正在补齐 HyperOS 状态栏、锁屏和系统 UI 字体槽位'
                stage_hyperos_complete || {
                    safe_error 'HyperOS 字体槽位或度量处理失败，请查看字体切换日志'
                    return 1
                }
            elif [ "${IS_COLOROS:-false}" = true ]; then
                progress 76 '正在生成 ColorOS 兼容字体'
                stage_coloros_complete || {
                    safe_error 'ColorOS 字体槽位或字符映射处理失败，请查看字体切换日志'
                    return 1
                }
            else
                progress 76 '正在按本机清单补齐系统 UI 字体槽位'
                stage_originos_complete || {
                    safe_error 'vivo 中文字体槽位或度量处理失败，请查看字体切换日志'
                    return 1
                }
            fi
            safe_switch_sources_unchanged || {
                safe_error '生成期间源字体或字重文件已变化，请重新切换'; return 1;
            }
        fi
        # Recheck missing aliases even when the core generation came from cache.
        # Snapshot preparation remains in this locked apply phase, never boot.
        if [ "$FONT_APPLY_MODE" = global ] && [ -f "$MODDIR/common/slot_coverage.sh" ] && [ -d "$SYSTEM_FONTS_DIR" ]; then
            progress 82 '正在核对字体槽位'
            . "$MODDIR/common/slot_coverage.sh"
            ZIYU_SLOT_PREPARE_STOCK=1 ZIYU_SLOT_TARGET_FONT="$_active_label" ziyu_slot_coverage_expand "$MODDIR" "$SYSTEM_FONTS_DIR" "$SYSTEM_FONTS_DIR" || {
                safe_error '字体扩展核验失败，当前字体保持不变'; return 1;
            }
        fi
        progress 86 '正在校验下一启动字体负载'
        safe_switch_sources_unchanged || {
            safe_error '源字体或字重文件已变化，请重新切换'; return 1;
        }
        if [ "$FONT_APPLY_MODE" = global ]; then
            stage_preserve_font_roles || { safe_error '字体槽位保护校验失败，当前启动字体未改动'; return 1; }
        fi
        if [ "$FONT_APPLY_MODE" = global ] && [ "$ZIYU_FONT_CLIP_ENABLED" = 1 ] && [ "${IS_COLOROS:-false}" != true ] && [ "$_collection_cache_hit" != true ]; then
            progress 87 '正在适配字体边界'
            _clip_pyroot="$MODDIR/common/python"
            _clip_collection_arg=''
            [ "$_collection_mix" != true ] || _clip_collection_arg=--defer-collections
            PYTHONHOME="$_clip_pyroot" \
            PYTHONPATH="$MODDIR/common:$_clip_pyroot/lib/python3.14:$_clip_pyroot/lib/python3.14/site-packages" \
            LD_LIBRARY_PATH="$_clip_pyroot/lib:$_clip_pyroot/lib/python3.14/lib-dynload${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
                "$_clip_pyroot/bin/ziyu-python" "$MODDIR/common/font_clipping_stage.py" "$MODDIR" "$STAGE_PAYLOAD" $_clip_collection_arg >> "$LOG_FILE" 2>&1 || {
                    safe_error '防裁切适配失败，当前字体保持不变；请查看日志'; return 1;
                }
        fi
        if [ "$_collection_mix" = true ]; then
            safe_switch_cache_context "$_source" "$_font" || {
                safe_error '无法核对组合字体集合缓存身份'; return 1;
            }
            _collection_request="mix-$_sck_key"
            _collection_helper="$MODDIR/common/composite_collection_build.sh"
            [ -f "$_collection_helper" ] || {
                safe_error '组合字体集合逐面生成组件缺失'; return 1;
            }
            progress 88 '正在生成原厂 CJK 字体集合'
            if [ "$_collection_cache_hit" = true ]; then
                : # The restored per-face proof is checked immediately before commit.
            elif ! ZIYU_REAL_MODDIR="$MODDIR" ZIYU_TASK_SCOPE_TMPDIR="$STAGE_PAYLOAD" sh "$_collection_helper" build \
                --module "$MODDIR" --payload "$STAGE_PAYLOAD" --source "$_source" \
                --mix-config "$_collection_config" --request "$_collection_request" \
                >> "$LOG_FILE" 2>&1; then
                safe_error '组合字体原厂集合逐面生成或契约校验失败'; return 1;
            fi
            safe_switch_sources_unchanged || {
                safe_error '组合字体集合生成期间源字体或字重文件已变化'; return 1;
            }
        fi
        progress 90 '正在核验字体负载与原厂布局契约'
        stage_verify "$_font" || { safe_error '新字体负载校验失败，当前启动字体未被改动'; return 1; }
        safe_switch_sources_unchanged || {
            safe_error '校验期间源字体或字重文件已变化，请重新切换'; return 1;
        }
        if [ "$_collection_mix" = true ]; then
            if ! ZIYU_REAL_MODDIR="$MODDIR" sh "$_collection_helper" validate \
                --module "$MODDIR" --payload "$STAGE_PAYLOAD" \
                --request "$_collection_request" --require-proof --source "$_source" \
                >> "$LOG_FILE" 2>&1; then
                if [ "$_collection_cache_hit" = true ]; then
                    rm -rf "$SWITCH_CACHE_ROOT/$_sck_key" 2>/dev/null || true
                fi
                safe_error '组合字体集合未通过本次请求的原厂 face、输出哈希与逐面布局契约校验'; return 1;
            fi
        fi
        if [ "$_collection_cache_hit" != true ]; then
            progress 92 '正在保存本机字体对齐缓存'
            safe_switch_cache_store "$_source" "$_font" >/dev/null 2>&1 || true
        fi
        if [ "$_collection_mix" = true ]; then
            [ ! -L "$STAGE_PAYLOAD/.ziyu-collection-proofs" ] || {
                safe_error '组合字体集合证明目录包含外部链接'; return 1;
            }
            rm -rf "$STAGE_PAYLOAD/.ziyu-collection-proofs" 2>/dev/null || {
                safe_error '无法清理组合字体集合临时证明'; return 1;
            }
            safe_switch_sources_unchanged || {
                safe_error '组合字体来源在最终提交前发生变化'; return 1;
            }
        fi
    fi

    if [ "$_font" = default ]; then
        stage_default_fonts verify || { safe_error '仍有字体覆盖残留，本次没有提交恢复'; return 1; }
        if [ -f "$MODDIR/common/theme_store.sh" ]; then
            MODDIR="$MODDIR" sh "$MODDIR/common/theme_store.sh" restore-disable >> "$LOG_FILE" 2>&1 || {
                safe_error '部分主题字体未还原，备份已保留，请重试或导出日志'; return 1;
            }
        fi
    fi
    _emoji_reply=$(emoji_tool inherit "$STAGE_PAYLOAD")
    _emoji_rc=$?
    printf '%s\n' "$_emoji_reply" >> "$LOG_FILE"
    if [ "$_emoji_rc" -ne 0 ]; then printf '%s\n' "$_emoji_reply"; return 1; fi
    progress 94 '正在提交下一启动字体负载'
    prepare_next_payload "$_active_label" "$PREVIOUS_FONT" "$PREVIOUS_LEGACY" || {
        safe_error '下一启动字体负载提交失败，当前启动字体未被改动'
        return 1
    }
    progress 98 '正在保存字体选择状态'
    if ! write_runtime_state "$_active_label"; then
        cancel_next_payload
        safe_error '字体状态保存失败，已尝试恢复上一份待应用字体'
        return 1
    fi

    if ! ziyu_next_transaction_commit "$MODDIR"; then
        cancel_next_payload
        safe_error '字体事务提交失败，已尝试恢复上一份待应用字体'
        return 1
    fi
    printf '%s\n' "$_active_label" > "$CONFIG_DIR/last_switch_result.conf" 2>/dev/null || true
    date '+%Y-%m-%d %H:%M:%S' > "$CONFIG_DIR/last_switch_time.conf" 2>/dev/null || true
    # All new requests remain offline. Recovery/retirement of historical live
    # transactions is retained above, but this request never changes app mounts.
    progress 99 '字体负载已校验，等待重启后应用'
    if [ -f "$MODDIR/common/boot_ota_guard.sh" ]; then
        MODDIR="$MODDIR" MODULE_DIR="$MODDIR" sh "$MODDIR/common/boot_ota_guard.sh" \
            record-apply "$MODDIR" "$_active_label" >>"$LOG_FILE" 2>&1 || {
            safe_error '下一启动字体已生成，但开机保护未能确认这一代负载；保护仍保持启用，请查看日志'
            return 1
        }
    fi
    progress 100 '字体已准备完成，当前挂载方式需重启后生效'
    printf '{"status":"ok","data":{"font":"%s","rebootRequired":true,"core":"physical-safe-v1","pipeline":"next-boot-stage"}}\n' \
        "$(json_escape "$_active_label")"
    return 0
}

case "${1:-}" in
    action)
        case "${2:-}" in
            switch) switch_font "${3:-}"; exit $? ;;
            emoji) switch_emoji "${3:-}"; exit $? ;;
            prewarm) prewarm_font "${3:-}"; exit $? ;;
            prewarm-start) prewarm_start "${3:-}"; exit $? ;;
            *) safe_error '安全切换核心只接管字体应用/预热动作'; exit 2 ;;
        esac
        ;;
    *) safe_error '无效的字体切换命令'; exit 2 ;;
esac
