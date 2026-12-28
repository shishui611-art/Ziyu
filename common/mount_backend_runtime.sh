#!/system/bin/sh
# One decision per boot: automatic provider selection or the user's self-mount mode.
# Automatic mode may try self-mount after an external route fails verification;
# every active backend still must pass PID 1 route verification.
set +e
MODDIR="${MODDIR:-${MODULE_DIR:-/data/adb/modules/ziyu}}"
MODULE_DIR="$MODDIR"
. "$MODDIR/common/emoji_payload.sh"
[ ! -f "$MODDIR/common/boot_profile.sh" ] || . "$MODDIR/common/boot_profile.sh"
_lbr_state="$MODDIR/config/mount-backend.conf"
_lbr_log="$MODDIR/logs/mount-backend.log"
_lbr_boot="${ZIYU_BACKEND_TEST_BOOT_ID:-$(cat /proc/sys/kernel/random/boot_id 2>/dev/null | tr -d '\r\n')}"
[ -n "$_lbr_boot" ] || { printf 'boot-id-unavailable\n' >&2; return 1 2>/dev/null || exit 1; }
_lbr_source_common="$MODDIR/common"
_lbr_runtime_file="${BASH_SOURCE:-$0}"
case "$_lbr_runtime_file" in */common/mount_backend_runtime.sh) _lbr_source_common="${_lbr_runtime_file%/*}" ;; esac

ziyu_backend_load_dependencies() {
    for _lbr_dependency in private_payload font_live_state mount_backend_state skip_mount_ownership mount_backend_preferences \
        mount_provider_detection mount_backend_policy mount_provider_payload root_manager_detection; do
        _lbr_helper="$MODDIR/common/$_lbr_dependency.sh"
        [ -f "$_lbr_helper" ] || _lbr_helper="$_lbr_source_common/$_lbr_dependency.sh"
        [ ! -f "$_lbr_helper" ] || . "$_lbr_helper"
    done
    type ziyu_backend_state_load >/dev/null 2>&1 || return 1
    [ "${ZIYU_BACKEND_TEST_MODE:-0}" != 1 ] || return 0
    for _lbr_dependency in util_functions font_config_runtime font_config_partitions mount_compat mount_self_backend mount_manager_backend; do
        _lbr_helper="$MODDIR/common/$_lbr_dependency.sh"
        [ ! -f "$_lbr_helper" ] || . "$_lbr_helper"
    done
    return 0
}

_lbr_log() {
    mkdir -p "$MODDIR/logs" 2>/dev/null || true
    printf '[%s] %s\n' "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo unknown)" "$*" >> "$_lbr_log" 2>/dev/null || true
}


_lbr_value() {
    ziyu_mount_conf_value "$1" "$2"
}


_lbr_log_mount_summary() {
    _lbr_summary_result="$1"
    _lbr_summary_stage="${2:-unknown}"
    _lbr_summary_reason="${3:-none}"
    _lbr_summary_selected=$ZIYU_BACKEND_SELECTED_BACKEND
    _lbr_summary_active=$ZIYU_BACKEND_ACTIVE_BACKEND
    _lbr_summary_verify=$ZIYU_BACKEND_VERIFICATION
    _lbr_summary_fallback=$ZIYU_BACKEND_FALLBACK_USED
    _lbr_summary_fallback_reason=$ZIYU_BACKEND_FALLBACK_REASON
    _lbr_summary_self_backend=$ZIYU_BACKEND_SELECTED_SELF_BACKEND
    _lbr_summary_provider="${PROVIDER_ID:-unknown}"
    _lbr_summary_provider_name="$_lbr_summary_provider"
    _lbr_summary_selected_name="$_lbr_summary_selected"
    _lbr_summary_active_name="$_lbr_summary_active"
    _lbr_summary_method='未确认'
    case "$_lbr_summary_selected" in
        self) _lbr_summary_selected_name='字域自挂载 (self)' ;;
        manager) _lbr_summary_selected_name='根管理器挂载 (manager)' ;;
        external|meta) _lbr_summary_selected_name='外部提供者 (external)' ;;
        none) _lbr_summary_selected_name='无 (none)' ;;
        unresolved) _lbr_summary_selected_name='未能确定 (unresolved)' ;;
    esac
    case "$_lbr_summary_active" in
        self) _lbr_summary_active_name='字域自挂载 (self)' ;;
        manager) _lbr_summary_active_name='根管理器挂载 (manager)' ;;
        external|meta) _lbr_summary_active_name='外部提供者 (external)' ;;
        none|'') _lbr_summary_active_name='无 (none)' ;;
    esac
    case "$_lbr_summary_result" in
        success)
            _lbr_summary_label='成功'
            [ "$_lbr_summary_verify" != partial ] || _lbr_summary_label='部分应用成功（有警告）'
            ;;
        failed) _lbr_summary_label='失败' ;;
        pending) _lbr_summary_label='待实际挂载/验证'; _lbr_summary_method='尚未确认，等待启动挂载阶段' ;;
        skipped) _lbr_summary_label='已跳过'; _lbr_summary_method='未执行' ;;
        not-applicable) _lbr_summary_label='无需挂载'; _lbr_summary_method='不适用（系统默认字体）' ;;
        *) _lbr_summary_label='状态未知' ;;
    esac
    if [ "$_lbr_summary_result" = success ] && \
       [ "${ZIYU_BACKEND_TEST_MODE:-0}" != 1 ] && \
       [ -f "$MODDIR/common/mount_backend_details.sh" ]; then
        . "$MODDIR/common/mount_backend_details.sh"
        ziyu_mount_backend_details snapshot
        _lbr_summary_provider_name="${MOUNT_PROVIDER_NAME:-$_lbr_summary_provider}"
        _lbr_summary_method="${MOUNT_METHOD:-未确认}"
    elif [ "$_lbr_summary_result" = failed ]; then
        _lbr_summary_method='未能确认成功；查看失败原因与回滚状态'
    fi
    [ -n "$_lbr_summary_selected" ] || _lbr_summary_selected=unknown
    [ -n "$_lbr_summary_active" ] || _lbr_summary_active=none
    [ -n "$_lbr_summary_verify" ] || _lbr_summary_verify=unknown
    [ -n "$_lbr_summary_fallback" ] || _lbr_summary_fallback=0
    [ -n "$_lbr_summary_fallback_reason" ] || _lbr_summary_fallback_reason=none
    [ -n "$_lbr_summary_self_backend" ] || _lbr_summary_self_backend=none
    _lbr_log "[挂载结果] 状态=$_lbr_summary_label; 选择后端=$_lbr_summary_selected_name; 生效后端=$_lbr_summary_active_name; 检测到的元模块=$_lbr_summary_provider; 实际后端说明=$_lbr_summary_provider_name; 实现方式=$_lbr_summary_method; 路由验证=$_lbr_summary_verify; 自挂载实现=$_lbr_summary_self_backend; 回退=$_lbr_summary_fallback; 回退原因=$_lbr_summary_fallback_reason; 阶段=$_lbr_summary_stage; 原因=$_lbr_summary_reason"
}


_lbr_active_font() {
    if type ziyu_current_payload_font >/dev/null 2>&1; then ziyu_current_payload_font "$MODDIR"; return $?; fi
    if type ziyu_live_font >/dev/null 2>&1; then ziyu_live_font && return 0; fi
    _lbr_active=$(head -n1 "$MODDIR/config/active_font.conf" 2>/dev/null | tr -d '\r\n')
    [ -n "$_lbr_active" ] || _lbr_active=default
    printf '%s\n' "$_lbr_active"
}

_lbr_restore_default_provider_payload() {
    # A prior provider publication can remain in its scan tree after the active
    # font becomes default. Retract it before that provider scans modules again.
    _lbr_cleanup_nomount_rules || return 1
    [ "${PROVIDER_STATE:-unknown}" = available ] || return 0
    case "${PROVIDER_LAYOUT:-}" in nested-system|nomount-partition-roots) ;; *) return 0 ;; esac
    _lbr_publish_root="${PROVIDER_CONTENT_ROOT:-}"
    [ -n "$_lbr_publish_root" ] || return 0
    _lbr_publish_receipt="$_lbr_publish_root/.ziyu-state/provider-published.conf"
    _lbr_publish_owned=0
    if [ -f "$_lbr_publish_receipt" ]; then
        _lbr_receipt_layout=$(_lbr_value "$_lbr_publish_receipt" layout)
        if [ "$_lbr_receipt_layout" != "$PROVIDER_LAYOUT" ]; then
            _lbr_log "default-font provider cleanup refused: receipt layout mismatch root=$_lbr_publish_root receipt=${_lbr_receipt_layout:-missing} detected=$PROVIDER_LAYOUT"
            return 1
        fi
        _lbr_publish_owned=1
    else
        # Older builds did not always write a publisher receipt. A prior boot's
        # matching external-backend record is an equivalent ownership proof.
        _lbr_previous_root=$ZIYU_BACKEND_PROVIDER_CONTENT_ROOT
        _lbr_previous_id=$ZIYU_BACKEND_PROVIDER_ID
        _lbr_previous_layout=$ZIYU_BACKEND_PROVIDER_LAYOUT
        _lbr_previous_active=$ZIYU_BACKEND_ACTIVE_BACKEND
        _lbr_previous_selected=$ZIYU_BACKEND_SELECTED_BACKEND
        if [ -z "$_lbr_previous_root" ] && [ "$_lbr_publish_root" = "$MODDIR" ]; then
            # Early provider-first builds recorded the backend but not its content
            # root. Native module trees are the only safe inferred destination.
            _lbr_previous_root="$MODDIR"
        fi
        if [ "$_lbr_previous_root" = "$_lbr_publish_root" ] && \
           [ "$_lbr_previous_id" = "$PROVIDER_ID" ] && \
           [ "$_lbr_previous_layout" = "$PROVIDER_LAYOUT" ] && \
           { [ "$_lbr_previous_active" = external ] || [ "$_lbr_previous_selected" = external ]; }; then
            _lbr_publish_owned=1
        fi
    fi
    [ "$_lbr_publish_owned" -eq 1 ] || return 0
    if ! ziyu_provider_payload_publish "$MODDIR" "$_lbr_publish_root" "$PROVIDER_LAYOUT"; then
        _lbr_log "default-font provider cleanup failed root=$_lbr_publish_root layout=$PROVIDER_LAYOUT"
        return 1
    fi
    _lbr_log "default-font provider cleanup published current empty font payload root=$_lbr_publish_root layout=$PROVIDER_LAYOUT"
    return 0
}


