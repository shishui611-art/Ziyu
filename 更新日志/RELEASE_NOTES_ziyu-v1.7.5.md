# 字域 v1.7.5

对比上一版本 **v1.7.4**，本次结合四份实机诊断日志（`20261202` OPPO PKJ110 v1.7.0 / APatch 11289、`20261206` Redmi 26048RP6AC v1.7.1 / HyperOS 4.0、`20261210` OPPO PMA110 v1.7.3 / ColorOS 17 / KernelSU 3.3.1 + meta-overlayfs、`20261216` OnePlus PLK110 v1.7.0 / ColorOS 16 / SukiSU Ultra 4.2.0 + mountify），修复了 SELinux loop 镜像挂载拦截、软重启 zygote PID 校验误报、状态槽位计数归零以及日志/打包重复问题。

## 四份日志核对范围

- `20261202`（v1.7.0，OPPO PKJ110 / APatch + NoMount）：APatch 预挂载 `common` 软链接拒检、F2FS casefold 重复重试、`lower-private` 误报、`.ttc` 计数与 `slotRom` 为空均已在 `v1.7.1` 修复。
- `20261206`（v1.7.1，Redmi 26048RP6AC / HyperOS 4.0 + NoMount）：系统默认字体待机状态正常；`meta_usable=0` 搭配 `nomount-provider-ready` 为既定设计，本次未变更。
- `20261210`（v1.7.3，OPPO PMA110 / ColorOS 17）：`ro.miui.ui.version.code=816` 导致误入 HyperOS 分支及截断 `vmtx` 表导致切换失败均已在 `v1.7.4` 修复。
- 以下为本次 **v1.7.5** 针对 `20261210` 与 `20261216` 仍存在的实机故障完成的修复：

## 修复内容

1. **修复 Enforcing SELinux 下 ext4 兼容镜像 loop 挂载被拒（`common/mount_overlay_layer.sh`）**
   - 在 `20261210` 与 `20261216` 日志中，`/data/adb/ziyu/self-mount/work/overlay-system-fonts.img` 继承 `/data/adb` 的 `u:object_r:adb_data_file:s0` 标签，内核 loop 线程（`u:r:kernel:s0`）读取时报 `avc: denied { read }` 与 `I/O error`，导致 OverlayFS 磁盘兼容层失败并退回目录镜像复制。
   - 新增 `_ziyu_overlay_apply_loop_label()`：在 `mke2fs` 格式化之后按 Root 管理器先尝试 `u:object_r:ksu_file:s0`（KernelSU/SukiSU/FinaSU）或 `u:object_r:magisk_file:s0`（Magisk），若首次 loop 挂载仍失败则自动轮换回退标签重试一次（APatch 保持原标签优先、失败再补试）。

2. **修复 `meta-overlayfs/modules.img` SELinux 写入被拒导致早挂载回退（`common/mount_backend_runtime.sh`）**
   - 在 `20261210` 日志中，`_lbr_prepare_overlay_provider_image()` 在 `post-fs-data` 挂载 `/data/adb/modules/meta-overlayfs/modules.img` 时，该文件尚未被 `meta-overlayfs` 重标（仍为 `u:object_r:system_file:s0`），导致 `u:r:kernel:s0` 触发 `avc: denied { write }` 与 `provider-content-image-prepare-failed` 并回退到自挂载。
   - 现改为最多两次尝试：首次 `rw` loop 挂载或可写性校验未通过时，安全卸载本次己方挂载后检查该普通镜像文件当前标签若为 `system_file` 或 `adb_data_file`，将其重标为 `u:object_r:ksu_file:s0` 并立即重试一次。

3. **修复自挂载及 `meta-overlayfs` 场景 `slotTotal=0`（`common/app_status.sh`）**
   - 在 `20261210` 日志中，自挂载直接从 `$MODDIR/.ziyu-payload` 挂载而 `$MODDIR/system/fonts` 为空，导致状态接口输出 `slotTotal=0`，使首页槽位覆盖卡片隐藏。
   - 现改为优先统计 `$MODDIR/.ziyu-payload/*/fonts/*.{ttf,otf,ttc}`（热挂载时统计 `$_zlc_source/*/fonts/`），仅在为 0 时回退统计 `$MODDIR/system/fonts/`；系统默认字体无负载时仍保持 `0`。

4. **修复 KernelSU 软重启 zygote PID 校验误报与旧 PID 空白（`common/soft_reboot_verify.sh`、`emulated-soft-reboot.sh`）**
   - 在 `20261216` 日志中，`pid_wrap` 已将进程号回绕至 `300~335`（实际 `zygote64` PID 为 `364`），但 `soft_reboot_verify.sh` 仅按 `pidof zygote64 zygote` 顺序匹配第一个 `/system/bin/app_process*` 即 `break`，误把 `zygote` 刚派生的应用子进程（`PID > 5000`、`PPid == zygote_pid`）当成 zygote 主进程，导致 5 次误报 `zygote-pid-above-4999`。同时 `emulated-soft-reboot.sh` 按 `init.svc.<name>` 同名执行 `pidof`，在 `init.svc.zygote` 对应进程名为 `zygote64` 的设备上采集不到 `old_zygote_pid`。
   - 现对 `pidof zygote64 zygote` 全部候选逐一校验 `/proc/<pid>/exe` 与 `/proc/<pid>/status` 中 `PPid == 1`，优先取最低 `app_process64` PID（兜底最低 `app_process*` PID），且失败日志保留 `new_pid` 便于排查。

5. **消除无旧自挂载时的重复清理日志、误报安全模式日志与重复 `licenses/licenses/` 目录**
   - `common/mount_self_atomic.sh` 的 `ziyu_self_stale_assets_cleanup()` 仅在存在旧自挂载账本或工作目录时清理并写入 `logs/self-mount.log`，空目录直接静默 `rmdir` 返回。
   - `common/boot_ota_guard.sh` 在无安全模式标记时不再误记 `safe-mode marker remains`。
   - `scripts/build.sh` 与 `scripts/build_debug_fast.sh` 复制清单目录时使用 `"$ROOT/$path/."`，消除模块 ZIP 内的 `licenses/licenses/` 重复嵌套目录。

## 已知限制

- 若设备 SELinux 策略同时禁止 `kernel:s0` 读取/写入 `ksu_file` 与 `magisk_file`（极少数定制内核策略），`mount_overlay_layer.sh` 仍会按既定链条回退至目录镜像 bind（`_ziyu_mirror_mount_dir`）。
- 本次构建与交付检查在 Windows 本地完成，未连接目标真机执行开机/软重启/切换实测。

## 待验证项

- 本次尚未取得运行本地自动化回归测试套件的授权，需在用户确认后运行。
- 待真机验证项：
  1. `OPPO/PMA110`（ColorOS 17 + KernelSU + `meta-overlayfs`）：验证 `modules.img` 重标后 `provider-content-image` 就绪、自挂载 ext4 兼容层 loop 挂载不再报 `avc: denied` / `EIO`、`slotTotal > 0` 显示，以及结合 `v1.7.4` 补丁完成 `/sdcard/ziyu/fonts/100.ttf` 切换。
  2. `OnePlus/PLK110`（ColorOS 16 + SukiSU Ultra + `mountify`）：验证软重启不再误报 `zygote-pid-above-4999`、能正常记录 `zygote_service` 与 `old_zygote_pid`、`self-mount.log` 不再每次重启重复写入空清理记录，以及模块 ZIP 无 `licenses/licenses/` 嵌套。
  3. 酷安 `coolapk-53620096-r1` 固定字库基准覆盖验收。
