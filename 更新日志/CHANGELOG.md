# 字域更新日志

## v1.7.10 · 2026-12-31

- **修复 `AppFontRuleHook` 在 Zygote 初始化阶段的空指针报错**：
  - 将 `private static final Handler WRITER = new Handler(Looper.getMainLooper())` 改为按需懒初始化 `getWriter()`，解决 LSPosed 在 `Zygote.nativeSpecializeAppProcess` 阶段加载 `AppFontRuleHook` 时因主线程 `Looper` 尚未就绪触发 `NullPointerException` 导致规则 Hook 失效的问题。
- **跨 ROM 锁屏与系统组件字体 LSPosed 接管（`LockscreenClockHook`）**：
  - 新增 `Resources.getFont(int)` 拦截，覆盖来电界面（`InCallUI`）、时钟、天气、负一屏、设置等通过 `res/font/` 加载的数字字体。
  - 扩充目标包与字体匹配规则，兼顾 **ColorOS / Realme UI / OxygenOS**、**HyperOS / MIUI**、**OriginOS**、**One UI**、**Flyme**、**MagicOS** 与 **Pixel / AOSP** 的锁屏时钟、息屏、桌面、来电、流体云、天气、电池、日历、手机管家与主题商店组件，同时排除图标、Emoji、LaTeX 公式、等宽与代码字体。
- **跨 ROM 系统应用快捷入口、全系统应用搜索与安全重启**：
  - `res/values/arrays.xml` 与 `AndroidManifest.xml` 补齐跨 ROM 推荐 `xposedscope` 与 `<queries>`；各机型自动按本机已安装情况过滤显示。
  - `common/app_bridge.sh` 新增 `list_system_apps` 只读枚举接口；`restart_app` 扩展跨 ROM 桌面与后台服务判定，并将 `com.android.phone`、`com.android.server.telecom` 列入保护名单（避免掉网；来电字体通过重启 `com.android.incallui` 生效）。
  - `UncoveredAppsPage.kt`「系统应用」标签页在常用预设下方新增按需 **「加载全部系统应用」** 入口（零初始耗时），支持任何 ROM 搜索选择、扫描与重启系统组件。
- **同步 `FontToolsPage.kt` 提示文案**为跨 ROM 通用表述。
- 对比上一正式版 `v1.7.7` 的完整发布说明见 [v1.7.10 发布说明](RELEASE_NOTES_ziyu-v1.7.10.md)。

## v1.7.9 · 2026-12-31

- **新增锁屏与息屏时钟 LSPosed 接管（`LockscreenClockHook`）**：
  - 针对 ColorOS 17（`PLK110` 实机排查）锁屏大时钟直接从 `KeyguardPersonalityClocks.apk` `assets/fonts/tunable/OPPOSans4.0.ttf` 加载、绕开 `/system/fonts/` 的机制，新增专用 `LockscreenClockHook` 并注册至 `xposed_init`、`proguard-rules.pro` 与 `xposedscope`。
  - 覆盖 `com.android.systemui`、`com.android.launcher`、`com.oplus.wallpapers`、`com.oplus.aod`、`com.coloros.alarmclock`、`com.heytap.themestore`、`com.oplus.themestore` 及 HyperOS/OriginOS/AOSP 时钟与桌面包；拦截 `Typeface.createFromAsset`、`createFromFile` 及 `Typeface.Builder` 链路，解析 `setWeight`、`setItalic` 与 `setFontVariationSettings`（含 `wght` 轴），并做有界缓存以降低预加载循环开销。
- **优化 `AppFontRuleHook` 与 DE 存储扫描兼容**：
  - 关键词模式放行含 `clock` 的字体名称（仍保留 `symbol`/`icon`/`emoji`/`fontawesome`/`material`/`dingbat` 安全排除），并同步解析 `setFontVariationSettings` 的 `wght` 轴。
  - `common/app_bridge.sh` 的 `app_font_scan` 同时支持 `/data/user_de/0/<pkg>/cache` 与 `/data/data/<pkg>/cache`，适配系统界面、系统桌面等直启存储进程。
- **新增系统应用 LSPosed 适配入口与 App 内一键重启**：
  - `AndroidManifest.xml` 增加 `xposedscope` 与目标系统包 `<queries>`。
  - `UncoveredAppsPage.kt` 与 `AppFontRulesStore.kt` 新增「锁屏与系统应用适配（LSPosed）」卡片、常用系统应用快捷选择、「普通应用 / 系统应用」分栏搜索，以及直接「重启应用」/「重启系统界面」按钮（重启 `com.android.systemui` 前弹出确认框）。
  - `common/app_bridge.sh` 新增 `restart_app <pkg> [relaunch]` 安全重启命令（`com.android.systemui` 走进程重建并等待新 PID，其余应用走 `am force-stop` 并按需重开启动页）。
  - `FontToolsPage.kt` 的「保留锁屏时钟字体」开关与 LSPosed 锁屏接管偏好双向同步，关闭保留时显示指引与「重启系统界面」入口。
- 详细说明与待验证项见 [v1.7.9 发布说明](RELEASE_NOTES_ziyu-v1.7.9.md)。

## v1.7.8 · 2026-12-29

- **修复复合字体验证卡顿在 93% 与内存峰值过高**：
  - `common/legacy_v14_4/composite_font.py` 与 `common/composite_font.py` 在 `base.save()` 后立即关闭并释放 `base` 对象，`_validate_output()` 改为 `lazy=True` 打开并校核必要 SFNT 表、表目录偏移边界、`maxp` 字形数与 `cmap` 核心字符（`中`/`A`/`1`）有效轮廓，避免对整份中文字体全表反编译造成长时间卡顿或 OOM。
- **恢复单档同源字体组合快速路径**：
  - `common/legacy_v14_4/v142_weighted_mix.sh` 在 `start_prepare_job()` 记录字体格式；单档且中文/英文/数字同源同轴、无手动微调（非 TTC）时直接复用中文准备产物作为英文和数字输入，命中 `font_mix_engine.sh` 的 `same-source` 快速路径。
- **补充组合子进程异常退出检测与日志**：
  - `common/legacy_v14_4/v142_weighted_mix.sh` 在 `worker` 与 `worker_multiweight` 轮询中监测 `config/mix_worker.pid` 存活；确认子进程已退出且未写入终态时立即记录原因、清理过期锁并标记任务失败，避免长期停留在 `running`。
  - `common/legacy_v14_4/font_mix_engine.sh` 补充 `same-source` 命中、`composite_font.py` 返回码及任务结束日志。
- **补齐组合任务诊断导出**：
  - `DiagnosticExportUi.kt` 与 `common/diagnostic_bundle.sh` 新增导出 `mix_task.conf`、`composite_progress.json`、`mix_last_error.txt` 与 `mix-finalize-state.conf`。
- 详细说明与待验证项见 [v1.7.8 发布说明](RELEASE_NOTES_ziyu-v1.7.8.md)。

## v1.7.7 · 2026-12-27

- **修复“模块会自动关闭”与默认字体下软重启拦截**：
  - 修复 `common/boot_ota_guard.sh` 中 22 处以及 `common/util_functions_core.sh` / `common/legacy_v14_4/util_functions.sh` 中 Android `mksh` 未转义 `|` 的参数展开缺陷，避免 `ota_pending` 被清空导致 `ota_hold` 永久残留并反复写入 `$MODDIR/disable`。
  - 将自动写入 `ota_hold` 禁用标记收口为显式可选（由 `config/tools/boot-rescue.conf` 控制，默认关闭），覆盖 `boot_ota_guard.sh`、`app_rom_monitor.sh` 与 `late-load.sh`；在 `post-fs-data.sh` 安全释放旧版残留且 token 完全匹配的守卫自有 `ota_hold` 禁用标记，在 `service.sh` 兼容分支补齐 `apply-verified` 与 `retire-ota-disable`。
  - `common/nomount_rule_json.py` 安全处理空输出及 `no rules` 文本，`emulated-soft-reboot.sh` 在默认字体启动且无外部后端/规则账本时放行软重启判定。
- **字体库对应卡片直接显示“应用失败”**：
  - `ZiyuViewModel.kt` 按 `fontId` 维护 `failedFontApplications` 并同步模块状态；`FontLibraryContract.kt`、`FontLibraryScreenContent.kt`、`FontLibraryRoute.kt` 与 `FontDetailsDialog.kt` 在失败字体卡片名称下方直接显示红色“应用失败”及原因摘要，详情弹窗展示完整错误文本。
- **新增“保留字体原始行距”开关与显示设置联动**：
  - `common/app_bridge.sh` 新增 `preserve_line_metrics` 配置接口，接入 `font_switch_safe.sh`、`universal_font_cutover.sh`、`hyperos_metrics_batch.py`、`coloros_metrics_batch.py`、`originos_stage_complete.py`、`font_metrics_normalize.py` 与 `universal_font_compiler.py`，开启时保留源字体 `hhea`/`OS/2`/`head`/`MVAR` 垂直度量。
  - `ZiyuViewModel.kt` 注册 `ContentObserver` 监听 `font_scale` 与 `font_weight_adjustment`，`HomeTypographyCard.kt` 在 `ON_RESUME` 自动同步 DPI 并引导单字体微调前往字体工具。
- **新增离线字体加工工具箱与真机渲染测试页**：
  - 新增 `common/font_toolbox.py`、`common/font_toolbox.sh` 与 `FontToolboxCard.kt`（另存新文件、零新增依赖），支持体检对比、冒号垂直居中、行距/字号/默认字重微调、字体瘦身、TTC/可变拆静态、标点微调与单字符着色。
  - 新增纯 App 端 `FontRenderTestSheet.kt`（零切字耗时、零模块体积），提供 100–900 九档字重与连续滑杆、三族与时钟冒号对照、`Paint.hasGlyph` 整链覆盖率实测（含酷安基准语料）。
- **升级应用内通用字体接管（LSPosed）与设置页重组**：
  - `AndroidManifest.xml` 开启 `xposedsharedprefs`，新增 `AppFontRuleHook.java` 与 `AppFontRulesStore.kt` 并集成至 `UncoveredAppsPage.kt`，支持按包名全部接管/关键词接管、调用扫描与剪贴板 JSON 导入/导出。
  - `SettingsHubScreen.kt` 将设置项重排为 5 个清晰分组（个性与提醒 / 字体与排版 / 应用兼容与排查 / 系统与安全保护 / 数据与更新），`FontToolsPage.kt` 分为 3 个区块。
- **零应用耗时优化与 README 美化**：
  - `mount_self_fallback.lib`、`mount_self_backend.sh`、`mount_self_atomic.sh` 与 `google_font_fallback_core.py` 优先单次 `mount -o bind,ro` 并增加一次性 `timeout` 探测与 8 秒超时；`theme_store.py` 增加摘要一致时的跨重启幂等跳过；`BootSafetyPage.kt` 新增默认关闭的“轻量开机救砖”哨兵开关。
  - `common/module_status.sh` 在 `module.prop` 输出简洁的一行实测状态；`uninstall.sh` 增加 Magisk 早期卸载时序的 `/data/adb/service.d/ziyu-gms-restore-once.sh` 延迟 GMS 恢复脚本；全面美化 `README.md`。
- 详细说明与待验证项见 [v1.7.7 发布说明](RELEASE_NOTES_ziyu-v1.7.7.md)。

## v1.7.6 · 2026-12-21

- **修复 OriginOS `/system/etc` 扫描触发 8192 项上限导致原厂字体清单缺失**：
  - `common/font_scan_profile.py` 新增 `NON_FONT_ETC_DIRS` 剪枝列表并将 `REVISION` 升至 `2`，`xml_files()` 改为独立有界遍历（`depth=4, limit=65536`）并跳过已知大型非字体系统配置目录；`walk()` 保持原有行为供快照逻辑复用。
- **补齐 OriginOS `/data/vfonts` 符号链接桥接支持**：
  - `common/font_inventory.py` 的 `DATA_FONT_LINK_ROOTS` 增加 `/data/vfonts`（仍严格要求经符号链接最终落回已验证的只读系统字体分区普通文件）。
  - `common/font_route_verify.py` 的 `stock_link_routes()` 将 `/data/vfonts/` 与 `/data/format_unclear/font/` 一并纳入桥接前缀校验。
  - `common/stock_font_link_evidence.py` 的 `original_links()` 扩展支持 `originos`。
- **修复 vivo Android 16 软重启清理窗口被非 `app_process` 的 `zygote_secondary` 阻断**：
  - `common/soft_reboot_window.sh` 新增 `_zsw_zygote_secondary_is_app_process()`，在主 `zygote` / `zygote64` 已停止的前提下，仅当 `init.svc_debug_pid.zygote_secondary` 及 Init 父进程下的 `app_process*` 均未运行时放行 `zygote_secondary=running`（记录 `ignored-non-app-process` 说明）；默认等待上限从 `8`（2 秒）提升至 `20`（5 秒），并保持 `40` 上限。
  - `emulated-soft-reboot.sh` 在软重启就绪窗口失败时记录 `zygote` / `zygote_secondary` 状态与候选进程路径，在放行兼容注记时同步写入日志。
- **临时 Root 模式主页重启按钮直达“内核软重启”**：
  - 开启临时 Root 模式时，`HomeScreenContent.kt` 主页待重启按钮直接显示“内核软重启”并触发软重启确认流程，`ZiyuViewModel.kt` 在无清理失败状态下直接进入软重启确认弹窗，`DeviceAcceptanceGuide.kt` 同步更新待重启说明与按钮文案。
  - `TempRootPage.kt`、`SettingsHubScreen.kt`、`ZiyuAppShell.kt` 与 `ZiyuViewModel.setTemporaryRootModeCached()` 串联状态回调，设置页读取或切换临时 Root 后立即同步主页显示。
- 详细说明与待验证项见 [v1.7.6 发布说明](RELEASE_NOTES_ziyu-v1.7.6.md)。

## v1.7.5 · 2026-12-19

- **修复 Enforcing SELinux 下 ext4 兼容镜像与 `meta-overlayfs/modules.img` loop 挂载被拒（`avc: denied` / `I/O error`）**：
  - `common/mount_overlay_layer.sh` 新增 `_ziyu_overlay_apply_loop_label()`，在 KernelSU/SukiSU/FinaSU/Magisk 环境下对新创建的 `overlay-*.img` 预先设置 `u:object_r:ksu_file:s0` 或 `u:object_r:magisk_file:s0`，并在首次 loop 挂载失败后自动按回退标签重试，避免 `adb_data_file` 触发内核 `kernel:s0` `avc: denied { read }` 与 `EIO`。
  - `common/mount_backend_runtime.sh` 的 `_lbr_prepare_overlay_provider_image()` 在 `meta-overlayfs/modules.img` 首次 `rw` loop 挂载失败后，检查镜像仍为安全普通文件且标签为 `system_file` / `adb_data_file` 时，将其重标为 `u:object_r:ksu_file:s0` 并重试一次，解决 `post-fs-data` 早于 `meta-overlayfs` 自重标导致的 `avc: denied { write }` 与回退自挂载问题。
- **修复自挂载与外部提供者下的状态槽位计数归零**：
  - `common/app_status.sh` 优先统计 `$MODDIR/.ziyu-payload/*/fonts/*.{ttf,otf,ttc}`（热挂载启用时统计 `$_zlc_source/*/fonts/`），无 `.ziyu-payload` 时保留 `$MODDIR/system/fonts/` 兜底，解决自挂载或 `meta-overlayfs` 场景 `slotTotal=0` 导致主页槽位覆盖卡片隐藏的问题。
- **修复 KernelSU 软重启 zygote PID 校验误报与旧进程采集遗漏**：
  - `common/soft_reboot_verify.sh` 与 `emulated-soft-reboot.sh` 在筛选 `pidof zygote64 zygote` 候选进程时校验 `/proc/<pid>/status` 中 `PPid == 1` 并选择最低 `app_process64` PID，过滤同名应用子进程导致的 `zygote-pid-above-4999` 误报以及 `init.svc.zygote` 与进程名 `zygote64` 不一致引起的 `zygote_service=` / `old_zygote_pid=` 空白。
- **精简启动日志并修复打包重复目录**：
  - `common/mount_self_atomic.sh` 的 `ziyu_self_stale_assets_cleanup()` 仅在确实存在旧自挂载账本或工作目录时清理并写入 `logs/self-mount.log`，空状态目录尝试 `rmdir` 后静默返回。
  - `common/boot_ota_guard.sh` 在安全模式标记不存在时不再误记 `safe-mode marker remains`。
  - `scripts/build.sh` 与 `scripts/build_debug_fast.sh` 在复制清单目录项时使用 `cp -a "$ROOT/$path/." "$STAGE/$path/"`，消除模块 ZIP 内的 `licenses/licenses/` 重复嵌套目录。
- 详细说明、四份诊断日志对照与待验证项见 [v1.7.5 发布说明](RELEASE_NOTES_ziyu-v1.7.5.md)。

## v1.7.4 · 2026-12-10

- **修复非小米设备因 MiPush/MIUI 兼容属性误入 HyperOS 分支及畸形 `vmtx` 导致切换失败**：
  - `common/util_functions_core.sh` 与 `common/legacy_v14_4/util_functions.sh` 新增 `_ziyu_inventory_rom_kind()` 与 `_ziyu_has_hyperos_system_evidence()`：结合当前构建指纹校验后的 `config/device_font_inventory.json` `romKind`、系统字体与目录标志（`/system/fonts/MiSans*.ttf`、`/mi_ext`、`/data/oplus/os`、`/system_ext/oplus` 等）以及真实品牌/厂商属性进行 ROM 冲突仲裁，防止 ColorOS 及其他非小米机型因 `ro.miui.ui.version.code` 伪装属性被误判为 HyperOS，同时防止反向伪装导致小米机型误判 ColorOS。
  - `common/hyperos_metrics_batch.py` 加固 `compact_routed_source()`：针对第三方字体 `vmtx` / `vhea` 表截断导致的 FontTools `Subsetter` 异常，先尝试丢弃竖排表（`vhea`、`vmtx`、`VORG`、`VVAR`）重试精简拉丁供体；若仍异常则清理半成品并回退保留完整供体继续走水平度量写入，避免整体切换中止。
- 详细说明与待验证项见 [v1.7.4 发布说明](RELEASE_NOTES_ziyu-v1.7.4.md)。

## v1.7.3 · 2026-12-09

- **修复 NoMount + dm-verity 内核 `loop` 挂载 EROFS 返回 `EIO` 导致组合字体及原厂只读视图失败**：
  - 新增纯 Python 用户态只读 EROFS 块设备解析与按需提取模块 `common/erofs_readonly_reader.py`（字域原创 GPL-3.0-only，未打包新增第三方库或二进制）：支持超级块/压缩配置、compact/extended inode、inline xattr、目录与软链接解析，覆盖 `FLAT_PLAIN`、`FLAT_INLINE`、`CHUNK_BASED`、`COMPRESSED_FULL`、`COMPRESSED_COMPACT`（含 `compacted_4b_initial`、`compacted_2b`、`BIG_PCLUSTER`、`INLINE_PCLUSTER` 与 `FRAGMENT_PCLUSTER`）及 `LZ4`（优先 `ctypes` 调用系统 `liblz4.so`，内置纯 Python 块解压回退）、`MicroLZMA` 与 `DEFLATE`。
  - `common/stock_readonly_view.py` 保持原有隔离只读 `loop` 挂载优先、无 NoMount 重定向时直接挂载原厂块设备其次，并在两者均不可用时（例如 `loop` 返回 `Errno 5` 且 NoMount 处于活跃状态）对 `erofs` 块设备回退使用 `ErofsBlockReader` 按需提取，并在 `close()` 中清理临时提取目录。
  - `common/stock_font_snapshot.py`（`ensure_expansion`）、`common/stock_font_link_evidence.py`（`original_links`）与 `common/font_ui_width.py`（`UiWidthFit.reference`）改为传入按需文件名或 `metadata_only=True` 读取范围提示，避免整目录/整分区解压；组合字体快照按需追踪跨分区及 ColorOS `/data/format_unclear/font` 桥接软链接（仅读取 `readlink` 目标路径，不读取 `/data` 下字体字节）。
  - 在 `scripts/module_payload_manifest.txt`、`common/legacy_v14_4/font_switch_safe.sh`（`safe_mapping_identity`）与 `THIRD_PARTY_NOTICES.md` 登记新运行文件，并新增 `scripts/erofs_readonly_reader_test.py` 单元测试文件。
- 详细说明与待验证项见 [v1.7.3 发布说明](RELEASE_NOTES_ziyu-v1.7.3.md)。

## v1.7.2 · 2026-12-03

- **NoMount 挂载与清理批处理 + inode 去重 SHA-256**：`common/nomount_rule_json.py` 与 `common/mount_nomount_backend.sh` 新增 `verify-manifest`（复用 `FontDigestCache`）、`batch-check-targets`、`batch-verify-pairs`、`batch-cleanup-plan` 与 `batch-verify-pairs-not-exact`，并在 `ZIYU_NOMOUNT_INPUT_FORMAT=suite` 下直接解析 `nm list`，消除逐规则 `sha256sum` 与重复 `ziyu-python` 冷启动。
- **热路径文件大小检测改用 `stat -c '%s'` 优先**：覆盖 `mount_manager_backend.sh`、`font_import.sh`、`font_import_compat.sh`、`native_import.sh`、`font_config_weights.sh`、`app_bridge.sh`、`font_check.sh`、`origin_flyme_global.sh` 等脚本，保留 `wc -c <` 兜底。
- **通用编译器懒加载原厂 TTC**：`common/universal_font_compiler.py` 的 `_open_stock_container` 与 `_copy_compiled_face_into_stock_container` 使用 `TTCollection(..., lazy=True)` 透传未修改面。
- **App 可变字体预览异步化与精准状态订阅**：`NativeFontPreview.kt` 将 `Typeface.Builder.build()` 移至 `Dispatchers.IO` 并加 24 项 LRU 缓存、加载期间保留上一帧；`rememberWeightAxisInfo` 改为按 `revision` 订阅并去重，避免全局广播重组。
- **预览导出冷启动缓存与 `fontTools` 延迟导入**：`common/font_color_compat.py` 延迟导入 `fontTools` 并按 `(st_dev, st_ino, st_size, st_mtime_ns, st_ctime_ns)` 缓存无需修补字体；`common/app_bridge.sh` 接入 `--cache` 并复用已输出的 `sha256`。
- **修复 `app_status.sh`、`RootShell.kt`、`post-fs-data.sh` 与 4 处 `legacy.RootShell` 误引**：`json_escape` 增加纯 shell 快路径并复用 `$26`/`$27` 参数；`RootShell.exec` 采用 `5ms -> 10ms -> 20ms -> 50ms` 渐进退避；`EmojiFontLibraryScreen.kt`、`FontToolsPage.kt`、`FontImportLimitCard.kt`、`TempRootPage.kt` 切回主包 `RootShell`；`post-fs-data.sh` 空目录清理改用 `rmdir`。
- 详细说明与待验证项见 [v1.7.2 发布说明](RELEASE_NOTES_ziyu-v1.7.2.md)。

## v1.7.1 · 2026-12-03

- **优化 ColorOS / OriginOS / HyperOS 字体切换引擎选路**：`common/universal_font_cutover.sh` 在检测到定制系统（`romKind` 为 `coloros`、`originos` 或 `hyperos` 且未设置 `ZIYU_FORCE_UNIVERSAL=1`）时，直接选用主力生产引擎 `physical-safe-v1`（含原生 HarfBuzz 字重实例化、`native-cff-v1` TTC 合成、多进程度量对齐与原厂 XML 零修改），省略因原厂 XML 要求 `wght=1000`/斜体导致的通用引擎前置试探与首次切换提示；通用/AOSP 机型保持通用引擎优先。
- **修复 APatch 预挂载失效导致每次开机回退自挂载**：`customize.sh` 与 `post-fs-data.sh` 为降低 NoMount 扫描耗时把 `common` 移入 `data/common` 并保留相对软链接 `common -> data/common`，此前 `common/apatch_boot_prepare.sh` 的 `_zap_module_safe` 拒绝 `common` 为软链接，导致 `/data/adb/post-fs-data.d/ziyu-apatch-pre-mount.sh` 在 APatch 扫描前静默失败。现改为验证 `common -> data/common` 相对软链接目标合法（`config`、`logs`、`.ziyu-state` 保持非软链接校验），放宽 APatch 环境变量识别并在日志中记录跳过原因，同时在 `post-fs-data.sh` 增加缺失预挂载入口自愈安装与日志重定向。
- **修复 APatch + NoMount 时序竞态与冷启动误报**：`common/mount_backend_runtime.sh` 在 `service` 阶段探测到 `/data/adb/nomount/.booting` 时增加最多 10 秒有界等待；冷启动进入 `[RE-DETECT]` 回收旧自挂载前校验 `ZIYU_BACKEND_BOOT_ID` 与当前启动一致，消除冷启动误打旧自挂载回收日志。
- **优化 APatch 自挂载兼容与 F2FS 重试耗时**：`common/mount_self_backend.sh` 按管理器区分 OverlayFS 设备名（APatch 使用 `APatch`、Magisk 使用 `overlay`、KernelSU 系列保留 `KSU`），在检测到内核 F2FS casefold 拒绝后立即进入 ext4 下层兼容流程而不再连续重试 3 组多余参数，并在 `_ziyu_capture_lower_dir` 优先静默尝试 `--make-private` 以适配 APatch/KernelSU BusyBox；`common/mount_self_fallback.lib` 与 `common/mount_provider_reload.sh` 补充 `/data/adb/ap/bin/busybox` 与 `/data/adb/ksu/bin/busybox` 路径回退。
- **修复状态统计口径并补齐诊断采集**：`common/app_status.sh` 与 `common/slot_coverage.sh` 将 `*.ttc` 计入已发布字体槽位数，并在 `ziyu_slot_coverage_expand` 与 `common/legacy_v14_4/font_switch_safe.sh` 中传递 `ZIYU_SLOT_TARGET_FONT` 确保写入 `slot-coverage.conf`；`DiagnosticExportUi.kt` 与 `common/diagnostic_bundle.sh` 新增采集 `[apatch-pre-mount-hook]` 及 `/data/adb/nomount/.runtime/boot.log`。
- **修复默认字体或自挂载启动后 KernelSU 软重启被误拦**：在设备安装有 NoMount 元模块但系统默认字体开机（`selected_backend=none`、`active_backend=none`、`meta_ready=1`、`nomount_kernel_usable=unknown`、`meta_result=not-run`）或已采用自挂载后，若切换字体并执行软重启，此前 `emulated-soft-reboot.sh` 仅凭 `meta_ready=0 && nomount_kernel_usable=0` 放行跳过分支，导致实机触发 `nomount-provider-owned-rule-cleanup-unconfirmed` 并跳过新字体激活。现调整为：当无私域 NoMount 规则账本、当前 `boot_id` 一致、`selected_backend` 与 `active_backend` 均非 `external`，且本地找到的 NoMount CLI 实时内核探针确认无内核驱动响应时，记录原因并放行软重启；当驱动在线或未找到 CLI 无法证实时仍严格失败关闭。
- **修复自挂载分支的 NoMount 能力状态回写与待重启期开机守卫误报**：`common/mount_backend_runtime.sh` 在 `self` 分支探针失败或缺失 CLI 时同步写入 `META_READY=0` 与原因，与 `StockReadonlyView` 及软重启校验保持一致；`boot-completed.sh` 改用 `ziyu_current_payload_font` 识别当前已挂载负载，避免 `font-payload-next.conf` 处于 `prepared` 待重启激活阶段时对未激活兼容字体触发 `字体启动证据不足`（`failure=1`）误报。
- **补齐 NoMount 规则解析兼容**：`common/nomount_rule_json.py` 的 `suite_rules` 支持行尾 `(deleted)`、`(public)` 与 `[UID: N]` 任意顺序组合并在解析异常时向 `stderr` 输出具体原因；`common/mount_nomount_backend.sh` 在 `ziyu_nomount_provider_reload_cleanup` 各退出点写入 `logs/mount-backend.log`。
- 详细说明与当前未完成项见 [v1.7.1 发布说明](RELEASE_NOTES_ziyu-v1.7.1.md)。

## v1.7.0 · 2026-11-29

- 正式发布 **字域 v1.7.0**，整合 `v1.6.1`–`v1.6.7` 全部更新：在线开源字体库（多列画廊、中国古诗词单行透明样张、主题融合与国内 GitHub 加速选路）、字体库三栏与 Emoji 字体库独立中栏、本地字体一体化详情面板重塑、组合字体多字重生成（100–900 与英数独立字重偏移）、矢量彩色文字字体全链路与部首映射自动无损补齐、组合字体防丢符号与字形保护引擎（空轮廓双向拦截、缺失符号补写、共享别名与 TrueType 复合字形保护、空占坑 `cmap` 清理与 TTC 选面优化），以及 NoMount 未就绪软重启、KernelSU `late-load` 并发重复 bind、4K/6.12 内核 EROFS `EIO` 与彩色字体硬链接 `st_ctime_ns` 误报修复。
- 对比上一正式版 `v1.6.0` 的完整发布公告见 [v1.7.0 发布说明](RELEASE_NOTES_ziyu-v1.7.0.md)。

## v1.6.7 · 2026-11-29

- **修复彩色/需部首映射补齐字体应用时因硬链接 `st_ctime_ns` 变更误报失败**：`common/font_color_compat.py` 的 `repair_staged_aliases` 在替换同一 inode 的多个硬链接暂存槽位（如 `SysFont-Regular.ttf` 等）时，首个槽位 `os.replace` 会使 Linux/f2fs 递减该 inode 的硬链接数并推进 `st_ctime_ns`，导致第二个槽位触发 `暂存字体在映射补齐期间发生变化` 误报并中止整个字体应用（ColorOS、HyperOS、OriginOS 均受影响）。现改为在开始替换前先对同组全部槽位执行完整 `file_identity` 校验，替换循环中校验 `(st_dev, st_ino, st_size, st_mtime_ns, st_mode)` 不变且 `st_ctime_ns` 不回退，并前置单次 `chmod` 与路径去重，既彻底消除硬链接误报，又不放松真实外部篡改防护。
- 完整包含 `v1.6.6` 组合字体防丢符号、空轮廓双向拦截、共享别名隔离、TrueType 复合字形组件保护与空 `cmap` 占坑清理。
- 详细说明与待测项见 [v1.6.7 发布说明](RELEASE_NOTES_ziyu-v1.6.7.md)。

## v1.6.6 · 2026-11-29