_lbr_write_state() {
    _lbr_selected="$1"
    _lbr_active="$2"
    _lbr_fallback="$3"
    _lbr_meta_result="$4"
    _lbr_self_result="$5"
    _lbr_stage="$6"
    _lbr_verify="$7"
    _lbr_error="$8"
    mkdir -p "$MODDIR/config" "$MODDIR/logs" 2>/dev/null || return 1
    _lbr_tmp="${_lbr_state}.tmp.$$"
    {
        printf 'schema=ziyu-mount-backend-v3\n'
        printf 'boot_id=%s\n' "$_lbr_boot"
        printf 'root_manager=%s\n' "${ROOT_MANAGER:-unknown}"
        printf 'root_version=%s\n' "${ROOT_VERSION:-unknown}"
        printf 'root_version_code=%s\n' "${ROOT_VERSION_CODE:-0}"
        printf 'root_detection_source=%s\n' "${ROOT_DETECTION_SOURCE:-unknown}"
        printf 'meta_version=%s\n' "${META_DISPLAY_VERSION:-}"
        printf 'meta_hybrid_mode=%s\n' "${META_HYBRID_DEFAULT_MODE:-}"
        printf 'meta_engine=%s\n' "${META_ENGINE:-none}"
        printf 'meta_available=%s\n' "${META_AVAILABLE:-0}"
        printf 'meta_enabled=%s\n' "${META_ENABLED:-0}"
        printf 'meta_usable=%s\n' "${META_USABLE:-0}"
        printf 'meta_ready=%s\n' "${META_READY:-0}"
        printf 'meta_usable_reason=%s\n' "${META_USABLE_REASON:-unknown}"
        printf 'meta_cleanup_capability=%s\n' "${META_CLEANUP_CAPABILITY:-none}"
        printf 'meta_active_dir=%s\n' "${META_ACTIVE_DIR:-}"
        printf 'meta_module_dir=%s\n' "${META_MODULE_DIR:-}"
        printf 'meta_detection_checks=%s\n' "${META_DETECTION_CHECKS:-}"
        printf 'provider_state=%s\n' "${PROVIDER_STATE:-unknown}"
        printf 'provider_id=%s\n' "${PROVIDER_ID:-unknown}"
        printf 'provider_layout=%s\n' "${PROVIDER_LAYOUT:-unknown}"
        printf 'provider_reason=%s\n' "${PROVIDER_REASON:-unknown}"
        printf 'provider_content_root=%s\n' "${PROVIDER_CONTENT_ROOT:-$MODDIR}"
        printf 'nomount_kernel_usable=%s\n' "${NOMOUNT_KERNEL_USABLE:-unknown}"
        printf 'preferred_backend=%s\n' "${_lbr_preference:-auto}"
        printf 'preference_failure=%s\n' "${_lbr_preference_failure:-none}"
        printf 'selected_backend=%s\n' "$_lbr_selected"
        printf 'selected_self_backend=%s\n' "${_lbr_self_backend_selected:-legacy}"
        printf 'active_self_backend=%s\n' "${_lbr_self_backend_active:-none}"
        printf 'active_backend=%s\n' "$_lbr_active"
        printf 'payload_font=%s\n' "$(_lbr_active_font)"
        printf 'payload_manifest_sha256=%s\n' "$(sha256sum "$MODDIR/config/font-payload-manifest.conf" 2>/dev/null | awk '{print $1}')"
        printf 'backend_conflict=%s\n' "${BACKEND_CONFLICT:-0}"
        printf 'fallback_used=%s\n' "$_lbr_fallback"
        printf 'fallback_reason=%s\n' "${_lbr_fallback_reason:-none}"
        printf 'fallback_service_retry=%s\n' "${_lbr_fallback_service_retry:-0}"
        printf 'meta_result=%s\n' "$_lbr_meta_result"
        printf 'self_result=%s\n' "$_lbr_self_result"
        printf 'mount_stage=%s\n' "$_lbr_stage"
        printf 'verification=%s\n' "$_lbr_verify"
        printf 'last_error=%s\n' "${_lbr_error:-none}"
        printf 'mount_warning=%s\n' "${FONT_ROUTE_WARNING:-}"
        printf 'time=%s\n' "$(date +%s 2>/dev/null || echo 0)"
    } > "$_lbr_tmp" 2>/dev/null || return 1
    chmod 0600 "$_lbr_tmp" 2>/dev/null || true
    mv -f "$_lbr_tmp" "$_lbr_state" 2>/dev/null || return 1
    # Refresh once after a successful atomic commit, never reuse a failed write.
    ziyu_backend_state_load "$_lbr_state" || :
    return 0
}


_lbr_stage_for_root() {
    case "$1" in
        Magisk) printf 'post-fs-data\n' ;;
        KernelSU|SukiSU\ Ultra|FinaSU|APatch) printf 'post-mount\n' ;;
        # Unknown root identities still get a best-effort early self-mount.
        # Service verification can retry if another provider covers it later.
        *) printf 'post-fs-data\n' ;;
    esac
}


_lbr_verify_font_route() {
    _lbr_backend="${1:-unknown}"
    _lbr_active="$(_lbr_active_font)"
    FONT_ROUTE_VERIFY_RESULT=failed
    FONT_ROUTE_WARNING=''
    if [ "$_lbr_active" = default ] && ! ziyu_payload_has_emoji "$MODDIR/.ziyu-payload"; then
        FONT_ROUTE_VERIFY_RESULT=not-applicable
        _lbr_log '[Final Verify] no custom font selected; XML/CJK/Latin/Digit route check is not applicable'
        return 0
    fi
    if [ "${ZIYU_BACKEND_TEST_MODE:-0}" = 1 ]; then
        case "$_lbr_backend" in
            meta) _lbr_test_verify="${ZIYU_BACKEND_TEST_META_VERIFY_RESULT:-${ZIYU_BACKEND_TEST_VERIFY_RESULT:-pass}}" ;;
            external) _lbr_test_verify="${ZIYU_BACKEND_TEST_EXTERNAL_VERIFY_RESULT:-${ZIYU_BACKEND_TEST_VERIFY_RESULT:-pass}}" ;;
            *) _lbr_test_verify="${ZIYU_BACKEND_TEST_SELF_VERIFY_RESULT:-${ZIYU_BACKEND_TEST_VERIFY_RESULT:-pass}}" ;;
        esac
        [ "$_lbr_test_verify" = pass ] && FONT_ROUTE_VERIFY_RESULT=passed
        [ "$_lbr_test_verify" = pass ]
        return $?
    fi
    _lbr_python="$MODDIR/common/python/bin/ziyu-python"
    _lbr_verify_mode=auto
    if [ "$_lbr_backend" = self ] && [ "${_lbr_self_backend_active:-legacy}" = nomount ]; then
        _lbr_verify_mode=nomount
    elif [ "$_lbr_backend" = external ] && { [ "${PROVIDER_ID:-}" = nomount ] || [ "${PROVIDER_ID:-}" = finasu-nomount ]; }; then
        _lbr_verify_mode=nomount
    fi
    if [ -n "${ZIYU_PYTHON:-}" ]; then
        _lbr_python="$ZIYU_PYTHON"
        _lbr_py_rc=$("$_lbr_python" "$MODDIR/common/font_route_verify.py" \
            --module-root "$MODDIR" --visible-root "${ZIYU_FONT_VERIFY_VISIBLE_ROOT:-/proc/1/root}" \
            --mountinfo "${ZIYU_BACKEND_MOUNTINFO:-/proc/1/mountinfo}" --mode "$_lbr_verify_mode" \
            --active-font "$_lbr_active" \
            --output "$MODDIR/config/mount-backend-verification.json" 2>>"$_lbr_log")
    else
        _lbr_pyroot="$MODDIR/common/python"
        _lbr_py_rc=$(PYTHONHOME="$_lbr_pyroot" PYTHONPATH="$MODDIR/common:$_lbr_pyroot/lib/python3.14:$_lbr_pyroot/lib/python3.14/site-packages" \
            LD_LIBRARY_PATH="$_lbr_pyroot/lib:$_lbr_pyroot/lib/python3.14/lib-dynload${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
            "$_lbr_python" "$MODDIR/common/font_route_verify.py" \
            --module-root "$MODDIR" --visible-root "${ZIYU_FONT_VERIFY_VISIBLE_ROOT:-/proc/1/root}" \
            --mountinfo "${ZIYU_BACKEND_MOUNTINFO:-/proc/1/mountinfo}" --mode "$_lbr_verify_mode" \
            --active-font "$_lbr_active" \
            --output "$MODDIR/config/mount-backend-verification.json" 2>>"$_lbr_log")
    fi
    _lbr_rc=$?
    _lbr_log "[Final Verify] route-closure rc=$_lbr_rc result=$_lbr_py_rc"
    [ "$_lbr_rc" -eq 0 ] || return 1

    if [ -s "$MODDIR/config/universal-font-runtime.conf" ]; then
        ZIYU_VERIFY_BOOT_COMPLETED=1 ZIYU_VERIFY_SETTLE_SECONDS=0 \
        ZIYU_VERIFY_MAIN_NAMESPACE=1 ZIYU_VERIFY_NO_CUTOVER=1 \
            MODDIR="$MODDIR" MODULE_DIR="$MODDIR" sh "$MODDIR/common/universal_font_runtime_verify.sh" verify >>"$_lbr_log" 2>&1 || return 1
        [ "$(_lbr_value "$MODDIR/config/universal-font-runtime-verification.conf" grade)" != FAIL ] || return 1
    fi
    FONT_ROUTE_VERIFY_RESULT=passed
    if [ "$(_lbr_value "$MODDIR/config/font-apply-result.conf" state)" = partial ]; then
        FONT_ROUTE_VERIFY_RESULT=partial
        FONT_ROUTE_WARNING=$(_lbr_value "$MODDIR/config/font-apply-result.conf" warning)
        # Deduplicate repeated post-mount/service checks within the same boot.
        if [ "$ZIYU_BACKEND_MOUNT_WARNING" != "$FONT_ROUTE_WARNING" ]; then
            printf '[%s] [MOUNT] WARN %s\n' "$(date '+%Y-%m-%d %H:%M:%S')" "$FONT_ROUTE_WARNING" >> "$MODDIR/logs/fontswitch.log"
        fi
    fi
    return 0
}


