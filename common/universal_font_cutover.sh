#!/system/bin/sh
# Phase 9 controlled production cutover controller.
# Official single-font switches try Universal first and fall back to the existing
# production switcher without ever rewriting the current boot's live payload.
set +e
. "${MODPATH:-${MODULE_DIR:-${MODDIR:-/data/adb/modules/ziyu}}}/common/legacy_identity.sh"

MODDIR="${MODDIR:-${MODULE_DIR:-/data/adb/modules/ziyu}}"
MODULE_DIR="$MODDIR"
CONFIG_DIR="${CONFIG_DIR:-$MODDIR/config}"
[ ! -f "${MODDIR:-${MODULE_DIR:-/data/adb/modules/ziyu}}/common/user_storage.sh" ] || {
    . "${MODDIR:-${MODULE_DIR:-/data/adb/modules/ziyu}}/common/user_storage.sh"
    ziyu_user_storage_environment "${MODDIR:-${MODULE_DIR:-/data/adb/modules/ziyu}}"
}
PUBLIC_DIR="${ZIYU_PUBLIC_DIR:-/sdcard/ziyu}"
LEGACY_SWITCH="$MODDIR/common/legacy_v14_4/font_switch_safe.sh"
DEPLOYMENT="$MODDIR/common/universal_font_deployment.sh"
PLAN_BRIDGE="$MODDIR/common/universal_font_plan.sh"
ROUTE_BRIDGE="$MODDIR/common/minimal_xml_router.sh"
COMPILER_BRIDGE="$MODDIR/common/universal_font_compiler.sh"
GATE="$MODDIR/common/universal_font_cutover_gate.py"
DEPLOYER="$MODDIR/common/universal_font_deployment.py"
ACTIVATED_CONF="$CONFIG_DIR/universal-font-activated.conf"
VERIFY_CONF="$CONFIG_DIR/universal-font-runtime-verification.conf"
ROLLBACK_STATE="$CONFIG_DIR/universal-font-rollback.conf"
PYROOT="$MODDIR/common/python"
PYBIN="$PYROOT/bin/ziyu-python"
CUTOVER_STATE="$CONFIG_DIR/universal-font-cutover.conf"
LOG_FILE="$MODDIR/logs/fontswitch.log"
PROGRESS_FILE="${ZIYU_SWITCH_PROGRESS_FILE:-}"

_uc_log() {
    mkdir -p "$MODDIR/logs" 2>/dev/null || true
    printf '[%s] [CUTOVER] %s\n' "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo unknown)" "$*" >> "$LOG_FILE" 2>/dev/null || true
}

_uc_progress() {
    _ucp_percent="$1"; shift
    [ -n "$PROGRESS_FILE" ] || return 0
    {
        printf 'percent=%s\n' "$_ucp_percent"
        printf 'message=%s\n' "$*"
    } > "$PROGRESS_FILE.tmp.$$" 2>/dev/null && mv -f "$PROGRESS_FILE.tmp.$$" "$PROGRESS_FILE" 2>/dev/null || true
}

_uc_python() {
    if [ -n "${ZIYU_PYTHON:-}" ]; then
        "$ZIYU_PYTHON" "$@"
        return $?
    fi
    [ -x "$PYBIN" ] || return 127
    PYTHONHOME="$PYROOT" \
    PYTHONPATH="$MODDIR/common:$PYROOT/lib/python3.14:$PYROOT/lib/python3.14/site-packages" \
    LD_LIBRARY_PATH="$PYROOT/lib:$PYROOT/lib/python3.14/lib-dynload${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}" \
        "$PYBIN" "$@"
}

_uc_value() {
    sed -n "s/^${2}=//p" "$1" 2>/dev/null | head -n1 | tr -d '\r\n'
}

_uc_script_mode() (
    # Resolve the same library family naming convention in an isolated shell;
    # never change the cutover controller's variables by sourcing legacy helpers.
    . "$MODDIR/common/util_functions.sh" || return 1
    for _ucsm_file in "$PUBLIC_DIR/fonts"/*.ttf "$PUBLIC_DIR/fonts"/*.otf "$PUBLIC_DIR/fonts"/*.ttc \
                        "$PUBLIC_DIR/fonts"/*.TTF "$PUBLIC_DIR/fonts"/*.OTF "$PUBLIC_DIR/fonts"/*.TTC; do
        [ -f "$_ucsm_file" ] || continue
        [ "$(detect_font_family "${_ucsm_file##*/}")" = "$1" ] || continue
        _uc_python "$MODDIR/common/font_script_support.py" plan "$_ucsm_file"
        return $?
    done
    return 1
)

_uc_json_identity() {
    _ucj_manifest="$1"
    _uc_python - "$_ucj_manifest" <<'PY'
import json,sys
p=json.load(open(sys.argv[1],encoding='utf-8'))
print(p.get('deploymentId',''))
print(p.get('payloadDigest',''))
PY
}


