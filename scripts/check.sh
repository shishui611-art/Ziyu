#!/bin/sh
set -eu
ROOT=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
. "$ROOT/scripts/version.sh"

# NTFS checkout files do not carry POSIX execute bits. The final ZIP gate must
# check Unix modes; source existence on Windows cannot establish those modes.
source_executable() {
  if test -x "$1"; then return 0; fi
  case "$(uname -s)" in MINGW*|MSYS*) test -s "$1" ;; *) return 1 ;; esac
}

# Source checks run with the host Python, while release workflows prepare the
# pure-Python FontTools payload for the bundled Android runtime.  Make that
# payload visible to every host-side Python test as well; otherwise a clean CI
# runner fails before the Android build even though the runtime is present.
ZIYU_BUNDLED_SITE="$ROOT/common/python/lib/python3.14/site-packages"
PYTHONPATH="$ROOT/common${PYTHONPATH:+:$PYTHONPATH}"
export PYTHONPATH
if [ -d "$ZIYU_BUNDLED_SITE/fontTools" ]; then
  PYTHONPATH="$ZIYU_BUNDLED_SITE${PYTHONPATH:+:$PYTHONPATH}"
  export PYTHONPATH
fi

# 所有 Shell 与 Python 后端必须先通过基础语法检查。
# Check repository shell sources only; dist/, Gradle caches and staged copies
# are generated outputs, not additional source inputs. The manifest/package
# gates below still validate the actual payload separately.
git -C "$ROOT" ls-files -- '*.sh' '*.lib' | while IFS= read -r relative; do
  file="$ROOT/$relative"
  _syntax_shebang=$(sed -n '1p' "$file" | tr -d '\r')
  case "$_syntax_shebang" in
    *bash*) bash -n "$file" ;;
    *) sh -n "$file" ;;
  esac
done
[ ! -f "$ROOT/common/play_font_bridge" ] || sh -n "$ROOT/common/play_font_bridge"
[ ! -f "$ROOT/common/wechat_xweb_bridge" ] || sh -n "$ROOT/common/wechat_xweb_bridge"
python3 -m py_compile \
  "$ROOT/common/composite_font.py" \
  "$ROOT/common/composite_charset.py" \
  "$ROOT/common/font_ligatures.py" \
  "$ROOT/common/font_native_cff.py" \
  "$ROOT/common/font_space_compat.py" \
  "$ROOT/common/font_instance.py" \
  "$ROOT/common/font_prepare_cache.py" \
  "$ROOT/common/mix_library.py" "$ROOT/common/font_structure.py" "$ROOT/scripts/small_digit_font_test.py" \
  "$ROOT/common/font_metrics_normalize.py" \
  "$ROOT/common/font_coverage.py" \
  "$ROOT/common/font_color_compat.py" \
  "$ROOT/common/device_font_process_audit.py" \
  "$ROOT/common/font_coverage_locator.py" \
  "$ROOT/common/font_axis_info.py" \
  "$ROOT/common/composite_collection_build.py" \
  "$ROOT/common/composite_collection_contract.py" \
  "$ROOT/common/font_role_check.py" \
  "$ROOT/common/font_metadata.py" \
  "$ROOT/common/font_slot_overrides.py" \
  "$ROOT/common/import_preview.py" \
  "$ROOT/common/current_font_preview.py" \
  "$ROOT/common/diagnostic_capture.py" \
  "$ROOT/common/font_extract_faces.py" \
  "$ROOT/common/font_import_probe.py" \
  "$ROOT/common/font_source_profile.py" \
  "$ROOT/common/font_web_convert.py" \
  "$ROOT/common/universal_font_plan.py" \
  "$ROOT/common/minimal_xml_router.py" \
  "$ROOT/common/universal_font_compiler.py" \
  "$ROOT/common/universal_font_deployment.py" \
  "$ROOT/common/font_route_verify.py" \
  "$ROOT/common/nomount_rule_json.py" \
  "$ROOT/common/hybrid_mount_runtime.py" \
  "$ROOT/common/font_inventory.py" \
  "$ROOT/common/system_font_library.py"

python3 "$ROOT/scripts/source_check_receipt_test.py"