_lbr_detect() {
    if [ "${ZIYU_BACKEND_TEST_MODE:-0}" = 1 ]; then
        ROOT_MANAGER="${ZIYU_BACKEND_TEST_MANAGER:-unknown}"
        ROOT_VERSION=test
        ROOT_DETECTION_SOURCE=test
        META_ENGINE="${ZIYU_BACKEND_TEST_META_ENGINE:-none}"
        PROVIDER_STATE="${ZIYU_BACKEND_TEST_PROVIDER_STATE:-absent}"
        PROVIDER_ID="${ZIYU_BACKEND_TEST_PROVIDER_ID:-none}"
        PROVIDER_LAYOUT="${ZIYU_BACKEND_TEST_PROVIDER_LAYOUT:-nested-system}"
        PROVIDER_REASON=test
        PROVIDER_CONTENT_ROOT="$MODDIR"
        return 0
    fi
    ziyu_detect_root_manager >/dev/null 2>&1 || return 1
    ZIYU_META_PROVIDER_SCAN=1
    export ZIYU_META_PROVIDER_SCAN
    ziyu_meta_mount_detect >/dev/null 2>&1
    _lbr_detect_rc=$?
    META_DISPLAY_VERSION=$(_lbr_value "${META_MODULE_DIR:-/nonexistent}/module.prop" version)
    unset ZIYU_META_PROVIDER_SCAN
    [ "$_lbr_detect_rc" -eq 0 ] || return 1
    ziyu_mount_provider_detect "$MODDIR"
}

_lbr_set_self_skip() {
    ziyu_skip_marker_claim "$MODDIR" skip_mount || return 1
    ziyu_skip_marker_claim "$MODDIR" skip_mountify
    _lbr_skip_rc=$?
    [ "$_lbr_skip_rc" -eq 0 ] || [ "$_lbr_skip_rc" -eq 2 ]
}

_lbr_overlay_image_matches() {
    _lbr_image_mount=$(awk -v target="$1" '
        $5 == target {
            for (i = 7; i <= NF; i++) if ($i == "-") {
                print $3, $6, $(i+1), $(i+2), $(i+3)
                exit
            }
        }' /proc/self/mountinfo 2>/dev/null)
    set -- $_lbr_image_mount
    [ "$#" -eq 5 ] || return 1
    [ "$3" = ext4 ] && [ -b "$4" ] || return 1
    case ",$2," in *,rw,*) ;; *) return 1 ;; esac
    case ",$5," in *,rw,*) ;; *) return 1 ;; esac
    case "$4" in /dev/block/loop[0-9]*|/dev/loop[0-9]*) ;; *) return 1 ;; esac
    _lbr_image_backing=$(cat "/sys/dev/block/$1/loop/backing_file" 2>/dev/null)
    [ -n "$_lbr_image_backing" ] || return 1
    case "$_lbr_image_backing" in /*) ;; *) _lbr_image_backing="/$_lbr_image_backing" ;; esac
    [ "$(readlink -f "$_lbr_image_backing" 2>/dev/null)" = "$_lbr_overlay_image" ]
}

_lbr_prepare_overlay_provider_image() (
    # Only the manager's early reload hook may prepare the official content
    # image. The provider's native metamount still owns system overlay mounts.
    # Ordinary detection/status calls never enter this function.
    [ "$_lbr_stage" = post-fs-data ] && [ "$(id -u)" = 0 ] || return 1
    _lbr_overlay_namespace=$(readlink /proc/self/ns/mnt 2>/dev/null)
    [ -n "$_lbr_overlay_namespace" ] &&
        [ "$_lbr_overlay_namespace" = "$(readlink /proc/1/ns/mnt 2>/dev/null)" ] || return 1
    _lbr_overlay_dir="${META_ACTIVE_DIR:-}"
    _lbr_overlay_modules="$(_ziyu_meta_root)/modules"
    case "$_lbr_overlay_dir" in "$_lbr_overlay_modules"/*) ;; *) return 1 ;; esac
    case "${_lbr_overlay_dir#"$_lbr_overlay_modules"/}" in ''|.|..|*/*|*[!A-Za-z0-9_.-]*) return 1 ;; esac
    [ ! -L "$_lbr_overlay_dir" ] && _ziyu_meta_active_identity "$_lbr_overlay_dir" &&
        _ziyu_meta_enabled "$_lbr_overlay_dir" || return 1
    [ "$(_ziyu_meta_prop "$_lbr_overlay_dir" id)" = meta-overlayfs ] || return 1
    case "$(_ziyu_meta_prop "$_lbr_overlay_dir" metamodule)" in 1|true) ;; *) return 1 ;; esac
    [ -f "$_lbr_overlay_dir/metamount.sh" ] && [ ! -L "$_lbr_overlay_dir/metamount.sh" ] || return 1
    _lbr_overlay_target="$_lbr_overlay_dir/mnt"
    _lbr_overlay_image="$_lbr_overlay_dir/modules.img"
    [ ! -L "$_lbr_overlay_target" ] && [ -f "$_lbr_overlay_image" ] &&
        [ ! -L "$_lbr_overlay_image" ] || return 1
    [ -e "$_lbr_overlay_target" ] || mkdir "$_lbr_overlay_target" || return 1
    [ -d "$_lbr_overlay_target" ] || return 1
    _lbr_overlay_image=$(readlink -f "$_lbr_overlay_image" 2>/dev/null)
    _lbr_overlay_target=$(readlink -f "$_lbr_overlay_target" 2>/dev/null)
    [ -n "$_lbr_overlay_image" ] && [ -n "$_lbr_overlay_target" ] || return 1
    _lbr_overlay_identity=$(stat -c '%d:%i:%s' "$_lbr_overlay_image" 2>/dev/null)
    [ -n "$_lbr_overlay_identity" ] || return 1
    if ziyu_mountpoint_ready "$_lbr_overlay_target"; then
        _lbr_overlay_image_matches "$_lbr_overlay_target" && return 0
        _lbr_log '[PROVIDER-IMAGE] existing content mount source unconfirmed; leave it owned by provider'
        return 2
    fi
    _lbr_log "[PROVIDER-IMAGE] prepare stage=$_lbr_stage provider=$_lbr_overlay_dir image=$_lbr_overlay_image target=$_lbr_overlay_target namespace=$_lbr_overlay_namespace"
    _lbr_overlay_mount_rc=0
    _lbr_overlay_attempt=1
    while [ "$_lbr_overlay_attempt" -le 2 ]; do
        _lbr_overlay_mount_rc=0
        _ziyu_mount_cmd -t ext4 -o loop,rw,noatime "$_lbr_overlay_image" "$_lbr_overlay_target" >>"$_lbr_log" 2>&1 || _lbr_overlay_mount_rc=$?
        if [ "$_lbr_overlay_mount_rc" -eq 0 ] &&
           _lbr_overlay_image_matches "$_lbr_overlay_target" &&
           [ -w "$_lbr_overlay_target" ] &&
           [ "$_lbr_overlay_identity" = "$(stat -c '%d:%i:%s' "$_lbr_overlay_image" 2>/dev/null)" ] &&
           _ziyu_meta_active_identity "$_lbr_overlay_dir" && _ziyu_meta_enabled "$_lbr_overlay_dir" &&
           [ "$_lbr_overlay_namespace" = "$(readlink /proc/self/ns/mnt 2>/dev/null)" ] &&
           [ "$_lbr_overlay_namespace" = "$(readlink /proc/1/ns/mnt 2>/dev/null)" ]; then
            _lbr_log '[PROVIDER-IMAGE] content image verified; native provider scan pending'
            return 0
        fi
        # This hook owns only the mount it just attempted. Never clean provider
        # partition overlays or an image that was already mounted on entry.
        if ziyu_mountpoint_ready "$_lbr_overlay_target" &&
           _lbr_overlay_image_matches "$_lbr_overlay_target" &&
           [ "$_lbr_overlay_namespace" = "$(readlink /proc/self/ns/mnt 2>/dev/null)" ] &&
           [ "$_lbr_overlay_namespace" = "$(readlink /proc/1/ns/mnt 2>/dev/null)" ]; then
            _ziyu_umount_cmd "$_lbr_overlay_target" >>"$_lbr_log" 2>&1
        fi
        if ziyu_mountpoint_ready "$_lbr_overlay_target"; then
            _lbr_log '[PROVIDER-IMAGE] preparation failed; owned image cleanup unconfirmed'
            return 2
        fi
        if [ "$_lbr_overlay_attempt" -eq 1 ] &&
           command -v chcon >/dev/null 2>&1 &&
           [ "$(getenforce 2>/dev/null)" != Disabled ] &&
           [ ! -L "$_lbr_overlay_image" ] &&
           [ "$_lbr_overlay_identity" = "$(stat -c '%d:%i:%s' "$_lbr_overlay_image" 2>/dev/null)" ]; then
            _lbr_overlay_label=$(ls -Zd "$_lbr_overlay_image" 2>/dev/null | awk '{for(i=1;i<=NF;i++) if($i ~ /^[^:]+:[^:]+:[^:]+:/) {print $i; exit}}')
            case "$_lbr_overlay_label" in
                *:system_file:*|*:adb_data_file:*)
                    if chcon u:object_r:ksu_file:s0 "$_lbr_overlay_image" >/dev/null 2>&1; then
                        _lbr_log "[PROVIDER-IMAGE] relabeled image from $_lbr_overlay_label to u:object_r:ksu_file:s0; retrying rw loop mount"
                        _lbr_overlay_attempt=2
                        continue
                    fi
                    ;;
            esac
        fi
        break
    done
    if ziyu_mountpoint_ready "$_lbr_overlay_target"; then
        _lbr_log '[PROVIDER-IMAGE] preparation failed; owned image cleanup unconfirmed'
        return 2
    fi
    _lbr_log "[PROVIDER-IMAGE] preparation failed rc=$_lbr_overlay_mount_rc; owned image cleanup verified"
    return 1
)

