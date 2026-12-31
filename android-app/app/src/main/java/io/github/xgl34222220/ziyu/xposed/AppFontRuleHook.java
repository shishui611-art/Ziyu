package io.github.xgl34222220.ziyu.xposed;

import android.app.AndroidAppHelper;
import android.app.Application;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.graphics.fonts.FontVariationAxis;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Per-package configurable font interception and optional in-app font call scanner.
 * Only executes inside apps explicitly selected in LSPosed.
 */
@SuppressWarnings("deprecation")
public final class AppFontRuleHook implements IXposedHookLoadPackage {
    private static final String MODULE_PACKAGE = "io.github.shishui611_art.ziyu";
    private static final String PREFS_NAME = "ziyu_app_font_rules";
    private static final int MAX_SCAN_ITEMS = 64;
    private static final Pattern EXCLUDED_ALL = Pattern.compile(
        "(?i)(?:code|mono|symbol|icon|emoji|clock|math|dingbat|fontawesome|material)"
    );
    private static final Pattern EXCLUDED_KEYWORDS = Pattern.compile(
        "(?i)(?:symbol|icon|emoji|fontawesome|material|dingbat)"
    );
    private static final Pattern WGHT_SETTING = Pattern.compile(
        "(?i)['\"]?wght['\"]?\\s+([0-9]+(?:\\.[0-9]+)?)"
    );
    private static final Pattern SYSTEM_GENERIC = Pattern.compile(
        "(?i)^(?:sans-serif(?:-(?:thin|light|medium|black|condensed|smallcaps))?|serif|monospace|default|default-bold)$"
    );
    private static final Pattern NUMERIC_WEIGHT = Pattern.compile(
        "(?:^|[._\\s-])([1-9]00)(?:$|[._\\s-])"
    );
    private static final ThreadLocal<Boolean> IN_HOOK = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final Map<Object, BuilderMeta> BUILDER_META =
        Collections.synchronizedMap(new WeakHashMap<>());
    private static final Set<String> SCANNED = Collections.synchronizedSet(new LinkedHashSet<>());
    private static volatile Handler writer;
    private static volatile boolean writePending = false;
    private static volatile String activePackage = "";
    private static volatile String ruleMode = "off";
    private static volatile boolean scanEnabled = false;
    private static volatile List<String> ruleKeywords = Collections.emptyList();

    private static final class BuilderMeta {
        final String hint;
        int weight;
        boolean italic;

        BuilderMeta(String hint, int weight, boolean italic) {
            this.hint = hint;
            this.weight = weight;
            this.italic = italic;
        }
    }

