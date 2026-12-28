# 字域 v1.7.2

对比上一版本 **v1.7.1**，本次聚焦开机热路径性能、通用编译器内存占用与 App 预览交互流畅度优化，并修复状态脚本与遗留引用缺陷：

## 优化与修复

1. **NoMount 挂载与清理批处理及 inode 去重 SHA-256**
   - `common/nomount_rule_json.py` 新增 `verify-manifest`、`batch-check-targets`、`batch-verify-pairs`、`batch-cleanup-plan` 与 `batch-verify-pairs-not-exact` 批量模式，并在读取规则列表时支持通过 `ZIYU_NOMOUNT_INPUT_FORMAT=suite` 单进程直解 Prism `nm list` 输出，免去每条规则额外启动一次 `normalize-suite`。
   - `common/mount_nomount_backend.sh` 的 `ziyu_nomount_apply` 改为单次调用 `verify-manifest`（复用 `FontDigestCache` 对同 inode 硬链接去重哈希）、单次预检目标冲突、以及在逐条写入规则与账本后单次 `batch-verify-pairs` 回读核对；`_lnm_cleanup_rows` 同样合并为单次计划与单次撤回校验。

2. **热路径文件大小读取改用 `stat -c '%s'` 优先**
   - 更新 `common/mount_manager_backend.sh`、`common/font_import.sh`、`common/font_import_compat.sh`、`common/native_import.sh`、`common/font_config_weights.sh`、`common/app_bridge.sh`、`common/font_check.sh`、`common/origin_flyme_global.sh`、`common/font_archive_export.sh`、`common/display_config_storage.sh`、`common/display_typography.sh`、`common/mount_diagnostics.sh`、`common/font_partition_compat_report.sh` 与 `common/google_font_provider_bridge.sh`，统一优先调用 `stat -c '%s'` 读取 inode 字节大小，保留 `wc -c <` 兜底，避免 Android toybox/busybox 对重定向文件全盘扫描。

3. **通用字体编译器改用懒加载打开原厂 TTC**
   - `common/universal_font_compiler.py` 的 `_open_stock_container` 与 `_copy_compiled_face_into_stock_container` 将 `TTCollection(..., lazy=False)` 改为 `lazy=True`，使未修改面在读取与保存时保持原始表字节透传。

4. **App 可变字体预览异步化与精准订阅**
   - `NativeFontPreview.kt` 将 `Typeface.Builder(...).setFontVariationSettings(...).build()` 从 Compose 主线程移入 `Dispatchers.IO`，新增 24 项 `(path, mtime, variationSettings)` 线程安全 `LruCache`，并在新字重异步生成期间保留上一帧 `Typeface` 防止预览闪烁。
   - `rememberWeightAxisInfo` 改为按 `revision` 订阅 `fontAxisRepository.successes.map { ... }.distinctUntilChanged()`，消除单字体轴加载完成广播触发整页卡片重组。

5. **字体库首次预览冷启动缓存与 `fontTools` 延迟导入**
   - `common/font_color_compat.py` 将 `fontTools` 导入移入实际解析/写回函数内，并在 `repair-preview --cache` 中按源文件 `(st_dev, st_ino, st_size, st_mtime_ns, st_ctime_ns)` 缓存“无需部首映射修补”判定；`common/app_bridge.sh` 的 `preview_export` 启用 `--cache "$MODDIR/config/preview-compat-cache"`，并在已修补分支复用输出的 `sha256`。

6. **修复 `app_status.sh` JSON 模式子进程开销与参数一致性**
   - `common/app_status.sh` 的 `json_escape` 增加纯 shell 快路径，跳过无反斜杠、双引号和换行符的字符串对 `sed`/`tr` 的外部调用；`status_emit` 的 JSON 分支改为复用位置参数 `"${26}"` 与 `"${27}"`，与 KV 分支传入的 `mount_engine "$_font_effect_state"` 保持一致。

7. **缩短 `RootShell.exec` 短命令等待延迟**
   - `RootShell.kt` 在无输出轮询阶段由固定 `50ms` 改为 `5ms -> 10ms -> 20ms -> 50ms` 渐进退避。

8. **修复 4 个现役页面误引 `legacy.RootShell`**
   - 将 `EmojiFontLibraryScreen.kt`、`FontToolsPage.kt`、`FontImportLimitCard.kt` 与 `TempRootPage.kt` 统一切换至主包 `io.github.xgl34222220.ziyu.RootShell`（恢复 `RootReplyFrame`、模块环境及旧路径兼容）；`legacy/` 源码目录暂保留未删。

9. **简化 `post-fs-data.sh` 空目录清理**
   - `post-fs-data.sh` 清理 `.ziyu-payload` 与空分区目录直接使用 `rmdir "$_pf_pdir" 2>/dev/null || true` 与 `rmdir "$MODDIR/$_pf_part" 2>/dev/null || true`，移除 `ls -A` 与 `rm -rf`。

## 待验证项

- 本次代码改动尚未在真机（KernelSU + NoMount / APatch + NoMount）实测开机 `zygote64` PID、ksud 耗时、切换耗时与 App 预览滑块帧率，也尚未运行本地自动化回归测试或酷安 `coolapk-53620096-r1` 固定字库基准验收。
