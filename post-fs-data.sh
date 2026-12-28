#!/system/bin/sh
# Root-manager and Meta backend selection is centralized in one mount runtime.
set +e
MODDIR="${0%/*}"
MODULE_DIR="$MODDIR"
mkdir -p "$MODDIR/logs" || exit 1
# Userspace reboot keeps boot_id and old font routes. Resume the manager's
# cleanup hook now, after Android stopped and before any payload activation.
_sr_stage="$MODDIR/config/temporary-root-soft-reboot.conf"
_sr_boot=''; _sr_saved=''; _sr_state=''
_sr_resume=0
IFS= read -r _sr_boot < /proc/sys/kernel/random/boot_id
if [ -s "$_sr_stage" ]; then
    while IFS='=' read -r _sr_key _sr_value; do
        case "$_sr_key" in boot_id) _sr_saved=$_sr_value ;; state) _sr_state=$_sr_value ;; esac
    done < "$_sr_stage"
    if [ "$_sr_saved" = "$_sr_boot" ]; then
        case "$_sr_state" in
            cleanup-pending|nomount-cleanup-pending|failed)
                _sr_resume=1
                ;;
        esac
    fi
fi
# KernelSU may replace an updated module after its pre-stop hook. The new
# directory then lacks the old hook's volatile receipt, while NoMount's kernel
# rules still reference the replaced paths. Installation and the last backend
# receipt prove a same-kernel reload, including upgrades from older releases.
if [ "$_sr_resume" = 0 ] && [ -n "$_sr_boot" ]; then
    for _sr_origin in "$MODDIR/config/module-update-boot.conf" "$MODDIR/config/mount-backend.conf"; do
        [ -f "$_sr_origin" ] && [ ! -L "$_sr_origin" ] || continue
        _sr_origin_boot=''
        while IFS='=' read -r _sr_key _sr_value; do
            [ "$_sr_key" != boot_id ] || _sr_origin_boot=$_sr_value
        done < "$_sr_origin"
        if [ "$_sr_origin_boot" = "$_sr_boot" ] && \
           [ "$(getprop sys.boot_completed 2>/dev/null)" = 0 ]; then
            _sr_resume=1
            printf '[SOFT-REBOOT] recovering post-stop cleanup after module replacement\n' \
                >> "$MODDIR/logs/soft-reboot.log"
            break
        fi
    done
fi
if [ "$_sr_resume" = 1 ]; then
    MODDIR="$MODDIR" ZIYU_KSU_POST_STOP_RELOAD=1 \
        sh "$MODDIR/emulated-soft-reboot.sh" >> "$MODDIR/logs/soft-reboot.log" 2>&1 || exit 1
fi
# 开机阶段进程计数与耗时诊断：只读 /proc 并使用内建运算，不额外派生进程。
if [ -f "$MODDIR/common/boot_profile.sh" ]; then
    . "$MODDIR/common/boot_profile.sh"
    ziyu_boot_profile_start "$MODDIR"
    trap 'ziyu_boot_profile_end "$MODDIR" 2>/dev/null || true' EXIT