_lbr_nomount_runtime_ready() {
    # The boot choice stays frozen. Refresh only that NoMount instance's API
    # after the manager has had a chance to load its LKM and scan our public tree.
    [ "${META_ENGINE:-none}" = nomount ] || return 0
    [ "${ZIYU_BACKEND_TEST_MODE:-0}" != 1 ] || return 0
    NOMOUNT_KERNEL_USABLE=unknown
    _lbr_nm_dir="${META_ACTIVE_DIR:-}"
    _lbr_nm_selector="${ZIYU_META_DETECT_ROOT:-/data/adb}/metamodule"
    _lbr_nm_expected=$(readlink -f "$_lbr_nm_dir" 2>/dev/null)
    _lbr_nm_current=$(readlink -f "$_lbr_nm_selector" 2>/dev/null)
    if [ -z "$_lbr_nm_expected" ] || [ "$_lbr_nm_expected" != "$_lbr_nm_current" ] || \
       [ -e "$_lbr_nm_dir/disable" ] || [ -e "$_lbr_nm_dir/remove" ] || \
       [ "$(_ziyu_meta_type_for_dir "$_lbr_nm_dir")" != nomount ]; then
        META_READY=0
        META_ENABLED=0
        META_USABLE_REASON=nomount-provider-changed-or-disabled
        PROVIDER_STATE=unknown
        PROVIDER_REASON="$META_USABLE_REASON"
        return 1
    fi
    # Match the initial detector's ABI-aware path selection. A stale
    # post-fs-data CLI path must not override the active metamodule instance.
    META_NOMOUNT_CLI=$(_ziyu_nomount_cli_for_dir "$_lbr_nm_dir")
    if [ "$_lbr_selected" = self ]; then
        # Observe the API without changing the recorded provider exclusion that
        # belongs to the user's self-mount selection.
        if [ -z "$META_NOMOUNT_CLI" ]; then
            META_READY=0
            META_USABLE_REASON=nomount-cli-unavailable
            return 1
        fi
        if ziyu_nomount_kernel_probe "$META_NOMOUNT_CLI"; then
            META_READY=1
            META_USABLE_REASON=nomount-runtime-ready
            return 0
        fi
        META_READY=0
        META_USABLE_REASON=nomount-runtime-api-unavailable
        return 1
    fi
    if [ -z "$META_NOMOUNT_CLI" ]; then
        META_READY=0
        META_USABLE_REASON=nomount-cli-unavailable
        PROVIDER_STATE=unknown
        PROVIDER_REASON="$META_USABLE_REASON"
        # A provider may finish installing its executable before service.
        [ "$_lbr_stage" != post-mount ] || return 2
        return 1
    fi
    if ziyu_nomount_kernel_probe "$META_NOMOUNT_CLI"; then
        META_READY=1
        META_USABLE_REASON=nomount-runtime-ready
        PROVIDER_STATE=available
        PROVIDER_REASON=nomount-runtime-ready
        # NoMount v2 removes this semaphore after all rule additions. Do not
        # replace an unfinished provider at post-mount; service retries once.
        if [ "$_lbr_stage" = post-mount ] && [ -e /data/adb/nomount/.booting ]; then
            PROVIDER_REASON=nomount-provider-scan-in-progress
            return 2
        fi
        if [ "$_lbr_stage" = service ] && [ -e /data/adb/nomount/.booting ]; then
            _lbr_nm_wait=0
            _lbr_log '[NoMount] waiting for /data/adb/nomount/.booting to clear in service stage'
            while [ -e /data/adb/nomount/.booting ] && [ "$_lbr_nm_wait" -lt 10 ]; do
                sleep 1
                _lbr_nm_wait=$((_lbr_nm_wait + 1))
            done
            if [ -e /data/adb/nomount/.booting ]; then
                _lbr_log "[NoMount] /data/adb/nomount/.booting still present after ${_lbr_nm_wait}s"
            else
                _lbr_log "[NoMount] /data/adb/nomount/.booting cleared after ${_lbr_nm_wait}s"
            fi
        fi
        return 0
    fi
    META_READY=0
    META_USABLE_REASON=nomount-runtime-api-unavailable
    PROVIDER_STATE=unknown
    PROVIDER_REASON="$META_USABLE_REASON"
    [ "$_lbr_stage" != post-mount ] || return 2
    return 1
}

_lbr_restore_boot_choice() {
    ROOT_MANAGER=$ZIYU_BACKEND_ROOT_MANAGER
    ROOT_VERSION=$ZIYU_BACKEND_ROOT_VERSION
    ROOT_VERSION_CODE=$ZIYU_BACKEND_ROOT_VERSION_CODE
    ROOT_DETECTION_SOURCE=$ZIYU_BACKEND_ROOT_DETECTION_SOURCE
    META_DISPLAY_VERSION=$ZIYU_BACKEND_META_VERSION
    META_HYBRID_DEFAULT_MODE=$ZIYU_BACKEND_META_HYBRID_MODE
    META_ENGINE=$ZIYU_BACKEND_META_ENGINE
    META_AVAILABLE=$ZIYU_BACKEND_META_AVAILABLE
    META_ENABLED=$ZIYU_BACKEND_META_ENABLED
    META_USABLE=$ZIYU_BACKEND_META_USABLE
    META_READY=$ZIYU_BACKEND_META_READY
    META_USABLE_REASON=$ZIYU_BACKEND_META_USABLE_REASON
    META_CLEANUP_CAPABILITY=$ZIYU_BACKEND_META_CLEANUP_CAPABILITY
    META_ACTIVE_DIR=$ZIYU_BACKEND_META_ACTIVE_DIR
    META_MODULE_DIR=$ZIYU_BACKEND_META_MODULE_DIR
    META_DETECTION_CHECKS=$ZIYU_BACKEND_META_DETECTION_CHECKS
    FONT_ROUTE_WARNING=$ZIYU_BACKEND_MOUNT_WARNING
    PROVIDER_STATE=$ZIYU_BACKEND_PROVIDER_STATE
    PROVIDER_ID=$ZIYU_BACKEND_PROVIDER_ID
    PROVIDER_LAYOUT=$ZIYU_BACKEND_PROVIDER_LAYOUT
    PROVIDER_REASON=$ZIYU_BACKEND_PROVIDER_REASON
    PROVIDER_CONTENT_ROOT=$ZIYU_BACKEND_PROVIDER_CONTENT_ROOT
    NOMOUNT_KERNEL_USABLE=$ZIYU_BACKEND_NOMOUNT_KERNEL_USABLE
    [ -n "$ROOT_VERSION_CODE" ] || ROOT_VERSION_CODE=0
    [ -n "$META_AVAILABLE" ] || META_AVAILABLE=0
    [ -n "$META_ENABLED" ] || META_ENABLED=0
    [ -n "$META_USABLE" ] || META_USABLE=0
    [ -n "$META_READY" ] || META_READY=0
    [ -n "$META_USABLE_REASON" ] || META_USABLE_REASON=unknown
    [ -n "$META_CLEANUP_CAPABILITY" ] || META_CLEANUP_CAPABILITY=none
    [ -n "$NOMOUNT_KERNEL_USABLE" ] || NOMOUNT_KERNEL_USABLE=unknown
    _lbr_selected=$ZIYU_BACKEND_SELECTED_BACKEND
    _lbr_preference=$ZIYU_BACKEND_PREFERRED_BACKEND
    _lbr_preference_failure=$ZIYU_BACKEND_PREFERENCE_FAILURE
    _lbr_self_backend_selected=$ZIYU_BACKEND_SELECTED_SELF_BACKEND
    _lbr_self_backend_active=$ZIYU_BACKEND_ACTIVE_SELF_BACKEND
    _lbr_fallback=$ZIYU_BACKEND_FALLBACK_USED
    _lbr_fallback_reason=$ZIYU_BACKEND_FALLBACK_REASON
    _lbr_fallback_service_retry=$ZIYU_BACKEND_FALLBACK_SERVICE_RETRY
    [ -n "$_lbr_fallback" ] || _lbr_fallback=0
    [ -n "$_lbr_fallback_reason" ] || _lbr_fallback_reason=none
    [ -n "$_lbr_fallback_service_retry" ] || _lbr_fallback_service_retry=0
}

# The kernel boot id is unchanged across later module stages, so the record is
# restored rather than re-selected. A module update can have replaced the module
# directory between the record and this hook, dropping the provider scan tree and
# receipt, which used to fail over to self-mount. Reuse the restored external
# choice, but re-publish once at the early boundary when the projection no longer
# matches; post-mount and service stay read-only.
_lbr_republish_restored_external() {
    [ "$_lbr_stage" = post-fs-data ] || return 0
    if [ "$_lbr_selected" = manager ]; then
        # A changed payload must be published again; an unchanged one keeps its
        # previous boot receipt so route verification can run in this boot.
        ziyu_manager_backend_apply "$MODDIR"
        _lbr_mgr_apply_rc=$?
        type ziyu_boot_profile_mark >/dev/null 2>&1 && ziyu_boot_profile_mark "$MODDIR" mount-manager-apply
        case "$_lbr_mgr_apply_rc" in
            0)
                _lbr_write_state manager none 0 prepared not-run "$_lbr_stage" pending manager-mount-awaiting-verification
                _lbr_log_mount_summary pending "$_lbr_stage" manager-mount-awaiting-verification
                return 0
                ;;
            3)
                _lbr_write_state manager none 0 prepared not-run "$_lbr_stage" pending manager-mount-awaiting-reboot
                _lbr_log_mount_summary pending "$_lbr_stage" manager-mount-awaiting-reboot
                return 0
                ;;
        esac
        _lbr_write_state manager none 0 failed not-run "$_lbr_stage" failed manager-mount-prepare-failed
        _lbr_log_mount_summary failed "$_lbr_stage" manager-mount-prepare-failed
        return 1
    fi
    [ "$_lbr_selected" = external ] || return 0
    [ "${PROVIDER_STATE:-unknown}" = available ] || return 0
    case "${PROVIDER_LAYOUT:-}" in nested-system|nomount-partition-roots) ;; *) return 0 ;; esac
    [ -n "${PROVIDER_CONTENT_ROOT:-}" ] || return 0
    [ "$(_lbr_active_font)" != default ] || ziyu_payload_has_emoji "$MODDIR/.ziyu-payload" || return 0
    type ziyu_provider_payload_ready >/dev/null 2>&1 || return 0
    _lbr_republish_needed=1
    if ziyu_provider_payload_ready "$MODDIR" "$PROVIDER_CONTENT_ROOT" "$PROVIDER_LAYOUT"; then
        _lbr_republish_needed=0
    fi
    if [ "$_lbr_republish_needed" = 1 ]; then
        _lbr_log '[PROVIDER-REPUBLISH] 本次启动记录仍为 external，但发布树或回执已失效（模块更新后同一启动记录失效）；在 post-fs-data 重新发布'
        if ! ziyu_provider_payload_publish "$MODDIR" "$PROVIDER_CONTENT_ROOT" "$PROVIDER_LAYOUT"; then
            _lbr_route_error=provider-publish-failed
            _lbr_try_auto_self_fallback "$_lbr_route_error"
            _lbr_fallback_rc=$?
            [ "$_lbr_fallback_rc" -eq 2 ] || return "$_lbr_fallback_rc"
            _lbr_write_state external none 0 failed not-run "$_lbr_stage" failed "$_lbr_route_error"
            _lbr_log_mount_summary failed "$_lbr_stage" "$_lbr_route_error"
            return 1
        fi
    fi
    # Installing the module claims this module's own skip markers so the next
    # boot can publish before any provider scans. Keep the restored external
    # choice, but release those markers or the metamodule skips this module and
    # the run falls back to self-mount even though the tree is valid.
    if type ziyu_skip_release_owned >/dev/null 2>&1 && ! ziyu_skip_release_owned "$MODDIR"; then
        _lbr_route_error=owned-skip-cleanup-failed
        _lbr_try_auto_self_fallback "$_lbr_route_error"
        _lbr_fallback_rc=$?
        [ "$_lbr_fallback_rc" -eq 2 ] || return "$_lbr_fallback_rc"
        _lbr_write_state external none 0 failed not-run "$_lbr_stage" failed "$_lbr_route_error"
        _lbr_log_mount_summary failed "$_lbr_stage" "$_lbr_route_error"
        return 1
    fi
    _lbr_write_state external none "$_lbr_fallback" prepared not-run "$_lbr_stage" pending provider-scan-pending
    _lbr_log_mount_summary pending "$_lbr_stage" provider-scan-pending
    return 0
}