- **修复组合字体符号丢失与空轮廓反向覆盖**：新增 `common/composite_charset.py` 统一管理英数与常用符号区并同步接入 `common/composite_font.py`、`common/legacy_v14_4/composite_font.py` 与 `SlotCompat`（`common/composite_collection_build.py`）；在组合合成与应用移植双向拦截非空白字符的空轮廓供体，绝不用空白占位字形覆盖中文基底或系统原厂原本正常的符号。
- **支持静态基底安全补写缺失符号与清理空占坑映射**：当中文基底缺少英数字符或常用符号（箭头、数学运算符含减号 `U+2212` 与时间冒号 `U+2236`、分数/罗马数字、带圈字符、几何/常用符号及全角标点）而英数源具备有效轮廓时，自动向静态 `glyf` / `CFF`（含 CID-keyed OTF）基底补写字形与 `cmap`（基底已有有效符号时保留基底风格不覆盖）；合成后自动清理可见字符指向空轮廓的 `cmap` 占坑映射，恢复 Android 回退到系统字库的能力，不再显示空白或豆腐块。
- **修复共享字形槽别名冲突与 TrueType 复合字形破坏**：当中文基底多个码位或非默认 UVS 共用同一字形名，或未替换的 TrueType 复合字形（如带圈数字、分数、单位与变音字母）引用被替换的 ASCII/数字组件时，自动拆分独立字形槽或克隆保留原组件副本，消除替换引起的连带错位与符号消失。
- **补齐 v14.4 实际组合链路缺陷与 TTC 选面优化**：为 `legacy_v14_4/composite_font.py` 与 `legacy_v14_4/font_instance.py` 补回 `ensure_space_glyphs`（保障 `U+0020`/`U+2005` 空格），修复 `font_instance.py` 子集裁剪漏掉 `0xFB00–0xFB06` 连字区与常用符号区的问题；改进 TTC 选面评分优先匹配足量核心汉字（`>=3000`）与更全字库；升级组合与预处理缓存签名避免复用旧产物。
- 详细说明与待测项见 [v1.6.6 发布说明](RELEASE_NOTES_ziyu-v1.6.6.md)。

## v1.6.5 · 2026-11-29

- **修复 NoMount 内核驱动未就绪时误拦 KernelSU 软重启**：`emulated-soft-reboot.sh` 在已安装 NoMount 元模块但本轮启动自始至终 `nomount_kernel_usable=0`、`meta_ready=0`、无私域规则账本、`active_backend` 非外部提供者且实时只读探针仍无内核接口时，不再因 `nomount-provider-owned-rule-cleanup-unconfirmed` 拒绝软重启，改为记录原因并继续完成自挂载回收与软重启；若 NoMount 驱动实际在线或存在规则风险则保持严格失败关闭。
- **修复 KernelSU late-load 并发触发双倍自挂载与双重叠加 bind**：为 `mount_backend_runtime.sh` 的 `ziyu_mount_backend_hook` 增加串行锁，防止 `service.sh` 与 `boot-completed.sh` 在 `late-load` 下并发读到待验证状态而同时执行自挂载与 546 MB 镜像生成；同时增强 `_ziyu_atomic_rollback` 对同目标多叠层自有挂载的逐层安全回收，兼容从旧版本双重叠加状态升级清理。
- **修复 4K/6.12 内核 loop 挂载 EROFS 返回 `[Errno 5] EIO` 导致原厂只读视图不可用**：`StockReadonlyView` 在只读 loop 挂载失败且严格确认当前启动无 NoMount / Hybrid VFS / FinaSU 内核重定向时，于独立挂载命名空间直接只读挂载已校验的原厂分区块设备并校验无子挂载覆盖，恢复原厂字体快照（10 个扩展槽位与槽位兼容性核验）及 ROM 符号链接证据读取；同时将 OverlayFS ext4 兼容层镜像容量按 4 KiB 块对齐、失败即清理残余镜像，并在 `mount-diagnostics.log` 内核快照中补齐 `loop`/`ext4`/`erofs`/`f2fs`/`I/O error` 日志捕获。
- 详细说明与待测项见 [v1.6.5 发布说明](RELEASE_NOTES_ziyu-v1.6.5.md)。

## v1.6.4 · 2026-11-29

- **Emoji 字体库迁入字体库中栏**：字体库顶部分栏升级为「本地字体 / Emoji 字体 / 在线字体库」，将原「设置 → 字体工具」中的 Emoji 字体管理完整移植到中间分栏，支持导入 TTF/OTF/ZIP、实时彩色表情预览、应用与恢复默认。
- **本地字体点击二级菜单面板重塑**：点击本地字体卡片直接打开沿用字域自身主题的一体化底部面板，集成了「综合 / 中文 / 状态栏 / 英文 / 日韩 / 自写」即时预览与「对照系统」开关、实测覆盖率标签（常用汉字 / 标点 / 假名）、2×2 能力与文件摘要卡、折叠式「详细」内部信息区（原详细菜单改名为「详细」），同时完整保留「字库预览」「导出 TTF」「删除」与底部「应用字体 / 重新应用」全部操作。
- 详细说明与待测项见 [v1.6.4 发布说明](RELEASE_NOTES_ziyu-v1.6.4.md)。

## v1.6.3 · 2026-11-29

- **彩色文字字体全链路适配**：完整支持带矢量轮廓的 `COLR`/`CPAL` 与 `SVG ` 彩色文字字体（同时继续严格区分并保护系统原厂位图/Emoji 彩色字体）。ZIP/MTZ 导入不再将彩色文字字体当作 Emoji 忽略；应用时直走物理安全引擎并原样保留 `COLR`/`CPAL`/`glyf` 原始字节，不再触发通用引擎误报或被缺字补齐与槽位扩展守卫拦截。
- **第三方改色字体部首/兼容汉字映射自动补齐**：针对部分改色工具仅保留单字形单码位导致常用汉字落入康熙部首（`U+2F00–2FD5`）、独立部首增补（`U+2E80–2EFF`）或兼容区（`U+F900–FAFF`）的问题，在不改动用户源文件的前提下，于导入识别、覆盖校验、应用预览与暂存负载生成阶段无损补回缺失的统一汉字及 `U+00A0`/`U+2005` 空格映射。
- **字体工坊与界面适配**：字体工坊支持迁移 `COLR` v0 彩色字形（可用彩色字体作为数字/英文源给单色中文基底上色，或作为中文基底并自动清理被单色替换槽位的旧彩层）；保存后的彩色组合字体应用时跳过单色轮廓集合移植，防裁切对彩色字体自动跳过避免失败，字体详情与内部信息新增彩色字形/调色板与部首映射补齐说明。
- 详细说明与当前未完成真机验证范围见 [v1.6.3 发布说明](RELEASE_NOTES_ziyu-v1.6.3.md)。

## v1.6.2 · 2026-11-27

- **在线开源字体库多列画廊与主题融合重塑**：在线字体库现与本地字体库统一采用多列网格（默认自动双列，支持「自动 / 每行 1–4 列」切换并与本地偏好同步）；卡片改为精简克制的统一视觉层次，去除冗余标签与说明堆叠，点击卡片查看完整详情，底部保留「一键应用 / 直接应用」。
- **单行中国古诗词透明样张**：配套 `Ziyu-Fonts` 样张升级为透明底 `v2` 单行居中排版（中文字体配五言/七言古诗词名句，英数字体配简洁单行示例），在 App 内直接融合当前主题卡面底色与主文字色调，无缝适配浅色、深色、纯黑、动态取色与 Material / Miuix / COUI 三套界面风格。
- 完整保留 `v1.6.1` 组合字体多字重生成与在线开源字体库 GitHub 加速选路功能，详细说明见 [v1.6.2 发布说明](RELEASE_NOTES_ziyu-v1.6.2.md)。

## v1.6.1 · 2026-11-26

- **组合字体支持多字重生成**：组合工坊新增「单字重 / 多字重」模式切换；多字重模式支持 100–900 自由多选与「常用 3 档 / 标准 5 档 / 全套 9 档」快捷预设、英文与数字独立字重偏移（`-200` 至 `+200`）、实时预览字重切换以及配置导入导出；后端按选中档位逐档实例化（保留其他可变轴与防裁切规则）并写入准确 `OS/2` 字重与命名表，一次性发布完整多字重组合字体族。
- **在线开源字体库（GitHub Releases + Pages）**：字体库页顶部新增「本地字体 / 在线字体库」切换，内置明暗双色预览图卡片、关键词搜索与分类筛选（中文 / 英文数字 / 可变 / 多字重 / 已导入），支持一键下载校验（HTTPS + 开源协议白名单 + SHA-256 核对）并直接导入唤起标准应用确认，亦可在详情页「仅导入字体库」。
- **国内 GitHub 加速线路切换**：在线字体库内置自动选路、GitHub Pages / 直连、多条公共 GitHub 加速前缀及自定义 HTTPS 加速前缀，并支持一键测速与 7 天离线清单缓存；在线库仅收录作者维护的开源协议字体，暂不开放用户上传。
- 详细说明与当前未完成真机验证范围见 [v1.6.1 发布说明](RELEASE_NOTES_ziyu-v1.6.1.md)。

## v1.6.0 · 2026-11-23

- 正式发布 **字域 v1.6.0**，整合 `v1.5.87`–`v1.5.92` 全部更新：主题商店多镜像/详情页/试用/离线库、v6 动态壁纸、4 套内置图标与桌面/底栏图标自定义、Google 字体兼容双组件停用与只读缓存封堵、LSPosed `GoogleSansHook` 拦截、Mountify/OverlayFS 只读原厂字库修复、NoMount 软重启清理与提速优化，以及项目文档精简重写。
- 对比上一正式版 `v1.5.86` 的完整说明见 [v1.6.0 发布说明](RELEASE_NOTES_ziyu-v1.6.0.md)。

## v1.5.92 · 2026-11-23

- **Google 字体兼容升级（防 Google Sans 反复恢复）**：开启兼容后同时停用当前用户 GMS 的 `FontsProvider` 与 `UpdateSchedulerService`，清空 GMS（含 `user_de`）与 Play 商店 `files/fonts` 缓存并挂载只读空目录封堵写回；`service.sh` 开机自动复检并重新加固被 GMS 更新复活的组件，设置页新增「重新加固」按钮，停用/卸载时完整还原。
- **LSPosed 新增 Google Sans 拦截**：在用户勾选的目标应用中拦截 GMS 下载字体查询及 APK 内置 `Google Sans` / `Product Sans` 资源加载（`ContentResolver`、`FontsContract`、`Resources.getFont`、`Typeface`），保留原字重与斜体转回系统无衬线字体，自动排除代码、等宽、图标、Emoji 与时钟字体。
- **项目文档精简与更新**：清理 63 份过时历史过程文档，按简洁直白的操作导向重写 `README.md`、`docs/USER_GUIDE.md`、`docs/MOUNT_FLOW.md` 等核心说明并同步至 `v1.5.92`。
- 整合 `v1.5.87`–`v1.5.91` 全部改进（主题商店多镜像与全屏详情/试用/离线库、v6 动态壁纸、桌面与底栏图标自定义、NoMount 软重启清理与耗时优化、Mountify/OverlayFS 只读原厂字库读取修复、内置 App 覆盖更新与 OTA 首页提示）。
- 相对上一正式版 `v1.5.86` 的完整发布说明见 [v1.5.92 发布说明](RELEASE_NOTES_ziyu-v1.5.92.md)。

## v1.5.91 · 2026-11-23（本地 Debug）

- 修复 Mountify、OverlayFS、Magic Mount 或自挂载覆盖 `/system/fonts` 时，应用组合字体在第 88% 阶段报 `组合字体原厂集合逐面生成或契约校验失败`（`原厂字体资料未能补齐（1 处）`）的问题：`StockReadonlyView.pick()` 现自动跳过叠加在字体目录上的覆盖层，直接定位底层只读原厂块设备分区（支持 `erofs` 与只读 `ext4`，同时支持经 `/sys/dev/block/<major>:<minor>/uevent` 解析真实块设备并排除 `loop` 镜像）。
- 同步修复相同挂载环境下扩展槽位原厂对照全部缺失（`stock-preparation missing`）以及活动覆盖状态下重新扫描原厂清单报 `字体覆盖仍在活动且没有可验证的原厂 lower/mirror/snapshot` 的问题。
- 优化 `stock_font_snapshot.ensure_expansion()`：按需抓取原厂字体快照时跳过本机不存在且未被请求的可选 OEM 分区，减少不必要的只读 loop 挂载与卸载开销。
- 包含 `v1.5.90` 全部软重启修复、耗时优化与内置 App 覆盖提示改进。
- 本轮使用既有正式签名（`CN=Ziyu Release`）构建本地 Debug 变体，已完成语法与离线挂载解析检查及包完整性核验；Mountify/OverlayFS 真机组合字体应用结果待手机实测。

## v1.5.90 · 2026-11-23（本地 Debug）

- 修复模块覆盖升级后软重启报错 `nomount-provider-owned-rule-cleanup-unconfirmed` 的问题：`nomount_rule_json.py` 与 `mount_nomount_backend.sh` 现可识别并校验内核 NoMount 为已替换旧模块文件附带的 ` (deleted)` 标记，清理完成后正确放行新版发布与 `pid_wrap`（避免 `zygote` 高 PID 触发 ColorOS `zygote reboot by netd` 导致二次重启）。
- 优化 NoMount 软重启规则清理：保留全量计划校验、锁与回滚契约，删除后以单次全量回读替代逐条重复冷启动 Python，大幅缩短 `post-fs-data` 清理耗时；校验失败时同步清理临时计划文件，回滚跳过已删旧 inode。
- 优化同启动字体路由核验：`mount_backend_runtime.sh`（`boot-completed` 复核）与 `device_font_load_verify.sh` 在当前 `boot_id`、`payload_manifest_sha256`、`active_font` 与 `mount-backend-verification.json` 全部一致且已通过 `service` 阶段验证时直接复用本轮结果，避免同一次启动重复执行 3 遍全量哈希扫描。
- 完善模块刷写与“操作”入口的内置 App 覆盖更新流程：存在待更新标记时，点击模块“操作”按钮会先执行内置 App 覆盖更新再启动；遇证书签名不一致时直接显示明确提示，不再误报为“开机自动补装”。
- 保留 `v1.5.89` 主题商店全面升级、v6 动态壁纸与桌面/底栏图标自定义功能。
- 本轮为本地 Debug 签名构建、脚本语法检查与包完整性核验；软重启成功与实际提速幅度待手机实测。

## v1.5.89 · 2026-11-23（本地 Debug）

- 主题商店升级为多来源与多镜像自动选路，按地区与代理状态选择镜像，国内镜像不可用时自动故障转移并冷却 30 分钟；支持多自定义 HTTPS 来源与 `/health` 健康检查延迟测试。
- 商店传输层支持 `If-None-Match` / `304`、CNB 直连跳转与跨域凭证剥离、`SKM1` 预览图解密、`.verified` 校验回执与 5 秒滑动窗口速度/剩余时间估算。
- 主题商店新增全屏详情页（横滑画廊、可缩放全屏图库、Markdown 简介与更新日志、校验回执卡片）、作者主页、「我的下载」离线库、「试用」模式（跨进程重启自动恢复）、下拉刷新、分页加载、紧凑标签/排序筛选与分项勾选导入；保持免登录轻量，R18 默认隐藏可在「内容与隐私」按需开关或撤回连接同意。
- 主题包兼容升级至 v1–v6，新增全局与首页卡片动态壁纸（MP4 / WebP，WebGL 本地回环渲染，支持适配模式/自定义缩放偏移/静音/倍速/帧率；动态壁纸与液态玻璃底栏通过离屏帧快照安全协同）。
- 新增桌面应用图标与底部导航栏图标自定义：内置 4 套字域风格图标（默认图标 / 字域蓝标 / 曜黑字域 / 极简线稿，均支持 Android 13+ 图标动态取色），支持导入单图或 ZIP 图标包固定桌面快捷方式（含 ColorOS / MIUI 快捷方式权限引导），以及为首页/字体库/组合/设置自定义原色底栏图标（适配 Material / Miuix / COUI 三套界面风格并兼容 v5 主题包）。
- 本轮为本地 Debug 签名构建与包完整性检查，真机运行、动态壁纸性能及桌面图标刷新表现待手机实测。轻量启动继续关闭自动 OTA、开机保护暂停与发布全量校验。

## v1.5.87 · 2026-11-19

- 系统更新后的保护记录仍暂停模块时，首页显示需要核验原厂字库或重新应用字体，并提供「打开开机保护」。实际需要重启时显示重启入口。
- Root 管理器停用字域时，显示模块状态及重新检测入口。待应用字体仍保留。

## v1.5.86 · 2026-11-18

- FinaSU 的重启弹窗保留普通重启，并在确认内置 NoMount 支持时提供软重启选择。
- 软重启只检查待替换的字体路径、发布树和字域自己的字体镜像。模块运行文件的挂载可保留，实际残留的字体挂载继续阻止切换。
- 软重启清理失败时，首页保留待应用字体并提供普通重启。诊断日志同时记录阻止切换的挂载目标。

## v1.5.85 · 2026-11-18

- 通用字体保留原有字形比例。ColorOS 数字宽度适配只用于专用数字字体，且遵循保留锁屏时钟字体设置。连续字重及字形数据保留。
- FinaSU 的识别保留既有 Folk Mount 标识，并支持通过只读的结构化状态确认身份。实际挂载仍由系统路由校验确认。
- 待完整重启的字体显示为待生效，当前仍使用默认字体时保留该状态。诊断报告按本次启动的生效后端填写挂载方式，并附带 FinaSU 挂载模式和本次运行记录。
- 正式签名 Debug 构建和打包检查随本轮交付，功能回归和真机验收待完成。轻量启动继续关闭自动 OTA、开机保护暂停与发布全量校验。

## v1.5.84 · 2026-11-16

- 修复模块替换目录后可能丢失软重启交接记录的问题。通过安装时及上次后端的内核启动标识，在管理器重载窗口恢复字域旧规则清理，完成后再激活和发布。
- 默认字体或旧发布记录缺失时，同时依据当前选中的 NoMount 提供者核对规则，复用字域来源限制、回读及回滚。清理结果记录规则数量和字域路径。
- 修复安装阶段运行时执行权限准备过晚的问题，覆盖迁移和原厂资料扫描的首次调用。
- 诊断导出补齐升级与软重启交接记录，交付包排除手机生成的更新启动记录。
- 原始启动日志已确认系统字体映射空指针及随后 NoMount 保护，具体失效规则仍待定位。本轮源码修复、正式签名 Debug 构建与打包核对，功能回归及手机效果待验证。轻量启动继续关闭自动 OTA/开机保护暂停与发布时全量校验。

## v1.5.83 · 2026-11-16

- 修正原厂只读字库准备失败时的临时目录生命周期，创建只读 loop 失败后不遗留未登记的挂载目录，避免可选扩展异常再次触发清理失败。
- 完整初始化临时根目录后才发布可复用状态，保留已验证的原厂子集与真实清理失败时的提交保护。
- App 分享诊断报告补齐字体扩展子日志和当前度量报告。用户提供报告的实际运行版本为 v1.5.78，具体底层异常因缺少扩展子日志仍待确认。
- 正式签名 Debug 构建与打包检查随本轮交付，功能回归和手机验收待完成。轻量启动继续关闭自动 OTA/开机保护暂停与发布时全量校验。

## v1.5.82 · 2026-11-16

- 修复当前手机文字应用被“Emoji 负载文件缺失”拦住的路径。文字字体与 Emoji 独立保存选择，文字应用从已导入资源或有效旧副本保留 Emoji，旧挂载文件缺失时仍可重新准备。
- Emoji 资源不可用时，文字继续完成自身校验和提交，Emoji 页面单独提示重新应用。已选 Emoji 记录保留，导入新 Emoji 继续由用户单独点击应用。
- 文字缓存清理 Emoji 状态残留，兼容旧缓存。文字清理保留已有 Emoji 文件，Emoji 应用保留文字选择和现有验证记录。
- Emoji 选择纳入事务快照和回滚，兼容旧版未完成事务。模块升级保留独立选择记录，交付包排除用户选择数据。
- 模块升级从有效资源恢复旧 Emoji 副本，处理默认文字与残留 Emoji 记录的兼容状态，原模块和导入资源保持原样。
- 本轮仅修复、构建和制品核对，功能回归与设备效果验收待完成。轻量启动继续关闭自动 OTA/开机保护暂停与发布时全量校验。

## v1.5.81 · 2026-11-15

- 针对宽数字字体在锁屏闹钟等定宽组件里末位被裁掉的问题，对 ColorOS 系统英文与数字字体增加原厂参照比例适配。使用完整连续设计空间的数字字宽上界，保留原始字形、排版、彩色表与全部变化数据，不实例化为固定字重。
- 显示比例收紧也适用于共用这些系统字体的英文和数字。原始字体、中文主字体与锁屏专用时钟字体沿用现有处理路径。无法证明原厂参照或遇到不支持的数字排版时保留原输出并记录原因。
- 修正可选字体扩展补齐原厂字库时，命名空间、只读 loop 或文件系统操作异常会中断核心字体应用的路径。可选扫描失败时继续使用已核验的原厂子集，保留未能核验的原厂字体。输入校验、输出校验和隔离挂载清理失败仍会终止提交。
- 诊断导出补齐字体扩展子日志与当前度量报告，保留原始底层错误。
- 按用户本轮要求仅修复、构建和制品检查，功能回归与手机效果验收待完成。轻量启动继续关闭自动 OTA/开机保护暂停与发布时全量校验。

## v1.5.80 · 2026-11-15

- 设置的字体工具新增 Emoji 管理，可导入 TTF、OTF 和 ZIP 中的单份彩色 Emoji 字体，查看本地样例并应用或恢复系统默认。
- 文字与 Emoji 独立选择，统一封装到下一启动字体负载。文字切换及恢复文字默认会保留 Emoji 选择，Emoji 应用会保留待应用文字字体与组合信息，完整重启后生效。
- ZIP 导入有界读取字体条目，保留字体原始字节、彩色表与组合规则。来源哈希、输出哈希、提交回滚、开机挂载和 PID 1 路由继续校验。
- 默认文字搭配自定义 Emoji 进入现有挂载后端，模块升级继承 Emoji 字库、当前负载和待重启负载。诊断导出增加当前及待应用 Emoji 记录。
- 模块包预算调整为 14 MiB，Emoji 字体由用户单独导入。
- 本次范围覆盖系统 Emoji 字体。GMS 下载字体、应用自带 Emoji 及不同 ROM 的动态字体更新路由仍待专项适配和手机验证。
- 保留 v1.5.79 的字体库整体滚动与普通重启回执修复。轻量启动继续关闭自动 OTA/开机保护暂停与发布时全量校验。

## v1.5.79 · 2026-11-15（源码修复，待构建）

- 字体库顶部标题、搜索、分类、数量、列数排序和导入批量操作移入同一滚动网格，按现有顺序与字体卡片一起滚动。
- 普通重启请求提前分流，独立于字体存储、挂载检测和字体引擎初始化。先建立请求回执，再由现有隔离后台任务机制调用系统重启，App 等待请求回包的窗口由 4 秒调整为 15 秒。
- 回执绑定请求编号与启动标识，App 在回包超时或中断后核对本次请求，持续观察排队和调度状态。确认命令失败时保留真实错误，关机期间连接或工作进程中断时显示待确认，重启完成继续依据启动标识及已有挂载验证。
- 增加普通重启请求状态和执行日志到诊断导出，保留旧模块成功返回的兼容处理。
- 用户本轮要求先只修复源码。当前未编译、打包或执行回归与手机操作，异步请求、旧模块兼容和字体库滚动待验证。
- 轻量启动继续关闭自动 OTA/开机保护暂停与发布时全量校验。

## v1.5.78 · 2026-11-14（本地 Debug，正式签名）

- 字体库复用组合页的标题样式、字号和刷新入口，按搜索、分类、字体数量、列数与排序、导入与批量选择的顺序排列。
- 上述控件移至固定顶部区域，字体卡片及列表反馈在下方独立滚动。批量选择时操作区仍位于列数与排序下方，保留控件间距和窄屏换行。
- 保留卡片四项操作菜单、详情按需加载、自动及每行 1～4 列的本地设置和后台删除队列。
- 使用现有正式签名构建 Debug 变体。本轮仅编译、打包及制品完整性检查，本地回归和手机布局验收待完成。轻量启动继续关闭自动 OTA/开机保护暂停与发布时全量校验。

## v1.5.77 · 2026-11-14（本地 Debug，正式签名）

- 搜索框固定在字体库最上方，导入、批量选择和刷新放在搜索下方。工具区支持窄屏与大字号换行，列表滚动时继续保留搜索入口。
- 点击字体预览卡片或“选择操作”按钮先打开应用、删除、字库预览和字体详情菜单，仅选择字体详情时加载完整详情。保留应用和删除确认、当前字体恢复默认与待重启删除保护。
- 列数支持自动及每行 1～4 列，选择会保存在本地。紧凑卡片调整样例、预览字号与高度，组件和卡片之间保留间距。
- 继续使用 v1.5.76 的后台串行删除队列与失败恢复，队列在 App 进程内运行。构建使用用户现有正式签名，本轮仅编译、打包及制品检查，手机布局、操作菜单与列数验收待完成。
- 轻量启动继续关闭自动 OTA/开机保护暂停与发布时全量校验。

## v1.5.76 · 2026-11-14（本地 Debug）

- 字体库改为随屏幕宽度和系统字号调整列数的预览卡片，常规手机宽度显示两列，卡片显示字体样例、名称和详情入口。应用、单字体导出与删除放入详情，完整名称支持换行。
- 字体库直接显示导入按钮，点击即可选择文件。预览字体文件、预览文字、原厂字体添加、默认字体恢复、目录监听、备份、导出与收藏标签整理集中到设置中的字体工具。
- 顶部增加批量选择、全选和删除。确认删除后立即隐藏卡片，后台串行处理队列，可继续选择其他字体加入队列。已确认删除的记录保留删除结果，失败项恢复显示并反馈原因。
- 保留当前字体删除前恢复默认、待重启字体保护、局部删除回执、索引并发刷新保护和收藏标签恢复。后台队列由 App ViewModel 持有，切换页面继续处理，App 进程结束后重新读取实际字体目录。
- 本轮仅编译、打包和制品完整性检查，本地回归与手机界面、字号适配和后台删除验收待完成。轻量启动继续关闭自动 OTA/开机保护暂停与发布时全量校验。

## v1.5.75 · 2026-11-14（本地 Debug）

- 应用已保存的组合字体前，按本机集合目标补齐缺失或损坏的可信原厂字体快照，再执行逐面生成与契约核验。已有有效快照继续复用，采集沿用独立只读原厂视图与源变化检查。
- 自动模式在管理器启动早期核对官方 OverlayFS 元模块身份与挂载命名空间，准备其内容镜像后发布字体，随后交由管理器调度元模块原生挂载，避免镜像尚未挂载引发过早自挂载。
- 镜像准备保留来源、可写状态与命名空间核验，准备失败时仅清理本次创建的内容镜像挂载；清理未确认时停止本次挂载选择并记录失败。
- 保留字体源变化、集合证明、挂载与路由核验、事务回滚以及原生实例化优先和失败回退流程。可变字体连续字重处理沿用现有实现。
- 按用户要求本轮只修复、编译与打包，未新增或执行本地回归。组合字体应用、完整重启和内核软重启的手机验收待完成，固定字库 r1 覆盖、路由与裁切尚未实测。
- 轻量启动继续关闭自动 OTA/开机保护暂停与发布时全量校验。

## v1.5.74 · 2026-11-14（本地 Debug）

- 将独立管理器挂载选择并入自动模式，旧 manager 设置与旧 App 请求兼容迁入 auto；高级手动选择继续按用户设置执行。
- 自动模式识别 Root 管理器后使用可用元模块或管理器内置挂载；普通 KernelSU 无提供者时自动选择字域自挂载，并核验实际字体来源。
- 对抗性复核修正旧 manager 运行记录在同一启动内被复用的问题，迁移提示保留待重启状态；在启动早期重新选择实际提供者。
- 元模块明确排除字域时保留跳过状态，记录排除原因；自动切换继续保留发布、挂载、路由核验和回滚条件。
- 包含组合字体隔离目录依赖修复。手机显示、真实重启与各 Root 环境挂载待验收，本轮本地回归及交付检查结果见交付记录。
- 本轮针对性回归通过 12 个选择策略断言、Root/元模块识别、旧 manager 配置与同启动运行记录迁移、无提供者自挂载及元模块排除场景；同轮组合与状态显示回归亦通过。

## v1.5.73 · 2026-11-14（本地 Debug）

- 修复组合字体隔离运行目录缺少 ziyu_limits.py 的问题，使字体准备缓存能够导入统一大小限制组件，并继续读取用户设置。
- 修正设置页体检状态遗漏管理器挂载分支的问题，正确显示已生效或待验证的管理器挂载；切换到其他方式后清除展示中残留的旧自挂载实现。
- 自动挂载说明明确优先使用可用元模块或管理器内置挂载。当前选择逻辑继续识别 Magisk 内置 Magic Mount、APatch 原生挂载及已启用元模块。
- 保留原生字体实例化优先、失败回退、连续可变字重、源变化检查、输出校验、挂载核验和回滚流程。手机组合生成、设置显示及不同 Root 环境验收待完成。
- 本轮经授权的本地针对性回归通过：组合依赖与大小限制、三角色生成和缓存检查共 3 个用例，设置挂载状态 6 个场景，以及元模块优先与 Magisk 内置挂载识别用例。

## v1.5.72 · 2026-11-13（本地 Debug）

- 自动模式确认没有外部挂载提供者时直接选择字域自挂载，记录为正常自动选择；实际外部挂载失败后的切换继续保留调整原因与核验结果。
- 首页展示“自动 · 字域自挂载”等当前方式；挂载设置显示当前状态和待重启选择，技术原因按需展开，保存结果使用简短提示。
- 修正管理器挂载在设置详情中被显示为“未启用”的状态过滤，并保留通用重启选择文案。
- 保留字体负载、挂载和路由核验、失败回滚及自动模式的 service 阶段恢复。手机显示、真实重启和固定字库验收待完成。

## v1.5.71 · 2026-11-13（本地 Debug）

- 重启选择框标题改为“选择重启方式”，说明重启后重新加载模块并核验字体挂载结果，适用于模块更新和字体应用后的重启。
- 按本地交付规范构建 Debug APK 与内置同版 APK 的模块 ZIP，并核对版本、签名、清单和哈希。回归测试与手机弹窗验收待执行。

## v1.5.70 · 2026-11-13

- 修正正式版更新说明：使用当版简短说明，并附上与上一正式版的代码对比链接。

## v1.5.69 · 2026-11-13

- 精简正式发布流程，保留签名、版本与安装包完整性检查；发布说明汇总上一个正式版以来的更新。
- 修复苹方 TTC 默认字体面和兼容别名处理，改善“远”字粗细混杂；设备显示与完整字库验收待完成。

## v1.5.68 · 2026-11-13（正式版候选）

- 修正系统字体多字重回归夹具没有启用多字重导入选项、却断言粗体文件存在的问题；修复后用例覆盖实际设置路径。
- 包含苹方 TTC 中文字体面选择与合成兼容别名处理修复，避免“远”（U+8FDC）粗细混杂并保留全部字体面和别名关系。
- 只迁移空的旧版 skip_mount 标记，带内容的用户停用标记继续阻止挂载并保留原内容。
- 正式签名与完整发布检查由 GitHub Actions 执行；设备显示与完整固定字库验收仍待完成。

## v1.5.67 · 2026-11-13（正式版候选）

- 修正 ColorOS 静态 TTC 的合成兼容别名先命中通用集合分支的问题；先确认与规范字体同一文件，再保留别名关系并避免重复处理。
- 包含苹方 TTC 中文字体面选择修复，避免“远”（U+8FDC）因读取港版字体面而出现粗细混杂；保留可变字体连续字重处理。
- 只迁移空的旧版 skip_mount 标记，带内容的用户停用标记继续阻止挂载并保留原内容；HyperOS 回归夹具按每轮隔离暂存字体。
- 正式签名与完整发布检查由 GitHub Actions 执行；设备显示与完整固定字库验收仍待完成。

