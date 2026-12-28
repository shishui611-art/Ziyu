# 字域 v1.7.3

对比上一版本 **v1.7.2**，本次修复在开启 NoMount 且内核 `loop` 挂载 `dm-verity` EROFS 分区返回 `Errno 5`（`EIO`）的设备上，应用组合字体在第 88% 阶段报 `组合字体原厂集合逐面生成或契约校验失败`（`[Errno 5] cannot mount read-only stock view`）及同步触发的原厂只读视图缺失问题。

## 修复内容

1. **新增用户态只读 EROFS 块设备解析器（`common/erofs_readonly_reader.py`）**
   - 直接从已验证的原厂只读块设备（如 `/dev/block/dm-22`）在用户态解析 EROFS 超级块、压缩算法配置（`COMPR_CFGS`）、compact/extended inode、inline xattr、目录项与分区内软链接，无需内核 `loop` 与 VFS 挂载点，绕开 `loop` `EIO` 与 NoMount 内核 inode 重定向。
   - 支持 `FLAT_PLAIN`、`FLAT_INLINE`、`CHUNK_BASED`（4 字节与 8 字节索引及稀疏块）、`COMPRESSED_FULL`、`COMPRESSED_COMPACT`（含 `compacted_4b_initial` 对齐、`compacted_2b` 打包、`BIG_PCLUSTER` 跨包 `CBLKCNT`、`INLINE_PCLUSTER` 与 `FRAGMENT_PCLUSTER` 整文件/尾片）、`PLAIN`（`SHIFTED` 与 `INTERLACED`）以及 `LZ4`（优先通过 `ctypes` 调用系统 `liblz4.so` 的 `LZ4_decompress_safe_partial`，不可用时自动回退至纯 Python 块解压器）、`MicroLZMA` 与 `DEFLATE` 解压。
   - 提供安全边界控制与按需提取（`wanted_names` 与 `metadata_only` 模式），拒绝越界路径、未知 incompatible 特性位及多设备偏移。

2. **`StockReadonlyView` 接入用户态 EROFS 第三级回退（`common/stock_readonly_view.py`）**
   - 保持“隔离命名空间只读 `loop` 挂载优先 → 无 NoMount/Hybrid VFS/FinaSU 重定向时直接挂载原厂块设备其次”的安全顺序；当两者均未成功且目标分区为 `erofs` 时，自动切换 `ErofsBlockReader` 按需提取所需文件或目录元数据，并在 `close()` 时清理全部句柄与临时目录；拒绝未限定范围的整分区解压。

3. **调用方按需传递提取范围与链接跟随（`stock_font_snapshot.py` / `stock_font_link_evidence.py` / `font_ui_width.py`）**
   - `stock_font_snapshot.ensure_expansion` 向 `StockReadonlyView.pick()` 传递各分区的缺失文件名集合，并补充追踪跨分区及 ColorOS `/data/format_unclear/font` 桥接软链接的目标文件（仅读取 `os.readlink` 路径，不读取 `/data` 文件字节）。
   - `stock_font_link_evidence.original_links` 传递 `target_subdir` 与 `metadata_only=True`，在用户态 EROFS 模式下仅物化目录与软链接元数据而不解压字体内容。
   - `font_ui_width.UiWidthFit.reference` 传递单个数字字体文件名。
   - 同步更新 `scripts/module_payload_manifest.txt`、`common/legacy_v14_4/font_switch_safe.sh`（`safe_mapping_identity`）与 `THIRD_PARTY_NOTICES.md`，并新增 `scripts/erofs_readonly_reader_test.py` 单元测试。

## 已知限制

- 用户态只读块设备回退当前仅覆盖 EROFS 分区，且暂不包含 ZSTD 纯 Python 解压器；遇到 ZSTD 压缩的 EROFS 文件或未知 incompatible 特性位时会抛出明确 `OSError` 并按原逻辑中止。

## 待验证项

- 本次尚未运行本地自动化回归测试（包括新建的 `scripts/erofs_readonly_reader_test.py` 及关联 `scripts/stock_font_expansion_test.py` 等），需取得测试同意后执行。
- 尚未在真机（OPPO ColorOS 15 + KernelSU + NoMount）验证 `v1.7.3` 应用组合字体通过第 88% 阶段、槽位兼容性状态恢复、实际挂载路由与酷安 `coolapk-53620096-r1` 固定字库基准验收。
- 当前工作区未配置正式签名环境变量，尚未生成可安装 APK 与模块 ZIP 交付物。
