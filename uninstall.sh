#!/system/bin/sh
# Remove the private module view before the verified v2.2.7 cleanup runs.
# Delegated dynamic cleanup contract: device-font-dynamic-mount.conf
# Delegated Flyme restore contract: ziyu_flyme_pending_apply
set +e
MODDIR="${0%/*}"
MODULE_DIR="$MODDIR"
# Restore external theme files before removing the module that owns recovery.
# Backups live under /data/adb/ziyu and survive even if a manager ignores failure.
if [ -f "$MODDIR/common/theme_store.sh" ]; then
    MODDIR="$MODDIR" sh "$MODDIR/common/theme_store.sh" restore-disable || {
        echo '字域：主题字体未全部还原，备份已保留，请重试后再卸载。' >&2
        exit 1
    }
fi
# 卸载前强制清掉已发布字体树/槽位扩展，确保回到原厂字体，不依赖后续清理步骤。
if [ -f "$MODDIR/common/restore_stock_factory.sh" ]; then
    MODDIR="$MODDIR" MODULE_DIR="$MODDIR" sh "$MODDIR/common/restore_stock_factory.sh" "$MODDIR" >/dev/null 2>&1 || exit 1
fi
if [ -f "$MODDIR/common/boot_ota_guard.sh" ]; then
    _boot_guard_cleanup=$(MODDIR="$MODDIR" MODULE_DIR="$MODDIR" \
        sh "$MODDIR/common/boot_ota_guard.sh" uninstall-cleanup "$MODDIR" 2>&1)
    _boot_guard_rc=$?
    if [ "$_boot_guard_rc" -ne 0 ] || ! printf '%s\n' "$_boot_guard_cleanup" | grep -q '^status=ok$'; then
        printf '字域：开机/OTA 后台任务清理未确认，已停止卸载并保留诊断状态。%s\n' "$_boot_guard_cleanup" >&2
        exit 1
    fi
fi
MODDIR="$MODDIR" sh "$MODDIR/common/font_live_switch.sh" retire || {
    echo '字域：热挂载清理尚未确认，保留运行文件并停止卸载。' >&2
    exit 1
}
# Stop the watcher and its active child before undoing mounts; otherwise an
# in-flight FontTools/bind child can recreate a view after restore completes.
[ ! -f "$MODDIR/common/font_switch_lock.sh" ] || . "$MODDIR/common/font_switch_lock.sh"
[ ! -f "$MODDIR/common/background_task.sh" ] || . "$MODDIR/common/background_task.sh"
if type ziyu_font_lock_active >/dev/null 2>&1 && type ziyu_terminate_task_tree >/dev/null 2>&1; then
    for _provider_lock in "$MODDIR/.google-font-provider.lock" "$MODDIR/.google-font-provider-bridge.lock"; do
        if ziyu_font_lock_active "$_provider_lock"; then
            _provider_pid=$(ziyu_font_lock_pid "$_provider_lock")
            case "$_provider_pid" in ''|*[!0-9]*|0|1) continue ;; esac
            if grep -aq -e 'google_font_provider_service.sh' -e 'google_font_provider_bridge.sh' -e 'hyperos_theme_font_bridge.sh' \
                "/proc/$_provider_pid/cmdline" 2>/dev/null; then
                ziyu_terminate_task_tree "$_provider_pid"
            fi
        fi
    done
fi
for _bridge in google_font_provider_bridge.sh hyperos_theme_font_bridge.sh; do
    [ ! -f "$MODDIR/common/$_bridge" ] || MODDIR="$MODDIR" sh "$MODDIR/common/$_bridge" restore >/dev/null 2>&1 || true
done
if [ -e "$MODDIR/.ziyu-state/nomount-rules.current" ]; then
    . "$MODDIR/common/mount_nomount_backend.sh" || exit 1
    ziyu_nomount_cleanup "$MODDIR" || {
        echo '字域：NoMount 救援规则清理未确认，停止卸载脚本并保留诊断记录。' >&2
        exit 1
    }
fi
[ -f "$MODDIR/common/private_payload.sh" ] && . "$MODDIR/common/private_payload.sh"
if type ziyu_private_unmount_module_view >/dev/null 2>&1; then
    ziyu_private_unmount_module_view "$MODDIR" || {
        echo '字域：旧版私有视图卸载未确认，已停止卸载并保留挂载证据。' >&2
        exit 1
    }
