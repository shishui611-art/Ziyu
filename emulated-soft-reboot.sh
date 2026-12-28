#!/system/bin/sh
# KernelSU runs this before its userspace soft reboot. The metamodule's hook
# runs first; release only our own self mounts and require a fresh backend choice.
set +e
MODDIR="${0%/*}"
MODULE_DIR="$MODDIR"
# This is a KernelSU stage hook, including manually requested soft reboots on
# persistent-root installations. Every such cycle must reset our boot choice.
mkdir -p "$MODDIR/config" "$MODDIR/logs" || exit 1
# KernelSU invokes this hook BEFORE stop. Never rename a payload or remove a
# NoMount rule while Android still holds its files. Resume after stop instead.
if [ "${ZIYU_KSU_POST_STOP_RELOAD:-0}" != 1 ]; then
    _boot=''
    IFS= read -r _boot < /proc/sys/kernel/random/boot_id || exit 1
    [ -n "$_boot" ] || exit 1
    _zygote_service=''; _zygote_pid=''
    for _service in zygote64 zygote; do
        [ "$(getprop "init.svc.$_service" 2>/dev/null)" = running ] || continue
        _zygote_service=$_service
        break
    done
    _zygote_pid64=''; _zygote_pid_any=''
    for _candidate in $(pidof zygote64 zygote 2>/dev/null); do
        case "$_candidate" in ''|*[!0-9]*) continue ;; esac
        _candidate_exe=$(readlink "/proc/$_candidate/exe" 2>/dev/null)
        case "$_candidate_exe" in
            */app_process|*/app_process32|*/app_process64) ;;
            *) continue ;;
        esac
        if [ -r "/proc/$_candidate/status" ]; then
            _candidate_ppid=$(awk '/^PPid:[[:space:]]*/ { print $2; exit }' "/proc/$_candidate/status" 2>/dev/null)
            [ "$_candidate_ppid" = 1 ] || continue
        fi
        if [ -z "$_zygote_pid_any" ] || [ "$_candidate" -lt "$_zygote_pid_any" ] 2>/dev/null; then
            _zygote_pid_any=$_candidate
        fi
        case "$_candidate_exe" in
            */app_process64)
                if [ -z "$_zygote_pid64" ] || [ "$_candidate" -lt "$_zygote_pid64" ] 2>/dev/null; then
                    _zygote_pid64=$_candidate
                fi
                ;;
        esac
    done
    _zygote_pid=${_zygote_pid64:-$_zygote_pid_any}
    {
        printf 'boot_id=%s\nstate=cleanup-pending\nzygote_service=%s\nold_zygote_pid=%s\n' \
            "$_boot" "$_zygote_service" "$_zygote_pid"
        printf 'zygote=%s\nsystem_server=%s\n' "$(pidof zygote64 zygote 2>/dev/null)" "$(pidof system_server 2>/dev/null)"
    } > "$MODDIR/config/temporary-root-soft-reboot.conf.tmp.$$" &&
        mv -f "$MODDIR/config/temporary-root-soft-reboot.conf.tmp.$$" \
            "$MODDIR/config/temporary-root-soft-reboot.conf" || exit 1
    exit 0
fi
. "$MODDIR/common/soft_reboot_window.sh" || exit 1
if ! ziyu_soft_reboot_window_wait; then
    _boot=''
    IFS= read -r _boot < /proc/sys/kernel/random/boot_id || exit 1
    printf 'boot_id=%s\nstate=failed\nreason=%s\n' "$_boot" "$ZIYU_SOFT_WINDOW_REASON" \
        > "$MODDIR/config/temporary-root-soft-reboot.conf.tmp.$$" &&
        mv -f "$MODDIR/config/temporary-root-soft-reboot.conf.tmp.$$" \
            "$MODDIR/config/temporary-root-soft-reboot.conf"
    printf '[SOFT-REBOOT] post-stop readiness failed: %s (zygote=%s zygote_secondary=%s sec_pid=%s sec_exe=%s)\n' \
        "$ZIYU_SOFT_WINDOW_REASON" "$(getprop init.svc.zygote 2>/dev/null)" \
        "$(getprop init.svc.zygote_secondary 2>/dev/null)" "${_zsw_sec_pid:-}" "${_zsw_sec_exe:-}" >&2
    exit 1
