#!/system/bin/sh
# One-file diagnostic bundle for failures on devices without adb.
# Usage: sh common/diagnostic_bundle.sh dump [reason]
# Writes a plain-text bundle under logs/diagnostics/ and copies it to
# the selected user-storage reports/ folder when storage is mounted, so it can be
# shared from any file manager without a root shell.
set +e

MODDIR="${MODDIR:-${MODULE_DIR:-${0%/*}/..}}"
MODULE_DIR="$MODDIR"
. "$MODDIR/common/user_storage.sh"
ziyu_user_storage_environment "$MODDIR"
_REASON="${1:-manual}"

_diag_boot() { printf '%s\n' "${ZIYU_DIAG_BOOT_ID:-$(cat /proc/sys/kernel/random/boot_id 2>/dev/null | tr -d '\r\n')}"; }
_diag_public_root() { printf '%s\n' "${ZIYU_DIAG_PUBLIC_DIR:-$ZIYU_PUBLIC_DIR/reports}"; }
_diag_public_ready() {
    if [ -n "${ZIYU_DIAG_PUBLIC_DIR:-}" ]; then
        [ -d "${ZIYU_DIAG_PUBLIC_DIR%/*}" ] || mkdir -p "${ZIYU_DIAG_PUBLIC_DIR%/*}" 2>/dev/null
        [ -d "${ZIYU_DIAG_PUBLIC_DIR%/*}" ]
    else
        [ -d /sdcard ]
    fi
}