## v1.5.66 · 2026-11-13（正式版候选）

- 修正 HyperOS 浅层字体度量回归夹具复用生成文件的问题，避免被保护的时钟字体规则误删新生成别名并使正式源码检查误报。
- 包含苹方 TTC 中文字体面选择修复，避免“远”（U+8FDC）因读取港版字体面而出现粗细混杂；保留可变字体连续字重处理。
- 只迁移空的旧版 skip_mount 标记，带内容的用户停用标记继续阻止挂载并保留原内容。
- 正式签名与完整发布检查由 GitHub Actions 执行；设备显示与完整固定字库验收仍待完成。

## v1.5.65 · 2026-11-13（正式版候选）

- 修正 skip_mount 归属迁移：仅认领空的旧版标记，带内容的用户停用标记继续阻止字体挂载并保留原内容。
- 包含苹方 TTC 中文字体面选择修复，避免“远”（U+8FDC）因读取港版字体面而出现粗细混杂；保留可变字体连续字重处理。
- 本机正式证书签名 APK 与模块 ZIP 已构建；GitHub 正式签名、源码回归、Android 检查和发布结果以本版流水线为准，设备显示与完整字库验收仍待完成。

## v1.5.64 · 2026-11-13（正式版候选）

- 修正正式版状态回归场景，使用模块实际写入的待重启记录格式核对状态结果。
- 保留 v1.5.63 的模块清单源码检查修复，并包含 v1.5.62 的苹方 TTC 默认字体面修复。
- 本机正式证书签名 APK 与模块 ZIP 已构建；GitHub 正式签名、源码回归、Android 检查和发布结果以本版流水线为准，手机显示与完整字库验收仍待完成。

## v1.5.63 · 2026-11-13（正式版候选）

- 修正正式版源码检查：common 子目录中的字体槽位和 PID 回绕文件已在模块清单中登记，原检查却把它们误当成 common 顶层文件并判失败；现在只比较顶层文件，子目录条目仍逐项核对。
- 保留 v1.5.62 的苹方 TTC 默认字体面修复及此前的字体、主题恢复与重启状态改进。
- 本机正式证书签名 APK 与模块 ZIP 已构建；GitHub 正式签名、回归检查和发布结果以本版流水线为准，手机显示与完整字库验收仍待完成。

## v1.5.62 · 2026-11-13（正式版候选）

- 修复 ColorOS 读取静态 TTC 字体集合错误使用第 0 面的问题。依照中文覆盖、原字体字重和样式选取默认面，解决当前苹方“远”（U+8FDC）缺字后回退造成的粗细混杂。
- 只调整集合目录中面偏移的顺序，保留全部字体面和原始字体数据。显式指定非零字体面的路径及可变字体的连续字重处理保持现状。
- 汇总此前未进入正式版的字体槽位校验与保留、主题字体备份恢复、模块状态准确性和应用后重启流程改进。
- 已完成本机正式证书签名 APK 编译、模块 ZIP 打包、包完整性与内置 APK 一致性检查。GitHub 正式版以正式发布工作流结果为准；全量字库手机验收待完成。

## v1.5.61 · 2026-11-13（本地 Debug）

- 修复 ColorOS 应用静态 TTC 集合时直接使用第 0 面的问题。按中文覆盖与来源字重和样式选择默认面，修正当前苹方读取港版面、缺少“远”（U+8FDC）而触发回退的执行路径。
- 仅交换集合目录的字体面偏移，保留全部字体面与原始字体表；相同来源的系统别名共享一次生成结果。生成后逐字节核对目录以外的数据，保留源变化检查和现有提交、挂载验证与回滚流程。
- 有显式非零 face 索引的目标保持原有索引关系；可变集合继续走既有连续可变路径。映射器缓存身份包含字重选择依赖，更新后重新应用字体会生成新负载。
- 手机只读诊断确认当前生效文件与负载哈希一致，苹方集合第 0 面缺少“远”、第 2 面简体 Regular 包含该字。回归测试、修复后的显示和完整固定语料手机验收待执行；按项目规范构建并核对 Debug APK 与模块 ZIP。

## v1.5.60 · 2026-11-13（本地 Debug）

- 修复内核软重启清理结束写入 ready 状态时丢失 zygote 资料的问题。
- 按真实 app_process 进程核对当前 zygote PID，适配 ColorOS 服务名 zygote、进程名 zygote64 的组合。成功条件使用 PID 回绕成功和当前 zygote PID 小于 5000，旧 PID 作为诊断资料保留。
- 首页刷新可重新核对当前启动的失败记录，修正已有的资料缺失误报。手机本次读取到 PID 回绕成功、zygote64 PID 323。
- 按用户要求，本轮回归测试须另行取得明确同意。交付范围为编译、包完整性核对和已授权的手机脚本修复。

## v1.5.59 · 2026-11-12（本地 Debug）

- 修复完整重启后的旧“重启后生效”提示：按待重启标记的启动 ID 与当前启动核对；恢复系统默认字体时，以本次启动的 `not-applicable` 验证完成收敛。
- 临时 Root 应用字体并需要重启时，自动弹出底部重启选择，提供“普通重启”“内核软重启”和“稍后”；首页重启入口也展示两种方式。
- 内核软重启要求 PID 分配回绕成功，并在 Android 启动后确认新 zygote PID 与旧值不同且低于 5000；失败写入状态、日志并在首页提示。
- 已通过待重启状态与 PPID 重置专项脚本验证、修改脚本的语法检查及 Debug APK 编译和模块打包完整性检查。手机尚未安装、刷入或重启验收。

## v1.5.58 · 2026-11-12（本地 Debug）

- 修正核心槽位候选被 ColorOS 清单分组过窄的问题：依据设备发现缓存选择拉丁、CJK 和数字槽位，继续排除其它语种回退、主题装饰、TTC、Emoji/彩色和特殊样式字体；锁屏时钟遵循现有设置。修正旁遮普、奥里亚、泰谭、加拿大原住民文字及变体假名字体的槽位分类。
- 按用户已选策略允许所选字体缺少个别字符，由 Android 字体回退处理；每个位置仍须有可信原厂资料，原厂连续可变轴范围仍须由替换字体完整支持。缺少原厂资料或连续字重能力时保留原厂字体。
- 更新 `stop-that-shit` 对话表达要求至 `AGENTS.md`。
- 17 项原厂快照与扩展策略专项回归通过，修改过的 Shell 语法和 Python 编译检查通过。Debug APK 编译、模块 ZIP CRC、载荷清单、包名/版本/签名和 ZIP 内 APK SHA-256 一致性检查通过；手机尚未安装本版本。

## v1.5.57 · 2026-11-12（本地 Debug）

- 恢复“广泛发现、必要槽位替换”的保守规则：只从主系统字体及必要 CJK/日文/韩文字体组挑选；主题装饰字体、其它语言回退和锁屏时钟默认保留。每个位置继续核验当前 ROM 原厂字体、文字字符与原厂变化轴；不兼容或无法验证时保留原字体。可变字重数据完整保留。
- 删除框架软重启入口、桥接命令、运行脚本和专用状态；主页保留普通重启与 KernelSU 软重启。保留 KernelSU 停机后的有限 PID 准备。
- 修复未启用 `CONFIG_PID_NS` 的内核上 PID 准备失败：缺少 PID namespace 句柄时不再强行传入 `nsenter -p`；有句柄时仍核对或进入 init 对应命名空间。该工具只影响后续 PID 分配，不清空已有进程 PPID。
- 16 项原厂快照与槽位校验回归检查、修改脚本语法检查通过；ARM ABI PID 工具已重建并通过构建收据校验。APK 编译和 ZIP 完整性、清单、版本及内置 APK 哈希核对通过。手机安装、刷入和软重启验收尚未执行。

## v1.5.56 · 2026-11-12（待构建）

- 修复近百槽位框架切换在 45 秒内被监督器终止并回滚的问题。主任务上限 360 秒，独立恢复看护上限 480 秒，观察窗口 420 秒；保留成功即退出及失败恢复，无额外固定等待。完整框架切换待手机验证，未声称提速。

## v1.5.55 · 2026-11-12（待构建）

- 框架软重启保留 NoMount 规则，在其上验证运行时字体挂载；规则清理由管理器重载流程负责。独立命名空间的单文件绑定和哈希核验通过，完整字体切换及回滚待验证。

## v1.5.54 · 2026-11-12（待构建）

- 修复挂载传播隔离命令缺少源参数、在 Android 上错误读取 fstab 导致挂载和回滚准备失败的问题；保留传播隔离验证。手机独立临时命名空间中的修正命令及传播检查通过，完整切换待验收。
- 首页优先显示“挂载失败，请联系开发者”，失败时进入日志。当前启动框架失败且恢复事务未完成时，状态不再被待重启标记覆盖。

## v1.5.53 · 2026-11-12（待构建）

- 按用户选择扩大普通字体槽位替换范围，允许所选字体自身缺字、变体与排版能力差异，保留字体本身的可变数据。系统连续字重范围单独核验，缺少连续字重能力的槽位保留原字体。
- 修复部分原厂资料缺失导致整次扩展失败。支持 ColorOS 经 `/data/format_unclear/font` 符号链接返回系统字体的路由，从独立只读系统视图取得字体，并在缓存复用时复核中间链接。
- 本地 15 项回归检查通过。Google和音源字体通过实际扩展函数在手机临时目录生成 98 个字体文件，2 个锁屏时钟位置依当前设置保留。全部扩展文件与源字体字节一致，连续字重保持 100–900。
- 实际应用、挂载、复杂文字排版及完整语料屏幕显示待验收。所选字体自身缺字可能显示方框或改变回退结果。

## v1.5.52 · 2026-11-12（本地 Debug）

- 适配无 PID 命名空间设备的框架重启，保留挂载环境核验和恢复流程。
- 全局字体复用缓存时重新准备原厂快照并核对槽位；不再因额外符号或普通文字排版功能不完全相同而整体跳过，继续保护文字字符、变体、复杂文字排版和连续变化轴。额外符号可能与原厂不同，需实机验证。
- 修正首页刷新菜单暗色文字。实际重启和字体覆盖待手机验证。

## v1.5.51 · 2026-11-12（本地 Debug）

- 按已安装模块版本号提示 App 不匹配，展示实际版本、应用管理入口及模块内配套 APK 导出；旧模块无需新桥接命令即可导出，核对源变化、版本、包名及 SHA-256，不自动卸载或安装。三种 UI 风格共用提醒。

- 全局覆盖门禁优先于 JP/KR 内部名称，避免完整中文或组合字体被错分至仅日韩替换，继续执行现有组合角色处理。
- 不完整静态字体使用原厂布局合成常用文字；源字体支持的中文、拉丁、数字、日韩和常用符号按码位替换，缺字、专用图标和不安全字形保留原厂。保留字形依赖、布局契约和输出核验。
- 缺字补齐复用原生字形桥和批次内轮廓缓存，按实际引用获取可信原厂文件；不在开机或框架停止窗口生成。无实测耗时，不声称提速。
- 分流及生成缓存依据脚本身份和新证明版本失效，详情页不再提示只替换日韩；支持中文时优先中文预览。
- 连续可变字重、源变化检查、挂载验证和回滚保留；不完整可变字体仍保留当前字体，不静态化。未用用户源字体或手机验收，不承诺每个 App、自带字体或全部槽位均替换。

- 安装包精简：App 去掉与模块 `licenses/`、`THIRD_PARTY_NOTICES.md` 重复的嵌套 Apache 许可证文本（`META-INF/**/LICENSE.txt`），APK 5.86 MB → 5.84 MB；程序逻辑与模块载荷未改。

## v1.5.50 · 2026-11-12（本地 Debug）

- 按用户定义提供普通重启、内核软重启（KSU 请求）、框架软重启（停止 Android、挂载完整新字体、核验、有限 PID 调整、启动 Android），保留两次确认。
- 补齐框架事务临时选择 self/magic 的运行状态，复用挂载守卫和 journal 回滚；不以布尔量跳过授权，不修改保存的后端偏好，不将临时 skip 标记留到下一次普通管理器启动。
- 新字体在准备时保存源摘要；框架路径按请求号、事务标记、源变化、独立字体代和输出哈希核验，保留角色/排除元数据及全部已准备字体文件。恢复旧字体时也走同一挂载守卫。
- NoMount 清理复核现有锁拥有者与继承 FD，只删除字域拥有的规则；独立恢复任务等待有界主任务退出，再恢复未完成字体事务并启动 Android。
- 首页数量使用真实运行目录；失败或仍有待应用字体时不强行将选择的字体显示为已经验证生效。
- 包含 v1.5.49 的原厂快照按需补齐、主页菜单、主题商店黑白文字与管理器挂载名称简化。源码语法解析、APK 编译、打包核验单独记录；新版设备挂载、回滚、100+ 数量和 PID 结果未验收。

## v1.5.49 · 2026-11-12（本地 Debug）

- 首页刷新图标改为菜单，保留刷新并提供普通重启、内核软重启、框架软重启；两次确认和失败结果保留。
- 框架重启停止 Android 后，通过既有字体事务挂载完整的独立新字体目录，核对准备时记录的负载摘要与 PID 1 路由；NoMount 只清理经证明属于字域的规则，保存用户挂载偏好。失败走旧字体回滚；独立恢复任务处理主任务异常并请求启动 Android。它不向 KSU 申请重启，也不重放整个元模块。
- 两种软重启共用 PID 准备入口，必要时进入 init PID/挂载命名空间，确认框架停止后调用现有有界工具；保留 pid_max 恢复、退出码和日志。不修改已有 PPID，不承诺编号降低或通过检测。
- 主题商店隔离导入主题的文字颜色，浅色黑字、暗色白字；预览标题、作者、指标和按钮底色随模式调整。
- 首页管理器自动挂载简写为“管理器挂载”，失败/待验证附注保留；框架路径数量统计使用真实生效目录，未完成应用时不将新选择伪报为已挂载。
- 修复 v1.5.46 新增扩展校验只读取原厂字体快照、没有在字体准备时补齐快照，导致缺少快照的设备仅留下核心字体文件的回归。
- 物理兼容路径在生成扩展前按需获取当前 ROM 原厂字体，使用独立只读 EROFS 设备视图绕过 NoMount 的活动字体重定向，只打开请求中的字体路径，不扫描整个分区。临时视图在本批获取结束后释放。
- 仅在用户应用字体的事务内允许补齐原厂资料，启动与软重启发布阶段继续复用准备好的负载，不在启动窗口补扫；已保存资料仍核对版本、路径、大小和 SHA-256。
- 缺失或损坏的请求快照可重新获取，快照变化纳入缓存身份；当前平台不能取得可信原件时保留当前负载，不静默提交缩小的扩展结果。
- 保留字库覆盖、排版、变体、连续变化轴和用户保留规则；不能将原先盲目替换的 100+ 数量承诺为每种字体都可恢复的数量。
- 只读 ADB 现场确认 v1.5.47 原始与发布负载均为 14 个，扩展日志为缺少当前 ROM 原厂字库。新版仅完成源码编译和打包核验，尚未安装验证原厂获取、实际扩展数、普通重启/软重启前后的一致性。

## v1.5.48 · 2026-11-12（本地 Debug）

- 完整状态读取移除设备字体位置发现与 ROM 探测，只统计当前发布文件并关联已缓存的字体用途；不再退回旧字体记录或设备可用位置数冒充当前数量。字体准备及显式刷新中的源变化检查保留。
- 状态文字无转义字符时整段输出，减少中文字段逐字循环与系统调用；特殊字符转义和完整字段校验保留。
- 附加设置批量读取提前到轻量分发入口，保留 Root、参数、JSON 结构及任务超时校验；App 将并发刷新合并为一次读取，避免重复排队。
- 修正状态脚本误用不存在的 temporary_root_mode 函数，改用共享临时 Root 模式判断。
- 设置中临时 Root 置顶，依次安排字体调整、通知、备份、更新、维护和诊断；更新提示与原有页面入口保留。
- 本地 Debug 的编译、包完整性及只读 ADB 耗时结果独立记录；未安装、刷入、重启、上传或完成新版手机界面验收。

## v1.5.47 · 2026-11-12（本地 Debug）

- 修正 ColorOS 的 Tango 转译进程被误判为主框架仍运行，导致软重启清理提前退出、新选择一直等待激活的问题。以 init 主框架服务状态和 system_server 实际进程为准，保留停止检查，不终止厂商转译服务。
- 主框架停止中的短暂延迟允许有限等待，失败保留具体原因；NoMount 清理与 PID 阶段共用同一就绪判断。
- 修复临时 Root 主页按钮显示软重启却仍调用完整重启；确认按钮与实际请求保持一致。
- 主页继续按真实待激活状态显示重启，不强制隐藏；只有新负载完成激活后才消耗待应用记录。
- 已通过只读 ADB 确认 v1.5.46 故障现场：选择 Google 和音，待激活记录存在，实际仍为保时捷，软重启停在 cleanup-pending，Tango 进程跨软重启存活。新修正尚待刷入后软重启与挂载验收。

## v1.5.46 · 2026-11-11（本地 Debug）

- 修正主题字体多轮替换/还原清单丢失，按目标保存独立恢复记录、原件和哈希；备份移入统一数据目录，升级时迁移旧记录。
- 恢复默认和卸载先处理主题字体，恢复失败保留备份及重试入口；UI 按实际结果显示成功、部分完成或失败。
- 槽位扩展批量核对原厂字符、变体、排版与变化轴，缺字或证据不足时保留原厂；已准备的文件不重复检查，不固定可变字重。
- 时钟保护与扩展使用同一开关，设置纳入切换缓存身份；重新应用后采用新设置。
- 补齐 NoMount 软重启清理续接，停止系统后清理本模块旧路由，再激活并重新发布字体；失败保留恢复计划。
- 接入软重启 PID 编号回绕，增加次数上限、原参数读回及独立恢复看护；不改已有进程 PPID，不使用无限消耗进程的兜底。
- 软重启保留两次确认、使用简短结果提示；普通冷启动不执行 PID 工具。
- 本地 Debug 编译和交付包完整性检查单独记录；未运行功能测试、手机挂载/软重启验收，未安装或发布。详见 `docs/THEME_FONT_RECOVERY.md`、`docs/SOFT_REBOOT_v1.5.46.md`。

## v1.5.45 · 2026-11-11（本地 Debug）

- 修复安装失败：安装器解压 zip 不保留可执行位，`customize.sh` 与 `adb_storage.sh` 现会补 python 运行时权限；安装阶段数据目录初始化失败只提示、不再 abort（开机阶段会再执行一次）。
- 修复字体一直不生效：本模块目录内无主的 `skip_mount` / `skip_mountify` 被误判为「外部标记」，导致 post-fs-data 跳过整个挂载阶段、连续多次开机「启动证据不足」。现改为认领为本模块所有，由挂载后端决定保留或释放。
- 移除「立即生效」与「框架软重启」：临时 Root 页只保留内核软重启（向 KernelSU 发 soft-reboot 请求），并删除 `common/ziyu_live.sh`、`common/framework_restart.sh`、根目录 `live.sh`。
- 补全机型识别：HyperOS/ColorOS/OriginOS/Flyme/荣耀/华为/红魔/三星 One UI/Nothing/AOSP，小米判定要求双证据，兜底改为 aosp。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

# 字域更新日志

## v1.5.44 · 2026-11-11（本地 Debug）

- 修复槽位覆盖塌缩：探测加入原厂清单（`device_font_inventory.json`）兜底，并在结果异常偏小时拒绝覆盖旧缓存，避免「条目坏 → 探测少 → 负载小」的自增强退化。
- 修复物理兼容（safe-switch）路径不做槽位扩展的问题：负载从 15 个文件扩展到 100 个（设备实测 15 → 100）。
- 修复挂载叠层：清理旧挂载改为逐层循环卸载并在 busy 时回退 `umount -l`，实测 103 条 → 0。
- 框架软重启改为「先挂载到系统命名空间 → 再只重启 Android 框架」，并在成功后可清除「需要完整重启」提示。
- 临时 Root 页区分「内核软重启」与「框架软重启」。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

# 字域更新日志

## v1.5.43 · 2026-11-11（本地 Debug）

- 主页槽位总数改为取实际已发布负载文件数，与元模块挂载结果一致（本机 100 槽，修正此前漏算 lang 槽位显示 37 的问题）。
- 全量槽位覆盖改为常开并移除「安全与维护」页开关（Step 2 后不再需要）。
- 字体工具新增「保留锁屏时钟字体」「主题商店字体」两个开关；主题字体含备份与还原。
- 临时 Root 页新增「立即软重启」（只重启 Android 框架，不重新走挂载阶段）。
- 删除应用字体时的 A/B 字体对比弹窗，直接进入应用确认。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

# 字域更新日志

## v1.5.42 · 2026-11-11（本地 Debug）

- 槽位探测对齐 custom-font-switcher 口径：新增 `common/slot_discovery_cfs.sh` 纯 shell 全覆盖探测（≥32KB 过滤、衬线/等宽/手写跳过、protect/vadj 保护），设备实测 100 槽与对方模块 device.list 逐名一致。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

# 字域更新日志

## v1.5.41 · 2026-11-10（本地 Debug）

- 新增槽位定位工具：`slot-coverage-limit.conf` 的 limit 二分扩展数量；`slot-coverage.log` 记录每个扩展槽位。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

# 字域更新日志

## v1.5.40 · 2026-11-10（本地 Debug）

- 安全与维护新增“全量槽位覆盖（100+）”开关：开启后覆盖其它语种槽位（含日语/韩语，约 200+），默认仍只覆盖 27 个安全槽位。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

# 字域更新日志

## v1.5.39 · 2026-11-10（本地 Debug）

- 安全槽位扩展：默认开启但跳过 TTC、Emoji/彩色/时钟、lang 槽位；设备实测 27 个安全槽位。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

# 字域更新日志

## v1.5.38 · 2026-11-10（本地 Debug）

- 排查开机卡动画：槽位覆盖扩展默认关闭，需 `config/tools/slot-coverage-enabled.conf` 的 `enabled=1` 才启用。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

# 字域更新日志

## v1.5.37 · 2026-11-10（本地 Debug）

- 修复空负载状态“无法创建下一启动字体负载”：恢复清理保留空负载骨架，切换无旧负载时从空骨架继续。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

# 字域更新日志

## v1.5.36 · 2026-11-10（本地 Debug）

- 补清 manager nested-system 发布留下的空 `system/<partition>` 目录；开机/恢复默认与顶层空目录一起清理。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

# 字域更新日志

## v1.5.35 · 2026-11-10（本地 Debug）

- 补查：开机清理空负载分区目录改用 rmdir 循环（Android find 不支持 -delete），发布/恢复/开机三处清理一致。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

# 字域更新日志

## v1.5.34 · 2026-11-10（本地 Debug）

- 修复 NoMount `VFS missing target: ziyu/mi_ext`：发布跳过空负载分区目录；开机/恢复默认清理空负载分区目录与模块空目录。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

# 字域更新日志

## v1.5.33 · 2026-11-10（本地 Debug）

- 修复 NoMount 开机挂载失败：发布负载不再为不存在的分区创建空目录（mi_ext 等），避免 VFS injection 被中止；开机/恢复默认流程清理已有空分区目录。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

# 字域更新日志

## v1.5.32 · 2026-11-10（本地 Debug）

- 修复“字体工具 / 临时 Root”菜单闪退：去掉页面内嵌套 verticalScroll（LazyColumn item 无限高约束）。
- 补齐 `font_slot_compat`、`composite_collection_build`、`stock_font_snapshot` 剩余 128MB 硬上限，统一跟随 512MB 滑块。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

# 字域更新日志

## v1.5.31 · 2026-11-10（本地 Debug）

- 设置拆分：新增“字体工具”（大小上限、其它语言槽位）与“临时 Root”（软重启/立即生效）两个独立菜单；新增配置写入 `config/tools/` 并开机迁移旧文件。
- 修复彩色字体应用失败：检测到 COLR/CBDT/sbix/SVG 彩色字体时自动跳过防裁切继续应用，不再让任务报“彩色字体暂不支持防裁切”。
- 应用/合成/裁切/诊断/MTZ 上限统一跟随 512MB 滑块（补查 4 处遗漏）。
- 新增恢复默认/卸载强制清理：清发布树、槽位文件、负载与回执，保证回原厂字体。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

# 字域更新日志

## v1.5.30 · 2026-11-10（本地 Debug）

- 预览缺字检测结果按“字体来源+变化轴+文本”LRU 缓存，标签改为“缺字 N · 系统回退”。
- 预览字体缓存按源文件 sha256 去重：同字体不同 id/时间不再重复复制大文件。
- 预览接入 `faceIndex`（TTC 用 `Typeface.Builder.setTtcIndex` 选面）；字库条目解析 `faceIndex` 字段（现有条目默认 0，需导入侧记录 face 后生效）。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

## v1.5.29 · 2026-11-10（本地 Debug）

- 修复重启后仍显示“已准备，待本次启动验证”：状态识别 backend 验证为 verified，后端确认后忽略/清除过期的“待重启”标记。
- 系统字体导出改为后台 start/status（折中只导 Regular，首次约 2~3 分钟，命中缓存秒回）；字体库入口改为“添加系统字体”按钮；设置里的系统字体导入卡片删除。
- 字库预览新增 `Paint.hasGlyph()` 缺字标注（右下角“缺字 N”），用于区分字体真缺字与系统回退显示；预览仍走 Android 原生 Skia/HarfBuzz 排版。
- 保留原厂字体规则页接入设备槽位分类；首页恢复“立即软重启”。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

## v1.5.28 · 2026-11-10（本地 Debug）

- 从 v1.5.14 备份恢复临时 Root / late-load / 软重启流程：`late-load.sh`、`emulated-soft-reboot.sh`、`common/soft_reboot.sh`、`common/temporary_root_mode.sh`。
- `app_bridge.sh` 新增 `temporary_root get|set` 与 `soft_reboot` 路由；状态协议新增 `temporaryRootMode`（字段数 34）；`post-fs-data.sh` 增加软重启失败保护。
- 设置 → 存储新增“临时 Root / 软重启”卡片。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

## v1.5.27 · 2026-11-10（本地 Debug）

- 设备槽位缓存增加 `classifier`/`module_version` 校验：升级后自动重建（本机 323 → 文本家族 113；真实存在文本槽位约 30）。
- 状态在后端 `mounted + verified` 时写 `effectiveActive=当前字体 / fontEffectState=verified`，首页不再显示“已准备，待本次启动验证”。
- 首页槽位卡显示中文/数字/英文三项。
- 设置 → 存储新增“其它语言槽位”开关：打开后覆盖各语种字体槽位（可到 200+，但阿拉伯/泰文等可能回退）；关闭只覆盖中文/英文/数字文本家族。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

## v1.5.26 · 2026-11-10（本地 Debug）

- 槽位发现只统计系统文本家族（sans-serif/serif/monospace + 中文字体 + 数字/时钟），跳过装饰字体与各语种 Noto；首页槽位总数从 323 改为约 113（中文 46/数字 5/英文 62），覆盖计划只保留文本槽位。
- 设置 → 存储新增“字体大小上限”滑块（32–512 MB，默认 256 MB），持久化到 `config/font-import-limit.conf`；模块 `font_import.sh`/`native_import.sh` 与 App 导入入口同步读取，错误提示显示当前上限。
- 修复 `common/system_font_library.sh` 参数拼接错误；设备实测可导出系统默认中文/英文/数字字体到字体库。
- 设置 → 存储新增“系统字体导入”和“临时 Root 立即生效（挂载/撤销/状态）”卡片，临时 Root 入口走 `app_bridge.sh live`。
- 包含 v1.5.25 的槽位计划解析修复（mksh 竖线拆分）与 manager 待验证误判修复。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

## v1.5.25 · 2026-11-10（本地 Debug）

- 修复设备槽位“能发现但应用不到”的根因：Android mksh 对 `${var%%|*}` 竖线模式解析不可靠，导致槽位计划文件名为空、全部被跳过；改用 `IFS='|' read` 拆字段。设备实测槽位表 323 个（中文 46/数字 5/英文 192/其它 80），计划从 0/19 修复为 152 个可覆盖槽位。
- 修复状态把 `active_backend=manager` 的 `verification=passed` 误判为待验证：现在映射为 mounted + verified/PASS，首页应显示模块已连接。
- 文件末尾补 `customize.sh` 安装偏好 manager、原生桥收口、两段式握手（v1.5.23 内容保持一致）。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

## v1.5.24 · 2026-11-10（本地 Debug）

- 移植设备槽位发现：新增 `common/device_slot_discovery.py` 解析 `fonts.xml` 家族/字重/语言并合并机型清单，缓存 `config/device-slots.list`；覆盖计划与首页槽位统计改用设备真实槽位口径（中文/数字/总数）。
- 槽位按 fonts.xml 字重（400/500/700 等）映射到对应负载文件，缺字重回退 Regular。
- 状态脚本优先读设备槽位缓存，缺失时自动触发一次发现；首页无需等发布即可显示设备槽位数。
- 澄清并保持：原生桥=HarfBuzz 原生实例化，字体应用原生优先、失败回退 FontTools；握手=App 与模块握手后刷新主页。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

## v1.5.23 · 2026-11-10（本地 Debug）

- 按“字体应用尽量走原生桥”收口：切换历史改走 `app_bridge.sh switch_history`、字体导出改走 `app_bridge.sh ttf_export`、首页原厂字体重扫改走 `app_bridge.sh stock_scan`；字体应用 `switch_start/mix_start` 原本就在原生桥。
- 桥新增 `switch_history`、`ttf_export` 路由，App 不再直接调用内部脚本/工具路径。
- 恢复两段式握手：先轻量握手点亮首页，再读完整状态刷新主页。
- 修复“待验证”：本次开机刚发布的 manager 挂载在 post-mount/service 按内容抽样核对，通过即写 mounted/passed。
- NoMount 设备默认挂载偏好落为 `manager`（元模块/根管理器挂载）。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

## v1.5.22 · 2026-11-10（本地 Debug）

- 引入 `custom-font-switcher v1.5.1.3` 的 ROM 槽位清单（`common/slot_targets/*.list`），发布负载时把已选字体按字重扩展到目标 ROM 全部真实槽位；只补设备上存在的 `/system/fonts` 文件，稳态启动不重复执行。
- 新增模块根目录 `live.sh` 与 `common/ziyu_live.sh`：临时 Root 立即生效，支持 `mount`（必要时 `nsenter -t 1 -m` 进 init 命名空间）、`unmount`、`status`，不重启即可挂载/撤销。
- 首页新增“槽位覆盖”卡片，显示中文字体槽位数与数字字体槽位数；状态协议新增 `slotTotal/slotCjk/slotDigit/slotRom`（字段数 29→33）。
- App 握手优化：启动先直接读完整状态，成功时省掉一次握手 `su` 进程；失败才回退握手以区分 Root/模块问题。
- 槽位清单仅作设备事实数据使用，来源与许可证边界见 `THIRD_PARTY_NOTICES.md`；`common/slot_coverage.sh`、`common/ziyu_live.sh` 为字域独立实现。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

## v1.5.21 · 2026-11-10（本地 Debug）