_lbr_cleanup_nomount_rules() {
    [ -e "$MODDIR/.ziyu-state/nomount-rules.current" ] || return 0
    . "$MODDIR/common/mount_nomount_backend.sh" || return 1
    ziyu_nomount_cleanup "$MODDIR"
}

_lbr_rollback_self_attempt() {
    if [ "${ZIYU_BACKEND_TEST_MODE:-0}" = 1 ]; then
        [ "${ZIYU_BACKEND_TEST_ROLLBACK_RC:-0}" -eq 0 ] || return 1
        : > "$MODDIR/config/test-self-rollback"
        [ "${ZIYU_BACKEND_TEST_ROLLBACK_STILL_ACTIVE:-0}" != 1 ] || return 1
        return 0
    fi
    if ! type _ziyu_atomic_rollback >/dev/null 2>&1; then
        [ -f "$MODDIR/common/mount_compat.sh" ] || return 1
        . "$MODDIR/common/mount_compat.sh" || return 1
    fi
    _lbr_cleanup_nomount_rules || return 1
    if [ -s "$MODDIR/config/universal-font-runtime.conf" ]; then
        MODDIR="$MODDIR" MODULE_DIR="$MODDIR" sh "$MODDIR/common/universal_mount_runtime.sh" rollback || return 1
    fi
    _lbr_mounts="$(_ziyu_self_state_root)/mounts.list"
    if [ ! -s "$_lbr_mounts" ]; then
        _ziyu_self_state_mounts_remain payload && return 1
        return 0
    fi
    # Kernel mounts disappear on reboot. Never unload targets from an old journal.
    _lbr_journal_boot=$(cat "$(_ziyu_self_state_root)/boot-id" 2>/dev/null | tr -d '\r\n')
    [ "$_lbr_journal_boot" = "$_lbr_boot" ] || return 0
    _lbr_keep_work=''
    type ziyu_live_current >/dev/null 2>&1 && ziyu_live_current && _lbr_keep_work=detach
    _ziyu_atomic_rollback "$_lbr_mounts" "$_lbr_keep_work"
}

_lbr_run_self() {
    _lbr_stage="$1"
    _lbr_expected_stage=$(_lbr_stage_for_root "$ROOT_MANAGER")
    if [ "$_lbr_stage" != "$_lbr_expected_stage" ]; then
        [ "$_lbr_stage" = service ] && [ "$_lbr_preference" = auto ] || return 2
    fi
    case "$_lbr_preference" in
        magic|overlayfs|self_mount|auto) ;;
        *)
            _lbr_write_state self none 0 not-selected failed "$_lbr_stage" failed self-backend-not-requested
            return 1 ;;
    esac
    [ "$_lbr_selected" = self ] || return 1
    _lbr_self_mount_mode="${_lbr_self_backend_selected:-self_mount}"
    case "$_lbr_self_mount_mode" in magic|overlayfs|self_mount) ;; *) _lbr_self_mount_mode=self_mount ;; esac
    _lbr_self_backend_active="$_lbr_self_mount_mode"
    ZIYU_SELF_MOUNT_MODE="$_lbr_self_mount_mode"
    export ZIYU_SELF_MOUNT_MODE
    _lbr_set_self_skip || return 1
    if [ "${ZIYU_BACKEND_TEST_MODE:-0}" = 1 ]; then
        _lbr_rc="${ZIYU_BACKEND_TEST_SELF_RC:-0}"
        [ "$_lbr_rc" -ne 0 ] || : > "$MODDIR/config/test-self-mounted"
    elif [ -s "$MODDIR/config/universal-font-runtime.conf" ]; then
        _lbr_allow_service_fallback=0
        [ "$_lbr_stage" != service ] || [ "$_lbr_preference" != auto ] || _lbr_allow_service_fallback=1
        MODDIR="$MODDIR" MODULE_DIR="$MODDIR" \
            ZIYU_UNIVERSAL_ALLOW_SERVICE_FALLBACK="$_lbr_allow_service_fallback" \
            ZIYU_SELF_MOUNT_MODE="$_lbr_self_mount_mode" \
            sh "$MODDIR/common/universal_mount_runtime.sh" hook "$_lbr_stage"
        _lbr_rc=$?
    else
        if [ ! -s "$MODDIR/config/font-payload-manifest.conf" ]; then
            . "$MODDIR/common/physical_payload_manifest.sh" || return 1
            ziyu_physical_manifest_ensure "$MODDIR" "$MODDIR/.ziyu-payload" || {
                _lbr_write_state self none "$_lbr_fallback" not-selected failed "$_lbr_stage" failed physical-integrity-contract-missing
                _lbr_log_mount_summary failed "$_lbr_stage" physical-integrity-contract-missing
                return 1
            }
        fi
        ziyu_private_self_mount_ensure
        _lbr_rc=$?
    fi
    _lbr_error=none
    if [ "$_lbr_rc" -ne 0 ]; then
        _lbr_error=self-mount-failed
        _lbr_self_detail=$(_lbr_value "$MODDIR/config/self-mount.conf" failed)
        [ -z "$_lbr_self_detail" ] || _lbr_error="$_lbr_error:$_lbr_self_detail"
    elif ! _lbr_verify_font_route self; then
        _lbr_error=font-route-verification-failed
    fi
    if [ "$_lbr_error" != none ]; then
        _lbr_failed_active=none
        if ! _lbr_rollback_self_attempt; then
            _lbr_error="$_lbr_error;rollback-failed"
            _lbr_failed_active=self
        else
            _lbr_self_backend_active=none
        fi
        _lbr_write_state self "$_lbr_failed_active" "$_lbr_fallback" not-selected failed "$_lbr_stage" failed "$_lbr_error"
        _lbr_log_mount_summary failed "$_lbr_stage" "$_lbr_error"
        return 1
    fi
    _lbr_self_actual=$(_lbr_value "$MODDIR/config/self-mount.conf" backend)
    [ -z "$_lbr_self_actual" ] || _lbr_self_backend_active="$_lbr_self_actual"
    _lbr_write_state self self "$_lbr_fallback" not-selected passed "$_lbr_stage" "$FONT_ROUTE_VERIFY_RESULT" none
    _lbr_log "ACTIVE_BACKEND=self stage=$_lbr_stage"
    _lbr_log_mount_summary success "$_lbr_stage" none
}


_lbr_try_auto_self_fallback() {
    _lbr_fallback_cause="${1:-external-provider-failed}"
    [ "$_lbr_preference" = auto ] || return 2
    [ "${PROVIDER_STATE:-unknown}" != excluded ] || return 2
    # FinaSU owns its mode, boot protection and native NoMount fallback. Do not
    # override off/failed/partial or replace an executing native provider.
    [ "${ROOT_MANAGER:-}" != FinaSU ] || return 2
    case "$_lbr_selected" in external|unresolved) ;; *) return 2 ;; esac
    [ "$_lbr_fallback" != 1 ] || return 2

    _lbr_fallback=1
    _lbr_fallback_reason="$_lbr_fallback_cause"
    _lbr_selected=self
    _lbr_self_backend_selected=$(ziyu_mount_auto_self_backend "${ROOT_MANAGER:-unknown}")
    if [ "$_lbr_self_backend_selected" = magic ]; then
        _lbr_fallback_reason="root-manager-unidentified:$_lbr_fallback_cause"
    fi
    _lbr_self_backend_active=none
    _lbr_log "[FALLBACK] external mount unavailable ($_lbr_fallback_reason); attempting verified self-mount mode=$_lbr_self_backend_selected"
    _lbr_write_state self none 1 failed pending "$_lbr_stage" pending "self-fallback-pending:$_lbr_fallback_reason" || return 1

    _lbr_fallback_expected_stage=$(_lbr_stage_for_root "$ROOT_MANAGER")
    if [ "$_lbr_stage" != "$_lbr_fallback_expected_stage" ] && [ "$_lbr_stage" != service ]; then
        _lbr_log_mount_summary pending "$_lbr_stage" "self-fallback-waiting-for-$_lbr_fallback_expected_stage"
        return 0
    fi

    _lbr_run_self "$_lbr_stage"
    _lbr_fallback_rc=$?
    _lbr_fallback_state=$ZIYU_BACKEND_VERIFICATION
    if [ "$_lbr_fallback_rc" -ne 0 ] && [ "$_lbr_fallback_state" = pending ]; then
        _lbr_fallback_error="self-fallback-start-failed:$_lbr_fallback_cause"
        _lbr_write_state self none 1 failed failed "$_lbr_stage" failed "$_lbr_fallback_error"
        _lbr_log_mount_summary failed "$_lbr_stage" "$_lbr_fallback_error"
    fi
    return "$_lbr_fallback_rc"
}

