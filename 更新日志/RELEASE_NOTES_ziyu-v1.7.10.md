# 字域 v1.7.10

对比上一正式版 **v1.7.7**（整合 `v1.7.8`–`v1.7.10` 全部变更）：

## ✨ 体验重点提升（特别标注）

- **跨 ROM 锁屏、息屏与系统组件内嵌字体接管（LSPosed）**：新增专用 `LockscreenClockHook`，直接拦截系统组件 APK `assets/` 与 `res/font/` 内嵌的时钟/数字字体并保留字重变化，覆盖 **ColorOS 17（灵感锁屏/息屏/来电/流体云/天气/电池/负一屏等）** 以及 **HyperOS / OriginOS / One UI / Flyme / MagicOS / Pixel** 常用组件，补齐单纯挂载 `/system/fonts/` 无法覆盖内嵌资源的短板。
- **App 内一键重启目标应用与系统界面**：在「应用排查」和「字体工具」页可直接重启指定应用或确认后重启系统界面（`com.android.systemui`），修改 LSPosed 规则或锁屏时钟开关后无需切换系统设置手动强停。
- **跨 ROM 系统应用适配入口与全系统应用搜索**：LSPosed 管理器内置跨 ROM 推荐作用域（各机型自动按已安装过滤）；字域「选择应用 → 系统应用」置顶常用组件并提供按需 **「加载全部系统应用」** 搜索入口，冷门 ROM 同样可用。
- **复合字体验证大幅提速降内存 & 单档同源组合快路径**：修复组合字体卡在 93% 的全表反编译耗时与内存峰值，单档同源同轴且无微调（非 TTC）直接复用准备产物跳过重复子集化。

## 🔧 核心修复

- **修复 `AppFontRuleHook` 在 LSPosed 中的初始化空指针报错**：将静态 `Handler(Looper.getMainLooper())` 改为首次记录扫描时懒初始化，彻底解决 `Zygote.nativeSpecializeAppProcess` 阶段加载失败的问题（`PLK110` 真机日志实测定位）。
- **修复 DE 存储系统应用扫描记录读取**：`common/app_bridge.sh` 的 `app_font_scan` 同时兼容 `/data/user_de/0/<pkg>/cache` 与 `/data/data/<pkg>/cache`，适配系统界面、系统桌面等直启存储进程。
- **优化 `AppFontRuleHook` 关键词规则与可变字重解析**：关键词模式允许匹配含 `clock` 的字体名称（仍保留图标/Emoji/符号等安全排除），并与 `LockscreenClockHook` 同步解析 `setFontVariationSettings` 的 `wght` 轴。
- **修复组合字体全表反编译卡顿与子进程异常退出挂起**：`common/composite_font.py` 与 `common/legacy_v14_4/composite_font.py` 保存后立即释放基底对象并使用 `lazy=True` 校验表目录与核心字符轮廓；`v142_weighted_mix.sh` 增加 `mix_worker.pid` 存活检测并在子进程异常退出时立即清理过期锁、结束任务；诊断导出补齐 `mix_task.conf`、`composite_progress.json`、`mix_last_error.txt` 与 `mix-finalize-state.conf`。
- **安全重启保护**：`restart_app` 将 `com.android.phone` 与 `com.android.server.telecom` 加入保护名单防止掉网（来电界面字体通过重启 `com.android.incallui` 生效）；跨 ROM 桌面与息屏后台服务按独立逻辑重启，避免误弹空启动页。

## 已知限制与待验证项

- 包内 App 使用固定正式签名（`CN=Ziyu Release`），可直接覆盖更新并保留数据。
- 厂商内置可变高度时钟字体（如 ColorOS 专有 `HGHT` 拉伸轴）在替换为常规自定义字体后保留字重（`wght`）变化，拉长高度样式会以正常字形比例渲染；部分经过资源混淆（如 `res/Vu.ttf`）的系统组件需在字域开启「扫描字体调用」读取真实名后按关键词接管。
- 设备验证矩阵（`docs/TEST_MATRIX.md`）中各系统与 Root 管理器组合仍处于待测状态；`PLK110`（ColorOS 17 / Android 17 / NoMount + LSPosed）已完成锁屏时钟原因定位、`AppFontRuleHook` 报错定位、`LockscreenClockHook` 注入确认与 `v1.7.9-debug` 覆盖安装，待更新 `v1.7.10` 后继续实测锁屏大时钟、来电界面、流体云与全部应用规则扫描。