- 定位 v1.5.20 仍超 5000 PID 的原因：字域自身 `post-fs-data` 已降到 325 个 PID、约 0.14 秒，但 NoMount 元模块的“脚本接管”会扫描模块根下所有 `*.sh` 并逐个 `stat`/检查，字域模块里有约 **170 个**脚本，使 metamodule 挂载阶段多出约 **5 秒**（禁用字域时该阶段约 1 秒）。
- 运行库迁移：安装时（`customize.sh`）与开机兜底（`post-fs-data.sh`）把 `common/` 移到 `data/common/`，保留 `common -> data/common` 相对符号链接。NoMount 会裁剪 `data` 目录、也不会跟随 `common` 符号链接，开机扫描从约 170 个脚本降到十余个；字域所有 `$MODDIR/common/...` 路径和 App 调用保持不变。
- 安装时迁移失败会自动还原为普通目录；开机兜底同样可回滚，不会让模块因迁移失败无法启动。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机，实际启动耗时与 zygote PID 待验证。

## v1.5.20 · 2026-11-10（本地 Debug）

- 实测确认此前 zygote PID 偏高的原因：字域启用时 `post-fs-data` 被拉长到 11~16.5 秒，zygote PID 5944~7358；禁用字域后 ksud 阶段仅 2.447 秒，zygote 6.5 秒启动、PID 3608（春秋 Normal）。ColorOS 在等待期间持续创建任务，每多等约 1 秒约多 400~500 个 PID。
- 轻量启动：`post-fs-data` 移除自动 OTA/开机保护判定与原厂字体快照；`service.sh`、`post-mount.sh`、`boot-completed.sh` 不再执行开机守卫；挂载运行时不再重复守卫；发布负载时跳过逐文件清单校验（172 MB 全量哈希）。
- 无待激活负载时跳过事务恢复、旧热挂载清理和激活，直接进入挂载后端；`boot-profile.log` 新增 `dur=` 秒数用于核对每阶段耗时。
- 保留字体应用/挂载/激活、App 内手动开机保护页与安装时的一次性原厂扫描。去掉自动保护后不再自动暂停字体，需要时手工处理。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机，真机启动耗时与 zygote PID 待验证。

## v1.5.19 · 2026-11-09（本地 Debug）

- 按 v1.5.18 的实测数据优化开机进程：字域 `post-fs-data` 自身创建 779 个 PID，其中 ota-guard 169、mount-runtime 491。本版先处理 ota-guard。
- `boot-ota-guard hook` 同一 `boot_id` 内只执行一次：根 `post-fs-data` 与挂载运行时此前各调用一次，现在第二次复用返回码 0/10/12，标记 `config/boot-ota-guard-hook.conf` 跨启动自动失效。
- 状态读取改为 shell 内建：`_zbg_value` 不再用 `sed | head | tr`，`_zbg_boot_id`/`_zbg_fingerprint`/`_zbg_boot_completed` 去掉 `cat|tr`、`getprop|tr`，`_zbg_load_state` 一次读全 6 个字段，21 处 `printf | cut` 改为参数展开，`sha256sum | awk` 改为参数展开。
- 挂载运行时新增 `mount-guard`/`mount-detect`/`mount-manager-apply` 打点，下一轮重启可区分检测、发布、状态写入各自的 PID 占比。
- 判定结果、字体应用与挂载逻辑不变。
- 完成本地 Debug 编译与包完整性检查；未安装、刷入或重启手机。

## v1.5.18 · 2026-11-09（本地 Debug）

- 新增 `common/boot_profile.sh`：`post-fs-data` 用 `/proc/loadavg` 最后分配的 PID 和 `/proc/uptime` 记录本模块自身在 zygote 启动前创建的任务数，并在 storage、ota-guard、stock-snapshot、transaction、live-retire、activation、mount-runtime 各阶段打点；统计只使用 shell 内建与 `/proc` 读取，不额外派生进程。日志写入 `logs/boot-profile.log`。
- 修正上一版覆盖范围的判断：v1.5.16 的批量 `chmod` 只在 v2.2.7 兼容运行时生效，而本机当前使用 legacy `physical-safe-v1` 运行时，`post-fs-data` 会跳过该脚本；因此本机 zygote PID 仍为 6495 → 6503（波动），该修改未影响本机开机 PID。后续将按 `boot-profile.log` 的实测数据优化实际 legacy 路径。
- 字体应用、挂载、验证与回滚逻辑未改。
- 完成本地 Debug 编译与 APK/模块 ZIP 一致性检查；未安装、刷入或重启手机。

## v1.5.17 · 2026-11-09（本地 Debug）

- 继续减少短命进程：安装脚本的 `system/fonts` 权限校正、模块更新的配置与字体目录校正、私有字体负载复制、运行报告导出等 10 处 `find -exec chmod … \;` 改为 `{} +` 批量调用，单次 `find` 通常只启动 1 个 `chmod`。
- 权限结果不变（目录 0755，字体与配置 0644）；批量写法与仓库既有 `common/legacy_v14_4/payload_clone.sh` 一致。
- 本机同条件对比（200 文件、9 目录）：旧写法约 5.7 s、新写法约 0.2 s；属 Git Bash 宿主机进程创建成本，不能当作手机耗时，手机端未测。
- 安装、更新、负载复制与报告流程的其它行为未改；字体应用、挂载验证与回滚逻辑未改。
- 完成本地 Debug 编译与 APK/模块 ZIP 一致性检查；未安装、刷入或重启手机。

## v1.5.16 · 2026-11-09（本地 Debug）

- 减少开机阶段进程创建：`post-fs-data`（zygote 启动前）与 `service` 原本用 `find -exec chmod` 对 `common` 顶层每个文件各执行一次 `chmod`，约 253 个文件即约 253 个短命进程；现改为一次批量 `chmod`。两阶段合计每次开机少启动约 500 个进程，权限结果不变（可执行脚本 0755，Python 数据文件随后仍为 0644）。
- 本机同条件对比 253 个文件：旧写法 5 次平均约 6737 ms，新写法约 117 ms；这是 Git Bash 宿主机进程创建成本，不能直接当作手机开机耗时，手机端耗时未测。
- 挂载、字体负载验证、开机保护与回滚逻辑未改。
- 完成本地 Debug 编译与 APK/模块 ZIP 一致性检查；未安装、刷入或重启手机。

## v1.5.15 · 2026-11-09（本地 Debug）

- 彻底移除临时 Root 与软重启链路：设置页「KernelSU 软重启 / 临时 Root 模式」开关、重启选择弹窗中的软重启分支、状态协议 `temporaryRootMode` 字段与桥接 `soft_reboot` / `temporary_root` 命令全部删除。
- 模块删除 `common/soft_reboot.sh`、`common/temporary_root_mode.sh`、`late-load.sh`、`emulated-soft-reboot.sh` 与 `common/boot_ota_recover_task.sh`；安装时不再用音量键选择 Root 类型，`post-fs-data` 不再处理软重启清理与 late-load 会话。
- 字体应用、恢复默认字体和挂载方式切换统一要求完整重启；重启后回到 App 查看挂载验证。挂载后端选择、开机保护、系统更新后的原厂字体重扫、失败回滚与诊断导出保持不变。
- 完成本地 Debug 编译与 APK/模块 ZIP 一致性检查；未运行完整测试套件，未安装、刷入或重启手机，完整重启链路仍待设备验收。

## v1.5.14 · 2026-11-09（本地 Debug）

- 保留 KernelSU 软重启及挂载验证流程；重启选择页读取字域进程的实际父 PID，仅在高于 5000 时提示软重启不会重置 PID，并建议挂载验证后再完整重启一次以复测春秋 `getppid()>5000` 判据。
- 软重启结果同步显示后续完整重启建议，不自动发起第二次重启；未改写进程父 PID 或 Seccomp 状态。
- 完成本地 Debug 编译与 APK/模块 ZIP 一致性检查；未安装、刷入或重启手机，检测结果仍待设备复测。

## v1.5.13 · 2026-11-09（本地 Debug）

- 修复管理器挂载"一直等待验证"：此前每次开机 `post-fs-data` 都会重新发布并改写回执 `boot_id`，`post-mount`/`service` 因此永远认为"还要等下次重启"。现在负载清单与字体未变化时不再重新发布、也不改写回执，重启后即可执行 `/system/fonts` 路由校验。
- 管理器挂载校验新增明确失败原因：`manager-publication-missing`、`manager-payload-missing`、`manager-no-payload-fonts`、`manager-route-mismatch`，以及元模块接管模块挂载时的 `manager-mount-delegated-to-metamodule`。
- 记录恢复路径也补上管理器挂载的重新发布判断，切换到管理器挂载后换字体仍会重新发布。
- 真机观察（v1.5.12，2026-11-09）：`preferred_backend=manager` 已写入但 `active_backend=none`、`verification=pending`；`/data/adb/metamodule -> meta-nomount`，PID 1 挂载表无 KSU/NoMount 挂载、`/system/fonts/DroidSans.ttf` 仍为 19 字节原厂符号链接，确认管理器挂载被 NoMount 元模块接管而未实际生效。
- 完成本地编译与包完整性检查；元模块停用后的管理器挂载真机复测仍待执行。

## v1.5.12 · 2026-11-09（本地 Debug）

- 新增「管理器挂载」：字体发布到模块自身的 `system/` 树，只释放字域自有的 `skip_mount` / `skip_mountify`，由 Root 管理器开机自动挂载；该模式不创建任何 bind/overlay 挂载，也不依赖元模块。
- `post-fs-data` 只发布并记录 `selected_backend=manager`，首次选择后需完整重启；`post-mount` / `service` 比对 `/system/fonts` 可见文件与 `.ziyu-payload`（大小全部一致 + 抽样 3 个文件哈希一致）才判定通过，失败记录 `manager-route-verification-failed`。
- 切回系统默认字体时发布空负载并撤销回执，避免管理器继续挂载旧字体；其它模块或用户添加的 skip 标记不删除。
- App 挂载设置新增「管理器挂载」选项，安装脚本与桥接校验同步接受该值。
- 完成本地编译与包完整性检查；管理器挂载的真机实际挂载、路由校验与外部环境检测复测仍待执行。

## v1.5.11 · 2026-11-09（本地 Debug）

- 修复自动模式回退自挂载后，后续软重启仍沿用自挂载：软重启不改变 kernel boot_id，恢复分支会把上一次的 `selected=self` 原样恢复，导致 post-fs-data 不再检测外部提供者、也不再发布。真机 v1.5.10 日志（10:01 软重启）中没有任何重新发布或外部检测记录，直接恢复自挂载。
- 现在 post-fs-data 阶段若 `preferred_backend=auto` 且上次记录为回退自挂载（`fallback_used=1`），不再恢复旧记录，而是重新执行提供者检测、发布与自有 skip 标记释放；重新选择前先回收本次内核启动残留的自挂载 overlay/lower，回收未确认时保留自挂载并明确失败。用户显式选择的 OverlayFS、Magic Mount 或字域自挂载仍按原记录恢复。
- post-mount / service 阶段仍只恢复本次启动记录，不在晚期重新选择或发布。
- 真机观察（v1.5.10，2026-11-09 10:01 软重启）：`[PROVIDER-REPUBLISH]` 未出现，`mount-backend.conf` 在 post-fs-data 后仍是 `selected_backend=self`，NoMount `VFS injection result=0`，属于恢复分支直接沿用回退结果。
- 真机复测通过：安装 v1.5.11 完整重启后 `selected_backend=external`、`fallback_used=0`、无自有 skip 标记；随后两次软重启（kernel boot_id 不变）都重新发布、NoMount `VFS injection result=1`，post-mount 外部路由验证通过，未回退自挂载。
- v1.5.10 的 skip 标记释放修复保留；两者叠加后，软重启应能重新发布并让 NoMount 扫描到字域。

## v1.5.10 · 2026-11-09（本地 Debug）

- 修复 v1.5.9 未覆盖的软重启回退自挂载：安装模块时字域会为自己创建 `skip_mount` / `skip_mountify` 标记，让元模块等字域先发布；v1.5.9 在软重启恢复分支重新发布后没有释放这两个标记，NoMount 扫描时继续跳过字域，发布树虽有效仍被判为外部路由失败并回退自挂载。现在恢复分支在确认发布有效后释放自有标记，再交回元模块。
- 保留首次启动分支既有的发布后释放顺序；外部标记（非字域自有）不会删除，释放失败仍按 `owned-skip-cleanup-failed` 失败处理。
- 本次针对真机 v1.5.9 软重启日志修正；完成本地编译与包完整性检查，安装新版模块并再次软重启的验证仍待执行。
- v1.5.9 的其他修复保持不变：软重启重新发布、旧自挂载镜像清理、备份恢复暂存白名单、正式签名单一 App。

## v1.5.9 · 2026-11-09（本地 Debug）

- 修复模块更新后软重启（KernelSU / SukiSU）误回退自挂载：进入用户态重启时内核启动 ID 不变，旧逻辑只恢复上次后端而跳过发布，模块更新已删掉发布树与回执，导致外部挂载验证失败。现在 post-fs-data 恢复分支会核对发布回执与发布树，失效时在早期边界重新发布一次并交回元模块；post-mount 与 service 仍只读验证。
- 外部提供者验证通过后清理字域自己的旧自挂载账本、lower/work 与 ext4 兼容镜像（本机约 172 MiB），避免挂载详情和诊断继续显示旧自挂载、以及无引用的镜像占用 /data。仍有挂载或挂载表不可读时保留账本。
- 修复备份与恢复的暂存目录校验：旧版 `ziyu-backup` 只认旧包名 `io.github.xgl34222220.ziyu`，当前 App 的缓存暂存目录会被判为“不受信任”；`full_backup.py` 只接受 `/data/user/…` 形态，拒绝部分 ROM 的 `/data/data/…`。两处统一支持四个历史包名、多用户与两种路径形态，并保留非符号链接与 App 所有权校验；字体库归档导出的同源白名单同步修正。
- App 安装器区分签名冲突与损坏包：签名不一致时明确说明“已安装 App 与内置 App 证书不同”，不自动卸载、不丢数据；检测到旧包名残留时提示手动卸载，避免桌面出现第二个图标。
- 本轮 Debug APK 使用现有正式签名构建，可覆盖已安装正式版，保持单一 App；正式版与调试版不再形成两个包。
- 完成本地编译与包完整性检查后交付；未运行功能测试，未安装到手机或刷入模块，软重启升级链路与备份恢复真机复测待完成。

## v1.5.8 · 2026-11-08（本地 Debug）

- 修正 MTZ 文件变化检查：读取前后与重新打开原路径均通过文件描述符核对，避免将路径查询与打开文件的信息差异当成文件修改。
- 保留读取期间修改、替换、删除的拦截，以及压缩包目录、条目大小、CRC、字体格式和失败清理检查；不额外复制或完整哈希 MTZ。
- 完成本地编译与包完整性检查后交付；本次未运行功能测试，未取得报错 MTZ 样包，原包导入及真机效果仍待复测，未安装或发布。

## v1.5.7 · 2026-11-07（正式版）

- 相较上一正式版 v1.5.0，更新字库预览、MTZ 导入、日韩静态字体局部替换、组合方案恢复与默认字体清理，并修复字体检查和应用状态误报。
- 调整字体预览、自动壁纸配色与组合卡片；保留可变字体连续字重调整。
- 本版手机完整验收尚未完成。功能范围与限制见 [1.5.7 更新说明](RELEASE_NOTES_ziyu-v1.5.7.md)。

## v1.5.6 · 2026-11-07（本地 Debug）

- 校正 v1.5.5 的判断：独立原厂分区证明 SysFont-Hans/Hant 为真实原厂符号链接，撤回仅依赖临时 lower 视图的删除逻辑。
- 新增与当前 ROM/扫描回执绑定的原厂链接证据缓存；使用已有独立只读分区视图读取目录元数据，不复制字体，不修改提供者或活动字体。
- 路由校验补齐原厂首跳，并继续实时复核 PID 1 的主题桥链接、已验证路径、角色和哈希；失败保留真实告警，原厂视图不可读时限时重试。
- ADB 只读复核得到 15/15 路径闭合、0 未确认；未安装新版、未验收新缓存与 App 页面，未运行自动化功能测试。

## v1.5.5 · 2026-11-07（本地 Debug）

- 对两处旧 ColorOS 兼容路径增加当前 ROM 独立原厂视图的缺失检查；仅在没有 XML/直接槽位记录时移除下一负载中的多余路径，写入启动修复排除记录。保留路由警告、挂载核验与回滚，不操作当前挂载。
- 自动取色的背景、卡片与正文降低色度，保留亮度及强调色；Material、Miuix、COUI 和预览共用规则，导入主题与显式覆盖继续优先。
- 组合页统一宽松的字体编辑卡：选择、预览与字重调整分区，增加内外间距，去掉重复三列选择卡；英数微调后移。
- 完成本地编译、签名及打包完整性检查；新版真机效果、重新应用及完整重启后的告警消除待验收，未运行自动化功能测试，未安装或发布。

## v1.5.4 · 2026-11-07（本地 Debug）

- 新增日韩静态字体按语言应用路径：保留原厂字符映射和排版，缺字与其他文字回退原厂，中文共用字形不会被无条件替换。
- 接通 App 应用前检查、引擎分流、有限快照编译、按语言防裁切测量、缓存恢复与提交前逐面检查；原挂载后端和事务回滚继续使用。
- 详情页增加日文、韩文预览与应用范围说明；日韩专用可变字体保留现有负载并说明限制，不固定字重。
- 恢复默认时清除本次暂存区所有分区的字体覆盖、字体 XML 与日韩记录，提交前再次确认没有残留；清理失败不再当作已准备恢复。完整重启后交还当前 ROM 原厂文件，不回写旧备份。
- 未实现多语言同时组合；未运行字体功能测试或手机验收，不能宣称 Klee、韩文或所有 ROM 均完整支持。详见 `docs/JAPANESE_KOREAN_FONTS.md`。

## v1.5.3 · 2026-11-07（本地 Debug）

- 字体卡片和详情页的字库预览改为带图标的整行按钮，沿用三种风格与当前主题。
- 文件选择、导入前预览、后台导入与目录监视接通 MTZ，支持普通字体目录、一层 fonts 组件和可识别的明文 mrc 字体。
- MTZ 仅提取字体并沿用原有真实格式、字重、来源和重复检查；读取包内名称，不执行主题脚本，不更改挂载流程。
- 临时组件位于已有字域导入缓存目录，限制数量、容量、层级和目录大小，失败清除已提取文件。
- 编译及包检查，不运行功能测试；未取得具体 MTZ 样包，真机导入与按钮观感待验收，未上传或安装。

## v1.5.2 · 2026-11-07（本地 Debug）

- 组合方案通过同一主状态一次载入，保留精细字重；后台配置读取不覆盖新选择，仅对同名唯一的可用原字体重新关联旧引用。
- 两条字体应用路径统一读取 SFNT/TTC 真实表目录，移除二进制字符串搜索；更新校验缓存版本，缺表、越界与源变化检查保留。
- 静态防裁切测量与实际替换共用字符分类，补齐遗漏的扩展字母、组合标记、部首与注音；保留输出检查、回滚与可变字体连续字重路径。
- 字库预览补充常用中文、英文、数字和标点，酷安 r1 原文及其摘要保持不变。
- 本地编译与打包；用户字体/预设和设备效果待复测，未运行自动化测试，未上传或安装。

## v1.5.1 · 2026-11-07（本地 Debug）

- 字体库卡片和字体详情新增“字库预览”，包含用户提供的完整字库测试文字，支持分类查看和调整预览字号。
- 预览跟随 Material、MIUIX、COUI 三种界面风格与当前主题，支持完整名称查看和复制原文；原有自定义短句预览保留。
- 测试文字沿用 coolapk-53620096-r1，保留原文、重复字符、组合标记和补充平面字符；预览允许系统补字，不作为字库覆盖或手机挂载验收结果。
- 本次为本地构建，未自动安装、刷入、重启或发布；页面观感和手机显示待验证。

## v1.5.0 · 2026-11-06

- 汇总相对正式版 v1.4.84 的主题商店、个性化首页、字体预览与诊断、连接及挂载校验修正；详见 [1.5.0 更新说明](RELEASE_NOTES_ziyu-v1.5.0.md)。
- 发布前补齐主题授权获取与轮换，恢复默认主题的异常处理和重复点击保护；设备矩阵继续标注待测。

## v1.4.109 · 2026-11-06（本地 Debug）

- 屏幕 DPI：应用改为整行主按钮“应用 DPI”，“恢复默认”和“刷新 DPI”改为并排描边按钮。
- “字号与粗细 · 前往系统设置”改为整行描边按钮，不再以文字链接呈现。
- 主题商店同意提示与主题导入提示不再显示 SukiSU 字样，统一为字域名称；协议请求头与第三方许可声明保持不变。
- 未安装、刷入或重启手机；按钮观感、点击与跳转仍待真机验证。

## v1.4.108 · 2026-11-06（本地 Debug）

- 修复主题商店旧访问码失效，默认来源自动获取独立授权并刷新。
- 自动迁移旧配置，目录、预览图和下载统一使用当前授权；明确拒绝后停止自动重试。
- 桌面确认新授权可读取主题目录；App 内完整流程待手机验证。

## v1.4.107 · 2026-11-06（本地 Debug）

- 主题背景延伸到状态栏区域，保留标题与按钮的安全边距。
- 主界面与独立任务页统一处理透明状态栏，按最终主题配色选择系统图标深浅。
- 未安装或刷入手机，沉浸效果及返回动效待设备验证。

## v1.4.106 · 2026-11-05（本地 Debug）

- 外观设置新增“一键恢复默认主题”，恢复配色、背景、透明度和自定义文字；保留已选界面风格、预测性返回与高刷新率偏好。
- 主题商店导入时，将半透明文字色校正为不透明并检查文字/背景对比度；半透明页面和卡片颜色先合成到主题底色，避免整页透出底层背景。
- 导入主题的卡片透明度最高限制为 50%，预览和应用使用相同值；被限制时在应用前说明。
- 主页面拖动开始时识别纵向意图，纵向手势由当前页面列表处理，不再交给外层横向分页；横向翻页继续使用原有惯性和吸附。
- Android `assembleDebug`、`lintDebug`、APK 签名/版本和模块 ZIP 完整性核验通过；未运行测试套件。新版本的纵向/斜向/横向手势、多套主题对比度和恢复流程仍待手机验收。

## v1.4.105 · 2026-11-05（本地 Debug）

- 修正 NoMount 下“一处未通过挂载检查”的误报：不同系统字体路径可能返回相同的文件身份信息，原校验缓存会错误复用摘要；现在按系统可见路径分别校验，仍保留源文件摘要复用和变化检查。
- 设置首页固定在同一容器内，预测性返回时只改变显示位置，避免结束时搬移页面；主页面返回改为下次布局对齐，提前准备目标页相邻内容，减少提交时的同步布局工作。
- 预测性返回期间隐藏无关的预热相邻页，避免遮住真正的上一页，直到松手才突然切换。
- 同一主题的各页面共用一份背景解码结果，减少返回预览与相邻页面重复加载背景；不增加全局图片缓存。
- 主页面横滑需要更明确的移动，列表和滑块保持系统原触摸阈值，减少上下滚动时误切换页面；保留横滑惯性、底栏切换与返回历史。
- 设备只读诊断复现了旧版 14/15 的误报，并确认两个目标文件内容分别与清单一致；本次未安装新包，修复后的挂载结果、手势手感和帧耗时仍待验证。

## v1.4.104 · 2026-11-05（本地 Debug）

- 原厂字体扫描核验完成后，开机保护页改为“请重新应用字体”，提供“打开字体库”；修正扫描已完成却仍提示需要扫描的矛盾状态。
- 正在扫描或字体任务执行中时禁用重复扫描；保留正常字体预览、应用确认和重启要求，不自动应用或解除保护。
- 一次已确认的字体兼容切换只记录一条实际影响警告，能力检测和正常任务退出保留为详情；未知失败、超时、取消和清理未确认继续按原条件处理。
- 精简字重与斜体兼容提示，保留超范围字重和斜体效果的限制；不改变连续字重、字体处理、挂载与回滚条件。
- 包含 v1.4.103 的主题修正。日志来自 v1.4.84，不能据此证明最新模块仍有相同故障；手机验收待完成。

## v1.4.103 · 2026-11-05（本地 Debug）

- 主题商店改为全屏、大标题、横向标签/排序和大图卡片；支持热度/下载量、单/双列、卡片直接下载及底部文件导入，保留详情和应用确认。
- 修正 SukiSU 自定义主题色被壁纸色覆盖、界面风格未应用和 Miuix 原生配色被当成动态配色的问题；支持带负值的背景遮罩，保留旧字域配置的遮罩含义。
- 首页标题明确使用主要文字色，大卡片按界面风格取色；主题预览与实际首页共用文字、卡片和遮罩规则，应用前可选跟随系统、浅色或深色。
- 修正部分主题没有首页标题时显示 null 的问题，恢复默认“字域”；兼容已经保存的无效文字，并保留有效的自定义文字。
- 主题名称、作者与说明的空值不再显示为 null；主题预览与首页使用同一套文字回退规则。
- 主页“挂载方式”增加卡片底色，跟随主题配色和卡片透明度；标题与当前选项分行，窄屏和大字号更易阅读。
- 已只读核对“大肥鱼”实际主题包与固定上游格式；不改变系统字体、字体负载或挂载策略。编译、包检查和静态主题解包不代表手机验收。

## v1.4.102 · 2026-11-05（本地 Debug）

- 首页调整为 SukiSU 风格的主题大卡片、当前字体/字体库数量双卡片、设备信息；三个界面的顺序与首页留白统一。
- Material 悬浮底栏的选中宽度、文字和颜色同步过渡，玻璃模式不再跳到无展开的 Miuix 导航，保留滑动切换。
- 大卡片宽度与最低高度固定规则同步主题预览，导入上游首页大标题、统计标题、图片与贴纸，保留真实连接、任务与失败提示。
- 字体数量复用既有索引，区分未读取、上次记录和当前数据；当前字体可查看完整名称与状态。
- 新增内容不执行额外字体目录扫描，不改字体处理、挂载或回滚流程；编译与打包核验不代表手机验收。

## v1.4.101 · 2026-11-05（本地 Debug）

- 自定义首页、导航和设置名称；主题可携带文字，可选择是否应用。
- 首页卡片新增背景、最多 5 张贴纸及缩放、位置、旋转、透明度、模糊设置。
- 浅深卡片分别保存，图片与文字随主题及完整备份保留。
- 移除 5 个无调用的私有 Shell 辅助函数和未使用的主题加密写出 API；保留现有挂载、回滚与旧数据迁移路径。
- 构建与包完整性检查不代表手机验收；在线主题服务、实包导入和真机交互待验证。

## v1.4.100（2026-11-05，本地 Debug）

- 选择性移植 SukiSU-Ultra 最新固定提交的主题能力：主题浏览/搜索/分类/排序、单/双列、详情截图、下载校验与预览确认，支持导入 SukiSU v1–v4 包和导出字域主题包。
- 语义配色接入 Miuix/Material/COUI 控件、卡片与预览；新增 HSV/颜色值、浅深覆盖、背景矩阵/锐化/模糊/遮罩、16 KB 有界 JSON 编辑。自定义主题色不再被强制回退到内置色。
- 双模式主题预先保存两套配置和背景，切换只选取已保存资源。背景先规范化后事务应用，失败保留原外观；完整备份包含完整主题包并保留旧备份恢复路径。
- 在线来源首次显式同意后使用，同源 HTTPS、有界输入、四路 Range 与完成段账本、长度/摘要核对和受限预览缓存；不引入账号/评论/投稿、不上传个人资料。SukiSU 专用主页装饰不导入，相关限制在确认和文档说明。
- 版本、许可证与来源清单同步更新；Android 编译、vital lint、包完整性分别记录，不新增或运行测试套件。手机 UI、服务联调、包互通/备份恢复与性能待验证，未安装、刷入或发布。

## v1.4.99 （2026-11-04，本地 Debug）

- 解析用户 NoMount Suite 1.87 安装包，定位其对内部 `.sh` 实现的脚本接管规划与 24 字节 exit 0 占位机制，与用户“摘要正确、加载空返回”的证据吻合。五份内部实现拆为 `.lib` 并保留原 `.sh` 兼容加载入口，减少内部库被误当作独立挂载脚本接管的问题。
- 五份实现拆分前后字节摘要一致，保留原位置参数、CLI、字体生成、连续字重、源检查、挂载提供者与验证、回滚和开机保护。未使用 eval 或改写 NoMount 全局规则；新增库全部纳入模块清单，既有夹具依赖与语法清单同步维护，未新增或运行测试套件。
- 同时包含 v1.4.98 的应用检查传参、名称列表、搜索、目标进程定位和简短说明修正，以及 v1.4.97 独立状态读取。本地 Debug，需要更新模块并完整重启以刷新提供者原生接管计划。
- 静态解析、编译、语法和交付包核验分别记录；没有安装、刷入或新版本手机验收。现场驱动计划、状态、字体操作和不同 Root 管理器仍待设备回传，不将源码静态规划视为设备验收，也不宣称已实测加速。

## v1.4.98 （2026-11-04，本地 Debug）

- 修正 `app_coverage running/scan` 多传空参数而被后端拒绝的问题；检查入口前置，不再加载无关字体/挂载引擎。保留严格参数校验、Root 要求和实际错误。
- 应用选择改用声明 MAIN/LAUNCHER 查询范围的 PackageManager 名称列表，可搜索和直接打开；保持原选择，缺少桌面入口时可按包名检查。单独检查使用有时限和输出上限的 pidof/ps，再保留进程身份与字体来源验证；批量继续限量。
- “检查应用字体”默认只说明用途、操作与结论，原始结果按需展开；批量检查默认收起，详细教程放仓库。查询不常驻、不自动重复扫描，取消不伪装成检查错误。
- 用户 v1.4.96 采集证实轻量握手完整，完整状态在加载 runtime 后提前 exit 0；该文件内容尚未收集，不能归因于字体或 NoMount。独立 SH 补取固定运行文件摘要/内容，不自动修复，TXT 保存在 SH 同目录。
- Android 构建、vital lint、语法与交付包核验分别记录。未运行测试套件或进行安装、刷入、手机验收；不把编译或源码分析视为故障设备已恢复。只同步代码分支，不触发正式发布。

## v1.4.97 （2026-11-04，本地 Debug）

- 完整状态从通用桥中独立，在加载字体/挂载引擎前委托，使用自身模块路径；保留当前启动验证、回滚、保护、任务所有权和重启记录收敛。无运行任务不再启动两个任务控制器。
- 新 App 使用完整键值状态，逐项核对类型、字段数量、目录、数值和结束标记；旧模块使用原 JSON 接口。错误不重跑、不补默认成功，不修改字体或挂载策略。
- 导出诊断追加本 App 进程最近的握手/状态原始回复、退出码和时间；固定内存上限，不自动上传。
- 新增独立连接检查 SH 与相同内置副本；在旧 v1.4.96 上可直接运行，收集终端上下文、两种环境状态输出和必要的限时失败 trace。命令和文件输出受限，不安装、刷入、重启或执行修复。
- 用户 v1.4.96 报告缺少失败命令原始回复，尚未证明故障由 NoMount 或字体造成。Android 构建、语法和包检查分别记录；未运行测试套件，故障手机与旧接口/管道真机待验证。应用列表和全局文案优化先暂缓，优先处理此故障。