# App-only 活跃源码清单。WebUI 前端及其准备脚本必须彻底不存在。
for file in \
  module.prop customize.sh post-fs-data.sh post-mount.sh boot-completed.sh service.sh uninstall.sh action.sh \
  README.md LICENSE NOTICE.md THIRD_PARTY_NOTICES.md 更新日志/CHANGELOG.md SECURITY.md CONTRIBUTING.md \
  common/composite_font.py common/font_instance.py common/font_metrics_normalize.py common/font_coverage.py common/font_axis_info.py \
  common/font_role_check.py common/font_metadata.py common/font_extract_faces.py common/font_import_probe.py common/font_source_profile.py common/font_source_profile.sh common/font_web_convert.py common/universal_font_plan.py common/universal_font_plan.sh common/minimal_xml_router.py common/minimal_xml_router.sh common/universal_font_compiler.py common/universal_font_compiler.sh common/universal_font_deployment.py common/universal_font_deployment.sh common/universal_next_boot.sh common/universal_mount_runtime.sh common/universal_mount_runtime.lib common/font_inventory.py \
  common/font_role_check.sh common/native_import.sh common/font_details.sh common/ziyu_cli.sh \
  common/ziyu_composite.sh common/font_mix.sh common/font_mix_controller.sh common/weighted_mix_task.sh \
  common/multiweight_mix_task.sh common/mix_weight_mode.sh \
  common/app_bridge.sh common/font_manager.sh common/font_active_state.sh common/font_boot_state.sh common/font_library_cache.sh common/app_installer.sh \
  common/font_provider_cache.sh common/font_validation_cache.sh common/font_weight_runtime.sh \
  common/mount_compat.sh common/meta_mount_detection.sh common/mount_backend_runtime.sh common/mount_nomount_backend.sh common/skip_mount_ownership.sh common/nomount_rule_json.py common/root_manager_detection.sh common/font_route_verify.py common/hybrid_mount_runtime.py common/rom_adapters.sh common/hyperos_global.sh common/util_functions.sh \
  scripts/assert.sh scripts/module_layout_test.sh scripts/duplicate_function_test.sh scripts/device_font_cache_budget_test.sh scripts/provider_pid_scan_test.sh scripts/build.sh scripts/version.sh scripts/module_payload_manifest.txt scripts/prepare_composite_runtime.sh scripts/mount_compat_test.sh scripts/mount_backend_orchestration_test.sh scripts/mount_nomount_backend_test.sh scripts/font_route_verify_test.py scripts/hybrid_mount_runtime_test.py scripts/hybrid_mount_unload_test.sh scripts/self_mount_test.sh scripts/customize_reenable_test.sh \
  scripts/device_validation_gate.py scripts/device_validation_gate_test.py docs/device_validation.json \
  scripts/stability_test.sh scripts/legacy_switch_core_test.sh scripts/native_zip_import_test.sh scripts/native_preview_source_test.sh scripts/font_source_profile_test.py scripts/font_source_profile_bridge_test.sh scripts/font_weight_runtime_test.py scripts/universal_font_plan_test.py scripts/universal_font_plan_bridge_test.sh scripts/minimal_xml_router_test.py scripts/minimal_xml_router_bridge_test.sh scripts/universal_font_compiler_test.py scripts/universal_font_compiler_bridge_test.sh scripts/universal_font_deployment_test.py scripts/universal_font_deployment_bridge_test.sh scripts/universal_mount_runtime_test.sh scripts/app_bridge_status_test.sh scripts/font_boot_state_test.sh \
  scripts/font_library_cache_test.sh scripts/app_installer_test.sh scripts/hyperos_global_mapping_test.sh scripts/coloros_consistency_mapping_test.sh scripts/font_config_variable_weight_test.sh scripts/font_metrics_normalization_test.py scripts/font_config_monospace_test.py \
  scripts/auto_multiweight_mode_test.sh scripts/auto_multiweight_engine_test.sh scripts/mix_finalize_performance_test.sh scripts/font_library_ui_layout_test.sh scripts/v2_source_audit.sh \
  docs/RELEASING.md docs/TEST_MATRIX.md \
  android-app/app/build.gradle.kts \
  android-app/app/src/main/java/io/github/xgl34222220/ziyu/MainActivity.kt \
  android-app/app/src/main/java/io/github/xgl34222220/ziyu/InitializationViewModel.kt \
  android-app/app/src/main/java/io/github/xgl34222220/ziyu/ZiyuHost.kt \
  android-app/app/src/main/java/io/github/xgl34222220/ziyu/ZiyuAppShell.kt \
  android-app/app/src/main/java/io/github/xgl34222220/ziyu/NativeImportOverlay.kt \
  android-app/app/src/main/java/io/github/xgl34222220/ziyu/NativeImportViewModel.kt \
  android-app/app/src/main/java/io/github/xgl34222220/ziyu/NativeImportQueueStore.kt \
  android-app/app/src/main/java/io/github/xgl34222220/ziyu/FontMetadataInspector.kt \
  android-app/app/src/main/java/io/github/xgl34222220/ziyu/NativeFontPreview.kt \
  android-app/app/src/main/java/io/github/xgl34222220/ziyu/ZiyuViewModel.kt \
  android-app/app/src/main/java/io/github/xgl34222220/ziyu/ui/glass/LiquidGlassLens.kt \
  android-app/app/src/main/java/io/github/xgl34222220/ziyu/ui/font/FontDefaultAxes.kt \
  android-app/app/src/main/java/io/github/xgl34222220/ziyu/ui/appearance/AppearanceSettings.kt \
  android-app/app/src/main/java/io/github/xgl34222220/ziyu/ui/logs/TaskCenterModel.kt \
  android-app/app/src/main/java/io/github/xgl34222220/ziyu/ui/logs/LogsContract.kt \
  android-app/app/src/main/java/io/github/xgl34222220/ziyu/ui/logs/LogsRoute.kt \
  android-app/app/src/main/java/io/github/xgl34222220/ziyu/ui/logs/ImportTaskControls.kt \
  android-app/app/src/test/java/io/github/xgl34222220/ziyu/NativeImportStateTest.kt \
  android-app/app/src/test/java/io/github/xgl34222220/ziyu/NativeImportQueueStoreTest.kt \
  android-app/app/src/test/java/io/github/xgl34222220/ziyu/NativeImportTaskCenterTest.kt \
  android-app/app/src/test/java/io/github/xgl34222220/ziyu/NativeImportControlsTest.kt \
  android-app/app/src/test/java/io/github/xgl34222220/ziyu/ui/logs/TaskCenterModelTest.kt \
  android-app/app/src/test/java/io/github/xgl34222220/ziyu/ui/home/HomeContractTest.kt \
  android-app/app/src/test/java/io/github/xgl34222220/ziyu/ui/appearance/AppearanceSettingsTest.kt; do
  test -f "$ROOT/$file"