_uc_write_state() {
    _ucs_state="$1"; _ucs_font="$2"; _ucs_decision="$3"; _ucs_reason="$4"
    mkdir -p "$CONFIG_DIR" 2>/dev/null || true
    {
        printf 'state=%s\n' "$_ucs_state"
        printf 'font=%s\n' "$_ucs_font"
        printf 'decision=%s\n' "$_ucs_decision"
        printf 'reason=%s\n' "$_ucs_reason"
        printf 'time=%s\n' "$(date +%s 2>/dev/null || echo 0)"
    } > "$CUTOVER_STATE.tmp.$$" 2>/dev/null && mv -f "$CUTOVER_STATE.tmp.$$" "$CUTOVER_STATE" 2>/dev/null || true
    chmod 0644 "$CUTOVER_STATE" 2>/dev/null || true
}

_uc_recover_pending() (
    [ -f "$MODDIR/common/font_switch_lock.sh" ] &&
        [ -f "$MODDIR/common/font_next_transaction.sh" ] || return 1
    . "$MODDIR/common/font_switch_lock.sh"
    . "$MODDIR/common/font_next_transaction.sh"
    ziyu_font_lock_acquire "$MODDIR/.font_switch.lock" "$$" || return $?
    trap 'ziyu_font_lock_release "$MODDIR/.font_switch.lock" "$$" >/dev/null 2>&1' EXIT
    ziyu_next_transaction_recover "$MODDIR"
)

_uc_rom_kind() {
    for _ucr_file in "$CONFIG_DIR/device_font_inventory.json" "$CONFIG_DIR/device_font_topology.json"; do
        [ -s "$_ucr_file" ] || continue
        _ucr_val=$(sed -n 's/.*"romKind"[[:space:]]*:[[:space:]]*"\([A-Za-z0-9_-]*\)".*/\1/p' "$_ucr_file" 2>/dev/null | head -n1 | tr '[:upper:]' '[:lower:]')
        if [ -n "$_ucr_val" ]; then
            printf '%s\n' "$_ucr_val"
            return 0
        fi
    done
    printf 'generic\n'
}

_uc_legacy() {
    _ucl_font="$1"; _ucl_reason="$2"
    _ucl_warning=''
    _ucl_direct=false
    case "$_ucl_reason" in
        default-font|composite-runtime|composite-family|physical-continuous-switch|font-clipping-compatibility|scoped-script-font|color-text-font|oem-physical-safe-preferred)
            _ucl_direct=true
            _uc_log "INFO compatibility path selected font=$_ucl_font reason=$_ucl_reason"
            ;;
        *)
            case "$_ucl_reason" in
                source-style-compatibility)
                    _ucl_warning='已兼容处理：超出范围的粗细使用字体支持的边界值，部分斜体效果可能不同。'
                    ;;
                static-weight-compatibility)
                    _ucl_warning='已兼容处理：这款字体缺少部分粗细，应用后部分字重可能相同。'
                    ;;
                *) _ucl_warning='通用引擎本次未通过准备检查，已切换到兼容引擎处理。请以最终任务结果为准。' ;;
            esac
            _uc_log "WARN universal path not ready; continuing with compatibility path font=$_ucl_font reason=$_ucl_reason"
            ;;
    esac
    # This task-owned sidecar survives later stage messages, so a fast fallback
    # is still reported by the final task receipt and not missed by App polling.
    if [ -n "$PROGRESS_FILE" ]; then
        _ucl_warning_code=''
        [ -z "$_ucl_warning" ] || _ucl_warning_code=compatibility-engine
        {
            printf 'engine=compatibility\n'
            printf 'warningCode=%s\n' "$_ucl_warning_code"
            printf 'warningMessage=%s\n' "$_ucl_warning"
        } > "$PROGRESS_FILE.warning.tmp.$$" &&
            mv -f "$PROGRESS_FILE.warning.tmp.$$" "$PROGRESS_FILE.warning" || true
    fi
    _uc_write_state fallback "$_ucl_font" legacy "$_ucl_reason"
    if [ "$_ucl_direct" = true ]; then
        _uc_progress 12 "正在启动字体处理引擎"
    else
        _uc_progress 25 "已切换兼容引擎，正在继续处理字体"
    fi

    # The physical publisher snapshots and supersedes queued selections only on commit.
    [ -f "$LEGACY_SWITCH" ] || {
        _uc_write_state failed "$_ucl_font" legacy compatibility-core-missing
        _uc_log "ERROR compatibility path unavailable font=$_ucl_font missing=legacy-switcher"
        printf '{"status":"error","message":"缺少兼容字体切换核心"}\n'
        return 1
    }
    _ucl_output=$(MODDIR="$MODDIR" MODULE_DIR="$MODDIR" ZIYU_PUBLIC_DIR="$PUBLIC_DIR" \
        sh "$LEGACY_SWITCH" action switch "$_ucl_font" 2>&1)
    _ucl_rc=$?
    [ -n "$_ucl_output" ] && printf '%s\n' "$_ucl_output"
    if [ "$_ucl_rc" -eq 0 ]; then
        if printf '%s' "$_ucl_output" | grep -q '"liveApplied":true'; then
            _uc_write_state fallback "$_ucl_font" legacy compatibility-path-live-mounted
            _uc_log "INFO compatibility path live mounted font=$_ucl_font reboot-required=false ui-cache-refresh=not-guaranteed"
        else
            _uc_write_state fallback "$_ucl_font" legacy compatibility-path-prepared
            _uc_log "INFO compatibility path prepared font=$_ucl_font reboot-required=true"
        fi
        return 0
    fi
    _uc_write_state failed "$_ucl_font" legacy "compatibility-path-failed-rc-$_ucl_rc"
    _uc_log "ERROR compatibility path failed font=$_ucl_font rc=$_ucl_rc output=$(printf '%s' "$_ucl_output" | tail -c 600)"
    return "$_ucl_rc"
}

