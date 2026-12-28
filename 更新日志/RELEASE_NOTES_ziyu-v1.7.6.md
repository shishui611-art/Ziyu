# 字域 v1.7.6

对比上一版本 **v1.7.5**，本次基于 `vivo/V2352A`（Android 16 / KernelSU 无元模块）诊断日志 `Ziyu-diagnostic-20261221-185614.txt` 及交互需求，修复了 `/system/etc` 扫描超限、`/data/vfonts` 桥接路径缺失、软重启窗口 `zygote_secondary:running` 误拦，以及开启临时 Root 后主页待重启按钮仍显示“立即重启”/“选择重启方式”的问题。

## 修复与改进

1. **修复 `/system/etc` 字体 XML 扫描达到 8192 项上限（`common/font_scan_profile.py`）**
   - `Ziyu-diagnostic-20261221-185614.txt` 中 `logs/font-inventory.log` 报 `目录扫描达到 8192 项上限：/system/etc`，导致原厂字体清单缺失（`inventory=missing`、`slotTotal=0`）并回退 `legacy`。
   - 新增 `NON_FONT_ETC_DIRS` 剪枝已知大型非字体系统配置目录，`xml_files()` 改为独立有界遍历（`depth=4, limit=65536`），同时保留 `walk()` 原有签名与上限供 `stock_font_snapshot.py` 使用。

2. **允许 OriginOS `/data/vfonts` 符号链接桥接（`common/font_inventory.py`、`common/font_route_verify.py`、`common/stock_font_link_evidence.py`）**
   - 诊断日志显示 `/system/fonts/VivoFont.ttf` 指向 `/data/vfonts/VivoFont.ttf`，此前仅放行 ColorOS `/data/format_unclear/font`，导致快照状态停留在 `partial` 并产生警告。
   - 现将 `/data/vfonts` 加入 `DATA_FONT_LINK_ROOTS`、`stock_link_routes()` 的 `bridge_roots`，并将 `original_links()` 适用范围扩展至 `originos`；依然严格要求符号链接最终解析回已验证的只读系统字体分区普通文件。

3. **兼容软重启窗口内非 `app_process` 的 `zygote_secondary` 残留服务（`common/soft_reboot_window.sh`、`emulated-soft-reboot.sh`）**
   - 诊断日志中两次软重启均因 `post-stop readiness failed: service-not-stopped:zygote_secondary:running` 中止，`post-fs-data.sh` 提前退出，导致 `Minecraft` 待生效负载停在 `prepared`、`post-mount` 记录 `early-hook-missing`。
   - 现新增 `_zsw_zygote_secondary_is_app_process()`：在主 `zygote` / `zygote64` 已确认 `stopped` 且 `init.svc_debug_pid.zygote_secondary` 与 `PPid=1` 的 `app_process*` 均未运行时，放行非 `app_process` 的 `zygote_secondary=running` 并记录诊断注记；同时将默认等待上限从 2 秒（8 次）延长至 5 秒（20 次），并在失败日志中输出 `zygote`、`zygote_secondary` 状态与进程路径。

4. **临时 Root 模式主页直接显示“内核软重启”（`HomeScreenContent.kt`、`ZiyuViewModel.kt`、`DeviceAcceptanceGuide.kt`、`TempRootPage.kt`、`SettingsHubScreen.kt`、`ZiyuAppShell.kt`）**
   - 开启临时 Root 模式后，主页待重启按钮文案从“选择重启方式”调整为“内核软重启”，点击直接进入软重启确认弹窗；软重启清理失败时仍保持优先提示“普通重启”。
   - 验收指南弹窗同步按临时 Root 状态显示“内核软重启”及对应说明；设置页读取或切换临时 Root 开关时即时更新主页状态。

## 已知限制

- 若目标设备 `zygote_secondary` 在 `stop` 后仍是真实的 Android `app_process*` 进程，或主 `zygote`/`zygote64` 尚未 `stopped`，软重启就绪检查仍会按安全边界拦截并输出详细状态与 `sec_pid`/`sec_exe`。
- 本次构建与交付检查在 Windows 本地完成，未连接目标真机执行刷入、软重启、字体切换或扫描实测。

## 待验证项

- 本轮尚未取得运行本地回归测试套件的授权，需在用户确认后运行。
- 待真机验证项：
  1. `vivo/V2352A`（OriginOS / Android 16 / KernelSU）：验证 `/system/etc` XML 扫描生成完整 `device_font_inventory.json`、`VivoFont.ttf` 经 `/data/vfonts` 解析且无异常告警。
  2. 同机型验证 `ksud soft-reboot` 下 `logs/soft-reboot.log` 中的 `post-stop window note` 或 `sec_pid`/`sec_exe` 诊断信息、软重启后 `Minecraft` 负载成功激活并核验挂载。
  3. 验证设置页开启/关闭“临时 Root”后，主页待重启按钮即时切换为“内核软重启”/“立即重启”，且点击行为与确认弹窗文案一致。
  4. 酷安 `coolapk-53620096-r1` 固定字库基准覆盖验收。
