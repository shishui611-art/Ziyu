# 字域 v1.6.7

对比上一版本 **v1.6.6** 的主要更新（基于 OnePlus PJD110 / ColorOS V17.0.1 / Android 17 / SukiSU Ultra + hybrid-mount 实机诊断抓包定位修复）：

## 修复与改进

- **修复应用彩色/部首缺字改色字体时在 76%–95% 阶段必现失败（`暂存字体在映射补齐期间发生变化：SysFont-Regular.ttf`）**：
  - 根因：`common/font_color_compat.py` 的 `repair_staged_aliases` 会把暂存区里共享同一 inode 的多个硬链接字体槽位按完整 `file_identity`（含 `st_ctime_ns`）归为一组并逐个 `os.replace` 替换。但在 Linux/f2fs 文件系统下，替换组内第 1 个硬链接时会解除该硬链接、递减原 inode 的 `st_nlink` 并立即更新原 inode 的 `st_ctime_ns`，导致循环到第 2 个硬链接（如 `SysFont-Regular.ttf`）时 `file_identity(target.stat()) != ident` 必然误触发异常，致使 ColorOS / HyperOS / OriginOS 暂存生成全部中止回滚。
  - 修复：在替换任何槽位前，先对同组全部槽位完成一次完整 `file_identity`（含精确 `st_ctime_ns`）核验，确认 `repair_file_cmap` 期间未被外部改动；逐个替换时继续实时核验 `(st_dev, st_ino, st_size, st_mtime_ns, st_mode)` 完全一致且 `st_ctime_ns` 单调不回退（仍可立即拦截任何外部覆写或文件调包）；同时对扫描路径去重，并将 `tmp_path` 权限调整前置为单次 `chmod`（仅复制回退分支再次 `chmod`）。
- 完整保留 `v1.6.6` 组合字体防丢符号、空轮廓双向拦截、静态基底缺失符号补写、共享别名与 TrueType 复合字形保护、空占坑 `cmap` 清理及 TTC 选面优化。

## 剩余限制与待验证项

- 本次修改已完成 Python 语法编译检查（`py_compile`）、导入检查、Gradle `:app:assembleRelease` 正式签名编译以及 `verify_delivery.py` APK 与模块包完整性校验。
- 真机上应用该彩色字体（如 `1.ttf`）完成映射补齐并重启生效的端到端验收，以及 `v1.6.6` 组合字体防丢符号与酷安字库基准覆盖验收，均待安装至手机后实机验证。