_uc_precondition() {
    [ -s "$CONFIG_DIR/device_font_topology.json" ] || return 1
    [ -s "$CONFIG_DIR/device_font_roles.json" ] || return 1
    [ -f "$DEPLOYMENT" ] || return 1
    [ -f "$GATE" ] || return 1
    [ -f "$PLAN_BRIDGE" ] || return 1
    [ -f "$ROUTE_BRIDGE" ] || return 1
    [ -f "$COMPILER_BRIDGE" ] || return 1
    return 0
}

_uc_paths() {
    _ucx_font="$1"
    UC_PLAN=$(MODDIR="$MODDIR" CONFIG_DIR="$CONFIG_DIR" sh "$PLAN_BRIDGE" path "$_ucx_font") || return 1
    UC_ROUTE=$(MODDIR="$MODDIR" CONFIG_DIR="$CONFIG_DIR" sh "$ROUTE_BRIDGE" path "$_ucx_font") || return 1
    UC_ARTIFACTS=$(MODDIR="$MODDIR" CONFIG_DIR="$CONFIG_DIR" sh "$COMPILER_BRIDGE" manifest "$_ucx_font") || return 1
    UC_DEPLOYMENT=$(MODDIR="$MODDIR" CONFIG_DIR="$CONFIG_DIR" sh "$DEPLOYMENT" manifest "$_ucx_font") || return 1
    UC_PAYLOAD=$(MODDIR="$MODDIR" CONFIG_DIR="$CONFIG_DIR" sh "$DEPLOYMENT" payload "$_ucx_font") || return 1
    [ -s "$UC_PLAN" ] && [ -s "$UC_ROUTE" ] && [ -s "$UC_ARTIFACTS" ] && [ -s "$UC_DEPLOYMENT" ] && [ -d "$UC_PAYLOAD" ]
}


# 用户字体族是否包含彩色字体（支持单文件与多字重族命名；应用时保留彩色表并跳过防裁切）。
_uc_source_is_color() (
    _ucsc_font="$1"
    [ -f "$MODDIR/common/font_check.sh" ] || exit 1
    [ -f "$MODDIR/common/util_functions.sh" ] && . "$MODDIR/common/util_functions.sh" 2>/dev/null
    . "$MODDIR/common/font_check.sh" 2>/dev/null || exit 1
    for _ucsc_ext in ttf otf ttc TTF OTF TTC; do
        _ucsc_candidate="$PUBLIC_DIR/fonts/$_ucsc_font.$_ucsc_ext"
        [ -f "$_ucsc_candidate" ] || continue
        if font_validate "$_ucsc_candidate" >/dev/null 2>&1 && [ "${FONT_CHECK_COLOR:-false}" = true ]; then
            exit 0
        fi
    done
    if type detect_font_family >/dev/null 2>&1; then
        for _ucsc_candidate in "$PUBLIC_DIR/fonts"/*.ttf "$PUBLIC_DIR/fonts"/*.otf "$PUBLIC_DIR/fonts"/*.ttc \
                               "$PUBLIC_DIR/fonts"/*.TTF "$PUBLIC_DIR/fonts"/*.OTF "$PUBLIC_DIR/fonts"/*.TTC; do
            [ -f "$_ucsc_candidate" ] || continue
            [ "$(detect_font_family "${_ucsc_candidate##*/}")" = "$_ucsc_font" ] || continue
            if font_validate "$_ucsc_candidate" >/dev/null 2>&1 && [ "${FONT_CHECK_COLOR:-false}" = true ]; then
                exit 0
            fi
        done
    fi
    exit 1
)