fi
if [ "${ZIYU_SOFT_WINDOW_NOTE:-none}" != none ]; then
    printf '[SOFT-REBOOT] post-stop window note: %s\n' "$ZIYU_SOFT_WINDOW_NOTE" >&2
fi
. "$MODDIR/common/font_live_state.sh" || exit 1
_self_root="${ZIYU_SELF_MOUNT_STATE_ROOT:-$(ziyu_live_work_root)}"
[ -n "$_self_root" ] || _self_root=/data/adb/ziyu/self-mount

_boot="${ZIYU_TEST_BOOT_ID:-$(cat /proc/sys/kernel/random/boot_id 2>/dev/null | tr -d '\r\n')}"
[ -n "$_boot" ] || exit 1
_state="$MODDIR/config/mount-backend.conf"
_stage="$MODDIR/config/temporary-root-soft-reboot.conf"
_state_boot=$(sed -n 's/^boot_id=//p' "$_state" 2>/dev/null | head -n1)
_backend=$(sed -n 's/^active_backend=//p' "$_state" 2>/dev/null | head -n1)
_provider=$(sed -n 's/^provider_id=//p' "$_state" 2>/dev/null | head -n1)
_state_selected=$(sed -n 's/^selected_backend=//p' "$_state" 2>/dev/null | head -n1)
_state_meta_ready=$(sed -n 's/^meta_ready=//p' "$_state" 2>/dev/null | head -n1)
_state_nm_usable=$(sed -n 's/^nomount_kernel_usable=//p' "$_state" 2>/dev/null | head -n1)
_state_meta_result=$(sed -n 's/^meta_result=//p' "$_state" 2>/dev/null | head -n1)

_soft_fail() {
    printf 'boot_id=%s\nstate=failed\nreason=%s\n' "$_boot" "$1" > "$_stage"
    printf '[TEMP-ROOT] soft reboot refused: %s\n' "$1" >> "$MODDIR/logs/mount-backend.log"
    exit 1
}

# The provider's hook has already run. A copied/global overlay does not contain
# MODDIR in mountinfo, so the module-source check below cannot detect stale fonts.
. "$MODDIR/common/mount_provider_reload.sh" || _soft_fail 'provider-reload-check-unavailable'