done
test ! -d "$ROOT/webroot"
test ! -e "$ROOT/scripts/prepare_webui.sh"
! grep -q '^webroot=' "$ROOT/module.prop"

# module.prop 是模块、原生 App 和产物的唯一版本源。
test "$ZIYU_VERSION" = "$(sed -n 's/^version=//p' "$ROOT/module.prop" | head -n1)"
test "$ZIYU_VERSION_CODE" = "$(sed -n 's/^versionCode=//p' "$ROOT/module.prop" | head -n1)"
test "$ZIYU_VERSION" = "$(sed -n 's/^version=//p' "$ROOT/config/version_notes.conf" | head -n1)"
grep -q '^description=.' "$ROOT/module.prop"

# 发布包使用显式清单。common/ 新增运行文件必须被审查后列入，不能再整目录复制。
PAYLOAD_MANIFEST="$ROOT/scripts/module_payload_manifest.txt"
test -s "$PAYLOAD_MANIFEST"
# Release notes are published from Git, while installed payload contains only runtime and legal files.
test -s "$ROOT/$ZIYU_RELEASE_NOTES"
! grep -Eq '^(更新日志(/|$)|docs(/|$)|README\.md$)' "$PAYLOAD_MANIFEST"
awk 'NF && $1 !~ /^#/ { if (seen[$0]++) exit 1 }' "$PAYLOAD_MANIFEST"
while IFS= read -r payload || [ -n "$payload" ]; do
  case "$payload" in ''|\#*) continue ;; esac
  test -e "$ROOT/$payload"
done < "$PAYLOAD_MANIFEST"
find "$ROOT/common" -maxdepth 1 -type f -printf 'common/%f\n' | sort > /tmp/ziyu-common-files.txt
grep -E '^common/[^/]+$' "$PAYLOAD_MANIFEST" | grep -v '^common/font_preload_module$' | grep -v '^common/python$' | grep -v '^common/legacy_v14_4$' | sort > /tmp/ziyu-manifest-common.txt
cmp -s /tmp/ziyu-common-files.txt /tmp/ziyu-manifest-common.txt

# 活跃运行时代码不得再出现历史开发版本头、WebUI 函数或未使用的报告脚本。
! grep -RInE --exclude-dir=python --exclude-dir=legacy_v14_4 --exclude=legacy_v14_4_switch.sh --exclude=font_manager.sh \
  '^[[:space:]]*#[[:space:]]*(洛书|Ziyu)[[:space:]]+v1[34]\.' \
  "$ROOT/common" "$ROOT/customize.sh" "$ROOT/.ziyu-runtime/core/post-fs-data.sh" "$ROOT/.ziyu-runtime/core/service.sh" "$ROOT/uninstall.sh" >/dev/null 2>&1
! grep -qE 'get_all_fonts_json|get_font_info_json|scan_installed_families|refresh_font_cache' "$ROOT/common/util_functions.sh"
test ! -e "$ROOT/common/font_report.sh"
! grep -RInE 'webui_font_list|WebUI' "$ROOT/common" --exclude=module_update_state.sh --exclude-dir=legacy_v14_4 >/dev/null 2>&1

