package com.amazfit.balance2fix;

import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.SpannableString;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Dual-process Whoscall -> Notify for Amazfit Caller ID Bridge.
 *
 * 1. Inside Whoscall ({@code gogolook.callgogolook2}):
 *    - Hooks Whoscall's NumberDisplayInfo builder ({@code Li5a.a} discovered dynamically from
 *      {@code CallDialogService} / {@code UtilsTelephony$a}) and unobfuscated
 *      {@code gogolook.callgogolook2.gson.NumberInfo} constructors to capture BOTH offline DB
 *      and real-time cloud Caller ID results (name, spam/scam category, warning flag).
 *    - Broadcasts {@link #ACTION_WHOSCALL_CALLER_ID} directly to Notify ({@code com.mc.amazfit1})
 *      and the module UI ({@code com.amazfit.balance2fix}).
 *
 * 2. Inside Notify ({@code com.mc.amazfit1}):
 *    - Receives {@link #ACTION_WHOSCALL_CALLER_ID} into a 10-minute normalized phone cache and
 *      wakes up any waiting incoming-call lookup immediately.
 *    - Hooks Notify's background contact lookup ({@code yf0.f(String, int, CancellationSignal)})
 *      so unknown numbers (not in phonebook) wait briefly (up to 1.6s, aborting immediately on
 *      call cancel/answer) for Whoscall's label and inject it into the watch incoming-call alert.
 *
 * NOTE: Zero references to {@code de.robv.android.xposed.*} or {@code io.github.libxposed.*}.
 */
public final class WhoscallCallerIdBridge {

    private static final String TAG = "Balance2WeatherFix";
    private static final String PREFS_NAME = "balance2_mod_prefs";
    private static final String KEY_WHOSCALL_BRIDGE = "enable_whoscall_bridge";
    public static final String WHOSCALL_PACKAGE = "gogolook.callgogolook2";
    public static final String BLUETOOTH_PACKAGE = "com.android.bluetooth";
    public static final String ACTION_WHOSCALL_CALLER_ID = "com.amazfit.balance2fix.WHOSCALL_CALLER_ID";
    public static final String ACTION_WHOSCALL_PING = "com.amazfit.balance2fix.WHOSCALL_PING";

    private static final long CACHE_TTL_MS = 10L * 60L * 1000L; // 10 minutes
    private static final long LOOKUP_WAIT_TIMEOUT_MS = 1600L;
    private static final long BT_HFP_DEFER_MS = 750L;
    private static final int MAX_WATCH_LABEL_LEN = 32;
    private static final int HFP_CALL_STATE_INCOMING = 4;
    private static final int TELECOM_CALL_STATE_RINGING = 4;
    private static final int TELECOM_PRESENTATION_ALLOWED = 1;

    // Shared feature toggle (synced from NotifyWeatherHook / MainActivity / RemotePreferences)
    private static volatile boolean sEnabled = true;
    private static volatile long sLastPrefCheckMs = 0L;

    // Whoscall-side state
    private static final AtomicBoolean sWhoscallInitialized = new AtomicBoolean(false);
    private static final AtomicBoolean sDisplayBuilderHooked = new AtomicBoolean(false);
    private static volatile Context sWhoscallContext = null;
    private static volatile String sLastSentKey = "";
    private static volatile long sLastSentMs = 0L;

    // Notify-side state
    private static final AtomicBoolean sNotifyHooked = new AtomicBoolean(false);
    private static final AtomicBoolean sNotifyReceiverRegistered = new AtomicBoolean(false);
    private static final Object sWaitLock = new Object();
    private static final Map<String, CallerIdEntry> sCallerCache = new ConcurrentHashMap<>();
    private static volatile CallerIdEntry sLatestEntry = null;

    // Telecom (system_server) state
    private static final AtomicBoolean sTelecomHooked = new AtomicBoolean(false);
    private static final AtomicBoolean sTelecomReceiverRegistered = new AtomicBoolean(false);
    private static volatile Object sTelecomActiveCall = null;
    private static volatile String sTelecomActivePhone = "";
    private static volatile String sTelecomInjectedLabel = "";

    // Bluetooth HFP (com.android.bluetooth) state
    private static final AtomicBoolean sBtHooked = new AtomicBoolean(false);
    private static final AtomicBoolean sBtReceiverRegistered = new AtomicBoolean(false);
    private static final Object sBtLock = new Object();
    private static final ThreadLocal<Boolean> sBtReplayGuard = new ThreadLocal<>();
    private static volatile Handler sBtHandler = null;
    private static volatile PendingHfpRing sBtPendingRing = null;
    private static volatile Runnable sBtTimeoutRunnable = null;
    private static volatile ActiveUnknownRing sBtActiveUnknownRing = null;

    private static final class PendingHfpRing {
        final Object headsetService;
        final Method phoneStateChangedMethod;
        final int numActive;
        final int numHeld;
        final int callState;
        final String address;
        final int type;
        final boolean isVirtualCall;
        final long createdMs;

        PendingHfpRing(Object headsetService, Method phoneStateChangedMethod,
                       int numActive, int numHeld, int callState,
                       String address, int type, boolean isVirtualCall) {
            this.headsetService = headsetService;
            this.phoneStateChangedMethod = phoneStateChangedMethod;
            this.numActive = numActive;
            this.numHeld = numHeld;
            this.callState = callState;
            this.address = address != null ? address : "";
            this.type = type;
            this.isVirtualCall = isVirtualCall;
            this.createdMs = System.currentTimeMillis();
        }
    }

    private static final class ActiveUnknownRing {
        final Object headsetService;
        final Method phoneStateChangedMethod;
        final int numActive;
        final int numHeld;
        final String address;
        final int type;
        final long startMs;
        volatile String injectedLabel;

        ActiveUnknownRing(Object headsetService, Method phoneStateChangedMethod,
                          int numActive, int numHeld, String address, int type, String injectedLabel) {
            this.headsetService = headsetService;
            this.phoneStateChangedMethod = phoneStateChangedMethod;
            this.numActive = numActive;
            this.numHeld = numHeld;
            this.address = address != null ? address : "";
            this.type = type;
            this.startMs = System.currentTimeMillis();
            this.injectedLabel = injectedLabel != null ? injectedLabel : "";
        }
    }

    public static final class CallerIdEntry {
        public final String phone;
        public final String e164;
        public final String label;
        public final String type;
        public final boolean isSpam;
        public final long timestampMs;

        public CallerIdEntry(String phone, String e164, String label, String type, boolean isSpam, long ts) {
            this.phone = phone != null ? phone : "";
            this.e164 = e164 != null ? e164 : "";
            this.label = label != null ? label : "";
            this.type = type != null ? type : "";
            this.isSpam = isSpam;
            this.timestampMs = ts;
        }
    }

    private WhoscallCallerIdBridge() {
    }

    public static void setEnabled(boolean enabled) {
        sEnabled = enabled;
        sLastPrefCheckMs = SystemClock.elapsedRealtime();
    }

    public static boolean isEnabled() {
        long now = SystemClock.elapsedRealtime();
        if (now - sLastPrefCheckMs > 10_000L) {
            sLastPrefCheckMs = now;
            try {
                SharedPreferences prefs = HookBridge.getModulePreferences(PREFS_NAME);
                if (prefs != null) {
                    sEnabled = prefs.getBoolean(KEY_WHOSCALL_BRIDGE, true);
                }
            } catch (Throwable ignored) {
            }
        }
        return sEnabled;
    }

    public static CallerIdEntry getLatestEntry() {
        return sLatestEntry;
    }

    // =========================================================================
    // PART 1: Whoscall Process (gogolook.callgogolook2)
    // =========================================================================

    public static void initForWhoscall(final ClassLoader cl) {
        if (cl == null || !sWhoscallInitialized.compareAndSet(false, true)) return;
        HookBridge.logInfo(TAG, "[WhoscallBridge] Initializing inside " + WHOSCALL_PACKAGE
                + " [" + HookBridge.getApiDescription() + "]");

        hookWhoscallApplicationContext(cl);
        hookWhoscallCallScreeningService(cl);
        hookWhoscallDisplayBuilderDirect(cl);
        hookWhoscallCallDialogService(cl);
        hookWhoscallRowInfoBuilder(cl);
    }

    private static void hookWhoscallApplicationContext(final ClassLoader cl) {
        try {
            Class<?> appCls = HookBridge.findClassIfExists("gogolook.callgogolook2.MyApplication", cl);
            if (appCls == null) appCls = android.app.Application.class;
            HookBridge.findAndHookMethod(appCls, "onCreate", new HookBridge.MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof Context) {
                        Context appCtx = ((Context) param.thisObject).getApplicationContext();
                        if (appCtx != null) {
                            sWhoscallContext = appCtx;
                        }
                    }
                }
            });
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[WhoscallBridge] hookWhoscallApplicationContext failed", t);
        }
    }

    /**
     * Captures ApplicationContext early when Android invokes Whoscall's CallScreeningService.
     */
    private static void hookWhoscallCallScreeningService(final ClassLoader cl) {
        try {
            Class<?> cls = HookBridge.findClassIfExists("gogolook.callgogolook2.phone.WCCallScreeningService", cl);
            if (cls == null) return;
            Class<?> detailsCls = HookBridge.findClassIfExists("android.telecom.Call$Details", cl);
            if (detailsCls == null) return;
            HookBridge.findAndHookMethod(cls, "onScreenCall", detailsCls, new HookBridge.MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof Context) {
                        Context appCtx = ((Context) param.thisObject).getApplicationContext();
                        if (appCtx != null) sWhoscallContext = appCtx;
                    }
                }
            });
            HookBridge.logInfo(TAG, "[WhoscallBridge] Hooked WCCallScreeningService.onScreenCall");
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[WhoscallBridge] hookWhoscallCallScreeningService failed", t);
        }
    }

    /**
     * Unobfuscated Anchor #1: {@code gogolook.callgogolook2.gson.RowInfo$Builder.c() -> RowInfo}.
     * Fallback hook for all RowInfo creations (also extracts raw NumberInfo inside RowInfo).
     */
    private static void hookWhoscallRowInfoBuilder(final ClassLoader cl) {
        try {
            Class<?> builderCls = HookBridge.findClassIfExists("gogolook.callgogolook2.gson.RowInfo$Builder", cl);
            Class<?> rowInfoCls = HookBridge.findClassIfExists("gogolook.callgogolook2.gson.RowInfo", cl);
            if (builderCls == null || rowInfoCls == null) return;
            for (Method m : builderCls.getDeclaredMethods()) {
                if (m.getParameterTypes().length == 0 && m.getReturnType() == rowInfoCls) {
                    HookBridge.hookMethod(m, new HookBridge.MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                Object row = param.getResult();
                                if (row != null) {
                                    extractAndBroadcastFromRowInfo(row);
                                }
                            } catch (Throwable t) {
                                HookBridge.logError(TAG, "[WhoscallBridge] RowInfo$Builder hook error", t);
                            }
                        }
                    });
                    HookBridge.logInfo(TAG, "[WhoscallBridge] Hooked RowInfo$Builder." + m.getName() + "()");
                    break;
                }
            }
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[WhoscallBridge] hookWhoscallRowInfoBuilder failed", t);
        }
    }

    private static void extractAndBroadcastFromRowInfo(Object row) {
        String phone = getStringFieldSafe(row, "mNumber");
        String e164 = getStringFieldSafe(row, "mE164");
        String contactName = getStringFieldSafe(row, "mContactName");
        if (!contactName.isEmpty()) return; // Real contact, skip

        String primaryName = "";
        String primaryType = "";
        boolean primaryRed = false;
        Object primary = getFieldSafe(row, "mPrimary");
        if (primary != null) {
            primaryName = getStringFieldSafe(primary, "name");
            primaryRed = getBooleanFieldSafe(primary, "isRed");
            Object pt = getFieldSafe(primary, "type");
            if (pt instanceof Enum<?>) primaryType = ((Enum<?>) pt).name();
        }
        if ("CONTACT".equals(primaryType) || "ERROR".equals(primaryType)) return;

        String secondaryName = "";
        boolean secondaryRed = false;
        Object secondary = getFieldSafe(row, "mSecondary");
        if (secondary != null) {
            secondaryName = getStringFieldSafe(secondary, "name");
            secondaryRed = getBooleanFieldSafe(secondary, "isRed");
        }

        boolean isSpam = primaryRed || secondaryRed || "MYSPAM".equals(primaryType);
        String formatted = formatWatchCallerLabel(primaryName, secondaryName, primaryType, isSpam, phone, e164);
        if (formatted.isEmpty()) return;

        sendCallerIdBroadcast(phone, e164, formatted, primaryName, secondaryName, primaryType, isSpam, "row_info");
    }

    private static Object getFieldSafe(Object obj, String fieldName) {
        if (obj == null) return null;
        try {
            Field f = obj.getClass().getDeclaredField(fieldName);
            f.setAccessible(true);
            return f.get(obj);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String getStringFieldSafe(Object obj, String fieldName) {
        Object v = getFieldSafe(obj, fieldName);
        return (v instanceof String) ? ((String) v).trim() : "";
    }

    private static boolean getBooleanFieldSafe(Object obj, String fieldName) {
        Object v = getFieldSafe(obj, fieldName);
        return (v instanceof Boolean) && (Boolean) v;
    }

    /**
     * Direct hook for Whoscall v8.49's NumberDisplayInfo builder ({@code i5a.a(m5a, w1e, UtilsTelephony$a, boolean)}),
     * verified strictly by parameter signature so it safely no-ops if renamed in future versions.
     */
    private static void hookWhoscallDisplayBuilderDirect(final ClassLoader cl) {
        try {
            Class<?> telEnumCls = HookBridge.findClassIfExists("gogolook.callgogolook2.util.UtilsTelephony$a", cl);
            if (telEnumCls == null) return;
            Class<?> i5aCls = HookBridge.findClassIfExists("i5a", cl);
            if (i5aCls != null) {
                tryHookDisplayBuilderClass(i5aCls, telEnumCls);
            }
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[WhoscallBridge] hookWhoscallDisplayBuilderDirect failed", t);
        }
    }

    /**
     * Unobfuscated Anchor #2: {@code CallDialogService.onStartCommand}.
     * Dynamically walks the live CallDialog controller object graph to discover & hook the
     * NumberDisplayInfo builder even if future Whoscall updates rename {@code i5a}/{@code g5a}.
     */
    private static void hookWhoscallCallDialogService(final ClassLoader cl) {
        try {
            Class<?> svcCls = HookBridge.findClassIfExists("gogolook.callgogolook2.phone.call.dialog.CallDialogService", cl);
            if (svcCls == null) return;
            final Class<?> telEnumCls = HookBridge.findClassIfExists("gogolook.callgogolook2.util.UtilsTelephony$a", cl);
            HookBridge.findAndHookMethod(svcCls, "onStartCommand", Intent.class, int.class, int.class,
                    new HookBridge.MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                if (param.thisObject instanceof Context) {
                                    Context appCtx = ((Context) param.thisObject).getApplicationContext();
                                    if (appCtx != null) sWhoscallContext = appCtx;
                                }
                                if (!sDisplayBuilderHooked.get() && telEnumCls != null && param.thisObject != null) {
                                    discoverAndHookDisplayBuilderFromService(param.thisObject, telEnumCls);
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
            HookBridge.logInfo(TAG, "[WhoscallBridge] Hooked CallDialogService.onStartCommand");
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[WhoscallBridge] hookWhoscallCallDialogService failed", t);
        }
    }

    private static void discoverAndHookDisplayBuilderFromService(Object service, Class<?> telEnumCls) {
        // Walk up to depth 3: CallDialogService -> ne1 -> ln1 -> ux1 (extends i5a)
        List<Object> frontier = new ArrayList<>();
        frontier.add(service);
        for (int depth = 0; depth < 3 && !sDisplayBuilderHooked.get(); depth++) {
            List<Object> next = new ArrayList<>();
            for (Object cur : frontier) {
                if (cur == null) continue;
                Class<?> c = cur.getClass();
                while (c != null && c != Object.class) {
                    if (tryHookDisplayBuilderClass(c, telEnumCls)) return;
                    for (Field f : c.getDeclaredFields()) {
                        if (Modifier.isStatic(f.getModifiers())) continue;
                        Class<?> ft = f.getType();
                        if (ft.isPrimitive() || ft == String.class || ft.getName().startsWith("android.")
                                || ft.getName().startsWith("java.")) continue;
                        try {
                            f.setAccessible(true);
                            Object child = f.get(cur);
                            if (child != null) next.add(child);
                        } catch (Throwable ignored) {
                        }
                    }
                    c = c.getSuperclass();
                }
            }
            frontier = next;
        }
    }

    private static boolean tryHookDisplayBuilderClass(Class<?> cls, Class<?> telEnumCls) {
        if (cls == null || telEnumCls == null) return false;
        Class<?> c = cls;
        while (c != null && c != Object.class) {
            for (Method m : c.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 4 && p[2] == telEnumCls && p[3] == boolean.class) {
                    Class<?> ret = m.getReturnType();
                    if (ret != void.class && !ret.isPrimitive() && hasSpannableField(ret)) {
                        if (!sDisplayBuilderHooked.compareAndSet(false, true)) return true;
                        HookBridge.hookMethod(m, new HookBridge.MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam param) {
                                try {
                                    Object displayInfo = param.getResult();
                                    Object rawM5a = (param.args != null && param.args.length >= 1) ? param.args[0] : null;
                                    boolean isIncoming = (param.args != null && param.args.length >= 4 && param.args[3] instanceof Boolean)
                                            ? (Boolean) param.args[3]
                                            : true;
                                    if (!isIncoming) return;
                                    extractAndBroadcastFromDisplayInfo(displayInfo, rawM5a);
                                } catch (Throwable t) {
                                    HookBridge.logError(TAG, "[WhoscallBridge] DisplayBuilder hook error", t);
                                }
                            }
                        });
                        HookBridge.logInfo(TAG, "[WhoscallBridge] Dynamically hooked NumberDisplayInfo builder: "
                                + c.getName() + "." + m.getName() + "(...) -> " + ret.getName());
                        return true;
                    }
                }
            }
            c = c.getSuperclass();
        }
        return false;
    }

    private static boolean hasSpannableField(Class<?> cls) {
        for (Field f : cls.getDeclaredFields()) {
            if (f.getType() == SpannableString.class || CharSequence.class.isAssignableFrom(f.getType())) {
                return true;
            }
        }
        return false;
    }

    private static void extractAndBroadcastFromDisplayInfo(Object displayInfo, Object rawM5a) {
        if (displayInfo == null) return;
        String phone = "";
        String e164 = "";
        String rawName = "";
        String rawSpam = "";

        if (rawM5a != null) {
            String[] nums = extractPhonePairFromM5a(rawM5a);
            phone = nums[0];
            e164 = nums[1];
            String[] parsed = parseM5aToString(rawM5a.toString());
            rawName = parsed[0];
            rawSpam = parsed[1];
        }

        String typeName = "";
        List<String> spanTexts = new ArrayList<>();

        Class<?> walkCls = displayInfo.getClass();
        while (walkCls != null && walkCls != Object.class) {
            for (Field f : walkCls.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                    Object val = f.get(displayInfo);
                    if (val == null) continue;
                    if (val instanceof Enum<?>) {
                        String en = ((Enum<?>) val).name();
                        if (typeName.isEmpty() && isKnownDisplayType(en)) {
                            typeName = en;
                        }
                    } else if (val instanceof SpannableString) {
                        String s = val.toString().trim();
                        if (!s.isEmpty() && !spanTexts.contains(s)) {
                            spanTexts.add(s);
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
            walkCls = walkCls.getSuperclass();
        }

        // Skip phonebook contacts / empty / private numbers (let native contacts handle real contacts)
        if ("CONTACT".equals(typeName) || "NO_NAME".equals(typeName) || "PRIVATE_NUMBER".equals(typeName)) {
            return;
        }

        boolean isSpamEnum = "SCAM".equals(typeName)
                || "SPOOF".equals(typeName)
                || "UNWANTED".equals(typeName)
                || "MYSPAM".equals(typeName)
                || "THIRD_PARTY_VERIFIED_SPAM".equals(typeName);
        boolean isBenignEnum = "MASSES".equals(typeName)
                || "WHOSCALL_NUMBER".equals(typeName)
                || "MYTAG".equals(typeName);
        boolean isSpam = isSpamEnum || (!rawSpam.isEmpty() && !isBenignEnum);

        // Pick best primary display name: prefer rawName if clean, otherwise first meaningful SpannableString
        String bestName = rawName;
        if (bestName.isEmpty() || isMostlyPhoneNumber(bestName, phone, e164)) {
            for (String s : spanTexts) {
                if (!isMostlyPhoneNumber(s, phone, e164) && !isGenericPlaceholder(s)) {
                    bestName = s;
                    break;
                }
            }
        }

        // Only include a secondary spam/category tag for actual spam/scam numbers (keep benign business names clean & concise)
        String bestSpam = isSpam ? rawSpam : "";
        if (isSpam && bestSpam.isEmpty()) {
            for (String s : spanTexts) {
                if (!s.equals(bestName) && !isMostlyPhoneNumber(s, phone, e164) && !isGenericPlaceholder(s)) {
                    bestSpam = s;
                    break;
                }
            }
        }

        String formatted = formatWatchCallerLabel(bestName, bestSpam, typeName, isSpam, phone, e164);
        if (formatted.isEmpty()) return;

        sendCallerIdBroadcast(phone, e164, formatted, bestName, bestSpam, typeName, isSpam, "display_info");
    }

    private static void extractAndBroadcastFromRawNumberInfo(Object m5a) {
        if (m5a == null) return;
        String[] nums = extractPhonePairFromM5a(m5a);
        String phone = nums[0];
        String e164 = nums[1];
        if (phone.isEmpty() && e164.isEmpty()) return;

        String[] parsed = parseM5aToString(m5a.toString());
        String name = parsed[0];
        String spam = parsed[1];
        boolean isSpam = !spam.isEmpty();

        String formatted = formatWatchCallerLabel(name, spam, "", isSpam, phone, e164);
        if (formatted.isEmpty()) return;

        sendCallerIdBroadcast(phone, e164, formatted, name, spam, "", isSpam, "number_info");
    }

    private static String[] extractPhonePairFromM5a(Object m5a) {
        String phone = "";
        String e164 = "";
        try {
            Field fa = m5a.getClass().getDeclaredField("a");
            fa.setAccessible(true);
            Object va = fa.get(m5a);
            if (va instanceof String) phone = ((String) va).trim();
        } catch (Throwable ignored) {
        }
        try {
            Field fb = m5a.getClass().getDeclaredField("b");
            fb.setAccessible(true);
            Object vb = fb.get(m5a);
            if (vb instanceof String) e164 = ((String) vb).trim();
        } catch (Throwable ignored) {
        }
        if (phone.isEmpty() && e164.isEmpty()) {
            // Fallback: scan String fields for phone-like values
            for (Field f : m5a.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType() != String.class) continue;
                try {
                    f.setAccessible(true);
                    String s = (String) f.get(m5a);
                    if (s == null) continue;
                    String d = digitsOnly(s);
                    if (d.length() >= 7 && d.length() <= 16) {
                        if (s.startsWith("+")) {
                            if (e164.isEmpty()) e164 = s.trim();
                        } else if (phone.isEmpty()) {
                            phone = s.trim();
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return new String[]{phone, e164};
    }

    /**
     * Parses Whoscall's {@code Lm5a.toString()} format: {@code "NumberInfo: name=<NAME>, spam=<SPAM>"}.
     */
    private static String[] parseM5aToString(String str) {
        String name = "";
        String spam = "";
        if (str != null && str.contains("name=")) {
            int nIdx = str.indexOf("name=");
            int sIdx = str.indexOf(", spam=", nIdx);
            if (nIdx >= 0 && sIdx > nIdx) {
                name = cleanNullString(str.substring(nIdx + 5, sIdx));
                spam = cleanNullString(str.substring(sIdx + 7));
            } else if (nIdx >= 0) {
                name = cleanNullString(str.substring(nIdx + 5));
            }
        }
        return new String[]{name, spam};
    }

    private static String cleanNullString(String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        if (t.isEmpty() || "null".equalsIgnoreCase(t) || "none".equalsIgnoreCase(t)) return "";
        return t;
    }

    private static boolean isKnownDisplayType(String enumName) {
        return "PRIVATE_NUMBER".equals(enumName)
                || "SPOOF".equals(enumName)
                || "WHOSCALL_NUMBER".equals(enumName)
                || "THIRD_PARTY_VERIFIED_SPAM".equals(enumName)
                || "CONTACT".equals(enumName)
                || "MYTAG".equals(enumName)
                || "MASSES".equals(enumName)
                || "MYSPAM".equals(enumName)
                || "SCAM".equals(enumName)
                || "UNWANTED".equals(enumName)
                || "NO_NAME".equals(enumName);
    }

    private static boolean isGenericPlaceholder(String s) {
        if (s == null) return true;
        String low = s.trim().toLowerCase(Locale.ROOT);
        return low.isEmpty()
                || low.equals("unknown")
                || low.equals("searching...")
                || low.equals("搜尋中...")
                || low.equals("辨識中...")
                || low.equals("未知號碼")
                || low.equals("whoscall");
    }

    private static boolean isMostlyPhoneNumber(String candidate, String phone, String e164) {
        if (candidate == null || candidate.trim().isEmpty()) return true;
        String t = candidate.trim();
        if (t.equals(phone) || t.equals(e164)) return true;
        String candDigits = digitsOnly(t);
        if (candDigits.length() >= 7) {
            String pDigits = digitsOnly(phone);
            String eDigits = digitsOnly(e164);
            if (!pDigits.isEmpty() && (candDigits.equals(pDigits) || pDigits.endsWith(candDigits) || candDigits.endsWith(pDigits))) {
                // Only consider it "just the phone number" if there are almost no non-digit letters
                String letters = t.replaceAll("[0-9+\\-()\\s]", "");
                if (letters.isEmpty()) return true;
            }
            if (!eDigits.isEmpty() && (candDigits.equals(eDigits) || eDigits.endsWith(candDigits) || candDigits.endsWith(eDigits))) {
                String letters = t.replaceAll("[0-9+\\-()\\s]", "");
                if (letters.isEmpty()) return true;
            }
        }
        return false;
    }

    private static String localizeSpamCategory(String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        if (t.isEmpty()) return "";
        String up = t.toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        if (up.equals("TELMARKETING") || up.equals("TELEMARKETING") || up.equals("SALES") || up.equals("MARKETING")) return "推銷";
        if (up.equals("SCAM") || up.equals("FRAUD") || up.equals("PHISHING")) return "詐騙";
        if (up.equals("HARASSMENT") || up.equals("NUISANCE") || up.equals("UNWANTED") || up.equals("SPAM")) return "騷擾";
        if (up.equals("ONE_RING") || up.equals("ONERING") || up.equals("WANGIRI")) return "一接就掛";
        if (up.equals("ROBOCALL") || up.equals("AUTOCALL")) return "語音推銷";
        if (up.equals("LOAN") || up.equals("FINANCE")) return "貸款推銷";
        if (up.equals("INSURANCE")) return "保險推銷";
        if (up.equals("DEBT") || up.equals("COLLECTION")) return "催收";
        if (up.equals("AD") || up.equals("ADVERTISEMENT") || up.equals("PROMOTION")) return "廣告";
        if (up.equals("PRANK")) return "惡作劇";
        if (up.equals("SURVEY")) return "市調";
        if (up.equals("SPOOF")) return "變造號碼";
        return t;
    }

    public static String formatWatchCallerLabel(
            String name, String spam, String typeName, boolean isSpam, String phone, String e164) {
        String cleanName = (name != null && !isMostlyPhoneNumber(name, phone, e164) && !isGenericPlaceholder(name))
                ? name.trim() : "";
        String rawSpam = (spam != null && !isMostlyPhoneNumber(spam, phone, e164) && !isGenericPlaceholder(spam))
                ? spam.trim() : "";
        String cleanSpam = localizeSpamCategory(rawSpam);

        if (cleanName.isEmpty() && cleanSpam.isEmpty()) {
            if ("SCAM".equals(typeName) || "SPOOF".equals(typeName)) {
                return "⚠️ 疑似詐騙電話";
            }
            if ("UNWANTED".equals(typeName) || "MYSPAM".equals(typeName) || "THIRD_PARTY_VERIFIED_SPAM".equals(typeName)) {
                return "⚠️ 疑似騷擾/推銷";
            }
            return "";
        }

        StringBuilder sb = new StringBuilder();
        boolean danger = "SCAM".equals(typeName) || "SPOOF".equals(typeName);
        if (danger) {
            sb.append("⚠️ ");
            if (!cleanName.contains("詐騙") && !cleanSpam.contains("詐騙")) {
                sb.append("詐騙 ");
            }
        } else if (isSpam) {
            sb.append("⚠️ ");
        }

        if (!cleanName.isEmpty()) {
            sb.append(cleanName);
            if (!cleanSpam.isEmpty() && !cleanName.contains(cleanSpam) && !cleanSpam.contains(cleanName)) {
                sb.append(" (").append(cleanSpam).append(")");
            }
        } else {
            sb.append(cleanSpam);
        }

        String res = sb.toString().trim();
        if (res.length() > MAX_WATCH_LABEL_LEN) {
            res = res.substring(0, MAX_WATCH_LABEL_LEN - 1) + "…";
        }
        return res;
    }

    private static void sendCallerIdBroadcast(
            String phone, String e164, String label, String name, String spam,
            String typeName, boolean isSpam, String source) {
        String key = normalizeLookupKey(phone, e164) + "|" + label;
        long now = System.currentTimeMillis();
        if (key.equals(sLastSentKey) && (now - sLastSentMs) < 3000L) {
            return;
        }
        sLastSentKey = key;
        sLastSentMs = now;

        Context ctx = resolveWhoscallContext();
        if (ctx == null) {
            HookBridge.logInfo(TAG, "[WhoscallBridge] Context null; cannot broadcast label='" + label + "'");
            return;
        }

        String[] targets = new String[]{
                "android",
                BLUETOOTH_PACKAGE,
                NotifyWeatherHook.TARGET_PACKAGE,
                "com.amazfit.balance2fix"
        };
        for (String pkg : targets) {
            try {
                Intent i = new Intent(ACTION_WHOSCALL_CALLER_ID);
                i.setPackage(pkg);
                i.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
                i.putExtra("phone", phone);
                i.putExtra("e164", e164);
                i.putExtra("label", label);
                i.putExtra("name", name);
                i.putExtra("spam", spam);
                i.putExtra("type", typeName);
                i.putExtra("is_spam", isSpam);
                i.putExtra("source", source);
                i.putExtra("ts", now);
                ctx.sendBroadcast(i);
            } catch (Throwable ignored) {
            }
        }
        HookBridge.logInfo(TAG, "[WhoscallBridge] TX (" + source + ") phone=" + phone
                + " e164=" + e164 + " type=" + typeName + " -> '" + label + "'");
    }

    private static Context resolveWhoscallContext() {
        if (sWhoscallContext != null) return sWhoscallContext;
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method m = at.getDeclaredMethod("currentApplication");
            Object app = m.invoke(null);
            if (app instanceof Context) {
                sWhoscallContext = ((Context) app).getApplicationContext();
                return sWhoscallContext;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    // =========================================================================
    // PART 2: Notify Process (com.mc.amazfit1)
    // =========================================================================

    public static void registerNotifyReceiver(final Context ctx) {
        if (ctx == null || !sNotifyReceiverRegistered.compareAndSet(false, true)) return;
        try {
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (intent == null || !ACTION_WHOSCALL_CALLER_ID.equals(intent.getAction())) return;
                    String phone = intent.getStringExtra("phone");
                    String e164 = intent.getStringExtra("e164");
                    String label = intent.getStringExtra("label");
                    String type = intent.getStringExtra("type");
                    boolean isSpam = intent.getBooleanExtra("is_spam", false);
                    long ts = intent.getLongExtra("ts", System.currentTimeMillis());

                    if (label == null || label.trim().isEmpty()) return;
                    CallerIdEntry entry = new CallerIdEntry(phone, e164, label.trim(), type, isSpam, ts);
                    putCallerEntry(entry);

                    HookBridge.logInfo(TAG, "[WhoscallBridge] RX in Notify: phone=" + entry.phone
                            + " e164=" + entry.e164 + " -> '" + entry.label + "'");
                    synchronized (sWaitLock) {
                        sWaitLock.notifyAll();
                    }
                }
            };
            IntentFilter filter = new IntentFilter(ACTION_WHOSCALL_CALLER_ID);
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                ctx.registerReceiver(receiver, filter);
            }
            HookBridge.logInfo(TAG, "[WhoscallBridge] Registered Notify receiver for Whoscall Caller ID");
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[WhoscallBridge] registerNotifyReceiver failed", t);
            sNotifyReceiverRegistered.set(false);
        }
    }

    public static void initForNotify(final ClassLoader cl) {
        initForNotify(cl, null);
    }

    public static void initForNotify(final ClassLoader cl, final String resolvedHelperClass) {
        if (cl == null || !sNotifyHooked.compareAndSet(false, true)) return;
        try {
            Method lookupMethod = findNotifyCallerLookupMethod(cl, resolvedHelperClass);
            if (lookupMethod == null) {
                HookBridge.logInfo(TAG, "[WhoscallBridge] Notify caller lookup method not found (hint=" + resolvedHelperClass + ")");
                sNotifyHooked.set(false);
                return;
            }
            final Class<?> callerInfoCls = lookupMethod.getReturnType();
            final Constructor<?> callerInfoCtor = findCallerInfoConstructor(callerInfoCls, lookupMethod.getDeclaringClass());
            if (callerInfoCtor == null) {
                HookBridge.logInfo(TAG, "[WhoscallBridge] CallerInfo ctor not found on " + callerInfoCls.getName());
                sNotifyHooked.set(false);
                return;
            }
            callerInfoCtor.setAccessible(true);

            HookBridge.hookMethod(lookupMethod, new HookBridge.MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!isEnabled()) return;
                    // Never override real phonebook contacts
                    if (param.getResult() != null) return;
                    if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof String)) return;

                    String phone = (String) param.args[0];
                    if (phone == null || phone.trim().isEmpty()) return;
                    CancellationSignal signal = (param.args.length >= 3 && param.args[2] instanceof CancellationSignal)
                            ? (CancellationSignal) param.args[2] : null;

                    CallerIdEntry hit = waitForCallerId(phone, signal, LOOKUP_WAIT_TIMEOUT_MS);
                    if (hit == null || hit.label.isEmpty()) return;

                    try {
                        Object syntheticInfo = callerInfoCtor.newInstance(param.thisObject, "", hit.label, Boolean.FALSE);
                        param.setResult(syntheticInfo);
                        HookBridge.logInfo(TAG, "[WhoscallBridge] Injected Whoscall Caller ID for " + phone
                                + " -> '" + hit.label + "'");
                    } catch (Throwable t) {
                        HookBridge.logError(TAG, "[WhoscallBridge] Failed to construct CallerInfo", t);
                    }
                }
            });
            HookBridge.logInfo(TAG, "[WhoscallBridge] Hooked Notify caller lookup: "
                    + lookupMethod.getDeclaringClass().getName() + "." + lookupMethod.getName()
                    + "(String, int, CancellationSignal) -> " + callerInfoCls.getName());
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[WhoscallBridge] initForNotify failed", t);
            sNotifyHooked.set(false);
        }
    }

    private static Method findNotifyCallerLookupMethod(ClassLoader cl, String resolvedHelperClass) {
        // Prioritize NotifyAutoResolver's voipNotifyHelperClass (po0 in v24.1.2, zf0/yf0 in v24.1.1/v24.0.3)
        List<String> candidates = new ArrayList<>();
        if (resolvedHelperClass != null && !resolvedHelperClass.trim().isEmpty()) {
            candidates.add(resolvedHelperClass.trim());
        }
        for (String fallback : new String[]{"po0", "yf0", "zf0", "xf0", "wf0", "vf0", "ag0", "bg0"}) {
            if (!candidates.contains(fallback)) candidates.add(fallback);
        }
        for (String name : candidates) {
            Class<?> cls = HookBridge.findClassIfExists(name, cl);
            if (cls == null) continue;
            for (Method m : cls.getDeclaredMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 3 && p[0] == String.class && p[1] == int.class && p[2] == CancellationSignal.class) {
                    Class<?> ret = m.getReturnType();
                    if (ret != void.class && !ret.isPrimitive() && findCallerInfoConstructor(ret, cls) != null) {
                        return m;
                    }
                }
            }
        }
        return null;
    }

    private static Constructor<?> findCallerInfoConstructor(Class<?> callerInfoCls, Class<?> outerCls) {
        if (callerInfoCls == null || outerCls == null) return null;
        try {
            return callerInfoCls.getDeclaredConstructor(outerCls, String.class, String.class, boolean.class);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void putCallerEntry(CallerIdEntry entry) {
        sLatestEntry = entry;
        long now = System.currentTimeMillis();
        // Prune stale entries lightly
        if (sCallerCache.size() > 64) {
            for (Map.Entry<String, CallerIdEntry> e : sCallerCache.entrySet()) {
                if (now - e.getValue().timestampMs > CACHE_TTL_MS) {
                    sCallerCache.remove(e.getKey());
                }
            }
        }
        for (String key : buildMatchKeys(entry.phone, entry.e164)) {
            CallerIdEntry prev = sCallerCache.get(key);
            // Prefer display_info (with spam/scam enum) over raw number_info if within 5s
            if (prev != null && (entry.timestampMs - prev.timestampMs) < 5000L
                    && !prev.type.isEmpty() && entry.type.isEmpty()
                    && prev.label.length() >= entry.label.length()) {
                continue;
            }
            sCallerCache.put(key, entry);
        }
    }

    private static CallerIdEntry lookupCachedCaller(String phone, long now) {
        for (String key : buildMatchKeys(phone, "")) {
            CallerIdEntry e = sCallerCache.get(key);
            if (e != null && (now - e.timestampMs) <= CACHE_TTL_MS) {
                return e;
            }
        }
        return null;
    }

    private static CallerIdEntry waitForCallerId(String phone, CancellationSignal signal, long timeoutMs) {
        long now = System.currentTimeMillis();
        CallerIdEntry hit = lookupCachedCaller(phone, now);
        if (hit != null) return hit;

        long deadline = now + timeoutMs;
        synchronized (sWaitLock) {
            while (System.currentTimeMillis() < deadline) {
                if (signal != null && signal.isCanceled()) {
                    return null;
                }
                hit = lookupCachedCaller(phone, System.currentTimeMillis());
                if (hit != null) return hit;

                long rem = deadline - System.currentTimeMillis();
                if (rem <= 0L) break;
                try {
                    sWaitLock.wait(Math.min(60L, rem));
                } catch (InterruptedException ignored) {
                    break;
                }
            }
        }
        hit = lookupCachedCaller(phone, System.currentTimeMillis());
        if (hit != null) return hit;

        // Soft fallback: if Whoscall just broadcast a result within the last 3.5s for a fresh call
        // whose formatting differed unexpectedly (e.g. short code / international prefix), use it if digits overlap
        CallerIdEntry latest = sLatestEntry;
        if (latest != null && (System.currentTimeMillis() - latest.timestampMs) <= 3500L) {
            String reqDigits = digitsOnly(phone);
            String latDigits = digitsOnly(!latest.phone.isEmpty() ? latest.phone : latest.e164);
            if (reqDigits.length() >= 6 && latDigits.length() >= 6) {
                String rTail = reqDigits.substring(Math.max(0, reqDigits.length() - 6));
                String lTail = latDigits.substring(Math.max(0, latDigits.length() - 6));
                if (rTail.equals(lTail)) {
                    return latest;
                }
            }
        }
        return null;
    }

    private static List<String> buildMatchKeys(String phone, String e164) {
        List<String> keys = new ArrayList<>(6);
        addDigitsKeys(keys, phone);
        addDigitsKeys(keys, e164);
        return keys;
    }

    private static void addDigitsKeys(List<String> out, String raw) {
        String d = digitsOnly(raw);
        if (d.isEmpty()) return;
        if (!out.contains(d)) out.add(d);
        // Taiwan / international normalization: last 9 digits (09xxxxxxxx -> 9xxxxxxxx) & last 8 digits
        if (d.length() >= 9) {
            String t9 = "t9:" + d.substring(d.length() - 9);
            if (!out.contains(t9)) out.add(t9);
        }
        if (d.length() >= 8) {
            String t8 = "t8:" + d.substring(d.length() - 8);
            if (!out.contains(t8)) out.add(t8);
        }
    }

    private static String normalizeLookupKey(String phone, String e164) {
        String d = digitsOnly(e164);
        if (d.isEmpty()) d = digitsOnly(phone);
        if (d.length() >= 9) return d.substring(d.length() - 9);
        return d;
    }

    private static String digitsOnly(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') sb.append(c);
        }
        return sb.toString();
    }

    private static boolean isLikelyCellularPhoneNumber(String raw) {
        if (raw == null) return false;
        String t = raw.trim();
        if (t.isEmpty()) return false;
        // Reject SIP URIs / VoIP handles containing any alphabetic characters or '@'
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '@') {
                return false;
            }
        }
        String d = digitsOnly(t);
        if (d.length() < 7 || d.length() > 15) return false;
        // Reject dummy VoIP placeholders such as "00000000" or "10000000"
        if (d.equals("10000000") || d.equals("100000000") || d.equals("1000000000")) return false;
        char first = d.charAt(0);
        boolean allSame = true;
        for (int i = 1; i < d.length(); i++) {
            if (d.charAt(i) != first) {
                allSame = false;
                break;
            }
        }
        return !allSame;
    }

    private static boolean phoneNumbersMatch(String phoneA, String phoneB, String e164B) {
        List<String> keysA = buildMatchKeys(phoneA, "");
        if (keysA.isEmpty()) return false;
        List<String> keysB = buildMatchKeys(phoneB, e164B);
        for (String ka : keysA) {
            if (keysB.contains(ka)) return true;
        }
        String dA = digitsOnly(phoneA);
        String dB = digitsOnly(phoneB != null && !phoneB.isEmpty() ? phoneB : e164B);
        if (dA.length() >= 6 && dB.length() >= 6) {
            return dA.substring(dA.length() - 6).equals(dB.substring(dB.length() - 6));
        }
        return false;
    }

    private static CallerIdEntry parseEntryFromIntent(Intent intent) {
        if (intent == null || !ACTION_WHOSCALL_CALLER_ID.equals(intent.getAction())) return null;
        String phone = intent.getStringExtra("phone");
        String e164 = intent.getStringExtra("e164");
        String label = intent.getStringExtra("label");
        String type = intent.getStringExtra("type");
        boolean isSpam = intent.getBooleanExtra("is_spam", false);
        long ts = intent.getLongExtra("ts", System.currentTimeMillis());
        if (label == null || label.trim().isEmpty()) return null;
        return new CallerIdEntry(phone, e164, label.trim(), type, isSpam, ts);
    }

    // =========================================================================
    // PART 3: Telecom Process (com.android.server.telecom inside system_server)
    // =========================================================================

    public static void initForTelecom(final ClassLoader cl) {
        if (cl == null || !sTelecomHooked.compareAndSet(false, true)) return;
        try {
            Class<?> callsMgrCls = HookBridge.findClassIfExists("com.android.server.telecom.CallsManager", cl);
            Class<?> callCls = HookBridge.findClassIfExists("com.android.server.telecom.Call", cl);
            Class<?> filterResCls = HookBridge.findClassIfExists(
                    "com.android.server.telecom.callfiltering.CallFilteringResult", cl);
            if (callsMgrCls == null || callCls == null || filterResCls == null) {
                sTelecomHooked.set(false);
                return;
            }

            HookBridge.findAndHookMethod(
                    callsMgrCls,
                    "onCallFilteringComplete",
                    callCls,
                    filterResCls,
                    boolean.class,
                    new HookBridge.MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                ensureTelecomReceiver(param.thisObject);
                                if (!isEnabled()) return;
                                if (param.args == null || param.args.length < 2) return;
                                Object call = param.args[0];
                                Object filterRes = param.args[1];
                                if (call == null || filterRes == null) return;

                                // Only allow-listed, incoming, non-self-managed (cellular) calls
                                boolean shouldAllow = getBooleanFieldSafe(filterRes, "shouldAllowCall");
                                if (!shouldAllow) return;
                                if (invokeBooleanMethodSafe(call, "isSelfManaged", false)) return;
                                if (!invokeBooleanMethodSafe(call, "isIncoming", false)) return;

                                // Never override real phonebook contacts or carrier CNAP names
                                if (telecomCallHasRealName(call)) return;

                                String phone = extractPhoneFromTelecomCall(call);
                                if (phone.isEmpty()) return;

                                sTelecomActiveCall = call;
                                sTelecomActivePhone = phone;
                                sTelecomInjectedLabel = "";

                                CallerIdEntry hit = lookupCachedCaller(phone, System.currentTimeMillis());
                                if (hit != null && !hit.label.isEmpty()) {
                                    if (applyDisplayNameToTelecomCall(call, hit.label)) {
                                        sTelecomInjectedLabel = hit.label;
                                        HookBridge.logInfo(TAG, "[WhoscallBridge][Telecom] Early CallerDisplayName inject phone="
                                                + phone + " -> '" + hit.label + "'");
                                    }
                                }
                            } catch (Throwable t) {
                                HookBridge.logError(TAG, "[WhoscallBridge][Telecom] onCallFilteringComplete hook error", t);
                            }
                        }
                    }
            );
            HookBridge.logInfo(TAG, "[WhoscallBridge][Telecom] Hooked CallsManager.onCallFilteringComplete");
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[WhoscallBridge][Telecom] initForTelecom failed", t);
            sTelecomHooked.set(false);
        }
    }

    private static void ensureTelecomReceiver(Object callsManager) {
        if (callsManager == null || sTelecomReceiverRegistered.get()) return;
        Object ctxObj = getFieldInHierarchy(callsManager, "mContext");
        if (!(ctxObj instanceof Context)) return;
        if (!sTelecomReceiverRegistered.compareAndSet(false, true)) return;
        try {
            Context ctx = (Context) ctxObj;
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    CallerIdEntry entry = parseEntryFromIntent(intent);
                    if (entry == null) return;
                    putCallerEntry(entry);
                    HookBridge.logInfo(TAG, "[WhoscallBridge][Telecom] RX: phone=" + entry.phone
                            + " e164=" + entry.e164 + " -> '" + entry.label + "'");
                    if (!isEnabled()) return;
                    Object activeCall = sTelecomActiveCall;
                    String activePhone = sTelecomActivePhone;
                    if (activeCall == null || activePhone.isEmpty()) return;
                    if (!phoneNumbersMatch(activePhone, entry.phone, entry.e164)) return;
                    if (entry.label.equals(sTelecomInjectedLabel)) return;

                    final Object targetCall = activeCall;
                    final String targetPhone = activePhone;
                    final String targetLabel = entry.label;
                    new Handler(Looper.getMainLooper()).post(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                int state = invokeIntMethodSafe(targetCall, "getState", -1);
                                if (state != TELECOM_CALL_STATE_RINGING) return;
                                if (telecomCallHasRealContact(targetCall)) return;
                                if (applyDisplayNameToTelecomCall(targetCall, targetLabel)) {
                                    sTelecomInjectedLabel = targetLabel;
                                    HookBridge.logInfo(TAG, "[WhoscallBridge][Telecom] Async CallerDisplayName inject phone="
                                            + targetPhone + " -> '" + targetLabel + "'");
                                }
                            } catch (Throwable t) {
                                HookBridge.logError(TAG, "[WhoscallBridge][Telecom] Async inject failed", t);
                            }
                        }
                    });
                }
            };
            IntentFilter filter = new IntentFilter(ACTION_WHOSCALL_CALLER_ID);
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                ctx.registerReceiver(receiver, filter);
            }
            HookBridge.logInfo(TAG, "[WhoscallBridge][Telecom] Registered system_server receiver for Whoscall Caller ID");
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[WhoscallBridge][Telecom] registerReceiver failed", t);
            sTelecomReceiverRegistered.set(false);
        }
    }

    private static boolean telecomCallHasRealContact(Object call) {
        try {
            Object ci = invokeObjectMethodSafe(call, "getCallerInfo");
            if (ci != null && getBooleanFieldSafe(ci, "contactExists")) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean telecomCallHasRealName(Object call) {
        if (telecomCallHasRealContact(call)) return true;
        try {
            Object existing = invokeObjectMethodSafe(call, "getCallerDisplayName");
            if (existing instanceof String && !((String) existing).trim().isEmpty()) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static String extractPhoneFromTelecomCall(Object call) {
        try {
            Object handle = invokeObjectMethodSafe(call, "getHandle");
            if (handle instanceof Uri) {
                String ssp = ((Uri) handle).getSchemeSpecificPart();
                return ssp != null ? ssp.trim() : "";
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    private static boolean applyDisplayNameToTelecomCall(Object call, String label) {
        try {
            Method m = findDeclaredMethodInHierarchy(call.getClass(), "setCallerDisplayName", String.class, int.class);
            if (m != null) {
                m.setAccessible(true);
                m.invoke(call, label, TELECOM_PRESENTATION_ALLOWED);
                return true;
            }
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[WhoscallBridge][Telecom] setCallerDisplayName invoke failed", t);
        }
        return false;
    }

    // =========================================================================
    // PART 4: Bluetooth HFP Process (com.android.bluetooth)
    // =========================================================================

    public static void initForBluetooth(final ClassLoader cl) {
        if (cl == null || !sBtHooked.compareAndSet(false, true)) return;
        HookBridge.logInfo(TAG, "[WhoscallBridge][BT] Initializing inside " + BLUETOOTH_PACKAGE
                + " [" + HookBridge.getApiDescription() + "]");

        // Eagerly register BroadcastReceiver on Application.onCreate (and immediately if already created)
        try {
            Context existing = resolveCurrentApplicationContext();
            if (existing != null) {
                ensureBtReceiver(existing);
            } else {
                HookBridge.findAndHookMethod(android.app.Application.class, "onCreate", new HookBridge.MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (param.thisObject instanceof Context) {
                            ensureBtReceiver((Context) param.thisObject);
                        }
                    }
                });
            }
        } catch (Throwable ignored) {
        }

        hookBluetoothHeadsetService(cl);
        hookBluetoothHeadsetNativeInterface(cl);
    }

    private static Context resolveCurrentApplicationContext() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method m = at.getDeclaredMethod("currentApplication");
            Object app = m.invoke(null);
            if (app instanceof Context) {
                return ((Context) app).getApplicationContext();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void hookBluetoothHeadsetService(final ClassLoader cl) {
        try {
            Class<?> hsCls = HookBridge.findClassIfExists("com.android.bluetooth.hfp.HeadsetService", cl);
            if (hsCls == null) {
                HookBridge.logInfo(TAG, "[WhoscallBridge][BT] HeadsetService class not found");
                return;
            }

            final Method phoneStateChangedMethod = hsCls.getDeclaredMethod(
                    "phoneStateChanged",
                    int.class, int.class, int.class, String.class, int.class, String.class, boolean.class
            );
            phoneStateChangedMethod.setAccessible(true);

            HookBridge.hookMethod(phoneStateChangedMethod, new HookBridge.MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        if (param.thisObject instanceof Context) {
                            ensureBtReceiver((Context) param.thisObject);
                        }
                        if (Boolean.TRUE.equals(sBtReplayGuard.get())) {
                            return;
                        }
                        if (!isEnabled()) return;
                        if (param.args == null || param.args.length < 7) return;

                        int numActive = (Integer) param.args[0];
                        int numHeld = (Integer) param.args[1];
                        int callState = (Integer) param.args[2];
                        String address = param.args[3] instanceof String ? (String) param.args[3] : "";
                        int type = (Integer) param.args[4];
                        String name = param.args[5] instanceof String ? (String) param.args[5] : null;
                        boolean isVirtual = (Boolean) param.args[6];

                        if (isVirtual) return;

                        if (callState == HFP_CALL_STATE_INCOMING) {
                            // Real phonebook contact or already populated name -> pass straight through with 0ms delay
                            if (name != null && !name.trim().isEmpty()) {
                                cancelPendingBtRingLocked();
                                synchronized (sBtLock) {
                                    sBtActiveUnknownRing = null;
                                }
                                HookBridge.logInfo(TAG, "[WhoscallBridge][BT] HFP RING passthrough (preset name) phone="
                                        + address + " name='" + name + "'");
                                return;
                            }

                            if (!isLikelyCellularPhoneNumber(address)) return;

                            CallerIdEntry hit = lookupCachedCaller(address, System.currentTimeMillis());
                            if (hit != null && !hit.label.isEmpty()) {
                                cancelPendingBtRingLocked();
                                param.args[5] = hit.label;
                                synchronized (sBtLock) {
                                    sBtActiveUnknownRing = new ActiveUnknownRing(
                                            param.thisObject, phoneStateChangedMethod,
                                            numActive, numHeld, address, type, hit.label);
                                }
                                HookBridge.logInfo(TAG, "[WhoscallBridge][BT] HFP RING immediate inject phone="
                                        + address + " -> '" + hit.label + "'");
                                return;
                            }

                            // Cache miss: defer initial unknown-number HFP RING briefly (up to 750ms) so Whoscall's
                            // broadcast (~67ms later) arrives BEFORE the very first +CLIP reaches Balance 2!
                            synchronized (sBtLock) {
                                // Only defer the FIRST ringing update for this call; avoid deferring retries
                                if (sBtActiveUnknownRing != null
                                        && phoneNumbersMatch(sBtActiveUnknownRing.address, address, "")
                                        && (System.currentTimeMillis() - sBtActiveUnknownRing.startMs) < 30_000L) {
                                    if (!sBtActiveUnknownRing.injectedLabel.isEmpty()) {
                                        param.args[5] = sBtActiveUnknownRing.injectedLabel;
                                    }
                                    return;
                                }

                                cancelPendingBtRingLocked();
                                final PendingHfpRing pending = new PendingHfpRing(
                                        param.thisObject, phoneStateChangedMethod,
                                        numActive, numHeld, callState, address, type, false);
                                sBtPendingRing = pending;

                                Handler h = getBtHandler();
                                Runnable timeoutTask = new Runnable() {
                                    @Override
                                    public void run() {
                                        PendingHfpRing toFlush;
                                        synchronized (sBtLock) {
                                            if (sBtPendingRing != pending) return;
                                            toFlush = sBtPendingRing;
                                            sBtPendingRing = null;
                                            sBtTimeoutRunnable = null;
                                        }
                                        CallerIdEntry lateHit = lookupCachedCaller(toFlush.address, System.currentTimeMillis());
                                        String finalName = (lateHit != null && !lateHit.label.isEmpty()) ? lateHit.label : null;
                                        synchronized (sBtLock) {
                                            sBtActiveUnknownRing = new ActiveUnknownRing(
                                                    toFlush.headsetService, toFlush.phoneStateChangedMethod,
                                                    toFlush.numActive, toFlush.numHeld, toFlush.address, toFlush.type,
                                                    finalName != null ? finalName : "");
                                        }
                                        HookBridge.logInfo(TAG, "[WhoscallBridge][BT] HFP RING defer timeout ("
                                                + (System.currentTimeMillis() - toFlush.createdMs) + "ms) phone="
                                                + toFlush.address + " -> name=" + (finalName != null ? ("'" + finalName + "'") : "null"));
                                        replayBtPhoneStateChanged(toFlush.headsetService, toFlush.phoneStateChangedMethod,
                                                toFlush.numActive, toFlush.numHeld, toFlush.callState,
                                                toFlush.address, toFlush.type, finalName, toFlush.isVirtualCall);
                                    }
                                };
                                sBtTimeoutRunnable = timeoutTask;
                                h.postDelayed(timeoutTask, BT_HFP_DEFER_MS);
                            }

                            HookBridge.logInfo(TAG, "[WhoscallBridge][BT] HFP RING unknown phone=" + address
                                    + " deferring up to " + BT_HFP_DEFER_MS + "ms for Whoscall");
                            param.setResult(null);
                        } else {
                            // Call answered / ended / idle -> immediately cancel any deferred ring & clear state
                            cancelPendingBtRingLocked();
                            synchronized (sBtLock) {
                                sBtActiveUnknownRing = null;
                            }
                        }
                    } catch (Throwable t) {
                        HookBridge.logError(TAG, "[WhoscallBridge][BT] phoneStateChanged hook error", t);
                    }
                }
            });
            HookBridge.logInfo(TAG, "[WhoscallBridge][BT] Hooked HeadsetService.phoneStateChanged");
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[WhoscallBridge][BT] hookBluetoothHeadsetService failed", t);
        }
    }

    private static void hookBluetoothHeadsetNativeInterface(final ClassLoader cl) {
        try {
            Class<?> nativeCls = HookBridge.findClassIfExists("com.android.bluetooth.hfp.HeadsetNativeInterface", cl);
            Class<?> callStateCls = HookBridge.findClassIfExists("com.android.bluetooth.hfp.HeadsetCallState", cl);
            if (nativeCls == null || callStateCls == null) return;

            HookBridge.findAndHookMethod(
                    nativeCls,
                    "phoneStateChange",
                    BluetoothDevice.class,
                    callStateCls,
                    new HookBridge.MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                if (!isEnabled()) return;
                                if (param.args == null || param.args.length < 2 || param.args[1] == null) return;
                                Object cs = param.args[1];
                                Object stateObj = getFieldSafe(cs, "mCallState");
                                if (!(stateObj instanceof Integer) || (Integer) stateObj != HFP_CALL_STATE_INCOMING) {
                                    return;
                                }
                                String curName = getStringFieldSafe(cs, "mName");
                                String number = getStringFieldSafe(cs, "mNumber");
                                if (!curName.isEmpty()) {
                                    HookBridge.logInfo(TAG, "[WhoscallBridge][BT] JNI phoneStateChange RING phone="
                                            + number + " name='" + curName + "'");
                                    return;
                                }
                                if (number.isEmpty()) return;
                                CallerIdEntry hit = lookupCachedCaller(number, System.currentTimeMillis());
                                if (hit != null && !hit.label.isEmpty()) {
                                    Field fName = cs.getClass().getDeclaredField("mName");
                                    fName.setAccessible(true);
                                    fName.set(cs, hit.label);
                                    HookBridge.logInfo(TAG, "[WhoscallBridge][BT] JNI safety-net filled mName for "
                                            + number + " -> '" + hit.label + "'");
                                }
                            } catch (Throwable t) {
                                HookBridge.logError(TAG, "[WhoscallBridge][BT] HeadsetNativeInterface hook error", t);
                            }
                        }
                    }
            );
            HookBridge.logInfo(TAG, "[WhoscallBridge][BT] Hooked HeadsetNativeInterface.phoneStateChange");
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[WhoscallBridge][BT] hookBluetoothHeadsetNativeInterface failed", t);
        }
    }

    private static void ensureBtReceiver(Context serviceCtx) {
        if (serviceCtx == null || sBtReceiverRegistered.get()) return;
        Context appCtx = serviceCtx.getApplicationContext();
        if (appCtx == null) appCtx = serviceCtx;
        if (!sBtReceiverRegistered.compareAndSet(false, true)) return;
        try {
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    final CallerIdEntry entry = parseEntryFromIntent(intent);
                    if (entry == null) return;
                    putCallerEntry(entry);
                    HookBridge.logInfo(TAG, "[WhoscallBridge][BT] RX: phone=" + entry.phone
                            + " e164=" + entry.e164 + " -> '" + entry.label + "'");
                    if (!isEnabled()) return;

                    // Case 1: Initial unknown-number HFP RING is currently deferred -> flush IMMEDIATELY with Whoscall label!
                    PendingHfpRing pendingToFlush = null;
                    ActiveUnknownRing activeToUpdate = null;
                    synchronized (sBtLock) {
                        if (sBtPendingRing != null && phoneNumbersMatch(sBtPendingRing.address, entry.phone, entry.e164)) {
                            pendingToFlush = sBtPendingRing;
                            sBtPendingRing = null;
                            if (sBtTimeoutRunnable != null) {
                                getBtHandler().removeCallbacks(sBtTimeoutRunnable);
                                sBtTimeoutRunnable = null;
                            }
                            sBtActiveUnknownRing = new ActiveUnknownRing(
                                    pendingToFlush.headsetService, pendingToFlush.phoneStateChangedMethod,
                                    pendingToFlush.numActive, pendingToFlush.numHeld,
                                    pendingToFlush.address, pendingToFlush.type, entry.label);
                        } else if (sBtActiveUnknownRing != null
                                && phoneNumbersMatch(sBtActiveUnknownRing.address, entry.phone, entry.e164)
                                && (System.currentTimeMillis() - sBtActiveUnknownRing.startMs) < 30_000L
                                && !entry.label.equals(sBtActiveUnknownRing.injectedLabel)) {
                            sBtActiveUnknownRing.injectedLabel = entry.label;
                            activeToUpdate = sBtActiveUnknownRing;
                        }
                    }

                    if (pendingToFlush != null) {
                        final PendingHfpRing p = pendingToFlush;
                        long elapsed = System.currentTimeMillis() - p.createdMs;
                        HookBridge.logInfo(TAG, "[WhoscallBridge][BT] HFP RING immediate release after "
                                + elapsed + "ms phone=" + p.address + " -> '" + entry.label + "'");
                        getBtHandler().post(new Runnable() {
                            @Override
                            public void run() {
                                replayBtPhoneStateChanged(p.headsetService, p.phoneStateChangedMethod,
                                        p.numActive, p.numHeld, p.callState,
                                        p.address, p.type, entry.label, p.isVirtualCall);
                            }
                        });
                    } else if (activeToUpdate != null) {
                        final ActiveUnknownRing a = activeToUpdate;
                        HookBridge.logInfo(TAG, "[WhoscallBridge][BT] HFP RING late cloud update phone="
                                + a.address + " -> '" + entry.label + "'");
                        getBtHandler().post(new Runnable() {
                            @Override
                            public void run() {
                                replayBtPhoneStateChanged(a.headsetService, a.phoneStateChangedMethod,
                                        a.numActive, a.numHeld, HFP_CALL_STATE_INCOMING,
                                        a.address, a.type, entry.label, false);
                            }
                        });
                    }
                }
            };
            IntentFilter filter = new IntentFilter(ACTION_WHOSCALL_CALLER_ID);
            if (Build.VERSION.SDK_INT >= 33) {
                appCtx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                appCtx.registerReceiver(receiver, filter);
            }
            HookBridge.logInfo(TAG, "[WhoscallBridge][BT] Registered Bluetooth receiver for Whoscall Caller ID");
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[WhoscallBridge][BT] registerReceiver failed", t);
            sBtReceiverRegistered.set(false);
        }
    }

    private static Handler getBtHandler() {
        Handler h = sBtHandler;
        if (h == null) {
            h = new Handler(Looper.getMainLooper());
            sBtHandler = h;
        }
        return h;
    }

    private static void cancelPendingBtRingLocked() {
        synchronized (sBtLock) {
            if (sBtTimeoutRunnable != null) {
                getBtHandler().removeCallbacks(sBtTimeoutRunnable);
                sBtTimeoutRunnable = null;
            }
            sBtPendingRing = null;
        }
    }

    private static void replayBtPhoneStateChanged(
            Object headsetService, Method m, int numActive, int numHeld, int callState,
            String address, int type, String name, boolean isVirtual) {
        if (headsetService == null || m == null) return;
        sBtReplayGuard.set(Boolean.TRUE);
        try {
            m.invoke(headsetService, numActive, numHeld, callState, address, type, name, isVirtual);
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[WhoscallBridge][BT] replayBtPhoneStateChanged failed", t);
        } finally {
            sBtReplayGuard.set(Boolean.FALSE);
        }
    }

    // =========================================================================
    // Reflection Helpers
    // =========================================================================

    private static Object getFieldInHierarchy(Object obj, String fieldName) {
        if (obj == null) return null;
        Class<?> c = obj.getClass();
        while (c != null && c != Object.class) {
            try {
                Field f = c.getDeclaredField(fieldName);
                f.setAccessible(true);
                return f.get(obj);
            } catch (NoSuchFieldException ignored) {
                c = c.getSuperclass();
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    private static Method findDeclaredMethodInHierarchy(Class<?> cls, String name, Class<?>... params) {
        Class<?> c = cls;
        while (c != null && c != Object.class) {
            try {
                return c.getDeclaredMethod(name, params);
            } catch (NoSuchMethodException ignored) {
                c = c.getSuperclass();
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    private static Object invokeObjectMethodSafe(Object obj, String name) {
        if (obj == null) return null;
        try {
            Method m = findDeclaredMethodInHierarchy(obj.getClass(), name);
            if (m != null) {
                m.setAccessible(true);
                return m.invoke(obj);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean invokeBooleanMethodSafe(Object obj, String name, boolean def) {
        Object v = invokeObjectMethodSafe(obj, name);
        return (v instanceof Boolean) ? (Boolean) v : def;
    }

    private static int invokeIntMethodSafe(Object obj, String name, int def) {
        Object v = invokeObjectMethodSafe(obj, name);
        return (v instanceof Integer) ? (Integer) v : def;
    }
}
