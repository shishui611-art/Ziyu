# 字域 v1.7.9（本地 Debug 构建）

对比上一版本 **v1.7.8**：

## ✨ 体验重点提升

- **支持接管 ColorOS 17 灵感锁屏与息屏时钟字体**：通过专用 LSPosed Hook 直接拦截系统组件 APK 内嵌的时钟字体并保留字重变化，补齐系统字体挂载无法覆盖 `assets/` 内置资源的短板。
- **内置系统应用 LSPosed 适配入口**：在「应用排查」页新增常用系统应用快捷卡片与「普通应用 / 系统应用」分栏选择，并在 LSPosed 中提供推荐作用域（系统界面、系统桌面、壁纸与个性化、息屏显示、时钟、主题商店）。
- **App 内直接重启目标应用与系统界面**：修改规则或锁屏时钟开关后无需切换设置页手动强停，点击即可直接重启应用或确认后重启系统界面。

## 🔧 核心变更

- 新增 `LockscreenClockHook.java`，注册至 `xposed_init` 与 `proguard-rules.pro`：
  - 仅在 `com.android.systemui`、`com.android.launcher`、`com.oplus.wallpapers`、`com.oplus.aod`、`com.coloros.alarmclock`、`com.heytap.themestore`、`com.oplus.themestore` 等指定系统包内激活。
  - 拦截 `Typeface.createFromAsset`、`createFromFile` 与 `Typeface.Builder` 构造/构建过程，识别 `fonts/tunable/`、`fonts/fixed/`、`OPPOSans4.0*`、`OPPODigit*`、`OplusSans2.0_NoGX`、`OplusSans2.14_No`、`OPlusSans2.0_Clock*` 等时钟资源，按 `wght` 与斜体状态缓存映射到当前系统 `Typeface.SANS_SERIF`。
  - 默认跟随字域开关状态（`lockscreen_clock_hook_enabled`），与「保留锁屏时钟字体」双向联动。
- 优化 `AppFontRuleHook.java`：关键词模式允许匹配含 `clock` 的字体名称，并补充解析 `setFontVariationSettings` 的 `wght` 轴。
- 新增 `res/values/arrays.xml` 并在 `AndroidManifest.xml` 声明 `xposedscope` 与目标系统包 `<queries>`。
- 更新 `common/app_bridge.sh`：
  - `app_font_scan` 兼容 DE（`/data/user_de/0/`）与 CE（`/data/data/`）私有缓存目录。
  - 新增 `restart_app <pkg> [relaunch]` 安全重启命令。
- 更新 `AppFontRulesStore.kt`、`UncoveredAppsPage.kt` 与 `FontToolsPage.kt`：接入系统应用预设列表、锁屏时钟接管开关、分栏选择与重启确认弹窗。

## 已知限制与待验证项

- 本次为本地正式签名 Debug 构建（`v1.7.9` / `17009`，`1.7.9-debug`），使用既有正式签名（`CN=Ziyu Release`），可直接覆盖安装。
- 替换 OPPO 内置可变高度时钟字体后，保留字重（`wght`）变化；专有高度拉伸轴（`HGHT`）在替换为常规字体后会按正常字形比例渲染。
- 本轮未执行本地回归测试套件；真机验收待在已连接的 `PLK110`（ColorOS 17 / Android 17 / NoMount + LSPosed）上安装新包后，在 LSPosed 勾选「系统界面」「系统桌面」「壁纸与个性化」「息屏显示」并重启验证锁屏大时钟、息屏时钟及一键重启流程。