## v1.4.96 （2026-11-04，本地 Debug）

- Root 回复使用随机边界与双路完成码，不再在进程退出后按一次 available() 判定读取结束；保留总超时、取消和后台任务分离，无命令重试与常驻线程。兼容合并输出、CRLF 与分片，限制文本输出总量。
- 首次连接直接读取轻量键值握手，核对 UID、组件、模块身份、正规化目录与版本；保留旧版 JSON/probe，拒绝未知坏回复后静默进入完整状态。现行 ViewModel 的 JSON 入口支持前置文本、BOM 与多行对象。
- 状态读取失败保留已确认的字体与事务信息，未取得状态显示尚未读取；不因通信失败冒充默认字体或挂载成功，也不继续附加读取与预热。保留真实错误和退出码。
- 同时包含 FinaSU / Folk Mount 适配、故障记录卡片与默认字重修正。本地 Debug，编译与打包单独核验；未运行测试套件或安装、刷入。故障 NoMount 手机、旧模块兼容、管道行为及 FinaSU 均待设备验收；本版不保证绕过 Root 拒绝或隐藏策略，不正式发布。

## v1.4.95 （2026-11-04，本地 Debug）

- 根据 FinaSU 官方固定提交接入 Folk Mount 能力识别与标准树发布，避免将内置引擎当成缺少元模块的 KernelSU。Root 身份、安装提示、模块更新安装器及 post-mount 时序保持一致。
- 区分配置模式与本次实际引擎、内置 NoMount 与外部 NoMount；支持管理器原生回退和让位结果的后续核验。保留源、发布、路由与 PID 1 文件校验；关闭或失败不擅自换为字域自挂载，也不调用全局卸载或重跑提供者。
- “故障复现记录”使用统一主题卡片，缩短说明与操作文字，按钮支持换行；保留错误和采集隐私确认。沿用 v1.4.94 默认字重预览修正与此前防裁切工作。
- 本地 Debug。FinaSU 真机、临时 Root 软重启清理、旧版管理器和应用可见性均未验收；临时 Root 软重启尚未适配。未运行测试套件、安装、刷入或发布，不宣称修复 NoMount Suite 用户的 JSON 通信故障。

## v1.4.94 （2026-11-04，本地 Debug）

- 移除字体库、详情页与应用前对比中固定的 wght=400 预览覆盖。初次展示和恢复默认时不强制指定字重，由各自字体使用其默认轴设置；用户主动修改的预览值继续生效。
- 对比页仅在展开调整时复用现有轴缓存读取能力，按新字体实际范围显示连续字重滑块与默认值；不再固定为 100–900，也不因预览改动写入源字体、系统字重或应用方案。常规预览不额外发起字重元数据 Root 请求。
- 两个现行内部信息展示入口共用字重格式：可变字体优先显示经过数值范围检查的 fvar/wght 默认值，不将 OS/2 字重分类或未知回退 400 冒充轴默认值。静态字重保留读取结果，缺失时显示未读取。
- 已有导入前预览仍使用所选 TTC 字面的实际轴默认值，不根据文件名猜值；此次未改写字体文件、导入负载或组合方案。用户提供的 PingFangUI.tahoe.26.4.1.wght.wdth.ttc 字面 0 只读确认 wght 默认 500；另一款名字含“默认450”的字体实际轴默认 400。文件名不作为默认字重依据。
- 沿用 v1.4.93 防裁切比例与重复测量整理。本地 Debug，编译及打包完整性单独核验；未运行测试套件、安装或刷入。真实手机默认字重显示、TTC、连续预览、文章完整字库与性能待验收。NoMount 首页 JSON 报错仍缺受影响设备执行证据，未据静态包检查标记修复。

## v1.4.93 （2026-11-04，本地 Debug）

- 调整可变字体防裁切的大小判断：按基本中文、英文字母、数字、常用中英文标点、假名和韩文范围分别参照原厂所用行框与相应字形边界，不再用私用区、叠加标记等整库极端值压小日常文字。范围内仍测量连续变化的全部支持区域，不取默认字重或离散轴样本。
- 同一批次同一来源字面共用 UPEM 比例，各目标保留原厂行高换算，避免同一字体在不同替换位置被分别缩成不同大小。ColorOS 批处理与通用防裁切暂存入口均接入共用准备；没有可参照文字范围的目标保留全边界策略。
- 复用已校验摘要相同的来源测量；原厂全边界与文字范围在同一次头部读取中生成，缓存加入 cmap 与字形索引身份；TTC 相邻共享轮廓复用测量，只保留一份完整轮廓边界图。继续只写头部，保留源变化检查、逐表输出校验、挂载验证及回滚。无新增运行文件。
- 完整字形、映射与连续变化数据仍保留，全字库边界继续写入并核验 head。新增按范围的适配校验和全字库是否超界记录；不再宣称所有特殊符号都能塞进固定高度界面。静态字体原路径未改。
- 本地 Debug；编译和打包完整性单独核验，未运行测试套件或安装、刷入本版。新版显示比例、连续字重、应用裁切、QQ/微信字号跟随、速度与温度均待手机验收；不从源码改动推断实际比例或加速结果。

## v1.4.92 （2026-11-04，本地 Debug）

- 修正手机 v1.4.91 活动负载实际报告整套字体仅剩约 17.5% 的问题。可变元组按支持区域证明互斥，互斥变化取区间并集；目标边界参照可信原厂 glyf 实际边界和所选行框，不再把无关度量中的最窄下降值合并为全局限制。
- 保留已测量来源的轮廓与连续变化表原始字节，通过生成字体 UPEM 与原厂行高换算完成等比适配，移除整套 glyf/gvar 反复缩放和序列化路径；每个位置只写头部，特殊窄目标不再牵连其他位置。用户源文件、系统字号和 DPI 不改。
- 原始表逐表摘要替代输出再次展开轮廓，仍校验完整表清单、字符/连续变化数据、比例、边界和 TTC 合并结果；保留源变化检查、挂载验证及回滚。复用键包含原厂实际边界，TTC 缓存包含字面索引。无新增运行文件。
- 沿用导入按钮主题配色。本段仍用 FontTools 读取与写头部，没有宣称改为 HarfBuzz；没有安装、刷入、运行测试套件或新版实际字体应用，手机显示、速度、温度、连续字重及多 ROM 尚待验收。

## v1.4.91 （2026-11-04，本地 Debug）

- 字体库导入按钮移除固定浅蓝背景，使用成对的主题容器与内容色；图标、文字和导入进度使用统一内容色，禁用状态单独区分，适配浅色与深色主题。主题显示仍待手机验收。
- 针对连接手机 v1.4.90 的实际失败：防裁切任务停在 76% 阶段，多个工作进程重复处理同一份约 33.8 MB 可变字体，约 330 秒后因工作进程未返回结果而失败。已确认相关进程退出；没有证据将退出原因断定为 OOM，也未将此观察作为新版验收。
- ColorOS 防裁切在批次开始时汇总并核验原厂目标，同一字节来源共享测量和缩放结果，每个来源字面只生成一份校验模板；同一字体根据最紧实际行框使用统一比例，随后只写入各目标的 head/hhea/OS2。各输出保留其原厂行高，并逐表核验其余字符、轮廓、连续变化及布局数据与模板完全一致，TTC 合并后继续校验。
- 复用 FontTools 原有缩放处理器，分块处理字形与变化数据，减少处理后的重复对象遍历；使用速度优先的等值编码，不固定字重或删除变化数据。完全可变的头部写入批次使用单进程，准备过程降低自身优先级，静态字体原有并行路径保留。共享模板暂存有容量上限，处理后清理。
- 兼容生成阶段上报实际测量、缩放、保存、校验及文件完成数量，沿用原任务取消、超时、来源变化检查、挂载验证和事务回滚。工作进程异常日志补充真实退出状态；处理器身份包含并发组件，避免复用旧处理结果。
- 统一比例可能让部分原先较宽松的目标字体更小，具体显示仍需手机确认。未进行新版安装、刷入、字体应用、基准字库或耗时/温度对照测试；仅编译、语法和打包完整性核验，不能据此宣称已达到具体速度或解决所有发热。

## v1.4.90 （2026-11-04，本地 Debug）

- “保留系统字体”改为“保留原厂字体”：按界面文字、中文、英文、数字等已有分类整组勾选，也可搜索并选择具体字体文件；使用三态勾选显示部分保留，普通操作无需输入完整路径。读取已有原厂拓扑及既有角色策略，不扫描分区、不读取字体二进制、不放宽替换权限。
- 保存按钮自动检查更改，展示保留数量后确认保存，继续校验原厂信息、分组与规则令牌、任务互斥及原子保存。保存不改当前挂载，重新应用字体后生效。恢复默认、加载失败重试和高级路径规则仍保留；已有白名单或目录规则需明确确认后转换为勾选设置，避免静默改变其含义。
- 字体详情中的“字体内部信息”不再使用浅色模式下固定的灰蓝背景与边框，改用当前主题的表面色与轮廓色，随主题及深浅色切换。
- 修正当前字体详情底部把使用状态和重新应用按钮放入同一个叠层 Surface 的问题。使用状态只在名称下方显示，底部保留独立操作按钮，避免重复提示和按钮下方重影。
- 字体库与详情页的应用/重新应用按钮明确使用无阴影状态，保留禁用、点击及主题配色；未改动字体应用、挂载、防裁切或连续字重逻辑。
- 本地 Debug；构建、Python 语法和包完整性单独核验。未运行测试套件，未安装、刷入或发布，主题切换、按钮显示、列表分类与勾选保存仍待手机验收。

## v1.4.89 （2026-11-04，本地 Debug）

- 根据用户要求，撤回防裁切的默认字重静态化方案，明确连续字重为必要约束，并写入父级与本副本规范。
- 新增 TrueType/glyf 可变防裁切：保留 fvar/avar/STAT 轴与实例、原字符/UVS 映射、字形索引和 gvar 拓扑。全字形遍历可变元组，含 IUP 插值与嵌套 XY 组件，使用覆盖整个变化空间的保守边界计算统一缩放；同步缩放轮廓、变化增量与布局/度量变化存储，维持原 UPEM 与基线，沿用原厂行框及 MVAR 处理。
- 序列化后再次检查可变表、轴、字符映射、变化拓扑、有效轮廓变化与全范围边界。变换时移除失效 TrueType hinting，原文件不改动，输出验证不通过时保留当前字体。TrueType TTC 保留来源索引，合并后复核每面变化数据；共享轮廓表的区域字面复用测量。CFF2、索引不兼容集合和不支持组件不转为静态字重。
- 同一来源在 ColorOS 并行任务前共用测量摘要，相同行框在批次内复用输出；沿用完整结果缓存、源变化检查和原有挂载/回滚。新增运行文件已列入模块清单及处理器缓存身份。
- 保留前版 UI 精简。构建与包完整性单独核验；未运行测试套件，未安装、刷入或发布，新版手机连续字重、显示效果、多 ROM 与实际耗时尚待验收。

## v1.4.88 （2026-11-04，本地 Debug）

- 精简字体对比、文件位置、导入预览与导入结果四处界面。突出样例，长名称可展开，窄屏改用上下对比；预览参数与文件元数据按需显示，单文件隐藏翻页操作，成功结果移除内部实现说明。
- 文件路径不再重复展示，保存按钮只在修改后可用，读取失败可重试；保留原有目录迁移、完整重启和即时切换配置目录的语义。
- “字体应用范围”改为“字体替换设置”，路径规则折叠至高级设置，使用“保留这些字体”“检查更改”等文字。保留预览令牌与保存校验，读取失败不允许覆盖配置，未保存的编辑不冒充现有设置。
- 根据连接手机 v1.4.87 日志，修正可变字体启用防裁切后被静态来源检查直接拒绝的路径。复用现有原生实例化及回退组件，在暂存工作区按字体默认轴生成静态样本，复核来源身份、摘要、字符映射和变体映射，有限批次内复用同一来源，继续执行原厂契约、边界、输出和外层挂载/回滚验证。防裁切下字形固定为默认字重，不修改用户源文件。
- ColorOS 并行处理前共用同一不可变来源的静态样本，各工作进程仍独立核对身份和摘要，减少重复实例化；继续使用现有最终负载缓存及其字体/系统/原厂快照/处理器/开关身份，保留命中后的输出和挂载验证。新增样本准备数量与耗时日志；实际切换耗时未测量，不据此宣称加速。
- 将简短文案、隐藏设计与实现说明、信息去重、长名称和大字号适配写入父级及本副本 AGENTS.md。
- 本地 Debug；未运行测试套件，未安装、刷入或发布。旧版失败日志已核对，新版手机防裁切与 UI 验收、多 ROM、TTC 和固定字库挂载验收仍待完成。

## v1.4.87 （2026-11-03，本地 Debug）

- 应用字体确认成功后立即更新首页名称，作废提交前的状态读取，随后读取实际验证结果；保留重启、失败和回滚状态，不用新名称覆盖新的真实故障。
- “通知与实时活动”并入设置首页的“管理与维护”卡片；开机保护、Google 字体兼容统一使用设置卡片，控件之间保留间距。
- 精简设置、通知、导入和对比页提示，保留必要的功能、操作结果、重启与影响提醒。
- App 移除字号控制，只保留全局 DPI，普通字体、可变字体、组合与系统默认均显示；新增仅修改 DPI 的事务命令，不写入系统字号或粗细，并保留用户/DPI 变化检查、结果验证和回滚。
- 防裁切移至“设置 → 字体防裁切”，按字体保存；移除 ColorOS 独占限制，为其他 ROM 的已验证原厂槽位接入边界适配与集合逐面处理。原有静态来源、原厂基准和输出安全条件继续保留；未开启时不增加此处理流程。
- 更新版本、独立 APK 与内置同 APK 的模块 ZIP；本地 Debug，未自动安装、刷入或发布。未运行测试套件，手机交互、多 ROM 防裁切与固定字库挂载验收仍待完成。

## v1.4.86 （2026-11-03，本地 Debug）

- 修正失效规则链接被当作未配置的问题；通用及兼容入口继续执行限制，恢复默认字体不受损坏规则阻断。
- 修正导入预览元数据晚到时默认字重未更新的问题，保留用户拖动后的预览选择。
- 当前字体对比读取本次启动通过验证的 PID 1 中文槽位文件，并核对内容与清单；字体库源文件替换或删除不冒充当前。目标侧每次打开重新导出并核验摘要，复用既有渲染器。
- 生成组合的两种应用按钮补齐对比确认，取消仍保留生成结果及原重启选择。
- 核对 v1.4.70 用户日志，保留已有 NoMount Suite 适配与同 ROM 完整快照恢复，补查识别和恢复路径；不把源字体损坏或 ROM 升级当作已证实原因。
- 新包须重新编译和核验；未在反馈设备验收，未发布至 GitHub，不宣称实际挂载已恢复。

## v1.4.85 （2026-11-03，本地 Debug）

- 基于 GitHub 最新 v1.4.84（91773127）独立实现功能选择性移植，不复制参考项目代码，不修改原 VFS 挂载架构。
- 将固定测试语料 r1 恢复为用户原始附件字节并禁止 Git 换行转换，使实际 SHA-256 与既有清单一致；不改动任何测试字符和序列。
- 角色识别升级至 revision 3，精确识别并保护 RedMagicDigit、ZDigit / ZDigitVF 专用时钟字体；普通 Digit、ColorOS OSans 数字及等宽字体仍遵循原有分类。
- 新增字体槽位规则管理，可限制白名单、黑名单与目录；先预览候选数变化再确认保存，规则只能缩小范围，保存不更改当前挂载。有效配置原子保存并保留上一版，无效配置不能进入新字体应用；通用与兼容处理、集合补齐和缓存身份均接入规则。
- 选择导入文件后先预览，复用原生渲染组件与原有导入队列。支持自定义文字、可变字重、多文件移除和 TTC 字面选择；ZIP 仅列内容，WOFF / WOFF2 依据系统能力预览，失败时仍可导入。临时文件只放 App 缓存，取消后清理。
- 应用不同字体前，以已核验生效的字体作为左侧、目标字体作为右侧，统一文字、字号和预览字重；默认字体、来源不明和重新应用同一字体仍使用原确认流程。预览参数不写入系统设置。
- 日志页增加用户主动启动的限时故障记录，最长 120 秒，使用轮转与压缩体积限制。停止仅作用于本次采集，校验 boot ID 与进程启动身份；默认不读取原始 ANR / DropBox，导出后由用户检查和分享，不自动上传。
- 编译、针对性自动检查与包完整性验证分别记录在本次交付目录。Windows 旧兼容回归的同项失败已与原 v1.4.84 对照，不能计为通过；未完成 Linux 全量回归、手机操作和固定字库挂载验收，本版不进入正式发布。

## v1.4.84 （2026-11-02，正式版候选）

- 继续修复正式发布回归夹具：统一测试输入的字体前缀，补齐启动保护、体检与字体切换的真实模块依赖，并同步诊断导出目录替换、旧版归档源码范围及安装完成提示的换行检查。
- 体检脚本迁入 common 后，其独立命令私有函数与 App/router 的同名函数按精确文件集合登记；新增第三处定义仍会阻断发布，不放宽其他重复函数检查。
- 保留相较上一正式版 v1.4.70 的累计功能改进。生产字体处理、挂载、回滚与取消逻辑未改动；v1.4.83 工作流已验证取消测试通过，完整源码、固定签名和打包仍须由本版本工作流重新核验。
- 手机设备矩阵保持待测，不以测试夹具修复或自动构建代替真机验收。

## v1.4.83 （2026-11-02，正式版候选）

- 继续 v1.4.82 正式版候选的发布修复，保留相较上一正式版 v1.4.70 的全部累计改进。
- 为通用字体部署和挂载回归夹具补齐实际启动脚本所需的 `legacy_identity.sh`，使临时模块能够执行原有激活、挂载和回滚断言；不删除检查或改变生产挂载逻辑。
- 同步 Google 字体兼容集成测试的当前模块 ID 和统一数据目录断言，保留原有日记格式、只读状态查询及恢复行为检查。
- 完整源码回归、正式签名、模块打包和更新清单同步仍由发布工作流核验；本地针对性检查不代表完整 CI 或手机验收通过，设备矩阵保持待测。

## v1.4.82 （2026-11-02，正式版候选）

- 相较上一正式版 v1.4.70，累计改进 NoMount Suite 适配、原厂字体扫描、旧目录迁移清理与 Root 管理器内的单模块显示；刷入默认普通 Root，也可选择临时 Root。
- 修复 ColorOS 17 使用 TTC 字体集合时，兼容别名错误等待重写产物而使字体应用中断的问题；保留集合中的全部字面，继续执行现有来源、输出、挂载与回滚校验。
- 修复旧版升级读取旧字体状态时寻找新版辅助脚本的路径问题，并确保 NoMount CLI 探测前已创建模块日志目录。
- 校准 Hybrid Mount 规则与黑名单的兼容回归检查，使其使用当前“Ziyu”模块 ID。
- 修正正式发布校验中的旧项目名断言，避免自动发布在版本解析阶段提前失败。
- 修复旧重构系列的更新清单判断：显示版本重置时，按持续递增的安装编号决定能否更新。
- 累计增加自定义预览文字、卡片透明度和日志导出入口，改进模块按钮打开 App、搜索间距和软重启确认；修正透明卡片内部投影色块及 Android 16.1 实时活动请求的系统版本边界。
- Android 编译、Lint 与针对性回归结果见本次交付记录；完整发布检查由 GitHub 工作流执行。设备矩阵保持待测，不将自动构建或历史设备观察表述为本版手机验收。

## v1.4.78 （2026-11-02，本地 Debug）

- 修正卡片底色已透明但仍保留原生硬件投影的执行路径，避免投影内部的遮挡区域透过底色呈现矩形色块。共享 Card 和 Surface 根据最终底色 alpha 决定投影：半透明／全透明时关闭投影，不透明时保留原高度。
- 覆盖 Material、Miuix 和 COUI 的可点击／不可点击表面，以及原生卡片额外的外部投影；保留边框、文字颜色、布局和点击反馈，不对整张卡片内容设置透明度。
- 保留 v1.4.77 的卡片透明度、模块启动修复和普通 Root 默认。字体生成、原厂扫描、挂载与回滚脚本未修改。编译与打包检查见交付记录；没有添加或运行测试，用户截图场景和三种风格视觉效果待新版手机验收，未自动安装或发布。

## v1.4.77 （2026-11-02，本地 Debug）

- “设置 → 外观与主题”新增卡片透明度，支持 0%–100% 调节、效果预览、保存和恢复默认；默认 0% 维持原有外观。三种风格的共享卡片与主要页面卡片底色一同调整，文字、按钮和弹窗底色不整体变淡；拖动只更新预览，点击保存才写入偏好。
- 每次刷入均默认普通 Root，不再将旧配置中的临时 Root 选择继承为默认。音量上键为普通 Root，下键为临时 Root；超时或无法读取按键时保存普通 Root，App 内仍可修改，真实 late-load 会话继续自动识别。
- 修复模块管理器操作／播放按钮按包名发送隐式桌面 Intent，导致 App 已安装仍报“无法解析启动入口”的问题。现在通过系统包管理器查询当前用户的真实启动组件，再显式打开，兼容 App 包名与 Activity 命名空间不同的情况。
- 打开已有 App 时沿用桌面启动的任务标志；记录组件查询和启动的实际结果，不再把所有启动失败都提示为“请解锁手机后重试”。首次安装仍使用既有校验和安装流程。
- 保留 v1.4.76 自定义预览文字和内部源字体误报修复。手机原始日志确认处于解锁状态，完整组件启动已实测；本次脚本与构建包的具体核对范围见交付说明，不将临时脚本核对当作新版模块已刷入验收。

## v1.4.76 （2026-11-02，本地 Debug）

- 字体库增加“预览文字”入口，支持编辑、保存和恢复默认；卡片与详情中的综合预览共用保存内容，按 Unicode 码点计算最多 200 个字符，取消不覆盖已保存文字。
- 模块管理器的“操作／播放”按钮改为：已经安装 App 时直接打开，未安装时安装内置 App 后打开。打开已有 App 不重复安装或哈希 APK；Android 多用户场景先为当前用户注册已有包，安装时仍使用原完整性校验。
- 修复旧版 `.luoshu-font-store` 内部源字体被当成额外系统槽位，导致已应用字体仍提示“用途待确认”。当前与旧版内部目录使用相同分类；真实字体槽位、源文件哈希与符号链接依赖验证继续保留。
- 有真实部分异常时简要说明还有多少处挂载检查未通过或尚未确认生效，具体字体路径、失败原因和证据保留在诊断报告，减少主界面的术语和路径堆叠。
- 增加当前/旧目录源文件分类及源文件损坏回归验证；符号链接依赖案例在支持符号链接的测试系统执行。测试夹具使用固定 boot ID，支持 Windows 本地执行。
- 固定语料 r1 与缺字/挂载判定规范进入项目测试资料。v1.4.75 连接手机的字库与文件读取观察单独记录，不能视为 v1.4.76 已刷入验收；原生渲染或未执行的项目明确标为待测。
- 预览保存、三种界面风格、已安装/首次安装后打开及多用户操作待手机验收；未自动安装本包、刷入模块或发布。

## v1.4.75 （2026-11-02，本地 Debug）

- 字体库、日志、字体选择和字体检查弹窗统一搜索图标槽位，图标前方至少保留 16dp 空隙；共享当前三种界面风格，并同步旧界面源码。
- 修复安全体检、安全清理和恢复默认字体固定寻找 `system/bin/ziyu-health`，在私有目录或旧版命名布局中报脚本不存在的问题。三项操作共用当前/旧版路径解析，并向脚本传入已连接模块目录。
- 体检实现迁移到模块 `common/ziyu_health.sh`，保持在字体负载以外；原命令作为兼容入口保留，报告、失效锁/PID 清理和恢复逻辑保持。App 继续接受旧版模块已有体检脚本，全部缺失时明确报告组件缺失。
- 安全页增加体检用途与清理范围说明。体检读取字体模块状态；清理仍只处理已确认失效的切换锁和任务记录，不删除字体或其他模块。
- 包含 v1.4.71–74 修改。验证范围为源码语法、Android 编译、APK 签名和模块包完整性；未添加或运行自动化测试，新旧模块体检/清理、三种风格搜索留白及手机字体操作待验收。

## v1.4.74 （2026-11-02，本地 Debug）

- 首次安装和升级刷入时均可选择 Root 类型：音量上键为普通 Root，音量下键为临时 Root。选择在旧配置迁移后保存，供 App 和模块运行时共同读取，可在 App 中继续修改。
- 30 秒未按键时保留原设置，首次安装默认普通 Root；Recovery 或无法读取输入设备时直接保留设置，不无限等待。配置原子写入，不改写仍在运行的旧模块配置。
- 安装完成提示区分普通和临时 Root；目录升级仍要求完整重启一次。选择临时 Root 不替代管理器实际软重启能力检查，也不自动执行重启；真实 late-load 会话仍自动识别。
- 包含 v1.4.71–73 的兼容、数据目录迁移、单模块、日志导出与命名整理。验证范围为源码语法、Android 编译与打包完整性；未运行自动化测试，音量键、升级选择保留和设备重启流程待手机验收。

## v1.4.73 （2026-11-02，本地 Debug）

- 当前 Shell/Python 接口、构建变量与工作流标识统一为 `ziyu` / `Ziyu` / `ZIYU`。隐藏运行、负载、事务和缓存目录改用 `.ziyu-*`，命令与启动器改为 `ziyu-*`、`ziyud`、`ziyu-python`；本地 ARM64 Python 启动器同步重新构建。
- 旧 Android 源码与对应既有测试源码移至当前项目的 `ziyu.legacy` 命名空间，资源、品牌文件与本地许可证文件引用同步整理。当前 App 包名和签名身份保持原值。
- 新字体生成名称、字体库备份和组合方案等导出标识统一为 `ziyu`，导入继续接受旧版格式；GitHub 优先读取新名称的签名配置，并兼容原有仓库 secret，不更换签名。
- 升级读取旧隐藏负载及待重启事务，保持来源检查、摘要校验、挂载验证和回滚条件。导入的旧字体字节、XML 和已签入哈希清单保持完整，旧格式仅用于读取和迁移；下次明确应用生成新名称负载。
- 旧路径识别、恢复记录格式、卸载清理和版权来源中的必要旧名有意保留。旧版已收纳到字域锁目录里的扫描锁也纳入归属和占用检查后的清理范围。
- 验证范围为源码语法、Android 编译、模块清单及包完整性检查；未运行自动化测试，旧版升级、字体显示、备份恢复、挂载与重启仍待手机验收，不据此宣称性能改善。

## v1.4.72 （2026-11-02，本地 Debug）

- 日志页增加并排的“清空日志”和“导出日志”按钮。导出完整诊断报告，不受搜索筛选影响；显示导出进度，导出期间禁用清空与重复导出。
- 报告使用当前字域存储位置下的 `reports` 文件夹，不再额外创建大小写不同的 `Ziyu` 目录；布局附件与报告使用同一时间戳，结果窗口可复制保存位置。
- 软重启和挂载变更的第一层确认使用实心主按钮与描边次按钮，文案明确继续进入重启方式确认，保留最终执行前的确认步骤。
- 重启方式确认框先显示能力检查进度，避免检查期间没有反馈；阻止重复检查，关闭窗口或选择完整重启时取消未完成的检查，防止窗口再次弹出。
- 包含 v1.4.71 的兼容和目录迁移修改。验证范围为本地编译与包完整性检查；未运行自动化测试，三种界面风格、大字号及手机实际导出/重启待验收，不据此宣称实际提速。

## v1.4.71

- 修复 NoMount Suite 1.85 的 ABI 目录命令识别，以及 Suite 与旧 NoMount 规则命令格式不同造成的读取、软重启清理和回滚不兼容；只处理字域来源规则，保留公开属性与其他模块规则。
- 手动扫描原厂字体时，允许在系统文件 ROM 身份一致、快照完整且哈希验证通过的情况下重新读取已保存的原厂字节；绕开设备拒绝独立 EROFS 视图的路径。新 ROM 或快照缺失不复用旧基准。
- 运行目录、原厂扫描工作目录、扫描任务锁和 Google 字体恢复记录统一收纳到 `/data/adb/ziyu`；迁移用户自选的旧 `/data/adb/ziyu-data` 内容并修正保存位置。升级后的首次完整重启自动清理明确归属于字域的旧运行目录和锁，挂载或任务仍在占用的内容保留并记录。
- 停止安装独立 Zygisk 实验性预加载组件，升级自动退役自有旧组件，设置页移除对应开关。主模块名称改为“字域字体管理器”，不将原生预加载库合并到主模块根目录，以保留未启用 Zygisk 时的主模块加载。
- 验证范围：本地构建与包完整性检查随交付记录；未运行自动化测试，尚未在反馈设备刷入、重启或验收字体显示。原始 EROFS 视图 I/O 错误在无可信快照的设备上仍需设备日志定位。

## v1.4.70（2026-10-31）

相较上一个正式版 v1.4.58，汇总发布前各轮修复：

- 打开 App 轻量检查系统更新，确认变化后后台重新读取原厂字体清单；修复手动扫描启动、完成结果与重试问题，改善部分挂载环境的原厂字体读取。不自动循环扫描、刷模块或重启。
- 新增按字体开启的 ColorOS 自动防裁切，默认关闭；目前主要用于静态字体及已保存静态组合，开启后须重新应用，保留不支持来源的明确限制。
- 移除主页全局粗细滑块，统一由系统设置调整；App 的字号、DPI 和恢复默认操作不再写系统粗细。保留组合选轴及多字重。
- 同步本次启动的字体生效状态，改善缺少系统要求字重时的兼容处理，以及模块连接和相同兼容位置的重复处理。
- 返回按实际进入顺序，保留筛选和滚动；修正新版手势抖动、玻璃底栏采样和重复页面状态注册闪退。统一字体名称、任务按钮与搜索间距。
- 真机观察来自发布前 v1.4.65 的扫描/应用/重启和 v1.4.69 的页面回归；不冒充 v1.4.70 正式签名包验收。其他主题、机型和完整设备矩阵仍待验证。完整用户说明见同版本 Release notes。

## v1.4.69（2026-10-31，本地 Debug）

- 修复已抓到的两次 `IllegalArgumentException: Key Library was used multiple times` 闪退。根因是页面状态保存者随页面在懒加载分页器和返回预览间搬移，交接时旧的注册尚未释放，新位置再次注册同一个页面键。
- 每个页面使用固定场景位置和唯一状态保存者，取消跨分页器子组合的状态搬移。分页器仅提供测量、滚动位置和原有吸附行为，场景按该位置绘制页面；手势预览、完成和取消只修改图层。页面保持有界的相邻预备范围，避免永久保留全部页面。
- 保留实际返回顺序、滚动和筛选状态，以及固定背景层的玻璃采样；不改字体、挂载和 ROM 扫描。构建、包完整性及连接手机回归范围见本次交付说明，未验证场景保持待验收。没有上传或发布。

## v1.4.68（2026-10-31，本地 Debug）

