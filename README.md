<div align="center">

<img src="icon/icon.png" width="96" height="96" alt="字域 Ziyu Logo" />

# 字域（Ziyu）

**Android 全局字体管理 · 复合排版 · 离线加工引擎**

适用于 **Magisk · KernelSU · SukiSU Ultra · APatch**（Android 9 – 17）

<p>
  <a href="https://github.com/shishui611-art/Ziyu/releases/latest">
    <img src="https://img.shields.io/badge/version-v1.7.10-2563eb?style=flat-square&logo=github" alt="Version" />
  </a>
  <a href="https://github.com/shishui611-art/Ziyu/actions/workflows/build.yml">
    <img src="https://img.shields.io/github/actions/workflow/status/shishui611-art/Ziyu/build.yml?style=flat-square&label=CI" alt="CI" />
  </a>
  <img src="https://img.shields.io/badge/Android-9%E2%80%9317-3ddc84?style=flat-square&logo=android&logoColor=white" alt="Android 9-17" />
  <a href="LICENSE">
    <img src="https://img.shields.io/badge/license-GPL--3.0--only-f97316?style=flat-square" alt="License" />
  </a>
</p>

<p>
  <a href="https://github.com/shishui611-art/Ziyu/releases/latest"><img src="https://img.shields.io/badge/%E4%B8%8B%E8%BD%BD%E6%AD%A3%E5%BC%8F%E7%89%88-111827?style=for-the-badge&logo=github" alt="下载正式版" /></a>
  <a href="#-快速开始"><img src="https://img.shields.io/badge/%E5%BF%AB%E9%80%9F%E5%BC%80%E5%A7%8B-2563eb?style=for-the-badge" alt="快速开始" /></a>
  <a href="docs/USER_GUIDE.md"><img src="https://img.shields.io/badge/%E4%BD%BF%E7%94%A8%E6%8C%87%E5%8D%97-0f766e?style=for-the-badge" alt="使用指南" /></a>
  <a href="docs/MOUNT_FLOW.md"><img src="https://img.shields.io/badge/%E6%8C%82%E8%BD%BD%E4%B8%8E%E6%8E%92%E6%9F%A5-4f46e5?style=for-the-badge" alt="挂载与排查" /></a>
  <a href="https://www.coolapk.com/u/28601616"><img src="https://img.shields.io/badge/%E9%85%B7%E5%AE%89-%40%E6%9F%94%E6%80%A7%E4%BD%93-11ab60?style=for-the-badge" alt="酷安" /></a>
</p>

<sub>由酷安 <a href="https://www.coolapk.com/u/28601616"><b>@柔性体</b></a> 独立维护 · 深度适配 ColorOS 与 vivo/iQOO，同时兼容主流 Android 系统</sub>

</div>

---

## ✨ 核心特性

<table>
  <tr>
    <td width="50%" valign="top">
      <b>🎨 全局应用与多字重组合</b><br />
      <sub>支持单字体全局替换（含矢量彩色字体）及中/英/数独立组合、100–900 多字重偏移、保留字体原始行距开关，以及保留连续可变字重的防裁切。</sub>
    </td>
    <td width="50%" valign="top">
      <b>🧰 内置离线字体加工工具箱</b><br />
      <sub>零额外插件下载：直接复用内置 FontTools 与 HarfBuzz，支持体检对比、时钟冒号垂直居中、行距/字号/默认字重微调、瘦身、TTC/可变拆分、标点微调与字符上色。</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <b>🧩 多挂载后端与内核软重启</b><br />
      <sub>自动对接 NoMount / Hybrid Mount / Mountify / meta-overlayfs 或管理器挂载；支持字域自挂载、OverlayFS 与 Magic Mount；兼容环境支持内核软重启与 PID 回收。</sub>
    </td>
    <td width="50%" valign="top">
      <b>📚 本地 / Emoji / 在线三栏字体库</b><br />
      <sub>支持 TTF / OTF / TTC / 可变字体 / WOFF2 / ZIP / MTZ 导入；独立 Emoji 分栏；在线开源库多镜像加速选路；应用失败直接在对应字体卡片下方标红提示。</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <b>🛡️ Google 兼容与 LSPosed 应用接管</b><br />
      <sub>内置可逆 GMS 字体组件停用与缓存只读封堵；可选 LSPosed 模块支持 WebView 网页字体、Google Sans 拦截及按应用规则/调用扫描（卸载时兼容 Magisk 延迟恢复）。</sub>
    </td>
    <td width="50%" valign="top">
      <b>✨ 三套原生界面与主题商店</b><br />
      <sub>内置 Material / Miuix / COUI 三套原生风格；主题商店支持多镜像自动选路、离线下载与试用；支持 v6 动态壁纸、桌面图标切换与自定义底栏图标。</sub>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <b>⚡ 低开机 PID 与可选轻量救砖</b><br />
      <sub>默认轻量启动将运行库移入 <code>data/common</code> 规避元模块扫描拖慢开机；提供默认关闭的 <code>.booting</code> 哨兵救砖开关（失败回退默认，连续两次自动停用）。</sub>
    </td>
    <td width="50%" valign="top">
      <b>🔎 真机渲染测试与按应用排查</b><br />
      <sub>内置 100–900 九档字重、三族与 <code>Paint.hasGlyph</code> 整链覆盖率实测页；基于 <code>/proc/&lt;pid&gt;/maps</code> 定位应用未跟随原因；管理器模块列表直出一行实测状态。</sub>
    </td>
  </tr>
