# 字域 v1.6.5

对比上一版本 **v1.6.4** 的主要更新（基于 OnePlus PLK110 / ColorOS 16 / Android 16 / Kernel 6.12.23-4k / KernelSU 3.3.1 late-load 实机诊断日志定位修复）：

## 修复与改进

- **修复 NoMount 元模块存在但内核驱动未加载时软重启持续被拦（`softRebootState=cleanup-failed`）**：
  - 当设备安装有 NoMount 元模块但内核未提供 NoMount 运行时接口（`nomount_kernel_usable=0`、`meta_ready=0`、`meta_usable_reason=nomount-runtime-api-unavailable`）时，启动已自动回退到字域自挂载（`active_backend=self`），但 `emulated-soft-reboot.sh` 此前仍无条件要求执行 `ziyu_nomount_provider_reload_cleanup`，导致每次软重启都被 `nomount-provider-owned-rule-cleanup-unconfirmed` 拒绝。
  - 现增加严格五项失败关闭校验（无私域 NoMount 规则账本 + 当前 `boot_id` 一致 + `active_backend != external` + `meta_ready=0` 且 `nomount_kernel_usable=0` + 实时只读内核探针仍失败），仅在全部满足时跳过 NoMount 规则清理并继续完成自挂载回收与软重启。
- **修复 KernelSU `late-load` 下 `service.sh` 与 `boot-completed.sh` 并发竞态导致的双重叠加 bind**：
  - 在 `late-load` 模式中 `sys.boot_completed=1`，`service.sh` 与 `boot-completed.sh` 会并发调用 `mount_backend_runtime.sh hook service`，双方同时触发自挂载回退、日志交错、重复创建 `overlay-system-fonts.img` 并将全部 11 个字体目标双重叠加 bind 到 `/proc/1/mountinfo`。
  - 现于 `ziyu_mount_backend_hook` 入口加串行锁（`.ziyu-state/mount-backend-hook.lock`），等待首个 hook 提交状态后后续调用自动复用已验证结果；同时增强 `mount_self_atomic.sh` 的 `_ziyu_atomic_rollback` 逐层卸载同一目标上的多个字域自有叠层，确保从旧版升级时可将历史双重叠加挂载清理干净。
- **修复 4K / Linux 6.12 内核只读 loop 挂载 EROFS 返回 `[Errno 5] EIO` 导致原厂快照与扩展槽位缺失**：
  - `common/stock_readonly_view.py` 在保持原有独立只读 loop 路径优先的前提下，当 loop 挂载返回错误且严格证明当前启动无 NoMount / Hybrid VFS / FinaSU 内核重定向时，在隔离私有挂载命名空间直接只读挂载已核验的原厂块设备并检查只读与无子挂载覆盖，恢复 10 个扩展槽位（如 `OSans-RC-Regular`、`OplusOSUI-XThin`、`DroidSans`、`SourceSansPro-*Italic` 等）的原厂快照捕获、槽位兼容性校验与原厂 ROM 符号链接证据读取。
  - `common/mount_overlay_layer.sh` 将 OverlayFS ext4 兼容层镜像容量按 4 KiB 块对齐，并在格式化或挂载失败时立即清理未挂载镜像，避免残留数百 MB 空闲镜像占用 `/data`；`common/mount_diagnostics.sh` 放宽内核快照过滤词以保留 `loop` / `ext4` / `erofs` / `f2fs` / `I/O error` 相关内核日志，便于后续排查设备级 loop EIO 原因。

## 剩余限制与待验证项

- 本次修改涉及的脚本与 Python 模块已完成 `sh -n` 语法检查与 `py_compile` 编译检查；Android App 与模块包已完成正式签名 Release 编译、包名/版本/SHA-256 与模块打包清单完整性校验。
- 设备端 `loop49` 对 `/data` ext4 兼容层返回 `I/O error` 的内核根因目前被旧版日志过滤隐藏，已补齐内核快照关键词，但未在真机复测；OverlayFS 兼容层若在该内核仍被拒，会按原有回退机制以单层逐文件 bind 安全生效。
- 真机上软重启完整闭环、取消双重叠加 bind、`StockReadonlyView` 直接只读挂载原厂 EROFS 恢复 10 个扩展槽位与 `slotCompatibility` 状态，以及酷安字库基准覆盖实测，均待安装至手机后实机验证。
