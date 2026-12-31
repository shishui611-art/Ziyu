# 字域 v1.7.8（本地 Debug 构建）

对比上一版本 **v1.7.7**：

## ✨ 体验重点提升

- **同源字体组合大幅提速**：当中文、英文、数字选用同一款非 TTC 字体且字重/轴参数一致、未调整英数大小或上下位置时，直接复用已准备的同源字体产物并命中 `same-source` 快速路径，跳过重复子集化与全量重组。
- **复合字体验证不再长时间卡在 93%**：保存复合字体后立即释放基底字体内存，验证阶段改为懒加载校验，显著降低峰值内存与耗时（桌面基准对 9.7 MB 中文字体由 26.23s / 106.5 MB 降至 0.89s / 26.4 MB）。
- **子进程异常退出即时反馈**：当底层复合子进程被系统终止（如内存不足）时，父任务不再空等超时，会立即清理过期锁并给出失败原因。

## 🔧 核心修复

- `common/legacy_v14_4/composite_font.py` 与 `common/composite_font.py`：
  - 在 `base.save()` 后立即执行 `base.close()` 与 `gc.collect()`。
  - `_validate_output()` 改为 `TTFont(..., lazy=True, recalcTimestamp=False)`，补充校验必要 SFNT 表（`head`/`maxp`/`cmap`/`hhea`/`hmtx`）、表目录边界、`maxp.numGlyphs` 与 `getGlyphOrder()` 一致性，以及 `中`/`A`/`1` 非 `.notdef` 映射与非空轮廓。
- `common/legacy_v14_4/v142_weighted_mix.sh`：
  - `start_prepare_job()` 状态文件新增 `format=` 字段。
  - `parallel_prepare_slots()` 新增单档同源同轴且无微调（非 TTC）的快速复用分支；TTC 源仍按独立字体面流程准备。
  - 新增 `mix_child_worker_dead()` / `mix_handle_child_worker_exit()`，在 `worker` 与 `worker_multiweight` 轮询中检测 `mix_worker.pid` 异常退出并及时结束任务。
- `common/legacy_v14_4/font_mix_engine.sh`：
  - 补充 `[MIX_COMPOSITE] fast_path=same-source`、`[MIX_COMPOSITE] rc=<n>` 及 `mix done` 状态日志。
- `DiagnosticExportUi.kt` 与 `common/diagnostic_bundle.sh`：
  - 新增导出 `mix_task.conf`、`composite_progress.json`、`mix_last_error.txt` 与 `mix-finalize-state.conf`（`diagnostic_bundle.sh` 同步补充 `axes_task.conf`）。

## 已知限制与待验证项

- 本次为本地正式签名 Debug 构建（`v1.7.8` / `17008`，`1.7.8-debug`），使用既有正式签名（`CN=Ziyu Release`），可直接覆盖安装。
- 本轮未执行本地回归测试套件；真机验收仍待在 Mi MIX 2S（Android 15 / KernelSU 3.3.1）上实测 `iOS18中粗方体` 同源组合与跨字体组合生成，以及常规挂载链路验证。