# 单包构建必须显式传入 APK；Debug 包只能由测试工作流明确放行。
grep -q "ZIYU_APP_APK is required" "$ROOT/scripts/build.sh"
grep -q 'ZIYU_ALLOW_DEBUG_APP' "$ROOT/scripts/build.sh"
grep -q 'io.github.shishui611_art.ziyu.debug' "$ROOT/scripts/build.sh"
grep -q 'Ziyu-${VERSION}.zip' "$ROOT/scripts/build.sh"
grep -q 'bundled/Ziyu-App.apk' "$ROOT/scripts/build.sh"
! grep -RIn 'ZIYU_VARIANT' "$ROOT/scripts" "$ROOT/.github/workflows" >/dev/null 2>&1

# 安装与运行时只面向原生 App，不得重新创建或依赖 webroot。
grep -Fq 'cp -f "$MODPATH/common/ziyu_cli.sh" "$MODPATH/system/bin/ziyu"' "$ROOT/.ziyu-runtime/compat/v227/customize.sh"
grep -Fq 'chmod 0755 "$MODPATH/common/python/bin/ziyu-python" "$MODPATH/system/bin/ziyu"' "$ROOT/.ziyu-runtime/compat/v227/customize.sh"
! grep -q 'pm install' "$ROOT/customize.sh"
! grep -q 'pkill' "$ROOT/customize.sh"
for runtime in customize.sh post-fs-data.sh service.sh action.sh common/font_manager.sh common/app_bridge.sh; do
  ! grep -q 'webroot' "$ROOT/$runtime"
done
grep -q 'native_font_index.json' "$ROOT/common/font_manager.sh"
grep -q 'native_font_index.json' "$ROOT/service.sh"
! grep -qE 'restart_ui|previous_font|sync_preview_fonts' "$ROOT/common/font_manager.sh"
! grep -qE '重启界面|刷新字体缓存|回滚' "$ROOT/common/ziyu_cli.sh"

# 字体处理、安全门禁和原生桥能力必须保留。
grep -q 'font_mix_controller.sh' "$ROOT/common/font_mix.sh"
grep -q 'build_composite_file' "$ROOT/common/legacy_v14_4/font_mix_engine.sh"
sh "$ROOT/scripts/mix_entry_router_test.sh"
sh "$ROOT/scripts/auto_multiweight_engine_test.sh"
grep -q 'mix_variable_default_weight' "$ROOT/common/mix_weight_mode.sh"
grep -q 'common/font_mix_controller.sh' "$ROOT/common/app_bridge.sh"
grep -q 'native_import.sh' "$ROOT/common/app_bridge.sh"
grep -q 'preview_source)' "$ROOT/common/app_bridge.sh"
grep -q 'find_preview_source' "$ROOT/common/app_bridge.sh"
grep -q 'sha256' "$ROOT/common/app_bridge.sh"
# Status is delegated before loading the font engines; verify the live helper contract.
grep -Fq 'exec sh "$MODDIR/common/app_status.sh" json' "$ROOT/common/app_bridge.sh"
grep -q 'rebootRequired' "$ROOT/common/app_status.sh"
grep -q 'effectiveActive' "$ROOT/common/app_status.sh"
grep -q 'fontEffectState' "$ROOT/common/app_status.sh"
grep -q 'trusted_source' "$ROOT/common/native_import.sh"
grep -q 'MAX_BYTES=268435456' "$ROOT/common/native_import.sh"
grep -q 'font_validate' "$ROOT/common/native_import.sh"
! grep -q 'extract_collection_faces' "$ROOT/common/native_import.sh"
grep -q 'font_web_convert.py' "$ROOT/common/native_import.sh"
grep -q 'woff|woff2)' "$ROOT/common/native_import.sh"
grep -q 'source_profile)' "$ROOT/common/app_bridge.sh"
grep -q 'universal_plan)' "$ROOT/common/app_bridge.sh"
grep -q 'xml_route_plan)' "$ROOT/common/app_bridge.sh"
grep -q 'font_compile)' "$ROOT/common/app_bridge.sh"
grep -q 'font_deployment)' "$ROOT/common/app_bridge.sh"
grep -q 'universal-font-runtime.conf' "$ROOT/post-fs-data.sh"
grep -q 'universal-font-runtime.conf' "$ROOT/post-mount.sh"
grep -q 'universal-font-runtime.conf' "$ROOT/service.sh"
grep -q 'font_check_cli' "$ROOT/common/font_check.sh"
grep -q 'source 时，必须只定义函数' "$ROOT/common/font_check.sh"
grep -q 'instantiateVariableFont' "$ROOT/common/font_instance.py"
grep -q -- '--axes' "$ROOT/common/font_instance.py"
grep -q 'normalize_font_metrics' "$ROOT/common/font_instance.py"
grep -q 'ZiyuMono' "$ROOT/common/font_config_overlay.py"
grep -q 'worker "$_request"' "$ROOT/common/legacy_v14_4/v142_weighted_mix.sh"
grep -q 'axes_task.conf' "$ROOT/common/legacy_v14_4/v142_weighted_mix.sh"
grep -q 'OpenMultipleDocuments' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/NativeImportOverlay.kt"
grep -q 'takePersistableUriPermission' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/NativeImportViewModel.kt"
grep -q 'fun pauseImport' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/NativeImportViewModel.kt"
grep -q 'fun cancelImport' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/NativeImportViewModel.kt"
grep -q 'fun retryFailed' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/NativeImportViewModel.kt"
grep -q 'fun clearRecord' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/NativeImportViewModel.kt"
grep -q 'forResume' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/NativeImportQueueStore.kt"
grep -q 'forRetryFailures' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/NativeImportQueueStore.kt"
grep -q 'cancelRemaining' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/NativeImportQueueStore.kt"
grep -q 'encodeImportQueue' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/NativeImportQueueStore.kt"
grep -q 'viewModel<NativeImportViewModel>()' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/ZiyuHost.kt"
grep -q 'setFontVariationSettings' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/NativeFontPreview.kt"
grep -q 'updateMixAxis' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/ZiyuViewModel.kt"
grep -q 'resolveAndCacheFontDefaultAxes' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/ui/dialogs/FontPickerDialog.kt"
grep -q 'cachedFontDefaultWeight' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/ui/font/FontUiSupport.kt"
grep -q 'optDouble("default"' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/FontAxisInfo.kt"
grep -q 'resolveFontAxisInfo(font)' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/ui/font/FontDefaultAxes.kt"
grep -q 'testImplementation("junit:junit:4.13.2")' "$ROOT/android-app/app/build.gradle.kts"

