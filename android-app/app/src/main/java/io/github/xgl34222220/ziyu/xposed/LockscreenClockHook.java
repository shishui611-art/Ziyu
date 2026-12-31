package io.github.xgl34222220.ziyu.xposed;

import android.content.res.AssetManager;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.graphics.fonts.FontVariationAxis;
import android.os.Build;
import android.os.SystemClock;
import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Intercepts APK-bundled lockscreen/AOD clock fonts inside system UI, launcher,
 * wallpaper, and clock packages explicitly enabled by the user in LSPosed,
 * redirecting them to the active system sans-serif typeface while preserving weight.
 */
@SuppressWarnings("deprecation")
public final class LockscreenClockHook implements IXposedHookLoadPackage {
    private static final String MODULE_PACKAGE = "io.github.shishui611_art.ziyu";
    private static final String PREFS_NAME = "ziyu_app_font_rules";
    private static final String PREF_LOCKSCREEN_CLOCK_ENABLED = "lockscreen_clock_hook_enabled";
    private static final long PREFS_REFRESH_INTERVAL_MS = 1500L;
    private static final int MAX_TYPEFACE_CACHE_SIZE = 64;

    private static final Set<String> TARGET_PACKAGES = new HashSet<>(Arrays.asList(
        // Common / AOSP
        "com.android.systemui",
        "com.android.incallui",
        "com.android.settings",
        "com.android.deskclock",
        "com.android.wallpaper.livepicker",
        // ColorOS / Realme UI / OxygenOS
        "com.android.launcher",
        "com.oplus.wallpapers",
        "com.oplus.aod",
        "com.coloros.alarmclock",
        "com.oplus.pantanal.ums",
        "com.coloros.weather2",
        "com.oplus.battery",
        "com.coloros.assistantscreen",
        "com.coloros.calendar",
        "com.coloros.phonemanager",
        "com.coloros.compass2",
        "com.oplus.games",
        "com.heytap.themestore",
        "com.oplus.themestore",
        "com.oplus.uiengine",
        // HyperOS / MIUI
        "com.miui.home",
        "com.miui.aod",
        "com.android.thememanager",
        "com.miui.weather2",
        "com.miui.securitycenter",
        // OriginOS / vivo / iQOO
        "com.bbk.launcher2",
        "com.vivo.aod",
        "com.android.BBKClock",
        "com.bbk.theme",
        "com.vivo.weather",
        // One UI
        "com.sec.android.app.launcher",
        "com.samsung.android.app.aodservice",
        "com.sec.android.app.clockpackage",
        "com.samsung.android.incallui",
        // Flyme / MagicOS / Pixel
        "com.meizu.flyme.launcher",
        "com.meizu.flyme.aod",
        "com.android.alarmclock",
        "com.hihonor.android.launcher",
        "com.hihonor.aod",
        "com.hihonor.deskclock",
        "com.google.android.apps.nexuslauncher",
        "com.google.android.deskclock",
        "com.google.android.dialer"
    ));

    private static final Pattern SAFE_EXCLUDED_PATTERN = Pattern.compile(
        "(?i)(?:icon|symbol|emoji|material|fontawesome|dingbat|charge|anim|latex|jlm_|math|mono|code)"
    );

    private static final Pattern CLOCK_FONT_PATTERN = Pattern.compile(
        "(?i)(?:"
            + "fonts/(?:tunable|fixed)/"
            + "|opposans[\\d._-]*no"
            + "|opposans4\\.0"
            + "|oppo_?sans_?(?:40)?digit"
            + "|oppodigit\\d*"
            + "|oppobigclock\\d*"
            + "|opposerif"
            + "|oppowendao"
            + "|opposhenqi"
            + "|oppogalada"
            + "|oppomodak"
            + "|nuovoromaserif"
            + "|oplussans[\\d._-]*(?:no|clock|number)"
            + "|oplus_?sans3?_?no"
            + "|oplus_?sans_?number"
            + "|oplus_?number_?font"
            + "|onep_?font_?text"
            + "|syssans-no"
            + "|googlesansflexforoppo"
            + "|red_font_text_"
            + "|neuehaasgrotdispround"
            + "|androidclock"
            + "|osans-solid-digits"
            + "|miclock"
            + "|misans"
            + "|mitype"
            + "|milanpro"
            + "|vivosans"
            + "|vivoclock"
            + "|clock20\\d{2}"
            + "|samsungone"
            + "|samsungsharpsans"
            + "|googlesansclock"
            + "|roboto_?medium_?numbers"
            + "|honorsans"
            + "|hwclock"
            + "|flyme"
            + "|(?:^|[/\\\\_.-])(?:clock|aod|keyguard|digit|number)s?(?:$|[/\\\\_.-])"
            + "|/system/fonts/oplus-serif\\.ttf"
            + "|/system/fonts/androidclock\\.ttf"
            + "|/system/fonts/osans-solid-digits-vf\\.ttf"
            + ")"
    );

