# 字域 v1.7.4

对比上一版本 **v1.7.3**，本次修复在安装有 MiPush/MIUI 机型属性伪装的 ColorOS（及非小米）设备上切换字体时误入 HyperOS 分支，以及第三方字体 `vmtx` 竖排度量表截断导致切换失败的问题。

## 修复内容

1. **修复 ROM 冲突识别误判（`common/util_functions_core.sh`、`common/legacy_v14_4/util_functions.sh`）**
   - 新增 `_ziyu_inventory_rom_kind()` 与 `_ziyu_has_hyperos_system_evidence()`：仅当存在 `ro.mi.os.version.name` 或 `ro.miui.ui.version.code` 且有对应 HyperOS/MIUI 系统证据（已校验本机 `device_font_inventory.json` 的 `romKind`、`/system/fonts/MiSans*.ttf`、`/mi_ext`、`/system_ext/etc/miui_version` 或小米系品牌/厂商指纹）时，才启用 `IS_HYPEROS=true`。
   - 对已识别为 ColorOS（`IS_COLOROS=true`、`/data/oplus/os`、`/system_ext/oplus`、`SysSans-Hans-Regular.ttf`）或其他非小米品牌机型，自动忽略兼容伪装属性并记录提示日志，避免后续 `rom_adapters.sh` 与 `font_switch_safe.sh` 误走 HyperOS 槽位映射与度量批处理。
   - 同步在 `check_coloros()` 增加反向校验：无 OPlus 目录且清单/系统标志明确为 HyperOS 时清除误判的 `IS_COLOROS`。

2. **加固 HyperOS 供体精简应对畸形 `vmtx` 表（`common/hyperos_metrics_batch.py`）**
   - `compact_routed_source()` 在 `subset.Subsetter` 遇到 `vmtx`/`vhea` 数据截断或其他子集化结构异常时，清理半成品后先尝试丢弃竖排表（`vhea`、`vmtx`、`VORG`、`VVAR`）重试精简拉丁路由供体；若重试仍失败，则输出诊断警告并回退保留完整供体继续走 `write_metrics()`。

## 已知限制

- 无标准品牌/目录特征且既无 `device_font_inventory.json` 也不包含标准字体路径的小众第三方移植 ROM，仍会按兼容属性兜底走 `IS_HYPEROS` 或通用分支。
- 对于 `vmtx` 表截断的第三方字体，回退保留完整供体时会略微增大该拉丁路由槽位的字体体积，但不会影响水平度量与界面排版。

## 待验证项

- 本次尚未运行本地自动化回归测试，需取得测试同意后执行。
- 尚未在 `OPPO/PMA110`（ColorOS 17 + `ro.miui.ui.version.code` 兼容属性环境）真机复测使用 `/sdcard/ziyu/fonts/100.ttf` 切换通过，以及酷安 `coolapk-53620096-r1` 固定字库基准验收。
- 尚未在真实 HyperOS 机型复测包含截断 `vmtx` 表的字体供体降级路径。