# Miuix 悬浮底栏必须使用真实背景取样、RuntimeShader 折射和连续圆角；图标文字保持为独立内容层。
grep -q 'miuix-blur-android:0.9.3' "$ROOT/android-app/app/build.gradle.kts"
grep -q 'miuix-squircle-android:0.9.3' "$ROOT/android-app/app/build.gradle.kts"
grep -q 'compileSdk = 37' "$ROOT/android-app/app/build.gradle.kts"
grep -q 'targetSdk = 36' "$ROOT/android-app/app/build.gradle.kts"
grep -q 'minSdk = 28' "$ROOT/android-app/app/build.gradle.kts"
grep -q 'tools:overrideLibrary="top.yukonga.miuix.kmp.blur"' "$ROOT/android-app/app/src/main/AndroidManifest.xml"
grep -q 'Modifier.layerBackdrop(liquidBackdrop)' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/ZiyuAppShell.kt"
grep -q 'Modifier.drawBackdrop' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/ui/navigation/kernelsu/FloatingBottomBar.kt"
grep -q 'backdrop = combinedBackdrop' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/ui/navigation/kernelsu/FloatingBottomBar.kt"
grep -q 'isRuntimeShaderSupported()' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/ZiyuAppShell.kt"
grep -q 'chromaticAberration' "$ROOT/android-app/app/src/main/java/io/github/xgl34222220/ziyu/ui/glass/LiquidGlassLens.kt"

# HyperOS 必须保留紧凑控件的原厂度量壳，并按真实分区写入 MiSans 与数字字重目标。
grep -q '_hyperos_metric_shell_files' "$ROOT/common/hyperos_global.sh"
grep -q 'ZIYU_PRODUCT_FONTS_ROOT' "$ROOT/common/hyperos_global.sh"
grep -q 'font_instance.py' "$ROOT/common/hyperos_global.sh"
grep -q 'hyperos_global.sh' "$ROOT/common/font_library_cache.sh"
grep -q 'hyperos_global.sh' "$ROOT/common/mount_compat.sh"
! grep -q '_font_alias.*Roboto' "$ROOT/common/hyperos_global.sh"

# 禁止重新引入高风险热刷新；字体 XML 只能由运行时事务层生成，不能作为静态系统负载提交。
! grep -q 'cmd font system --update' "$ROOT/service.sh"
! grep -q 'oplus-font refresh' "$ROOT/service.sh"
! find "$ROOT/system/etc" -type f \( -name fonts.xml -o -name font_fallback.xml \) -print -quit 2>/dev/null | grep -q .
! grep -RIn 'v143_axes' "$ROOT/common" "$ROOT/android-app" >/dev/null 2>&1


# v2 source namespace: old runtime filenames and obsolete bind-mount bridges must not return.
for obsolete in \
  common/v14_mix.sh common/v142_weighted_mix.sh common/v143_auto_multiweight_mix.sh common/v14_switch.sh \
  common/play_font_bridge common/wechat_xweb_bridge common/volume_key.sh common/legacy_data_fonts_cleanup.sh; do
  test ! -e "$ROOT/$obsolete"
done
for active in \
  common/font_mix_controller.sh common/weighted_mix_task.sh common/multiweight_mix_task.sh common/font_switch_task.sh \
  scripts/v2_source_audit.sh; do
  test -f "$ROOT/$active"