    private static final Pattern AOD_ROBOTO_PATTERN = Pattern.compile(
        "(?i)(?:^|[/\\\\])roboto(?:regular|bold)\\.ttf$"
    );

    private static final Pattern NUMERIC_WEIGHT_PATTERN = Pattern.compile(
        "(?:^|[._\\s-])([1-9]00)(?:$|[._\\s-])"
    );

    private static final Pattern WGHT_SETTING_PATTERN = Pattern.compile(
        "(?i)['\"]?wght['\"]?\\s+([0-9]+(?:\\.[0-9]+)?)"
    );

    private static final ThreadLocal<Boolean> IN_HOOK = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private static final Map<Object, BuilderMeta> BUILDER_META =
        Collections.synchronizedMap(new WeakHashMap<>());
    private static final ConcurrentHashMap<Integer, Typeface> TYPEFACE_CACHE =
        new ConcurrentHashMap<>();

    private static volatile String activePackage = "";
    private static volatile XSharedPreferences sharedPrefs;
    private static volatile long lastPrefsCheckMs = 0L;
    private static volatile boolean cachedEnabled = true;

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

    private static boolean isEnabled() {
        long now = SystemClock.elapsedRealtime();
        long last = lastPrefsCheckMs;
        if (last > 0L && now - last < PREFS_REFRESH_INTERVAL_MS) {
            return cachedEnabled;
        }
        lastPrefsCheckMs = now;
        try {
            XSharedPreferences prefs = sharedPrefs;
            if (prefs == null) {
                prefs = new XSharedPreferences(MODULE_PACKAGE, PREFS_NAME);
                sharedPrefs = prefs;
            }
            if (prefs.hasFileChanged()) {
                prefs.reload();
            }
            cachedEnabled = prefs.getBoolean(PREF_LOCKSCREEN_CLOCK_ENABLED, true);
        } catch (Throwable ignored) {
            cachedEnabled = true;
        }
        return cachedEnabled;
    }

    static boolean isLockscreenClockFont(String pkg, String hint) {
        if (hint == null || hint.isEmpty()) return false;
        if (SAFE_EXCLUDED_PATTERN.matcher(hint).find()) return false;
        if (CLOCK_FONT_PATTERN.matcher(hint).find()) return true;
        return "com.oplus.aod".equals(pkg) && AOD_ROBOTO_PATTERN.matcher(hint).find();
    }

    private static int clampWeight(int weight) {
        return Math.max(100, Math.min(900, weight));
    }

