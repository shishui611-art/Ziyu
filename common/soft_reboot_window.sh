#!/system/bin/sh
# Read-only readiness for KernelSU's post-stop callback, not process-name guessing.
_zsw_zygote_secondary_is_app_process() {
    _zsw_sec_pid=''
    _zsw_sec_exe=''
    _zsw_dbg_pid=$(getprop init.svc_debug_pid.zygote_secondary 2>/dev/null)
    case "$_zsw_dbg_pid" in
        ''|*[!0-9]*) ;;
        *)
            _zsw_sec_pid="$_zsw_dbg_pid"
            _zsw_sec_exe=$(readlink "/proc/$_zsw_dbg_pid/exe" 2>/dev/null)
            case "$_zsw_sec_exe" in
                */app_process|*/app_process32|*/app_process64) return 0 ;;
            esac
            ;;
    esac
    for _zsw_cand in $(pidof app_process32 app_process64 app_process zygote zygote64 zygote32 zygote_secondary main 2>/dev/null); do
        case "$_zsw_cand" in ''|*[!0-9]*) continue ;; esac
        _zsw_cand_exe=$(readlink "/proc/$_zsw_cand/exe" 2>/dev/null)
        case "$_zsw_cand_exe" in
            */app_process|*/app_process32|*/app_process64)
                if [ -r "/proc/$_zsw_cand/status" ]; then
                    _zsw_cand_ppid=$(awk '/^PPid:[[:space:]]*/ { print $2; exit }' "/proc/$_zsw_cand/status" 2>/dev/null)
                    [ "$_zsw_cand_ppid" = 1 ] || continue
                fi
                _zsw_sec_pid="$_zsw_cand"
                _zsw_sec_exe="$_zsw_cand_exe"
                return 0
                ;;
            *)
                if [ -z "$_zsw_sec_pid" ] && [ -n "$_zsw_cand_exe" ] && [ -r "/proc/$_zsw_cand/status" ]; then
                    _zsw_cand_ppid=$(awk '/^PPid:[[:space:]]*/ { print $2; exit }' "/proc/$_zsw_cand/status" 2>/dev/null)
                    if [ "$_zsw_cand_ppid" = 1 ]; then
                        _zsw_sec_pid="$_zsw_cand"
                        _zsw_sec_exe="$_zsw_cand_exe"
                    fi
                fi
                ;;
        esac
    done
    return 1
}

ziyu_soft_reboot_window_ready() {
    ZIYU_SOFT_WINDOW_REASON=none
    ZIYU_SOFT_WINDOW_NOTE=none
    _zsw_sec_pid=''
    _zsw_sec_exe=''
    _zsw_init_ns=$(readlink /proc/1/ns/mnt 2>/dev/null)
    if [ -z "$_zsw_init_ns" ] || [ "$(readlink /proc/self/ns/mnt 2>/dev/null)" != "$_zsw_init_ns" ]; then
        ZIYU_SOFT_WINDOW_REASON=not-init-mount-namespace; return 1
    fi
    if [ "$(getprop sys.boot_completed 2>/dev/null)" != 0 ]; then
        ZIYU_SOFT_WINDOW_REASON=android-not-in-reload; return 1
    fi
    # ColorOS Tango's /system_ext/bin/tango_translator calls itself "zygote"
    # and may remain after Android services stop. pidof zygote
    # therefore cannot prove that the real Android zygote is still running.
    # Keep retired font files for existing mmaps; do not kill vendor services.
    _zsw_known=0
    _zsw_primary_stopped=0
    for _zsw_service in zygote zygote64 zygote32 zygote_next; do
        _zsw_state=$(getprop "init.svc.$_zsw_service" 2>/dev/null)
        case "$_zsw_state" in
            '') continue ;;
            stopped)
                _zsw_known=1
                case "$_zsw_service" in zygote|zygote64) _zsw_primary_stopped=1 ;; esac
                ;;
            *) ZIYU_SOFT_WINDOW_REASON="service-not-stopped:$_zsw_service:$_zsw_state"; return 1 ;;
        esac
    done
    _zsw_sec_state=$(getprop init.svc.zygote_secondary 2>/dev/null)
    case "$_zsw_sec_state" in
        '') ;;
        stopped) _zsw_known=1 ;;
        running)
            if [ "$_zsw_primary_stopped" = 1 ] && ! _zsw_zygote_secondary_is_app_process; then
                ZIYU_SOFT_WINDOW_NOTE="ignored-non-app-process:zygote_secondary:${_zsw_sec_pid:-none}:${_zsw_sec_exe:-unknown}"
            else
                ZIYU_SOFT_WINDOW_REASON="service-not-stopped:zygote_secondary:$_zsw_sec_state"; return 1
            fi
            ;;
        *) ZIYU_SOFT_WINDOW_REASON="service-not-stopped:zygote_secondary:$_zsw_sec_state"; return 1 ;;
    esac
    if [ "$_zsw_known" != 1 ]; then
        ZIYU_SOFT_WINDOW_REASON=zygote-service-state-unavailable; return 1
    fi
    if [ -n "$(pidof system_server zygote64 2>/dev/null)" ]; then
        ZIYU_SOFT_WINDOW_REASON=android-services-running; return 1
    fi
    return 0
}

ziyu_soft_reboot_window_wait() {
    _zsw_attempt=0
    _zsw_limit="${1:-20}"
    case "$_zsw_limit" in ''|*[!0-9]*) return 1 ;; esac
    [ "$_zsw_limit" -le 40 ] || return 1
    while ! ziyu_soft_reboot_window_ready; do
        case "$ZIYU_SOFT_WINDOW_REASON" in
            service-not-stopped:*|android-services-running) ;;
            *) return 1 ;;
        esac
        [ "$_zsw_attempt" -lt "$_zsw_limit" ] || return 1
        sleep 0.25
        _zsw_attempt=$((_zsw_attempt + 1))
    done
}