done
! grep -RInE --exclude-dir=.git --exclude=check.sh --exclude=CHANGELOG.md --exclude='RELEASE_NOTES_*' \
  'common/(v14_mix|v142_weighted_mix|v143_auto_multiweight_mix|v14_switch)\.sh' "$ROOT" >/dev/null 2>&1
! grep -RInE --exclude-dir=python --exclude-dir=legacy_v14_4 --exclude=legacy_v14_4_switch.sh --exclude=font_manager.sh \
  '洛书 v1[34]\.|Ziyu v1[34]\.' \
  "$ROOT/common" "$ROOT/customize.sh" "$ROOT/.ziyu-runtime/core/post-fs-data.sh" "$ROOT/.ziyu-runtime/core/service.sh" "$ROOT/uninstall.sh" >/dev/null 2>&1

# 许可证与声明保持完整。
test "$(sha256sum "$ROOT/LICENSE" | awk '{print $1}')" = '3972dc9744f6499f0f9b2dbf76696f2ae7ad8af9b23dde66d6af86c9dfb36986'
grep -q 'GNU GENERAL PUBLIC LICENSE' "$ROOT/LICENSE"
grep -q 'Version 3, 29 June 2007' "$ROOT/LICENSE"
grep -q 'END OF TERMS AND CONDITIONS' "$ROOT/LICENSE"
grep -q 'GPL-3.0-only' "$ROOT/README.md"
grep -q 'GPL-3.0-only' "$ROOT/NOTICE.md"
grep -q 'GPL-3.0-only' "$ROOT/THIRD_PARTY_NOTICES.md"
grep -q 'GPL-3.0-only' "$ROOT/CONTRIBUTING.md"
! grep -q 'License-MIT' "$ROOT/README.md"
grep -q '^MIT License$' "$ROOT/licenses/upstream-project-MIT-HISTORICAL.txt"
grep -q 'Python Software Foundation' "$ROOT/licenses/CPython-LICENSE.txt"
grep -q '^MIT License$' "$ROOT/licenses/FontTools-LICENSE.txt"
test -s "$ROOT/licenses/WOFF2-LICENSE.txt"
test -s "$ROOT/licenses/Brotli-LICENSE.txt"
grep -q 'Copyright (c) 2013-2017 by the WOFF2 Authors.' "$ROOT/licenses/WOFF2-LICENSE.txt"
grep -q 'Permission is hereby granted, free of charge' "$ROOT/licenses/WOFF2-LICENSE.txt"
grep -q 'Copyright (c) 2009, 2010, 2013-2016 by the Brotli Authors.' "$ROOT/licenses/Brotli-LICENSE.txt"
grep -q 'Permission is hereby granted, free of charge' "$ROOT/licenses/Brotli-LICENSE.txt"
source_executable "$ROOT/.ziyu-runtime/bin/woff2_decompress"
file "$ROOT/.ziyu-runtime/bin/woff2_decompress" | grep -q 'ARM aarch64'
grep -q 'fb9c3379f2605b10f3e8f1d9636664ab5576775c' "$ROOT/scripts/prepare_composite_runtime.sh"
grep -q '533843e3546cd24c8344eaa899c6b0b681c8d222' "$ROOT/scripts/prepare_composite_runtime.sh"
grep -q 'Google WOFF2 与 Brotli' "$ROOT/THIRD_PARTY_NOTICES.md"
grep -q '^                                 Apache License$' "$ROOT/licenses/Apache-2.0.txt"
grep -q 'Miuix 与 AndroidLiquidGlass' "$ROOT/THIRD_PARTY_NOTICES.md"