_lbr_service_verification_current() {
    _lbr_sv_backend="$1"
    [ "$_lbr_stage" = service ] || return 1
    [ "${ZIYU_BACKEND_TEST_MODE:-0}" != 1 ] || return 1
    [ -n "$_lbr_boot" ] && [ "$ZIYU_BACKEND_BOOT_ID" = "$_lbr_boot" ] || return 1
    [ "$ZIYU_BACKEND_ACTIVE_BACKEND" = "$_lbr_sv_backend" ] || return 1
    [ "$ZIYU_BACKEND_VERIFICATION" = passed ] || return 1
    [ "$ZIYU_BACKEND_MOUNT_STAGE" = service ] || return 1
    [ -s "$MODDIR/config/mount-backend-verification.json" ] || return 1
    _lbr_sv_manifest=$(sha256sum "$MODDIR/config/font-payload-manifest.conf" 2>/dev/null | awk '{print $1}')
    [ -n "$_lbr_sv_manifest" ] && [ "$ZIYU_BACKEND_PAYLOAD_MANIFEST_SHA256" = "$_lbr_sv_manifest" ] || return 1
    [ "$ZIYU_BACKEND_PAYLOAD_FONT" = "$(_lbr_active_font)" ] || return 1
    return 0
}

_lbr_hook_lock_acquire() {
    _lbr_lock_path="$1"
    _lbr_lock_helper="$MODDIR/common/font_switch_lock.sh"
    [ -f "$_lbr_lock_helper" ] || _lbr_lock_helper="$_lbr_source_common/font_switch_lock.sh"
    if [ -f "$_lbr_lock_helper" ] && ! type ziyu_font_lock_acquire >/dev/null 2>&1; then
        . "$_lbr_lock_helper" || return 1
    fi
    type ziyu_font_lock_acquire >/dev/null 2>&1 || return 0
    _lbr_lock_timeout="${ZIYU_BACKEND_LOCK_TIMEOUT:-45}"
    case "$_lbr_lock_timeout" in ''|*[!0-9]*) _lbr_lock_timeout=45 ;; esac
    _lbr_lock_deadline=$(($(date +%s 2>/dev/null || echo 0) + _lbr_lock_timeout))
    _lbr_lock_tries=0
    while :; do
        ziyu_font_lock_acquire "$_lbr_lock_path" "$$"
        _lbr_lock_rc=$?
        [ "$_lbr_lock_rc" -ne 0 ] || return 0
        [ "$_lbr_lock_rc" -eq 2 ] || return 1
        _lbr_lock_tries=$((_lbr_lock_tries + 1))
        _lbr_lock_now=$(date +%s 2>/dev/null || echo 0)
        if [ "$_lbr_lock_now" -ge "$_lbr_lock_deadline" ] || [ "$_lbr_lock_tries" -ge 120 ]; then
            return 2
        fi
        sleep 0.5 2>/dev/null || sleep 1
    done
}

_lbr_hook_lock_release() {
    _lbr_lock_path="$1"
    type ziyu_font_lock_release >/dev/null 2>&1 || return 0
    ziyu_font_lock_release "$_lbr_lock_path" "$$" >/dev/null 2>&1 || true
}

ziyu_mount_backend_hook() {
    _lbr_hook_stage="$1"
    mkdir -p "$MODDIR/config" "$MODDIR/logs" "$MODDIR/.ziyu-state" || return 1
    _lbr_lock_held=0
    _lbr_lock_path="$MODDIR/.ziyu-state/mount-backend-hook.lock"
    # Serialize concurrent boot hooks (notably service.sh and boot-completed.sh
    # firing together under KernelSU late-load) so fallback self-mount never
    # races or double-stacks bind mounts on the same targets.
    if [ "${ZIYU_BACKEND_TEST_MODE:-0}" != 1 ] || [ "${ZIYU_BACKEND_TEST_LOCK:-0}" = 1 ]; then
        _lbr_hook_lock_acquire "$_lbr_lock_path"
        _lbr_acq_rc=$?
        if [ "$_lbr_acq_rc" -ne 0 ]; then
            _lbr_log "[HOOK-LOCK] stage=$_lbr_hook_stage failed to acquire mount backend lock rc=$_lbr_acq_rc"
            return 1
        fi
        _lbr_lock_held=1
    fi
    _ziyu_mount_backend_hook_body "$_lbr_hook_stage"
    _lbr_hook_rc=$?
    if [ "$_lbr_lock_held" = 1 ]; then
        _lbr_hook_lock_release "$_lbr_lock_path"
    fi
    return "$_lbr_hook_rc"
}