_diag_emit_file() {
    # _diag_emit_file <label> <path> [tail-lines]
    _def_label="$1"; _def_path="$2"; _def_tail="${3:-0}"
    printf '\n[%s] (%s)\n' "$_def_label" "$_def_path"
    [ -e "$_def_path" ] || { printf '(absent)\n'; return 0; }
    [ -r "$_def_path" ] || { printf '(inaccessible)\n'; return 0; }
    if [ ! -s "$_def_path" ]; then
        case "$_def_path" in /proc/*|/sys/*) ;; *) printf '(empty)\n'; return 0 ;; esac
    fi
    if [ "$_def_tail" -gt 0 ] 2>/dev/null; then
        tail -n "$_def_tail" "$_def_path" 2>&1
    else
        cat "$_def_path" 2>&1
    fi
}

_diag_mount_snapshot() {
    printf '\n[%s]\n' "$1"
    [ -r "$1" ] || { printf '(inaccessible)\n'; return 0; }
    awk '/fonts|font|overlay|ziyu\/self-mount/ || $5=="/" || $5=="/data" || $5=="/system" || $5=="/product" || $5=="/vendor" {if (++shown<=300) print; else skipped++} END {if (!shown) print "(no relevant mount rows)"; if (skipped) print "(truncated rows="skipped")"}' "$1"
}

_diag_kernel_snapshot() {
    _diag_kernel_tmp="$_diag_tmp.kernel"
    dmesg > "$_diag_kernel_tmp" 2>&1
    _diag_kernel_rc=$?
    printf '\n[kernel snapshot] rc=%s; historical messages, not proof of this attempt\n' "$_diag_kernel_rc"
    if [ "$_diag_kernel_rc" -eq 0 ]; then
        grep -Ei 'overlay|avc:.*denied|kernelsu|sukisu|nomount' "$_diag_kernel_tmp" | tail -n 160
    else
        head -n 8 "$_diag_kernel_tmp"
    fi
    rm -f "$_diag_kernel_tmp" 2>/dev/null
}

_diag_dump_once() {
    mkdir -p "$MODDIR/logs/diagnostics" 2>/dev/null || return 1
    _diag_out="$MODDIR/logs/diagnostics/diag-$(date '+%Y%m%d-%H%M%S' 2>/dev/null || echo unknown)-$_REASON.txt"
    _diag_tmp="$_diag_out.tmp.$$"
    {
        printf 'report=ziyu-diagnostic-bundle-v1\n'
        printf 'reason=%s\n' "$_REASON"
        printf 'time=%s\n' "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo unknown)"
        printf 'bootId=%s\n' "$(_diag_boot)"
        printf 'uptime=%s\n' "$(cat /proc/uptime 2>/dev/null | awk '{print $1}')"
        printf 'moduleDir=%s\n' "$MODDIR"
        printf 'sdk=%s release=%s model=%s os=%s\n' \
            "$(getprop ro.build.version.sdk 2>/dev/null)" \
            "$(getprop ro.build.version.release 2>/dev/null)" \
            "$(getprop ro.product.model 2>/dev/null)" \
            "$(getprop ro.build.version.oplusrom 2>/dev/null || getprop ro.build.display.id 2>/dev/null)"

        printf '\n[module.prop]\n'
        cat "$MODDIR/module.prop" 2>/dev/null

        printf '\n[live root detection]\n'
        [ ! -f "$MODDIR/common/root_manager_detection.sh" ] || \
            MODDIR="$MODDIR" MODULE_DIR="$MODDIR" . "$MODDIR/common/root_manager_detection.sh"
        type ziyu_root_manager_info >/dev/null 2>&1 && \
            ziyu_root_manager_info 2>/dev/null
        printf '\n[kernel / credentials / namespaces]\n'
        uname -a 2>&1
        id 2>&1
        getenforce 2>&1
        for _diag_ns in /proc/self/ns/mnt /proc/1/ns/mnt; do
            printf '%s: ' "$_diag_ns"; readlink "$_diag_ns" 2>&1
        done
        _diag_emit_file 'filesystems' /proc/filesystems
        printf '\n[overlay parameters]\n'
        _diag_params=0
        for _diag_param in /sys/module/overlay/parameters/*; do
            [ -f "$_diag_param" ] || continue
            _diag_params=1
            printf '%s=' "${_diag_param##*/}"; cat "$_diag_param" 2>&1
        done
        [ "$_diag_params" = 1 ] || printf '(absent or inaccessible)\n'

        printf '\n[live mount engine / meta detection]\n'
        [ ! -f "$MODDIR/common/meta_mount_detection.sh" ] || \
            . "$MODDIR/common/meta_mount_detection.sh"
        if type ziyu_meta_mount_detect >/dev/null 2>&1; then
            ziyu_meta_mount_detect >/dev/null 2>&1
            ziyu_meta_detection_info 2>/dev/null
            printf 'META_HYBRID_ROUTE_REASON=%s\n' "${META_HYBRID_ROUTE_REASON:-}"
        fi

        printf '\n[health]\n'
        _ldb_health="$MODDIR/.ziyu-payload/system/bin/ziyu-health"
        [ -f "$_ldb_health" ] || _ldb_health="$MODDIR/system/bin/ziyu-health"
        sh "$_ldb_health" 2>/dev/null || echo '(health unavailable)'

        _diag_mount_snapshot /proc/self/mountinfo
        _diag_mount_snapshot /proc/1/mountinfo
        _diag_kernel_snapshot

        printf '\n[payload files]\n'
        find "$MODDIR/.ziyu-payload" -type f 2>/dev/null | head -n 60
        _diag_emit_file 'boot-ota-guard.conf' "$MODDIR/config/boot-ota-guard.conf"
        _diag_emit_file 'boot-ota-pending.conf' "$MODDIR/config/boot-ota-pending.conf"
        _diag_emit_file 'boot-safety-mode.conf' "$MODDIR/config/boot-safety-mode.conf"
        _diag_emit_file 'boot-safety-disable-owner.conf' "$MODDIR/config/boot-safety-disable-owner.conf"
        _diag_emit_file 'boot-safety-current-boot.conf' "$MODDIR/config/boot-safety-current-boot.conf"
        _diag_emit_file 'user-storage.conf' "$MODDIR/config/user-storage.conf"
        _diag_emit_file 'user-storage-next.conf' "$MODDIR/config/user-storage-next.conf"
        _diag_emit_file 'payload manifest' "$MODDIR/config/font-payload-manifest.conf"
    } > "$_diag_tmp" 2>/dev/null

    # Config and log sections appended separately: none of these may abort the dump.
    {
        _diag_emit_file 'mount-backend.conf' "$MODDIR/config/mount-backend.conf"
        _diag_emit_file 'font preload arm64 callback' "$MODDIR/config/font-preload-arm64-v8a.conf"
        _diag_emit_file 'font preload arm64 denylist callback' "$MODDIR/config/font-preload-arm64-v8a-denylist.conf"
        _diag_emit_file 'font preload arm32 denylist callback' "$MODDIR/config/font-preload-armeabi-v7a-denylist.conf"
        _diag_emit_file 'font preload generation' "$MODDIR/config/font-preload-generation.conf"
        _diag_emit_file 'font preload preparation log' "$MODDIR/logs/font-preload.log" 100
        _diag_emit_file 'font preload arm32 callback' "$MODDIR/config/font-preload-armeabi-v7a.conf"
        _diag_emit_file 'font preload companion metadata' /data/adb/modules/ziyu-font-preload/module.prop
        printf '\n[font preload companion markers]\n'
        ls -ld /data/adb/modules/ziyu-font-preload/disable /data/adb/modules/ziyu-font-preload/remove 2>&1
        _diag_emit_file 'APatch pre-mount preparation' "$MODDIR/config/apatch-pre-mount.conf"
        printf '\n[apatch-pre-mount-hook]\n'
        ls -ldZ /data/adb/post-fs-data.d/ziyu-apatch-pre-mount.sh 2>&1
        if [ -r /data/adb/post-fs-data.d/ziyu-apatch-pre-mount.sh ] && \
           grep -qx '# ziyu-owned-apatch-pre-mount-v1' /data/adb/post-fs-data.d/ziyu-apatch-pre-mount.sh 2>/dev/null; then
            head -n 12 /data/adb/post-fs-data.d/ziyu-apatch-pre-mount.sh 2>/dev/null
        fi
        [ ! -e /data/adb/.bind_mount_enable ] || ls -ld /data/adb/.bind_mount_enable 2>&1
        ls -ldZ "$MODDIR/common" 2>&1
        _diag_emit_file 'NoMount native boot log' /data/adb/nomount/nomount.log 160
        _diag_emit_file 'NoMount runtime boot log' /data/adb/nomount/.runtime/boot.log 160
        _diag_emit_file 'provider publication receipt' "$MODDIR/.ziyu-state/provider-published.conf"
        _diag_emit_file 'provider reload check' "$MODDIR/config/provider-reload-check.conf"
        _diag_emit_file 'soft reboot cycle' "$MODDIR/config/temporary-root-soft-reboot.conf"
        _diag_emit_file 'module update boot' "$MODDIR/config/module-update-boot.conf"
        _diag_emit_file 'soft reboot PID result' "$MODDIR/config/pid-wrap-last.conf"
        _diag_emit_file 'NoMount reload plan' "$MODDIR/.ziyu-state/nomount-provider-reload.plan"
        _diag_emit_file 'soft reboot log' "$MODDIR/logs/soft-reboot.log" 100
        _diag_emit_file 'normal reboot request' "$MODDIR/config/reboot-request.conf"
        _diag_emit_file 'normal reboot log' "$MODDIR/logs/reboot.log" 100
        _diag_emit_file 'provider reload start plan' "$MODDIR/.ziyu-state/provider-reload.started"
        _diag_emit_file 'Mountify scanned modules' '/dev/mountify_logs/modules' 160
        _diag_emit_file 'Mountify mount list' '/dev/mountify_logs/mountify_mount_list' 160
        printf '\n[Mountify scan lock]\n'
        ls -ld /proc/1/root/dev/mountify_single_instance 2>&1
        _diag_emit_file 'mount-backend-preference.conf' "$MODDIR/config/mount-backend-preference.conf"
        _diag_emit_file 'device-font-load-verification.conf' "$MODDIR/config/device-font-load-verification.conf"
        _diag_emit_file 'self-mount.conf' "$MODDIR/config/self-mount.conf"
        _diag_emit_file 'self-mount-required.conf' "$MODDIR/config/self-mount-required.conf"
        _diag_self_root="${ZIYU_SELF_MOUNT_STATE_ROOT:-/data/adb/ziyu/self-mount}"
        _diag_emit_file 'self mount journal boot' "$_diag_self_root/boot-id"
        _diag_emit_file 'self mount journal' "$_diag_self_root/mounts.list" 400
        _diag_emit_file 'active_font.conf' "$MODDIR/config/active_font.conf"
        _diag_emit_file 'display parameter local configuration' "$MODDIR/config/display-typography.conf"
        _diag_emit_file 'display parameter storage directory' "$MODDIR/config/display-config-storage.conf"
        _diag_emit_file 'font-payload-next.conf' "$MODDIR/config/font-payload-next.conf"
        _diag_emit_file 'Emoji current payload' "$MODDIR/.ziyu-payload/.ziyu-emoji.json"
        _diag_emit_file 'Emoji pending payload' "$MODDIR/.ziyu-payload-next/.ziyu-emoji.json"
        _diag_emit_file 'live font pointer' "$MODDIR/config/font-live.conf"
        _diag_emit_file 'live font previous' "$MODDIR/config/font-live-previous.conf"
        _diag_emit_file 'live font boot undo snapshot' "$MODDIR/config/font-live-boot-previous.conf"
        _diag_emit_file 'live font transaction' "$MODDIR/config/font-live-transaction.conf"
        _diag_emit_file 'live font attempt' "$MODDIR/config/font-live-attempt.conf"
        _diag_emit_file 'SystemUI font cache evidence' "$MODDIR/config/font-ui-cache.json"
        _diag_emit_file 'module update migration' "$MODDIR/logs/module-update.log" 120
        _diag_emit_file 'live font log' "$MODDIR/logs/font-live.log" 500
        _diag_emit_file 'font-payload-activated.conf' "$MODDIR/config/font-payload-activated.conf"
        _diag_emit_file 'universal-font-next.conf' "$MODDIR/config/universal-font-next.conf"
        _diag_emit_file 'universal-font-cutover.conf' "$MODDIR/config/universal-font-cutover.conf"
        _diag_emit_file 'switch task' "$MODDIR/config/switch_task.conf"
        _diag_emit_file 'axes task' "$MODDIR/config/axes_task.conf"
        _diag_emit_file 'mix task' "$MODDIR/config/mix_task.conf"
        _diag_emit_file 'composite progress' "$MODDIR/config/composite_progress.json"
        _diag_emit_file 'mix last error' "$MODDIR/config/mix_last_error.txt"
        _diag_emit_file 'mix finalize state' "$MODDIR/config/mix-finalize-state.conf"
        _diag_emit_file 'switch cleanup proof' "$MODDIR/config/switch_task_worker.pid.cleanup.json"
        _diag_emit_file 'next transaction journal' "$MODDIR/.ziyu-state/backup/next-transaction/journal.conf"
        _diag_emit_file 'pending module metadata' '/data/adb/modules_update/ziyu/module.prop'
        _diag_emit_file 'device-font-engine.conf' "$MODDIR/config/device-font-engine.conf"
        _diag_emit_file 'font-runtime legacy conf' "$MODDIR/config/font_runtime_legacy_v14_4.conf"
        _diag_emit_file 'mount-backend-verification.json' "$MODDIR/config/mount-backend-verification.json"
        _diag_emit_file 'font-apply-result.conf' "$MODDIR/config/font-apply-result.conf"
        _diag_emit_file 'font-mount-warnings.conf' "$MODDIR/config/font-mount-warnings.conf"
        _diag_emit_file 'device_font_partitions.conf' "$MODDIR/config/device_font_partitions.conf"
        _diag_emit_file 'stock font snapshot receipt' "$MODDIR/config/stock-font-snapshot/manifest.json"
        _diag_emit_file 'stock font snapshot log' "$MODDIR/logs/stock-font-snapshot.log" 40
        _diag_emit_file 'font expansion log' "$MODDIR/logs/slot-coverage.log" 180
        _diag_emit_file 'font metrics current' "$MODDIR/.ziyu-payload/.ziyu-metrics-report.json" 600
        _diag_emit_file 'boot OTA scan log' "$MODDIR/logs/boot-ota-guard.log" 240
        _diag_emit_file 'App ROM observation' "$MODDIR/config/app-rom-observed.conf"
        _diag_emit_file 'ROM auto scan attempt' "$MODDIR/config/stock-rom-auto-attempt.conf"
        _diag_emit_file 'stock ROM receipt' "$MODDIR/config/stock-rom-scan.conf"
        _diag_emit_file 'font inventory log' "$MODDIR/logs/font-inventory.log" 120
        _diag_emit_file 'font topology log' "$MODDIR/logs/font-topology.log" 120
        _diag_emit_file 'data directory migration' "$MODDIR/config/adb-storage-migration.conf"
        _diag_emit_file 'data directory migration log' "$MODDIR/logs/adb-storage.log" 120
        _diag_emit_file 'owned data directory receipt' /data/adb/ziyu/migration.json
        _diag_emit_file 'stock rescan task' '/data/adb/ziyu/locks/.ziyu-stock-rescan.lock/state'
        _diag_emit_file 'stock rescan cleanup' '/data/adb/ziyu/locks/.ziyu-stock-rescan.lock/worker.pid.cleanup.json'
        _diag_emit_file 'self-mount.log' "$MODDIR/logs/self-mount.log" 600
        _diag_emit_file 'mount-diagnostics.log' "$MODDIR/logs/mount-diagnostics.log" 1200
        _diag_emit_file 'mount-diagnostics previous' "$MODDIR/logs/mount-diagnostics.log.previous" 400
        _diag_emit_file 'font-route-verify.log' "$MODDIR/logs/font-route-verify.log" 200
        _diag_emit_file 'universal-runtime.log' "$MODDIR/logs/universal-runtime.log" 200
        _diag_emit_file 'universal-font-runtime.conf' "$MODDIR/config/universal-font-runtime.conf"
        _diag_emit_file 'universal-font-runtime-verification.conf' "$MODDIR/config/universal-font-runtime-verification.conf"
        _diag_emit_file 'mount-backend.log' "$MODDIR/logs/mount-backend.log" 600
        _diag_emit_file 'fontswitch.log' "$MODDIR/logs/fontswitch.log" 400
        _diag_emit_file 'service-legacy-v14.4.log' "$MODDIR/logs/service-legacy-v14.4.log" 400
        _diag_emit_file 'runtime-report.log' "$MODDIR/logs/runtime-report.log" 200
        _diag_emit_file 'app-install.log' "$MODDIR/logs/app-install.log" 120
    } >> "$_diag_tmp" 2>/dev/null

    mv -f "$_diag_tmp" "$_diag_out" 2>/dev/null || { rm -f "$_diag_tmp"; return 1; }
    chmod 0644 "$_diag_out" 2>/dev/null || true

    # Best-effort public copy for sharing without adb.
    if _diag_public_ready; then
        _diag_public_dir="$(_diag_public_root)"
        mkdir -p "$_diag_public_dir" 2>/dev/null && \
            cp -f "$_diag_out" "$_diag_public_dir/" 2>/dev/null && \
            chmod 0644 "$_diag_public_dir/$(basename "$_diag_out")" 2>/dev/null
    fi
    printf '%s\n' "$_diag_out"
    return 0
}

case "${1:-dump}" in
    dump|manual)
        _REASON="${2:-manual}"
        _diag_dump_once
        ;;
    dump-once-per-boot)
        # Auto hook: at most one automatic bundle per boot and reason.
        _REASON="${2:-auto}"
        _diag_mark="$MODDIR/logs/diagnostics/.auto-$(echo "$_REASON" | tr -c 'A-Za-z0-9._-' '_')-$(_diag_boot | cut -c1-8)"
        [ -e "$_diag_mark" ] && exit 0
        mkdir -p "$MODDIR/logs/diagnostics" 2>/dev/null
        _diag_out=$(_diag_dump_once) || exit 1
        : > "$_diag_mark" 2>/dev/null
        printf '%s\n' "$_diag_out"
        ;;
    *)
        printf 'usage: diagnostic_bundle.sh dump [reason] | dump-once-per-boot [reason]\n' >&2
        exit 2
        ;;
esac