# 功能回归脚本。
sh "$ROOT/scripts/native_preview_source_test.sh"
sh "$ROOT/scripts/app_bridge_status_test.sh"
sh "$ROOT/scripts/font_active_state_test.sh"
sh "$ROOT/scripts/font_boot_state_test.sh"
sh "$ROOT/scripts/native_zip_import_test.sh"
sh "$ROOT/scripts/font_index_delete_regression_test.sh"
sh "$ROOT/scripts/v2_source_audit.sh"
sh "$ROOT/scripts/customize_reenable_test.sh"
python3 "$ROOT/scripts/device_validation_gate_test.py"
python3 "$ROOT/scripts/sync_update_metadata_test.py"
python3 "$ROOT/scripts/release_branch_cleanup_test.py"
sh "$ROOT/scripts/mount_compat_test.sh"
sh "$ROOT/scripts/self_mount_test.sh"
bash "$ROOT/scripts/mount_backend_orchestration_test.sh"
bash "$ROOT/scripts/mount_nomount_backend_test.sh"
sh "$ROOT/scripts/installer_payload_preserve_test.sh"
sh "$ROOT/scripts/mountinfo_procfs_test.sh"
bash "$ROOT/scripts/hybrid_meta_detection_test.sh"
python3 "$ROOT/scripts/font_route_verify_test.py"
python3 "$ROOT/scripts/font_preload_state_test.py"
python3 "$ROOT/scripts/hybrid_mount_runtime_test.py"
bash "$ROOT/scripts/hybrid_mount_unload_test.sh"
sh "$ROOT/scripts/hyperos_global_mapping_test.sh"
sh "$ROOT/scripts/coloros_consistency_mapping_test.sh"
sh "$ROOT/scripts/module_layout_test.sh"
python3 "$ROOT/scripts/coloros_metrics_batch_test.py"
python3 "$ROOT/scripts/originos_stage_complete_test.py"
FONT_INVENTORY_TEST_FONT=${FONT_INVENTORY_TEST_FONT:-$(find /usr/share/fonts -type f -iname 'DejaVuSans.ttf' -print -quit 2>/dev/null || true)}
[ -s "$FONT_INVENTORY_TEST_FONT" ]
python3 "$ROOT/scripts/font_source_profile_test.py" --font "$FONT_INVENTORY_TEST_FONT"
sh "$ROOT/scripts/font_source_profile_bridge_test.sh" "$FONT_INVENTORY_TEST_FONT"
python3 "$ROOT/scripts/universal_font_plan_test.py"
sh "$ROOT/scripts/universal_font_plan_bridge_test.sh"
python3 "$ROOT/scripts/minimal_xml_router_test.py"
sh "$ROOT/scripts/minimal_xml_router_bridge_test.sh"
python3 "$ROOT/scripts/universal_font_compiler_test.py"
sh "$ROOT/scripts/universal_font_compiler_bridge_test.sh"
python3 "$ROOT/scripts/universal_font_deployment_test.py"
sh "$ROOT/scripts/universal_font_deployment_bridge_test.sh"
sh "$ROOT/scripts/universal_mount_runtime_test.sh"
python3 "$ROOT/scripts/font_inventory_test.py" --font "$FONT_INVENTORY_TEST_FONT"
python3 "$ROOT/scripts/stock_metric_contract_test.py"
python3 "$ROOT/scripts/font_inventory_symlink_test.py"
python3 "$ROOT/scripts/system_font_library_test.py"
python3 "$ROOT/scripts/hyperos_cjk_routing_test.py"
python3 "$ROOT/scripts/google_font_fallback_test.py"
python3 "$ROOT/scripts/google_font_fallback_integration_test.py"
python3 "$ROOT/scripts/google_font_provider_lifecycle_test.py"
python3 "$ROOT/scripts/google_font_refresh_test.py"
python3 "$ROOT/scripts/google_font_provider_journal_test.py"
python3 "$ROOT/scripts/hyperos_theme_font_bridge_test.py"
python3 "$ROOT/scripts/status_provider_hotfix_test.py"
python3 "$ROOT/scripts/font_weight_runtime_test.py"
python3 "$ROOT/scripts/font_instance_svg_test.py"
python3 "$ROOT/scripts/legacy_mix_status_lifecycle_test.py"
python3 "$ROOT/scripts/scanner_refresh_test.py"
sh "$ROOT/scripts/builder_update_policy_test.sh"
python3 "$ROOT/scripts/font_layout_diagnostic_test.py"
python3 "$ROOT/scripts/font_inventory_scan_test.py" --font "$FONT_INVENTORY_TEST_FONT"
python3 "$ROOT/scripts/stock_inventory_scan_wrapper_test.py"
sh "$ROOT/scripts/rom_adapter_inventory_test.sh" "$FONT_INVENTORY_TEST_FONT"
# The per-device engine is the release-critical HyperOS/KernelSU path. These
# were previously only syntax-compiled, allowing composite-outline and stale
# legacy-fallback regressions to pass CI unnoticed.
python3 "$ROOT/scripts/device_font_template_test.py" --font "$FONT_INVENTORY_TEST_FONT"
python3 "$ROOT/scripts/device_font_slot_plan_test.py" --font "$FONT_INVENTORY_TEST_FONT"
python3 "$ROOT/scripts/device_font_slot_build_test.py" --font "$FONT_INVENTORY_TEST_FONT"
python3 "$ROOT/scripts/device_font_payload_build_test.py" --font "$FONT_INVENTORY_TEST_FONT"
python3 "$ROOT/scripts/device_font_payload_overlay_test.py"
python3 "$ROOT/scripts/device_font_payload_verify_test.py"
python3 "$ROOT/scripts/device_font_load_verify_test.py"
sh "$ROOT/scripts/device_font_payload_bridge_test.sh"
sh "$ROOT/scripts/device_font_payload_policy_test.sh"
sh "$ROOT/scripts/device_font_cache_test.sh"
sh "$ROOT/scripts/device_font_payload_runtime_test.sh"
sh "$ROOT/scripts/device_font_transaction_guard_test.sh"
sh "$ROOT/scripts/font_config_variable_weight_test.sh"
python3 "$ROOT/scripts/font_metrics_normalization_test.py"
python3 "$ROOT/scripts/legacy_composite_layout_test.py"
python3 "$ROOT/scripts/font_ligatures_test.py"
python3 "$ROOT/scripts/hyperos_layout_freetype_test.py"
python3 "$ROOT/scripts/font_config_monospace_test.py"
sh "$ROOT/scripts/auto_multiweight_mode_test.sh"
python3 "$ROOT/scripts/legacy_multiweight_worker_test.py"
python3 "$ROOT/scripts/mix_workflow_test.py"
python3 "$ROOT/scripts/small_digit_font_test.py"
python3 "$ROOT/scripts/action_control_test.py"
python3 "$ROOT/scripts/app_controls_bridge_test.py"
python3 "$ROOT/scripts/font_coverage_process_audit_test.py"
python3 "$ROOT/scripts/font_axis_info_test.py"
python3 "$ROOT/scripts/composite_collection_build_test.py"
python3 "$ROOT/scripts/boot_ota_guard_test.py"
python3 "$ROOT/scripts/home_backend_status_test.py"
bash "$ROOT/scripts/font_undo_boot_test.sh"
bash "$ROOT/scripts/physical_payload_manifest_test.sh"
bash "$ROOT/scripts/service_mount_truth_test.sh"
bash "$ROOT/scripts/mount_backend_preferences_test.sh"
python3 "$ROOT/scripts/font_instance_gvar_recovery_test.py"
python3 "$ROOT/scripts/diagnostic_export_test.py"
python3 "$ROOT/scripts/vendor_clock_role_test.py"
python3 "$ROOT/scripts/font_role_shadow_test.py"
python3 "$ROOT/scripts/font_slot_overrides_test.py"
python3 "$ROOT/scripts/current_font_preview_test.py"
python3 "$ROOT/scripts/stock_snapshot_recovery_test.py"
python3 "$ROOT/scripts/diagnostic_capture_test.py"
sh "$ROOT/scripts/background_mix_worker_test.sh"
sh "$ROOT/scripts/mix_finalize_performance_test.sh"
sh "$ROOT/scripts/font_switch_lock_test.sh"
sh "$ROOT/scripts/font_switch_lock_recovery_test.sh"
python3 "$ROOT/scripts/switch_provider_regression_test.py"
sh "$ROOT/scripts/duplicate_function_test.sh"
sh "$ROOT/scripts/device_font_cache_budget_test.sh"
sh "$ROOT/scripts/provider_pid_scan_test.sh"
sh "$ROOT/scripts/font_config_mono_coverage_test.sh"
sh "$ROOT/scripts/font_config_transaction_rollback_test.sh"
sh "$ROOT/scripts/generic_xml_partial_coverage_test.sh"
python3 "$ROOT/scripts/font_config_batch_test.py"
sh "$ROOT/scripts/font_digest_memo_test.sh"
sh "$ROOT/scripts/foreground_quick_xml_test.sh"
sh "$ROOT/scripts/font_switch_performance_test.sh"
sh "$ROOT/scripts/legacy_switch_core_test.sh"
sh "$ROOT/scripts/font_validation_cache_test.sh"
sh "$ROOT/scripts/font_library_ui_layout_test.sh"
sh "$ROOT/scripts/stability_test.sh"
sh "$ROOT/scripts/font_library_cache_test.sh"
sh "$ROOT/scripts/app_installer_test.sh"
sh "$ROOT/scripts/nested_mix_task_handoff_test.sh"
sh "$ROOT/scripts/legacy_mix_34_progress_test.sh"
sh "$ROOT/scripts/legacy_mix_finalize_race_test.sh"
sh "$ROOT/scripts/stock_scan_lock_test.sh"

source_executable "$ROOT/common/python/bin/ziyu-python"
echo 'Ziyu App-only source checks passed.'

# Font refresh/import/mix performance contracts.
grep -q 'native-v3' common/font_manager.sh
grep -q 'manifest-fast' common/font_manager.sh
grep -q 'font-index-v4.json' android-app/app/src/main/java/io/github/xgl34222220/ziyu/FontIndexStore.kt
grep -q 'ZIYU_PREPARE_CACHE' common/legacy_v14_4/v142_weighted_mix.sh

# Stable 1.1.1 one-shot regressions plus v2 legacy migration and weight lifecycle.
PYTHONPATH="$ROOT/common:$ROOT/scripts${PYTHONPATH:+:$PYTHONPATH}" python3 -m unittest -q stable111_repair_test stable111_round2_test release_v2_retirement_test