- 玻璃底栏的背景采样从移动的前景页移到固定的完整页面背景层，包含返回预览、当前页和不透明底色；避免前景随手势移出屏幕或交接时隐藏后采到空背景导致黑闪。
- 底栏排除在自身采样之外，保留原模糊与玻璃效果、返回历史、取消回弹、页面滚动与筛选保存；无可见玻璃底栏时不额外采样。
- 仅修改 App 图层，不改字体、挂载和 ROM 扫描。构建、包完整性与实际手机检查范围见本次 dist 交付说明；其他设备/主题与帧耗时未据此作结论。没有上传或发布。

## v1.4.67（2026-10-31，本地 Debug）

- 主页面按实际进入顺序返回，重新选择历史页面时收回到该记录，避免主页、字体库、组合、设置之间循环堆叠；任务页的标题返回与系统返回使用同一份历史。
- 预测性返回将同一份实际页面在预览层和分页器之间搬移，保留滚动、筛选与页面状态，不再另造一份内容不同的主页预览；设置详情也复用真实设置首页。
- 松手完成后保持目标预览至页面提交经过帧边界，避免先清零位移再重建页面；取消回弹被下一次手势打断时保留可见位置，删除旧动画强行归零的路径。
- 返回手势期间阻止横向分页竞争，底部导航保持稳定；保留取消手势、普通返回与 Android 旧版本的返回路径。
- 仅修改 App 导航与动画，不改字体、挂载及 ROM 扫描；编译、包完整性及手机检查范围以本次 dist 交付说明为准，不以源码修改推断流畅度或耗时改善。没有上传或发布。

## v1.4.66（2026-10-31，本地 Debug）

- 设置首页和状态详情使用主页同一份字体名称与生效状态，修正模块字体 ID、字体库显示名与待生效状态分开显示造成的不一致；返回手势预览同步使用相同状态。
- 字体刷写页的诊断导出、刷新按钮与主页统一为透明背景及相同图标尺寸，保留原点击范围、导出功能与忙碌反馈。
- 字体库搜索图标增加 12dp 起始内边距及 4dp 尾部间距。
- 本次为 App 界面修改，不更改字体生成、原厂读取、挂载、系统字号或粗细。编译和制品完整性验证、实际手机检查情况以 dist 本次交付报告为准；没有 GitHub 上传或发布。

## v1.4.65（2026-10-31，本地 Debug）

- 修正 Android mksh 的状态分隔符模式解析，已有 OTA 待核验状态不会再被误判为无更新。
- 手动原厂扫描独立于 OTA 标记，实际扫描、生成拓扑并提交绑定当前 ROM 的回执后才返回完成；修正重新扫描时被旧回执提前判定完成的问题。
- 开机保护页提供手动原厂重扫入口，待扫描提示也覆盖非 OTA 情况，正常进入页面仍只读状态。
- NoMount 重定向下，扫描器在独立挂载命名空间中，以只读 loop 映射当前 PID 1 挂载的 EROFS 块来源，获得独立原厂 inode。校验来源、只读标记与设备身份，读取字体/XML 目录后释放专属映射；不卸载现有字体、不修改 NoMount 规则、不复制或扫描整块系统镜像。暂不扩展没有可信 lower/mirror 的非 EROFS 特殊来源。
- 同一供体生成且原厂不存在的 ColorOS CJK 兼容别名，复用真实槽位的已校验输出；保留实际不同供体和原厂独立槽位的处理。
- 早期桥派生入口继承已解析的模块绝对路径，避免 common/.. 路径使升级目录判断和连接路径缓存失效。



## v1.4.64（2026-10-31，本地 Debug）

- 模块连接使用独立只读握手：只读身份和本次启动的缓存信息，不初始化字体引擎或调用完整状态检查。冷启动模块路径定位与实际请求共用同一次 su；首页可先显示连接，字体生效状态随后读取，连接成功不等于挂载验证通过。完整状态读取复用一次 Root 身份，并跳过旧启动周期的保护状态查询。
- App 进入前台执行轻量 ROM 身份比较，普通未变化情况不完整扫描。首次缺少可比记录只建立观察基线，读取失败不推断更新；可信记录变化或已有待核验保护时，通过已有监督器发起后台原厂字体与拓扑扫描。模块安装、未完成开机或字体切换进行中时暂缓，不自动刷入模块、重启或重新应用字体。
- 扫描按 ROM 身份持久记录自动尝试，正在运行则复用，失败或中断后不自动循环重试，用户可到开机保护手动重试；扫描状态在前台有限跟进，进入后台停止 UI 轮询而保留后台任务。扫描与字体切换互斥，保留源变化、输出、挂载及回滚检查。
- 原厂扫描在清单和拓扑完成后提交 ROM 回执；扫描开始和完成的 ROM 身份不一致则拒绝有效回执。已成功的安装扫描可形成回执供 App 复用，默认字体恢复后的保护可收尾。包含 v1.4.63 的手动扫描任务与重试修正，诊断补全观察记录、自动尝试和核验回执。
- 仅本地编译、脚本语法和 APK/ZIP 完整性核验；不添加或运行行为/性能测试，不安装、刷入、上传或发布。实际连接耗时、Root 修改 build 文件时的识别、自动/手动恢复和反馈设备仍待手机验证，不能据源码修改宣称实测提速。

## v1.4.63（2026-10-31，本地 Debug）

- 修正手动原厂扫描任务的启动和结果提交：由工作进程单独发布运行与完成状态，避免快速完成后被启动方覆盖；每次扫描绑定独立请求，旧工作进程不能回写新任务。
- 扫描重试先核对模块、任务、监督器与进程身份，仅回收已确认停止的自有任务和异常退出遗留的计时文件；正在运行的扫描继续复用。已核验且处于默认字体恢复状态时直接完成保护收尾，避免重复扫描。
- 开机保护命令使用专用入口，页面跟进用户手动发起的扫描并显示后台真实结果；诊断报告补充扫描日志、任务状态与退出证明。普通字体切换不新增完整扫描，保留原厂来源、输出、挂载验证和回滚条件。
- 本次仅本地 Debug 编译、Shell 语法和包完整性检查；不运行行为/性能测试，不安装或上传。反馈设备运行 v1.4.59，尚缺手动扫描失败时的后台日志，本版修正已确认的代码问题，不能代替该手机验收或宣称扫描提速。

## v1.4.62（2026-10-31，本地 Debug）

- 字体详情增加按字体保存的“自动防裁切（ColorOS）”开关，默认关闭以保留已有观感；开启后重新应用这款字体时测量普通文字的实际轮廓。超出可信原厂行框时，对同一目标字体面使用统一的等比缩放和最小必要基线偏移，不逐字压缩，也不统一拉大行高。未超出时保留原比例。
- 接入单字体槽和 CJK 集合逐面生成的实际输出路径；校正后逐个核对已替换字形的真实边界，仍越界则保留原负载并报告失败。原厂布局、行距、竖排原点、来源变化、输出契约、挂载验证及回滚继续保留。静态字形轮廓缓存区分缩放和基线，切换缓存区分防裁切开关与实现版本。
- 开启时选择已接入防裁切的 ColorOS 物理字体兼容路径，挂载模式保持用户选择。普通静态字体及已保存的静态组合可用；可变/彩色来源或缺少可信原厂快照的槽位明确停止处理，避免没有执行适配却提示成功。关闭后重新应用恢复原比例。偏好随模块升级保留；具体变换参数随生成报告和缓存保存，变换不支持直接预览或即时生效。
- 包含主页删除粗细滑块、提醒到系统设置调整的修正；字号、DPI 和恢复默认不写系统粗细，系统粗细变化不再阻止无关的显示调整，字体工作室的选轴和多字重功能保留。
- 本次本地 Debug 编译、语法与制品完整性核对；没有添加或运行行为/性能测试，没有安装、刷入或上传。缺少美团当前字体数据与设备复现，不能宣称截图中的裁切已完成手机验收，也不作提速结论。

## v1.4.61（2026-10-31，本地 Debug）

- 移除主页全局字体粗细滑块，改为提醒用户在手机系统设置中调整粗细。三套主题使用同一主页卡片，提示始终显示。
- 应用字号、DPI 或恢复默认数值只处理字号与 DPI，不会提交或归零系统粗细；删除全局粗细写入及 Root 运行配置桥，旧客户端提交粗细修改时明确拒绝且不执行写入。
- 系统粗细在其他位置改变时，不再因过时的粗细值阻止字号、DPI 调整；仍保留 Android 用户、字号和 DPI 的提交前比较、实际回读与失败回滚，回滚也不覆盖系统粗细。
- 主页读取显示设置不再额外解析字体字重能力；字体工作室的字体选轴、多字重和既有字体生成流程保留。
- 本次仅本地 Debug 编译和制品完整性核对，不运行额外测试，不安装、刷入或上传；用户手机验收及美团顶部裁切的具体定位仍待完成。

## v1.4.60（2026-10-30，本地 Debug）

- 字体缺少系统要求的精确字重或斜体时，在规划阶段选择现有兼容引擎继续处理。例如字体支持 100–900、系统请求 1000 时，使用可用的边界粗细，不伪造 1000 字重，也不移除输出校验。
- 改用兼容引擎时显示一次警告弹窗，并在进度中标明当前引擎；任务继续运行。通用引擎可恢复的尝试按警告记录，最终编译、清理或挂载失败仍保留真实错误。
- 首页全局字体粗细在保存设置后，同步并核对系统实际运行配置；仅传递粗细变化，不回写旧的语言、字体大小或 DPI 快照。失败时恢复原设置并核对回滚，不再把设置库写入成功当作运行配置生效。
- 全局粗细仍受系统和应用渲染方式影响；自带字体、固定字重或显式变化轴的界面可能不跟随。包含 v1.4.59 的软重启状态同步修正。
- 本次仅本地构建及制品完整性检查；无 ADB 设备连接，新包弹窗、全局粗细和重启后的实际显示均待验收，未据此宣称性能提升。

## v1.4.59（2026-10-30，本地 Debug）

- 回到 App 前台重新同步字体状态；启动验证未结束时限时跟进，完成、失败、切换任务或进入后台后停止，避免一直停在“已准备，待本次启动验证”。状态跟进不重复扫描字体库或生成字体。
- 已完成激活并通过同一请求、本次启动、当前字体和清单摘要校验的任务，返回实际应用结果，不再继续提示重启。历史任务记录和未消费队列保护保留。
- 设备旧版只读记录确认 iOS 字体 15 个槽位通过挂载验证；新包界面同步及完整软重启流程仍待验收。

## v1.4.58（2026-10-29）

- 修复检查模块更新对额外校验附件的强依赖：先比较实际已安装模块与正式 Release，只有有新版本且无待重启模块时才获取安装所需摘要；优先读取 GitHub 官方 Release API 的 ZIP SHA-256，旧 Release 缺少摘要时继续使用原有校验附件。
- 下载流 SHA-256、正式下载地址、ZIP 模块身份/版本、Root 临时文件哈希及安装后模块元数据确认继续保留。没有通过跳过这些检查来安装模块。
- 补全检查更新与下载/校验阶段失败的日志，避免只有管理器运行后才有日志；日志写入失败不会把已成功的管理器安装误报为失败。导出的诊断报告包含这两份更新日志。
- 更新页区分“已是最新”和“当前模块高于线上正式版”。当前手机为本地 v1.4.57，检查时线上正式版为 v1.4.55，因此不会提供降级按钮。
- 包含 v1.4.57 的原生结果写入及兼容生成优化。未在手机安装/刷写本次产物，也未执行真实模块升级验收。

## v1.4.57（2026-10-29，本地 Debug）

- 原生桥生成的 TrueType 字形保持已编码状态写入，避免逐字解码坐标、重复计算边界及重编码；保留端点、指令和坐标流长度检查，以及逐面输出契约。
- 可变字体兼容生成只读取垂直虚拟度量点，不再为此逐字深复制全部变化数据并插值原厂轮廓。继续检查点数和 VVAR 侧距条件，保持竖排原点与变化值。
- CFF 的实际输出边界检查后保留原生字节码，按来源、轮廓种类和缩放缓存结果；缓存沿用现有 64 MiB 总预算。
- HyperOS 普通 Unicode 字体的路由裁剪优先使用原生 HarfBuzz。变体选择符、旧编码及符号映射继续走已有显式闭包路径，保留来源变化和输出校验。
- 包含 v1.4.56 的下伸字母、连写和边界扩展修复。桌面性能与一致性核对见同版本说明；手机应用、重启后显示和耗时仍待验收。

## v1.4.56（2026-10-29，本地 Debug）

- 修复 q、y、g、j 等下伸字母仍显示系统原字体：允许单字体槽和中文集合扩展 `head` 全局轮廓边界以及 hhea/vhea 的极值统计，避免只因超出原厂统计范围就留下 OEM 字形。用户字形不缩小、不裁切；原厂行距、竖排原点、映射、字形编号和布局规则仍受契约校验。
- 修复低 UPEM TrueType 字体合成连写时误用曲线紧边界计算侧距，导致 ff、ft、ffi 等 16 个连写被可变字体侧距规则留下的问题，改用正确的控制点边界。
- 用户字体在留存 ColorOS 英文字体槽中的误保留由 21 个降为 0。完成 TrueType、CFF2、宽字形/深下伸轮廓和合集逐面证明的桌面定向核对；旧版契约仍可核对。手机显示尚待验收。

## v1.4.55（2026-10-29）

- 减少 ColorOS 在多个系统字体位置重复处理相同字体的时间；OnePlus 15 同条件下，该兼容阶段从 110.099 秒降至 55.907 秒。此数据只代表兼容阶段。
- 修复 fi 连写仍显示旧字体，以及静态/可变字体混合处理时部分字符替换结果不稳定的问题。
- 修复合法的大型多面中文字体集合被误判超限的问题，并改善大型字体集合的生成速度。
- 调整软重启期间的字体加载判断，优化页面返回的手势预览与取消效果。
- 保留 Emoji、图标、等宽字体以及字体来源、生成结果和失败回滚检查。完整应用和其他设备组合仍待验收。
## v1.4.54（2026-10-29，本地 Debug）

- 修复原厂多面 CJK 集合生成时误用 128 MiB 单文件输入限制，导致合法 TTC 在合并后被拒绝的问题。单面输出仍限制为 128 MiB，多面输出按面数及本次请求剩余的 384 MiB 总预算约束。
- 合并时直接向临时文件写入并保留 FontTools 表共享，逐次限制文件大小，超额不发布；保留逐面契约、源变化检查及原字体回滚。
- 包含 v1.4.53 的原生 CFF 转换；编译、包完整性和本地验证范围详见同版本说明，用户设备应用尚待验收。


## v1.4.53（本地 Debug 试用）

- CFF/CFF2 目标增加原生批处理：TrueType 供体在 C++ 中分解轮廓、精确升阶二次曲线并反转方向，生成无提示和子程序依赖的 Type 2 程序；CFF/CFF2 静态供体使用现有固定 HarfBuzz 读取轮廓。
- 边界计算与 Type 2 编码原生化；曲线数据与目标 FD/字宽分离，保留每个原厂字体面自己的私有字典、字形编号和排版表。
- 多面集合按目标 UPEM 在父进程一次准备不可变缓存，由有限 worker 只读共享；64 MiB 缓存预算、源变化、取消、契约、输出验证和回滚条件保留。无法处理的轮廓或浮点舍入边界逐字形回退，非标准 CFF FontMatrix 保留现有转换。
- 包含 v1.4.52 的软重启清理判定与两层跟手返回修正。桌面验证与耗时对照见本次版本说明；不以桌面数字宣称手机提速。本次仅本地交付，未上传或发布。

## v1.4.52（本地 Debug 试用）

- 修正软重启回滚先遇到子挂载 ESTALE、后成功分离父挂载时，仍将已经消失的子挂载记录作为未完成目标，导致本次激活中止、第二次软重启才成功。现在在整个逆序清理结束后，用新的 PID 1 挂载表复核失败目标，仅剔除已确实消失的目标。
- 仍存在的目标（包括其他模块接管的目标）继续保留；来源归属、命名空间、剩余私有挂载、工作目录保留和字体激活验证保持。未改为按按钮来源清除重启提醒。
- 预测性返回改为前景保持不透明并随手势滑出，真实目标页在下层以视差联动；取消手势同时恢复两层，提交后进入目标页。设置详情和根页面共用同一手势状态，保留返回取消、输入与无障碍预览隔离。
- 本轮仅本地编译、打包和完整性核对，不额外运行测试；手机新包试用待用户确认。未上传或发布。

## v1.4.51（本地 Debug 试用）

- 修复 ColorOS Tango 持久进程误触发 NoMount 软重启窗口拒绝；保留受控阶段、命名空间、来源、锁和回滚检查。
- 组合生成及原厂槽位补齐拉丁连字轮廓，解决 fi 连写仍显示原字体；保留 GSUB 排版规则与字形 ID，新引擎身份使旧生成缓存失效。
- 减少自动化重复的完整 runtime 检查、Android 构建及无关 Beta 专项；语法扫描排除构建产物，关键发布检查保留。
- 本轮仅本地打包试用，未发布；手机软重启与实际渲染待验收。

## v1.4.50

- Material 浅色主题的普通卡片和可点击卡片现在都会使用 1 dp 主题描边；此前默认边框计算后没有传入 Material 卡片，浅色卡片与页面融在一起。显式自定义边框仍优先使用。
- 修复 App 覆盖更新或进程重启后，把磁盘恢复的已结束导入记录当成新完成事件，再发一次“导入完成”通知。历史记录仍可查看，新的导入结果以及暂停、恢复通知保持正常。
- 修复 SukiSU Ultra + NoMount 软重启路径在旧外部规则残留时，仍将字域字体负载路由到旧位置并阻止新负载激活的问题。pre-stop hook 只标记待清理；`stop` 完成后，post-fs-data hook 在 zygote 已停止、PID 1 命名空间匹配且字体事务锁可用时，按字域虚拟/真实路径和模块分区映射局部清理旧规则。清理失败恢复原规则，不清全局规则，也不接管 NoMount metamount。该互斥只覆盖字域自己的字体任务，不限制任意 root/ADB 或第三方后台 CLI。
- 包含 v1.4.38 的部分原生字体处理路径：静态 TrueType 字形准备、可变字体实例化、Google 字体裁剪，以及 CFF2 导出冻结默认轴；不适用的输入继续走原有 FontTools 路径，CFF/CFF2 曲线转换和原厂契约流程并未整体原生化。验证数据和范围见 v1.4.50 版本说明。
- 验证：Kotlin 编译与 Debug assemble 通过。Windows Gradle worker 有 ClassNotFound 问题；从 Gradle 导出的原始测试 classpath 直接运行 `NativeImportNotificationSpecTest` 与 `NativeImportQueueStoreTest`，11 项全部通过。`scripts/mount_nomount_backend_test.sh` 覆盖 pre-stop 延迟、post-stop 外部规则清理、保留其他模块规则、锁忙拒绝、失败回滚和 namespace/目标不匹配拒绝，已通过。用户规则快照只读规划识别到 22 组字域映射，没有在手机删除规则、刷入或执行新 hook；手机软重启、完整字体应用及视觉验收待完成，正式 CI 仍待运行。

## v1.4.38（本地 Debug 候选）

- 字体槽兼容和 TrueType 原厂集合增加静态字形原生批处理：解码、复合字形分解及缩放在 C++ 中完成，复用同一供体、同一 UPEM 的结果。原生字形缓存与现有轮廓模板共享 64 MiB 预算；小槽位、TTC 供体、点匹配复合字形等仍使用现有路径。
- 通用编译器的原厂几何参考、已落盘输出验证、设备槽位实例化增加 HarfBuzz 原生优先；已修改的内存字体继续从实际内存表验证，避免读取未修改的源文件。
- Google 字体兼容可在一次原生操作中完成字符裁剪与选轴；目标仍为可变字体时保留轴。字体名称、字重、原子保存及 /data/fonts 的 fs-verity 封装仍沿用既有流程。
- CFF2 导出 TTF 时优先原生冻结默认轴，后续曲线转换与排版校验保留。CFF/CFF2 曲线转换和原厂排版契约发布尚未整体原生化，不声称全流程原生。
- Google 字体无需裁剪或改轴时直接沿用来源，避免不必要的原生进程、哈希与临时副本；原生字形缓存预算不足时避免先生成再丢弃。
- 修正原生路径处理重合闭合控制点时的轮廓边界情况。源变化、取消、输出验证、原厂字形映射、缺字回退、挂载验证和回滚条件保留；旧 revision 2/4/5 激活负载仍可验证。

## v1.4.37（本地 Debug 候选）

- 修复静态字体只含 Medium 等可用字重时，自动流程先进入要求精确字重的通用编译器并记录 static-weight-fallback 错误。现在基于新生成且已校验的 FontPlan，在规划阶段选择字体槽兼容引擎，跳过不适用的 XML 路由和通用编译；仍须实际生成、输出校验、提交成功后才返回任务成功。
- 通用编译器的源可变字体实例化接入现有 HarfBuzz 原生桥。通过原生输出校验后才使用，无法处理时回退 FontTools，记录实际引擎及回退原因。静态字体保持既有字重检查，保留整体可变字体的模式也不会被强制冻结。
- 原生桥身份纳入编译缓存条件，原生输入及运行文件保留变化检查；旧 revision 2/4 已激活负载仍可验证，缓存重新生成须符合当前代码身份。
- 不清除历史报错记录，不补造源字体缺失的字重或字形。约 99 秒的字体槽兼容生成仍未改为原生，不宣称手机提速。完成本地构建与包完整性检查；未运行测试，手机应用与耗时待验收。


## v1.4.36（本地 Debug 候选）

- 修复 Miuix、COUI 主题加载器仅缩小布局而仍按库默认直径绘图，导致小尺寸状态图标中的圆弧偏移、越界和裁切；绘制直径现在跟随容器实际约束，并在非正方形容器内居中。
- 保留主题配色、确定进度和不定进度的原生动画；Material 加载器沿用现有实现。
- 本地 Debug 构建与包完整性检查；未运行测试，手机视觉验收待完成。

## v1.4.35（本地 Debug 候选）

- 修复后台服务验证当前启动字体后，误将验证结果重写为待重启字体并清除重启提示；保留共享验证器提供的实际字体、来源证明和当前开机记录。
- 即使旧版本已丢失重启标记，完整匹配的待生效事务仍会显示待重启；字体库和管理器避免把未激活的选择标为使用中。已热挂载且回调请求匹配时沿用原有生效状态。
- 保留来源、输出、挂载验证和回滚；设备实际刷入、重启和显示待验收。

## v1.4.34（本地 Debug 候选）

- 修复液态玻璃底栏上滑隐藏时，背景采样层先于退场动画销毁，可能短暂变黑的问题；保留上滑隐藏、下滑恢复。
- 提前准备预测性返回的上一页，避免手势开始时首次创建页面；手势结束后的补间时长随剩余距离缩短，取消手势仍恢复原页面。
- 核查已有字体日志：旧版本存在当前开机与挂载验证记录不一致，不能当作当前版本应用完整的证据；保留 v1.4.30/1.4.32 字体覆盖修复，最新设备状态和显示仍需验收。

## v1.4.33（本地 Debug 候选）

- 修复系统更新（OTA）后字体不再挂载、软重启反复无效：OTA 改变构建指纹后，开机保护会阻止挂载，直到为新系统重新扫描原厂字体基准并重新准备字体负载。此前只有「设置 → 开机保护 → 重新扫描原厂字体」能解除，软重启每次都会落到同一受阻状态，字体入口也会直接报「系统字体基准尚未核验」。
- 软重启现在检测到 OTA 保护时，先在后台完成原厂字体重扫与字体负载重备，完成后自动执行软重启；调用立即返回，不阻塞界面，结果写入 `logs/soft-reboot.log` 与 `logs/boot-ota-guard.log`。
- 字体切换与组合字体入口在遇到「需要重扫」时会自动重扫一次并重试，不再要求用户先离开流程去开机保护页。
- 新增 `common/boot_ota_recover.sh` 承载重扫与重备逻辑；保留原厂布局契约、源变化检查、输出校验、挂载验证、事务回滚与既有 OTA 保护语义。
- 本版仅本地构建打包，不安装、不刷入、不上传；系统更新后的实际挂载与软重启行为待手机验收。

## v1.4.32（本地 Debug 候选）

- 修正集合逐面替换把「默认 UVS 条目」指向的字形也整批保留原厂的问题。Noto CJK 集合里约 1.35 万个汉字字形被默认 UVS 引用，原先全部保留原厂可变字形，与替换后的组合字体字形字重不一致，造成同一段中文粗细混排。现在只保留非默认 UVS 目标（format-14 直接命名的专用变体字形），默认 UVS 解析到普通编码字形时允许替换；字形 ID 与 format-14 表字节不变，原厂布局契约与输出校验保留。
- 设备导出字体实测（同一组合来源 + 原厂集合，完整五面 + 独立契约验证）：首面替换中文字 17,166 → 30,652，保留共享槽 13,539 → 402（常用汉字仅 3 个，其余为兼容汉字、标点与组合符号）；其余面替换数同步提高；契约验证 PASS，输出体积由 125.4 MB 降到 123.1 MB。
- 同步更新回归断言：默认 UVS 目标现在跟随替换，共享槽位与未覆盖字形仍保留原厂。
- 本版仅本地构建打包，不安装、不刷入、不上传；手机显示与字重一致性待验收。

## v1.4.31（本地 Debug 候选）

- 集合逐面与兼容槽位的生成证明/报告新增被保留原厂字形的明细：字形名、码位、触发原因、宽度、侧距与轮廓边界，最多记录 16 条；替换行为、安全判定与布局契约不变。
- 设备导出字体对照：简体与繁体槽位各保留 2 个原厂字形，均为零宽组合符号 U+0334（COMBINING TILDE OVERLAY）与 U+0335（COMBINING SHORT STROKE OVERLAY）。两者轮廓横跨原点，右边界侧距为 -260 / -282，低于原厂 `hhea.minRightSideBearing`（-198），按既有度量契约保留原厂；与汉字字重混排无关，也不会被当作汉字参与排版。
- 本版仅本地构建打包，不安装、不刷入、不上传；手机显示与诊断展示待验收。

## v1.4.30（本地 Debug 候选）

- 修复可变 TrueType 原厂槽位的字形边界和侧距因取整相差一个字体单位时，被误判并保留原厂字形，导致同一段中文字粗细不一致。仅修正该微小偏差，保留布局契约、源和输出校验及回滚。
- 使用手机导出的实际组合字体及原厂中文槽位在电脑上验证；手机显示待验收。

## v1.4.29（本地 Debug 候选）

- 修正 Zygisk 预加载已收到本次开机回调时仍显示“等待框架加载”，返回页面时刷新状态。回调不等于排除列表中的应用显示已验证。
- 已读取设备上的回调记录；新版本界面、排除场景尚未在设备验收。

## v1.4.28（本地 Debug 候选）

- 修复选中的物理字体已准备、正在等待重启时，模块更新错误检查当前空的原厂负载而中止；迁移并校验已提交的待生效事务，保留既有开机切换与回滚。
- 保留文件缺失、事务标识不匹配、校验失败等保护。手机实际刷入与重启尚未验证。

## v1.4.27（本地 Debug 候选）

- TrueType 与 CFF2 可变字体的中文、英文和数字供体优先使用固定版本 HarfBuzz 原生实例器；SVG 表要求字节保留。稀疏损坏的 gvar 会在临时副本上仅移除损坏字形的变化记录，再尝试原生实例化，并提示该字沿用原始轮廓；原生仍失败时回退 FontTools。输出经过映射、字形、字宽、轮廓边界与来源变化检查，准备缓存绑定引擎和选择逻辑。
- 修正集合字体面选择忽略 wght 可变范围，以及只传入 weight 未设置 wght 轴的问题；HyperOS 静态目标实例化复用同一原生路径。
- 集合编译、合并与校验分别更新任务状态，组合子任务采用实际生成阶段消息；状态查询避免重复重写相同模块描述。
- 安全与维护增加 Zygisk 预加载配套组件的状态、开关和本次开机回调记录；仅框架实际加载回调时执行。App 增加 LSPosed 入口，对用户手动勾选 App 的系统 WebView 页面文字尝试使用当前系统字体，保留图标和代码区；具体限制与使用步骤见 `docs/WEBVIEW_LSP.md`。
- 本地 Debug 产物；电脑测量不代表手机应用耗时，手机显示、进度和性能待验收。
- 同输入电脑实测完整组合准备：iOS26PingFangUISC 可变字体 700 字重，FontTools 43.154 秒，Windows 原生 HarfBuzz 桥 2.840 秒；全量字宽、字符映射和 92 个抽样轮廓核对通过。Android 原生可执行文件尚未在手机测试，此数字不代表整次应用或手机耗时。

## v1.4.26（本地 Debug 候选）

- CJK 集合在完整内存契约核验后，仅对明确不变的排版表复用原厂字节，变化表保留既有处理。输出、合并与独立证明验证新增原始表字节校验；不满足原字节时回退到原有完整契约验证。
- 已加载的证明表不从旧 reader 字节冒充验证，旧版证明仍按旧契约处理。原始来源、输出校验与回滚保留。
- 本次本地 Debug，在电脑进行格式回归和同输入五面性能测量；手机挂载与显示尚未验收。

## v1.4.25（本地 Debug 候选）

- 原厂 CFF/CFF2 集合逐面替换的曲线转换改为「精确二次→三次度提升」：不再使用 Qu2CuPen 搜索近似合并样条（多段二次曲线合并成较少三次曲线），每个二次曲线段按数学等价方式提升，来源为 glyf 时仍做轮廓方向反转。Type 2 指令压缩、跨面模板复用、来源/原厂布局/输出哈希/逐面证明与统一回滚检查保持不变。
- 桌面同条件实测（真实设备组合来源 + 32 MB 原厂集合，完整五个字体面构建并独立契约验证）：v1.4.24 为 96.97 秒，本版 89.81 秒（-7.4%）；输出由 121.37 MB 变为 125.38 MB（+3.3%，仍低于 128 MB 限制），两次验证均 PASS。
- 字形核对：对改动字形逐字比较宽度、锚点、边界、面积符号与原厂 PROTECTED 排版契约，结果随交付记录保存；曲线由近似改为精确后编码字节不同，渲染轮廓允许的差异不超过舍入误差。
- 试过但未采用的优化：把轮廓录制与边界测量合并到一次绘制（实测更慢，已回退）；关闭 Type 2 指令压缩（快约 2.8 秒/面但输出 +5.3%，集合会逼近 128 MB 上限）。
- 本版仅本地构建打包，不安装、不刷入、不上传；手机实际耗时与输出体积余量仍待实测。

## v1.4.24（本地 Debug 候选）

- 修正 ColorOS 简繁体等不同原厂槽位因来源/行度量相同而整组串行：按独立槽位调度，以原厂快照大小估算负载，优先分配重任务。最多 3 个进程及原内存预算保持不变。
- 保留每进程 donor/模板复用，metrics-only 结果仍在同组同进程复用；保留来源检查、原厂契约、输出验证和统一提交/回滚。日志增加槽位 worker 与批次任务数量。
- 手机 v1.4.23 最近应用成功 176 秒，其中 ColorOS 84 秒；该记录不是 v1.4.24 性能验收。本版仅本地构建打包，不安装、不上传。

## v1.4.23（本地 Debug 候选）