_uc_switch() {
    _uc_font="$1"
    [ -n "$_uc_font" ] || { printf '{"status":"error","message":"未指定字体"}\n'; return 1; }
    if [ "$_uc_font" != default ] && { [ -e "$CONFIG_DIR/font-slot-overrides.json" ] || [ -L "$CONFIG_DIR/font-slot-overrides.json" ]; }; then
        ZIYU_SLOT_RULES_DIGEST=$(MODDIR="$MODDIR" sh "$MODDIR/common/font_slot_overrides.sh" identity)
        _uc_rules_rc=$?
        if [ "$_uc_rules_rc" -ne 0 ]; then printf '%s\n' "$ZIYU_SLOT_RULES_DIGEST"; return 1; fi
        export ZIYU_SLOT_RULES_DIGEST
    else
        ZIYU_SLOT_RULES_DIGEST=86ffabcf8a7873705ed73ff058cabc0f4c5bac2e8d82ce0b6f33bc059d47d226
        export ZIYU_SLOT_RULES_DIGEST
    fi
    if [ -f "$MODDIR/common/boot_ota_guard.sh" ]; then
        MODDIR="$MODDIR" MODULE_DIR="$MODDIR" sh "$MODDIR/common/boot_ota_guard.sh" \
            allow-apply "$MODDIR" "$_uc_font" >> "$LOG_FILE" 2>&1
        _uc_guard_rc=$?
        if [ "$_uc_guard_rc" -ne 0 ]; then
            case "$_uc_guard_rc" in
                20) printf '{"status":"error","message":"开机保护已启用，当前仅允许恢复系统默认字体；请到设置 → 开机保护检查并解除保护"}\n' ;;
                21) printf '{"status":"error","message":"系统字体基准尚未核验；请到设置 → 开机保护完成原厂字体扫描后再应用"}\n' ;;
                *) printf '{"status":"error","message":"无法核对开机保护状态，请检查日志；本次没有提交字体负载"}\n' ;;
            esac
            return 1
        fi
    fi
    _uc_log "switch runtime version=$(_uc_value "$MODDIR/module.prop" version) boot=$(cat /proc/sys/kernel/random/boot_id) font=$_uc_font"
    if ! _uc_recover_pending; then
        printf '{"status":"error","message":"上一字体提交尚未恢复或仍在运行，请稍后重试并导出日志"}\n'
        return 1
    fi
    # A new explicit user choice supersedes any previously staged automatic rollback.
    rm -f "$ROLLBACK_STATE" 2>/dev/null || true

    # System default and composite temporary families stay on the proven legacy
    # production path during controlled rollout.
    if [ "$_uc_font" = default ]; then
        _uc_legacy "$_uc_font" default-font
        return $?
    fi
    ZIYU_FONT_CLIP_ENABLED=$(sh "$MODDIR/common/font_clipping_compat.sh" mode "$_uc_font") || {
        printf '{"status":"error","message":"无法读取本字体防裁切设置，本次未提交负载"}\n'
        return 1
    }
    export ZIYU_FONT_CLIP_ENABLED
    ZIYU_PRESERVE_LINE_METRICS=0
    if [ -f "$MODDIR/config/tools/preserve-line-metrics.conf" ] && [ ! -L "$MODDIR/config/tools/preserve-line-metrics.conf" ]; then
        _uc_plm=$(sed -n 's/^enabled=//p' "$MODDIR/config/tools/preserve-line-metrics.conf" 2>/dev/null | head -n1 | tr -d ' \r')
        [ "$_uc_plm" = 1 ] && ZIYU_PRESERVE_LINE_METRICS=1
    fi
    export ZIYU_PRESERVE_LINE_METRICS
    _uc_is_color=false
    if _uc_source_is_color "$_uc_font"; then
        _uc_is_color=true
    fi
    if [ "$ZIYU_FONT_CLIP_ENABLED" = 1 ]; then
        if [ "$_uc_is_color" = true ]; then
            # 彩色字形无法按轮廓做防裁切；跳过防裁切继续应用，而不是让任务失败。
            export ZIYU_FONT_CLIP_FORCE_OFF=1
            export ZIYU_FONT_CLIP_ENABLED=0
            _uc_log "INFO clipping skipped color font=$_uc_font"
        else
            # The checked physical publisher preserves OEM line metrics while it
            # fits donor outlines. Do not return success from an unaffected path.
            _uc_legacy "$_uc_font" font-clipping-compatibility
            return $?
        fi
    fi
    if [ -n "${ZIYU_REAL_MODDIR:-}" ]; then
        _uc_legacy "$_uc_font" composite-runtime
        return $?
    fi
    case "$_uc_font" in
        mix|ZiyuAutoMix|ZiyuMix*) _uc_legacy "$_uc_font" composite-family; return $? ;;
    esac
    if [ "$_uc_is_color" = true ]; then
        # Color text fonts preserve COLR/CPAL/SVG raw bytes on the physical path.
        _uc_legacy "$_uc_font" color-text-font
        return $?
    fi

    # Keep the established physical engine for A -> B and queued B -> C.
    # Its stock slot templates are persistent; rebuilding Universal from an
    # actively overlaid font view is unnecessary and can exceed the task budget.
    if { [ "$(_uc_value "$CONFIG_DIR/font_runtime_legacy_v14_4.conf" enabled)" = true ] &&
         [ "$(_uc_value "$CONFIG_DIR/font-payload-schema.conf" schema)" = legacy-physical-safe-v1 ]; } ||
       { [ "$(_uc_value "$CONFIG_DIR/font-payload-next.conf" state)" = prepared ] &&
         [ ! -s "$CONFIG_DIR/universal-font-next.conf" ]; }; then
        _uc_legacy "$_uc_font" physical-continuous-switch
        return $?
    fi

    # ColorOS/OriginOS/HyperOS ship OEM XML routes (e.g. wght=1000 / italic) that
    # reject ordinary CJK fonts in Universal and already run full physical-safe-v1
    # (HarfBuzz native instancing, native-cff-v1 TTC, slot coverage, unchanged XML).
    if [ "${ZIYU_FORCE_UNIVERSAL:-0}" != 1 ]; then
        case "$(_uc_rom_kind)" in
            coloros|originos|hyperos)
                _uc_legacy "$_uc_font" oem-physical-safe-preferred
                return $?
                ;;
        esac
    fi

    if ! _uc_precondition; then
        _uc_legacy "$_uc_font" universal-precondition-missing
        return $?
    fi

    # Japanese/Korean subsets must enter the OEM-based scoped publisher before
    # any Universal whole-face mapper is prepared. It repeats the source checks.
    _uc_scope=$(_uc_script_mode "$_uc_font" 2>>"$LOG_FILE")
    if [ "$?" -ne 0 ] || [ "$_uc_scope" != global ]; then
        _uc_legacy "$_uc_font" scoped-script-font
        return $?
    fi

    _uc_write_state preparing "$_uc_font" universal preparing
    _uc_progress 8 "通用引擎正在分析设备字体拓扑"
    _uc_log "universal prepare start font=$_uc_font"
    _uc_prepare_budget="${ZIYU_UNIVERSAL_PREPARE_TIMEOUT_SECONDS:-90}"
    case "$_uc_prepare_budget" in ''|*[!0-9]*) _uc_prepare_budget=90 ;; esac
    [ "$_uc_prepare_budget" -ge 15 ] || _uc_prepare_budget=15
    [ "$_uc_prepare_budget" -le 120 ] || _uc_prepare_budget=120
    # The nested subreaper must finish descendant cleanup before fallback can
    # write anything. This prevents late compiler writers from escaping timeout.
    _uc_prepare_output=$(MODDIR="$MODDIR" MODULE_DIR="$MODDIR" CONFIG_DIR="$CONFIG_DIR" \
        ZIYU_PUBLIC_DIR="$PUBLIC_DIR" ZIYU_COMPILER_REQUIRE_DEPLOYABLE=1 \
        sh "$MODDIR/common/task_scope.sh" --timeout "$_uc_prepare_budget" \
        --task "${ZIYU_TASK_SCOPE_TASK:-direct}-universal" -- \
        sh "$DEPLOYMENT" prepare "$_uc_font" 2>&1)
    _uc_prepare_rc=$?
    _uc_log "universal prepare finished font=$_uc_font rc=$_uc_prepare_rc budget=${_uc_prepare_budget}s"
    _uc_compatibility_reason=''
    if [ "$_uc_prepare_rc" -eq 3 ] && printf '%s\n' "$_uc_prepare_output" | grep -Fq '"status":"compatibility-required"'; then
        for _uc_expected_reason in static-weight-compatibility source-style-compatibility; do
            if printf '%s\n' "$_uc_prepare_output" | grep -Fq "\"reason\":\"$_uc_expected_reason\""; then
                _uc_compatibility_reason="$_uc_expected_reason"
                break
            fi
        done
    fi
    if [ -n "$_uc_compatibility_reason" ]; then
        # rc=3 is a clean, expected capability fallback. Keep its raw receipt and
        # task cleanup as detail; _uc_legacy records the one user-facing warning.
        # Timeouts, unknown failures and unconfirmed cleanup retain their handling.
        printf '%s\n' "$_uc_prepare_output" | tail -c 12000 | sed 's/^/[INFO] [UNIVERSAL-COMPATIBILITY] /' >> "$LOG_FILE" 2>/dev/null || true
        _uc_legacy "$_uc_font" "$_uc_compatibility_reason"
        return $?
    fi
    case "$_uc_prepare_rc" in
        0|125|129|130|143)
            printf '%s\n' "$_uc_prepare_output" | tail -c 12000 >> "$LOG_FILE" 2>/dev/null || true
            ;;
        *)
            # Retain raw detail inside warning records for a recoverable attempt.
            # Unconfirmed cleanup and final compatibility failures stay errors.
            printf '%s\n' "$_uc_prepare_output" | tail -c 12000 | sed 's/^/[WARN] [UNIVERSAL-ATTEMPT] /' >> "$LOG_FILE" 2>/dev/null || true
            ;;
    esac
    case "$_uc_prepare_rc" in
        125|129|130|143)
            _uc_write_state failed "$_uc_font" universal "prepare-not-clean-rc-$_uc_prepare_rc"
            printf '{"status":"error","message":"通用字体任务取消或清理未确认，当前字体及待应用选择保持原样"}\n'
            return "$_uc_prepare_rc" ;;
    esac
    if [ "$_uc_prepare_rc" -ne 0 ]; then
        _uc_prepare_message=$(printf '%s\n' "$_uc_prepare_output" | sed -n 's/.*"message":"\(.*\)"}$/\1/p' | head -n1 | cut -c1-900)
        if [ "$_uc_prepare_rc" -eq 124 ]; then
            _uc_prepare_message="通用准备超过 ${_uc_prepare_budget} 秒，子进程已回收，转兼容路径"
        fi
        [ -n "$_uc_prepare_message" ] || _uc_prepare_message='未返回详细原因，请查看 Artifact 日志'
        _uc_log "WARN universal prepare not ready font=$_uc_font rc=$_uc_prepare_rc detail=$_uc_prepare_message"
        _uc_legacy "$_uc_font" universal-prepare-not-ready
        return $?
    fi

    _uc_progress 72 "正在检查正式接管安全条件"
    if ! _uc_paths "$_uc_font"; then
        _uc_legacy "$_uc_font" universal-artifacts-missing
        return $?
    fi

    _uc_gate_output=$(_uc_python "$GATE" \
        --font-plan "$UC_PLAN" \
        --route-plan "$UC_ROUTE" \
        --artifact-manifest "$UC_ARTIFACTS" \
        --deployment "$UC_DEPLOYMENT" \
        --payload-root "$UC_PAYLOAD" 2>&1)
    _uc_gate_rc=$?
    if [ "$_uc_gate_rc" -ne 0 ] || ! printf '%s' "$_uc_gate_output" | grep -q '"eligible":true'; then
        _uc_log "WARN universal readiness decision font=$_uc_font rc=$_uc_gate_rc result=$_uc_gate_output"
        _uc_legacy "$_uc_font" universal-readiness-gate-rejected
        return $?
    fi
    _uc_log "INFO universal readiness decision font=$_uc_font rc=$_uc_gate_rc result=$_uc_gate_output"

    _uc_progress 88 "通用引擎验证通过，正在准备下一次启动"
    _uc_stage_output=$(MODDIR="$MODDIR" MODULE_DIR="$MODDIR" CONFIG_DIR="$CONFIG_DIR" \
        ZIYU_PUBLIC_DIR="$PUBLIC_DIR" sh "$DEPLOYMENT" stage-prepared "$_uc_font" 2>&1)
    _uc_stage_rc=$?
    if [ "$_uc_stage_rc" -ne 0 ] || ! printf '%s' "$_uc_stage_output" | grep -q '"status":"ok"'; then
        _uc_stage_message=$(printf '%s\n' "$_uc_stage_output" | sed -n 's/.*"message":"\(.*\)"}$/\1/p' | head -n1 | cut -c1-900)
        [ -n "$_uc_stage_message" ] || _uc_stage_message='未返回详细原因，请查看字体切换日志'
        _uc_log "WARN universal stage not ready font=$_uc_font rc=$_uc_stage_rc detail=$_uc_stage_message"
        _uc_legacy "$_uc_font" universal-stage-not-ready
        return $?
    fi

    if [ -f "$MODDIR/common/boot_ota_guard.sh" ]; then
        if ! MODDIR="$MODDIR" MODULE_DIR="$MODDIR" sh "$MODDIR/common/boot_ota_guard.sh" \
            record-apply "$MODDIR" "$_uc_font" >> "$LOG_FILE" 2>&1; then
            _uc_write_state failed "$_uc_font" universal guard-approval-failed
            printf '{"status":"error","message":"通用字体负载已生成，但开机保护未确认其身份；保护仍保持启用，请查看日志"}\n'
            return 1
        fi
    fi

    _uc_write_state staged "$_uc_font" universal ready-next-boot
    _uc_log "INFO universal path prepared font=$_uc_font reboot-required=true"
    _uc_progress 96 "通用字体负载已准备，完整重启后自动验收"
    printf '%s\n' "$_uc_stage_output"
    return 0
}