_soft_module_mount_remains() {
    . "$MODDIR/common/private_payload.lib" || return 0
    _soft_mount_target=$(awk -v module="$MODDIR" -v relative="${MODDIR#/data}" \
        -v self="$_self_root" -v self_relative="${_self_root#/data}" \
        -v partitions="$(ziyu_private_partitions)" '
        function within(path, base) {
            return base != "" && (path == base || index(path, base "/") == 1)
        }
        function owns_payload(path, i) {
            for (i in roots) if (within(path, roots[i])) return 1
            return 0
        }
        BEGIN {
            count = split(partitions, parts, /[[:space:]]+/)
            roots[1] = self; roots[2] = self_relative
            root_count = 2
            bases[1] = module; bases[2] = relative
            for (b in bases) {
                base = bases[b]
                if (base == "") continue
                roots[++root_count] = base "/.ziyu-payload"
                roots[++root_count] = base "/.ziyu-payload-next"
                roots[++root_count] = base "/.ziyu-retired"
                for (i = 1; i <= count; i++) {
                    if (parts[i] != "") roots[++root_count] = base "/" parts[i]
                }
            }
        }
        {
            # mountinfo root, mountpoint, source and overlay layer paths.
            # Module executables and runtime mounts can stay attached.
            if (owns_payload($4) || owns_payload($5)) { print $5; exit }
            for (i = 7; i <= NF && $i != "-"; i++) {}
            if (owns_payload($(i+2))) { print $5; exit }
            if ($(i+1) == "overlay") {
                n = split($(i+3), options, /[=,:]/)
                for (j = 1; j <= n; j++) {
                    if (owns_payload(options[j])) { print $5; exit }
                }
            }
        }
        END { if (NR == 0) exit 1 }
    ' /proc/1/mountinfo 2>/dev/null) || return 0
    [ -n "$_soft_mount_target" ] || return 1
    printf '[TEMP-ROOT] old font mount target=%s\n' "$_soft_mount_target" >> "$MODDIR/logs/mount-backend.log"
    return 0
}

# Backend metadata and the private ledger can disappear during a module
# upgrade. Check the selected provider as well, even for default text/Emoji.
_soft_meta_root="${ZIYU_META_DETECT_ROOT:-/data/adb}"
_soft_meta=$(readlink -f "$_soft_meta_root/metamodule" 2>/dev/null)
case "$_soft_meta" in
    "$_soft_meta_root"/modules/*)
        if [ ! -e "$_soft_meta/disable" ] && [ ! -e "$_soft_meta/remove" ]; then
            _soft_meta_id=$(sed -n 's/^id=//p' "$_soft_meta/module.prop" 2>/dev/null | head -n1 | tr -d '\r')
            case "$_soft_meta_id" in
                nomount|meta-nomount)
                    _provider=nomount
                    META_MODULE_DIR=$_soft_meta
                    META_NOMOUNT_CLI=''
                    ;;
            esac
        fi
        ;;
esac
_soft_nomount_kernel_absent_this_boot() {
    # Fail-closed guard: only skip NoMount rule cleanup when no Ziyu NoMount
    # ledger exists, current-boot state proves external/nomount was never
    # selected or activated, and a live kernel probe still fails now.
    [ ! -e "$MODDIR/.ziyu-state/nomount-rules.current" ] || return 1
    [ -n "$_boot" ] && [ "$_state_boot" = "$_boot" ] || return 1
    [ "$_backend" != external ] && [ "$_state_selected" != external ] || return 1
    case "$_state_meta_result" in
        not-selected|failed|unavailable|not-run|skipped) ;;
        *) return 1 ;;
    esac
    if ! type ziyu_nomount_kernel_probe >/dev/null 2>&1; then
        . "$MODDIR/common/meta_mount_detection.sh" || return 1
    fi
    _soft_nm_cli=$(_lnm_cli "$MODDIR" 2>/dev/null) || _soft_nm_cli=''
    if [ -n "$_soft_nm_cli" ] && ziyu_nomount_kernel_probe "$_soft_nm_cli"; then
        return 1
    fi
    if [ "$_state_meta_ready" = 0 ] && [ "$_state_nm_usable" = 0 ]; then
        return 0
    fi
    # On default-font or self-mount boots before any NoMount probe runs,
    # early scan leaves meta_ready=1 and nomount_kernel_usable=unknown/0.
    # Allow cleanup skip when live CLI probe fails now, or when no custom
    # font/external backend was ever activated in this boot.
    case "$_state_selected:$_state_nm_usable" in
        none:0|none:unknown|self:0|self:unknown)
            [ "$_backend" = none ] && [ "$_state_meta_result" = not-run ] && return 0
            [ -n "$_soft_nm_cli" ] || return 1
            return 0
            ;;
    esac
    return 1
}
if [ "$_provider" = nomount ] || [ -e "$MODDIR/.ziyu-state/nomount-rules.current" ]; then
    . "$MODDIR/common/mount_nomount_backend.sh" || _soft_fail 'nomount-cleanup-check-unavailable'
    # KernelSU runs this stage before `stop`. Defer NoMount writes until the
    # post-fs-data callback, after manager/WebUI and Android apps are stopped.
    if [ "${ZIYU_KSU_POST_STOP_RELOAD:-0}" != 1 ]; then
        printf 'boot_id=%s\nstate=nomount-cleanup-pending\n' "$_boot" > "${_stage}.tmp.$$" &&
            mv -f "${_stage}.tmp.$$" "$_stage" || exit 1
        printf '[TEMP-ROOT] NoMount cleanup deferred until Android services stop\n' >> "$MODDIR/logs/mount-backend.log"
        exit 0
    fi
    ziyu_nomount_reload_window_ready || _soft_fail 'nomount-cleanup-window-not-quiescent'
    # Rescue and provider pairs share the font-transaction lock in this stage.
    if ziyu_nomount_provider_reload_cleanup "$MODDIR"; then
        _nomount_rules=$(ziyu_nomount_module_rules_state "$MODDIR") || \
            _soft_fail 'nomount-live-rule-state-unknown'
        case "$_nomount_rules" in
            absent)
                printf '[TEMP-ROOT] NoMount has no live rule referencing Ziyu payload\n' \
                    >> "$MODDIR/logs/mount-backend.log"
                ;;
            present) _soft_fail 'nomount-still-routes-ziyu-payload' ;;
            *) _soft_fail 'nomount-live-rule-state-invalid' ;;
        esac
    elif _soft_nomount_kernel_absent_this_boot; then
        rm -f "$MODDIR/.ziyu-state/nomount-provider-reload.plan" 2>/dev/null || true
        printf '[TEMP-ROOT] NoMount kernel API unavailable throughout this boot (active_backend=%s); skipping NoMount rule cleanup\n' \
            "${_backend:-none}" >> "$MODDIR/logs/mount-backend.log"
    else
        _soft_fail 'nomount-provider-owned-rule-cleanup-unconfirmed'
    fi
fi

MODDIR="$MODDIR" sh "$MODDIR/common/font_live_switch.sh" retire || _soft_fail 'live-font-retirement-unconfirmed'

if { [ "$_state_boot" = "$_boot" ] && [ "$_backend" = self ]; } || \
   { [ "$(cat "$_self_root/boot-id" 2>/dev/null | tr -d '\r\n')" = "$_boot" ] && [ -s "$_self_root/mounts.list" ]; }; then
    . "$MODDIR/common/mount_backend_runtime.sh" || exit 1
    _lbr_restore_boot_choice
    ZIYU_SELF_ALLOW_LAZY_UMOUNT=1
    export ZIYU_SELF_ALLOW_LAZY_UMOUNT
    _lbr_rollback_self_attempt || _soft_fail 'self-mount-cleanup-failed'
fi

# Retire our mounts before validating provider ownership: a Ziyu-owned child
# mount must not be mistaken for an unrelated module's mount above Mountify.
ziyu_provider_reload_check "$MODDIR" reload || \
    _soft_fail "${PROVIDER_RELOAD_REASON:-provider-reload-cleanup-unconfirmed}"

# A mounted module source cannot be renamed while Android is still using it.
if _soft_module_mount_remains; then
    _soft_fail 'old-payload-still-mounted'
fi

_saved_zygote_service=''
_saved_zygote_pid=''
if [ -f "$_stage" ]; then
    _saved_zygote_service=$(sed -n 's/^zygote_service=//p' "$_stage" 2>/dev/null | head -n1)
    _saved_zygote_pid=$(sed -n 's/^old_zygote_pid=//p' "$_stage" 2>/dev/null | head -n1)
fi
printf 'boot_id=%s\nstate=ready\nzygote_service=%s\nold_zygote_pid=%s\n' \
    "$_boot" "$_saved_zygote_service" "$_saved_zygote_pid" > "${_stage}.tmp.$$" &&
    mv -f "${_stage}.tmp.$$" "$_stage" || exit 1
rm -f "$MODDIR/config/provider-rescue.conf" "$_state" "$MODDIR/config/boot-safety-current-boot.conf" 2>/dev/null || exit 1
printf '[TEMP-ROOT] KernelSU soft reboot: fresh mount selection requested\n' >> "$MODDIR/logs/mount-backend.log"
exit 0