- 对设备日志确认的 CFF2 集合瓶颈，复用同源、同缩放的已编码 CFF/CFF2 轮廓，减少跨字面重复曲线转换和指令优化。缓存包含 CFF1 宽度编码，目标 Private/FD 和字体布局保持独立，与 TrueType 共用每 worker 64 MiB 模板预算。
- 保留来源、布局、输出、挂载与回滚检查，增加逐面及集合阶段耗时和 CFF 缓存命中记录，不延长时限或增加并发。
- 只读检查的设备仍是 v1.4.21，历史成功任务约 472 秒；这不是本版速度。尚无本版手机显示及同条件性能验收。

## v1.4.22（本地 Debug 候选）

- 同一来源、相同目标缩放比例的 TrueType 轮廓转换结果在 worker 内复用，使用不可变字节模板；每个目标字形仍独立解码，避免原厂变化/度量修改互相污染。额外缓存每 worker 最多 64 MiB（含估计条目开销），计入并行内存预算。CJK 集合编译改为每 worker 打开一次来源，保留全部来源、布局、输出验证与回滚。
- 字体库每张卡片新增“导出 TTF”，支持导入字体及已保存组合字体；多文件/多字重、TTC 可选择字体面，通过系统文件选择器自定保存位置。普通 TTF 原样复制、可变 TTF 保留轴、TTC 单面提取、OTF 转换 TrueType 轮廓；可变 CFF 明确提示默认轴静态导出。输出回读验证字符/字形索引、排版表与 SHA-256，失败清理新建目标文件。
- 保留原字体 ZIP 归档；修正 Root 创建的私有缓存所有者和 SELinux 访问标签，避免 App 读取复制文件失败。
- 本地候选尚无同条件性能测量与手机验收，不从源码优化推断提速比例；不自动安装、刷入或上传。


## v1.4.21（本地 Debug 候选）

- 修正 Shell `/proc/uptime` 与 Python 单调时钟混用：Shell 从所属监督器读取任务运行秒数，避免设备休眠消耗字体计算预算。时钟文件只在任务期间存在，随监督器清理；写入失败时外层总时限仍保留。
- 原厂 CJK 集合生成有独立进度；首次进入该阶段只追加一次 360 秒预算，默认普通路径 360 秒、集合路径最多 720 秒，外层监督器另留 15 秒收尾。保留取消、身份校验与子进程回收。
- 字体任务前台服务持有临时 CPU 唤醒锁（最长 16 分钟），任务完成、取消、服务销毁或系统超时时释放，不要求屏幕常亮。
- 不删减来源、原厂布局、输出、挂载验证或回滚条件；实际应用成功和耗时仍须手机验收。本轮不运行行为测试、不上传云端。


## v1.4.20（本地 Debug 候选）

- 设备 v1.4.19 的本次失败发生在 ColorOS 兼容生成阶段，360 秒后终止，未进入原厂集合最终校验。
- 有可信原厂快照的槽位直接生成最终兼容字体，省去被后续重建丢弃的中间度量文件；worker 内复用当前来源解析、字形录制与边界，换源/退出时释放。
- 保留原厂契约、源变化/输出校验、统一提交和回滚；其他原有路径、360 秒时限及挂载策略保留。
- 本轮仅本地交付；性能与手机实际应用仍待验证，不能将源码优化当作实测提速或完成验收。


GitHub 上一正式稳定版为 v1.4.2。v1.4.3–v1.4.18 是之后的本地工作副本记录，没有分别作为正式 Release 发布；v1.4.19 汇总其用户可见改动。

## 新增

- 增加系统字体大小、DPI 与可用字重调整、用户目录迁移与备份、主题背景图片，以及通知/实时活动、主题配色预览和页内预测性返回。
- 完善原厂 TTC/CID 集合逐面生成与回执：共享槽位冲突或不安全字形保留原厂，其余可安全替换的部分继续处理；组合结果对话框统一主题样式，字体任务通知点击回到主页。

## 修复

- `inspect_donor` 不再把 `globalUiCandidate` 的全量覆盖条件当成整面替换门槛；仍保留“中、大小写英文字母、数字”的基础探针，以及轮廓支持和非彩色检查，不再要求全量汉字、常用汉字比例或标点覆盖。缺少某个来源字形时交给既有逐字保留原厂逻辑处理。
- 原厂集合验证 CLI 新增单个实际组合来源 `--source` Path 并交给验证器。历史日志中五个 face 生成 `PASS` 后，验证步骤曾因 argparse 不认识该参数而 exit 2，尚未核验来源；现在可执行实际来源校验并记录真实错误。不能据此称该次手机切换成功。
- 修复 `app_bridge` 普通状态入口未加载只读状态函数时可能出现的未定义命令；调用可选状态函数前检查其是否存在。不恢复热切换，不改变挂载策略。既有 `scripts/app_bridge_status_test.sh` 已 exit 0，状态、自挂载失败、过期证明、待重启、Universal 与回滚断言均通过。
- 修复共享原厂槽位映射冲突、极端水平度量与不支持轮廓导致整面失败的问题。预加载清单按中文、拉丁字母和数字路径交错，使用源/可见文件身份与挂载证明，不扫描目录、不读取 `/data/fonts`；清单 socket 与 JNI 回执连接分开，普通及 DenyList 回执按 ABI 和代际保存。

## 优化

- 原厂集合逐面编译可按 CPU、内存和来源大小进行最多 3 个进程的有界并行，并复用进程内来源轮廓缓存。源变化、契约、输出、挂载、证明、统一提交和回滚条件保持。
- 桌面结果不能代表手机并行性能；Windows 对比未运行手机侧 fork 并行路径，当前没有手机耗时或超时余量实测，不宣称具体提速。

验证边界：十项集合回归、Android Debug 构建、双 ABI 原生构建和本地 51 项包完整性检查已通过。Windows 使用 ADB 只读导出的当前组合与原厂快照运行生产 build CLI，五面生成全部 PASS；随后 `validate --source --require-proof` 退出 0 / PASS。桌面单进程 build 与 validate 分别耗时 278.250 秒和 12.719 秒，不代表手机耗时或提速。既有 `scripts/app_bridge_status_test.sh` 已 exit 0，状态、自挂载失败、过期证明、待重启、Universal 与回滚断言均通过；正式 CI 结果仍待定。本轮未在手机安装、切换字体、重启或对照显示，设备矩阵仍待测。预加载仍要求 Zygisk 执行回调且已验证字体路径可见；强制排除阻止回调、提前撤挂载和 OEM 独立字体管线不在保证范围。详见 [v1.4.19 正式版说明](RELEASE_NOTES_ziyu-v1.4.19.md)。

# ziyu v1.4.18 — 组合结果对话框样式统一与通知点击回主页（本地 Debug 候选）

修正两处用户可见的界面/导航问题，字体生成、挂载、校验与回滚逻辑不变。

- 生成组合字体后的结果对话框此前直接使用 Material 的 `AlertDialog` 与 `TextButton`，在 Miuix、COUI 主题下与其余页面不一致，三个操作（「应用并重启」「应用，稍后重启」「仅保存」）也显示为纯文字。现在统一使用项目随主题分派的 `ZiyuAlertDialog`、`ZiyuText`、`ZiyuOutlinedTextField` 与按钮组件，按填充/描边/文字的固定层级全宽排列；同文件的「重启应用字体」选择与「N 秒后完整重启」回退对话框一并统一。
- 字体任务通知与实时活动（流体云）的点击目标此前带 `EXTRA_OPEN_TASK_CENTER=true`，点进去直接进入任务中心/日志页。现在改为打开主页，任务中心仍可从主页进入；原生导入任务的通知行为不变。
- 未在手机安装、刷入、重启，三主题实际视觉、按钮点击与实时活动胶囊跳转仍需真机验收。

# ziyu v1.4.17 — 组合字体集合逐面并行与真实字体容错（本地 Debug 候选）

按用户要求优化手机端应用字体/组合字体的执行速度，并用用户桌面字体目录里的真实字体做回归。测试发现部分真实来源会让集合生成整面失败：个别字形超出原厂极端水平度量，或 FontTools 无法转换全离曲线轮廓（on-curve-less）。本版同时修正这两类真实失败。

- 优化：原厂 CJK 集合逐面编译改为按 CPU、可用内存与来源大小有界并行（`font_parallel`，最多 3 个进程）；每个进程内跨面复用已解析的来源轮廓与边界缓存，减少重复回放。源变化检查、逐面布局契约、输出哈希、逐面证明、提交与回滚仍由父进程完成，生成字节与串行结果一致。
- 修复：真实来源中个别字形超出原厂字体面极端水平度量时，保留该原厂字形并记录 `retainedUnsafeSlots`，不再整面失败；FontTools 无法转换的轮廓（例如 on-curve-less 曲线）同样逐字保留并记录 `retainedConversionSlots`。
- 回归：用用户字体目录中的 10 个真实中文字体（含可变字体与不同字重）对同族 Noto Sans CJK CFF/CID 原厂集合做逐面预检与完整构建；修复后均可完成逐面生成与集合契约校验，保留槽位有明确记录。
- 桌面端同条件对比（同一组合来源、同一两 Sans 面原厂集合、同一 fontTools 4.63.0）记录修复前/后耗时与输出 SHA-256；并行收益在桌面 Windows 上无法使用 fork 路径，因此只作为参考，手机端实际耗时与 360 秒任务超时余量仍未实测。
- 本版不改挂载方式、字重策略、缓存复用与回滚条件；未在手机安装、刷入、重启或做显示对照验收。

# ziyu v1.4.16 — 组合字体原厂集合共享字形修复（本地 Debug 候选）

用户手机 v1.4.10 日志中的组合字体切换在兼容路径失败：中文/英文取幼圆、数字取数字新的组合，在逐面生成原厂 NotoSansCJK 集合时报告「原厂共享字形 U+00A0 对应不同来源轮廓，不能安全覆盖」，整个集合生成与本次切换中止。

- 原因：本机原厂 NotoSansCJK 集合把 U+0020 与 U+00A0（以及 U+002D/U+00AD/U+2011、U+00B7/U+2022/U+2027/U+30FB、U+2003/U+3000、部分部首与统一汉字等别名组）映射到同一个原厂字形，只保留一个宽度；而组合来源为这些字符提供不同字形或宽度。一个原厂槽位无法同时容纳两个不同的来源字形，原实现把这种无法满足的映射当成致命错误。
- 修正：集合逐面编译遇到这类共享字形冲突时保留该原厂槽位，并把被保留的槽位与字符记录到逐面证明（`retainedSharedConflictSlots`、`retainedSharedConflicts`），不再中止整个集合；其余可安全替换的中文、拉丁和数字字形继续替换。原厂 cmap/UVS、字形索引、布局与垂直度量契约、逐面证明、输出哈希、源变化检查和回滚条件全部保留。
- 日志中另一条「文本目标包含无效动作：/system/fonts/NotoSansHanifiRohingya-Regular.otf」是 v1.4.10 通用计划校验问题，v1.4.11 已修正，本版包含该修正。
- 本地用用户提供的两个字体生成组合字体，并对同族 Noto Sans CJK CFF/CID 原厂集合（head/hhea 数值与诊断一致、fontTools 4.63.0 与模块内置运行时相同）复现原错误；修正后完成逐面生成、逐面证明与集合契约校验。未在手机安装、刷入、重启或做显示对照验收，也未测量手机端集合逐面编译耗时与 360 秒任务超时的余量。

# ziyu v1.4.14 — 修复色彩设置行底色（本地 Debug 候选）

- 修复更换主题色后“色彩风格”行出现与卡片不一致的矩形底色；“色彩标准”行同步处理。卡片统一绘制背景，内部列表行透明显示，保留原有三主题控件、文字颜色及点击选择行为。
- 字体编译、挂载、源变化检查、输出验证与回滚执行不变，通知、实时活动及预测性返回保留。

验证范围：Android 编译与包完整性检查见交付目录；未运行行为测试、安装或刷入，浅深色、纯黑、图片背景及三主题换色效果尚待手机验收。详见 [v1.4.14 说明](RELEASE_NOTES_ziyu-v1.4.14.md)。

# ziyu v1.4.13 — 通知、主题交互与预测性返回（本地 Debug 候选）

- 通知与实时活动独立设置页，按实际授权/类别/分组状态逐步引导，系统设置返回后自动同步；加入不影响真实任务的十秒预览通知。
- 主题页按参考图改为单手机预览、快捷多色选择、四种明暗模式和风格/标准单选。固定色自动退出壁纸取色，明暗与纯黑一起保存，切换主题保留页面状态，玻璃开关保留模糊偏好。
- Android 14+ 页内预测性返回支持跟手预览、取消恢复与完成后导航；旧版和关闭选项时普通返回，首页系统返回桌面不拦截。预览层屏蔽操作，字体/挂载/回滚脚本保留。

验证范围：构建及包完整性结果见交付目录；未运行项目行为测试、安装或刷入，新版手机交互与实时活动展示尚待验收。详见 [v1.4.13 说明](RELEASE_NOTES_ziyu-v1.4.13.md)。

# ziyu v1.4.12 — SukiSU 双主题样式适配（本地 Debug 候选）

- 参考 SukiSU-Ultra main 固定提交 df84920，将 Miuix 和 Material 3 Expressive 样式适配到现有主题，保留 COUI。Material 更新主题动效、圆角、色调卡片按压和实体/玻璃悬浮导航；低版本回退保留。
- 外观页增加浅深色实时预览、九种取色风格、新版 2025/经典 2021 配色与樱花等主题色，原有颜色与偏好保留。新配色设置纳入完整备份；COUI 继续使用自己的主题与控件。
- 登记上游固定版本和 GPL 第 3 版许可证，不替换字体、挂载、缓存或回滚执行逻辑。沿用现有库的兼容 API，不移入上游 Root/内核功能。

验证范围：Android 编译和包完整性见交付目录；未运行行为测试、安装、刷入、重启或发布。手机视觉、交互及资源耗时尚待验收。详见 [v1.4.12 说明](RELEASE_NOTES_ziyu-v1.4.12.md)。

# ziyu v1.4.11 — 本地显示配置与计划校验修正（本地 Debug 候选）

- 字体大小、粗细和 DPI 首次读取后保存本地；普通读取和重复返回主页复用已确认值。安装阶段尝试初始化，失败由首次打开补齐；修改前后仍核对系统实际值，保留回滚与手动同步。
- 设置 → 文件与配置位置支持自选显示配置目录，复制回读和源身份核对后切换；保留原文件与小型内部镜像，外部目录暂不可用不强制重复查询系统。ROM 变化或无有效缓存时重新读取。
- 字体轴按实际源文件身份持久缓存；命中不导入字体解析库。原厂快照复用分支延迟加载编译器，保留原有校验。具体耗时仍待同条件实测。
- 修正当前手机日志 NotoSansHanifiRohingya-Regular.otf 已明确保留却被文本动作校验拒绝的冲突，通用计划可接受显式保留。未知、受保护字体及输出、路由、挂载与回滚检查不变。

验证范围：语法、Android 编译和打包完整性结果见本次交付目录。仅只读检查现有手机日志，未运行项目行为测试、安装、刷入或重启；新版本手机功能与耗时尚待验收。详见 [v1.4.11 说明](RELEASE_NOTES_ziyu-v1.4.11.md)。

# ziyu v1.4.10 — 部分文字仍为系统字体修正（本地 Debug 候选）

- 通用计划与切换门禁共用未知槽位动作规则：允许角色策略明确要求保留原厂的槽位继续留在计划内，未知槽位自动替换仍不允许；修正 `FZZWXBTOT_Uni.ttf` 等保留目标导致整条通用路径退出的问题。
- ColorOS 静态字体兼容编译不再因原厂组合字形引用基础字母而连带放弃替换。只为保留组合字形创建需要的原厂部件副本，并复制嵌套引用、提示指令、度量、gvar 与 HVAR/VVAR 有效映射；原有字形 ID、字符映射、布局与可变轴保持。保存后回读校验保留字形和副本，字体容量不足只保留受影响链。
- 无可替换字形时保持可信原厂槽，不把未验证来源作为该槽的输出。诊断记录中文、英文、数字替换数与部件副本数；代码变化进入原有缓存身份，重新应用将重新生成受影响缓存。
- 继承 v1.4.9 已有功能与有界并行，不改变挂载方式、启动生效流程或回滚条件。具体 App 自带字体、实际系统路由及真实越界/缺字仍需分别判断，不能承诺每个 App 全部替换。

验证范围：编译、语法与打包完整性结果见本次交付目录；不运行项目测试或操作手机。尚未完成手机字体效果、可变轴和资源耗时验收。

详细说明见 [v1.4.10 说明](RELEASE_NOTES_ziyu-v1.4.10.md)。

# ziyu v1.4.9 — 实时活动与字体处理（本地 Debug 候选）

- 首次进入申请通知权限；独立实时活动开关关闭时仅提示一次，点击进入系统设置，设置页保留入口。
- 字体任务在提交 Root 工作前立即发布通知，支持的系统携带实时活动请求与简短胶囊文字；进度服务运行时后台按 4 秒间隔读取，相同内容不重复发布。
- 字体库删除、应用及重新应用统一为三个主题的实体按钮，保留删除限制和确认。
- ColorOS 度量与通用字体编译增加有界多进程，按允许 CPU 和可用内存选择最多 3 个进程；分组保留缓存复用，源变化、输出校验与统一提交保留，失败回收子进程。
- 不绑定核心，不并行挂载或事务提交；未完成手机显示及同条件性能验收，不能宣称已实测加速。详见 [v1.4.9 说明](RELEASE_NOTES_ziyu-v1.4.9.md)。

# ziyu v1.4.8 — 字体完整性与崩溃修复（本地 Debug 候选）

- Gemini 崩溃日志明确为 `/data/fonts/files/.../GoogleSans-Regular.ttf` 的 `verity bit was removed`，不是换行字形解析异常。Google 字体桥此前把不具备 fs-verity 的副本 bind 到受保护路径。本版先恢复账本中自有的旧替换，再为模块副本建立内核校验，保留目标字体的 PostScript 名称与 fontRevision；应用命名空间内的复制暂存也重新建立校验，并核对挂载后可见校验摘要。原始更新字体、系统验证代码、签名信任与全局策略不改动。文件系统或签名策略不允许建立校验时保留原字体，不能承诺该设备的受保护 Google 字体仍能替换。
- 通用字体部署复制动态字体后同样建立校验，启动挂载核对校验摘要；编译后的目标身份仍须满足 artifact 契约。保留来源变化、输出摘要、挂载验证和回滚条件。
- 字域 App 的日志是 Compose 无限高度测量异常，与 Gemini 独立。移除 Miuix/COUI 对话框包裹任意内容的额外纵向滚动层，保留内部列表自身滚动；共享底部弹层增加屏幕高度上限。旧日志的 R8 映射未提供，不能据编译通过宣称所有页面已验收。
- 移除新字体任务热挂载，全部离线生成并验证下一启动负载。旧热事务恢复及清理保留。当前字体在列表和详情里均可重新应用。
- KSU/SukiSU 确认本机 ksud 支持时，App 提供软重启及完整重启；Magisk/APatch/未知管理器完整重启。提供者重载和清理仍由原流程验证。
- 字体槽预检与发布共用转换后的 TrueType 整数控制点边界，修正紧曲线边界差异引起的假侧距不符；真正不兼容槽保留原厂。组合集合工作区绑定本次离线暂存负载，修正缺失工作区错误。Android lower 传播隔离改用正确 mount 参数，保留 mountinfo 验证。
- 主模块 ID 统一 `ziyu`，配套组件 `ziyu-font-preload`。升级先迁移已校验负载和配置，旧主模块与配套组件随后退役，旧卸载脚本保留而不执行，避免清除新模块资源。首次标识升级必须完整重启。旧内部状态名和字体别名前缀为恢复及来源溯源保留。
- 用户可设置字体、生成组合字体、导入目录、模块备份及报告的存放位置。保存只写待生效指针；下一次完整启动在共享存储就绪后复制、回读 SHA-256，并检查源/目标变化后提交，原文件保留。App 私有收藏/Studio 设置仍留在应用数据；手动完整备份由文件选择器选择位置。
- 完整备份改用 `common/full_backup.sh`，修复旧工具路径及实际包名暂存目录校验。复制失败不静默遗漏；导出暂存文件归还 App UID 并恢复 SELinux 标签。恢复失败验证回滚，回滚未完成时保留副本，兼容旧归档类型。
- 图片背景支持 PNG/JPEG/WebP/GIF/BMP 与本机可解码的 HEIF/AVIF，输入最大 32 MB，长边最多 2048 像素，动图为静态画面；三个主题跟随明暗覆盖，完整备份包含图片本身。
- ROM 比较基准改为 PID 1 系统 build 文件字段，避免全局 build 属性被 Root 改写时推断 OTA。迁移旧属性推断且未准备新负载的自有保护；保留真正基准变化、开机循环和外部停用保护。诊断补充保护状态及用户存储指针。历史 OTA 标签不能证明用户实际进行了 OTA。


详细验证范围见 [v1.4.8 说明](RELEASE_NOTES_ziyu-v1.4.8.md)。

# 字域 v1.4.7 — 本地 Debug 字体排除兼容候选

- 新增实际的应用撤挂载前字体预加载，使用已有 Zygisk 在应用特化前调用 Android 字体缓存接口；覆盖 ARM64、ARM32 和系统 UID 应用。
- 安装时部署独立轻量配套模块，主模块不含根目录 zygisk，保持无 Zygisk 时的挂载流程；不修改排除策略，不增加 App。停用和卸载依据所有权处理。
- 只消费当前启动已确认的自定义负载，按代际复用有界清单，保留现有源变化检查、输出验证、挂载校验与回滚；诊断记录仅代表回调调用，不能替代显示验收。
- 放宽单项异常的处理：只跳过不可用条目并记录遗漏；身份未变时不重复读取配置，清单合并传输，相同组件不重复复制，保留实际一致性校验。
- 生成本版 APK 和内置同一 APK 的 ZIP，编译及包检查通过不代表手机验收；强制排除禁止回调等场景仍有限制，见 [v1.4.7 说明](RELEASE_NOTES_ziyu-v1.4.7.md)。
# 字域 v1.4.6 — 本地 Debug 主页调节与挂载界面候选

- 非组合字体新增“全局字体与显示”卡片，读取当前用户的字体缩放、系统字重偏移及实际 DPI。真实 wght 轴可变化或含多个静态字重、且 Android 12+ 时显示粗细控件；单字重、能力未知及系统默认未确认能力时隐藏粗细。组合字体隐藏整组卡片。
- 三个主题复用各自原生卡片、滑条和按钮，支持精细加减、默认数值和显式应用；系统修改前核对旧值，修改后回读，失败按原值恢复并核对结果。
- 首页直接提供挂载按钮，选择界面优先显示“自动挂载 · 推荐”，手动模式移到高级选项；保留用户选择、启动验证和回滚。
- 修正错误文案含“恢复”导致自定义字体任务被误标为恢复系统字体；任务状态携带真实字体目标，开机保护和 OTA 阻断分别提示。实际默认恢复强制保持 default 标识，不受外部组合显示标签影响；未移除或自动解除保护。
- 本地 Debug 与 GitHub 包统一 applicationId；沿用已有签名配置，未配置正式密钥时仅有本地 Debug 签名，无法覆盖不同证书的正式 App。历史独立 Debug App 不自动卸载。
- 包含 v1.4.5 优化与此前挂载/字符映射候选；构建、签名与包检查范围见 [v1.4.6 说明](RELEASE_NOTES_ziyu-v1.4.6.md)，未完成手机验证。

- 修正“缺少旧基准/旧模板/单独展示指纹变化被当成 OTA”的过严判断；初始化独立构建基准，迁移字域自有旧推断停用标记，不释放外部停用或真正开机循环保护。
- 保护拦截仍保留只读识别；补充 su 身份查询、选择器独立识别与 NoMount 安装态发现，将多引擎重复目录遍历合并为单次发现和候选复核。
- 修正观察任务结束后扫描无法恢复、旧成功退出码被误认为可信扫描完成的闭环。

# 字域 v1.4.5 — 本地 Debug 字体生成优化候选

- 同一字体面内复用来源字形的原始边界，避免安全预检和生成阶段重复回放轮廓；空轮廓也复用，仍按每个目标执行缩放和完整度量校验。
- 字符角色统计由三次遍历合并为一次；字体槽准备的大小检查复用来源身份中的大小，保留符号链接限制、后续来源变化检查与输出验证。
- 边界缓存仅在单次字体面调用期间存在，不跨来源、字体面或切换任务；未改变挂载顺序、用户选择、回滚与重试条件。
- 包含 v1.4.4 自动挂载回退与 v1.4.3 字符映射修复候选。未运行行为测试、手机验收或同条件耗时测量，不声称已测得提速。见 [v1.4.5 说明](RELEASE_NOTES_ziyu-v1.4.5.md)。

# 字域 v1.4.4 — 本地 Debug 自动挂载回退候选

- 自动模式继续优先可用元模块或管理器内置挂载；提供者不可用时保留自挂载回退，Root 管理器无法识别时明确改用字域 Magic Mount / bind，跳过 OverlayFS 尝试。
- 刷入界面使用启动回退策略显示计划；实际挂载在完整重启后的启动阶段执行。未知管理器身份保留 unknown，不冒充 Magisk 或执行其未确认的控制接口。
- 自动偏好、已保存手动选择、外部排除标记、开机保护、来源/输出校验、PID 1 验证及事务回滚继续保留，不增加轮询或等待。
- 包含 v1.4.3 的 ColorOS 静态字体字符映射保留修复候选；本次挂载回退不等于已经解决所有应用隔离造成的字体方框。
- 编译和包完整性检查、未完成手机验证的范围见 [v1.4.4 说明](RELEASE_NOTES_ziyu-v1.4.4.md)。

# 字域 v1.4.3 — 本地 Debug 字符映射修复候选

- 修补 ColorOS 普通静态字体仅对齐度量、却整体丢弃原厂字符映射的执行路径：对有可信原厂快照的 TrueType 目标，以原厂字符映射、字形索引、UVS 和布局为底移植安全的用户字形；用户源缺少的字符保留原厂字形。
- 保留未覆盖/专用字形和仍被原厂复合字形使用的组件；超出原厂度量契约的候选字形保留原厂，不任意缩小用户字形。
- 新编译器及原厂快照参与切换缓存失效；相同来源和原厂目标在单批内复用，输出重新解析并校验原厂契约后提交。
- 不改变用户挂载选择或管理器隔离设置，不增加 Zygisk 依赖。变量/彩色来源、集合、非 TrueType 原厂轮廓和无可信快照的目标继续原路径，不能据此保证所有应用隔离组合不出现方框。
- 本次根据源码和用户现象修补可确认的字符保留缺口；未证明其是该手机的唯一原因，未运行行为测试或手机实测。详见 [v1.4.3 说明](RELEASE_NOTES_ziyu-v1.4.3.md)。

# 字域 v1.4.2 — 正式版更新（相较 v1.4.1）

- 增加 ColorOS 数字族与链接槽候选策略，保护生僻字、占位和其他专用回退；目标发现、缓存、角色与计划按同一策略失效。
- 轴控件按字体真实声明读取轴名、范围与隐藏标记，合并并缓存成功读取；失败、取消和源变化可重试。
- 设置新增按应用字体来源诊断，区分字域字体、进程旧缓存、命名空间路由、应用内置/下载来源与无法判断；不自动修改应用或字体。
- 字体筛选结果复用，任务后台低频查询并在返回前台立即刷新，保留原超时预算；导入和字体任务服务处理系统启动拒绝与 dataSync 超时。
- 已保存的组合字体按可信原厂 TTC/OTC 快照逐面生成，校验字体面、布局契约、来源和输出；专用面及未覆盖字形保留原厂。组合替换使用用户已生成的固定字重，不声称还原原始选轴或自动生成多字重。
- 增加连续两次未完成开机后的保护、OTA 指纹变化后的旧负载暂停与原厂重扫/重新应用流程；保留字体与选择，解除保护只清理字域拥有的禁用标记。
- 本次设备矩阵、手机显示、Root 启动时序、真实 OTA 和同条件耗时仍待实测；自动化检查结果以 GitHub 发布工作流为准。功能范围和限制见 [v1.4.2 说明](RELEASE_NOTES_ziyu-v1.4.2.md)。

# 字域 v1.4.1 — 正式版更新（相较 v1.4.0）

- 字体准备与发布提前到 APatch 的 common post-fs-data 阶段，在 NoMount 扫描之前完成；提供者挂载仍由管理器调度。
- 首次升级优先准备 modules_update 中的新副本，迁移后保留正确的发布和撤销引用；后续模块 hook 复用同一批次，避免扫描后重新发布。
- 保留来源/输出校验、PID 1 内容与路由验证、回滚、用户挂载偏好和自动模式回退；诊断导出增加扫描前准备回执和 NoMount 原生启动日志。
- OnePlus PJZ110 / Android 17（API 37）的 APatch 115357、NoMount v2.1.0 日志记录升级后启动与同一字体再次应用后完整重启成功，14 个字体目标的 PID 1 内容和路由验证通过；其他字体、恢复默认和应用实际显示仍待验证。详见 [v1.4.1 说明](RELEASE_NOTES_ziyu-v1.4.1.md)。

# 字域 v1.4.0 — 正式版更新（相较 v1.3.0）

- 完善 vivo/iQOO 字体适配：分类扫描更多原厂字体与系统路由，按本机字体槽位生成，改进原厂快照获取和保留。
- 改善字体兼容和缓存复用，减少重复字体实例化、哈希与相同内容复制；保留输出验证和失败回滚。
- 引入洛书的模板按需读取优化，减少不必要的字体名称索引和整份文件读取。
- 修正 NoMount 已可用却被误判不可用的情况，完善自动挂载回退与临时 Root 软重启交接。
- 组合字体增加英文/数字大小与上下位置微调，改进对齐和源字体表检查。
- 更新 Material、Miuix、COUI 三套主题，改善页面切换与字体详情下拉关闭；字体预览和首页联系入口更清楚。
- 删除字体立即更新列表，后台处理并反馈结果；完善任务状态与挂载日志导出。
- 历史更新日志和开发文档只保留在 GitHub；精简模块内容并改进 ZIP 压缩，运行依赖和许可证保留。

完整用户说明见 [v1.4.0 更新说明](RELEASE_NOTES_ziyu-v1.4.0.md)。自动化检查不代替真机验收，设备矩阵继续如实记录待测。

# 字域 v1.3.14 — 本地 Debug 运行提示调整

- Root 管理器检测到 App 已是模块内置当前版本时，追加「字域APP已经放置到桌面上了啦！请不要重复点击运行」。
- 本次只补充提示文案，包含之前的手势及动效调整，见 [v1.3.14 发布说明](RELEASE_NOTES_ziyu-v1.3.14.md)。

# 字域 v1.3.13 — 本地 Debug 手势与动效调整候选

- 字体详情恢复顶部拖动条和下拉关闭，关闭按钮完成收起动画后退出。
- Miuix、COUI 底部弹层等待退出动画结束再移除；重复打开可正常再次关闭。
- 四页切换以实时页面位置判断目标；点击侧滑与松手吸附统一节奏。
- 设置详情侧滑采用明确前后层次与不透明主题背景，减少文字重叠；详情背景缩放取消回弹。
- 三个主题共用修复路径；流畅度和手势仍待手机验收，见 [v1.3.13 发布说明](RELEASE_NOTES_ziyu-v1.3.13.md)。