_uc_write_rollback_state() {
    _ucr_state="$1"; _ucr_target_font="$2"; _ucr_target_mode="$3"; _ucr_reason="$4"; _ucr_source="$5"
    {
        printf 'state=%s\n' "$_ucr_state"
        printf 'targetFont=%s\n' "$_ucr_target_font"
        printf 'targetMode=%s\n' "$_ucr_target_mode"
        printf 'reason=%s\n' "$_ucr_reason"
        printf 'source=%s\n' "$_ucr_source"
        printf 'time=%s\n' "$(date +%s 2>/dev/null || echo 0)"
    } > "$ROLLBACK_STATE.tmp.$$" 2>/dev/null && mv -f "$ROLLBACK_STATE.tmp.$$" "$ROLLBACK_STATE" 2>/dev/null || true
    chmod 0600 "$ROLLBACK_STATE" 2>/dev/null || true
}

_uc_copy_retired_to_next() {
    _ucr_source="$1"
    _ucr_stage="$MODDIR/.ziyu-payload-next.recovery.$$"
    _ucr_next="$MODDIR/.ziyu-payload-next"
    rm -rf "$_ucr_stage" 2>/dev/null || true
    mkdir -p "$_ucr_stage" 2>/dev/null || return 1
    cp -af "$_ucr_source/." "$_ucr_stage/" 2>/dev/null || {
        rm -rf "$_ucr_stage" 2>/dev/null || true
        return 1
    }
    rm -rf "$_ucr_next" 2>/dev/null || true
    mv "$_ucr_stage" "$_ucr_next" 2>/dev/null || {
        rm -rf "$_ucr_stage" 2>/dev/null || true
        return 1
    }
    return 0
}