    private static void loadRule(String pkg) {
        try {
            XSharedPreferences prefs = new XSharedPreferences(MODULE_PACKAGE, PREFS_NAME);
            prefs.reload();
            String raw = prefs.getString("rule_" + pkg, "");
            if (raw == null || raw.isEmpty()) {
                ruleMode = "off";
                scanEnabled = false;
                ruleKeywords = Collections.emptyList();
                return;
            }
            JSONObject obj = new JSONObject(raw);
            String mode = obj.optString("mode", "off");
            if (!"all".equals(mode) && !"keywords".equals(mode)) mode = "off";
            ruleMode = mode;
            scanEnabled = obj.optBoolean("scan", false);
            JSONArray arr = obj.optJSONArray("keywords");
            List<String> keys = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.length() && keys.size() < 40; i++) {
                    String item = arr.optString(i, "").trim().toLowerCase(Locale.ROOT);
                    if (!item.isEmpty()) keys.add(item);
                }
            }
            ruleKeywords = keys;
        } catch (Throwable ignored) {
            ruleMode = "off";
            scanEnabled = false;
            ruleKeywords = Collections.emptyList();
        }
    }

    private static Handler getWriter() {
        Handler h = writer;
        if (h != null) return h;
        Looper main = Looper.getMainLooper();
        if (main == null) return null;
        h = new Handler(main);
        writer = h;
        return h;
    }

    private static void recordScan(String rawHint) {
        if (!scanEnabled || rawHint == null) return;
        String clean = rawHint.trim();
        if (clean.isEmpty() || clean.length() > 160) return;
        if (SYSTEM_GENERIC.matcher(clean).matches()) return;
        synchronized (SCANNED) {
            if (SCANNED.size() >= MAX_SCAN_ITEMS || !SCANNED.add(clean)) return;
        }
        if (writePending) return;
        Handler h = getWriter();
        if (h == null) return;
        writePending = true;
        h.postDelayed(() -> {
            writePending = false;
            flushScanFile();
        }, 1200L);
    }

    private static void flushScanFile() {
        try {
            Application app = AndroidAppHelper.currentApplication();
            if (app == null) return;
            File out = new File(app.getCacheDir(), "ziyu_font_scan.json");
            JSONObject root = new JSONObject();
            root.put("package", activePackage);
            JSONArray items = new JSONArray();
            synchronized (SCANNED) {
                for (String s : SCANNED) items.put(s);
            }
            root.put("items", items);
            byte[] bytes = root.toString().getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream fos = new FileOutputStream(out, false)) {
                fos.write(bytes);
            }
        } catch (Throwable ignored) { }
    }

    private static boolean shouldIntercept(String hint) {
        if ("off".equals(ruleMode) || hint == null || hint.isEmpty()) return false;
        if (SYSTEM_GENERIC.matcher(hint.trim()).matches()) return false;
        if ("all".equals(ruleMode)) {
            return !EXCLUDED_ALL.matcher(hint).find();
        }
        if (EXCLUDED_KEYWORDS.matcher(hint).find()) return false;
        String lower = hint.toLowerCase(Locale.ROOT);
        for (String kw : ruleKeywords) {
            if (lower.contains(kw)) return true;
        }
        return false;
    }

    private static int parseWghtFromSettings(Object arg) {
        if (arg instanceof String) {
            Matcher m = WGHT_SETTING.matcher((String) arg);
            if (m.find()) {
                try {
                    return Math.max(100, Math.min(900, Math.round(Float.parseFloat(m.group(1)))));
                } catch (NumberFormatException ignored) { }
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && arg instanceof FontVariationAxis[]) {
            for (FontVariationAxis axis : (FontVariationAxis[]) arg) {
                if (axis != null && "wght".equalsIgnoreCase(axis.getTag())) {
                    return Math.max(100, Math.min(900, Math.round(axis.getStyleValue())));
                }
            }
        }
        return -1;
    }

    private static int inferWeight(String hint, int style) {
        if (hint != null) {
            String lower = hint.toLowerCase(Locale.ROOT);
            Matcher m = NUMERIC_WEIGHT.matcher(lower);
            if (m.find()) {
                try {
                    int w = Integer.parseInt(m.group(1));
                    if (w >= 100 && w <= 900) return w;
                } catch (NumberFormatException ignored) { }
            }
            if (lower.contains("black") || lower.contains("heavy")) return 900;
            if (lower.contains("extrabold") || lower.contains("extra_bold") || lower.contains("extra-bold")) return 800;
            if (lower.contains("semibold") || lower.contains("semi_bold") || lower.contains("semi-bold")) return 600;
            if (lower.contains("bold")) return 700;
            if (lower.contains("medium")) return 500;
            if (lower.contains("extralight") || lower.contains("extra_light") || lower.contains("extra-light")) return 200;
            if (lower.contains("light")) return 300;
            if (lower.contains("thin") || lower.contains("hairline")) return 100;
        }
        return (style & Typeface.BOLD) != 0 ? 700 : 400;
    }

    private static boolean inferItalic(String hint, int style) {
        if ((style & Typeface.ITALIC) != 0) return true;
        return hint != null && hint.toLowerCase(Locale.ROOT).contains("italic");
    }

    private static Typeface systemSans(int weight, boolean italic) {
        int clamped = Math.max(100, Math.min(900, weight));
        Boolean prev = IN_HOOK.get();
        IN_HOOK.set(Boolean.TRUE);
        try {
            return Typeface.create(Typeface.SANS_SERIF, clamped, italic);
        } finally {
            IN_HOOK.set(prev);
        }
    }

    private static void installHooks() {
        XposedBridge.hookAllMethods(Typeface.class, "create", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (Boolean.TRUE.equals(IN_HOOK.get()) || param.args == null || param.args.length < 2) return;
                if (!(param.args[0] instanceof String)) return;
                String family = (String) param.args[0];
                int style = param.args[1] instanceof Integer ? (Integer) param.args[1] : Typeface.NORMAL;
                recordScan("family:" + family);
                if (shouldIntercept(family)) {
                    param.setResult(systemSans(inferWeight(family, style), inferItalic(family, style)));
                }
            }
        });

        XposedBridge.hookAllMethods(Typeface.class, "createFromAsset", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (Boolean.TRUE.equals(IN_HOOK.get()) || param.args == null || param.args.length < 2) return;
                if (!(param.args[1] instanceof String)) return;
                String path = (String) param.args[1];
                recordScan("asset:" + path);
                if (shouldIntercept(path)) {
                    param.setResult(systemSans(inferWeight(path, 0), inferItalic(path, 0)));
                }
            }
        });

        XposedBridge.hookAllMethods(Typeface.class, "createFromFile", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (Boolean.TRUE.equals(IN_HOOK.get()) || param.args == null || param.args.length < 1) return;
                String path = param.args[0] instanceof File
                    ? ((File) param.args[0]).getPath()
                    : (param.args[0] instanceof String ? (String) param.args[0] : "");
                if (path.isEmpty()) return;
                recordScan("file:" + path);
                if (shouldIntercept(path)) {
                    param.setResult(systemSans(inferWeight(path, 0), inferItalic(path, 0)));
                }
            }
        });

        XposedBridge.hookAllMethods(Resources.class, "getFont", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (Boolean.TRUE.equals(IN_HOOK.get()) || param.args == null || param.args.length < 1) return;
                if (!(param.args[0] instanceof Integer) || !(param.thisObject instanceof Resources)) return;
                int id = (Integer) param.args[0];
                try {
                    String name = ((Resources) param.thisObject).getResourceEntryName(id);
                    recordScan("res:" + name);
                    if (shouldIntercept(name)) {
                        param.setResult(systemSans(inferWeight(name, 0), inferItalic(name, 0)));
                    }
                } catch (Throwable ignored) { }
            }
        });

        try {
            Class<?> builder = Typeface.Builder.class;
            XposedBridge.hookAllConstructors(builder, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args == null) return;
                    String hint = "";
                    if (param.args.length == 2 && param.args[0] instanceof AssetManager && param.args[1] instanceof String) {
                        hint = "asset:" + param.args[1];
                    } else if (param.args.length == 1 && param.args[0] instanceof String) {
                        hint = "file:" + param.args[0];
                    } else if (param.args.length == 1 && param.args[0] instanceof File) {
                        hint = "file:" + ((File) param.args[0]).getPath();
                    }
                    if (!hint.isEmpty()) {
                        recordScan(hint);
                        BUILDER_META.put(param.thisObject, new BuilderMeta(hint, inferWeight(hint, 0), inferItalic(hint, 0)));
                    }
                }
            });
            XposedHelpers.findAndHookMethod(builder, "setWeight", int.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    BuilderMeta meta = BUILDER_META.get(param.thisObject);
                    if (meta != null && param.args.length > 0 && param.args[0] instanceof Integer) {
                        meta.weight = (Integer) param.args[0];
                    }
                }
            });
            XposedHelpers.findAndHookMethod(builder, "setItalic", boolean.class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    BuilderMeta meta = BUILDER_META.get(param.thisObject);
                    if (meta != null && param.args.length > 0 && param.args[0] instanceof Boolean) {
                        meta.italic = (Boolean) param.args[0];
                    }
                }
            });
            XposedBridge.hookAllMethods(builder, "setFontVariationSettings", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    BuilderMeta meta = BUILDER_META.get(param.thisObject);
                    if (meta != null && param.args != null && param.args.length > 0 && param.args[0] != null) {
                        int wght = parseWghtFromSettings(param.args[0]);
                        if (wght > 0) meta.weight = wght;
                    }
                }
            });
            XposedHelpers.findAndHookMethod(builder, "build", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (Boolean.TRUE.equals(IN_HOOK.get())) return;
                    BuilderMeta meta = BUILDER_META.get(param.thisObject);
                    if (meta != null && shouldIntercept(meta.hint)) {
                        param.setResult(systemSans(meta.weight, meta.italic));
                    }
                }
            });
        } catch (Throwable ignored) { }
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam load) {
        if (load == null || load.packageName == null
                || "android".equals(load.packageName)
                || MODULE_PACKAGE.equals(load.packageName)) return;
        activePackage = load.packageName;
        loadRule(activePackage);
        if ("off".equals(ruleMode) && !scanEnabled) return;
        try {
            installHooks();
        } catch (Throwable error) {
            XposedBridge.log("Ziyu AppFontRuleHook unavailable: " + error.getClass().getSimpleName());
        }
    }
}