</table>

---

## 🚀 快速开始

1. 前往 [Releases](https://github.com/shishui611-art/Ziyu/releases/latest) 下载 `Ziyu-vX.Y.Z.zip`（内置正式签名 App）与对应 `.sha256`。
2. 在 **Magisk / KernelSU / SukiSU Ultra / APatch** 中刷入模块 ZIP 并重启。
3. 打开 **字域 App**（若刷入时未自动安装，点击管理器中模块卡片的「操作」安装），授予 Root 权限后进入 **字体库** 导入并应用字体，按提示重启即可生效。

<details>
<summary><b>常用提示（ColorOS / Google 应用 / 应用失败排查）</b></summary>

- **ColorOS / OriginOS / HyperOS**：建议先在系统设置里保持默认字体，避免主题商店字体抢占优先级。
- **想让字体自带行距生效**：进入 **设置 → 字体工具 → 保留字体原始行距** 开启后重新应用。
- **Play 商店 / Chrome 仍是默认英数**：进入 **设置 → Google 字体兼容** 开启并重启；如遇 APK 内置字体，在 LSPosed 启用字域并勾选目标应用。
- **不与系统设置冲突**：主页仅调整冲突最小的 **屏幕 DPI** 并自动与系统设置同步；单字体视觉大小、粗细和行距可在 **设置 → 字体工具 → 字体加工工具箱** 中微调。

</details>

---

## ⚙️ 挂载模式与用户目录

| 挂载模式 | 适用场景 | 说明 |
| --- | --- | --- |
| **自动（推荐）** | 大多数设备 | 优先对接 NoMount / Hybrid Mount / Mountify / meta-overlayfs 或管理器原生挂载，失败自动尝试自挂载 |
| **字域自挂载** | 无元模块环境 | 优先只读多 lower 层 OverlayFS，不支持时自动降级文件或目录镜像 bind |
| **Magic Mount** | 严格隔离场景 | 仅使用文件或目录镜像 bind |
| **OverlayFS** | 高级排查 | 严格使用只读 OverlayFS，失败直接报错并回滚 |

```text
/sdcard/ziyu/
├── fonts/      # 导入与加工生成的字体文件（支持自定义位置）
├── import/     # 待导入的字体 ZIP / MTZ
└── reports/    # 导出的脱敏诊断报告
```

- **App 包名**：`io.github.shishui611_art.ziyu`（正式版与正式签名 Debug 版同包名、同证书，可直接覆盖安装保留数据）
- **版本规则**：`module.prop` 为唯一版本来源，`versionCode = major * 10000 + minor * 1000 + patch`

---

## 📖 文档导航

| 文档 | 内容说明 |
| --- | --- |
| [使用指南](docs/USER_GUIDE.md) | 安装、导入、字体与 Emoji、主题/图标、备份与恢复 |
| [挂载方式与故障排查](docs/MOUNT_FLOW.md) | 四种挂载模式、软重启、应用字体检查与诊断日志 |
| [Google 字体兼容](docs/GOOGLE_FONT_COMPATIBILITY_ZH.md) | 解决 Google 应用英数回退默认字体 |
| [LSPosed 网页与 Google 字体](docs/WEBVIEW_LSP.md) | 系统 WebView 与应用内字体接管说明 |
| [真机验证矩阵](docs/TEST_MATRIX.md) | 各系统与 Root 管理器实测状态 |
| [字库固定测试基准](docs/FONT_TEST_BASELINE.md) | 酷安 53620096 验收语料与核对标准 |
| [更新日志](更新日志/CHANGELOG.md) · [发布流程](docs/RELEASING.md) | 版本变更记录、签名与打包清单规范 |

---

## 🛠️ 从源码构建

环境要求：**JDK 17+**、**Android SDK API 37**、**Gradle 9.5** 与 **ARM64 Python 字体运行时**。

```sh
# 1. 构建 App（正式签名通过受控环境变量 ZIYU_KEYSTORE_* 提供）
gradle -p android-app --no-daemon :app:assembleRelease

# 2. 准备模块运行时并打包模块 ZIP
sh ./scripts/prepare_composite_runtime.sh
ZIYU_APP_APK=android-app/app/build/outputs/apk/release/app-release.apk \
  sh ./scripts/build.sh
```

更多说明见 [android-app/README.md](android-app/README.md)、[CONTRIBUTING.md](CONTRIBUTING.md) 与 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

## 💬 反馈与开源许可

- 提交 Issue 时请附上机型、ROM 与 Android 版本、Root 管理器版本、挂载方式及 App 导出的诊断报告，请勿上传无授权商业字体。
- 本项目源码采用 **GNU General Public License v3.0 only**（[`GPL-3.0-only`](LICENSE)）许可；第三方组件与参考声明详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) 和 `licenses/`。

<div align="center">
  <sub>如果字域对你有帮助，欢迎点一个 Star ⭐</sub>
</div>