    static int inferWeight(String hint) {
        if (hint != null) {
            String lower = hint.toLowerCase(Locale.ROOT);
            Matcher m = NUMERIC_WEIGHT_PATTERN.matcher(lower);
            if (m.find()) {
                try {
                    return clampWeight(Integer.parseInt(m.group(1)));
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
        return 400;
    }

    static boolean inferItalic(String hint) {
        return hint != null && hint.toLowerCase(Locale.ROOT).contains("italic");
    }

    static int parseWghtFromVariationString(String settings) {
        if (settings == null || settings.isEmpty()) return -1;
        Matcher m = WGHT_SETTING_PATTERN.matcher(settings);
        if (!m.find()) return -1;
        try {
            return clampWeight(Math.round(Float.parseFloat(m.group(1))));
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static int parseWghtFromAxes(Object axesArg) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !(axesArg instanceof FontVariationAxis[])) {
            return -1;
        }
        FontVariationAxis[] axes = (FontVariationAxis[]) axesArg;
        for (FontVariationAxis axis : axes) {
            if (axis != null && "wght".equalsIgnoreCase(axis.getTag())) {
                return clampWeight(Math.round(axis.getStyleValue()));
            }
        }
        return -1;
    }

    private static Typeface systemSans(int weight, boolean italic) {
        int clamped = clampWeight(weight);
        int key = (clamped << 1) | (italic ? 1 : 0);
        Typeface cached = TYPEFACE_CACHE.get(key);
        if (cached != null) return cached;
        Boolean prev = IN_HOOK.get();
        IN_HOOK.set(Boolean.TRUE);
        try {
            Typeface built = Typeface.create(Typeface.SANS_SERIF, clamped, italic);
            if (built != null) {
                if (TYPEFACE_CACHE.size() >= MAX_TYPEFACE_CACHE_SIZE) {
                    TYPEFACE_CACHE.clear();
                }
                TYPEFACE_CACHE.put(key, built);
            }
            return built;
        } finally {
            IN_HOOK.set(prev);
        }
    }

    private static void installHooks() {
        XposedBridge.hookAllMethods(Typeface.class, "createFromAsset", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (Boolean.TRUE.equals(IN_HOOK.get()) || param.args == null || param.args.length < 2) return;
                if (!(param.args[1] instanceof String)) return;
                String path = (String) param.args[1];
                if (isLockscreenClockFont(activePackage, path) && isEnabled()) {
                    param.setResult(systemSans(inferWeight(path), inferItalic(path)));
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
                if (!path.isEmpty() && isLockscreenClockFont(activePackage, path) && isEnabled()) {
                    param.setResult(systemSans(inferWeight(path), inferItalic(path)));
                }
            }
        });

        XposedBridge.hookAllMethods(Resources.class, "getFont", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (Boolean.TRUE.equals(IN_HOOK.get()) || param.args == null || param.args.length < 1) return;
                if (!(param.args[0] instanceof Integer) || !(param.thisObject instanceof Resources)) return;
                int resId = (Integer) param.args[0];
                if (resId == 0) return;
                try {
                    String entry = ((Resources) param.thisObject).getResourceEntryName(resId);
                    if (isLockscreenClockFont(activePackage, entry) && isEnabled()) {
                        param.setResult(systemSans(inferWeight(entry), inferItalic(entry)));
                    }
                } catch (Throwable ignored) { }
            }
        });

        Class<?> builder = Typeface.Builder.class;
        XposedBridge.hookAllConstructors(builder, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                if (Boolean.TRUE.equals(IN_HOOK.get()) || param.thisObject == null || param.args == null) return;
                String path = "";
                if (param.args.length == 2 && param.args[0] instanceof AssetManager && param.args[1] instanceof String) {
                    path = (String) param.args[1];
                } else if (param.args.length == 1 && param.args[0] instanceof String) {
                    path = (String) param.args[0];
                } else if (param.args.length == 1 && param.args[0] instanceof File) {
                    path = ((File) param.args[0]).getPath();
                }
                if (!path.isEmpty() && isLockscreenClockFont(activePackage, path)) {
                    BUILDER_META.put(param.thisObject, new BuilderMeta(path, inferWeight(path), inferItalic(path)));
                }
            }
        });

        XposedHelpers.findAndHookMethod(builder, "setWeight", int.class, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                BuilderMeta meta = BUILDER_META.get(param.thisObject);
                if (meta != null && param.args != null && param.args.length > 0 && param.args[0] instanceof Integer) {
                    meta.weight = clampWeight((Integer) param.args[0]);
                }
            }
        });

        XposedHelpers.findAndHookMethod(builder, "setItalic", boolean.class, new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                BuilderMeta meta = BUILDER_META.get(param.thisObject);
                if (meta != null && param.args != null && param.args.length > 0 && param.args[0] instanceof Boolean) {
                    meta.italic = (Boolean) param.args[0];
                }
            }
        });

        XposedBridge.hookAllMethods(builder, "setFontVariationSettings", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                BuilderMeta meta = BUILDER_META.get(param.thisObject);
                if (meta == null || param.args == null || param.args.length < 1 || param.args[0] == null) return;
                int wght = -1;
                if (param.args[0] instanceof String) {
                    wght = parseWghtFromVariationString((String) param.args[0]);
                } else {
                    wght = parseWghtFromAxes(param.args[0]);
                }
                if (wght > 0) {
                    meta.weight = wght;
                }
            }
        });

        XposedHelpers.findAndHookMethod(builder, "build", new XC_MethodHook() {
            @Override
            protected void beforeHookedMethod(MethodHookParam param) {
                if (Boolean.TRUE.equals(IN_HOOK.get())) return;
                BuilderMeta meta = BUILDER_META.get(param.thisObject);
                if (meta != null && isEnabled()) {
                    param.setResult(systemSans(meta.weight, meta.italic));
                }
            }
        });
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam load) {
        if (load == null || load.packageName == null || !TARGET_PACKAGES.contains(load.packageName)) {
            return;
        }
        activePackage = load.packageName;
        try {
            installHooks();
        } catch (Throwable error) {
            XposedBridge.log("Ziyu LockscreenClockHook unavailable: " + error.getClass().getSimpleName());
        }
    }
}