_ziyu_mount_backend_hook_body() {
    _lbr_stage="$1"
    mkdir -p "$MODDIR/config" "$MODDIR/logs" || return 1
    # 轻量启动：挂载运行时不再重复执行 OTA/开机保护判定。
    type ziyu_boot_profile_mark >/dev/null 2>&1 && ziyu_boot_profile_mark "$MODDIR" mount-guard
    if [ -e "$MODDIR/config/font-live-transaction.conf" ]; then
        _lbr_log 'live transaction in progress or requires recovery; boot backend verification deferred'
        return 0
    fi
    # Every hook takes a fresh, consistent snapshot; no cache crosses hooks.
    ziyu_backend_state_load "$_lbr_state" || :
    _lbr_self_backend_selected=none
    _lbr_self_backend_active=none
    _lbr_preference=auto
    _lbr_preference_failure=none
    FONT_ROUTE_WARNING=''
    _lbr_fallback=0
    _lbr_fallback_reason=none
    _lbr_fallback_service_retry=0
    _lbr_detect_failure=none
    BACKEND_CONFLICT=0

    # Honor a manual exclusion before detection, activation or publication.
    if ziyu_foreign_skip_mount_present "$MODDIR" || [ -e "$MODDIR/disable" ] || [ -e "$MODDIR/remove" ]; then
        _lbr_cleanup_nomount_rules || {
            _lbr_restore_boot_choice
            _lbr_write_state none external 0 blocked not-run "$_lbr_stage" failed disabled-nomount-cleanup-failed
            _lbr_log_mount_summary failed "$_lbr_stage" disabled-nomount-cleanup-failed
            return 1
        }
        if [ "$ZIYU_BACKEND_BOOT_ID" = "$_lbr_boot" ] && \
           [ "$ZIYU_BACKEND_ACTIVE_BACKEND" = self ]; then
            _lbr_restore_boot_choice
            _lbr_rollback_self_attempt || {
                _lbr_write_state none self 0 blocked failed "$_lbr_stage" failed disabled-cleanup-failed
                _lbr_log_mount_summary failed "$_lbr_stage" disabled-cleanup-failed
                return 1
            }
        fi
        _lbr_write_state none none 0 skipped skipped "$_lbr_stage" not-applicable foreign-skip-mount
        _lbr_log_mount_summary skipped "$_lbr_stage" foreign-skip-mount
        return 0
    fi

    _lbr_restore_record=0
    _lbr_requested_preference=$(ziyu_mount_preference_get)
    if [ "$ZIYU_BACKEND_BOOT_ID" = "$_lbr_boot" ] && \
       { [ "$_lbr_stage" != post-fs-data ] || [ "$ZIYU_BACKEND_LAST_ERROR" != early-hook-missing ]; }; then
        _lbr_restore_record=1
        if [ "$_lbr_stage" = post-fs-data ] &&
           [ "$ZIYU_BACKEND_PREFERRED_BACKEND" != "$_lbr_requested_preference" ]; then
            _lbr_restore_record=0
            _lbr_log '[RE-DETECT] 已保存的挂载选择更新，启动阶段重新选择挂载方式'
        fi
        # A userspace restart keeps boot_id. Reconsider an automatic self choice
        # at the early boundary so a newly available provider can be used.
        if [ "$_lbr_stage" = post-fs-data ] && \
           [ "$ZIYU_BACKEND_PREFERRED_BACKEND" = auto ] && \
           { [ "$ZIYU_BACKEND_SELECTED_BACKEND" = self ] || [ "$ZIYU_BACKEND_FALLBACK_USED" = 1 ]; }; then
            _lbr_restore_record=0
            _lbr_log '[RE-DETECT] 自动模式重新检查本次启动的挂载方式'
        fi
    fi
    if [ "$_lbr_restore_record" = 1 ]; then
        _lbr_restore_boot_choice
        _lbr_republish_restored_external || return $?
    else
        # The initial choice and publication have a single early-boot boundary.
        if [ "$_lbr_stage" != post-fs-data ]; then
            _lbr_write_state unresolved none 0 not-run not-run "$_lbr_stage" pending early-hook-missing
            _lbr_log_mount_summary pending "$_lbr_stage" early-hook-missing
            return 1
        fi
        # Automatic mode reached this branch because a previous stage fell back
        # to self-mount. That kernel mount survives within the boot, so reclaim
        # it before re-selecting a provider; otherwise the stale overlay shadows
        # the provider and later diagnostics disagree.
        if [ "$ZIYU_BACKEND_BOOT_ID" = "$_lbr_boot" ] && \
           { [ "$ZIYU_BACKEND_SELECTED_BACKEND" = self ] || [ "$ZIYU_BACKEND_ACTIVE_BACKEND" = self ]; }; then
            _lbr_restore_boot_choice
            if ! _lbr_rollback_self_attempt; then
                _lbr_log '[RE-DETECT] 旧自挂载回收未确认，保留自挂载并等待下次启动'
                _lbr_write_state self self 1 not-selected failed "$_lbr_stage" failed self-rollback-before-redetect-failed
                _lbr_log_mount_summary failed "$_lbr_stage" self-rollback-before-redetect-failed
                return 1
            fi
            _lbr_log '[RE-DETECT] 已回收本次启动的旧自挂载，重新检测外部提供者'
            _lbr_fallback=0
            _lbr_fallback_reason=none
            _lbr_self_backend_selected=none
            _lbr_self_backend_active=none
        fi
        _lbr_preference=$_lbr_requested_preference
        _lbr_previous_boot=$ZIYU_BACKEND_BOOT_ID
        if [ "$_lbr_preference" = auto ] && [ -n "$_lbr_previous_boot" ] && [ "$_lbr_previous_boot" != "$_lbr_boot" ]; then
            # A previous automatic self-fallback owns skip markers only for
            # that boot. Release those markers before giving providers a
            # chance on this new boot; never remove a foreign marker.
            if ! ziyu_skip_release_owned "$MODDIR"; then
                _lbr_log '[挂载原因] 上次启动的字域自有 skip 标记未能清理；继续检测并按路由结果回退'
            fi
        fi
        _lbr_has_font=false
        [ "$(_lbr_active_font)" = default ] || _lbr_has_font=true
        ziyu_payload_has_emoji "$MODDIR/.ziyu-payload" && _lbr_has_font=true
        if ! _lbr_detect; then
            _lbr_detect_failure=provider-detection-failed
            PROVIDER_STATE=unknown
            PROVIDER_ID=unknown
            PROVIDER_LAYOUT=unknown
            PROVIDER_REASON=provider-detection-failed
        fi
        if [ "$_lbr_preference" = auto ] && [ "$META_ENGINE" = meta-overlayfs ] &&
           [ "$PROVIDER_REASON" = provider-content-image-not-mounted ]; then
            _lbr_prepare_overlay_provider_image
            _lbr_image_prepare_rc=$?
            if [ "$_lbr_image_prepare_rc" -eq 2 ]; then
                _lbr_write_state unresolved none 0 failed failed "$_lbr_stage" failed provider-content-image-cleanup-unconfirmed
                _lbr_log_mount_summary failed "$_lbr_stage" provider-content-image-cleanup-unconfirmed
                return 1
            elif [ "$_lbr_image_prepare_rc" -eq 0 ]; then
                ziyu_mount_provider_detect "$MODDIR"
            else
                PROVIDER_REASON=provider-content-image-prepare-failed
                _lbr_log '[PROVIDER-IMAGE] early content image preparation unavailable; preserve automatic fallback diagnostics'
            fi
        fi
        _lbr_selected=$(ziyu_mount_select false "$PROVIDER_STATE" "$_lbr_has_font" "$_lbr_preference")
        _lbr_log "provider=$PROVIDER_STATE id=$PROVIDER_ID selected=$_lbr_selected"
        type ziyu_boot_profile_mark >/dev/null 2>&1 && ziyu_boot_profile_mark "$MODDIR" mount-detect
        case "$_lbr_selected" in
            external)
                # Publish files first; clear only owned exclusions after success.
                if ! ziyu_provider_payload_publish "$MODDIR" "$PROVIDER_CONTENT_ROOT" "$PROVIDER_LAYOUT"; then
                    _lbr_route_error=provider-publish-failed
                    if [ "${ROOT_MANAGER:-}" = FinaSU ]; then
                        # A rejected publication must not leave last boot's
                        # public tree eligible for a new native engine scan.
                        _lbr_set_self_skip || _lbr_route_error=provider-exclusion-failed
                    fi
                    _lbr_try_auto_self_fallback "$_lbr_route_error"
                    _lbr_fallback_rc=$?
                    [ "$_lbr_fallback_rc" -eq 2 ] || return "$_lbr_fallback_rc"
                    _lbr_write_state external none 0 failed not-run "$_lbr_stage" failed "$_lbr_route_error"
                    _lbr_log_mount_summary failed "$_lbr_stage" "$_lbr_route_error"
                    return 1
                elif ! ziyu_skip_release_owned "$MODDIR"; then
                    _lbr_route_error=owned-skip-cleanup-failed
                    _lbr_try_auto_self_fallback "$_lbr_route_error"
                    _lbr_fallback_rc=$?
                    [ "$_lbr_fallback_rc" -eq 2 ] || return "$_lbr_fallback_rc"
                    _lbr_write_state external none 0 failed not-run "$_lbr_stage" failed owned-skip-cleanup-failed
                    _lbr_log_mount_summary failed "$_lbr_stage" owned-skip-cleanup-failed
                    return 1
                else
                    _lbr_write_state external none 0 prepared not-run "$_lbr_stage" pending provider-scan-pending
                    _lbr_log_mount_summary pending "$_lbr_stage" provider-scan-pending
                    return 0
                fi
                ;;
            self)
                case "$_lbr_preference" in
                    auto)
                        _lbr_self_backend_selected=$(ziyu_mount_auto_self_backend "${ROOT_MANAGER:-unknown}")
                        _lbr_self_selection_reason=auto-self-mount-no-provider
                        ;;
                    magic|overlayfs|self_mount)
                        _lbr_self_backend_selected="$_lbr_preference"
                        _lbr_self_selection_reason="user-selected-self-mount:$_lbr_preference"
                        ;;
                    *)
                        _lbr_write_state self none 0 not-selected failed "$_lbr_stage" failed invalid-self-preference
                        return 1
                        ;;
                esac
                # Reclaim only rules owned by old versions before self mount.
                if ! _lbr_cleanup_nomount_rules; then
                    _lbr_write_state self external 0 failed not-run "$_lbr_stage" failed previous-nomount-cleanup-unconfirmed
                    return 1
                fi
                rm -f "$MODDIR/config/provider-rescue.conf"
                _lbr_fallback=0
                _lbr_fallback_reason=none
                _lbr_set_self_skip || {
                    _lbr_write_state self none 0 not-selected failed "$_lbr_stage" failed self-skip-marker-failed
                    return 1
                }
                _lbr_write_state self none 0 not-selected pending "$_lbr_stage" pending \
                    "$_lbr_self_selection_reason" || return 1
                _lbr_log "self mount selected preference=$_lbr_preference mode=$_lbr_self_backend_selected reason=$_lbr_self_selection_reason stage=$_lbr_stage"
                _lbr_log_mount_summary pending "$_lbr_stage" "$_lbr_self_selection_reason"
                ;;
            manager)
                # Manager mount: publish the tree and let the Root manager mount
                # it automatically on the next boot. This module creates no bind
                # or overlay mount of its own in this mode.
                ziyu_manager_backend_apply "$MODDIR"
                _lbr_mgr_apply_rc=$?
                type ziyu_boot_profile_mark >/dev/null 2>&1 && ziyu_boot_profile_mark "$MODDIR" mount-manager-apply
                case "$_lbr_mgr_apply_rc" in
                    0)
                        _lbr_write_state manager none 0 prepared not-run "$_lbr_stage" pending manager-mount-awaiting-verification
                        _lbr_log_mount_summary pending "$_lbr_stage" manager-mount-awaiting-verification
                        return 0
                        ;;
                    3)
                        _lbr_write_state manager none 0 prepared not-run "$_lbr_stage" pending manager-mount-awaiting-reboot
                        _lbr_log_mount_summary pending "$_lbr_stage" manager-mount-awaiting-reboot
                        return 0
                        ;;
                esac
                _lbr_write_state manager none 0 failed not-run "$_lbr_stage" failed manager-mount-prepare-failed
                _lbr_log_mount_summary failed "$_lbr_stage" manager-mount-prepare-failed
                return 1
                ;;
            excluded)
                _lbr_write_state none none 0 blocked skipped "$_lbr_stage" not-applicable \
                    "provider-excluded:$PROVIDER_REASON" || return 1
                _lbr_log_mount_summary skipped "$_lbr_stage" "provider-excluded:$PROVIDER_REASON"
                return 0
                ;;
            unresolved)
                _lbr_route_error="provider-unavailable:$PROVIDER_REASON"
                if [ "${ROOT_MANAGER:-}" = FinaSU ]; then
                    # Only an early boot mutation: hide this module's stale
                    # publication, never unload or rerun the manager provider.
                    _lbr_set_self_skip || _lbr_route_error=provider-exclusion-failed
                fi
                _lbr_try_auto_self_fallback "$_lbr_route_error"
                _lbr_fallback_rc=$?
                [ "$_lbr_fallback_rc" -eq 2 ] || return "$_lbr_fallback_rc"
                _lbr_write_state external none 0 unavailable not-run "$_lbr_stage" failed "$_lbr_route_error"
                _lbr_log_mount_summary failed "$_lbr_stage" "$_lbr_route_error"
                return 1
                ;;
            none)
                if ! _lbr_restore_default_provider_payload; then
                    _lbr_write_state none none 0 not-run not-run "$_lbr_stage" failed provider-default-payload-cleanup-failed
                    _lbr_log_mount_summary failed "$_lbr_stage" provider-default-payload-cleanup-failed
                    return 1
                fi
                _lbr_write_state none none 0 not-run not-run "$_lbr_stage" not-applicable no-custom-font-selected
                _lbr_log '[挂载说明] 当前选择系统默认字体；未执行自定义字体挂载，字体路由验证不适用'
                _lbr_log_mount_summary not-applicable "$_lbr_stage" no-custom-font-selected
                return 0
                ;;
            *)
                _lbr_write_state unresolved none 0 unavailable not-run "$_lbr_stage" failed "provider-selection-invalid:$PROVIDER_REASON"
                return 1
                ;;
        esac
    fi

    case "$_lbr_selected" in
        external)
            [ "$_lbr_stage" != post-fs-data ] || return 0
            if [ "${ROOT_MANAGER:-}" = FinaSU ]; then
                # Refresh actual provider after the manager scan: native VFS
                # may have fallen back to Folk Mount or yielded to a metamodule.
                # This reads records only; no provider rerun, reload or unload.
                _lbr_detect || return 1
                if [ "$PROVIDER_STATE" != available ]; then
                    _lbr_write_state external none 0 unavailable not-run "$_lbr_stage" failed "provider-unavailable:$PROVIDER_REASON"
                    _lbr_log_mount_summary failed "$_lbr_stage" "provider-unavailable:$PROVIDER_REASON"
                    return 1
                fi
                # The Universal verifier consumes this receipt too. Commit the
                # manager's actual backend before it checks VFS vs mountinfo;
                # this is still pending, never a success before route proof.
                _lbr_write_state external none 0 prepared not-run "$_lbr_stage" pending provider-runtime-verifying || return 1
            fi
            if [ "$PROVIDER_ID" = nomount ]; then
                _lbr_nomount_runtime_ready
                _lbr_nm_ready_rc=$?
                if [ "$_lbr_nm_ready_rc" -eq 2 ]; then
                    _lbr_write_state external none "$_lbr_fallback" prepared not-run "$_lbr_stage" pending "$PROVIDER_REASON"
                    _lbr_log_mount_summary pending "$_lbr_stage" "$PROVIDER_REASON"
                    return 0
                elif [ "$_lbr_nm_ready_rc" -ne 0 ]; then
                    _lbr_route_error="provider-unavailable:$PROVIDER_REASON"
                    _lbr_try_auto_self_fallback "$_lbr_route_error"
                    _lbr_fallback_rc=$?
                    [ "$_lbr_fallback_rc" -eq 2 ] || return "$_lbr_fallback_rc"
                    _lbr_write_state external none 0 unavailable not-run "$_lbr_stage" failed "$_lbr_route_error"
                    _lbr_log_mount_summary failed "$_lbr_stage" "$_lbr_route_error"
                    return 1
                fi
            elif [ "$PROVIDER_STATE" != available ]; then
                # Refresh read-only evidence after the metamodule hook. Never
                # publish late, inject a private mount or change user preference.
                _lbr_detect || :
                if [ "$PROVIDER_STATE" != available ]; then
                    if [ -z "${META_ACTIVE_DIR:-}" ] || [ "${META_ENABLED:-0}" != 1 ]; then
                        _lbr_route_error="provider-unavailable:$PROVIDER_REASON"
                        _lbr_try_auto_self_fallback "$_lbr_route_error"
                        _lbr_fallback_rc=$?
                        [ "$_lbr_fallback_rc" -eq 2 ] || return "$_lbr_fallback_rc"
                        _lbr_write_state external none 0 unavailable not-run "$_lbr_stage" failed "$_lbr_route_error"
                        _lbr_log_mount_summary failed "$_lbr_stage" "$_lbr_route_error"
                        return 1
                    fi
                    PROVIDER_ID="${META_ENGINE:-unknown}"
                fi
            fi
            _lbr_receipt_sha=$(_lbr_value "$PROVIDER_CONTENT_ROOT/.ziyu-state/provider-published.conf" manifest_sha256)
            _lbr_manifest_sha=$(sha256sum "$MODDIR/config/font-payload-manifest.conf" 2>/dev/null | awk '{print $1}')
            if [ -n "$_lbr_receipt_sha" ] && [ "$_lbr_receipt_sha" != "$_lbr_manifest_sha" ]; then
                _lbr_route_error=provider-published-payload-invalid
                _lbr_try_auto_self_fallback "$_lbr_route_error"
                _lbr_fallback_rc=$?
                [ "$_lbr_fallback_rc" -eq 2 ] || return "$_lbr_fallback_rc"
                _lbr_write_state external none 0 failed not-run "$_lbr_stage" failed "$_lbr_route_error"
                _lbr_log_mount_summary failed "$_lbr_stage" "$_lbr_route_error"
                return 1
            fi
            if _lbr_service_verification_current external; then
                _lbr_log '[Final Verify] 同启动已通过外部提供者验证且负载清单未变化，跳过重复核验'
                return 0
            fi
            if _lbr_verify_font_route external; then
                _lbr_external_self_result=$ZIYU_BACKEND_SELF_RESULT
                _lbr_write_state external external "$_lbr_fallback" passed "${_lbr_external_self_result:-not-run}" "$_lbr_stage" "$FONT_ROUTE_VERIFY_RESULT" none
                _lbr_log_mount_summary success "$_lbr_stage" none
                # The provider owns the routes now; retire this module's own
                # older self-mount journal and mirror instead of reporting it.
                if type ziyu_self_stale_assets_cleanup >/dev/null 2>&1; then
                    ziyu_self_stale_assets_cleanup || \
                        _lbr_log '旧自挂载账本清理未完成；保留工作目录等待下次启动'
                fi
                return 0
            fi
            _lbr_route_error=external-route-verification-failed
            # The PID 1 verifier already checks the canonical bytes and hashes
            # the visible route. Read the published copy again only on failure.
            if ! ziyu_provider_payload_verify "$MODDIR" "$PROVIDER_CONTENT_ROOT" "$PROVIDER_LAYOUT"; then
                _lbr_route_error=provider-published-payload-invalid
            elif [ "$PROVIDER_ID" = nomount ] && [ "$_lbr_stage" = post-mount ]; then
                # A live API does not prove the font rule batch is complete.
                # Recheck once at service before choosing another backend.
                _lbr_write_state external none "$_lbr_fallback" prepared not-run "$_lbr_stage" pending nomount-route-awaiting-service
                _lbr_log_mount_summary pending "$_lbr_stage" nomount-route-awaiting-service
                return 0
            elif [ "$PROVIDER_ID" = mountify ] && [ -f "$MODDIR/common/mount_provider_reload.sh" ]; then
                . "$MODDIR/common/mount_provider_reload.sh"
                if ! ziyu_provider_reload_check "$MODDIR" request; then
                    _lbr_route_error="$_lbr_route_error:${PROVIDER_RELOAD_REASON:-unknown}"
                    _lbr_log "[挂载原因] ${PROVIDER_RELOAD_MESSAGE:-Mountify 字体路径验证失败}"
                fi
            fi
            _lbr_try_auto_self_fallback "$_lbr_route_error"
            _lbr_fallback_rc=$?
            [ "$_lbr_fallback_rc" -eq 2 ] || return "$_lbr_fallback_rc"
            _lbr_write_state external none 0 failed not-run "$_lbr_stage" failed "$_lbr_route_error"
            _lbr_log_mount_summary failed "$_lbr_stage" "$_lbr_route_error"
            return 1
            ;;
        manager)
            [ "$_lbr_stage" = post-fs-data ] || {
                ziyu_manager_backend_verify "$MODDIR"
                _lbr_mgr_verify_rc=$?
                case "$_lbr_mgr_verify_rc" in
                    0)
                        _lbr_write_state manager manager 0 passed not-run "$_lbr_stage" passed none
                        _lbr_log_mount_summary success "$_lbr_stage" none
                        return 0
                        ;;
                    2)
                        _lbr_write_state manager none 0 prepared not-run "$_lbr_stage" pending manager-mount-awaiting-verification
                        _lbr_log_mount_summary pending "$_lbr_stage" manager-mount-awaiting-verification
                        return 0
                        ;;
                esac
                _lbr_write_state manager none 0 failed not-run "$_lbr_stage" failed "${ZIYU_MANAGER_VERIFY_REASON:-manager-route-verification-failed}"
                _lbr_log_mount_summary failed "$_lbr_stage" "${ZIYU_MANAGER_VERIFY_REASON:-manager-route-verification-failed}"
                return 1
            }
            return 0
            ;;
        self)
            # Record real capability even when the user selected self-mount;
            # this read-only refresh never changes their chosen mode.
            [ "$_lbr_stage" = post-fs-data ] || _lbr_nomount_runtime_ready || :
            [ "$ZIYU_BACKEND_SELF_RESULT" != failed ] || return 1
            # Automatic self choices retain the service-stage recovery window.
            if [ "$_lbr_stage" = service ] && [ "$ZIYU_BACKEND_ACTIVE_BACKEND" = self ]; then
                if _lbr_service_verification_current self; then
                    _lbr_log '[Final Verify] 同启动已通过自挂载验证且负载清单未变化，跳过重复核验'
                    return 0
                fi
                if _lbr_verify_font_route self; then
                    _lbr_write_state self self "$_lbr_fallback" not-selected passed service "$FONT_ROUTE_VERIFY_RESULT" none
                    _lbr_log_mount_summary success service none
                    return 0
                fi
                if [ "$_lbr_preference" = auto ] && [ ! -e "$MODDIR/config/font-live.conf" ] && [ "$_lbr_fallback_service_retry" != 1 ] && \
                   _lbr_rollback_self_attempt; then
                    _lbr_self_backend_active=none
                    _lbr_fallback_service_retry=1
                    _lbr_fallback=1
                    _lbr_fallback_reason="${_lbr_fallback_reason}:service-route-retry"
                    _lbr_write_state self none 1 not-selected pending service pending \
                        "self-fallback-retry:$_lbr_fallback_reason" || return 1
                    _lbr_run_self service
                    return $?
                fi
                _lbr_error=font-route-verification-failed
                _lbr_failed_active=none
                if _lbr_rollback_self_attempt; then
                    _lbr_self_backend_active=none
                else
                    _lbr_failed_active=self
                    _lbr_error='font-route-verification-failed;rollback-failed'
                fi
                _lbr_write_state self "$_lbr_failed_active" "$_lbr_fallback" not-selected failed service failed "$_lbr_error"
                _lbr_log_mount_summary failed service "$_lbr_error"
                return 1
            fi
            if [ "$_lbr_stage" = service ] && [ "$_lbr_preference" = auto ] && \
               [ "$ZIYU_BACKEND_ACTIVE_BACKEND" != self ]; then
                _lbr_run_self service
                return $?
            fi
            [ "$_lbr_stage" = "$(_lbr_stage_for_root "$ROOT_MANAGER")" ] || return 0
            if [ "$ZIYU_BACKEND_ACTIVE_BACKEND" = self ] && \
               [ "$ZIYU_BACKEND_VERIFICATION" = passed ]; then
                return 0
            fi
            _lbr_run_self "$_lbr_stage"
            ;;
        *) return 0 ;;
    esac
}

ziyu_backend_load_dependencies || { return 1 2>/dev/null || exit 1; }
if [ "${0##*/}" = mount_backend_runtime.sh ]; then
    case "${1:-hook}" in
        hook) ziyu_mount_backend_hook "${2:-post-fs-data}" ;;
        detect) _lbr_detect; printf 'ROOT_MANAGER=%s\nPROVIDER_STATE=%s\nPROVIDER_ID=%s\nPROVIDER_LAYOUT=%s\nMETA_ENGINE=%s\n' "$ROOT_MANAGER" "$PROVIDER_STATE" "$PROVIDER_ID" "$PROVIDER_LAYOUT" "$META_ENGINE" ;;
        status) cat "$_lbr_state" 2>/dev/null ;;
        *) printf 'usage: %s {hook STAGE|detect|status}\n' "$0" >&2; exit 2 ;;
    esac
fi