# 字域 v1.3.12 — 本地 Debug 组合源检查修复候选

- 组合源字体读取真实 SFNT/TTC 表目录，避免二进制字符串搜索漏检 head 等表。
- 表目录检查只读头部和目录，不解码整份字形；核对文件边界与读取期间的文件变化。
- 导入、全局应用、挂载、删除与界面继续走原路径，见 [v1.3.12 发布说明](RELEASE_NOTES_ziyu-v1.3.12.md)。

# 字域 v1.3.11 — 本地 Debug 删除体验调整候选

- 确认删除后，字体卡片和数量立即更新，后台执行真实删除。
- 删除进度移至通知和任务中心，字体库不显示删除等待条。
- 失败恢复未确认删除的字体和收藏标签；部分成功按后端回执保留删除结果，再核对实际字体库。
- 后台索引刷新不会重新显示待删除卡片，重复刷新合并处理。
- 包含 v1.3.10 的去除三个点、卡片详情和直接删除按钮，见 [v1.3.11 发布说明](RELEASE_NOTES_ziyu-v1.3.11.md)。

# 字域 v1.3.10 — 本地 Debug 界面调整候选

- 移除字体卡片的三个点和弹出菜单，点击卡片查看详情。
- 底部「应用」旁直接放置「删除」，保留删除确认和使用中字体保护。
- Material、Miuix、COUI 共用该布局，见 [v1.3.10 发布说明](RELEASE_NOTES_ziyu-v1.3.10.md)。

# 字域 v1.3.9 — 本地 Debug 界面调整候选

- 首页联系卡片增加个人主页及群聊小图标，两个入口等宽等高。
- 包含 v1.3.8 的字体预览框和主页大卡片调整，三套主题共用实现。
- 验证范围见 [v1.3.9 发布说明](RELEASE_NOTES_ziyu-v1.3.9.md)。

# 字域 v1.3.8 — 本地 Debug 界面调整候选

- 字体库示例文字增加主题色圆角细边框和浅色背景，便于辨认预览区域。
- 首页「酷安主页」与「QQ群」用同一个大卡片包围，内部入口等宽。
- 两处共用组件跟随 Material、Miuix、COUI 及深浅色配色，见 [v1.3.8 发布说明](RELEASE_NOTES_ziyu-v1.3.8.md)。

# 字域 v1.3.7 — 本地 Debug 修复候选

- 修正 NoMount 早期未查询内核接口却被记为不可用的问题，在驱动加载后的挂载阶段重新查询。
- NoMount 在 post-mount 尚未完成时，保留已发布的字体目录并在 service 再验证一次，确认失败后才执行自动模式自挂载回退。
- 字体负载、PID 1 内容及路由校验继续执行；快速成功路径不增加固定等待。
- 编译和包完整性检查不代替新版手机验收，见 [v1.3.7 发布说明](RELEASE_NOTES_ziyu-v1.3.7.md)。

# 字域 v1.3.6 — 本地 Debug 优化候选

- 挂载状态按完整记录读取，合并启动恢复、挂载详情和设置查询的重复字段读取。
- 挂载结果日志复用本次已提交状态；每次新调用重新读取当前状态，不跨调用保留缓存。
- 状态解析使用固定字段白名单，保留 CRLF、重复键第一项与文字值处理。
- 验证范围与性能边界见 [v1.3.6 发布说明](RELEASE_NOTES_ziyu-v1.3.6.md)。

# 字域 v1.3.5 — 本地 Debug 修复候选

- 自动模式遇到外部提供者缺失/状态未知、元模块排除字域、负载发布/回执/自有排除标记处理异常或字体路由验证失败时尝试字域自挂载；最终仍以 PID 1 内容验证结果为准，失败会回滚。
- 自动回退仅限当前启动；下一次启动会回收字域自有排除标记并重新尝试识别外部提供者。
- 通用编译增加完整缓存复用，内容、原厂来源、计划、代码或运行环境变化时重新生成；升级保留缓存。
- 单批任务合并重复哈希，复用相同源字体/face/字重/轴的准备产物和网页字体转换结果，各目标独立修改。
- 有效原厂库存下优先核对目录、命名空间和挂载状态，避免无变化时重复枚举字体；NoMount 保持重新探测。
- 验证范围和性能边界见 [v1.3.5 发布说明](RELEASE_NOTES_ziyu-v1.3.5.md)。

# 字域 v1.3.4 — 本地 Debug 修复候选

- 修正 Vivo 多槽位生成中，相同源字体和字重因槽位度量不同而重复实例化的问题。
- 同一字重准备结果在本批生成中复用；各槽位仍单独写入原厂度量，保留源变化检查和保护规则。
- 生成日志记录准备次数、复用次数和阶段耗时；实际性能待手机对比验证。

# 字域 v1.3.3 — 本地 Debug 修复候选

- 增加 Vivo/iQOO、OPPO/一加/真我分类扫描和 OEM 嵌套目录诊断，扩大 XML 与字体子目录读取。
- 挂载前保存经来源验证的原厂字体快照，编译按系统构建与内容摘要复用，升级保留。
- Vivo 兼容生成改为本机可信 UI 清单，保留特殊字体保护、字重及度量处理。
- 验证范围和限制见 [v1.3.3 发布说明](RELEASE_NOTES_ziyu-v1.3.3.md)。

# 字域 v1.3.2 — 本地 Debug 修复候选

- 修正准备下一套字体或恢复默认字体时，当前挂载校验使用新选择名称的问题。
- 为 Mountify 接入 KSU 软重启清理阶段：确认提供者身份、来源及命名空间后移除旧层，随后由 KSU 重新运行元模块扫描和挂载；清理不完整时保留字体队列。
- 校验交给元模块的字体负载，按实际目录布局检查内容；发布回执与分区文件一起提交、恢复。
- 元模块发布优先使用硬链接，减少同一字体多个别名产生的重复复制。
- 诊断导出补充发布回执、字体清单、软重启检查和提供者扫描记录；验证报告记录字体、批次摘要和时间。
- 验证范围随本次交付报告记录；未完成手机安装、软重启和挂载效果验收。

# 字域 v1.3.0 — 正式版

相较 v1.2.0，增加明确的挂载模式选择与升级偏好保留、合规条件下的自挂载热切换、确认式 KernelSU 系列软重启、分区兼容报告和部分槽位告警处理；修复挂载选择升级后被重置、挂载/加载状态误报、ColorOS 字体桥接链漏检、vivo 原厂中文槽位遗漏与 OverlayFS 兼容问题；优化字体目录/字重扫描、字体表写入和 App 状态读取。完整功能分项与验证边界见 [v1.3.0 发布说明](RELEASE_NOTES_ziyu-v1.3.0.md)。设备矩阵保持待测状态。

# 历史版本记录

以下 v1.2.x 与更早条目描述各版本当时的改动和验证范围，不代表当前挂载建议或现行 UI。当前用法以 README 与 `docs/USER_GUIDE.md`、`docs/MOUNT_FLOW.md` 为准。

# 字域 fork v1.2.20 — 正式版

# 字域 v1.2.51 Debug（正式签名）

- 正式签名齐全时 Debug 移除 applicationId 的 .debug 后缀，使用已有正式密钥，与正式 App 同包名、同签名，保留 -debug 版本标记。
- 本机交付使用项目已有签名；云端 Debug 工作流使用正式发布的同一套 secrets 并核对证书，缺失时中止。
- 模块原有 pm install -r 流程直接覆盖正式 App 并保留数据；不自动卸载历史独立 Debug，用户可自行卸载一次。
- 不具备正式签名的开发环境仍生成独立 .debug 包，不能覆盖正式 App。两种发布共用递增 versionCode。
- 保留 v1.2.50 的字体桥接链修复和优化。完成编译、签名、包名版本及模块完整性检查；未运行行为测试、未安装或刷入本版。

# 字域 v1.2.50 Debug

- 根据本机 v1.2.49 的 ADB 只读证据，补全 SysFont-Hans/Hant → /data/format_unclear/font/OplusOSUI-* → SysSans-* 的链接链，修复第二跳遗漏。
- 仅在 PID 1 命名空间读取受限桥接目录的链接元数据；终点必须回到字体分区，与已有确认槽位及字体角色一致。
- 链有深度限制和循环检查，读前读后核对链接及父目录身份；目标为外部真实字体文件、越界或不稳定时继续提示，保留字体内容校验。
- 复用单轮链接终点与桥接读取；路径全部确认后无需进入额外的进程加载路径扫描。系统界面缓存检查改为逐行读取 maps，减少中间列表与路径对象分配。
- 日志增加 stockChain、stockLinkScan 以及具体待确认原因；旧 mmap 缓存继续独立提示用户刷新，挂载模式、字体生成、回滚与警告功能保持原流程。
- 完成静态语法、APK 编译和打包完整性检查；未新增或运行行为测试，未安装/刷入本版或测量手机切换耗时。

# 字域 v1.2.49 Debug

- 原厂扫描增加符号链接关系记录，并通过扫描版本升级补充旧清单；不读取外部主题目录的字体内容或将其当作原厂度量。
- 已挂载的原厂链接若与已确认槽位共用完整原厂目标且字体角色匹配，可记录 stock-link-alias 加载路径依据。
- 加载路径缺少静态记录时，检查 SystemUI、system_server、Zygote 的实际字体映射；必须与进程和 PID 1 当前可见对象一致，旧映射不算新字体加载成功。
- 进程观察只检查未确认的槽位，有时间限制且不重新读完整字体内容；不可读或无观察记录继续提示。
- 修复启动后检查只读取缓存、不执行复核，以及复核通过仍残留后端 partial 状态的问题。
- 深度复核使用已有字体切换身份锁；切换进行中保留原结果并延后，避免写入其他字体的验证结果。
- 未新增或运行行为测试，未连接手机或刷入；实际界面效果仍需手机确认。

# 字域 v1.2.48 Debug

- 直接槽位验证补全中文角色；原厂清单必须记录同一路径且具有可解析字体格式、正常样式和足够汉字覆盖，不能仅凭文件名判定。
- 把文件挂载通过但加载路径待确认的槽位从未挂载列表中分开；保留提示，并记录每个已确认槽位的 XML / 原厂直接槽位依据。
- App 首页、字体标签、详情、日志和设置不再把所有 partial 状态写为“未应用”或“保留原厂”，具体问题仍由日志说明。
- 分区配置单次读取，重复可变字体路径声明按路径 / 字体族 / 语言去重；保留每次实际内容校验。
- 日志页两个独立只读查询并行；系统界面缓存检查复用进程内路径查询，覆盖已挂载但加载路径待确认的文件。
- 修复缓存检查遇到 OEM 绝对符号链接时可能读到调用进程命名空间的问题。
- 根据历史日志定位；本版未运行行为测试、未连接设备或进行速度实测。

# 字域 v1.2.47 Debug

- 模块升级根据本次启动有效的热挂载记录继承当前字体，修复新清单与旧启动目录混用导致的哈希不匹配。
- 迁移共用字体切换身份锁；正在切换或当前热字体与待应用选择不一致时保留旧版并要求重试。
- 新版暂存目录统一核对一次；通过同一进程复用文件内容摘要，消除字体别名及迁移前后重复读取。
- 保留旧 CRC 清单校验与新版 SHA-256 清单转换，只改新版清单；真实损坏、越界链接仍拒绝。
- 新版移除旧启动热挂载指针；迁移来源及校验统计写入模块升级日志并纳入脚本诊断导出。
- 保留原挂载偏好、字体切换、缓存刷新提示及警告功能。未进行行为测试或刷机验收。

# 字域 v1.2.46 Debug

- 切换任务独立返回热挂载和重启结果，修复将热挂载成功写成 reused 的字段混用。
- App 按明确任务结果决定重启状态，热挂载成功不触发已确认的重启倒计时。
- 应用确认正文与对话框副标题停止固定要求完整重启。
- 热挂载后只读检查 SystemUI 旧字体映射；检测到旧缓存时提示用户确认 KernelSU 软重启刷新，允许稍后处理。
- 记录 SystemUI、Zygote、system_server 映射与当前文件身份，App 和脚本导出均包含该证据。
- 保留部分槽位路由未确认警告，不将其当作挂载失败，也不改成全部已应用。
- 保留 v1.2.44 / v1.2.45 的挂载偏好修复、度量保存与字重扫描优化。
- 旧版手机只读诊断确认热挂载成功；本版未安装或进行行为测试。

# 字域 v1.2.45 Debug

- 单次切换复用字体族快照，消除每个字重对整个目录的重复扫描，原识别、排序、首个文件和回退规则保持不变。
- 字体对齐缓存包含实际字重来源身份，修复只更换 Bold 等文件时仍命中旧结果的问题。
- 缓存写入和提交前核对源变化；本次快照不跨任务保存。
- 保留 v1.2.44 的升级挂载选择修复、字体度量优化及所有挂载验证和失败回滚。
- 本版首次切换需要重新生成对齐缓存。未运行行为或手机速度测试。

# 字域 v1.2.44 Debug

## 升级挂载选择

- 偏好读取支持明确指定模块目录，升级从新模块中读取已迁移的选择。
- 安装界面保留传入的 auto、magic、overlayfs、self_mount，停止固定写入 auto。
- 使用系统默认字体或存在外部排除标记时，也保留用户的模式选择；安装日志分别显示已保存模式和是否实际挂载。
- 启动时继续依据用户选择和本次启动验证运行，不修改自挂载和元模块的选择规则。

## 字体处理性能

- ColorOS / HyperOS 度量输出只编译 head、hhea、OS/2，以及需要修改时的 cmap；其他表保持来源字节。使用 FontTools SFNTWriter 更新字体目录、校验和及 head 校验调整。
- 避免 TTFont.save 的完整表依赖编译与第二次整文件重排；非 SFNT 容器保留原保存路径。
- 在单次处理内复用来源原始表（缓存上限 32 MiB）；ColorOS 的相同源文件复用未修改的 cmap 和 glyph order，度量表仍独立解析和修改。
- 升级迁移 safe-switch-cache，使用时继续按源文件、库存、ROM 和处理器身份验证；处理器变化仍会重新生成。
- 切换配置值改用 shell 内建读取，减少 sed/head/tr 子进程。
- 字体度量报告增加单个结果 metricsWriteSeconds；切换日志记录 rawTableReads、rawTableCacheHits、cmapCacheHits、directMetricsWrites。

本版处理器发生变化，首次应用可能重建对齐缓存。新字体与被容量限制淘汰的缓存仍需生成。
保留字重、原厂度量、CJK fallback 路由、特殊字体保护、源变化检测、热切换前后校验和失败回滚。
验证范围：静态语法、Android 编译、签名、APK/模块版本及 ZIP 完整性；未运行行为测试或手机耗时测试。


# 字域 v1.2.43 — Debug 测试版

- 清单构建与路由校验按文件身份复用哈希，每个别名仍检查可读性、权限、路由和预期哈希；复用仅限本次操作。
- 原厂字体度量在同一次扫描内按文件身份及 face 索引复用，返回独立数据，避免不同槽位互相修改。
- 移除结果被忽略的缓存预检查；库存、ROM、处理器标识在同一次缓存操作中复用，保留源字体变化检测。
- 热切换状态用 shell 内建读取一次，复用该次已验证快照，继续核对当前启动 ID、工作目录和挂载记录。
- App 辅助状态读取合并 Root 调用；各子查询保持原超时，旧模块继续使用原独立接口。
- 字体列表 JSON 解析放到后台线程；仅缓存筛选排序结果，页面的加载、错误、进度状态仍实时更新。

保持挂载选择、兼容回退、热切换、重启提示及失败回滚规则。
验证范围：静态语法、Android 编译、签名与模块打包完整性；未运行行为测试或手机耗时测试。

# 字域 v1.2.42 — Debug 测试版

- 修复扫描时间 generatedAt 导致整份字体库存缓存键变化、重复生成字体对齐结果的问题。
- 缓存命中更新最近使用时间；保留缓存容量上限及完整库存内容变化时的失效规则。
- 热切换已存在字体代的内容校验按硬链接文件身份去重，保留每个路径的标签和预期哈希检查。
- 保留 v1.2.41 挂载兼容性修复；手机当前未连接，尚未测量优化后的切换耗时。

# 字域 v1.2.41 — Debug 测试版

- 根据设备失败日志修复热切换和回滚 ext4 镜像路径超过 Toybox loop 名称限制的问题，使用现有 BusyBox mount 处理长路径镜像。
- 旧字体使用 ext4 兼容层时，卸载前检查长路径工具；目录镜像只读重挂载使用明确源、目标并校验只读标志。
- App 诊断导出补齐热切换日志、事务、尝试状态及 live-mount 挂载表；失败尝试记录当前启动状态。
- 修复后尚未进行手机热切换验证；未自动安装或刷入。

# 字域 v1.2.40 — Debug 测试版

- 已验证的物理自挂载接入独立字体代与工作目录，在 PID 1 使用原挂载方式连续切换并校验，失败恢复旧字体。
- 热挂载成功取消等待重启提示，保留下一启动队列，明确提示已打开界面可能仍有字体缓存。
- 接入热切换日志、取消晚于提交保护、上一字体撤销及软重启清理；原厂字体读取跟随当前有效 lower 目录。
- 元模块、NoMount、通用运行时、恢复默认、首次尚未验证的挂载继续使用重启应用路径；未进行手机实测。

# 字域 v1.2.39 — Debug 测试版

- 补齐原厂 lower 的当前启动与挂载验证、PID 1 目录视图、跨分区链接和字体目录别名解析。
- XML 引用分别选择真实字重与样式的源 face，正常和斜体引用不再共用一个错误选择；显式 wght 轴参与实例化。
- 原厂库存保留 axis 子节点与多字重引用，诊断说明具体受限字重、样式及所选源 face；仍需重启与手机验收。

# 字域 v1.2.38 — Debug 测试版

- 已使用兼容引擎的设备直接连续切换字体，无需先恢复默认；通用准备增加部署预检、90 秒预算和子进程回收确认。
- 适配上游待应用事务恢复：后一份提交失败保留前一份待应用选择，启动前恢复未完成发布，实际生效仍需重启验证。
- 修正切换计时及退出码，避免连续任务覆盖尚未完成回收的进程记录；诊断补齐队列、事务、回收证明和待更新版本。

# 字域 v1.2.30 — Debug 测试版

- OverlayFS 根据本机参数入口尝试只读兼容组合，保留基本参数；适配 Android Toybox 的 private 形式并确认传播隔离。
- 原目录 bind 立即记入账本；准备失败停止，失败回滚后确认两份命名空间没有残留再删除工作目录，不改变用户选择。
- 新增挂载诊断记录，保留命令、返回码、原始错误、系统参数和内核快照；内容验证失败指出具体文件、大小和快速指纹。
- App 诊断补齐 self-mount.log、PID 1 挂载表、负载账本及路由日志；独立分区检测脚本同步补充只读采集。
- 未新增或运行测试，未在设备挂载或重启；此前 EINVAL 的具体内核原因及本版设备效果仍需新日志和真机验证。

# 字域 v1.2.29 — Debug 测试版

- 内置 `common/soft_reboot.sh`，调用本机提供的 `ksud soft-reboot`；临时 Root 模式下，可在 App 确认后直接请求软重启。
- 发起前检测 KernelSU 系列身份、命令支持及启动状态；不支持时显示原因。成功返回仅表示请求已发送，字体生效仍由重新加载后的挂载验证确认。
- 重启清理钩子支持所有 KernelSU 软重启周期，并覆盖字体目录镜像与失败后保留的挂载账本；清理失败阻止待应用负载激活。
- 新增软重启请求日志，诊断报告同时收集请求日志与清理结果。
- 本次没有新增或运行测试，没有在手机执行软重启。

# 字域 v1.2.28 — Debug 测试版

- 遵循用户所选挂载模式：自挂载失败不改写 auto、不交给元模块；元模块失败不切换自挂载。OverlayFS 模式不回退其他方式。
- Magic Mount 和字域自挂载遇到字体别名冲突时，准备保留原厂回退文件的目录镜像，再只读 bind 挂载，分别保留各别名的字体字节和度量。
- 镜像使用 /data 空间，复制、SELinux 上下文或 PID 1 校验失败时回滚并记录原因；挂载详情显示目录镜像方式。
- 新挂载选择保存后弹出是否重启验证的对话框，可立即重启或稍后重启；临时 Root 引导 KernelSU 软重启。
- 首页启动和刷新时读取真实挂载偏好，读取完成前显示读取中，避免把默认 auto 显示成用户选择。
- 保留旧 NoMount 规则账本的清理与解析器修复，升级后自挂载先回收旧版本自己创建的规则。
- 本次未新增或运行测试，手机挂载与重启效果尚待验证。

# 字域 v1.2.27 — Debug 测试版

- 根据设备 / SukiSU / NoMount 挂载诊断修复同启动救援：自挂载完整回滚后，通过当前激活的 NoMount 即时注入并校验 PID 1 路由，保留符号链接别名槽位的不同字体内容。
- 救援标记允许后续启动阶段有限重试；service 最终失败如实记录 failed，避免一直等待重启。
- 软重启、恢复默认字体、禁用启动和卸载脚本按本模块账本清理救援规则；回滚不确定时保留失败证据并停止继续注入。
- NoMount 规则解析器不再导入被打包裁剪的 urllib，保留百分号路径解码与 JSON 规则检查功能。
- 此版本完成编译和打包完整性检查后交付，真机效果仍需验证。

# 字域 v1.2.26 — Debug 测试版

> 历史发行时的方案记录；其中“推荐 KernelSU + NoMount”已过时，当前挂载行为以仓库现行挂载说明为准。

- 修复自挂载失败后的外部挂载救援：私有负载目录缺失时，先校验旧目录中的字体文件，再交给可用的 NoMount 或其他元模块。
- 升级迁移被安装核心拒绝时，先清理临时安装脚本，再按 Root 管理器流程中止，保留原有失败保护。

- 字体兼容与诊断改进：缺少常用空格字形时自动补齐；可变字体复用已有空格映射以保持字形索引；通用路径受限时显示具体目标原因并继续尝试兼容路径。
- 支持 KernelSU 临时 Root、late-load 和软重启流程；当时曾建议 KernelSU + NoMount，该建议不代表当前通用推荐。
- 组合字体显示本次选择预览和中英数字来源；通知栏可查看字体应用与生成进度。
- 修正日志页在重启后仍显示“等待重启”的问题，并优化滑动切换体验。
- 遇到问题请通过软件内首页底部的「酷安主页」或「QQ群」联系我，并附上问题日志或诊断报告。

详见 [1.2.20 发布说明](RELEASE_NOTES_ziyu-v1.2.20.md)。

# 字域 fork v1.1.13 — Debug 测试版

- 识别 NoMount 元模块（内核 VFS 注入）并细分报告；其自动注入不覆盖字域私有负载，当前继续回退自挂载。

# 字域 fork v1.1.12 — Debug 测试版

- magic-mount / mountify 不可用原因按检查点细分（未激活/缺属性/缺运行器/被排除），纯诊断字符串改动。

# 字域 fork v1.1.11 — Debug 测试版

- 字体库新增"组合"分类；字体索引输出 combination 标记。
- 首页当前字体显示组合的用户名称，不再显示内部编号。

# 字域 fork v1.1.10 — Debug 测试版

- 新增免 adb 完整诊断包：验证失败或 Meta 回滚不确定时自动落盘到模块与 /sdcard/Ziyu/reports；App 桥接新增手动触发入口。

# 字域 fork v1.1.9 — Debug 测试版

- meta-overlayfs、mountify、magic-mount 与 Hybrid 统一降级接入：可挂载即接入，缺按模块卸载时如实标注"验证失败需重启恢复"。
- 拒绝条件不变：排除/黑名单/停用/配置不可解析仍回退自挂载。

# 字域 fork v1.1.8 — Debug 测试版

- Meta 降级接入：Hybrid 为 Overlay 默认路由或缺按模块卸载接口时，明确的 Meta 偏好照常接入；回滚能力如实标注"验证失败需重启恢复"。
- 配置不可解析、字域被排除/停用仍拒绝接入；启动时继续自动补写 VFS 规则升级回滚能力。

# 字域 fork v1.1.7 — Debug 测试版

- 用户选择 Meta 挂载时，字域自动为 Hybrid Mount 写入 LuoShu 专属 VFS 规则，普通用户不再需要手动编辑 config.toml。
- 写入前备份原配置（config.toml.luoshu-backup），写后用真实路由验证复核，失败自动还原；用户已有的字域专属规则一律不改写。
- 卸载模块时若配置仍带字域标记则还原备份；用户后来改过的版本优先。
- 安装界面、App 挂载偏好切换与启动日志均显示自动补齐结果；规则下次重启生效，本次启动保持自挂载。

# 字域 fork v1.1.3 — Debug 测试版

- 统一识别 Magisk、KernelSU、SukiSU Ultra、APatch 与 unknown，区分元模块安装、启用、可用状态。
- 挂载后端统一选择 Meta 或 Self，防止两种后端同时生效；对支持纯 VFS 规则卸载的 Hybrid Mount 增加失败回退。
- 在 Android PID 1 主命名空间验证字体 XML 与中文、英文、数字文件路由；验证失败时回滚并复核挂载状态。
- Debug 版本尚未在多款 Root 管理器和元模块设备上实测；无安全单模块撤销接口的元模块目前按 Self 路径处理。

# 字域 fork v1.1.2 — 测试中

- 中文、英文和数字字体准备改为三个独立进程并行，交由 Android 自动分配 CPU。
- 保留每路独立状态和错误日志；全部任务结束后再合并状态，避免失败时清理仍在运行的输出。
- 模块和 Debug App 同步更新至 1.1.2 / 11002。

# 字域 fork v1.1.1 — 测试中

- 修复 Android 经运行时符号链接启动字体实例脚本时，找不到 `font_prepare_cache` 的问题；补充与运行时搜索路径一致的回归测试。
- 模块与 App 同步更新至 1.1.1 / 11001，Debug App 显示为 1.1.1-debug；后续每次交付递增修订号。

- 字体组合仅按中文、英文、数字各自选定的字重和轴值生成一份结果，取消自动生成 100–900 九档组合。
- 移除全局字重界面与写入逻辑；旧模块写入的系统字重按所有权记录恢复，保留用户后来自行修改的值。
- 应用组合时先命名，生成并保存成功后显示在字体库；失败时保留具体原因。
- 组合进度移到应用按钮下方，开始后自动滚动到进度区域。
- 缓存已准备的字体实例，精简英文字母与数字供体；固定字体保持真实字重，不伪造可变能力。

# 字域 fork v1.1.0 — 2026-10-05

- Android 包名、命名空间、图标资源和导出文件名称改为 Ziyu；模块与 App 的内部编号统一为 11000。
- 更新比较优先按显示版本判断，避免旧 1.0 的编号偏移导致错误升级提示。
- 修复自动多字重组合过程中源字体族变量被临时文件路径覆盖的问题。
- 改进可变英数供体提取、SVG 表兼容与小体积数字实例校验。
- 对符合条件的少量损坏字形保留原始轮廓，并向用户显示具体字符与字重；不可恢复错误仍停止应用。
- 增加持久错误详情和完整诊断导出，记录任务阶段、输入指纹、轴值、异常堆栈及运行环境。
- 保留 Material、Miuix、COUI，调整整页主题、KernelSU 玻璃底栏与四个导航入口。
- 修复卡片阴影、深色文字与 Miuix 详情页外框的侧边空隙和整页圆角。
- 增加 ROM 原厂字体导入组合库；性能优化按维护者安排留到 1.2。
- 正式发布使用签名、源码回归测试、APK / ZIP 校验和发布后更新清单同步流程。

详见 [1.1.0 发布说明](RELEASE_NOTES_ziyu-v1.1.0.md)。

# 早期开发记录

- 将 MIUIx 风格悬浮底栏替换为移植自 KernelSU 的胶囊导航，保留拖动切换、弹性动画与可选玻璃模糊；补充第三方来源和许可证说明。
- 修复关闭悬浮底栏后 MIUIx 导航项权重重复应用，导致其他页面入口被挤出的问题。
- 完成 Material、Miuix 与 COUI 三套整页主题：分别应用配色、标题层级、卡片表面与圆角，并将 COUI 色板映射到共享页面控件。
- 将模块及 App 的在线更新查询切换到 shishui611-art/Ziyu；尚未发布的 fork 版本不提供上游 ZIP/APK 下载地址。
- 重做字域 App 的首页、字体库、设置、日志与字体工作室界面，统一视觉样式并改进紧凑屏幕布局。
- 增加首次启动引导与升级安装识别，避免已有安装因未保存外观偏好而被当作新安装。
- 恢复首页全局系统字重调节，支持预览、应用和恢复原值；启动时仅在系统值仍由模块管理时重新应用。
- 将用户提供的插画设为 App 桌面图标，并同步字域品牌、ColorOS 17 说明和相关模块文案。
- 更新 Root 桥接、模块安装与字体运行脚本，并补充 UI、字重和 ColorOS 路径回归测试。

## 字域 fork v1.0.0

- 将字域 fork 的独立版本线设为 v1.0.0，并使用独立的 `ziyu-v*` Release 标签。
- 保持 Android 内部升级编号递增，避免从上游版本覆盖安装时触发降级限制。
- 整理 README，明确上游来源、字域维护者、fork 版本状态和本项目下载入口。
- 在线更新地址继续只指向 `shishui611-art/Ziyu`；发布包生成前不暴露无效 ZIP 下载地址。

# 2.0.0

移除全局粗细调节；升级到四阶段刷写与实际任务进度展示；合入 1.1.1 无常驻测试2的 SVG、等宽、多字重和进程回收修正。具体边界见 RELEASE_NOTES_refactor-v2.0.0.md。

# Changelog

公开版本历史从重构系列重新开始。

## [1.1.1] - 2026-09-20

- 安装阶段原厂字体清单改为 fresh stock scan，修复 ColorOS 旧槽位污染导致的重扫失败。
- 增加未知 OEM 字体分区自动发现，并贯穿扫描、payload、自挂载和运行时映射。
- 字体切换加入本机 metrics 对齐缓存、字形校验缓存与低优先级后台预热。
- 快速切换缓存加入数量与总容量双限制，避免模块目录异常膨胀。
- 清理重复扫描器、legacy 重复 helper、一次性发布脚本与重复文档。
- 内部启动核心整理到 `.luoshu-runtime/core/` 与 `.luoshu-runtime/compat/`。
- App 正式启用九宫格鎏金版洛书新图标。
- 下一正式版为 2.0.0。

## [1.0.0] - 2026-09-13

- 洛书重构系列首个正式版本。
- 中文、英文、数字字体支持独立选择与复合生成。
- 设备字体清单、OEM 字体路由、事务提交、缓存复用与安全回退整合为统一字体引擎。
- 完善 HyperOS / ColorOS 字体覆盖与英文数字路由。
- 设置中加入中文“Google 字体兼容”页面，支持状态检测、开启与恢复。
- 正式版本序列从 1.0.0 开始，下一正式版为 1.1.1。

# 字域 v1.2.11 — Debug 测试版

- 支持 KernelSU 开机后加载临时 Root 时接管字体挂载。
- 在设置中新增 KernelSU 软重启流程选择；启用后，字体任务会提示通过管理器软重启，不会从字域发起完整重启。
- 软重启后重新选择挂载后端并验证字体。若回收旧自挂载失败，会停止激活新字体并记录原因。

