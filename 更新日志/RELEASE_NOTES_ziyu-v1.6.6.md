# 字域 v1.6.6

对比上一版本 **v1.6.5** 的主要更新（聚焦组合字体符号丢失、空轮廓覆盖与字库回退截断的底层引擎修复）：

## 修复与改进

- **双向拦截空轮廓供体，防止覆盖正常符号与原厂字形**：
  - 在组合合成（`common/legacy_v14_4/composite_font.py`、`common/composite_font.py`）与应用阶段原厂壳移植（`common/composite_collection_build.py` 的 `replace_face`）中，统一校验非空白字符的供体轮廓（含 `glyf`、`CFF`/`CFF2` 与 `COLR`/位图兼容识别）。
  - 当英文/数字源或组合产物对非空白可见字符仅映射了空轮廓或 `.notdef` 时，直接跳过该字符，绝不反向覆盖中文基底或手机原厂字体中原本正常的符号与汉字。
- **静态基底缺失符号自动补写（保留基底已有风格）**：
  - 在不超出 SFNT 字形上限的前提下，对于静态 `glyf` 与 `CFF`（含 CID-keyed OTF）中文基底：
    - `LATIN_CODEPOINTS` 与 `DIGIT_CODEPOINTS` 中中文基底缺失但英数源具备有效轮廓的码位，支持安全追加新字形并写入 `cmap`/`hmtx`/`vmtx`/`maxp`/`post`。
    - 新增仅在缺失或为空时补齐的常用符号区（数字形式 `U+2150–218F`、箭头 `U+2190–21FF`、数学运算符 `U+2200–22FF` 含减号 `U+2212` 与状态栏时间冒号 `U+2236`、带圈字符 `U+2460–24FF`、几何/常用符号 `U+25A0–27BF` 与全角标点 `U+FF01–FF65`），中文基底已有有效字形时保持原风格不变。
- **共享字形槽别名隔离 + TrueType 复合字形依赖保护**：
  - 拆分与未替换码位或非默认 UVS 共享 `glyphName` 的槽位，避免修改拉丁/数字或空格时误伤同形希腊/西里尔字母、其他空格或变体。
  - 在原地覆盖 `glyf` 槽位前，为所有未替换的 TrueType 复合字形（如带圈数字、分数、单位、带音调字母）克隆其引用的原始组件副本（并同步维护 `hmtx`/`vmtx`/`gvar`/`HVAR`/`VVAR`），避免组件缩放平移导致未替换符号变形、裁切或变空。
- **清理可见字符空占坑 `cmap` 映射，恢复 Android 回退链**：
  - 合成完成后自动清理可见字符指向空轮廓的 `cmap` 映射（严格保留空白符、零宽格式符、变体选择符、盲文空格、韩文填充符、私用区及彩色/位图字体），让缺失生僻字与符号可正常回退至系统原厂 `NotoSansCJK`/`NotoSansSymbols`，不再出现空白或豆腐块。
- **补齐 `legacy_v14_4` 实际运行链路缺口与 TTC 选面优化**：
  - `mix_router.sh` 统一链接 `composite_charset.py`、`font_space_compat.py` 与 `font_color_compat.py`，并在 `legacy_v14_4/composite_font.py` 与 `legacy_v14_4/font_instance.py` 补回 `ensure_space_glyphs` 空格修补。
  - 统一 `font_instance.py` 与 `legacy_v14_4/font_instance.py` 的英数裁剪集合，补回此前被裁掉的 `0xFB00–0xFB06` 连字区与上述常用符号区。
  - 优化 TTC 选面评分：中文角色在探针命中基础上优先选择具备足量核心汉字（`>=3000`）且汉字/总覆盖更全的子面，避免误选小字库 UI 子面。
  - 更新 `font_prepare_cache.py`（`schema=4`）与 `font_mix_engine.sh`（`full-composite-v9`）引擎校验指纹，避免复用旧版缓存产物。

## 剩余限制与待验证项

- 本次修改保留了所有可变字体连续调重路径，未对可变字体进行静态化或删除变化数据；对本身带有 `fvar`/`CFF2` 的可变基底不执行追加新字形，仅执行空轮廓保护、别名安全检查与空占坑清理。
- 本次改动聚焦于组合生成与移植引擎底层修复，暂未加入额外的“自定义中文补字底库”界面入口；若所选中文源本身缺字较多，清理空占坑后将依赖系统原厂回退字体与 `SlotCompat` 原厂壳补齐显示。
- 已完成 Python 编译检查（`py_compile`）、Shell 语法检查（`sh -n`）、正式签名 Release APK 与模块 ZIP 打包及完整性校验；真机组合生成、多款缺符号/含复合组件字体实测以及酷安字库基准覆盖验收均待安装到手机后验证。
