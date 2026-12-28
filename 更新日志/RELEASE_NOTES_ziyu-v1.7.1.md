# 字域 v1.7.1

对比上一正式版本 **v1.7.0**（基于 OnePlus PJZ110 / ColorOS V17.0.0 / Android 17 / KernelSU 3.4.2 / NoMount v2.3.1 (785) 与 OPPO PKJ110 / ColorOS V17.0.0 / Android 17 / APatch 11289 / NoMount v2.3.1 (797) 两份实机诊断日志定位修复）：

## 修复与改进

- **优化 ColorOS / OriginOS / HyperOS 字体切换引擎选路**：
  - 定制系统原厂 XML（如 ColorOS 的 `wght=1000` 与 `Roboto` 100–900 斜体声明）会使通用引擎在常规中文字体上触发前置拦截。现调整 `common/universal_font_cutover.sh`，当 `romKind` 为 `coloros`、`originos` 或 `hyperos`（且未设置 `ZIYU_FORCE_UNIVERSAL=1`）时直接启用已完备的主力生产引擎 `physical-safe-v1`（支持原生 HarfBuzz 实例化、`native-cff-v1` TTC 合成、全槽位扩展、防裁切与彩色字体），消除首次从默认字体切换时的额外试探耗时与兼容提示；通用/AOSP 机型仍保留通用引擎优先。
- **修复 APatch 预挂载失效导致每次开机回退自挂载**：
  - `customize.sh` 与 `post-fs-data.sh` 为降低 NoMount 扫描耗时把 `common` 移入 `data/common` 并留下相对软链接 `common -> data/common`，此前 `common/apatch_boot_prepare.sh` 的 `_zap_module_safe` 拒绝 `common` 为软链接，导致 `/data/adb/post-fs-data.d/ziyu-apatch-pre-mount.sh` 在每次开机时静默退出，NoMount 扫描阶段读不到已发布的下一代负载。
  - 现让 `_zap_module_safe` 验证 `common -> data/common` 相对软链接目标合法（`config`、`logs`、`.ziyu-state` 保持非软链接校验），新增 `_zap_env_apatch` 放宽 APatch 环境变量判断并补充跳过原因日志；`post-fs-data.sh` 在检测到缺少预挂载回执时自动补装/更新 APatch 预挂载钩子以便后续重启生效。
- **修复 APatch + NoMount 时序竞态与冷启动误报**：
  - `common/mount_backend_runtime.sh` 在 `service` 阶段若遇到 `/data/adb/nomount/.booting` 信号文件仍在写入，先有界等待最多 10 秒再继续核验。
  - 冷启动进入 `[RE-DETECT]` 回收旧自挂载分支前要求 `ZIYU_BACKEND_BOOT_ID` 与当前启动一致，避免跨冷启动误打旧自挂载回收日志。
- **优化 APatch 自挂载兼容与 F2FS 重试耗时**：
  - `common/mount_self_backend.sh` 按 Root 管理器设置 OverlayFS 设备标识（APatch 使用 `APatch`、Magisk 使用 `overlay`、KernelSU 系列保留 `KSU`）；检测到内核拒绝 F2FS casefold 后立即停止重复参数尝试并转入 ext4 下层兼容层；`_ziyu_capture_lower_dir` 优先静默尝试 BusyBox `--make-private` 再回退 Toybox `-o private none`，消除每次启动无谓的内核错误与 dmesg 转储。
  - `common/mount_self_fallback.lib` 与 `common/mount_provider_reload.sh` 补充 `/data/adb/ap/bin/busybox` 与 `/data/adb/ksu/bin/busybox` 路径回退。
- **修复系统默认字体或自挂载启动后 KernelSU 软重启判定失败（`nomount-provider-owned-rule-cleanup-unconfirmed`）**：
  - 扩展 `emulated-soft-reboot.sh` 的 `_soft_nomount_kernel_absent_this_boot` 严格失败关闭条件：无私域 NoMount 规则账本、当前 `boot_id` 一致、`selected_backend` 与 `active_backend` 均非 `external`、`meta_result` 未执行外部挂载，且实时找到的 NoMount CLI 经 `ziyu_nomount_kernel_probe` 确认内核接口无响应时放行软重启；内核驱动在线或缺少 CLI 无法证实时保持拦截。
  - 同步修正 `common/mount_backend_runtime.sh` 在 `self` 分支探针失败时的 `META_READY=0` 回写，以及 `boot-completed.sh` 在 `font-payload-next.conf` 待重启期间对未激活兼容字体的误报警告。
- **修正槽位统计口径并增强 NoMount / APatch 诊断可观测性**：
  - `common/app_status.sh` 与 `common/slot_coverage.sh` 将 `*.ttc` 计入 `slotTotal` 与已发布字体数量；`ziyu_slot_coverage_expand` 与 `common/legacy_v14_4/font_switch_safe.sh` 显式传入并更新 `slot-coverage.conf`，补齐主页 `slotRom` 显示。
  - `common/nomount_rule_json.py` 的 `suite_rules` 支持任意顺序的 `(public)`、`[UID: N]` 与 `(deleted)` 尾部标记并在解析异常时输出具体错误到 `stderr`；`common/mount_nomount_backend.sh` 在规则清理各退出点写入 `logs/mount-backend.log`。
  - `DiagnosticExportUi.kt` 与 `common/diagnostic_bundle.sh` 新增采集 `[apatch-pre-mount-hook]` 及 `/data/adb/nomount/.runtime/boot.log`。

## 当前限制与待完成项

- 本版本已使用既有正式签名（`CN=Ziyu Release`，证书 SHA-256 `ebfd6167fe727ab3ada7dd5cf44dc3d3c345812fab4f6d5699f69ea572688468`）生成可安装 Debug APK 与同签名内置模块 ZIP（`dist/20261203-143921-v1.7.1-debug/`）。
- 本地功能回归测试、APatch + NoMount 预挂载与自挂载真机验证、NoMount 内核在线场景下的 KernelSU 软重启全链路、以及酷安 `coolapk-53620096-r1` 固定字库基准覆盖均待后续实测验证。