fi
# 空负载分区目录也会被发布带进模块根，先清掉。
if [ -d "$MODDIR/.ziyu-payload" ]; then
    for _pf_pdir in "$MODDIR/.ziyu-payload"/*/; do
        [ -d "$_pf_pdir" ] || continue
        rmdir "$_pf_pdir" 2>/dev/null || true
    done
fi

# 空的分区目录会让 NoMount 中止全部 VFS injection（如设备无 mi_ext）。
for _pf_part in system system_ext product vendor odm oem mi_ext cust hw_product \
    my_product my_engineering my_company my_preload my_region my_stock \
    oplus_product oplus_engineering oplus_version oplus_region; do
    [ -d "$MODDIR/$_pf_part" ] && rmdir "$MODDIR/$_pf_part" 2>/dev/null || true
    # nested-system 发布留下的空 system/<partition> 也清掉。
    [ -d "$MODDIR/system/$_pf_part" ] && rmdir "$MODDIR/system/$_pf_part" 2>/dev/null || true
done

# 新增设置统一放在 config/tools/；旧版本散落在 config/ 下的迁移过来。
mkdir -p "$MODDIR/config/tools" 2>/dev/null
for _tools_pair in "font-import-limit.conf:font-import-limit.conf" "slot_coverage_lang.conf:slot-coverage-lang.conf" "temporary-root-mode.conf:temporary-root-mode.conf"; do
    _tools_old=${_tools_pair%%:*}; _tools_new=${_tools_pair#*:}
    if [ -s "$MODDIR/config/$_tools_old" ] && [ ! -e "$MODDIR/config/tools/$_tools_new" ]; then
        mv -f "$MODDIR/config/$_tools_old" "$MODDIR/config/tools/$_tools_new" 2>/dev/null || true
    fi
done

# 恢复默认后若还有残留发布字体树（任何挂载后端），开机先强制清理回原厂。
_pf_active=''
IFS= read -r _pf_active < "$MODDIR/config/active_font.conf" 2>/dev/null || _pf_active=''
. "$MODDIR/common/emoji_payload.sh"
if { [ -z "$_pf_active" ] || [ "$_pf_active" = default ]; } && \
   ! ziyu_payload_has_emoji "$MODDIR/.ziyu-payload" && \
   ! ziyu_payload_has_emoji "$MODDIR/.ziyu-payload-next"; then
    if [ -d "$MODDIR/system/fonts" ] || [ -d "$MODDIR/product/fonts" ] || [ -d "$MODDIR/system_ext/fonts" ]; then
        if [ -f "$MODDIR/common/restore_stock_factory.sh" ]; then
            MODDIR="$MODDIR" MODULE_DIR="$MODDIR" \
                sh "$MODDIR/common/restore_stock_factory.sh" "$MODDIR" >/dev/null 2>&1 || exit 1
        fi
    fi
fi

# 临时 Root/软重启：上一次软重启清理失败时，本次不再激活负载，避免重复挂载错乱。
_soft_stage="$MODDIR/config/temporary-root-soft-reboot.conf"
_soft_boot=''
IFS= read -r _soft_boot < /proc/sys/kernel/random/boot_id 2>/dev/null || _soft_boot=''
if [ -s "$_soft_stage" ] && [ -n "$_soft_boot" ]; then
    _soft_saved_boot=''
    _soft_saved_state=''
    while IFS= read -r _soft_line || [ -n "$_soft_line" ]; do
        case "$_soft_line" in
            boot_id=*) _soft_saved_boot=${_soft_line#boot_id=} ;;
            state=*) _soft_saved_state=${_soft_line#state=} ;;
        esac
    done < "$_soft_stage"
    if [ "$_soft_saved_boot" = "$_soft_boot" ] && [ "$_soft_saved_state" = failed ]; then
        printf '[TEMP-ROOT] refusing payload activation after failed soft reboot cleanup\n' \
            >> "$MODDIR/logs/mount-backend.log"
        exit 1
    fi
fi
# NoMount 元模块的脚本接管会扫描模块根下所有 *.sh 并逐个 stat/检查；字域运行库
# 有约 160 个脚本，会把挂载阶段拖长数秒。把运行库移入 data/（NoMount 会裁剪该目录）
# 并留下同名相对符号链接：所有路径保持不变，但开机不再被逐个扫描。
if [ -d "$MODDIR/common" ] && [ ! -L "$MODDIR/common" ]; then
    if mkdir -p "$MODDIR/data" 2>/dev/null &&
       mv "$MODDIR/common" "$MODDIR/data/common" 2>/dev/null &&
       ln -s data/common "$MODDIR/common" 2>/dev/null; then
        :
    else
        [ -d "$MODDIR/data/common" ] && [ ! -e "$MODDIR/common" ] &&
            mv "$MODDIR/data/common" "$MODDIR/common" 2>/dev/null
    fi
fi
# Migration is one-shot and never unmounts live fonts or touches other modules.
if [ -f "$MODDIR/common/adb_storage.sh" ]; then
    . "$MODDIR/common/adb_storage.sh"
    ziyu_adb_storage "$MODDIR" boot || printf '[STORAGE] migration incomplete; see adb-storage.log\n' >> "$MODDIR/logs/mount-backend.log"
fi
type ziyu_boot_profile_mark >/dev/null 2>&1 && ziyu_boot_profile_mark "$MODDIR" storage

# 轻量启动：不再在开机阶段做 OTA/开机保护判定，避免拉长 zygote 前的启动窗口。
# 清理旧版本/上一轮同 boot_id 遗留的 current-boot 拦截记录，避免已放行的启动仍被状态接口判为 blocked。
rm -f "$MODDIR/config/boot-safety-current-boot.conf" 2>/dev/null || true
# 读取可选的轻量开机救砖开关；未开启时零额外进程派生。
_br_enabled=0
if [ -s "$MODDIR/config/tools/boot-rescue.conf" ] && [ ! -L "$MODDIR/config/tools/boot-rescue.conf" ]; then
    while IFS='=' read -r _br_k _br_v || [ -n "$_br_k" ]; do
        [ "$_br_k" = enabled ] && [ "$_br_v" = 1 ] && _br_enabled=1
    done < "$MODDIR/config/tools/boot-rescue.conf"
fi
# 轻量启动默认关闭自动停用；安全释放旧版本遗留且 token 完全匹配的 ota_hold 自有 disable。
if [ "$_br_enabled" = 0 ] && [ -e "$MODDIR/disable" ] && [ ! -L "$MODDIR/disable" ] && \
   [ -f "$MODDIR/config/boot-safety-disable-owner.conf" ] && [ ! -L "$MODDIR/config/boot-safety-disable-owner.conf" ]; then
    _od_schema=''; _od_kind=''; _od_token=''
    while IFS='=' read -r _od_k _od_v || [ -n "$_od_k" ]; do
        case "$_od_k" in
            schema) _od_schema=$_od_v ;;
            kind) _od_kind=$_od_v ;;
            token) _od_token=$_od_v ;;
        esac
    done < "$MODDIR/config/boot-safety-disable-owner.conf"
    if [ "$_od_schema" = ziyu-boot-disable-owner-v1 ] && [ "$_od_kind" = ota_hold ] && [ -n "$_od_token" ]; then
        _od_file_token=''
        IFS= read -r _od_file_token < "$MODDIR/disable" 2>/dev/null || _od_file_token=''
        if [ "$_od_file_token" = "$_od_token" ]; then
            rm -f "$MODDIR/disable" "$MODDIR/config/boot-safety-disable-owner.conf" 2>/dev/null || true
            printf '[BOOT-OTA-GUARD] retired stale owned ota_hold disable in lightweight boot\n' \
                >> "$MODDIR/logs/boot-ota-guard.log" 2>/dev/null || true
        fi
    fi
fi
# 极轻量可选 .booting 哨兵：仅开启后监控新字体首次开机。
if [ "$_br_enabled" = 1 ] && [ -n "${_pf_active:-}" ] && [ "$_pf_active" != default ]; then
    _br_boot_now=''
    IFS= read -r _br_boot_now < /proc/sys/kernel/random/boot_id 2>/dev/null || _br_boot_now=''
    if [ -f "$MODDIR/config/.booting-sentinel" ] && [ ! -L "$MODDIR/config/.booting-sentinel" ]; then
        _br_prev_boot=''
        IFS= read -r _br_prev_boot < "$MODDIR/config/.booting-sentinel" 2>/dev/null || _br_prev_boot=''
        _br_prev_ok=0
        if [ -n "$_br_prev_boot" ] && [ -f "$MODDIR/logs/boot-rescue-events.log" ]; then
            while IFS= read -r _br_ev || [ -n "$_br_ev" ]; do
                case "$_br_ev" in
                    *"boot=$_br_prev_boot finish"*) _br_prev_ok=1; break ;;
                esac
            done < "$MODDIR/logs/boot-rescue-events.log"
        fi
        if [ "$_br_prev_ok" = 0 ]; then
            _br_cnt=0
            [ -f "$MODDIR/config/boot-rescue-count.conf" ] && \
                IFS= read -r _br_cnt < "$MODDIR/config/boot-rescue-count.conf" 2>/dev/null || true
            case "$_br_cnt" in ''|*[!0-9]*) _br_cnt=0 ;; esac
            _br_cnt=$((_br_cnt + 1))
            printf '%s\n' "$_br_cnt" > "$MODDIR/config/boot-rescue-count.conf" 2>/dev/null || true
            printf '%s\n' "$_pf_active" > "$MODDIR/config/boot-rescue-last-good.conf" 2>/dev/null || true
            rm -f "$MODDIR/config/.booting-sentinel" 2>/dev/null || true
            if [ "$_br_cnt" -ge 2 ]; then
                _br_token="ziyu-boot-guard-v1:boot_rescue:${_br_boot_now:-unknown}:$$"
                (umask 077; printf 'schema=ziyu-boot-disable-owner-v1\nkind=boot_rescue\ntoken=%s\n' "$_br_token" \
                    > "$MODDIR/config/boot-safety-disable-owner.conf") 2>/dev/null || true
                (umask 077; printf '%s\n' "$_br_token" > "$MODDIR/disable") 2>/dev/null || true
                printf 'boot_id=%s\ncount=%s\naction=disabled\nfont=%s\n' "${_br_boot_now:-unknown}" "$_br_cnt" "$_pf_active" \
                    > "$MODDIR/config/boot-rescue-rescued.conf" 2>/dev/null || true
            else
                printf 'boot_id=%s\ncount=%s\naction=restored-default\nfont=%s\n' "${_br_boot_now:-unknown}" "$_br_cnt" "$_pf_active" \
                    > "$MODDIR/config/boot-rescue-rescued.conf" 2>/dev/null || true
                if [ -f "$MODDIR/common/restore_stock_factory.sh" ]; then
                    MODDIR="$MODDIR" MODULE_DIR="$MODDIR" \
                        sh "$MODDIR/common/restore_stock_factory.sh" "$MODDIR" >/dev/null 2>&1 || true
                fi
                printf 'default\n' > "$MODDIR/config/active_font.conf" 2>/dev/null || true
            fi
            exit 0
        fi
        rm -f "$MODDIR/config/.booting-sentinel" 2>/dev/null || true
    fi
    [ -z "$_br_boot_now" ] || printf '%s\n' "$_br_boot_now" > "$MODDIR/config/.booting-sentinel" 2>/dev/null || true
fi
type ziyu_boot_profile_mark >/dev/null 2>&1 && ziyu_boot_profile_mark "$MODDIR" ota-guard-skipped

# APatch scans providers before module post-fs-data. Its owned common hook
# runs this preparation first, including a staged modules_update installation.
if [ -f "$MODDIR/common/apatch_boot_prepare.sh" ]; then
    . "$MODDIR/common/apatch_boot_prepare.sh"
    if [ "${ZIYU_APATCH_PRE_MOUNT:-0}" = 1 ]; then
        _zap_identity && _zap_module_safe "$MODDIR" || exit 1
    elif ziyu_apatch_boot_ready "$MODDIR" "$(cat /proc/sys/kernel/random/boot_id | tr -d '\r\n')"; then
        printf '[APATCH-PRE-MOUNT] reusing preparation; provider has already scanned this generation\n' >> "$MODDIR/logs/mount-backend.log"
        MODDIR="$MODDIR" MODULE_DIR="$MODDIR" sh "$MODDIR/common/mount_backend_runtime.sh" hook post-fs-data >> "$MODDIR/logs/mount-backend.log" 2>&1
        exit $?
    elif _zap_identity; then
        printf '[APATCH-PRE-MOUNT] pre-mount receipt unavailable in post-fs-data; ensuring common hook for next boot\n' >> "$MODDIR/logs/mount-backend.log"
        ziyu_apatch_hook_install "$MODDIR" >/dev/null 2>&1 || true
    fi
fi

# Manual exclusions are checked before even activating the pending generation.
[ ! -f "$MODDIR/common/skip_mount_ownership.sh" ] || . "$MODDIR/common/skip_mount_ownership.sh"
if [ -e "$MODDIR/disable" ] || [ -e "$MODDIR/remove" ] || \
   { type ziyu_foreign_skip_mount_present >/dev/null 2>&1 && ziyu_foreign_skip_mount_present "$MODDIR"; }; then
    MODDIR="$MODDIR" MODULE_DIR="$MODDIR" sh "$MODDIR/common/mount_backend_runtime.sh" hook post-fs-data
    exit $?
fi

# 轻量启动：跳过开机原厂字体快照（改为只在安装/手动操作时执行）。
type ziyu_boot_profile_mark >/dev/null 2>&1 && ziyu_boot_profile_mark "$MODDIR" stock-snapshot-skipped

# Activate a previously prepared payload before exposing any module files.
# Recover publication under the same lock before deciding which next-state wins.
# An interrupted physical publish may still have a Universal receipt in config.
if [ -d "$MODDIR/.ziyu-state/backup/next-transaction" ] &&
   [ -f "$MODDIR/common/font_next_transaction.sh" ] &&
   [ -f "$MODDIR/common/font_switch_lock.sh" ]; then
    . "$MODDIR/common/font_next_transaction.sh"
    . "$MODDIR/common/font_switch_lock.sh"
    ziyu_font_lock_acquire "$MODDIR/.font_switch.lock" "$$" || exit 1
    ziyu_next_transaction_recover "$MODDIR"
    _pending_recovery_rc=$?
    ziyu_font_lock_release "$MODDIR/.font_switch.lock" "$$" >/dev/null 2>&1 || true
    if [ "$_pending_recovery_rc" -ne 0 ]; then
        mkdir -p "$MODDIR/logs"
        printf '[NEXT-TRANSACTION] recovery unconfirmed rc=%s; activation deferred\n' \
            "$_pending_recovery_rc" >> "$MODDIR/logs/fontswitch.log"
        exit 1
    fi
fi
type ziyu_boot_profile_mark >/dev/null 2>&1 && ziyu_boot_profile_mark "$MODDIR" transaction
UNIVERSAL_NEXT_STATE="$MODDIR/config/universal-font-next.conf"
# 没有待激活负载时跳过旧热挂载清理与激活，避免每次开机做无效工作。
if [ -s "$UNIVERSAL_NEXT_STATE" ] || [ -s "$MODDIR/config/font-payload-next.conf" ] || \
   [ -d "$MODDIR/.ziyu-payload-next" ]; then
    MODDIR="$MODDIR" sh "$MODDIR/common/font_live_switch.sh" retire >> "$MODDIR/logs/font-live.log" 2>&1 || {
        echo '字域：旧热挂载清理未确认，保留字体负载并停止本次启动切换。' >&2
        exit 1
    }
    type ziyu_boot_profile_mark >/dev/null 2>&1 && ziyu_boot_profile_mark "$MODDIR" live-retire
    if [ -s "$UNIVERSAL_NEXT_STATE" ]; then
        NEXT_BOOT_HELPER="$MODDIR/common/universal_next_boot.sh"
        [ -f "$NEXT_BOOT_HELPER" ] && . "$NEXT_BOOT_HELPER"
        type universal_font_next_boot_activate >/dev/null 2>&1 || exit 1
        universal_font_next_boot_activate >> "$MODDIR/logs/fontswitch.log" 2>&1
        _activation_rc=$?
    else
        NEXT_BOOT_HELPER="$MODDIR/common/next_boot_payload.sh"
        [ -f "$NEXT_BOOT_HELPER" ] && . "$NEXT_BOOT_HELPER"
        type ziyu_next_boot_activate >/dev/null 2>&1 || exit 1
        ziyu_next_boot_activate >> "$MODDIR/logs/fontswitch.log" 2>&1
        _activation_rc=$?
    fi
    case "$_activation_rc" in 0|2) ;; *)
        printf '[NEXT-BOOT] activation failed rc=%s; refusing to publish a different generation\n' "$_activation_rc" >> "$MODDIR/logs/mount-backend.log"
        exit 1 ;;
    esac
    type ziyu_boot_profile_mark >/dev/null 2>&1 && ziyu_boot_profile_mark "$MODDIR" activation
fi

RUNTIME="$MODDIR/common/mount_backend_runtime.sh"
V4_POST_FS="$MODDIR/.ziyu-runtime/core/post-fs-data.sh"
LEGACY_MODE="$MODDIR/config/font_runtime_legacy_v14_4.conf"
UNIVERSAL_MODE="$MODDIR/config/universal-font-runtime.conf"

# Keep the verified v2.2.7 initializer for the normal v4 payload, then let its
# core wrapper hand off to the same selector used by compatibility runtimes.
if [ ! -s "$UNIVERSAL_MODE" ] && [ ! -f "$LEGACY_MODE" ] && [ -f "$V4_POST_FS" ]; then
    sh "$V4_POST_FS"
    _ziyu_v4_rc=$?
    type ziyu_boot_profile_end >/dev/null 2>&1 && ziyu_boot_profile_end "$MODDIR"
    exit "$_ziyu_v4_rc"
fi

mkdir -p "$MODDIR/logs" "$MODDIR/config" 2>/dev/null || true
if [ -f "$RUNTIME" ]; then
    MODDIR="$MODDIR" MODULE_DIR="$MODDIR" sh "$RUNTIME" hook post-fs-data \
        >> "$MODDIR/logs/mount-backend.log" 2>&1
    _lpf_rc=$?
else
    _lpf_rc=1
    printf 'runtime-loader-missing\n' > "$MODDIR/config/mount-backend-failed" 2>/dev/null || true
fi
type ziyu_boot_profile_end >/dev/null 2>&1 && ziyu_boot_profile_end "$MODDIR"
exit "$_lpf_rc"