fi
# Restore recorded component overrides before removing the runtime.
_gms_restore_failed=0
if [ -f "$MODDIR/common/google_font_fallback.sh" ]; then
    sh "$MODDIR/common/google_font_fallback.sh" restore-owned --json || {
        _gms_restore_failed=1
        echo '字域：Google 字体兼容恢复未全部完成，恢复记录仍保留。' >&2
    }
fi
# Magisk executes uninstall.sh in early post-fs-data before PackageManager is ready.
# Defer GMS FontsProvider/UpdateSchedulerService recovery to a one-shot service.d script.
_gms_has_journal=0
for _gms_j in /data/adb/ziyu/google-font-fallback/user-*.json; do
    [ -f "$_gms_j" ] && { _gms_has_journal=1; break; }
done
if [ "$_gms_has_journal" = 1 ] && \
   { [ "$_gms_restore_failed" = 1 ] || [ "$(getprop sys.boot_completed 2>/dev/null)" != 1 ] || ! command -v pm >/dev/null 2>&1; }; then
    mkdir -p /data/adb/service.d 2>/dev/null || true
    cat > /data/adb/service.d/ziyu-gms-restore-once.sh <<'EOF_ZIYU_GMS_RESTORE'
#!/system/bin/sh
# One-shot GMS font component recovery scheduled by Ziyu uninstall.
SELF="$0"
_w=0
while [ "$(getprop sys.boot_completed 2>/dev/null)" != 1 ] && [ "$_w" -lt 150 ]; do
    sleep 2
    _w=$((_w + 1))
done
[ "$(getprop sys.boot_completed 2>/dev/null)" = 1 ] || exit 0
_store=/data/adb/ziyu/google-font-fallback
for _jf in "$_store"/user-*.json; do
    [ -f "$_jf" ] || continue
    _u=${_jf##*/user-}
    _u=${_u%.json}
    case "$_u" in ''|*[!0-9]*) continue ;; esac
    pm enable --user "$_u" com.google.android.gms/com.google.android.gms.fonts.provider.FontsProvider >/dev/null 2>&1 || true
    pm enable --user "$_u" com.google.android.gms/com.google.android.gms.fonts.update.UpdateSchedulerService >/dev/null 2>&1 || true
    rm -f "$_jf" "$_store/user-$_u.mounts" 2>/dev/null || true
done
rm -f "$SELF" 2>/dev/null || true
EOF_ZIYU_GMS_RESTORE
    chmod 0755 /data/adb/service.d/ziyu-gms-restore-once.sh 2>/dev/null || true
fi
# Undo the Ziyu VFS rule this module may have written into Hybrid Mount.
# Only restore when the live config still carries our marker; otherwise the
# user edited the file afterwards and their version wins.
for _hybrid_cfg in \
    /data/adb/hybrid-mount/config.toml \
    /data/adb/modules/hybrid_mount/config.toml \
    /data/adb/modules/meta-hybrid_mount/config.toml \
    /data/adb/modules/hybrid-mount/config.toml; do
    [ -f "$_hybrid_cfg" ] || continue
    command grep -Eq 'ziyu-vfs-rule|ziyu-luoshu-vfs-rule' "$_hybrid_cfg" 2>/dev/null || continue
    _hybrid_backup="$_hybrid_cfg.ziyu-backup"
    [ -f "$_hybrid_backup" ] || _hybrid_backup="$_hybrid_cfg.luoshu-backup"
    [ -f "$_hybrid_backup" ] && [ ! -L "$_hybrid_backup" ] || continue
    cat "$_hybrid_backup" > "$_hybrid_cfg" 2>/dev/null && rm -f "$_hybrid_backup"
done
[ ! -f "$MODDIR/common/apatch_boot_prepare.sh" ] || {
    . "$MODDIR/common/apatch_boot_prepare.sh" && ziyu_apatch_hook_remove
} || exit 1
if [ -f "$MODDIR/common/font_preload_helper.sh" ]; then
    . "$MODDIR/common/font_preload_helper.sh"
    ziyu_preload_helper_remove || {
        echo '字域：自有字体预加载组件的移除标记写入失败。' >&2
        exit 1
    }
fi
. "$MODDIR/.ziyu-runtime/compat/v227/uninstall.sh"