_uc_prepare_empty_next() {
    _uce_stage="$MODDIR/.ziyu-payload-next.default.$$"
    _uce_next="$MODDIR/.ziyu-payload-next"
    rm -rf "$_uce_stage" 2>/dev/null || true
    mkdir -p "$_uce_stage" 2>/dev/null || return 1
    rm -rf "$_uce_next" 2>/dev/null || true
    mv "$_uce_stage" "$_uce_next" 2>/dev/null || {
        rm -rf "$_uce_stage" 2>/dev/null || true
        return 1
    }
    return 0
}

_uc_schedule_rollback() {
    _ucr_boot="${1:-}"
    [ -s "$VERIFY_CONF" ] || return 2
    [ "$(_uc_value "$VERIFY_CONF" grade)" = FAIL ] || return 2
    [ -s "$ACTIVATED_CONF" ] || return 2

    _ucr_verified_boot=$(_uc_value "$VERIFY_CONF" bootId)
    _ucr_activated_boot=$(_uc_value "$ACTIVATED_CONF" bootId)
    [ -n "$_ucr_boot" ] || _ucr_boot="$_ucr_verified_boot"
    [ -n "$_ucr_boot" ] && [ "$_ucr_verified_boot" = "$_ucr_boot" ] && [ "$_ucr_activated_boot" = "$_ucr_boot" ] || {
        _uc_write_rollback_state skipped '' '' boot-identity-mismatch ''
        return 2
    }

    _ucr_recovery=$(_uc_value "$ACTIVATED_CONF" recovery)
    if [ "$_ucr_recovery" = true ]; then
        _uc_write_rollback_state suppressed '' '' recovery-already-attempted ''
        _uc_log "rollback suppressed: current deployment is already a recovery activation"
        return 2
    fi

    # Never overwrite a newer user request created after boot.
    if [ -s "$CONFIG_DIR/universal-font-next.conf" ] || [ -s "$CONFIG_DIR/font-payload-next.conf" ] || [ -d "$MODDIR/.ziyu-payload-next" ]; then
        _uc_write_rollback_state deferred '' '' newer-next-boot-request-present ''
        _uc_log "rollback deferred because a newer next-boot request already exists"
        return 2
    fi

    _ucr_previous_font=$(_uc_value "$ACTIVATED_CONF" previousFont)
    _ucr_previous_mode=$(_uc_value "$ACTIVATED_CONF" previousMode)
    _ucr_previous_legacy=$(_uc_value "$ACTIVATED_CONF" previousLegacy)
    _ucr_current_font=$(_uc_value "$ACTIVATED_CONF" font)
    [ -n "$_ucr_previous_font" ] || _ucr_previous_font=default
    [ -n "$_ucr_previous_mode" ] || {
        if [ "$_ucr_previous_legacy" = true ]; then _ucr_previous_mode=legacy
        elif [ "$_ucr_previous_font" = default ]; then _ucr_previous_mode=default
        else _ucr_previous_mode=classic
        fi
    }
    if [ "$_ucr_previous_font" = default ]; then
        _ucr_previous_mode=default
        _ucr_previous_legacy=false
    fi

    _ucr_retired=$(_uc_value "$ACTIVATED_CONF" retired)
    if [ "$_ucr_previous_mode" = default ]; then
        # System default has no previous Ziyu payload by design. Stage an
        # empty next payload so next_boot_payload can retire the failed
        # Universal payload and return to pure ROM font routing.
        _uc_prepare_empty_next || {
            _uc_write_rollback_state failed default default default-payload-stage-failed ''
            return 1
        }
        _ucr_retired=''
    else
        case "$_ucr_retired" in
            "$MODDIR"/.ziyu-retired/universal-*) ;;
            *)
                _uc_write_rollback_state failed "$_ucr_previous_font" "$_ucr_previous_mode" retired-path-untrusted "$_ucr_retired"
                return 1
                ;;
        esac
        [ -d "$_ucr_retired" ] || {
            _uc_write_rollback_state failed "$_ucr_previous_font" "$_ucr_previous_mode" retired-payload-missing "$_ucr_retired"
            return 1
        }
    fi

    if [ "$_ucr_previous_mode" = universal ]; then
        _ucr_manifest="$(ziyu_legacy_path "$_ucr_retired/.ziyu-runtime/deployment/deployment.json")"
        [ -f "$DEPLOYER" ] && [ -s "$_ucr_manifest" ] || {
            _uc_write_rollback_state failed "$_ucr_previous_font" universal retired-universal-manifest-missing "$_ucr_retired"
            return 1
        }
        _uc_python "$DEPLOYER" --payload-root "$_ucr_retired" --validate-payload-only "$_ucr_manifest" >/dev/null 2>&1 || {
            _uc_write_rollback_state failed "$_ucr_previous_font" universal retired-universal-integrity-failed "$_ucr_retired"
            return 1
        }
        _ucr_identity=$(_uc_json_identity "$_ucr_manifest") || return 1
        _ucr_id=$(printf '%s\n' "$_ucr_identity" | sed -n '1p')
        _ucr_digest=$(printf '%s\n' "$_ucr_identity" | sed -n '2p')
        [ -n "$_ucr_id" ] && [ -n "$_ucr_digest" ] || return 1
        _uc_copy_retired_to_next "$_ucr_retired" || return 1
        rm -f "$CONFIG_DIR/font-payload-next.conf" 2>/dev/null || true
        {
            printf 'state=prepared\n'
            printf 'font=%s\n' "$_ucr_previous_font"
            printf 'deploymentId=%s\n' "$_ucr_id"
            printf 'payloadDigest=%s\n' "$_ucr_digest"
            printf 'previousFont=%s\n' "${_ucr_current_font:-default}"
            printf 'previousMode=universal\n'
            printf 'previousLegacy=false\n'
            printf 'recovery=true\n'
            printf 'time=%s\n' "$(date +%s 2>/dev/null || echo 0)"
        } > "$CONFIG_DIR/universal-font-next.conf.tmp.$$" 2>/dev/null && \
            mv -f "$CONFIG_DIR/universal-font-next.conf.tmp.$$" "$CONFIG_DIR/universal-font-next.conf" 2>/dev/null || {
                rm -f "$CONFIG_DIR/universal-font-next.conf" "$CONFIG_DIR/universal-font-next.conf.tmp.$$" 2>/dev/null || true
                rm -rf "$MODDIR/.ziyu-payload-next" 2>/dev/null || true
                _uc_write_rollback_state failed "$_ucr_previous_font" universal rollback-marker-write-failed "$_ucr_retired"
                return 1
            }
        chmod 0600 "$CONFIG_DIR/universal-font-next.conf" 2>/dev/null || true
    else
        if [ "$_ucr_previous_mode" != default ]; then
            _uc_copy_retired_to_next "$_ucr_retired" || return 1
        fi
        rm -f "$CONFIG_DIR/universal-font-next.conf" 2>/dev/null || true
        {
            printf 'state=prepared\n'
            printf 'font=%s\n' "$_ucr_previous_font"
            printf 'previousFont=%s\n' "${_ucr_current_font:-default}"
            printf 'previousLegacy=false\n'
            printf 'targetMode=%s\n' "$_ucr_previous_mode"
            printf 'recovery=true\n'
            printf 'time=%s\n' "$(date +%s 2>/dev/null || echo 0)"
        } > "$CONFIG_DIR/font-payload-next.conf.tmp.$$" 2>/dev/null && \
            mv -f "$CONFIG_DIR/font-payload-next.conf.tmp.$$" "$CONFIG_DIR/font-payload-next.conf" 2>/dev/null || {
                rm -f "$CONFIG_DIR/font-payload-next.conf" "$CONFIG_DIR/font-payload-next.conf.tmp.$$" 2>/dev/null || true
                rm -rf "$MODDIR/.ziyu-payload-next" 2>/dev/null || true
                _uc_write_rollback_state failed "$_ucr_previous_font" "$_ucr_previous_mode" rollback-marker-write-failed "$_ucr_retired"
                return 1
            }
        chmod 0644 "$CONFIG_DIR/font-payload-next.conf" 2>/dev/null || true
    fi

    {
        printf 'font=%s\n' "$_ucr_previous_font"
        printf 'reason=universal-runtime-verification-failed-rollback\n'
        printf 'targetMode=%s\n' "$_ucr_previous_mode"
        printf 'time=%s\n' "$(date +%s 2>/dev/null || echo 0)"
    } > "$CONFIG_DIR/text_reboot_required.conf.tmp.$$" 2>/dev/null && \
        mv -f "$CONFIG_DIR/text_reboot_required.conf.tmp.$$" "$CONFIG_DIR/text_reboot_required.conf" 2>/dev/null || {
            rm -f "$CONFIG_DIR/text_reboot_required.conf" "$CONFIG_DIR/text_reboot_required.conf.tmp.$$" \
                  "$CONFIG_DIR/universal-font-next.conf" "$CONFIG_DIR/font-payload-next.conf" 2>/dev/null || true
            rm -rf "$MODDIR/.ziyu-payload-next" 2>/dev/null || true
            _uc_write_rollback_state failed "$_ucr_previous_font" "$_ucr_previous_mode" reboot-marker-write-failed "$_ucr_retired"
            return 1
        }
    chmod 0644 "$CONFIG_DIR/text_reboot_required.conf" 2>/dev/null || true

    _uc_write_rollback_state staged "$_ucr_previous_font" "$_ucr_previous_mode" runtime-verification-failed "$_ucr_retired"
    _uc_write_state rollback-staged "${_ucr_current_font:-unknown}" rollback "$_ucr_previous_mode:$_ucr_previous_font"
    _uc_log "runtime FAIL rollback staged target=$_ucr_previous_font mode=$_ucr_previous_mode source=$_ucr_retired"
    printf '{"status":"ok","state":"rollback-staged","targetFont":"%s","targetMode":"%s"}\n' "$_ucr_previous_font" "$_ucr_previous_mode"
    return 0
}

case "${1:-switch}" in
    switch) _uc_switch "${2:-}" ;;
    rollback-from-fail) _uc_schedule_rollback "${2:-}" ;;
    status)
        if [ -s "$CUTOVER_STATE" ]; then cat "$CUTOVER_STATE"
        else printf 'state=idle\ndecision=none\n'
        fi
        ;;
    *) echo "Usage: $0 {switch|rollback-from-fail|status} [font-family|boot-id]" >&2; exit 2 ;;
esac
