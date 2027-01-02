package com.amazfit.balance2fix;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Log;

import org.json.JSONObject;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Dual-API Xposed/LSPosed Module (libxposed API 101/102 + legacy Xposed API 82)
 * for Notify for Amazfit (com.mc.amazfit1) v24.1.1 / v24.0.3
 * Target Device: Amazfit Balance 2 (Zepp OS 6 / 3.5+)
 *
 * NOTE: This class intentionally has ZERO references to {@code de.robv.android.xposed.*}
 * or {@code io.github.libxposed.*}; all hooking, logging and preferences go through
 * {@link HookBridge}, wired by {@link ModernXposedEntry} or {@link LegacyXposedEntry}.
 */
public class NotifyWeatherHook {

    private static final String TAG = "Balance2WeatherFix";
    static final String TARGET_PACKAGE = "com.mc.amazfit1";
    private static final String RESOLVER_CACHE_REL = "cache/notify_balance2_auto_resolver_v1.prop";
    private static final AtomicBoolean sHooksInitialized = new AtomicBoolean(false);
    private static volatile NotifyAutoResolver.ResolvedTargets sAutoTargets = null;
    private static final String ACTION_TRIGGER_SYNC = "com.amazfit.balance2fix.TRIGGER_SYNC";
    private static final String ACTION_DUMP_GATT = "com.amazfit.balance2fix.DUMP_GATT";
    private static final String ACTION_PAIR_UNLOCK_CHAR = "com.amazfit.balance2fix.PAIR_UNLOCK_CHAR";
    private static final String ACTION_AGPS_INTERNAL_PROGRESS = "com.amazfit.balance2fix.AGPS_INTERNAL_PROGRESS";

    // Module 5-Switch Configuration States (Synced from MainActivity & persisted in SharedPreferences)
    private static volatile boolean sEnableWeatherFix = true;
    private static volatile boolean sEnableAgpsFix = true;
    private static volatile boolean sEnableBtUnlock = true;
    private static volatile boolean sEnableVoipCallFix = true;
    private static volatile boolean sEnableHaBridge = true;
    private static volatile boolean sEnableWhoscallBridge = true;
    private static volatile boolean sEnableFwUpdateCheck = true;
    private static volatile ClassLoader sNotifyClassLoader = null;
    private static final AtomicBoolean sFwCheckInFlight = new AtomicBoolean(false);
    private static volatile long sFwLastCheckMs = 0L;
    private static volatile String sFwLatestVersion = "";
    private static volatile boolean sFwHasUpdate = false;
    private static volatile String sFwChangeLog = "";
    private static volatile long sFwTotalBytes = 0L;
    private static volatile String sFwCheckedForVer = "";
    private static volatile String sFwFileName = "";
    private static volatile String sFwLastNotifiedVer = "";
    private static volatile String sHaUrl = "";
    private static volatile String sHaToken = "";
    private static volatile String sHaFilter = "";
    private static volatile String sZeppAppToken = "";
    private static volatile String sZeppUserId = "";
    private static volatile String sZeppApiHost = "";
    private static volatile String sCustomAppNames = "";
    public static final int AGPS_MODE_EPO = 2;  // FreeMyBand EPO (0x8C/0x8D/0x8E)
    public static final int AGPS_MODE_ELPO = 5; // Official Zepp Cloud ELPO (0x95/0x96/0x97/0x98), auto-fallback to EPO
    private static volatile int sAgpsFormatMode = AGPS_MODE_ELPO;
    private static volatile String sLastPackedAgpsLabel = "ELPO/EPO";
    private static volatile long sLastPackedAgpsExpireMs = 0L;
    private static volatile long sAgpsLastUpdateMs = 0L;
    private static volatile long sAgpsExpireMs = 0L;
    private static volatile boolean sConfigReceiverRegistered = false;
    private static volatile java.lang.ref.WeakReference<android.app.Activity> sCurrentBandSettingsActivity = null;
    private static volatile android.app.ProgressDialog sCustomAgpsProgressDialog = null;
    private static volatile int sCurrentAgpsTotalBytes = 0;
    private static volatile long sAgpsTransferStartMs = 0L;
    private static volatile boolean sLoggedAgpsBleParams = false;
    private static volatile int sLastAgpsInstallStatus = -1;
    private static volatile long sLastAgpsFlashProgressMs = 0L;
    private static volatile long sWatchAgpsCapMask = 0L;
    private static volatile long sLastProgressBroadcastMs = 0L;
    private static volatile long sLastCompletedAgpsTransferMs = 0L;
    private static final TransferGate TRANSFERS = new TransferGate();
    private static volatile long sLastEndpoint42EventMs = 0L;

    private static final String PREF_MOD_WEATHER = "balance2_mod_enable_weather";
    private static final String PREF_MOD_AGPS = "balance2_mod_enable_agps";
    private static final String PREF_MOD_BT_UNLOCK = "balance2_mod_enable_bt_unlock";
    private static final String PREF_MOD_VOIP_CALL = "balance2_mod_enable_voip_call";
    private static final String PREF_MOD_HA_BRIDGE = "balance2_mod_enable_ha_bridge";
    private static final String PREF_MOD_WHOSCALL = "balance2_mod_enable_whoscall";
    private static final String PREF_MOD_FW_UPDATE_CHECK = "balance2_mod_enable_fw_update_check";
    private static final String PREF_FW_LAST_CHECK_MS = "balance2_fw_last_check_ms";
    private static final String PREF_FW_LATEST_VER = "balance2_fw_latest_ver";
    private static final String PREF_FW_HAS_UPDATE = "balance2_fw_has_update";
    private static final String PREF_FW_CHANGELOG = "balance2_fw_changelog";
    private static final String PREF_FW_TOTAL_BYTES = "balance2_fw_total_bytes";
    private static final String PREF_FW_CHECKED_FOR_VER = "balance2_fw_checked_for_ver";
    private static final String PREF_FW_FILE_NAME = "balance2_fw_file_name";
    private static final String PREF_FW_LAST_NOTIFIED_VER = "balance2_fw_last_notified_ver";
    private static final String PREF_MOD_HA_URL = "balance2_mod_ha_url";
    private static final String PREF_MOD_HA_TOKEN = "balance2_mod_ha_token";
    private static final String PREF_MOD_HA_FILTER = "balance2_mod_ha_filter";
    private static final String PREF_MOD_ZEPP_APP_TOKEN = "balance2_mod_zepp_app_token";
    private static final String PREF_MOD_ZEPP_USER_ID = "balance2_mod_zepp_user_id";
    private static final String PREF_MOD_ZEPP_API_HOST = "balance2_mod_zepp_api_host";
    private static final String PREF_MOD_CUSTOM_APP_NAMES = "balance2_mod_custom_app_names";
    private static final String PREF_MOD_AGPS_FORMAT = "balance2_mod_agps_format";
    private static final String PREF_AGPS_MIGRATED_EPO_V1 = "balance2_agps_migrated_epo_v1";
    private static final String PREF_AGPS_LAST_UPDATE_MS = "balance2_agps_last_update_ms";
    private static final String PREF_AGPS_EXPIRE_MS = "balance2_agps_expire_ms";
    private static final String NOTIFY_AGPS_TIME_KEY = "22d907dc-6606-4aac-ba8d-d6219402818e";

    // Home Assistant Endpoint 0xA0 BLE Bridge state (Watch Mini Program AppID 1066510)
    private static final long HA_LIGHTS_APP_ID = 1066510L;
    private static final Set<String> sHookedHaA0Classes = Collections.synchronizedSet(new HashSet<>());
    private static final java.util.concurrent.ExecutorService sHaExecutor = java.util.concurrent.Executors.newFixedThreadPool(3);
    private static volatile Method sHaSendRawMethod = null;
    private static volatile boolean sHaSendRawIs5Args = false;

    // Notify v24.1.1 internal broadcast action UUIDs
    private static final String ACTION_NOTIFY_DO_AGPS_UUID = "fc53784d-e0be-463a-924d-bd6c1d8a11a3";
    private static final String ACTION_NOTIFY_FW_PROGRESS_UUID = "2bc128ac-7a29-4a68-aad1-f9684058b77f";
    private static final String ACTION_NOTIFY_FW_DONE_UUID = "d288b5ef-4b71-4432-9c49-ec641bf0c788";
    private static final String ACTION_NOTIFY_FW_KO_UUID = "2c1cdc19-8e2f-46c2-9d53-05832e1c0240";
    private static final String ACTION_NOTIFY_WEATHER_UPDATED_UUID = "1a49176a-7315-4ddb-8e0a-20c4faa6ebb9";
    private static final String ACTION_NOTIFY_WEATHER_FAILED_UUID = "d6ff1901-69d0-471d-ab45-d710f44ed1ae";

    // Cached real city & coordinates from external provider (Breezy Weather / Gadgetbridge) or prefs
    private static final class WeatherLocation {
        final String city;
        final Double lat, lon;
        WeatherLocation(String city, Double lat, Double lon) {
            this.city = city;
            this.lat = lat;
            this.lon = lon;
        }
    }
    private static volatile long sWeatherWriteUntil;
    private static volatile WeatherLocation sLocation = new WeatherLocation(null, null, null);
    private static volatile String sActiveWatchLocationKey = "notify";

    // Cached application context
    private static volatile Context sAppContext = null;
    private static volatile boolean sDebugReceiverRegistered = false;

    // Cached reflected Endpoint 14 classes & method names
    private static volatile Class<?> sEndpoint14Class = null;
    private static volatile Class<?> sSettingsClass = null;
    private static volatile Class<?> sCityClass = null;
    private static volatile Class<?> sProtocolClass = null;
    private static volatile String sQueryProtocolMethodName = "u";
    private static volatile String sQuerySettingsMethodName = "x";
    private static volatile String sQueryCitiesMethodName = "w";
    private static volatile String sWriteSettingsMethodName = "A";
    private static volatile String sFallbackWriteMethodName = "B";
    private static volatile String sVerifyDefaultMethodName = "C";
    private static volatile String sCheckGnssUnavailMethodName = "D";
    private static volatile String sLatchUpdateMethodName = "E";
    private static volatile String sSendRawBleMethodName = "F";

    // Cached hourly forecast list (A in Lre8/Loe8) to prevent Notify from clearing it
    private static volatile HourlyForecast sHourly;

    private static final class HourlyForecast {
        final String city;
        final double lat, lon;
        final long savedAt = android.os.SystemClock.elapsedRealtime();
        final ArrayList<?> rows;

        HourlyForecast(String city, double lat, double lon, ArrayList<?> rows) {
            this.city = city;
            this.lat = lat;
            this.lon = lon;
            this.rows = new ArrayList<>(rows);
        }
    }

    private static void syncHourly(Object data, boolean save) {
        String field = resolveWeatherHourlyField(data.getClass());
        if (field == null) return;
        String city = (String) HookBridge.getObjectField(data, "i");
        if (city == null || city.trim().isEmpty()) return;
        double lat = HookBridge.getDoubleField(data, "q");
        double lon = HookBridge.getDoubleField(data, resolveWeatherLonField(data.getClass()));
        ArrayList<?> rows = (ArrayList<?>) HookBridge.getObjectField(data, field);
        HourlyForecast cached = sHourly;
        if (rows != null && !rows.isEmpty()) {
            if (save) sHourly = new HourlyForecast(city.trim(), lat, lon, rows);
        } else if (cached != null && city.trim().equals(cached.city)
                && Math.abs(lat - cached.lat) < 0.01 && Math.abs(lon - cached.lon) < 0.01
                && android.os.SystemClock.elapsedRealtime() - cached.savedAt < 3600000L) {
            HookBridge.setObjectField(data, field, new ArrayList<>(cached.rows));
        }
    }

    // Sync state & throttling
    private static volatile long sLastSyncTimestamp = 0L;
    private static volatile long sLastAgpsSyncTimestamp = 0L;
    private static final long AGPS_SYNC_INTERVAL_MS = 6L * 60L * 60L * 1000L; // 6 hours
    private static volatile long sLastHttpProxyTimeMs = 0L;
    private static final java.util.concurrent.atomic.AtomicInteger sActiveHttpProxyCount = new java.util.concurrent.atomic.AtomicInteger(0);

    // ModelXHelper UUID keys
    private static final String KEY_GNSS_ACTIVE_FLAG = "6de38e8f-0c3c-445b-90fb-1a40d4b91572";
    private static final String KEY_GNSS_CITY_NAME = "55b48dd9-d16f-4b02-b971-cdc155fc6b7e";
    private static final String KEY_GNSS_CITY_NAME_LEGACY = "42b8fc03-b8bc-4f4c-ad1f-c86fdba3a5c6";
    private static final String KEY_GNSS_LOCATION_KEY = "ee7ca29f-0509-4d04-b50d-54c09456e830";

    private static void logInfo(String msg) {
        HookBridge.logInfo(TAG, msg);
    }

    private static void logError(String msg, Throwable t) {
        HookBridge.logError(TAG, msg, t);
    }

    private static Class<?> findClassSafe(ClassLoader cl, String... names) {
        for (String name : names) {
            if (name == null || name.isEmpty()) continue;
            Class<?> c = HookBridge.findClassIfExists(name, cl);
            if (c != null) return c;
        }
        return null;
    }

    private static Class<?> resolveTargetClass(ClassLoader cl, String autoResolvedName, String... fallbacks) {
        if (autoResolvedName != null && !autoResolvedName.isEmpty()) {
            Class<?> c = HookBridge.findClassIfExists(autoResolvedName, cl);
            if (c != null) return c;
        }
        return findClassSafe(cl, fallbacks);
    }

    private static synchronized void resolveAutoTargetsIfNeeded(android.content.pm.ApplicationInfo appInfo) {
        if (sAutoTargets != null && sAutoTargets.isCoreComplete()) return;
        if (appInfo == null || appInfo.sourceDir == null || appInfo.sourceDir.isEmpty()) return;
        try {
            java.io.File cacheFile = (appInfo.dataDir != null && !appInfo.dataDir.isEmpty())
                    ? new java.io.File(appInfo.dataDir, RESOLVER_CACHE_REL)
                    : null;
            NotifyAutoResolver.ResolvedTargets resolved = NotifyAutoResolver.resolveOrLoadCache(appInfo.sourceDir, cacheFile);
            sAutoTargets = resolved;
            logInfo("[AutoResolver] [" + (resolved.fromCache ? "CACHE 0ms" : ("SCAN " + resolved.resolveTimeMs + "ms"))
                    + "]: " + resolved.toSummaryString());
        } catch (Throwable t) {
            logError("[AutoResolver] Failed to scan Notify APK; falling back to static names", t);
        }
    }

    private static boolean hasMethod(Class<?> clazz, String name, Class<?>... paramTypes) {
        if (clazz == null) return false;
        try {
            clazz.getDeclaredMethod(name, paramTypes);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean hasMethodWithReturn(Class<?> clazz, String name, Class<?> returnType, Class<?>... paramTypes) {
        if (clazz == null) return false;
        try {
            Method m = clazz.getDeclaredMethod(name, paramTypes);
            return returnType == null || returnType.isAssignableFrom(m.getReturnType());
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static Method findUserPrefsWeatherGetter(Class<?> userPrefsClass, Class<?> weatherDataClass) {
        if (userPrefsClass == null || weatherDataClass == null) return null;
        for (String name : new String[]{"L7", "D7", "w7"}) {
            try {
                Method m = userPrefsClass.getDeclaredMethod(name);
                if (m.getReturnType() == weatherDataClass) {
                    m.setAccessible(true);
                    return m;
                }
            } catch (Throwable ignored) {
            }
        }
        for (Method m : userPrefsClass.getDeclaredMethods()) {
            if (m.getParameterTypes().length == 0 && m.getReturnType() == weatherDataClass) {
                m.setAccessible(true);
                return m;
            }
        }
        return null;
    }

    private static Method findUserPrefsWeatherSetter(Class<?> userPrefsClass, Class<?> weatherDataClass) {
        if (userPrefsClass == null || weatherDataClass == null) return null;
        for (String name : new String[]{"wv", "Vu", "Du"}) {
            try {
                Method m = userPrefsClass.getDeclaredMethod(name, weatherDataClass);
                if (m.getReturnType() == void.class) {
                    m.setAccessible(true);
                    return m;
                }
            } catch (Throwable ignored) {
            }
        }
        for (Method m : userPrefsClass.getDeclaredMethods()) {
            Class<?>[] pts = m.getParameterTypes();
            if (pts.length == 1 && pts[0] == weatherDataClass && m.getReturnType() == void.class) {
                m.setAccessible(true);
                return m;
            }
        }
        return null;
    }

    private static Class<?> resolveWeatherDataClass(ClassLoader cl) {
        NotifyAutoResolver.ResolvedTargets t = sAutoTargets;
        if (t != null && t.weatherDataClass != null && !t.weatherDataClass.isEmpty()) {
            Class<?> c = HookBridge.findClassIfExists(t.weatherDataClass, cl);
            if (c != null) return c;
        }
        Class<?> userPrefsClass = findClassSafe(cl, "com.mc.miband1.model.UserPreferences");
        if (userPrefsClass != null) {
            for (String mName : new String[]{"L7", "D7", "w7"}) {
                try {
                    Method m = userPrefsClass.getDeclaredMethod(mName);
                    Class<?> ret = m.getReturnType();
                    if (!ret.isPrimitive() && ret != String.class && !ret.getName().startsWith("java.")) {
                        return ret;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return findClassSafe(cl, "om9", "oe8", "re8");
    }

    private static Object callUserPrefsWeatherData(Object prefs, ClassLoader cl) {
        if (prefs == null) return null;
        Class<?> c = prefs.getClass();
        Class<?> wdClass = resolveWeatherDataClass(cl);
        Method dynamicGetter = findUserPrefsWeatherGetter(c, wdClass);
        if (dynamicGetter != null) {
            try {
                return dynamicGetter.invoke(prefs);
            } catch (Throwable ignored) {
            }
        }
        for (String mName : new String[]{"L7", "D7", "w7"}) {
            try {
                Method m = c.getDeclaredMethod(mName);
                Class<?> ret = m.getReturnType();
                if (!ret.isPrimitive() && ret != String.class && !ret.getName().startsWith("java.")) {
                    m.setAccessible(true);
                    return m.invoke(prefs);
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static String callUserPrefsCity(Object prefs) {
        if (prefs == null) return null;
        Class<?> c = prefs.getClass();
        // v24.1.2: P7() (with O7/Q7 double lat/lon); v24.1.1: H7() (with G7/I7); v24.0.3: A7()
        String[] candidates;
        if (hasMethodWithReturn(c, "O7", double.class) && hasMethodWithReturn(c, "Q7", double.class)) {
            candidates = new String[]{"P7", "H7", "A7"};
        } else if (hasMethodWithReturn(c, "G7", double.class) && hasMethodWithReturn(c, "I7", double.class)) {
            candidates = new String[]{"H7", "P7", "A7"};
        } else {
            candidates = new String[]{"A7", "P7", "H7"};
        }
        for (String mName : candidates) {
            if (hasMethodWithReturn(c, mName, String.class)) {
                try {
                    return (String) HookBridge.callMethod(prefs, mName);
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static double[] callUserPrefsLatLon(Object prefs) {
        if (prefs == null) return null;
        Class<?> c = prefs.getClass();
        // v24.1.2: O7()/Q7(); v24.1.1: G7()/I7(); v24.0.3: o6()/p6()
        String[][] pairs = new String[][]{{"O7", "Q7"}, {"G7", "I7"}, {"o6", "p6"}};
        for (String[] pair : pairs) {
            if (hasMethodWithReturn(c, pair[0], double.class) && hasMethodWithReturn(c, pair[1], double.class)) {
                try {
                    double lat = (Double) HookBridge.callMethod(prefs, pair[0]);
                    double lon = (Double) HookBridge.callMethod(prefs, pair[1]);
                    if (validCoordinates(lat, lon)) {
                        return new double[]{lat, lon};
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    public static void initForPackage(String packageName, ClassLoader cl) {
        initForPackage(packageName, cl, null);
    }

    public static void initForPackage(String packageName, ClassLoader cl, android.content.pm.ApplicationInfo appInfo) {
        if (!TARGET_PACKAGE.equals(packageName) || cl == null) {
            return;
        }
        if (!sHooksInitialized.compareAndSet(false, true)) {
            return;
        }
        new NotifyWeatherHook().installHooks(packageName, cl, appInfo);
    }

    private void installHooks(String packageName, final ClassLoader cl, android.content.pm.ApplicationInfo appInfo) {
        logInfo("Initializing NotifyBalance2Fix (v3.9.2 [" + HookBridge.getApiDescription()
                + "] - Dynamic Auto-Resolver + Weather + ZeppOS 6 AGPS + HyperOS Unlock + VoIP + HA 0xA0) for " + packageName);

        resolveAutoTargetsIfNeeded(appInfo);
        loadModuleConfigFromPrefs(null, cl);

        hookApplicationContext(cl);
        hookGenericWeatherReceiver(cl);
        hookModelXHelperCircularLoop(cl);
        hookKl5PlaceModel(cl);
        hookBleWeatherEndpoint14(cl);
        hookPlaceJsonBuilder(cl);
        hookBleHttpProxy(cl);
        hookWeatherActivityUI(cl);
        hookBroadcastFailureOverride(cl);
        hookAgpsFixPipeline(cl);
        hookBandSettingsUnlockUI(cl);
        hookVoipCallPipeline(cl);
        hookHomeAssistantEndpointA0(cl);
        hookZeppDfuV5AppInstaller(cl);
        ZeppAppMetadataManager.hookZeppOsAppsStoreActivity(cl);
        WhoscallCallerIdBridge.initForNotify(cl, sAutoTargets != null ? sAutoTargets.voipNotifyHelperClass : null);

        logInfo("All hooks installed for " + packageName);
    }

    // =========================================================================
    // 0. Application Context, 5-Switch Config Sync & Debug Trigger Receiver
    // =========================================================================
    private static boolean isWeatherFixEnabled(ClassLoader cl) {
        return sEnableWeatherFix;
    }

    private static boolean isAgpsFixEnabled(ClassLoader cl) {
        return sEnableAgpsFix;
    }

    private static boolean isBtUnlockEnabled(ClassLoader cl) {
        return sEnableBtUnlock;
    }

    static void updateCallSwitches(boolean voip, boolean whoscall) {
        sEnableVoipCallFix = voip;
        sEnableWhoscallBridge = whoscall;
        WhoscallCallerIdBridge.setEnabled(whoscall);
    }

    private static boolean isVoipCallFixEnabled(ClassLoader cl) {
        return sEnableVoipCallFix;
    }

    private static boolean isHaBridgeEnabled(ClassLoader cl) {
        return sEnableHaBridge;
    }

    private static void loadModuleConfigFromPrefs(Context ctx, ClassLoader cl) {
        try {
            // 1. Try reading from Notify's own SharedPreferences (persisted via ACTION_UPDATE_CONFIG)
            SharedPreferences sp = getNotifySharedPrefs(cl);
            if (sp != null) {
                if (sp.contains(PREF_MOD_WEATHER)) sEnableWeatherFix = sp.getBoolean(PREF_MOD_WEATHER, true);
                if (sp.contains(PREF_MOD_AGPS)) sEnableAgpsFix = sp.getBoolean(PREF_MOD_AGPS, true);
                if (sp.contains(PREF_MOD_BT_UNLOCK)) sEnableBtUnlock = sp.getBoolean(PREF_MOD_BT_UNLOCK, true);
                if (!SwitchReceiver.received && sp.contains(PREF_MOD_VOIP_CALL)) sEnableVoipCallFix = sp.getBoolean(PREF_MOD_VOIP_CALL, true);
                if (sp.contains(PREF_MOD_HA_BRIDGE)) sEnableHaBridge = sp.getBoolean(PREF_MOD_HA_BRIDGE, true);
                if (!SwitchReceiver.received && sp.contains(PREF_MOD_WHOSCALL)) sEnableWhoscallBridge = sp.getBoolean(PREF_MOD_WHOSCALL, true);
                if (sp.contains(PREF_MOD_FW_UPDATE_CHECK)) sEnableFwUpdateCheck = sp.getBoolean(PREF_MOD_FW_UPDATE_CHECK, true);
                long savedFwCheck = sp.getLong(PREF_FW_LAST_CHECK_MS, 0L);
                if (savedFwCheck > sFwLastCheckMs) {
                    sFwLastCheckMs = savedFwCheck;
                    sFwLatestVersion = sp.getString(PREF_FW_LATEST_VER, "");
                    sFwHasUpdate = sp.getBoolean(PREF_FW_HAS_UPDATE, false);
                    sFwChangeLog = sp.getString(PREF_FW_CHANGELOG, "");
                    sFwTotalBytes = sp.getLong(PREF_FW_TOTAL_BYTES, 0L);
                    sFwCheckedForVer = sp.getString(PREF_FW_CHECKED_FOR_VER, "");
                    sFwFileName = sp.getString(PREF_FW_FILE_NAME, "");
                }
                if (sp.contains(PREF_FW_LAST_NOTIFIED_VER)) {
                    sFwLastNotifiedVer = sp.getString(PREF_FW_LAST_NOTIFIED_VER, "");
                }
                if (sp.contains(PREF_MOD_HA_URL)) sHaUrl = sp.getString(PREF_MOD_HA_URL, "");
                if (sp.contains(PREF_MOD_HA_TOKEN)) sHaToken = sp.getString(PREF_MOD_HA_TOKEN, "");
                if (sp.contains(PREF_MOD_HA_FILTER)) sHaFilter = sp.getString(PREF_MOD_HA_FILTER, "");
                if (sp.contains(PREF_MOD_ZEPP_APP_TOKEN)) sZeppAppToken = sp.getString(PREF_MOD_ZEPP_APP_TOKEN, "");
                if (sp.contains(PREF_MOD_ZEPP_USER_ID)) sZeppUserId = sp.getString(PREF_MOD_ZEPP_USER_ID, "");
                if (sp.contains(PREF_MOD_ZEPP_API_HOST)) sZeppApiHost = sp.getString(PREF_MOD_ZEPP_API_HOST, "");
                if (sp.contains(PREF_MOD_CUSTOM_APP_NAMES)) sCustomAppNames = sp.getString(PREF_MOD_CUSTOM_APP_NAMES, "");
                if (sp.contains(PREF_MOD_AGPS_FORMAT)) {
                    sAgpsFormatMode = normalizeAgpsMode(sp.getInt(PREF_MOD_AGPS_FORMAT, AGPS_MODE_ELPO));
                }
                if (!sp.getBoolean(PREF_AGPS_MIGRATED_EPO_V1, false)) {
                    sAgpsFormatMode = normalizeAgpsMode(sAgpsFormatMode);
                    sp.edit()
                            .putInt(PREF_MOD_AGPS_FORMAT, sAgpsFormatMode)
                            .putBoolean(PREF_AGPS_MIGRATED_EPO_V1, true)
                            .apply();
                }
                long savedUpd = sp.getLong(PREF_AGPS_LAST_UPDATE_MS, 0L);
                if (savedUpd > sAgpsLastUpdateMs) {
                    sAgpsLastUpdateMs = savedUpd;
                    sAgpsExpireMs = sp.getLong(PREF_AGPS_EXPIRE_MS, 0L);
                }
            }
            // 2. Also check module preferences via HookBridge (libxposed RemotePreferences or legacy XSharedPreferences)
            try {
                SharedPreferences xsp = HookBridge.getModulePreferences(MainActivity.PREFS_NAME);
                if (xsp != null) {
                    if (xsp.contains(MainActivity.KEY_WEATHER_FIX)) {
                        sEnableWeatherFix = xsp.getBoolean(MainActivity.KEY_WEATHER_FIX, sEnableWeatherFix);
                    }
                    if (xsp.contains(MainActivity.KEY_AGPS_FIX)) {
                        sEnableAgpsFix = xsp.getBoolean(MainActivity.KEY_AGPS_FIX, sEnableAgpsFix);
                    }
                    if (xsp.contains(MainActivity.KEY_BT_UNLOCK)) {
                        sEnableBtUnlock = xsp.getBoolean(MainActivity.KEY_BT_UNLOCK, sEnableBtUnlock);
                    }
                    if (!SwitchReceiver.received && xsp.contains(MainActivity.KEY_VOIP_CALL_FIX)) {
                        sEnableVoipCallFix = xsp.getBoolean(MainActivity.KEY_VOIP_CALL_FIX, sEnableVoipCallFix);
                    }
                    if (xsp.contains(MainActivity.KEY_HA_BRIDGE_FIX)) {
                        sEnableHaBridge = xsp.getBoolean(MainActivity.KEY_HA_BRIDGE_FIX, sEnableHaBridge);
                    }
                    if (!SwitchReceiver.received && xsp.contains(MainActivity.KEY_WHOSCALL_BRIDGE)) {
                        sEnableWhoscallBridge = xsp.getBoolean(MainActivity.KEY_WHOSCALL_BRIDGE, sEnableWhoscallBridge);
                    }
                    if (xsp.contains(MainActivity.KEY_FW_UPDATE_CHECK)) {
                        sEnableFwUpdateCheck = xsp.getBoolean(MainActivity.KEY_FW_UPDATE_CHECK, sEnableFwUpdateCheck);
                    }
                    if (xsp.contains(MainActivity.KEY_HA_URL)) {
                        String u = xsp.getString(MainActivity.KEY_HA_URL, "");
                        if (u != null && !u.isEmpty()) sHaUrl = u;
                    }
                    if (xsp.contains(MainActivity.KEY_HA_FILTER)) {
                        String fl = xsp.getString(MainActivity.KEY_HA_FILTER, "");
                        if (fl != null) sHaFilter = fl;
                    }
                    if (xsp.contains(MainActivity.KEY_CUSTOM_APP_NAMES)) {
                        String cn = xsp.getString(MainActivity.KEY_CUSTOM_APP_NAMES, "");
                        if (cn != null) sCustomAppNames = cn;
                    }
                }
            } catch (Throwable ignored) {
            }
            ZeppAppMetadataManager.updateConfig(sZeppAppToken, sZeppUserId, sZeppApiHost, sCustomAppNames);
            WhoscallCallerIdBridge.setEnabled(sEnableWhoscallBridge);
            // 3. Also check Notify's Lyx7/Lux7 AGPS timestamp ("22d907dc-6606-4aac-ba8d-d6219402818e")
            Context appCtx = ctx != null ? ctx.getApplicationContext() : sAppContext;
            if (appCtx != null && cl != null) {
                try {
                    Class<?> ux7Class = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.agpsTimeHelperClass : null, "yx7", "ux7");
                    if (ux7Class != null && hasMethod(ux7Class, "e", Context.class, String.class)) {
                        long notifyAgpsTime = (Long) HookBridge.callStaticMethod(ux7Class, "e", appCtx, NOTIFY_AGPS_TIME_KEY);
                        if (sAgpsLastUpdateMs == 0L && notifyAgpsTime > 0L && TRANSFERS.current() == 0L) {
                            sAgpsLastUpdateMs = notifyAgpsTime;
                            sAgpsExpireMs = 0L; // A legacy timestamp alone cannot establish orbital validity.
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void saveModuleConfigToNotifyPrefs(ClassLoader cl) {
        try {
            SharedPreferences sp = getNotifySharedPrefs(cl);
            if (sp != null) {
                SharedPreferences.Editor ed = sp.edit();
                ed.putBoolean(PREF_MOD_WEATHER, sEnableWeatherFix);
                ed.putBoolean(PREF_MOD_AGPS, sEnableAgpsFix);
                ed.putBoolean(PREF_MOD_BT_UNLOCK, sEnableBtUnlock);
                ed.putBoolean(PREF_MOD_VOIP_CALL, sEnableVoipCallFix);
                ed.putBoolean(PREF_MOD_HA_BRIDGE, sEnableHaBridge);
                ed.putBoolean(PREF_MOD_WHOSCALL, sEnableWhoscallBridge);
                ed.putBoolean(PREF_MOD_FW_UPDATE_CHECK, sEnableFwUpdateCheck);
                if (sFwLastCheckMs > 0L) {
                    ed.putLong(PREF_FW_LAST_CHECK_MS, sFwLastCheckMs);
                    ed.putString(PREF_FW_LATEST_VER, sFwLatestVersion != null ? sFwLatestVersion : "");
                    ed.putBoolean(PREF_FW_HAS_UPDATE, sFwHasUpdate);
                    ed.putString(PREF_FW_CHANGELOG, sFwChangeLog != null ? sFwChangeLog : "");
                    ed.putLong(PREF_FW_TOTAL_BYTES, sFwTotalBytes);
                    ed.putString(PREF_FW_CHECKED_FOR_VER, sFwCheckedForVer != null ? sFwCheckedForVer : "");
                    ed.putString(PREF_FW_FILE_NAME, sFwFileName != null ? sFwFileName : "");
                }
                if (sFwLastNotifiedVer != null && !sFwLastNotifiedVer.isEmpty()) {
                    ed.putString(PREF_FW_LAST_NOTIFIED_VER, sFwLastNotifiedVer);
                }
                ed.putString(PREF_MOD_HA_URL, sHaUrl != null ? sHaUrl : "");
                ed.putString(PREF_MOD_HA_TOKEN, sHaToken != null ? sHaToken : "");
                ed.putString(PREF_MOD_HA_FILTER, sHaFilter != null ? sHaFilter : "");
                ed.putString(PREF_MOD_ZEPP_APP_TOKEN, sZeppAppToken != null ? sZeppAppToken : "");
                ed.putString(PREF_MOD_ZEPP_USER_ID, sZeppUserId != null ? sZeppUserId : "");
                ed.putString(PREF_MOD_ZEPP_API_HOST, sZeppApiHost != null ? sZeppApiHost : "");
                ed.putString(PREF_MOD_CUSTOM_APP_NAMES, sCustomAppNames != null ? sCustomAppNames : "");
                ed.putInt(PREF_MOD_AGPS_FORMAT, sAgpsFormatMode);
                if (sAgpsLastUpdateMs > 0L) ed.putLong(PREF_AGPS_LAST_UPDATE_MS, sAgpsLastUpdateMs);
                if (sAgpsLastUpdateMs > 0L) ed.putLong(PREF_AGPS_EXPIRE_MS, sAgpsExpireMs);
                ed.apply();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void broadcastStatusToModuleApp(Context ctx, String progressMsg) {
        if (ctx == null) ctx = sAppContext;
        if (ctx == null) return;
        try {
            Intent report = new Intent(MainActivity.ACTION_STATUS_REPORT);
            report.setPackage("com.amazfit.balance2fix");
            report.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            report.putExtra("hook_active", true);
            report.putExtra("xposed_api", HookBridge.getApiDescription());
            if (sAutoTargets != null) {
                report.putExtra("resolver_status", sAutoTargets.toShortStatusString());
            }
            try {
                String verName = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
                if (verName != null) {
                    report.putExtra("notify_version", verName);
                }
            } catch (Throwable ignored) {
            }
            report.putExtra(MainActivity.KEY_AGPS_LAST_UPDATE, sAgpsLastUpdateMs);
            report.putExtra(MainActivity.KEY_AGPS_EXPIRE, sAgpsExpireMs);
            ZeppFirmwareChecker.WatchInfo wi = ZeppFirmwareChecker.readWatchInfoFromNotify(ctx, sNotifyClassLoader);
            if (wi != null) {
                if (!wi.firmwareVersion.isEmpty()) report.putExtra(MainActivity.KEY_WATCH_FW_VERSION, wi.firmwareVersion);
                if (!wi.hardwareVersion.isEmpty()) report.putExtra(MainActivity.KEY_WATCH_HW_VERSION, wi.hardwareVersion);
                report.putExtra(MainActivity.KEY_WATCH_DEVICE_SOURCE, wi.deviceSource);
                report.putExtra(MainActivity.KEY_WATCH_PRODUCT_ID, wi.productId);
                report.putExtra(MainActivity.KEY_WATCH_PRODUCT_VERSION, wi.productVersion);
            }
            if (sFwLastCheckMs > 0L) {
                report.putExtra(MainActivity.KEY_FW_LAST_CHECK_MS, sFwLastCheckMs);
                report.putExtra(MainActivity.KEY_FW_LATEST_VERSION, sFwLatestVersion != null ? sFwLatestVersion : "");
                report.putExtra(MainActivity.KEY_FW_HAS_UPDATE, sFwHasUpdate);
                report.putExtra(MainActivity.KEY_FW_CHANGELOG, sFwChangeLog != null ? sFwChangeLog : "");
                report.putExtra(MainActivity.KEY_FW_TOTAL_BYTES, sFwTotalBytes);
                report.putExtra(MainActivity.KEY_FW_CHECKED_FOR_VER, sFwCheckedForVer != null ? sFwCheckedForVer : "");
                report.putExtra(MainActivity.KEY_FW_FILE_NAME, sFwFileName != null ? sFwFileName : "");
            }
            if (progressMsg != null) {
                report.putExtra("agps_progress_msg", progressMsg);
            }
            BridgeIpc.sendReport(ctx, report);
            maybeRunPeriodicFirmwareCheck(ctx, sNotifyClassLoader);
        } catch (Throwable ignored) {
        }
    }

    private static void maybeRunPeriodicFirmwareCheck(final Context ctx, final ClassLoader cl) {
        if (ctx == null || !sEnableFwUpdateCheck) return;
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                String proc = android.app.Application.getProcessName();
                if (proc != null && !proc.equals(TARGET_PACKAGE) && !proc.endsWith(":NotifyService")) {
                    return;
                }
            }
            SharedPreferences sp = getNotifySharedPrefs(cl);
            long persistedLast = sp != null ? sp.getLong(PREF_FW_LAST_CHECK_MS, sFwLastCheckMs) : sFwLastCheckMs;
            if (persistedLast > sFwLastCheckMs) sFwLastCheckMs = persistedLast;

            final ZeppFirmwareChecker.WatchInfo watch = ZeppFirmwareChecker.readWatchInfoFromNotify(ctx, cl);
            long now = System.currentTimeMillis();
            if (watch == null || !ZeppFirmwareChecker.shouldRunPeriodicCheck(
                    sEnableFwUpdateCheck, sFwLastCheckMs, now, watch.firmwareVersion)) {
                return;
            }
            if (!sFwCheckInFlight.compareAndSet(false, true)) return;

            final Context appCtx = ctx.getApplicationContext();
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        ZeppFirmwareChecker.UpdateResult res = ZeppFirmwareChecker.checkForUpdate(
                                watch, sZeppAppToken, sZeppUserId, sZeppApiHost);
                        if (!res.ok) {
                            logInfo("[FwCheck] Periodic check failed: " + res.errorMessage);
                            return;
                        }
                        sFwLastCheckMs = res.checkedAtMs;
                        sFwLatestVersion = res.hasUpdate ? res.latestVersion : res.currentVersion;
                        sFwHasUpdate = res.hasUpdate;
                        sFwChangeLog = res.changeLog.length() > 4000
                                ? res.changeLog.substring(0, 4000)
                                : res.changeLog;
                        sFwTotalBytes = res.totalBytes;
                        sFwCheckedForVer = res.currentVersion;
                        sFwFileName = res.primaryFileName;

                        boolean shouldNotify = res.hasUpdate
                                && !res.latestVersion.isEmpty()
                                && !res.latestVersion.equals(sFwLastNotifiedVer);
                        if (shouldNotify) {
                            sFwLastNotifiedVer = res.latestVersion;
                        }
                        saveModuleConfigToNotifyPrefs(cl);
                        logInfo("[FwCheck] Periodic check OK: current=" + res.currentVersion
                                + ", latest=" + sFwLatestVersion + ", hasUpdate=" + res.hasUpdate
                                + ", bytes=" + res.totalBytes + ", host=" + res.apiHostUsed);
                        if (shouldNotify) {
                            ZeppFirmwareChecker.postUpdateNotification(appCtx, res);
                        }
                        broadcastStatusToModuleApp(appCtx, null);
                    } catch (Throwable t) {
                        logError("[FwCheck] Periodic check exception", t);
                    } finally {
                        sFwCheckInFlight.set(false);
                    }
                }
            }, "Balance2Fix-FwCheck").start();
        } catch (Throwable ignored) {
        }
    }

    private void hookApplicationContext(final ClassLoader cl) {
        try {
            Class<?> appClass = findClassSafe(cl, "com.mc.miband1.App", "android.app.Application");
            if (appClass != null) {
                HookBridge.findAndHookMethod(appClass, "onCreate", new HookBridge.MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (param.thisObject instanceof Context) {
                            Context ctx = ((Context) param.thisObject).getApplicationContext();
                            if (ctx != null) {
                                sAppContext = ctx;
                                sNotifyClassLoader = cl;
                                loadModuleConfigFromPrefs(ctx, cl);
                                registerConfigReceiverIfNeeded(ctx, cl);
                                registerDebugReceiverIfNeeded(ctx, cl);
                                registerVoipAudioAndHfpMonitorIfNeeded(ctx, cl);
                                SwitchReceiver.listen(ctx);
                                WhoscallCallerIdBridge.registerNotifyReceiver(ctx);
                                loadRealLocationFromPrefs(cl);
                                try {
                                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
                                        @Override
                                        public void run() {
                                            maybeRunPeriodicFirmwareCheck(sAppContext, cl);
                                        }
                                    }, 45000L);
                                } catch (Throwable ignored) {
                                }
                            }
                        }
                    }
                });
            }
        } catch (Throwable t) {
            logError("hookApplicationContext failed", t);
        }
    }

    static boolean isInternalAction(String action) {
        return ACTION_AGPS_INTERNAL_PROGRESS.equals(action) || BridgeIpc.INTERNAL_AGPS.equals(action)
                || ACTION_PAIR_UNLOCK_CHAR.equals(action) || ACTION_DUMP_GATT.equals(action);
    }

    private static void acknowledge(Intent intent) {
        android.os.ResultReceiver reply = intent.getParcelableExtra("receipt");
        if (reply != null) reply.send(1, null);
    }

    private static synchronized void registerConfigReceiverIfNeeded(final Context ctx, final ClassLoader cl) {
        if (sConfigReceiverRegistered || ctx == null) return;
        try {
            BroadcastReceiver configReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (intent == null) return;
                    String action = intent.getAction();
                    if (MainActivity.ACTION_UPDATE_CONFIG.equals(action)) {
                        sEnableWeatherFix = intent.getBooleanExtra(MainActivity.KEY_WEATHER_FIX, sEnableWeatherFix);
                        if (!sEnableWeatherFix) sHourly = null;
                        sEnableAgpsFix = intent.getBooleanExtra(MainActivity.KEY_AGPS_FIX, sEnableAgpsFix);
                        sEnableBtUnlock = intent.getBooleanExtra(MainActivity.KEY_BT_UNLOCK, sEnableBtUnlock);
                        sEnableVoipCallFix = intent.getBooleanExtra(MainActivity.KEY_VOIP_CALL_FIX, sEnableVoipCallFix);
                        sEnableHaBridge = intent.getBooleanExtra(MainActivity.KEY_HA_BRIDGE_FIX, sEnableHaBridge);
                        sEnableWhoscallBridge = intent.getBooleanExtra(MainActivity.KEY_WHOSCALL_BRIDGE, sEnableWhoscallBridge);
                        sEnableFwUpdateCheck = intent.getBooleanExtra(MainActivity.KEY_FW_UPDATE_CHECK, sEnableFwUpdateCheck);
                        if (intent.hasExtra(MainActivity.KEY_HA_URL)) {
                            String u = intent.getStringExtra(MainActivity.KEY_HA_URL);
                            sHaUrl = u != null ? u.trim() : "";
                        }
                        if (intent.hasExtra(MainActivity.KEY_HA_TOKEN)) {
                            String tk = intent.getStringExtra(MainActivity.KEY_HA_TOKEN);
                            sHaToken = tk != null ? tk.trim() : "";
                        }
                        if (intent.hasExtra(MainActivity.KEY_HA_FILTER)) {
                            String fl = intent.getStringExtra(MainActivity.KEY_HA_FILTER);
                            sHaFilter = fl != null ? fl.trim() : "";
                        }
                        if (intent.hasExtra(MainActivity.KEY_ZEPP_APP_TOKEN)) {
                            String zt = intent.getStringExtra(MainActivity.KEY_ZEPP_APP_TOKEN);
                            sZeppAppToken = zt != null ? zt.trim() : "";
                        }
                        if (intent.hasExtra(MainActivity.KEY_ZEPP_USER_ID)) {
                            String zu = intent.getStringExtra(MainActivity.KEY_ZEPP_USER_ID);
                            sZeppUserId = zu != null ? zu.trim() : "";
                        }
                        if (intent.hasExtra(MainActivity.KEY_ZEPP_API_HOST)) {
                            String zh = intent.getStringExtra(MainActivity.KEY_ZEPP_API_HOST);
                            sZeppApiHost = zh != null ? zh.trim() : "";
                        }
                        if (intent.hasExtra(MainActivity.KEY_CUSTOM_APP_NAMES)) {
                            String cn = intent.getStringExtra(MainActivity.KEY_CUSTOM_APP_NAMES);
                            sCustomAppNames = cn != null ? cn : "";
                        }
                        ZeppAppMetadataManager.updateConfig(sZeppAppToken, sZeppUserId, sZeppApiHost, sCustomAppNames);
                        WhoscallCallerIdBridge.setEnabled(sEnableWhoscallBridge);
                        if (intent.hasExtra(MainActivity.KEY_AGPS_FORMAT)) {
                            int reqMode = normalizeAgpsMode(intent.getIntExtra(MainActivity.KEY_AGPS_FORMAT, sAgpsFormatMode));
                            if (sWatchAgpsCapMask != 0L
                                    && ((sWatchAgpsCapMask & (0xFL << 16)) == 0L)
                                    && ((sWatchAgpsCapMask & (0x7L << 10)) != 0L)
                                    && reqMode == AGPS_MODE_ELPO) {
                                reqMode = AGPS_MODE_EPO;
                            }
                            sAgpsFormatMode = reqMode;
                        }
                        saveModuleConfigToNotifyPrefs(cl);
                        acknowledge(intent);
                        logInfo("[ConfigSync] Updated switches -> weather=" + sEnableWeatherFix
                                + ", agps=" + sEnableAgpsFix + ", btUnlock=" + sEnableBtUnlock
                                + ", voip=" + sEnableVoipCallFix + ", haBridge=" + sEnableHaBridge
                                + ", haUrl='" + sHaUrl + "', hasHaToken=" + (sHaToken != null && !sHaToken.isEmpty())
                                + ", agpsFormat=" + sAgpsFormatMode);
                        refreshBandSettingsRowsOnUiThread(cl);
                        broadcastStatusToModuleApp(ctx, null);
                    } else if (MainActivity.ACTION_REQUEST_STATUS.equals(action)) {
                        loadModuleConfigFromPrefs(ctx, cl);
                        broadcastStatusToModuleApp(ctx, null);
                    } else if ("com.amazfit.balance2fix.OPEN_BAND_SETTINGS".equals(action)) {
                        try {
                            String proc = (Build.VERSION.SDK_INT >= 28) ? android.app.Application.getProcessName() : "";
                            if (proc == null || !proc.endsWith(":NotifyService")) {
                                Class<?> bsClass = findClassSafe(cl, "com.mc.miband1.ui.settings.BandSettingsActivity");
                                if (bsClass != null) {
                                    Intent bsIntent = new Intent(ctx, bsClass);
                                    bsIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                                    ctx.startActivity(bsIntent);
                                }
                            }
                        } catch (Throwable t) {
                            logError("Failed to open BandSettingsActivity from broadcast", t);
                        }
                    } else if (MainActivity.ACTION_IMPORT_APP_META_BUNDLE.equals(action)) {
                        final String bundleJson = intent.getStringExtra("meta_bundle_json");
                        if (bundleJson != null && !bundleJson.isEmpty()) {
                            new Thread(() -> ZeppAppMetadataManager.importCompactMetaBundle(ctx, bundleJson), "Balance2Fix-ImportMeta").start();
                        }
                    } else if (ACTION_AGPS_INTERNAL_PROGRESS.equals(action)) {
                        long upd = intent.getLongExtra(PREF_AGPS_LAST_UPDATE_MS, 0L);
                        long exp = intent.getLongExtra(PREF_AGPS_EXPIRE_MS, 0L);
                        if (upd > 0L) sAgpsLastUpdateMs = upd;
                        if (upd > 0L || exp > 0L) sAgpsExpireMs = exp;
                        final int pct = intent.getIntExtra("pct", -1);
                        final String msg = intent.getStringExtra("msg");
                        final boolean done = intent.getBooleanExtra("done", false);
                        final boolean success = intent.getBooleanExtra("success", true);
                        updateCustomAgpsProgressDialogOnUiThread(cl, pct, msg, done, success);
                        refreshBandSettingsRowsOnUiThread(cl);
                    }
                }
            };
            IntentFilter filter = new IntentFilter();
            filter.addAction(MainActivity.ACTION_UPDATE_CONFIG);
            filter.addAction(MainActivity.ACTION_REQUEST_STATUS);
            filter.addAction(MainActivity.ACTION_IMPORT_APP_META_BUNDLE);
            filter.addAction("com.amazfit.balance2fix.OPEN_BAND_SETTINGS");
            BridgeIpc.register(ctx, configReceiver, filter, BridgeIpc.COMMAND);
            BridgeIpc.registerInternal(ctx, configReceiver, new IntentFilter(ACTION_AGPS_INTERNAL_PROGRESS));
            sConfigReceiverRegistered = true;
            broadcastStatusToModuleApp(ctx, null);
        } catch (Throwable t) {
            logError("registerConfigReceiverIfNeeded failed", t);
        }
    }

    private static synchronized void registerDebugReceiverIfNeeded(final Context ctx, final ClassLoader cl) {
        if (sDebugReceiverRegistered || ctx == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                String procName = android.app.Application.getProcessName();
                if (procName != null && !procName.endsWith(":NotifyService")) {
                    sDebugReceiverRegistered = true;
                    logInfo("Skipping service broadcast receiver in non-service process: " + procName);
                    return;
                }
            }
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    final String action = intent != null ? intent.getAction() : "";
                    logInfo("Received broadcast in :NotifyService: " + action);
                    if (ACTION_DUMP_GATT.equals(action)) {
                        new Thread(() -> dumpWatchGattAndMiBleStatus(ctx, cl, true), "Balance2Fix-DumpGatt").start();
                        return;
                    }
                    if (ACTION_PAIR_UNLOCK_CHAR.equals(action)) {
                        new Thread(() -> triggerWatchPairCharacteristic(ctx, cl), "Balance2Fix-PairChar").start();
                        return;
                    }
                    if ("com.amazfit.balance2fix.QUERY_AGPS_0A".equals(action)) {
                        queryWatchAgpsConfigOnEndpoint0A(cl);
                        return;
                    }
                    if (MainActivity.ACTION_ONE_CLICK_AGPS.equals(action) || BridgeIpc.INTERNAL_AGPS.equals(action)) {
                        acknowledge(intent);
                        final int mode = normalizeAgpsMode(intent.getIntExtra(MainActivity.KEY_AGPS_FORMAT, sAgpsFormatMode));
                        new Thread(() -> runOneClickAgpsUpdateInService(ctx, cl, mode), "Balance2Fix-OneClickAgps").start();
                        return;
                    }
                    if (MainActivity.ACTION_INSTALL_ZPK.equals(action)) {
                        acknowledge(intent);
                        final byte[] devZipBytes = intent.getByteArrayExtra("zpk_device_zip_bytes");
                        final String appLabel = intent.getStringExtra("zpk_app_label");
                        new Thread(() -> runOfficialZeppDfuV5ZpkInstall(ctx, cl, devZipBytes, appLabel), "Balance2Fix-ZeppDfuV5").start();
                        return;
                    }
                    new Thread(() -> {
                        try {
                            dumpWatchGattAndMiBleStatus(ctx, cl, false);
                            loadRealLocationFromPrefs(cl);
                            if (isWeatherFixEnabled(cl)) {
                                // Trigger Weather Sync via auto-resolved weatherSyncClass (Lif8/Lhf8/Llf8)
                                Class<?> syncClass = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.weatherSyncClass : null, "if8", "lf8");
                                if (syncClass != null) {
                                    String autoTrig = sAutoTargets != null ? sAutoTargets.weatherTriggerMethod : null;
                                    String triggerMethod = null;
                                    boolean triggerTakesBool = true;
                                    if (autoTrig != null && hasMethod(syncClass, autoTrig, Context.class, boolean.class)) {
                                        triggerMethod = autoTrig;
                                    } else if (autoTrig != null && hasMethod(syncClass, autoTrig, Context.class)) {
                                        triggerMethod = autoTrig;
                                        triggerTakesBool = false;
                                    } else if (hasMethod(syncClass, "l", Context.class, boolean.class)) {
                                        triggerMethod = "l";
                                    } else if (hasMethod(syncClass, "l", Context.class)) {
                                        triggerMethod = "l";
                                        triggerTakesBool = false;
                                    } else if (hasMethod(syncClass, "k", Context.class, boolean.class)) {
                                        triggerMethod = "k";
                                    } else if (hasMethod(syncClass, "k", Context.class)) {
                                        triggerMethod = "k";
                                        triggerTakesBool = false;
                                    }
                                    if (triggerMethod != null) {
                                        for (Field f : syncClass.getDeclaredFields()) {
                                            if (f.getType() == syncClass) {
                                                f.setAccessible(true);
                                                Object singleton = f.get(null);
                                                if (singleton != null) {
                                                    if (triggerTakesBool) {
                                                        logInfo("Triggering WeatherSync singleton (" + syncClass.getName() + ")." + triggerMethod + "(ctx, true)...");
                                                        HookBridge.callMethod(singleton, triggerMethod, ctx, true);
                                                    } else {
                                                        logInfo("Triggering WeatherSync singleton (" + syncClass.getName() + ")." + triggerMethod + "(ctx)...");
                                                        HookBridge.callMethod(singleton, triggerMethod, ctx);
                                                    }
                                                    break;
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            if (isAgpsFixEnabled(cl)) {
                                sLastAgpsSyncTimestamp = 0L;
                                triggerAgpsUpdate(ctx, cl, true);
                            }
                        } catch (Throwable t) {
                            logError("ADB trigger sync failed", t);
                        }
                    }, "Balance2Fix-TriggerSync").start();
                }
            };
            IntentFilter filter = new IntentFilter();
            filter.addAction(ACTION_TRIGGER_SYNC);
            filter.addAction("com.amazfit.balance2fix.QUERY_AGPS_0A");
            filter.addAction(MainActivity.ACTION_ONE_CLICK_AGPS);
            filter.addAction(MainActivity.ACTION_INSTALL_ZPK);
            BridgeIpc.register(ctx, receiver, filter, BridgeIpc.COMMAND);
            IntentFilter internal = new IntentFilter(BridgeIpc.INTERNAL_AGPS);
            internal.addAction(ACTION_DUMP_GATT);
            internal.addAction(ACTION_PAIR_UNLOCK_CHAR);
            BridgeIpc.registerInternal(ctx, receiver, internal);
            sDebugReceiverRegistered = true;
            logInfo("Registered service broadcast receiver for SYNC, GATT, UNLOCK & ONE_CLICK_AGPS");
        } catch (Throwable t) {
            logError("registerDebugReceiverIfNeeded failed", t);
        }
    }

    // =========================================================================
    // 1. Hook GenericWeatherReceiver & UserPreferences Weather Data (Lre8 / Loe8)
    // =========================================================================
    private void hookGenericWeatherReceiver(final ClassLoader cl) {
        try {
            Class<?> receiverClass = findClassSafe(cl,
                    "com.mc.miband1.GenericWeatherReceiver",
                    "com.mc.miband1.weather.GenericWeatherReceiver");
            if (receiverClass != null) {
                if (hasMethod(receiverClass, "h", JSONObject.class)) {
                    HookBridge.findAndHookMethod(receiverClass, "h", JSONObject.class, new HookBridge.MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!isWeatherFixEnabled(cl)) return;
                            try {
                                JSONObject obj = (JSONObject) param.args[0];
                                if (obj != null) {
                                    captureWeatherLocation(obj);
                                    saveRealLocationToPrefs(sAppContext, cl, sLocation);
                                }
                            } catch (Throwable t) {
                                logError("Failed in GenericWeatherReceiver.h hook", t);
                            }
                        }
                    });
                }

                HookBridge.findAndHookMethod(receiverClass, "onReceive", Context.class, Intent.class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        Context ctx = (Context) param.args[0];
                        Intent intent = (Intent) param.args[1];
                        if (ctx != null && sAppContext == null) {
                            sAppContext = ctx.getApplicationContext();
                            loadModuleConfigFromPrefs(sAppContext, cl);
                            registerConfigReceiverIfNeeded(sAppContext, cl);
                            registerDebugReceiverIfNeeded(sAppContext, cl);
                        }
                        if (!isWeatherFixEnabled(cl)) return;
                        if (intent == null) return;
                        String weatherJson = intent.getStringExtra("WeatherJson");
                        if (weatherJson != null && !weatherJson.isEmpty()) {
                            try {
                                JSONObject obj = new JSONObject(weatherJson);
                                captureWeatherLocation(obj);
                            } catch (Throwable t) {
                                logError("Failed parsing WeatherJson in GenericWeatherReceiver", t);
                            }
                        }
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!isWeatherFixEnabled(cl)) return;
                        Context ctx = (Context) param.args[0];
                        if (ctx != null && sLocation.city != null) {
                            saveRealLocationToPrefs(ctx, cl, sLocation);
                            if (isAgpsFixEnabled(cl)) {
                                triggerAgpsUpdate(ctx, cl, false);
                            }
                        }
                    }
                });
                logInfo("Hooked GenericWeatherReceiver (" + receiverClass.getName() + ").onReceive & .h");
            }

            // Hook UserPreferences weather setter & getter dynamically (v24.1.2: wv/L7, v24.1.1: Vu/D7, v24.0.3: Du/w7)
            Class<?> userPrefsClass = findClassSafe(cl, "com.mc.miband1.model.UserPreferences");
            Class<?> weatherDataClass = resolveWeatherDataClass(cl);
            if (userPrefsClass != null && weatherDataClass != null) {
                Method setM = findUserPrefsWeatherSetter(userPrefsClass, weatherDataClass);
                Method getM = findUserPrefsWeatherGetter(userPrefsClass, weatherDataClass);
                String setWeatherMethod = setM != null ? setM.getName() : null;
                String getWeatherMethod = getM != null ? getM.getName() : null;

                if (setWeatherMethod != null) {
                    HookBridge.findAndHookMethod(userPrefsClass, setWeatherMethod, weatherDataClass, new HookBridge.MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!isWeatherFixEnabled(cl)) return;
                            Object weatherData = param.args[0];
                            if (weatherData == null) return;
                            try {
                                applyWeatherLocation(weatherData, cl, true);
                                syncHourly(weatherData, true);
                                sanitizeWeatherDataFeelsLike(weatherData);
                            } catch (Throwable t) {
                                logError("Error in UserPreferences." + setWeatherMethod + " hook", t);
                            }
                        }
                    });
                }

                if (getWeatherMethod != null) {
                    HookBridge.findAndHookMethod(userPrefsClass, getWeatherMethod, new HookBridge.MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!isWeatherFixEnabled(cl)) return;
                            Object weatherData = param.getResult();
                            if (weatherData == null) return;
                            try {
                                applyWeatherLocation(weatherData, cl, false);
                                syncHourly(weatherData, false);
                                sanitizeWeatherDataFeelsLike(weatherData);
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                }
                logInfo("Hooked UserPreferences." + setWeatherMethod + " & " + getWeatherMethod + " for weatherDataClass=" + weatherDataClass.getName());
            }

            // Hook WeatherSync singleton (auto-resolved: Ljn9 in v24.1.2, Lif8 in v24.1.1, Llf8 in older)
            String autoSyncCls = sAutoTargets != null ? sAutoTargets.weatherSyncClass : null;
            for (String syncClassName : new String[]{autoSyncCls, "jn9", "if8", "lf8"}) {
                if (syncClassName == null || syncClassName.isEmpty()) continue;
                Class<?> syncCand = findClassSafe(cl, syncClassName);
                if (syncCand == null) continue;
                String autoNeed = sAutoTargets != null ? sAutoTargets.weatherNeedSyncMethod : null;
                String needSyncMethod = (userPrefsClass != null && autoNeed != null && hasMethodWithReturn(syncCand, autoNeed, boolean.class, userPrefsClass)) ? autoNeed
                        : ((userPrefsClass != null && hasMethodWithReturn(syncCand, "j", boolean.class, userPrefsClass)) ? "j"
                        : ((userPrefsClass != null && hasMethodWithReturn(syncCand, "i", boolean.class, userPrefsClass)) ? "i" : null));

                String autoTrig = sAutoTargets != null ? sAutoTargets.weatherTriggerMethod : null;
                boolean twoArgTrigger = false;
                String syncTriggerMethod = null;
                if (autoTrig != null && hasMethod(syncCand, autoTrig, Context.class, boolean.class)) {
                    syncTriggerMethod = autoTrig;
                    twoArgTrigger = true;
                } else if (hasMethod(syncCand, "l", Context.class, boolean.class)) {
                    syncTriggerMethod = "l";
                    twoArgTrigger = true;
                } else if (hasMethod(syncCand, "k", Context.class, boolean.class)) {
                    syncTriggerMethod = "k";
                    twoArgTrigger = true;
                } else if (autoTrig != null && hasMethod(syncCand, autoTrig, Context.class)) {
                    syncTriggerMethod = autoTrig;
                } else if (hasMethod(syncCand, "l", Context.class)) {
                    syncTriggerMethod = "l";
                }

                if (needSyncMethod != null || syncTriggerMethod != null) {
                    if (needSyncMethod != null) {
                        HookBridge.findAndHookMethod(syncCand, needSyncMethod, userPrefsClass, new HookBridge.MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (isWeatherFixEnabled(cl)) param.setResult(false);
                            }
                        });
                    }
                    if (syncTriggerMethod != null) {
                        final String mSync = syncTriggerMethod;
                        final boolean hasForceArg = twoArgTrigger;
                        HookBridge.MethodHook trigHook = new HookBridge.MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                Context ctx = (Context) param.args[0];
                                if (ctx != null && sAppContext == null) {
                                    sAppContext = ctx.getApplicationContext();
                                    registerDebugReceiverIfNeeded(sAppContext, cl);
                                }
                                if (isWeatherFixEnabled(cl)) loadRealLocationFromPrefs(cl);
                                logInfo("[WeatherSync." + mSync + "] Starting weather sync"
                                        + (hasForceArg ? (" (force=" + param.args[1] + ")") : "")
                                        + ", realCity=" + sLocation.city + ", lat=" + sLocation.lat + ", lon=" + sLocation.lon);
                                if (ctx != null) {
                                    triggerAgpsUpdate(ctx, cl, false);
                                }
                            }
                        };
                        if (twoArgTrigger) {
                            HookBridge.findAndHookMethod(syncCand, syncTriggerMethod, Context.class, boolean.class, trigHook);
                        } else {
                            HookBridge.findAndHookMethod(syncCand, syncTriggerMethod, Context.class, trigHook);
                        }
                    }
                    logInfo("Hooked WeatherSync class: " + syncCand.getName() + "." + syncTriggerMethod
                            + (twoArgTrigger ? "(Context, boolean)" : "(Context)") + " & ." + needSyncMethod + "(UserPreferences)");
                    break;
                }
            }
        } catch (Throwable t) {
            logError("hookGenericWeatherReceiver failed", t);
        }
    }

    private static boolean hasFieldOfType(Class<?> cls, String name, Class<?> type) {
        if (cls == null || name == null) return false;
        try {
            Field f = cls.getDeclaredField(name);
            return type == null || f.getType() == type;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String resolveWeatherLonField(Class<?> weatherCls) {
        if (hasFieldOfType(weatherCls, "x", double.class)) return "x"; // v24.1.2 (Lom9)
        return "w"; // v24.1.1 / v24.0.3 (Loe8/Lre8)
    }

    private static String resolveWeatherCurrentField(Class<?> weatherCls) {
        if (hasFieldOfType(weatherCls, "y", boolean.class) && !hasFieldOfType(weatherCls, "z", ArrayList.class)) {
            return "z"; // v24.1.2 (Lom9.z = Lph1)
        }
        return "y"; // v24.1.1 (Loe8.y = Lv51)
    }

    private static String resolveWeatherDailyField(Class<?> weatherCls) {
        if (hasFieldOfType(weatherCls, "E", ArrayList.class)) return "E"; // v24.1.2 (Lom9.E = forecasts)
        return "z"; // v24.1.1 (Loe8.z = forecasts)
    }

    private static String resolveWeatherHourlyField(Class<?> weatherCls) {
        if (hasFieldOfType(weatherCls, "I", ArrayList.class)) return "I"; // v24.1.2 (Lom9.I = hourly)
        if (hasFieldOfType(weatherCls, "A", ArrayList.class)) return "A"; // v24.1.1 (Loe8.A = hourly)
        return null;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void sanitizeWeatherDataFeelsLike(Object weatherData) {
        if (weatherData == null) return;
        try {
            Class<?> wdCls = weatherData.getClass();
            Object currentCond = HookBridge.getObjectField(weatherData, resolveWeatherCurrentField(wdCls));
            if (currentCond != null) {
                fixU51FeelsLike(currentCond);
            }
            ArrayList dailyList = (ArrayList) HookBridge.getObjectField(weatherData, resolveWeatherDailyField(wdCls));
            if (dailyList != null) {
                while (dailyList.size() > 7) {
                    dailyList.remove(dailyList.size() - 1);
                }
                for (Object item : dailyList) {
                    fixU51FeelsLike(item);
                }
            }
            String hourlyField = resolveWeatherHourlyField(wdCls);
            ArrayList hourlyList = hourlyField != null ? (ArrayList) HookBridge.getObjectField(weatherData, hourlyField) : null;
            if (hourlyList != null && !hourlyList.isEmpty()) {
                Calendar nowCal = Calendar.getInstance();
                nowCal.set(Calendar.MINUTE, 0);
                nowCal.set(Calendar.SECOND, 0);
                nowCal.set(Calendar.MILLISECOND, 0);
                long currentHourSec = nowCal.getTimeInMillis() / 1000L;

                ArrayList trimmedHourly = new ArrayList(24);
                for (Object hItem : hourlyList) {
                    if (hItem == null) continue;
                    int epochSec = HookBridge.getIntField(hItem, "f");
                    if (epochSec == 0 || epochSec >= currentHourSec) {
                        trimmedHourly.add(hItem);
                        if (trimmedHourly.size() >= 24) {
                            break;
                        }
                    }
                }
                if (trimmedHourly.isEmpty()) {
                    for (int i = Math.max(0, hourlyList.size() - 24); i < hourlyList.size(); i++) {
                        Object hItem = hourlyList.get(i);
                        if (hItem != null) trimmedHourly.add(hItem);
                    }
                }
                if (hourlyList.size() != trimmedHourly.size()) {
                    hourlyList.clear();
                    hourlyList.addAll(trimmedHourly);
                }

                Object firstNonNull = null;
                for (Object hItem : hourlyList) {
                    if (hItem != null) { firstNonNull = hItem; break; }
                }
                if (firstNonNull != null) {
                    Class<?> hCls = firstNonNull.getClass();
                    // In v24.1.2 (Lc83): x=humidity, y=windSpeed, E=uvIndex (no feelsLike field);
                    // in v24.1.1 (Lzo2): w=humidity, x=windSpeed, E=feelsLike.
                    boolean isNewHourlySchema = hasFieldOfType(hCls, "y", float.class) && !hasFieldOfType(hCls, "w", float.class);
                    String hHumField = isNewHourlySchema ? "x" : "w";
                    String hWindField = isNewHourlySchema ? "y" : "x";
                    String hFeelsField = isNewHourlySchema ? null : "E";

                    float firstTemp = Float.NaN;
                    boolean allIdentical = true;
                    for (Object hItem : hourlyList) {
                        if (hItem == null) continue;
                        float temp = HookBridge.getFloatField(hItem, "i");
                        float hum = HookBridge.getFloatField(hItem, hHumField);
                        float wind = HookBridge.getFloatField(hItem, hWindField);
                        if (Float.isNaN(firstTemp)) {
                            firstTemp = temp;
                        } else if (Math.abs(temp - firstTemp) > 0.05f) {
                            allIdentical = false;
                        }
                        if (hFeelsField != null) {
                            float feels = HookBridge.getFloatField(hItem, hFeelsField);
                            if (Math.abs(feels) < 0.01f && Math.abs(temp) > 3.0f) {
                                double computed = computeApparentTemperature(
                                        temp,
                                        hum > 0 ? hum : 65.0,
                                        wind >= 0 ? wind : 5.0
                                );
                                HookBridge.setFloatField(hItem, hFeelsField, (float) computed);
                            }
                        }
                    }
                    if (allIdentical && hourlyList.size() > 1 && currentCond != null) {
                        float minT = HookBridge.getFloatField(currentCond, "i");
                        float maxT = HookBridge.getFloatField(currentCond, "q");
                        if (maxT > minT + 0.5f) {
                            double meanT = (minT + maxT) / 2.0;
                            double amp = (maxT - minT) / 2.0;
                            for (Object hItem : hourlyList) {
                                if (hItem == null) continue;
                                int epochSec = HookBridge.getIntField(hItem, "f");
                                Calendar cal = Calendar.getInstance();
                                if (epochSec > 0) cal.setTimeInMillis(epochSec * 1000L);
                                int hour = cal.get(Calendar.HOUR_OF_DAY);
                                double rad = ((hour - 14.0) / 24.0) * 2.0 * Math.PI;
                                float synthTemp = (float) (Math.round((meanT + amp * Math.cos(rad)) * 10.0) / 10.0);
                                HookBridge.setFloatField(hItem, "i", synthTemp);
                                if (hFeelsField != null) {
                                    float hum = HookBridge.getFloatField(hItem, hHumField);
                                    float wind = HookBridge.getFloatField(hItem, hWindField);
                                    HookBridge.setFloatField(hItem, hFeelsField, (float) computeApparentTemperature(
                                            synthTemp,
                                            hum > 0 ? hum : 65.0,
                                            wind >= 0 ? wind : 5.0
                                    ));
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void fixU51FeelsLike(Object u51) {
        if (u51 == null) return;
        try {
            Class<?> c = u51.getClass();
            boolean isNewDailySchema = hasFieldOfType(c, "p0", float.class) && hasFieldOfType(c, "M", float.class);
            String tempField = isNewDailySchema ? "x" : "w";
            String feelsField = isNewDailySchema ? "p0" : "L";
            String humField = isNewDailySchema ? "M" : "B";
            String windField = isNewDailySchema ? "N" : "C";

            float curT = HookBridge.getFloatField(u51, tempField);
            float minT = HookBridge.getFloatField(u51, "i");
            float maxT = HookBridge.getFloatField(u51, "q");
            double baseT = curT != 0 ? curT : ((minT != 0 && maxT != 0) ? (minT + maxT) / 2.0 : (maxT != 0 ? maxT : minT));
            float feels = HookBridge.getFloatField(u51, feelsField);
            float hum = HookBridge.getFloatField(u51, humField);
            float wind = HookBridge.getFloatField(u51, windField);
            if (Math.abs(feels) < 0.01f && Math.abs(baseT) > 3.0) {
                double computed = computeApparentTemperature(
                        baseT,
                        hum > 0 ? hum : 65.0,
                        wind >= 0 ? wind : 5.0
                );
                HookBridge.setFloatField(u51, feelsField, (float) computed);
            }
        } catch (Throwable ignored) {
        }
    }

    public static double computeApparentTemperature(double tempC, double humidityPct, double windKmh) {
        double rh = Math.max(0.0, Math.min(100.0, humidityPct));
        double wsMs = Math.max(0.0, windKmh) / 3.6;
        // Australian Apparent Temperature formula
        double e = (rh / 100.0) * 6.105 * Math.exp((17.27 * tempC) / (237.7 + tempC));
        double at = tempC + 0.33 * e - 0.70 * wsMs - 4.00;
        return Math.round(at * 10.0) / 10.0;
    }

    // =========================================================================
    // 2. Hook ModelXHelper Circular GNSS Cache Loop
    // =========================================================================
    private void hookModelXHelperCircularLoop(final ClassLoader cl) {
        try {
            Class<?> prefsStoreClass = findClassSafe(cl, "com.mc.miband1.modelXHelper.a", "uv5", "sv5", "rv5");
            if (prefsStoreClass == null) {
                Class<?> modelXHelperClass = findClassSafe(cl, "com.mc.miband1.model.modelXHelper");
                if (modelXHelperClass != null) {
                    try {
                        Field fA = modelXHelperClass.getDeclaredField("a");
                        prefsStoreClass = fA.getType();
                    } catch (Throwable ignored) {
                    }
                }
            }
            if (prefsStoreClass == null) {
                logError("Could not locate modelXHelper.a preference store class", null);
                return;
            }

            // CRITICAL: Force KEY_GNSS_ACTIVE_FLAG (6de38e8f-0c3c-445b-90fb-1a40d4b91572) to FALSE!
            // When this flag is true, Lnl5.a() overwrites our real coordinates & locationKey with the cached ",auto" GNSS key!
            if (hasMethod(prefsStoreClass, "b", String.class)) {
                HookBridge.findAndHookMethod(prefsStoreClass, "b", String.class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isWeatherFixEnabled(cl)) return;
                        String key = (String) param.args[0];
                        if (KEY_GNSS_ACTIVE_FLAG.equals(key)) {
                            param.setResult(false);
                        }
                    }
                });
            }

            if (hasMethod(prefsStoreClass, "m", String.class, boolean.class)) {
                HookBridge.findAndHookMethod(prefsStoreClass, "m", String.class, boolean.class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isWeatherFixEnabled(cl)) return;
                        String key = (String) param.args[0];
                        if (KEY_GNSS_ACTIVE_FLAG.equals(key)) {
                            param.args[1] = false;
                        }
                    }
                });
            }

            // c() reads KEY_GNSS_LOCATION_KEY ("ee7ca29f-0509-4d04-b50d-54c09456e830")
            if (hasMethod(prefsStoreClass, "c")) {
                HookBridge.findAndHookMethod(prefsStoreClass, "c", new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isWeatherFixEnabled(cl)) return;
                        param.setResult("");
                    }
                });
            }

            // g(String, String) reads string key from modelXHelper.a
            if (hasMethod(prefsStoreClass, "g", String.class, String.class)) {
                HookBridge.findAndHookMethod(prefsStoreClass, "g", String.class, String.class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isWeatherFixEnabled(cl)) return;
                        String key = (String) param.args[0];
                        if (KEY_GNSS_CITY_NAME.equals(key) || KEY_GNSS_CITY_NAME_LEGACY.equals(key)) {
                            String realCity = getRealCityName(cl);
                            if (realCity != null && !realCity.isEmpty()) {
                                param.setResult(realCity);
                            }
                        } else if (KEY_GNSS_LOCATION_KEY.equals(key)) {
                            param.setResult("");
                        }
                    }
                });
            }

            // l(String, String) writes string key to modelXHelper.a
            if (hasMethod(prefsStoreClass, "l", String.class, String.class)) {
                HookBridge.findAndHookMethod(prefsStoreClass, "l", String.class, String.class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isWeatherFixEnabled(cl)) return;
                        String key = (String) param.args[0];
                        if (KEY_GNSS_CITY_NAME.equals(key) || KEY_GNSS_CITY_NAME_LEGACY.equals(key)) {
                            String realCity = getRealCityName(cl);
                            if (realCity != null && !realCity.isEmpty()) {
                                param.args[1] = realCity;
                            }
                        } else if (KEY_GNSS_LOCATION_KEY.equals(key)) {
                            param.args[1] = "";
                        }
                    }
                });
            }

            logInfo("Hooked modelXHelper.a (" + prefsStoreClass.getName() + ") to block stale GNSS cache overwrite");
        } catch (Throwable t) {
            logError("hookModelXHelperCircularLoop failed", t);
        }
    }

    // =========================================================================
    // 3. Hook Place Model Builder (Lll5 in v24.1.1, Lnl5 / Lll5 / Lkl5 in older APKs)
    // =========================================================================
    private void hookKl5PlaceModel(final ClassLoader cl) {
        try {
            Class<?> userPrefsClass = findClassSafe(cl, "com.mc.miband1.model.UserPreferences");
            Class<?> placeClass = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.placeModelClass : null, "ll5", "nl5", "fl5", "kl5");
            if (placeClass == null || userPrefsClass == null) {
                logError("Could not find Lll5/Lnl5 place model class", null);
                return;
            }
            HookBridge.MethodHook placeHook = new HookBridge.MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (!isWeatherFixEnabled(cl)) return;
                    Object placeObj = param.getResult();
                    if (placeObj == null) return;
                    try {
                        String realCity = getRealCityName(cl);
                        double[] coords = getRealCoordinates(cl, param.args[0]);
                        String activeKey = (sActiveWatchLocationKey != null && !sActiveWatchLocationKey.isEmpty())
                                ? sActiveWatchLocationKey : "notify";

                        // Fields of Lll5 / Lnl5:
                        // a = locationKey, b = longitude, c = latitude, d = affiliation, e = name
                        if (coords == null) return;
                        HookBridge.setObjectField(placeObj, "a", activeKey);
                        String latStr = String.format(Locale.US, "%.6f", coords[0]);
                        String lonStr = String.format(Locale.US, "%.6f", coords[1]);
                        if (activeKey.endsWith(",auto")) {
                            String[] parts = activeKey.split(",");
                            if (parts.length >= 2) {
                                latStr = parts[0];
                                lonStr = parts[1];
                            }
                        }
                        HookBridge.setObjectField(placeObj, "c", latStr);
                        HookBridge.setObjectField(placeObj, "b", lonStr);
                        if (realCity != null && !realCity.isEmpty()) {
                            HookBridge.setObjectField(placeObj, "d", realCity);
                            HookBridge.setObjectField(placeObj, "e", realCity);
                        }
                        logInfo("[" + placeClass.getSimpleName() + ".a] Forced place model: key="
                                + HookBridge.getObjectField(placeObj, "a")
                                + ", name=" + HookBridge.getObjectField(placeObj, "e")
                                + ", lat=" + HookBridge.getObjectField(placeObj, "c")
                                + ", lon=" + HookBridge.getObjectField(placeObj, "b"));
                    } catch (Throwable t) {
                        logError("Error in " + placeClass.getSimpleName() + ".a hook", t);
                    }
                }
            };
            if (hasMethod(placeClass, "a", userPrefsClass, String.class, String.class)) {
                HookBridge.findAndHookMethod(placeClass, "a", userPrefsClass, String.class, String.class, placeHook);
                logInfo("Hooked Place Model builder: " + placeClass.getName() + ".a(UserPreferences, String, String)");
            } else if (hasMethod(placeClass, "a", userPrefsClass)) {
                HookBridge.findAndHookMethod(placeClass, "a", userPrefsClass, placeHook);
                logInfo("Hooked Place Model builder: " + placeClass.getName() + ".a(UserPreferences)");
            }
        } catch (Throwable t) {
            logError("hookKl5PlaceModel failed", t);
        }
    }

    // =========================================================================
    // 4. Hook BLE Weather Endpoint 14 (Lkf8 in v24.1.1, Lnf8 in v24.0.3)
    // =========================================================================
    private void hookBleWeatherEndpoint14(final ClassLoader cl) {
        try {
            Class<?> ep14Class = null;
            String autoEp14 = sAutoTargets != null ? sAutoTargets.endpoint14Class : null;
            for (String candName : new String[]{autoEp14, "kf8", "nf8", "jf8", "ud8", "tc8"}) {
                if (candName == null || candName.isEmpty()) continue;
                Class<?> c = findClassSafe(cl, candName);
                if (c != null && hasMethod(c, "w") && hasMethod(c, "v") && hasMethod(c, "j") && hasMethod(c, "l")) {
                    ep14Class = c;
                    break;
                }
            }
            if (ep14Class == null) {
                logError("CRITICAL: Could not find Endpoint 14 Weather Handler class (kf8/nf8)!", null);
                return;
            }
            sEndpoint14Class = ep14Class;

            // Discover companion classes & query method names dynamically by return type:
            // v24.1.1 Lkf8: u()->Llf8 (protocol), x()->Lmf8 (settings), w()->ArrayList (raw 0x05 cities)
            // v24.0.3 Lnf8: t()->Lof8 (protocol), w()->Lpf8 (settings), v()->ArrayList (raw 0x05 cities)
            Method mW = ep14Class.getDeclaredMethod("w");
            if (ArrayList.class.isAssignableFrom(mW.getReturnType()) && hasMethod(ep14Class, "x") && hasMethod(ep14Class, "u")) {
                sQueryProtocolMethodName = "u";
                sQuerySettingsMethodName = "x";
                sQueryCitiesMethodName = "w";
                sProtocolClass = ep14Class.getDeclaredMethod("u").getReturnType();
                sSettingsClass = ep14Class.getDeclaredMethod("x").getReturnType();
            } else {
                sQueryProtocolMethodName = "t";
                sQuerySettingsMethodName = "w";
                sQueryCitiesMethodName = "v";
                sProtocolClass = ep14Class.getDeclaredMethod("t").getReturnType();
                sSettingsClass = mW.getReturnType();
            }

            for (Field f : sSettingsClass.getDeclaredFields()) {
                if (f.getType() != Boolean.class && f.getType() != boolean.class) {
                    sCityClass = f.getType(); // Luo0
                    break;
                }
            }

            // Determine shifted method names between Lnf8 (v24.0.3) and Lkf8 (v24.1.1 / older)
            if (hasMethod(ep14Class, "B", sSettingsClass) && hasMethod(ep14Class, "C", sSettingsClass)) {
                // Lnf8 layout: B(Lpf8)=writeSettings, C(Lpf8)=fallbackWrite, D(Luo0)=verifyDefault, E(Lpf8)=checkGnssUnavail, F(CountDownLatch)=updateLatch, G(byte[])=sendRawBle
                sWriteSettingsMethodName = "B";
                sFallbackWriteMethodName = "C";
                sVerifyDefaultMethodName = "D";
                sCheckGnssUnavailMethodName = "E";
                sLatchUpdateMethodName = "F";
                sSendRawBleMethodName = "G";
            } else {
                // Lkf8 layout: A(Lmf8)=writeSettings, B(Lmf8)=fallbackWrite, C(Luo0)=verifyDefault, D(Lmf8)=checkGnssUnavail, E(CountDownLatch)=updateLatch, F(byte[])=sendRawBle
                sWriteSettingsMethodName = "A";
                sFallbackWriteMethodName = "B";
                sVerifyDefaultMethodName = "C";
                sCheckGnssUnavailMethodName = "D";
                sLatchUpdateMethodName = "E";
                sSendRawBleMethodName = "F";
            }

            logInfo("Resolved Endpoint 14 class=" + ep14Class.getName()
                    + ", settingsClass=" + sSettingsClass.getName()
                    + ", protocolClass=" + sProtocolClass.getName()
                    + ", cityClass=" + (sCityClass != null ? sCityClass.getName() : "null")
                    + ", query(proto=" + sQueryProtocolMethodName + ",settings=" + sQuerySettingsMethodName + ",cities=" + sQueryCitiesMethodName + ")"
                    + ", writeSettings=" + sWriteSettingsMethodName
                    + ", sendRawBle=" + sSendRawBleMethodName);

            // 4.1 Hook m(protocol, settings) -> ALWAYS return null so Notify NEVER enters the broken GNSS rename branch!
            if (hasMethod(ep14Class, "m", sProtocolClass, sSettingsClass)) {
                HookBridge.findAndHookMethod(ep14Class, "m", sProtocolClass, sSettingsClass, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isWeatherFixEnabled(cl)) return;
                        logInfo("[" + sEndpoint14Class.getSimpleName() + ".m] Blocking GNSS cache branch -> returning null");
                        param.setResult(null);
                    }
                });
            }

            // 4.2 Hook static D(Lmf8) / E(Lpf8) -> ALWAYS return false so Notify never aborts with "previously located GNSS city is temporarily unavailable"
            if (hasMethod(ep14Class, sCheckGnssUnavailMethodName, sSettingsClass)) {
                HookBridge.findAndHookMethod(ep14Class, sCheckGnssUnavailMethodName, sSettingsClass, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isWeatherFixEnabled(cl)) return;
                        param.setResult(false);
                    }
                });
            }

            // 4.3 Hook static n(Context, UserPreferences) -> ALWAYS return our real city name (truncated to 16 chars if needed)
            Class<?> userPrefsClass = findClassSafe(cl, "com.mc.miband1.model.UserPreferences");
            if (userPrefsClass != null && hasMethod(ep14Class, "n", Context.class, userPrefsClass)) {
                HookBridge.findAndHookMethod(ep14Class, "n", Context.class, userPrefsClass, new HookBridge.MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!isWeatherFixEnabled(cl)) return;
                        String realCity = getRealCityName(cl);
                        if (realCity != null && !realCity.isEmpty()) {
                            String truncated = realCity.length() > 16 ? realCity.substring(0, 16) : realCity;
                            param.setResult(truncated);
                            logInfo("[" + sEndpoint14Class.getSimpleName() + ".n] Resolved city name -> " + truncated);
                        }
                    }
                });
            }

            // 4.4 Hook x()/w() (queryWeatherSettings 0x0B) -> LOG the raw watch state and capture active GNSS locationKey (do NOT mutate b/c here!)
            HookBridge.findAndHookMethod(ep14Class, sQuerySettingsMethodName, new HookBridge.MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    Object res = param.getResult();
                    if (res != null) {
                        try {
                            Object bObj = HookBridge.getObjectField(res, "b");
                            String bId = getCityId(bObj);
                            if (bId != null && !bId.isEmpty()) {
                                sActiveWatchLocationKey = bId;
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                    logInfo("[" + sEndpoint14Class.getSimpleName() + "." + sQuerySettingsMethodName + "] Raw 0x0B Settings from Watch: " + formatSettingsObj(res));
                }
            });

            // 4.5 Hook writeSettings (B in Lnf8, A in Lkf8) -> Log exact 0x09 payload and result (NO destructive mutation!)
            HookBridge.findAndHookMethod(ep14Class, sWriteSettingsMethodName, sSettingsClass, new HookBridge.MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    logInfo("[" + sEndpoint14Class.getSimpleName() + "." + sWriteSettingsMethodName + "] 0x09 Write "
                            + formatSettingsObj(param.args[0]) + " -> result=" + param.getResult());
                }
            });

            // 4.6 Hook s(Luo0, boolean) -> Log exact 0x07 add/delete city call and result
            if (sCityClass != null && hasMethod(ep14Class, "s", sCityClass, boolean.class)) {
                HookBridge.findAndHookMethod(ep14Class, "s", sCityClass, boolean.class, new HookBridge.MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        logInfo("[" + sEndpoint14Class.getSimpleName() + ".s] 0x07 "
                                + (((Boolean) param.args[1]) ? "ADD" : "DEL") + " city="
                                + formatCityObj(param.args[0]) + " -> result=" + param.getResult());
                    }
                });
            }

            // 4.7 Hook j(), l(), and F(CountDownLatch) / E(CountDownLatch) -> Replace with our deterministic Single-City Sync!
            if (hasMethod(ep14Class, "j")) {
                HookBridge.findAndHookMethod(ep14Class, "j", new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isWeatherFixEnabled(cl)) return;
                        logInfo("[" + sEndpoint14Class.getSimpleName() + ".j] Intercepted deleteAdditionalCities -> running performSingleCityWeatherSync");
                        boolean ok = performSingleCityWeatherSync(param.thisObject, cl);
                        param.setResult(ok ? 1 : 0);
                    }
                });
            }

            HookBridge.findAndHookMethod(ep14Class, "l", new HookBridge.MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (!isWeatherFixEnabled(cl)) return;
                    logInfo("[" + sEndpoint14Class.getSimpleName() + ".l] Intercepted city sync -> running performSingleCityWeatherSync");
                    boolean ok = performSingleCityWeatherSync(param.thisObject, cl);
                    param.setResult(ok);
                }
            });

            if (hasMethod(ep14Class, sLatchUpdateMethodName, CountDownLatch.class)) {
                HookBridge.findAndHookMethod(ep14Class, sLatchUpdateMethodName, CountDownLatch.class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isWeatherFixEnabled(cl)) return;
                        CountDownLatch latch = (CountDownLatch) param.args[0];
                        try {
                            HookBridge.setObjectField(param.thisObject, "c", latch);
                        } catch (Throwable ignored) {
                        }
                        logInfo("[" + sEndpoint14Class.getSimpleName() + "." + sLatchUpdateMethodName + "] Intercepted latch city sync -> running performSingleCityWeatherSync");
                        try {
                            boolean ok = performSingleCityWeatherSync(param.thisObject, cl);
                            param.setResult(ok);
                        } finally {
                            if (latch != null) {
                                latch.countDown();
                            }
                        }
                    }
                });
            }

            // 4.8 Hook h() (background thread that sends empty settings after delay) -> block if our sync recently ran
            if (hasMethod(ep14Class, "h")) {
                HookBridge.findAndHookMethod(ep14Class, "h", new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isWeatherFixEnabled(cl)) return;
                        logInfo("[" + sEndpoint14Class.getSimpleName() + ".h] Blocked clear-settings background thread");
                        param.setResult(null);
                    }
                });
            }

            // 4.9 Hook o(BLEManager, String, HashMap) -> Inject "place" JSON into /weather/v6/ response & fix CBOR /weather/v5/
            Class<?> bleManagerClass = findClassSafe(cl, "com.mc.miband1.bluetooth.BLEManager", "com.mc.miband1.ble.BLEManager");
            String ep14HttpMethod = (sAutoTargets != null && sAutoTargets.endpoint14HttpMethod != null
                    && bleManagerClass != null && hasMethod(ep14Class, sAutoTargets.endpoint14HttpMethod, bleManagerClass, String.class, HashMap.class))
                    ? sAutoTargets.endpoint14HttpMethod : "o";
            if (bleManagerClass != null && hasMethod(ep14Class, ep14HttpMethod, bleManagerClass, String.class, HashMap.class)) {
                HookBridge.findAndHookMethod(ep14Class, ep14HttpMethod, bleManagerClass, String.class, HashMap.class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isWeatherFixEnabled(cl)) return;
                        try {
                            String path = (String) param.args[1];
                            @SuppressWarnings("unchecked")
                            HashMap<String, String> queryMap = (HashMap<String, String>) param.args[2];
                            if (queryMap != null && queryMap.containsKey("locationKey")) {
                                String reqKey = queryMap.get("locationKey");
                                if (reqKey != null && !reqKey.isEmpty()) {
                                    sActiveWatchLocationKey = reqKey;
                                }
                            } else if (path != null && path.startsWith("/weather/v")) {
                                String[] parts = path.split("/");
                                if (parts.length >= 6 && parts[4] != null && !parts[4].isEmpty()
                                        && parts[5] != null && !parts[5].isEmpty()) {
                                    sActiveWatchLocationKey = parts[4] + "," + parts[5] + ",auto";
                                }
                            }
                            if (path != null && path.startsWith("/weather/v6/") && queryMap != null) {
                                String ds = queryMap.get("datasets");
                                if (ds != null && !ds.contains("place")) {
                                    String expanded = ds + ",place";
                                    queryMap.put("datasets", expanded);
                                    logInfo("[" + sEndpoint14Class.getSimpleName() + ".o] Appended place to v6 datasets: '" + ds + "' -> '" + expanded + "'");
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!isWeatherFixEnabled(cl)) return;
                        String path = (String) param.args[1];
                        @SuppressWarnings("unchecked")
                        HashMap<String, String> queryMap = (HashMap<String, String>) param.args[2];
                        Object respWrapper = param.getResult(); // Ls86 / Lq86
                        if (respWrapper == null) return;
                        try {
                            Object bleMgr = param.args[0];
                            Context ctx = getBleManagerContext(bleMgr);
                            Class<?> userPrefsClass = findClassSafe(cl, "com.mc.miband1.model.UserPreferences");
                            Object prefs = (userPrefsClass != null && ctx != null)
                                    ? HookBridge.callStaticMethod(userPrefsClass, "getInstance", ctx)
                                    : null;
                            if (queryMap != null && queryMap.containsKey("locationKey")) {
                                String reqKey = queryMap.get("locationKey");
                                if (reqKey != null && !reqKey.isEmpty()) {
                                    sActiveWatchLocationKey = reqKey;
                                }
                            }
                            Class<?> v6WrapperClass = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.v6WrapperClass : null, "v86", "a96", "r86", "y86", "y76");
                            if (v6WrapperClass != null && v6WrapperClass.isInstance(respWrapper)) {
                                Object placeJson = buildPlaceJson(prefs, cl);
                                if (placeJson != null) {
                                    HookBridge.callMethod(respWrapper, "d", "place", placeJson);
                                    logInfo("[" + sEndpoint14Class.getSimpleName() + ".o] Injected place into v6 response (" + path + "): " + placeJson);
                                }
                            }
                        } catch (Throwable t) {
                            logError("Error in Endpoint 14 .o() afterHookedMethod", t);
                        }
                    }
                });
                logInfo("Hooked Endpoint 14 HTTP Weather Builder: " + ep14Class.getName() + ".o(" + bleManagerClass.getName() + ", String, HashMap)");
            } else {
                logError("Could not hook Endpoint 14 .o() - bleManagerClass=" + bleManagerClass, null);
            }

        } catch (Throwable t) {
            logError("hookBleWeatherEndpoint14 failed", t);
        }
    }

    // =========================================================================
    // 5. Core Single-City + Location Overwrite Sequence on Endpoint 14
    // =========================================================================
    private static synchronized boolean performSingleCityWeatherSync(Object ep14Instance, ClassLoader cl) {
        if (ep14Instance == null) return false;
        long now = System.currentTimeMillis();
        if (now - sLastSyncTimestamp < 4000L) {
            logInfo("[SingleCitySync] Skipping duplicate sync within 4s window");
            return true;
        }
        if (isHttpProxyBusyOrRecent(8000L)) {
            logInfo("[SingleCitySync] Skipping Endpoint 14 BLE commands because Watch HTTP Proxy (Lev5) is active or recently transferred");
            return true;
        }
        try {
            loadRealLocationFromPrefs(cl);

            // In Lnf8/Lkf8/Lln9 (extends baseEp), field 'b' is BLEManager; Context is field C (v24.1.2) or B (v24.1.1)
            Object bleMgr = null;
            Context ctx = sAppContext;
            try {
                bleMgr = HookBridge.getObjectField(ep14Instance, "b");
                if (bleMgr != null) {
                    Context c = getBleManagerContext(bleMgr);
                    if (c != null) ctx = c;
                }
            } catch (Throwable ignored) {
            }

            Class<?> userPrefsClass = findClassSafe(cl, "com.mc.miband1.model.UserPreferences");
            Object prefs = (userPrefsClass != null && ctx != null)
                    ? HookBridge.callStaticMethod(userPrefsClass, "getInstance", ctx)
                    : null;

            String rawCity = getRealCityName(cl);
            if ((rawCity == null || rawCity.isEmpty()) && prefs != null) {
                rawCity = callUserPrefsCity(prefs);
            }
            if ((rawCity == null || rawCity.isEmpty()) && prefs != null) {
                try {
                    Object w7 = callUserPrefsWeatherData(prefs, cl);
                    if (w7 != null) {
                        rawCity = (String) HookBridge.getObjectField(w7, "i");
                    }
                } catch (Throwable ignored) {
                }
            }
            if (rawCity == null || rawCity.trim().isEmpty()) {
                return false;
            }
            double[] coords = getRealCoordinates(cl, prefs);
            if (coords == null || bleMgr == null) return false;
            String cityName = rawCity.trim();
            if (cityName.length() > 16) {
                cityName = cityName.substring(0, 16);
            }

            logInfo("=== [SingleCitySync] START === targetCity='" + cityName + "', realLat=" + sLocation.lat + ", realLon=" + sLocation.lon);

            // 1. Query Protocol (0x01), Current Settings (0x0B), and Saved Cities (0x05)
            Object proto = HookBridge.callMethod(ep14Instance, sQueryProtocolMethodName);
            Object initSettings = HookBridge.callMethod(ep14Instance, sQuerySettingsMethodName);
            ArrayList<?> initCities = (ArrayList<?>) HookBridge.callMethod(ep14Instance, sQueryCitiesMethodName);

            logInfo("[SingleCitySync] INITIAL 0x01 Protocol: " + formatProtocolObj(proto));
            logInfo("[SingleCitySync] INITIAL 0x0B Settings: " + formatSettingsObj(initSettings));
            logInfo("[SingleCitySync] INITIAL 0x05 Cities (" + (initCities != null ? initCities.size() : 0) + "): " + formatCityList(initCities));

            Object initB = initSettings != null ? HookBridge.getObjectField(initSettings, "b") : null;
            Object initC = initSettings != null ? HookBridge.getObjectField(initSettings, "c") : null;
            String initBId = getCityId(initB);
            String initBName = getCityName(initB);
            String initCId = getCityId(initC);

            Class<?> fc2Class = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.bleRawSenderClass : null, "ac2", "gc2", "fc2", "cc2");
            if (fc2Class == null) return false;

            // 2. Purge any manual/saved cities in 0x05 ONLY if 0x05 is non-empty (keep BLE traffic minimal!)
            if (initCities != null && !initCities.isEmpty()) {
                for (Object cObj : initCities) {
                    if (cObj != null) {
                        HookBridge.callMethod(ep14Instance, "s", cObj, false);
                    }
                }
            }

            // 2.5 Send VirtualSensorModule (Endpoint 49 / 0x31, Lo2d0 in Zepp.apk) GNSS Location Packet!
            // On Zepp OS 3.5+ watches where supportLocatingViaGNSSCoordinate == true (Balance 2),
            // Zepp App skips 0x09 city sync and instead pushes phone GPS coordinates scaled by 3,000,000
            // to Endpoint 49 (VirtualSensorModule, cmd 0x03). This updates watch slot b (currentLocatedCity)
            // and triggers the watch to fetch /weather/v6/<lang>/<lat>/<lon>?datasets=...,place,...
            int latInt = (int) Math.round(coords[0] * 3000000.0);
            int lonInt = (int) Math.round(coords[1] * 3000000.0);
            String targetAutoId = String.format(Locale.US, "%.6f,%.6f,auto", latInt / 3000000.0, lonInt / 3000000.0);
            boolean needForcePlaceRefresh = (initBName == null || !cityName.equals(initBName)
                    || (initBId != null && !targetAutoId.equals(initBId)));
            sActiveWatchLocationKey = targetAutoId;

            String rawSendMethod = (sAutoTargets != null && sAutoTargets.bleRawSenderMethod != null) ? sAutoTargets.bleRawSenderMethod : "g";
            if (bleMgr != null && fc2Class != null) {
                try {
                    if (needForcePlaceRefresh) {
                        // Watch's cached GNSS city name (e.g. '興隆里') differs from target cityName ('信義商圈, 西村里').
                        // First send a +0.05 deg (~5.5km) offset coordinate to trip the watch's >1km GNSS distance filter,
                        // then send the exact real coordinate so the watch fetches datasets=place for the exact coordinate!
                        long nowMs = System.currentTimeMillis();
                        java.nio.ByteBuffer farBuf = java.nio.ByteBuffer.allocate(23).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                        farBuf.put((byte) 0x03);
                        farBuf.put((byte) 0x01);
                        farBuf.put((byte) 0x01);
                        farBuf.putInt(0);
                        farBuf.putLong(nowMs - 1000L);
                        farBuf.putInt(latInt + 150000);
                        farBuf.putInt(lonInt + 150000);
                        HookBridge.callStaticMethod(fc2Class, rawSendMethod, bleMgr, 49, null, farBuf.array(), false);
                        Thread.sleep(150L);
                    }

                    java.nio.ByteBuffer vsBuf = java.nio.ByteBuffer.allocate(23).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                    vsBuf.put((byte) 0x03); // Ln2d0.b command = 0x03 (push sensor data)
                    vsBuf.put((byte) 0x01); // list count = 1
                    vsBuf.put((byte) 0x01); // Luv30 sensor type = 1 (GNSS location)
                    vsBuf.putInt(0);        // flags = 0 (no altitude)
                    vsBuf.putLong(System.currentTimeMillis()); // timestampMs (8B LE)
                    vsBuf.putInt(latInt);   // latitude * 3,000,000 (4B LE)
                    vsBuf.putInt(lonInt);   // longitude * 3,000,000 (4B LE)
                    byte[] vsPayload = vsBuf.array();

                    Object vsRes = HookBridge.callStaticMethod(fc2Class, rawSendMethod, bleMgr, 49, null, vsPayload, false);
                    if (Boolean.FALSE.equals(vsRes)) return false;
                    logInfo("[SingleCitySync] Sent Endpoint 49 (VirtualSensor) GNSS location packet (forceRefresh="
                            + needForcePlaceRefresh + ") -> latInt=" + latInt
                            + ", lonInt=" + lonInt + ", targetAutoId='" + targetAutoId + "', res=" + vsRes);

                    Thread.sleep(350L);
                    if (!isHttpProxyBusyOrRecent(2000L)) {
                        Object afterVsSettings = HookBridge.callMethod(ep14Instance, sQuerySettingsMethodName);
                        logInfo("[SingleCitySync] AFTER Endpoint 49 0x0B Settings: " + formatSettingsObj(afterVsSettings));
                        if (afterVsSettings != null) {
                            Object newB = HookBridge.getObjectField(afterVsSettings, "b");
                            String newBId = getCityId(newB);
                            if (newBId != null && !newBId.isEmpty()) {
                                initB = newB;
                                initBId = newBId;
                            }
                        }
                    } else {
                        logInfo("[SingleCitySync] Watch HTTP Proxy immediately became active after Endpoint 49 GNSS packet!");
                    }
                } catch (Throwable t) {
                    logError("[SingleCitySync] Endpoint 49 VirtualSensor GNSS send failed", t);
                    return false;
                }
            }

            String chosenKey;
            if (initB != null && initBId != null && !initBId.isEmpty()) {
                chosenKey = targetAutoId;
                sActiveWatchLocationKey = chosenKey;
                if (!isHttpProxyBusyOrRecent(3000L) && needForcePlaceRefresh) {
                    Object targetGnss = newCityInstance(chosenKey, cityName);
                    boolean r06 = invokeWriteSettings(ep14Instance, newSettingsInstance(null, targetGnss, targetGnss));
                    boolean r04 = invokeWriteSettings(ep14Instance, newSettingsInstance(null, null, targetGnss));
                    if (!r06 || !r04) return false;
                    logInfo("[SingleCitySync] Updated GNSS/defaultCity (0x09) -> id='" + chosenKey + "', name='" + cityName
                            + "' (09_06=" + r06 + ", 09_04=" + r04 + ")");
                } else {
                    logInfo("[SingleCitySync] Skipping 0x09 writes (proxyBusyOrAlreadySynced, chosenKey='" + chosenKey + "', initBName='" + initBName + "')");
                }
            } else {
                // Slot b is empty -> provision single 'notify' city
                chosenKey = "notify";
                sActiveWatchLocationKey = chosenKey;
                Object targetNotify = newCityInstance("notify", cityName);
                boolean r07 = (Boolean) HookBridge.callMethod(ep14Instance, "s", targetNotify, true);
                boolean r04 = invokeWriteSettings(ep14Instance, newSettingsInstance(null, null, targetNotify));
                if (!r07 || !r04) return false;
                logInfo("[SingleCitySync] Provisioned single 'notify' city '" + cityName + "' -> 07_add=" + r07 + ", 09_04=" + r04);
            }

            sActiveWatchLocationKey = chosenKey;
            logInfo("[SingleCitySync] Active Watch LocationKey set to: '" + sActiveWatchLocationKey + "'");

            // 3. Send [0x12, 0x00] on Endpoint 1 to trigger immediate watch HTTP proxy weather fetch (/weather/v6/all)
            if (!isHttpProxyBusyOrRecent(5000L)) {
                try {
                    if (bleMgr != null && fc2Class != null) {
                        Object res = HookBridge.callStaticMethod(fc2Class, rawSendMethod, bleMgr, 1, null, new byte[]{0x12, 0x00}, false);
                        if (Boolean.FALSE.equals(res)) return false;
                        logInfo("[SingleCitySync] Sent [0x12, 0x00] on Endpoint 1 (bleMgr=" + bleMgr.getClass().getSimpleName() + ") -> " + res);
                    } else {
                        return false;
                    }
                } catch (Throwable t) {
                    logError("Failed sending [0x12, 0x00] trigger on Endpoint 1", t);
                    return false;
                }
            } else {
                logInfo("[SingleCitySync] Skipping [0x12, 0x00] trigger because Watch HTTP Proxy is already active");
            }

            // 4. Update settings hash & GNSS cache in modelXHelper.a so Notify knows city sync succeeded
            if (prefs != null) {
                try {
                    Class<?> modelXHelperClass = findClassSafe(cl,
                            "com.mc.miband1.modelXHelper.a",
                            "com.mc.miband1.model.modelXHelper");
                    if (modelXHelperClass != null) {
                        if (chosenKey.endsWith(",auto")) {
                            HookBridge.callStaticMethod(modelXHelperClass, "l", "ee7ca29f-0509-4d04-b50d-54c09456e830", chosenKey);
                            HookBridge.callStaticMethod(modelXHelperClass, "l", "55b48dd9-d16f-4b02-b971-cdc155fc6b7e", cityName);
                            HookBridge.callStaticMethod(modelXHelperClass, "m", "6de38e8f-0c3c-445b-90fb-1a40d4b91572", true);
                        }
                        String hash = (String) HookBridge.callStaticMethod(ep14Instance.getClass(), "i", prefs);
                        if (hash != null) {
                            HookBridge.callStaticMethod(modelXHelperClass, "l", "d8fdf7ac-b858-4b6d-b582-878962001bac", hash);
                            HookBridge.callStaticMethod(modelXHelperClass, "l", "849f2cf3-a86e-4399-9516-435a30477179", hash);
                        }
                    }
                } catch (Throwable ignored) {
                }
            }

            final Object ep14Ref = ep14Instance;
            new Thread(() -> {
                try {
                    Thread.sleep(10000L);
                    waitHttpProxyIdle(cl, 8000L);
                    Object verifySettings = HookBridge.callMethod(ep14Ref, sQuerySettingsMethodName);
                    logInfo("[WeatherGnssSettingsRefresh] Post-HTTP 0x0B Settings on Watch: " + formatSettingsObj(verifySettings));
                } catch (Throwable ignored) {
                }
            }, "Balance2Fix-Verify0x0B").start();

            sLastSyncTimestamp = System.currentTimeMillis();
            logInfo("=== [SingleCitySync] COMPLETE ===");
            return true;
        } catch (Throwable t) {
            logError("performSingleCityWeatherSync failed", t);
            return false;
        }
    }

    private static Object newCityInstance(String id, String name) {
        if (sCityClass == null) return null;
        try {
            Constructor<?> c = sCityClass.getDeclaredConstructor(String.class, String.class);
            c.setAccessible(true);
            return c.newInstance(id, name);
        } catch (Throwable t) {
            logError("newCityInstance failed", t);
            return null;
        }
    }

    private static Object newSettingsInstance(Boolean a, Object b, Object c) {
        if (sSettingsClass == null || sCityClass == null) return null;
        try {
            Constructor<?> ctor = sSettingsClass.getDeclaredConstructor(Boolean.class, sCityClass, sCityClass);
            ctor.setAccessible(true);
            return ctor.newInstance(a, b, c);
        } catch (Throwable t) {
            logError("newSettingsInstance failed", t);
            return null;
        }
    }

    private static boolean invokeWriteSettings(Object ep14Instance, Object settingsObj) {
        if (ep14Instance == null || settingsObj == null) return false;
        try {
            Object res = HookBridge.callMethod(ep14Instance, sWriteSettingsMethodName, settingsObj);
            return res instanceof Boolean && (Boolean) res;
        } catch (Throwable t) {
            logError("invokeWriteSettings failed", t);
            return false;
        }
    }

    private static String getCityId(Object cityObj) {
        if (cityObj == null) return null;
        try {
            return (String) HookBridge.getObjectField(cityObj, "a");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String getCityName(Object cityObj) {
        if (cityObj == null) return null;
        try {
            return (String) HookBridge.getObjectField(cityObj, "b");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String formatCityObj(Object cityObj) {
        if (cityObj == null) return "null";
        return "{id='" + getCityId(cityObj) + "', name='" + getCityName(cityObj) + "'}";
    }

    private static String formatSettingsObj(Object settingsObj) {
        if (settingsObj == null) return "null";
        try {
            Object a = HookBridge.getObjectField(settingsObj, "a");
            Object b = HookBridge.getObjectField(settingsObj, "b");
            Object c = HookBridge.getObjectField(settingsObj, "c");
            return "{a=" + a + ", b=" + formatCityObj(b) + ", c=" + formatCityObj(c) + "}";
        } catch (Throwable ignored) {
            return String.valueOf(settingsObj);
        }
    }

    private static String formatProtocolObj(Object protoObj) {
        if (protoObj == null) return "null";
        try {
            Object a = HookBridge.getObjectField(protoObj, "a");
            Object b = HookBridge.getObjectField(protoObj, "b");
            return "{version=" + a + ", supported=" + b + "}";
        } catch (Throwable ignored) {
            return String.valueOf(protoObj);
        }
    }

    private static String formatCityList(List<?> list) {
        if (list == null) return "null";
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(formatCityObj(list.get(i)));
        }
        sb.append("]");
        return sb.toString();
    }

    // =========================================================================
    // 6. Hook Weather v6 JSON Builder (Lq38 in v24.1.1, Lz38 in v24.0.3, Lmh7 in older APK)
    // =========================================================================
    private void hookPlaceJsonBuilder(final ClassLoader cl) {
        try {
            Class<?> userPrefsClass = findClassSafe(cl, "com.mc.miband1.model.UserPreferences");
            Class<?> weatherDataClass = resolveWeatherDataClass(cl);
            Class<?> u51Class = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.dailyWeatherU51Class : null, "v51", "u51");
            Class<?> builderClass = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.placeJsonBuilderClass : null, "q38", "z38", "wf", "mh7", "lg7");

            if (builderClass == null || userPrefsClass == null) {
                logError("Could not find Weather v6 JSON Builder class (q38/z38/wf/mh7)", null);
                return;
            }

            // 6.1 Hook place JSON builder: auto-resolved or D(UserPreferences, String) / E / t
            String autoPlaceMethod = sAutoTargets != null ? sAutoTargets.placeJsonMethod : null;
            String placeMethodName = null;
            if (autoPlaceMethod != null && hasMethod(builderClass, autoPlaceMethod, userPrefsClass, String.class)) {
                placeMethodName = autoPlaceMethod;
            } else if (hasMethod(builderClass, "D", userPrefsClass, String.class)) {
                placeMethodName = "D";
            }
            if (placeMethodName != null) {
                final String pm2 = placeMethodName;
                HookBridge.findAndHookMethod(builderClass, placeMethodName, userPrefsClass, String.class, new HookBridge.MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!isWeatherFixEnabled(cl)) return;
                        Object place = buildPlaceJson(param.args[0], cl);
                        if (place != null) {
                            param.setResult(place);
                            logInfo("[" + builderClass.getSimpleName() + "." + pm2 + "] Built place JSON: " + place);
                        }
                    }
                });
            } else {
                placeMethodName = (autoPlaceMethod != null && hasMethod(builderClass, autoPlaceMethod, userPrefsClass)) ? autoPlaceMethod
                        : (hasMethod(builderClass, "E", userPrefsClass) ? "E"
                        : (hasMethod(builderClass, "t", userPrefsClass) ? "t" : null));
                if (placeMethodName != null) {
                    final String pm = placeMethodName;
                    HookBridge.findAndHookMethod(builderClass, placeMethodName, userPrefsClass, new HookBridge.MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!isWeatherFixEnabled(cl)) return;
                            Object place = buildPlaceJson(param.args[0], cl);
                            if (place != null) {
                                param.setResult(place);
                                logInfo("[" + builderClass.getSimpleName() + "." + pm + "] Built place JSON: " + place);
                            }
                        }
                    });
                }
            }

            // 6.2 Hook hourly forecast JSON builder: x(UserPreferences, Loe8) in Lq38, z(UserPreferences, Lre8) in Lz38, p in Lmh7
            // AND hourlyAirQuality builder: u(Loe8) in Lq38, w(Lre8) in Lz38
            if (weatherDataClass != null) {
                String hourlyMethodName = hasMethod(builderClass, "x", userPrefsClass, weatherDataClass) ? "x"
                        : (hasMethod(builderClass, "z", userPrefsClass, weatherDataClass) ? "z"
                        : (hasMethod(builderClass, "p", userPrefsClass, weatherDataClass) ? "p" : null));
                if (hourlyMethodName != null) {
                    final String hm = hourlyMethodName;
                    HookBridge.findAndHookMethod(builderClass, hourlyMethodName, userPrefsClass, weatherDataClass, new HookBridge.MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!isWeatherFixEnabled(cl)) return;
                            Object weatherData = param.args[1];
                            if (weatherData == null) return;
                            try {
                                syncHourly(weatherData, false);
                                sanitizeWeatherDataFeelsLike(weatherData);
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                }

                String aqMethodName = hasMethod(builderClass, "u", weatherDataClass) ? "u"
                        : (hasMethod(builderClass, "w", weatherDataClass) ? "w" : null);
                if (aqMethodName != null) {
                    HookBridge.findAndHookMethod(builderClass, aqMethodName, weatherDataClass, new HookBridge.MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!isWeatherFixEnabled(cl)) return;
                            Object weatherData = param.args[0];
                            if (weatherData == null) return;
                            try {
                                sanitizeWeatherDataFeelsLike(weatherData);
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                }
            }

            // 6.3 Hook single-hour fallback builder: auto-resolved or h/i/g/f(UserPreferences, u51, rf8, double, long)
            Class<?> rf8Class = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.weatherHelperRf8Class : null, "of8", "rf8", "nf8");
            if (u51Class != null && rf8Class != null) {
                String autoFallback = sAutoTargets != null ? sAutoTargets.fallbackHourMethod : null;
                String fallbackHourMethod = (autoFallback != null && hasMethod(builderClass, autoFallback, userPrefsClass, u51Class, rf8Class, double.class, long.class)) ? autoFallback
                        : (hasMethod(builderClass, "h", userPrefsClass, u51Class, rf8Class, double.class, long.class) ? "h"
                        : (hasMethod(builderClass, "i", userPrefsClass, u51Class, rf8Class, double.class, long.class) ? "i"
                        : (hasMethod(builderClass, "g", userPrefsClass, u51Class, rf8Class, double.class, long.class) ? "g"
                        : (hasMethod(builderClass, "f", userPrefsClass, u51Class, rf8Class, double.class, long.class) ? "f" : null))));
                if (fallbackHourMethod != null) {
                    HookBridge.findAndHookMethod(builderClass, fallbackHourMethod,
                            userPrefsClass, u51Class, rf8Class, double.class, long.class, new HookBridge.MethodHook() {
                                @Override
                                protected void beforeHookedMethod(MethodHookParam param) {
                                    if (!isWeatherFixEnabled(cl)) return;
                                    fixU51FeelsLike(param.args[1]);
                                }
                            });
                }
            }

            // 6.4 Hook single-hour JSON item builder dynamically (s in Lnm3 v24.1.2, w in Lq38 v24.1.1, y in Lz38)
            Class<?>[] singleHourParams = new Class<?>[]{
                    long.class, String.class, double.class, double.class, double.class,
                    int.class, int.class, double.class, Double.class, Double.class, double.class, boolean.class
            };
            String singleHourMethod = null;
            for (Method dm : builderClass.getDeclaredMethods()) {
                if (java.util.Arrays.equals(dm.getParameterTypes(), singleHourParams)) {
                    singleHourMethod = dm.getName();
                    break;
                }
            }
            if (singleHourMethod != null) {
                HookBridge.findAndHookMethod(builderClass, singleHourMethod,
                        long.class, String.class, double.class, double.class, double.class,
                        int.class, int.class, double.class, Double.class, Double.class, double.class, boolean.class,
                        new HookBridge.MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (!isWeatherFixEnabled(cl)) return;
                                double humRatio = (Double) param.args[2];
                                double humPct = humRatio <= 1.0 ? humRatio * 100.0 : humRatio;
                                double temp = (Double) param.args[4];
                                double wind = (Double) param.args[7];
                                Double feels = (Double) param.args[8];
                                if (feels == null || (Math.abs(feels) < 0.01 && Math.abs(temp) > 3.0)) {
                                    param.args[8] = Double.valueOf(computeApparentTemperature(
                                            temp,
                                            humPct > 0 ? humPct : 65.0,
                                            wind >= 0 ? wind : 5.0
                                    ));
                                }
                            }
                        });
            }

            logInfo("Hooked Weather v6 JSON Builder: " + builderClass.getName() + " (place=" + placeMethodName + ", singleHour=" + singleHourMethod + ")");
        } catch (Throwable t) {
            logError("hookPlaceJsonBuilder failed", t);
        }
    }

    public static Object buildPlaceJson(Object userPrefs, ClassLoader cl) {
        try {
            loadRealLocationFromPrefs(cl);
            String cityName = getRealCityName(cl);
            if ((cityName == null || cityName.isEmpty()) && userPrefs != null) {
                cityName = callUserPrefsCity(userPrefs);
            }
            if (cityName == null || cityName.trim().isEmpty()) {
                return null;
            }
            double[] coords = getRealCoordinates(cl, userPrefs);
            if (coords == null) return null;
            double lat = coords[0];
            double lon = coords[1];

            String locKey = (sActiveWatchLocationKey != null && !sActiveWatchLocationKey.isEmpty())
                    ? sActiveWatchLocationKey : "notify";

            String latStr = String.format(Locale.US, "%.6f", lat);
            String lonStr = String.format(Locale.US, "%.6f", lon);
            if (locKey.endsWith(",auto")) {
                String[] parts = locKey.split(",");
                if (parts.length >= 2) {
                    latStr = parts[0];
                    lonStr = parts[1];
                }
            }

            Class<?> jsonObjClass = findClassSafe(cl, "com.google.gson.JsonObject");
            if (jsonObjClass == null) return null;
            Object place = jsonObjClass.getDeclaredConstructor().newInstance();
            String addPropName = hasMethod(jsonObjClass, "r", String.class, String.class) ? "r" : "addProperty";
            Method addProp = jsonObjClass.getDeclaredMethod(addPropName, String.class, String.class);
            addProp.setAccessible(true);
            // Exact schema of Lq38.D / Lz38.E: locationKey, longitude, latitude, affiliation, name, countryCode=null (JsonNull.f)
            addProp.invoke(place, "locationKey", locKey);
            addProp.invoke(place, "longitude", lonStr);
            addProp.invoke(place, "latitude", latStr);
            addProp.invoke(place, "affiliation", cityName);
            addProp.invoke(place, "name", cityName);
            addProp.invoke(place, "countryCode", null);
            return place;
        } catch (Throwable t) {
            logError("buildPlaceJson failed", t);
            return null;
        }
    }

    // =========================================================================
    // 7. Hook BLE HTTP Proxy (Lzu5 in v24.1.1, Lev5 in v24.0.3, Lcv5 in older APK)
    // =========================================================================
    private void hookBleHttpProxy(final ClassLoader cl) {
        try {
            Class<?> proxyClass = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.bleHttpProxyClass : null, "zu5", "ev5", "wu5", "cv5");
            if (proxyClass == null) {
                logError("Could not find BLE HTTP Proxy class (zu5/ev5/wu5/cv5)", null);
                return;
            }
            Class<?> xpClass = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.bleDevicePacketClass : null, "xp");
            if (xpClass != null && hasMethod(proxyClass, "f", xpClass, int.class, byte[].class)) {
                HookBridge.findAndHookMethod(proxyClass, "f", xpClass, int.class, byte[].class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        byte[] data = (byte[]) param.args[2];
                        if (data != null && data.length > 1 && data[0] == 1) {
                            sLastHttpProxyTimeMs = System.currentTimeMillis();
                            logInfo("[" + proxyClass.getSimpleName() + ".f] Watch HTTP Proxy Request (id=" + data[1] + ", bytes=" + data.length + ")");
                        }
                    }
                });
                logInfo("Hooked BLE HTTP Proxy: " + proxyClass.getName() + ".f(Lxp, int, byte[])");
            } else if (hasMethod(proxyClass, "h", byte.class, String.class, String.class, java.util.LinkedHashMap.class)) {
                HookBridge.findAndHookMethod(proxyClass, "h",
                        byte.class, String.class, String.class, java.util.LinkedHashMap.class,
                        new HookBridge.MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                sLastHttpProxyTimeMs = System.currentTimeMillis();
                                byte reqId = (Byte) param.args[0];
                                String method = (String) param.args[1];
                                String url = (String) param.args[2];
                                logInfo("[" + proxyClass.getSimpleName() + ".h] Watch HTTP Proxy Request (id=" + reqId + "): " + method + " " + url);
                            }
                        });
                logInfo("Hooked BLE HTTP Proxy: " + proxyClass.getName() + ".h()");
            }
            String respSendMethod = hasMethod(proxyClass, "k", int.class, int.class, byte[].class) ? "k"
                    : (hasMethod(proxyClass, "m", int.class, int.class, byte[].class) ? "m" : null);
            if (respSendMethod != null) {
                final String rm = respSendMethod;
                HookBridge.findAndHookMethod(proxyClass, respSendMethod, int.class, int.class, byte[].class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        sActiveHttpProxyCount.incrementAndGet();
                        sLastHttpProxyTimeMs = System.currentTimeMillis();
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        sActiveHttpProxyCount.decrementAndGet();
                        sLastHttpProxyTimeMs = System.currentTimeMillis();
                        byte[] body = (byte[]) param.args[2];
                        logInfo("[" + proxyClass.getSimpleName() + "." + rm + "] Watch HTTP Proxy Response BLE transfer finished (reqId="
                                + param.args[0] + ", status=" + param.args[1] + ", bytes=" + (body != null ? body.length : 0)
                                + ") -> result=" + param.getResult());
                    }
                });
                logInfo("Hooked BLE HTTP Proxy response sender: " + proxyClass.getName() + "." + respSendMethod + "(int, int, byte[])");
            } else {
                Class<?> respClass = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.httpRespClass : null, "n86", "s86", "j86", "q86");
                if (respClass != null && hasMethod(proxyClass, "m", respClass)) {
                    HookBridge.findAndHookMethod(proxyClass, "m", respClass, new HookBridge.MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            sActiveHttpProxyCount.incrementAndGet();
                            sLastHttpProxyTimeMs = System.currentTimeMillis();
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            sActiveHttpProxyCount.decrementAndGet();
                            sLastHttpProxyTimeMs = System.currentTimeMillis();
                            logInfo("[" + proxyClass.getSimpleName() + ".m] Watch HTTP Proxy Response BLE transfer finished -> result=" + param.getResult());
                        }
                    });
                    logInfo("Hooked BLE HTTP Proxy response sender: " + proxyClass.getName() + ".m(" + respClass.getName() + ")");
                }
            }
        } catch (Throwable t) {
            logError("hookBleHttpProxy failed", t);
        }
    }

    private static boolean isHttpProxyBusyOrRecent(long quietWindowMs) {
        if (sActiveHttpProxyCount.get() > 0) return true;
        long elapsed = System.currentTimeMillis() - sLastHttpProxyTimeMs;
        return sLastHttpProxyTimeMs > 0L && elapsed >= 0L && elapsed < quietWindowMs;
    }

    private static void waitHttpProxyIdle(ClassLoader cl, long timeoutMs) {
        try {
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                if (!isHttpProxyBusyOrRecent(3000L)) return;
                Thread.sleep(200L);
            }
        } catch (Throwable ignored) {
        }
    }

    // =========================================================================
    // 8. Hook WeatherActivity Manual Update UI Click (WeatherActivity.p0 in v24.1.1, Ldy/Lse8 in older APKs)
    // =========================================================================
    private void hookWeatherActivityUI(final ClassLoader cl) {
        try {
            Class<?> weatherActClass = findClassSafe(cl, "com.mc.miband1.ui.weather.WeatherActivity");
            String autoWaMethod = sAutoTargets != null ? sAutoTargets.weatherActivityManualUpdateMethod : null;
            String weatherActManualMethod = (weatherActClass != null && autoWaMethod != null && hasMethod(weatherActClass, autoWaMethod)) ? autoWaMethod
                    : ((weatherActClass != null && hasMethod(weatherActClass, "q0")) ? "q0"
                    : ((weatherActClass != null && hasMethod(weatherActClass, "p0")) ? "p0"
                    : ((weatherActClass != null && hasMethod(weatherActClass, "n0")) ? "n0" : null)));
            if (weatherActClass != null && weatherActManualMethod != null) {
                final String wm = weatherActManualMethod;
                HookBridge.findAndHookMethod(weatherActClass, weatherActManualMethod, new HookBridge.MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            if (param.thisObject instanceof Context) {
                                Context ctx = (Context) param.thisObject;
                                logInfo("[WeatherActivity." + wm + "] Manual update clicked -> triggering AGPS update & location reload");
                                loadRealLocationFromPrefs(cl);
                                triggerAgpsUpdate(ctx, cl, false);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
                logInfo("Hooked WeatherActivity manual update method: WeatherActivity." + weatherActManualMethod + "()");
                return;
            }
            Class<?> clickClass = findClassSafe(cl, "dy", "se8", "cd8");
            if (clickClass != null && hasMethod(clickClass, "onClick", android.view.View.class)) {
                HookBridge.findAndHookMethod(clickClass, "onClick", android.view.View.class, new HookBridge.MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            Object target = HookBridge.getObjectField(param.thisObject, "i");
                            if (target != null && target.getClass().getName().endsWith("WeatherActivity")) {
                                Context ctx = (Context) target;
                                logInfo("[WeatherActivity] Manual update button clicked -> triggering AGPS update & location reload");
                                loadRealLocationFromPrefs(cl);
                                triggerAgpsUpdate(ctx, cl, false);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
                logInfo("Hooked WeatherActivity click handler: " + clickClass.getName());
            }
        } catch (Throwable t) {
            logError("hookWeatherActivityUI failed", t);
        }
    }

    // =========================================================================
    // 9. Hook Internal Dispatcher & Logger (Lv38 in v24.1.1, Le48/Lb48 in older APKs)
    // =========================================================================
    private void hookBroadcastFailureOverride(final ClassLoader cl) {
        try {
            Class<?> dispatcherClass = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.localBroadcastClass : null, "v38", "w38", "e48", "b48");
            if (dispatcherClass == null) return;

            // Reset retry throttling when Notify reports a failure
            String autoBm = sAutoTargets != null ? sAutoTargets.localBroadcastMethod : null;
            String strBroadcastMethod = (autoBm != null && hasMethod(dispatcherClass, autoBm, Context.class, String.class)) ? autoBm
                    : (hasMethod(dispatcherClass, "h2", Context.class, String.class) ? "h2"
                    : (hasMethod(dispatcherClass, "r2", Context.class, String.class) ? "r2"
                    : (hasMethod(dispatcherClass, "s2", Context.class, String.class) ? "s2" : null)));
            if (strBroadcastMethod != null) {
                final String bm = strBroadcastMethod;
                HookBridge.findAndHookMethod(dispatcherClass, strBroadcastMethod, Context.class, String.class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isWeatherFixEnabled(cl)) return;
                        String action = (String) param.args[1];
                        if (ACTION_NOTIFY_WEATHER_FAILED_UUID.equals(action)
                                || "com.mc.miband.weatherUpdateFailed".equals(action)) {
                            sLastSyncTimestamp = 0L; // Allow retry without masking the failure.
                        }
                    }
                });
            }

            if (hasMethod(dispatcherClass, "g2", Context.class, Intent.class)) {
                HookBridge.findAndHookMethod(dispatcherClass, "g2", Context.class, Intent.class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isWeatherFixEnabled(cl)) return;
                        Intent intent = (Intent) param.args[1];
                        if (intent == null) return;
                        String action = intent.getAction();
                        if (ACTION_NOTIFY_WEATHER_FAILED_UUID.equals(action)
                                || "com.mc.miband.weatherUpdateFailed".equals(action)) {
                            sLastSyncTimestamp = 0L;
                        }
                    }
                });
            }

            logInfo("Hooked internal broadcast dispatcher: " + dispatcherClass.getName() + " (strBroadcast=" + strBroadcastMethod + ")");
        } catch (Throwable t) {
            logError("hookBroadcastFailureOverride failed", t);
        }
    }

    // =========================================================================
    // 10. Automatic AGPS Sync via Notify's Internal Broadcast Dispatcher (Le48 / Lb48 / Lw38)
    // =========================================================================
    private static void triggerAgpsUpdate(final Context context, final ClassLoader cl, final boolean force) {
        if (context == null || !isAgpsFixEnabled(cl)) return;
        long now = System.currentTimeMillis();
        if (!force && (now - sLastAgpsSyncTimestamp < AGPS_SYNC_INTERVAL_MS)) {
            long minsAgo = (now - sLastAgpsSyncTimestamp) / 60000L;
            logInfo("[AGPS] Skipping automatic AGPS update (last updated " + minsAgo + " mins ago)");
            return;
        }
        sLastAgpsSyncTimestamp = now;

        new Thread(() -> {
            try {
                // Wait 20s so weather HTTP proxy sync AND the 15s WeatherGnssSettingsRefresh readback finish before starting AGPS file transfer
                Thread.sleep(20000L);
                waitHttpProxyIdle(cl, 10000L);
                if (!isAgpsFixEnabled(cl)) return;
                Intent work = new Intent(BridgeIpc.INTERNAL_AGPS).setPackage(TARGET_PACKAGE);
                work.putExtra(MainActivity.KEY_AGPS_FORMAT, sAgpsFormatMode);
                BridgeIpc.sendInternal(context, work);
            } catch (Throwable t) {
                logError("[AGPS] Failed to trigger automatic AGPS update", t);
            }
        }, "Balance2Fix-AgpsTrigger").start();
    }

    // =========================================================================
    // Helper Methods: Real City & Coordinates Resolution
    // =========================================================================
    private static boolean validCoordinates(double lat, double lon) {
        return Math.abs(lat) <= 90 && Math.abs(lon) <= 180 && (lat != 0 || lon != 0);
    }

    private static void rememberLocation(String city, double lat, double lon) {
        if (city == null || city.trim().isEmpty()) return;
        city = city.trim();
        WeatherLocation current = sLocation;
        boolean changed = !city.equals(current.city);
        if (changed) {
            sHourly = null;
            sActiveWatchLocationKey = "notify";
        }
        if (validCoordinates(lat, lon)) sLocation = new WeatherLocation(city, lat, lon);
        else if (changed) sLocation = new WeatherLocation(city, null, null);
    }

    private static void captureWeatherLocation(JSONObject obj) {
        if (obj.isNull("location")) return;
        sWeatherWriteUntil = android.os.SystemClock.elapsedRealtime() + 30_000L;
        rememberLocation(obj.optString("location", ""), obj.optDouble("latitude", Double.NaN),
                obj.optDouble("longitude", Double.NaN));
    }

    private static void applyWeatherLocation(Object data, ClassLoader cl, boolean writing) {
        String lonField = resolveWeatherLonField(data.getClass());
        String city = (String) HookBridge.getObjectField(data, "i");
        double lat = HookBridge.getDoubleField(data, "q");
        double lon = HookBridge.getDoubleField(data, lonField);
        WeatherLocation cached = sLocation;
        if (city != null && !city.trim().isEmpty()) {
            // A read during an external weather update can still return the previous snapshot.
            long now = android.os.SystemClock.elapsedRealtime();
            if (writing || cached.city == null || (cached.lat == null && city.trim().equals(cached.city))
                    || now >= sWeatherWriteUntil) {
                if (writing) sWeatherWriteUntil = now + 30_000L;
                rememberLocation(city, lat, lon);
                if (writing) saveRealLocationToPrefs(sAppContext, cl, sLocation);
            }
        } else if (cached.city != null && !validCoordinates(lat, lon)) {
            HookBridge.setObjectField(data, "i", cached.city);
            if (cached.lat != null) {
                HookBridge.setDoubleField(data, "q", cached.lat);
                HookBridge.setDoubleField(data, lonField, cached.lon);
            }
        }
    }

    private static String getRealCityName(ClassLoader cl) {
        loadRealLocationFromPrefs(cl);
        return sLocation.city;
    }

    private static double[] getRealCoordinates(ClassLoader cl, Object userPrefs) {
        WeatherLocation location = sLocation;
        if (location.lat != null) return new double[]{location.lat, location.lon};
        if (location.city != null && android.os.SystemClock.elapsedRealtime() < sWeatherWriteUntil) return null;
        return callUserPrefsLatLon(userPrefs);
    }

    private static final ThreadLocal<Boolean> sLoadingLocation = new ThreadLocal<>();

    private static void loadRealLocationFromPrefs(ClassLoader cl) {
        if (sAppContext == null || Boolean.TRUE.equals(sLoadingLocation.get())) return;
        sLoadingLocation.set(true);
        try {
            Class<?> userPrefsClass = findClassSafe(cl, "com.mc.miband1.model.UserPreferences");
            Object prefs = userPrefsClass == null ? null
                    : HookBridge.callStaticMethod(userPrefsClass, "getInstance", sAppContext);
            if (prefs != null) {
                try {
                    Object weather = callUserPrefsWeatherData(prefs, cl);
                    if (weather != null) applyWeatherLocation(weather, cl, false);
                } catch (Throwable ignored) {}
            }
            SharedPreferences sp = getNotifySharedPrefs(cl);
            if (sp != null && sLocation.lat == null) {
                String city = sp.getString("balance2_real_city", null);
                if (city != null && (sLocation.city == null || sLocation.city.equals(city))) {
                    rememberLocation(city,
                            Double.longBitsToDouble(sp.getLong("balance2_real_lat", 0L)),
                            Double.longBitsToDouble(sp.getLong("balance2_real_lon", 0L)));
                }
                if (sLocation.city == null) rememberLocation(sp.getString("weather_city", null), 0, 0);
            }
            if (sLocation.city == null && prefs != null) rememberLocation(callUserPrefsCity(prefs), 0, 0);
        } catch (Throwable ignored) {
        } finally {
            sLoadingLocation.remove();
        }
    }

    private static void saveRealLocationToPrefs(Context ctx, ClassLoader cl, WeatherLocation location) {
        String city = location.city;
        if (city == null) return;
        Double lat = location.lat, lon = location.lon;
        try {
            if (ctx != null && sAppContext == null) {
                sAppContext = ctx.getApplicationContext();
            }
            SharedPreferences sp = getNotifySharedPrefs(cl);
            if (sp != null) {
                SharedPreferences.Editor ed = sp.edit();
                if (city != null && !city.isEmpty()) {
                    ed.putString("balance2_real_city", city);
                    ed.putString("weather_city", city);
                    ed.putString("weather_city_display", city);
                }
                if (lat != null && lon != null) {
                    ed.putLong("balance2_real_lat", Double.doubleToRawLongBits(lat));
                    ed.putLong("balance2_real_lon", Double.doubleToRawLongBits(lon));
                } else {
                    ed.remove("balance2_real_lat").remove("balance2_real_lon");
                }
                ed.apply();
            }
        } catch (Throwable ignored) {
        }
    }

    // =========================================================================
    // 10B. Complete Zepp OS 6 AGPS Pipeline Fix (Luv, Ley, Lku8, Ls6, Lxm6, UpdateFirmwareActivity)
    // =========================================================================
    private void hookAgpsFixPipeline(final ClassLoader cl) {
        try {
            // 1. Hook UpdateFirmwareActivity AGPS type method dynamically (n0()I in v24.1.2, p0()I in v24.1.1)
            Class<?> updFwClass = findClassSafe(cl, "com.mc.miband1.ui.updateFirmware.UpdateFirmwareActivity");
            String updFwTypeMethod = null;
            if (updFwClass != null) {
                if (hasMethodWithReturn(updFwClass, "p0", int.class)) {
                    updFwTypeMethod = "p0";
                } else if (hasMethodWithReturn(updFwClass, "n0", int.class)) {
                    updFwTypeMethod = "n0";
                } else {
                    for (Method dm : updFwClass.getDeclaredMethods()) {
                        if (dm.getParameterTypes().length == 0 && dm.getReturnType() == int.class) {
                            updFwTypeMethod = dm.getName();
                            break;
                        }
                    }
                }
            }
            if (updFwClass != null && updFwTypeMethod != null) {
                final String ufm = updFwTypeMethod;
                HookBridge.findAndHookMethod(updFwClass, updFwTypeMethod, new HookBridge.MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!isAgpsFixEnabled(cl)) return;
                        Integer res = (Integer) param.getResult();
                        if (res == null || res == 1) {
                            param.setResult(AGPS_MODE_EPO);
                            logInfo("[UpdateFirmwareActivity." + ufm + "] Overrode legacy CEP (1) -> 2 (Zepp OS 6 UIHH ELPO/EPO)");
                        }
                    }
                });
            }

            // 2. Hook auto-resolved fwRecvClass (Lmj4.b / Llj4.d) in UpdateFirmwareActivity so ProgressDialog R updates 0%->100% and dismisses cleanly
            Class<?> fwRecvClass = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.fwRecvClass : null, "mj4", "lj4");
            String fwRecvMethod = (fwRecvClass != null && hasMethod(fwRecvClass, "b", Context.class, Intent.class)) ? "b"
                    : ((fwRecvClass != null && hasMethod(fwRecvClass, "d", Context.class, Intent.class)) ? "d" : null);
            if (fwRecvClass != null && fwRecvMethod != null) {
                String resolvedTargetField = "mj4".equals(fwRecvClass.getSimpleName()) ? "b" : "c";
                try {
                    for (Field f : fwRecvClass.getDeclaredFields()) {
                        if (f.getType() == Object.class) {
                            resolvedTargetField = f.getName();
                            break;
                        }
                    }
                } catch (Throwable ignored) {
                }
                final String targetFieldName = resolvedTargetField;
                HookBridge.findAndHookMethod(fwRecvClass, fwRecvMethod, Context.class, Intent.class, new HookBridge.MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!isAgpsFixEnabled(cl)) return;
                        try {
                            Intent intent = (Intent) param.args[1];
                            if (intent == null) return;
                            String action = intent.getAction();
                            Object target = HookBridge.getObjectField(param.thisObject, targetFieldName);
                            if (target == null || !target.getClass().getName().endsWith("UpdateFirmwareActivity")) {
                                return;
                            }
                            android.app.ProgressDialog pd = null;
                            try {
                                for (Field pdf : target.getClass().getDeclaredFields()) {
                                    if (!java.lang.reflect.Modifier.isStatic(pdf.getModifiers())
                                            && android.app.ProgressDialog.class.isAssignableFrom(pdf.getType())) {
                                        pdf.setAccessible(true);
                                        pd = (android.app.ProgressDialog) pdf.get(target);
                                        break;
                                    }
                                }
                            } catch (Throwable ignored) {
                            }
                            if (pd == null) {
                                try {
                                    pd = (android.app.ProgressDialog) HookBridge.getObjectField(target, "R");
                                } catch (Throwable ignored) {
                                }
                            }
                            if (ACTION_NOTIFY_FW_PROGRESS_UUID.equals(action) || "com.mc.miband.firmware.progress".equals(action)) {
                                int pct = intent.hasExtra("progress")
                                        ? intent.getIntExtra("progress", 0)
                                        : intent.getIntExtra("52dba2e7-52ff-4cfa-a5ac-e25c554ba544", 0);
                                if (pd != null && pd.isShowing()) {
                                    pd.setIndeterminate(false);
                                    pd.setMax(100);
                                    pd.setProgress(pct);
                                    pd.setMessage("正在透過藍牙傳送 AGPS 星曆至手錶: " + pct + "%");
                                }
                            } else if (ACTION_NOTIFY_FW_DONE_UUID.equals(action)
                                    || ACTION_NOTIFY_FW_KO_UUID.equals(action)
                                    || "com.mc.miband.firmware.done".equals(action)
                                    || "com.mc.miband.firmwareKO".equals(action)) {
                                if (pd != null && pd.isShowing()) {
                                    pd.dismiss();
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
                logInfo("Hooked UpdateFirmwareActivity receiver: " + fwRecvClass.getName() + "." + fwRecvMethod + "(Context, Intent)");
            }

            // 3. Hook auto-resolved agpsPackerClass (Lsv.c / Luv.d) -> Prepare valid Zepp OS 6 UIHH (EPO/LTO)
            final Class<?> uvClass = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.agpsPackerClass : null, "sv", "uv");
            String autoPackM = sAutoTargets != null ? sAutoTargets.agpsPackMethod : null;
            String agpsPackMethod = (uvClass != null && autoPackM != null && hasMethodWithReturn(uvClass, autoPackM, java.io.File.class, Context.class)) ? autoPackM
                    : ((uvClass != null && hasMethodWithReturn(uvClass, "c", java.io.File.class, Context.class)) ? "c"
                    : ((uvClass != null && hasMethodWithReturn(uvClass, "d", java.io.File.class, Context.class)) ? "d" : null));
            if (uvClass != null && agpsPackMethod != null) {
                final String pm = agpsPackMethod;
                HookBridge.findAndHookMethod(uvClass, agpsPackMethod, Context.class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isAgpsFixEnabled(cl)) return;
                        Context ctx = (Context) param.args[0];
                        if (ctx == null) ctx = sAppContext;
                        // The one-click path has already prepared the file for this dispatch.
                        java.io.File prepared = TRANSFERS.preparedFile();
                        if (prepared != null) {
                            param.setResult(prepared);
                            return;
                        }
                        long id = TRANSFERS.beginAgps();
                        if (id == 0) {
                            param.setResult(null);
                            return;
                        }
                        try {
                            java.io.File uihFile = prepareZeppOs6AgpsUihFile(ctx, cl);
                            if (uihFile != null && uihFile.exists() && uihFile.length() > 32) {
                                logInfo("[" + uvClass.getSimpleName() + "." + pm + "] Prepared valid Zepp OS 6 UIHH AGPS file: "
                                        + uihFile.getAbsolutePath() + " (" + uihFile.length() + " bytes)");
                                if (!TRANSFERS.ready(id, uihFile)) {
                                    param.setResult(null);
                                    return;
                                }
                                scheduleTransferTimeout(id, cl);
                                param.setResult(uihFile);
                            } else {
                                TRANSFERS.finishAgps(id);
                                logError("[" + uvClass.getSimpleName() + "." + pm + "] prepareZeppOs6AgpsUihFile returned null/empty -> broadcasting firmwareKO to prevent UI hang", null);
                                broadcastFirmwareKo(ctx, cl);
                                param.setResult(null);
                            }
                        } catch (Throwable t) {
                            TRANSFERS.finishAgps(id);
                            logError("[" + uvClass.getSimpleName() + "." + pm + "] Exception in Zepp OS 6 AGPS packer", t);
                            broadcastFirmwareKo(ctx, cl);
                            param.setResult(null);
                        }
                    }
                });
                logInfo("Hooked " + uvClass.getName() + "." + agpsPackMethod + "(Context) for Zepp OS 6 ELPO/EPO UIHH packaging");
            }

            // 3b. Hook Notify v24.1.2+ UIHH validator (Le49.b([B)Le49;) so valid ELPO containers (tags 0x95~0x98,
            //     which Notify's Lf49 enum omits) aren't rejected as "Invalid AGPS container" before Endpoint 0x42 handshake
            Class<?> uihhParserClass = resolveTargetClass(cl,
                    sAutoTargets != null ? sAutoTargets.agpsUihhParserClass : null, "e49", null);
            String uihhParseMethod = (sAutoTargets != null && sAutoTargets.agpsUihhParseMethod != null)
                    ? sAutoTargets.agpsUihhParseMethod : "b";
            if (uihhParserClass != null && hasMethod(uihhParserClass, uihhParseMethod, byte[].class)) {
                final Class<?> finalParserClass = uihhParserClass;
                final String finalParseMethod = uihhParseMethod;
                HookBridge.findAndHookMethod(uihhParserClass, uihhParseMethod, byte[].class, new HookBridge.MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!isAgpsFixEnabled(cl)) return;
                        if (param.getResult() != null) return;
                        try {
                            byte[] data = (byte[]) param.args[0];
                            if (data != null && data.length > 42
                                    && data[0] == 'U' && data[1] == 'I' && data[2] == 'H' && data[3] == 'H'
                                    && data[32] == 1) {
                                int firstTag = data[33] & 0xFF;
                                if (firstTag >= 0x95 && firstTag <= 0x98
                                        && validatedAgpsMode(data, false) == AGPS_MODE_ELPO) {
                                    java.lang.reflect.Constructor<?> ctor = finalParserClass.getDeclaredConstructor();
                                    ctor.setAccessible(true);
                                    Object accepted = ctor.newInstance();
                                    param.setResult(accepted);
                                    logInfo("[" + finalParserClass.getSimpleName() + "." + finalParseMethod
                                            + "] Accepted Zepp OS 6 ELPO UIHH container (tag=0x"
                                            + Integer.toHexString(firstTag) + ", " + data.length + "B) for Endpoint 0x42 transfer");
                                }
                            }
                        } catch (Throwable t) {
                            logError("[AGPS] UIHH validator ELPO bypass failed", t);
                        }
                    }
                });
                logInfo("Hooked " + uihhParserClass.getName() + "." + uihhParseMethod + "([B) to allow Zepp OS 6 ELPO (0x95~0x98) UIHH containers");
            }

            // 4. Hook auto-resolved agpsPackerClass.<sendMethod> (BLEManager, File, s6) to request HIGH connection priority, log MTU, and track progress
            Class<?> bleMgrClass = findClassSafe(cl, "com.mc.miband1.bluetooth.BLEManager");
            Class<?> s6Class = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.agpsEndpointS6Class : null, "s6");
            String autoSendM = sAutoTargets != null ? sAutoTargets.agpsSendMethod : null;
            String agpsSendMethod = (uvClass != null && bleMgrClass != null && s6Class != null && autoSendM != null && hasMethod(uvClass, autoSendM, bleMgrClass, java.io.File.class, s6Class)) ? autoSendM
                    : ((uvClass != null && bleMgrClass != null && s6Class != null && hasMethod(uvClass, "h", bleMgrClass, java.io.File.class, s6Class)) ? "h"
                    : ((uvClass != null && bleMgrClass != null && s6Class != null && hasMethod(uvClass, "i", bleMgrClass, java.io.File.class, s6Class)) ? "i" : null));
            if (uvClass != null && agpsSendMethod != null) {
                final String sm = agpsSendMethod;
                HookBridge.findAndHookMethod(uvClass, agpsSendMethod, bleMgrClass, java.io.File.class, s6Class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isAgpsFixEnabled(cl)) return;
                        Object bleMgr = param.args[0];
                        java.io.File f = (java.io.File) param.args[1];
                        if (f != null && f.exists()) {
                            // Notify can also initiate an update from its own firmware UI.
                            long id = TRANSFERS.beginSend();
                            if (id == 0) {
                                Class<?> ret = ((Method) param.method).getReturnType();
                                param.setResult(ret == boolean.class ? Boolean.FALSE : null);
                                return;
                            }
                            scheduleTransferTimeout(id, cl);
                            sCurrentAgpsTotalBytes = (int) f.length();
                            sAgpsTransferStartMs = System.currentTimeMillis();
                            sLoggedAgpsBleParams = false;
                            sLastAgpsInstallStatus = -1;
                            sLastProgressBroadcastMs = 0L;
                            int currentMtu = -1;
                            try {
                                if (bleMgr != null) {
                                    // Bypass 120s S0/V0 cooldown so CONNECTION_PRIORITY_HIGH (1) activates immediately
                                    for (String cdField : new String[]{"F1", "D1"}) {
                                        try {
                                            HookBridge.setLongField(bleMgr, cdField, 0L);
                                            break;
                                        } catch (Throwable ignored) {
                                        }
                                    }
                                    if (hasMethod(bleMgr.getClass(), "W0", int.class, boolean.class, boolean.class)) {
                                        HookBridge.callMethod(bleMgr, "W0", 1, false, true);
                                    } else if (hasMethod(bleMgr.getClass(), "S0", int.class, boolean.class)) {
                                        HookBridge.callMethod(bleMgr, "S0", 1, false);
                                    } else if (hasMethod(bleMgr.getClass(), "V0", int.class, boolean.class)) {
                                        HookBridge.callMethod(bleMgr, "V0", 1, false);
                                    } else {
                                        android.bluetooth.BluetoothGatt gatt = getBluetoothGattFromBleManager(bleMgr);
                                        if (gatt != null) {
                                            gatt.requestConnectionPriority(android.bluetooth.BluetoothGatt.CONNECTION_PRIORITY_HIGH);
                                        }
                                    }
                                    currentMtu = getNegotiatedBleMtu(bleMgr, -1);
                                }
                            } catch (Throwable t) {
                                logError("[" + uvClass.getSimpleName() + "." + sm + "] Failed to boost BLE connection priority", t);
                            }
                            logInfo("[" + uvClass.getSimpleName() + "." + sm + "] Starting BLE AGPS transfer (agps://upgrade): size=" + sCurrentAgpsTotalBytes
                                    + " bytes, mtu=" + currentMtu + ", connPriority=HIGH");
                            notifyAgpsProgress(sAppContext, cl, 1, "🛰️ 正在透過藍牙高速傳送 AGPS 星曆至手錶: 1% (0/" + (sCurrentAgpsTotalBytes / 1024) + " KB)", false, true);
                        }
                    }
                });
                logInfo("Hooked " + uvClass.getName() + "." + agpsSendMethod + "(BLEManager, File, Ls6) for fast AGPS transfer");
            }

            // 4b. CRITICAL FIX: Hook BLEManager.B1 [v24.1.2] / x1 [v24.1.1] / C1 [v24.0.3] (BluetoothGattCharacteristic, byte[], int) -> use mode=2 (NO 600ms sleep!)
            String bleWriteMethod = (bleMgrClass != null && hasMethod(bleMgrClass, "B1", android.bluetooth.BluetoothGattCharacteristic.class, byte[].class, int.class)) ? "B1"
                    : ((bleMgrClass != null && hasMethod(bleMgrClass, "x1", android.bluetooth.BluetoothGattCharacteristic.class, byte[].class, int.class)) ? "x1"
                    : ((bleMgrClass != null && hasMethod(bleMgrClass, "C1", android.bluetooth.BluetoothGattCharacteristic.class, byte[].class, int.class)) ? "C1" : null));
            if (bleMgrClass != null && bleWriteMethod != null) {
                final String wm = bleWriteMethod;
                HookBridge.findAndHookMethod(bleMgrClass, bleWriteMethod, android.bluetooth.BluetoothGattCharacteristic.class, byte[].class, int.class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isAgpsFixEnabled(cl)) return;
                        try {
                            android.bluetooth.BluetoothGattCharacteristic ch = (android.bluetooth.BluetoothGattCharacteristic) param.args[0];
                            if (ch != null && ch.getUuid() != null) {
                                String u = ch.getUuid().toString();
                                // Only force mode=2 (zero 600ms sleep) on Zepp OS 6 bulk file transfer characteristics (Lgt8.a/b = 00000023/00000024).
                                // Do NOT force mode=2 on 00000016/00000017 (encrypted control channel used by Endpoint 0x42 [0x03,len] at 12% and Endpoint 0xA0 HA bridge),
                                // because mode=2 bypasses J1 lock and sets a 40ms timeout that causes intermittent stalls before CONNECTION_PRIORITY_HIGH!
                                if (u.startsWith("00000023-") || u.startsWith("00000024-")) {
                                    int origMode = (Integer) param.args[2];
                                    int props = ch.getProperties();
                                    boolean supportsNoResp = (props & android.bluetooth.BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0;
                                    if (supportsNoResp && ch.getWriteType() != android.bluetooth.BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) {
                                        ch.setWriteType(android.bluetooth.BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE);
                                    }
                                    if (origMode == 0 || origMode == 1) {
                                        // Mode 2 bypasses BOTH ReentrantLock and Thread.sleep(600) per packet!
                                        param.args[2] = 2;
                                    }
                                    if (!sLoggedAgpsBleParams) {
                                        sLoggedAgpsBleParams = true;
                                        logInfo("[BLEManager." + wm + "] Fast BLE config uuid=" + u
                                                + ", props=0x" + Integer.toHexString(props)
                                                + ", writeType=" + ch.getWriteType()
                                                + ", origMode=" + origMode + " -> forcedMode=" + param.args[2]);
                                    }
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
                logInfo("Hooked BLEManager." + bleWriteMethod + " to use mode=2 (zero 600ms sleep) + WRITE_TYPE_NO_RESPONSE on Zepp OS 6 file transfer characteristics");
            }

            // 4b-2. Hook auto-resolved agpsWaitQn7Class (Lvn7 / Lqn7).l(long) so mode=2's 40ms ConditionVariable timeout won't abort under brief BLE jitter
            Class<?> qn7Class = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.agpsWaitQn7Class : null, "vn7", "qn7");
            if (qn7Class != null && hasMethod(qn7Class, "l", long.class)) {
                HookBridge.findAndHookMethod(qn7Class, "l", long.class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isAgpsFixEnabled(cl)) return;
                        long timeoutMs = (Long) param.args[0];
                        if (timeoutMs > 0L && timeoutMs <= 100L) {
                            param.args[0] = 3000L;
                        }
                    }
                });
                logInfo("Hooked " + qn7Class.getName() + ".l(long) to relax 40ms fast-write timeout to 3000ms safety ceiling");
            }

            // 4c. Hook auto-resolved ou8 / mu8 to prevent Main Thread monitor contention and premature 5s chunk timeout
            Class<?> ou8Class = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.agpsTransferOu8Class : null, "ou8");
            // v24.1.1 Lou8: active transfer = field g (Lp22), last timestamp = field i (long)
            // v24.0.3 Lou8: active transfer = field h (Lu22), last timestamp = field j (long)
            String resolvedTsField = "j";
            String resolvedTransferField = "h";
            if (ou8Class != null) {
                try {
                    Field fI = ou8Class.getDeclaredField("i");
                    if (fI.getType() == long.class) {
                        resolvedTsField = "i";
                        resolvedTransferField = "g";
                    }
                } catch (Throwable ignored) {
                }
            }
            final String ou8TsField = resolvedTsField;
            final String ou8TransferField = resolvedTransferField;

            final String ou8SendMethod = (ou8Class != null && hasMethod(ou8Class, "k")) ? "k"
                    : ((ou8Class != null && hasMethod(ou8Class, "j")) ? "j" : null);
            if (ou8Class != null) {
                if (ou8SendMethod != null) {
                    HookBridge.findAndHookMethod(ou8Class, ou8SendMethod, new HookBridge.MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                HookBridge.setLongField(param.thisObject, ou8TsField, System.currentTimeMillis());
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                }
                if (hasMethod(ou8Class, "c", java.util.UUID.class, byte[].class)) {
                    HookBridge.findAndHookMethod(ou8Class, "c", java.util.UUID.class, byte[].class, new HookBridge.MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                byte[] data = (byte[]) param.args[1];
                                if (data != null && data.length > 0 && (data[0] & 0xFF) == 0x13) {
                                    logInfo("[Lou8.c] Watch chunk ACK: status=" + (data.length > 1 ? data[1] : -1)
                                            + ", seq=" + (data.length > 2 ? (data[2] & 0xFF) : -1)
                                            + ", hex=" + bytesToHex(data));
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                }
            }
            Class<?> mu8Class = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.agpsTimeoutMu8Class : null, "mu8");
            if (mu8Class != null && ou8Class != null && hasMethod(mu8Class, "run")) {
                final Class<?> finalOu8Class = ou8Class;
                HookBridge.findAndHookMethod(mu8Class, "run", new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isAgpsFixEnabled(cl)) return;
                        try {
                            // Locate ou8 reference field dynamically (v24.1.2 merged Lc52 uses Object x; v24.1.1 Lmu8 uses w)
                            Object ou8 = null;
                            for (Field f : param.thisObject.getClass().getDeclaredFields()) {
                                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                                f.setAccessible(true);
                                Object val = f.get(param.thisObject);
                                if (val != null && finalOu8Class.isInstance(val)) {
                                    ou8 = val;
                                    break;
                                }
                            }
                            if (ou8 != null) {
                                Object activeTransfer = HookBridge.getObjectField(ou8, ou8TransferField);
                                long lastJ = HookBridge.getLongField(ou8, ou8TsField);
                                long elapsed = System.currentTimeMillis() - lastJ;
                                if (activeTransfer != null && lastJ > 0L && elapsed < 35000L) {
                                    // Transfer is still active; reschedule timeout without acquiring synchronized(ou8) on Main Thread!
                                    Object t22 = HookBridge.getObjectField(ou8, "a");
                                    if (t22 != null) {
                                        android.os.Handler h = null;
                                        for (Class<?> c = t22.getClass(); c != null && c != Object.class && h == null; c = c.getSuperclass()) {
                                            for (Field hf : c.getDeclaredFields()) {
                                                if (!java.lang.reflect.Modifier.isStatic(hf.getModifiers())
                                                        && android.os.Handler.class.isAssignableFrom(hf.getType())) {
                                                    hf.setAccessible(true);
                                                    h = (android.os.Handler) hf.get(t22);
                                                    break;
                                                }
                                            }
                                        }
                                        if (h != null) {
                                            h.postDelayed((Runnable) param.thisObject, 5000L);
                                            param.setResult(null);
                                        }
                                    }
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
                logInfo("Hooked " + ou8Class.getName() + "." + ou8SendMethod + "() & " + mu8Class.getName() + ".run() for AGPS chunk timeout protection");
            }

            // 5. Hook auto-resolved ku8.<progMethod>(int) and ku8.<doneMethod>(boolean) -> Real-time BLE transfer progress + completion/timeout handling
            Class<?> ku8Class = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.agpsProgressKu8Class : null, "ku8");
            if (ku8Class != null) {
                String ku8ProgM = (sAutoTargets != null && sAutoTargets.agpsProgressMethod != null
                        && hasMethod(ku8Class, sAutoTargets.agpsProgressMethod, int.class))
                        ? sAutoTargets.agpsProgressMethod
                        : (hasMethod(ku8Class, "q", int.class) ? "q"
                        : (hasMethod(ku8Class, "v", int.class) ? "v" : null));
                if (ku8ProgM != null) {
                    final String pmLog = ku8Class.getSimpleName() + "." + ku8ProgM;
                    HookBridge.findAndHookMethod(ku8Class, ku8ProgM, int.class, new HookBridge.MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!isAgpsFixEnabled(cl)) return;
                            try {
                                int mode = HookBridge.getIntField(param.thisObject, "f");
                                if (mode != 3 || TRANSFERS.dispatched() == 0) return;
                                int bytesSent = (Integer) param.args[0];
                                int total = sCurrentAgpsTotalBytes > 0 ? sCurrentAgpsTotalBytes : 318066;
                                int pct = Math.max(1, Math.min(98, (int) ((bytesSent * 100L) / total)));
                                logInfo("[" + pmLog + "] AGPS BLE chunk sent: " + bytesSent + " / " + total + " bytes (" + pct + "%)");
                                long now = System.currentTimeMillis();
                                if (now - sLastProgressBroadcastMs >= 200L || bytesSent >= total) {
                                    sLastProgressBroadcastMs = now;
                                    String msg = "🛰️ 正在透過藍牙傳送 AGPS 星曆至手錶: " + pct + "% ("
                                            + (bytesSent / 1024) + " / " + (total / 1024) + " KB)";
                                    notifyAgpsProgress(sAppContext, cl, pct, msg, false, true);
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    });
                }

                String ku8DoneM = (sAutoTargets != null && sAutoTargets.agpsProgressDoneMethod != null
                        && hasMethod(ku8Class, sAutoTargets.agpsProgressDoneMethod, boolean.class))
                        ? sAutoTargets.agpsProgressDoneMethod
                        : (hasMethod(ku8Class, "l", boolean.class) ? "l" : null);
                if (ku8DoneM != null) {
                    HookBridge.findAndHookMethod(ku8Class, ku8DoneM, boolean.class, new HookBridge.MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            try {
                                int mode = HookBridge.getIntField(param.thisObject, "f");
                                if (mode != 3) return;
                                // Some Notify builds expose the progress callback without a resolvable send method.
                                long observed = TRANSFERS.dispatched();
                                if (observed == 0 && TRANSFERS.current() == 0 && isAgpsFixEnabled(cl)
                                        && sLastAgpsInstallStatus == -1) {
                                    observed = TRANSFERS.beginSend();
                                    if (observed != 0) scheduleTransferTimeout(observed, cl);
                                }
                                final long session = observed;
                                if (session == 0) return;
                                boolean success = (Boolean) param.args[0];
                                Object s6Candidate = null;
                                for (String fn : new String[]{"i", "g", "q", "w"}) {
                                    try {
                                        Object val = HookBridge.getObjectField(param.thisObject, fn);
                                        if (val != null && s6Class != null && s6Class.isInstance(val)) {
                                            s6Candidate = val;
                                            break;
                                        }
                                    } catch (Throwable ignored) {
                                    }
                                }
                                final Object s6Obj = s6Candidate;
                                long transferElapsedMs = (sAgpsTransferStartMs > 0L)
                                        ? (System.currentTimeMillis() - sAgpsTransferStartMs)
                                        : -1L;
                                logInfo("[Lku8.l] AGPS BLE transfer finished: success=" + success
                                        + ", elapsedMs=" + transferElapsedMs
                                        + " (s6=" + (s6Obj != null) + ")");

                                if (!success) {
                                    // Prevent sending [0x05] on failure and immediately notify failure so UI doesn't hang!
                                    sLastAgpsInstallStatus = 0xFE;
                                    TRANSFERS.finishAgps(session);
                                    notifyAgpsProgress(sAppContext, cl, 0, "❌ AGPS 藍牙傳輸失敗，請確認手錶連線穩定後重試", true, false);
                                    broadcastFirmwareKo(sAppContext, cl);
                                    if (s6Obj != null) {
                                        Object bm7 = HookBridge.getObjectField(s6Obj, "d");
                                        callAgpsCompletionCallback(bm7, false);
                                    }
                                    param.setResult(null);
                                    return;
                                }

                                // Transfer succeeded! Notify 99% while watch installs uih.bin on Endpoint 0x42 (UART flash can take ~35-50s for EPO)
                                notifyAgpsProgress(sAppContext, cl, 99, "⏳ 藍牙傳輸 100% 完成 (" + String.format(Locale.US, "%.1fs", transferElapsedMs / 1000.0) + ")，手錶正在寫入星曆...", false, true);

                                // Schedule adaptive completion watchdog: wait while cmd=0x06 flash progress keeps arriving (up to 90s max)
                                final long transferFinishMark = System.currentTimeMillis();
                                sLastAgpsFlashProgressMs = transferFinishMark;
                                final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
                                final java.util.concurrent.atomic.AtomicBoolean queried = new java.util.concurrent.atomic.AtomicBoolean();
                                final Runnable[] watchdogHolder = new Runnable[1];
                                watchdogHolder[0] = () -> {
                                    try {
                                        if (TRANSFERS.current() != session || sLastAgpsInstallStatus != -1 || sLastCompletedAgpsTransferMs >= transferFinishMark) {
                                            return;
                                        }
                                        long now = System.currentTimeMillis();
                                        long sinceBle = now - transferFinishMark;
                                        long sinceProgress = now - sLastAgpsFlashProgressMs;
                                        if (sinceBle < 90000L) {
                                            if (sinceProgress >= 20000L && queried.compareAndSet(false, true)) {
                                                queryWatchAgpsConfigOnEndpoint0A(cl);
                                            }
                                            mainHandler.postDelayed(watchdogHolder[0], 10000L);
                                            return;
                                        }
                                        if (!TRANSFERS.finishAgps(session)) return;
                                        sLastAgpsInstallStatus = 0xFB;
                                        notifyAgpsProgress(sAppContext, cl, -1,
                                                "手錶尚未確認寫入，保留上次成功時間，正在查詢手錶", true, false);
                                        queryWatchAgpsConfigOnEndpoint0A(cl);
                                        broadcastFirmwareKo(sAppContext, cl);
                                        if (s6Obj != null) {
                                            callAgpsCompletionCallback(HookBridge.getObjectField(s6Obj, "d"), false);
                                        }
                                    } catch (Throwable t) {
                                        logError("[Lku8.l] Fallback completion error", t);
                                    }
                                };
                                mainHandler.postDelayed(watchdogHolder[0], 20000L);
                            } catch (Throwable t) {
                                logError("[Lku8.l] Hook error", t);
                            }
                        }
                    });
                }
                logInfo("Hooked " + ku8Class.getName() + "." + ku8ProgM + "(int) and ." + ku8DoneM + "(boolean) for AGPS progress & completion");
            }

            // 6. Hook Ls6.f(Lxp, int, byte[]) on Endpoint 0x42 to observe watch AGPS install status
            Class<?> xpClass = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.bleDevicePacketClass : null, "xp");
            if (s6Class != null && xpClass != null && hasMethod(s6Class, "f", xpClass, int.class, byte[].class)) {
                HookBridge.findAndHookMethod(s6Class, "f", xpClass, int.class, byte[].class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        final long session = TRANSFERS.dispatched();
                        if (session == 0) return; // Delayed or duplicate status, or still downloading.
                        try {
                            byte[] data = (byte[]) param.args[2];
                            if (data == null || data.length == 0) return;
                            int cmd = data[0] & 0xFF;
                            sLastEndpoint42EventMs = System.currentTimeMillis();
                            logInfo("[Ls6.f] Endpoint 0x42 packet: cmd=0x" + Integer.toHexString(cmd) + ", hex=" + bytesToHex(data));
                            if (cmd == 0x04) {
                                int status = data.length > 1 ? (data[1] & 0xFF) : 0;
                                if (status != 1) {
                                    sLastAgpsInstallStatus = status == 0 ? 0xFD : status;
                                    TRANSFERS.finishAgps(session);
                                    notifyAgpsProgress(sAppContext, cl, 0,
                                            "❌ 手錶拒絕開始 AGPS 傳輸 (0x04 status=0x" + Integer.toHexString(status) + ")，請稍後重試",
                                            true, false);
                                    broadcastFirmwareKo(sAppContext, cl);
                                }
                            } else if (cmd == 0x06 && data.length >= 9) {
                                sLastAgpsFlashProgressMs = System.currentTimeMillis();
                                int totalBytes = (data[1] & 0xFF)
                                        | ((data[2] & 0xFF) << 8)
                                        | ((data[3] & 0xFF) << 16)
                                        | ((data[4] & 0xFF) << 24);
                                int installedBytes = (data[5] & 0xFF)
                                        | ((data[6] & 0xFF) << 8)
                                        | ((data[7] & 0xFF) << 16)
                                        | ((data[8] & 0xFF) << 24);
                                int pct = totalBytes > 0 ? Math.max(1, Math.min(99, (int) ((installedBytes * 100L) / totalBytes))) : 99;
                                notifyAgpsProgress(sAppContext, cl, pct, "⏳ 手錶正在驗證並寫入 AGPS 星曆 (" + pct + "%)...", false, true);
                            } else if (cmd == 0x07 && data.length >= 2) {
                                if (TRANSFERS.dispatched() != session) return;
                                int status = data[1] & 0xFF;
                                sLastAgpsInstallStatus = status;
                                logInfo("[Ls6.f] Watch Endpoint 0x42 reported AGPS install finished! status=0x" + Integer.toHexString(status));
                                if (status == 1) {
                                    try {
                                        recordAgpsUpdateSuccess(sAppContext, cl);
                                    } finally {
                                        TRANSFERS.finishAgps(session);
                                    }
                                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                                        queryWatchAgpsConfigOnEndpoint0A(cl);
                                    }, 1000L);
                                } else {
                                    TRANSFERS.finishAgps(session);
                                    notifyAgpsProgress(sAppContext, cl, 0,
                                            "❌ 手錶拒絕 AGPS 檔案 (status=0x" + Integer.toHexString(status) + ")，請確認封裝格式與手錶相容",
                                            true, false);
                                    broadcastFirmwareKo(sAppContext, cl);
                                    logInfo("[Ls6.f] Endpoint 0x42 rejected AGPS (status=0x" + Integer.toHexString(status) + "), querying Endpoint 0x0A capabilities");
                                    queryWatchAgpsConfigOnEndpoint0A(cl);
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
            }

            // 7. Hook auto-resolved xm6/bn6.f(Lxp, int, byte[]) on Endpoint 0x0a to parse watch AGPS status response
            Class<?> xm6Class = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.agpsCapXm6Class : null, "bn6", "xm6");
            if (xm6Class != null && xpClass != null && hasMethod(xm6Class, "f", xpClass, int.class, byte[].class)) {
                HookBridge.findAndHookMethod(xm6Class, "f", xpClass, int.class, byte[].class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        try {
                            byte[] data = (byte[]) param.args[2];
                            if (data != null && data.length >= 4 && data[0] == 0x04 && data[1] == 0x01 && data[2] == 0x00) {
                                logInfo("[" + xm6Class.getSimpleName() + ".f] Endpoint 0x0A AGPS Config Response (group=0x00): " + bytesToHex(data));
                                parseWatchEndpoint0AAgpsTimestamps(data, cl);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
                logInfo("Hooked Endpoint 0x0A AGPS config handler: " + xm6Class.getName() + ".f");
            }
        } catch (Throwable t) {
            logError("hookAgpsFixPipeline failed", t);
        }
    }

    private static void parseWatchEndpoint0AAgpsTimestamps(byte[] data, ClassLoader cl) {
        if (data == null || data.length < 9) return;
        try {
            long watchCapMask = 0L;
            long watchUpdMs = 0L;
            long watchExpMs = 0L;
            for (int i = 3; i + 5 < data.length; i++) {
                int tag = data[i] & 0xFF;
                int sub = data[i + 1] & 0xFF;
                if (tag == 0x08 && sub == 0x50 && i + 5 < data.length) {
                    watchCapMask = ((long) (data[i + 2] & 0xFF))
                            | (((long) (data[i + 3] & 0xFF)) << 8)
                            | (((long) (data[i + 4] & 0xFF)) << 16)
                            | (((long) (data[i + 5] & 0xFF)) << 24);
                } else if ((tag == 0x09 || tag == 0x0A) && sub == 0x40 && i + 9 < data.length) {
                    long val = 0L;
                    for (int b = 0; b < 8; b++) {
                        val |= ((long) (data[i + 2 + b] & 0xFF)) << (b * 8);
                    }
                    if (val > 1700000000000L && val < 2500000000000L) {
                        if (tag == 0x09) watchUpdMs = val;
                        if (tag == 0x0A) watchExpMs = val;
                    }
                }
            }
            if (watchCapMask != 0L) {
                sWatchAgpsCapMask = watchCapMask;
                boolean lto = (watchCapMask & (1L << 9)) != 0L;
                boolean epo = (watchCapMask & (0x7L << 10)) != 0L;
                boolean elpo = (watchCapMask & (0xFL << 16)) != 0L;
                logInfo("[AGPS-0x0A] Watch AGPS capability bitmask=0x" + Long.toHexString(watchCapMask)
                        + " (LTO_0x8B=" + lto + ", EPO_0x8C_8E=" + epo + ", ELPO_0x95_98=" + elpo + ")");
                if (!elpo && epo && sAgpsFormatMode == AGPS_MODE_ELPO) {
                    sAgpsFormatMode = AGPS_MODE_EPO;
                    saveModuleConfigToNotifyPrefs(cl);
                    logInfo("[AGPS-0x0A] Auto-switched AGPS mode -> 2 (EPO), because watch does not support ELPO (0x95~0x98)");
                }
            }
            if (watchUpdMs > 0L || watchExpMs > 0L) {
                logInfo("[AGPS-0x0A] Watch hardware reported AGPS timestamps: updateMs=" + watchUpdMs
                        + " (" + formatTimestampDisplay(watchUpdMs) + "), expireMs=" + watchExpMs
                        + " (" + formatTimestampDisplay(watchExpMs) + ")");
                // Compare update epochs, not expiry maxima. A newer EPO can expire before an ELPO.
                boolean changed = false;
                boolean current = watchUpdMs > 0 && (watchUpdMs >= sAgpsLastUpdateMs
                        || (sLastCompletedAgpsTransferMs > 0L
                            && sAgpsLastUpdateMs == sLastCompletedAgpsTransferMs
                            && watchUpdMs >= sLastCompletedAgpsTransferMs - 120_000L));
                if (current) {
                    if (watchUpdMs > sAgpsLastUpdateMs) sAgpsExpireMs = 0L;
                    sAgpsLastUpdateMs = watchUpdMs;
                    changed = true;
                }
                if ((current || (watchUpdMs == 0L && sAgpsExpireMs == 0L)) && watchExpMs > sAgpsLastUpdateMs) {
                    sAgpsExpireMs = watchExpMs;
                    changed = true;
                }
                if (changed) {
                    saveModuleConfigToNotifyPrefs(cl);
                    notifyAgpsProgress(sAppContext, cl, -1, null, false, true);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static String bytesToHex(byte[] bytes) {
        if (bytes == null) return "null";
        StringBuilder sb = new StringBuilder(bytes.length * 3);
        for (int i = 0; i < bytes.length; i++) {
            if (i > 0) sb.append(' ');
            sb.append(String.format(Locale.US, "%02X", bytes[i] & 0xFF));
        }
        return sb.toString();
    }

    private static boolean dispatchNotifyInternalIntent(Context ctx, ClassLoader cl,
                                                        String uuidAction, String legacyAction,
                                                        String uuidExtraKey, String legacyExtraKey,
                                                        int intExtraVal, android.net.Uri firmwareFileUri) {
        if (ctx == null) ctx = sAppContext;
        if (ctx == null) return false;
        String autoCls = sAutoTargets != null ? sAutoTargets.localBroadcastClass : null;
        String autoIntentM = sAutoTargets != null ? sAutoTargets.localBroadcastIntentMethod : null;
        String autoSendM = sAutoTargets != null ? sAutoTargets.localBroadcastSendIntentMethod : null;
        String[] candidates = new String[]{autoCls, "v38", "w38", "s28", "e48", "b48"};
        for (String name : candidates) {
            if (name == null || name.isEmpty()) continue;
            Class<?> cls = HookBridge.findClassIfExists(name, cl);
            if (cls == null) continue;
            String intentM = null;
            String sendM = null;
            boolean useUuid = true;
            if (autoIntentM != null && autoSendM != null
                    && hasMethodWithReturn(cls, autoIntentM, Intent.class, String.class)
                    && hasMethod(cls, autoSendM, Context.class, Intent.class)) {
                intentM = autoIntentM;
                sendM = autoSendM;
                useUuid = !"r0".equals(autoIntentM);
            } else if (hasMethodWithReturn(cls, "k0", Intent.class, String.class)
                    && hasMethod(cls, "g2", Context.class, Intent.class)) {
                intentM = "k0";
                sendM = "g2";
                useUuid = true;
            } else if (hasMethodWithReturn(cls, "r0", Intent.class, String.class)
                    && hasMethod(cls, "r2", Context.class, Intent.class)) {
                intentM = "r0";
                sendM = "r2";
                useUuid = false;
            } else if (hasMethodWithReturn(cls, "j0", Intent.class, String.class)
                    && hasMethod(cls, "e2", Context.class, Intent.class)) {
                intentM = "j0";
                sendM = "e2";
                useUuid = true;
            }
            if (intentM != null && sendM != null) {
                try {
                    String action = useUuid ? uuidAction : legacyAction;
                    Intent intent = (Intent) HookBridge.callStaticMethod(cls, intentM, action);
                    if (firmwareFileUri != null) {
                        intent.putExtra("firmwareFile", firmwareFileUri);
                    }
                    String extraKey = useUuid ? uuidExtraKey : legacyExtraKey;
                    if (extraKey != null) {
                        intent.putExtra(extraKey, intExtraVal);
                    }
                    HookBridge.callStaticMethod(cls, sendM, ctx.getApplicationContext(), intent);
                    logInfo("[InternalBroadcast] Dispatched '" + action + "' via " + cls.getName() + "." + sendM);
                    return true;
                } catch (Throwable t) {
                    logError("[InternalBroadcast] Failed via " + cls.getName() + "." + sendM, t);
                }
            }
        }
        return false;
    }

    private static void broadcastFirmwareKo(Context ctx, ClassLoader cl) {
        if (ctx == null) ctx = sAppContext;
        if (ctx == null) return;
        try {
            String autoCls = sAutoTargets != null ? sAutoTargets.localBroadcastClass : null;
            String autoBm = sAutoTargets != null ? sAutoTargets.localBroadcastMethod : null;
            String[] candidates = new String[]{autoCls, "v38", "w38", "s28", "e48", "b48"};
            for (String name : candidates) {
                if (name == null || name.isEmpty()) continue;
                Class<?> cls = HookBridge.findClassIfExists(name, cl);
                if (cls == null) continue;
                if (autoBm != null && hasMethod(cls, autoBm, Context.class, String.class)) {
                    String action = "s2".equals(autoBm) ? "com.mc.miband.firmwareKO" : ACTION_NOTIFY_FW_KO_UUID;
                    HookBridge.callStaticMethod(cls, autoBm, ctx.getApplicationContext(), action);
                    return;
                }
                if (hasMethod(cls, "h2", Context.class, String.class)) {
                    HookBridge.callStaticMethod(cls, "h2", ctx.getApplicationContext(), ACTION_NOTIFY_FW_KO_UUID);
                    return;
                }
                if (hasMethod(cls, "s2", Context.class, String.class)) {
                    HookBridge.callStaticMethod(cls, "s2", ctx.getApplicationContext(), "com.mc.miband.firmwareKO");
                    return;
                }
                if (hasMethod(cls, "f2", Context.class, String.class)) {
                    HookBridge.callStaticMethod(cls, "f2", ctx.getApplicationContext(), ACTION_NOTIFY_FW_KO_UUID);
                    return;
                }
            }
            Intent ko = new Intent(ACTION_NOTIFY_FW_KO_UUID);
            ko.setPackage(TARGET_PACKAGE);
            ctx.sendBroadcast(ko);
        } catch (Throwable ignored) {
        }
    }

    private static void notifyAgpsProgress(Context ctx, ClassLoader cl, int pct, String msg, boolean done, boolean success) {
        if (ctx == null) ctx = sAppContext;
        if (ctx == null) return;
        try {
            // 1. Broadcast Notify's native progress intent so UpdateFirmwareActivity updates
            if (!done && pct >= 0) {
                dispatchNotifyInternalIntent(ctx, cl, ACTION_NOTIFY_FW_PROGRESS_UUID, "com.mc.miband.firmware.progress",
                        "progress", "52dba2e7-52ff-4cfa-a5ac-e25c554ba544", pct, null);
            }
            // 2. Broadcast internal progress to Notify UI process (BandSettingsActivity)
            Intent internal = new Intent(ACTION_AGPS_INTERNAL_PROGRESS);
            internal.setPackage(TARGET_PACKAGE);
            internal.putExtra("pct", pct);
            internal.putExtra("msg", msg);
            internal.putExtra("done", done);
            internal.putExtra("success", success);
            internal.putExtra(PREF_AGPS_LAST_UPDATE_MS, sAgpsLastUpdateMs);
            internal.putExtra(PREF_AGPS_EXPIRE_MS, sAgpsExpireMs);
            BridgeIpc.sendInternal(ctx, internal);

            // 3. Broadcast to MainActivity (com.amazfit.balance2fix)
            broadcastStatusToModuleApp(ctx, msg);
        } catch (Throwable ignored) {
        }
    }

    private static void recordAgpsUpdateSuccess(Context ctx, ClassLoader cl) {
        if (ctx == null) ctx = sAppContext;
        long now = System.currentTimeMillis();
        sLastCompletedAgpsTransferMs = now;
        sAgpsLastUpdateMs = now;
        sAgpsExpireMs = sLastPackedAgpsExpireMs; // Unknown until DAT or watch supplies an expiry.

        saveModuleConfigToNotifyPrefs(cl);

        // Also update Notify's own Lyx7/Lux7 AGPS timestamp key ("22d907dc-6606-4aac-ba8d-d6219402818e")
        if (ctx != null && cl != null) {
            try {
                Class<?> ux7Class = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.agpsTimeHelperClass : null, "yx7", "ux7");
                if (ux7Class != null && hasMethod(ux7Class, "j", Context.class, String.class, long.class)) {
                    HookBridge.callStaticMethod(ux7Class, "j", ctx.getApplicationContext(), NOTIFY_AGPS_TIME_KEY, now);
                }
            } catch (Throwable ignored) {
            }
        }

        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        String doneMsg = "✅ AGPS 星曆更新成功！(" + sdf.format(new java.util.Date(now))
                + (sAgpsExpireMs > 0L ? "，有效期至 " + sdf.format(new java.util.Date(sAgpsExpireMs))
                                     : "，有效期待手錶確認") + ")";
        logInfo("[AGPS] " + doneMsg);
        notifyAgpsProgress(ctx, cl, 100, doneMsg, true, true);
    }

    private static Object getBleManagerInstance(ClassLoader cl) {
        try {
            Class<?> bleMgrClass = findClassSafe(cl, "com.mc.miband1.bluetooth.BLEManager");
            if (bleMgrClass == null) return null;
            for (String candidate : new String[]{"W1", "U1", "S1", "T1", "R1"}) {
                try {
                    Field f = bleMgrClass.getDeclaredField(candidate);
                    if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) && f.getType() == bleMgrClass) {
                        f.setAccessible(true);
                        Object inst = f.get(null);
                        if (inst != null) return inst;
                    }
                } catch (Throwable ignored) {
                }
            }
            for (Field f : bleMgrClass.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) && f.getType() == bleMgrClass) {
                    f.setAccessible(true);
                    Object inst = f.get(null);
                    if (inst != null) return inst;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static android.bluetooth.BluetoothGatt getBluetoothGattFromBleManager(Object bleMgr) {
        if (bleMgr == null) return null;
        try {
            Class<?> c = bleMgr.getClass();
            for (String candidate : new String[]{"S1", "Q1", "O1", "P1", "R1"}) {
                try {
                    Field f = c.getDeclaredField(candidate);
                    if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())
                            && f.getType() == android.bluetooth.BluetoothGatt.class) {
                        f.setAccessible(true);
                        Object g = f.get(bleMgr);
                        if (g instanceof android.bluetooth.BluetoothGatt) return (android.bluetooth.BluetoothGatt) g;
                    }
                } catch (Throwable ignored) {
                }
            }
            for (Field f : c.getDeclaredFields()) {
                if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())
                        && f.getType() == android.bluetooth.BluetoothGatt.class) {
                    f.setAccessible(true);
                    Object g = f.get(bleMgr);
                    if (g instanceof android.bluetooth.BluetoothGatt) return (android.bluetooth.BluetoothGatt) g;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Context getBleManagerContext(Object bleMgr) {
        if (bleMgr != null) {
            for (String fName : new String[]{"C", "B"}) {
                try {
                    Field f = bleMgr.getClass().getDeclaredField(fName);
                    if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())
                            && Context.class.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        Context c = (Context) f.get(bleMgr);
                        if (c != null) return c;
                    }
                } catch (Throwable ignored) {
                }
            }
            try {
                for (Class<?> cls = bleMgr.getClass(); cls != null && cls != Object.class; cls = cls.getSuperclass()) {
                    for (Field f : cls.getDeclaredFields()) {
                        if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())
                                && Context.class.isAssignableFrom(f.getType())) {
                            f.setAccessible(true);
                            Context c = (Context) f.get(bleMgr);
                            if (c != null) return c;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return sAppContext;
    }

    private static int getNegotiatedBleMtu(Object bleMgr, int fallback) {
        if (bleMgr == null) return fallback;
        try {
            Object lo20 = HookBridge.getObjectField(bleMgr, "b");
            if (lo20 != null) {
                // v24.1.6 Nordic BLE Manager g.y; v24.1.2 g.v; v24.1.1 g.w
                String autoMtu = sAutoTargets != null ? sAutoTargets.bleMtuField : null;
                String[] cands = (autoMtu != null && !autoMtu.isEmpty())
                        ? new String[]{autoMtu, "y", "v", "w"}
                        : new String[]{"y", "v", "w"};
                for (String fName : cands) {
                    try {
                        int m = HookBridge.getIntField(lo20, fName);
                        if (m >= 23 && m <= 517) return m;
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    private static void callAgpsCompletionCallback(Object cbObj, boolean success) {
        if (cbObj == null) return;
        try {
            Class<?> c = cbObj.getClass();
            if (hasMethod(c, "g", boolean.class)) {
                HookBridge.callMethod(cbObj, "g", success);
                return;
            }
            if (hasMethod(c, "e", boolean.class)) {
                HookBridge.callMethod(cbObj, "e", success);
                return;
            }
            for (Method m : c.getDeclaredMethods()) {
                if (!java.lang.reflect.Modifier.isStatic(m.getModifiers())
                        && m.getReturnType() == void.class
                        && m.getParameterTypes().length == 1
                        && m.getParameterTypes()[0] == boolean.class) {
                    m.setAccessible(true);
                    m.invoke(cbObj, success);
                    return;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void queryWatchAgpsConfigOnEndpoint0A(ClassLoader cl) {
        try {
            Class<?> bleMgrClass = findClassSafe(cl, "com.mc.miband1.bluetooth.BLEManager");
            Class<?> xm6Class = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.agpsCapXm6Class : null, "bn6", "xm6");
            Class<?> nv0Class = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.agpsConfigGroupEnumClass : null, "mv0", "nv0");
            String agpsEnumField = (sAutoTargets != null && sAutoTargets.agpsConfigGroupField != null) ? sAutoTargets.agpsConfigGroupField : "q";
            if (bleMgrClass != null && xm6Class != null && nv0Class != null) {
                Object bleMgr = getBleManagerInstance(cl);
                Object nv0Agps = HookBridge.getStaticObjectField(nv0Class, agpsEnumField);
                if (bleMgr != null && nv0Agps != null) {
                    if (hasMethod(xm6Class, "k", bleMgrClass, nv0Class, boolean.class, ArrayList.class)) {
                        ArrayList<?> items = new ArrayList<>();
                        Class<?> itemEnumClass = resolveTargetClass(cl,
                                sAutoTargets != null ? sAutoTargets.agpsConfigItemEnumClass : null, "e41", null);
                        if (itemEnumClass != null) {
                            for (Method m : itemEnumClass.getDeclaredMethods()) {
                                if (java.lang.reflect.Modifier.isStatic(m.getModifiers())
                                        && m.getParameterTypes().length == 1
                                        && m.getParameterTypes()[0] == nv0Class
                                        && ArrayList.class.isAssignableFrom(m.getReturnType())) {
                                    m.setAccessible(true);
                                    Object res = m.invoke(null, nv0Agps);
                                    if (res instanceof ArrayList) {
                                        items = (ArrayList<?>) res;
                                        break;
                                    }
                                }
                            }
                        }
                        HookBridge.callStaticMethod(xm6Class, "k", bleMgr, nv0Agps, true, items);
                        logInfo("[AGPS] Queried watch Endpoint 0x0A for AGPS config group (" + xm6Class.getSimpleName() + ".k[4-arg, items=" + items.size() + "] / " + nv0Class.getSimpleName() + "." + agpsEnumField + ")");
                    } else if (hasMethod(xm6Class, "k", bleMgrClass, nv0Class)) {
                        HookBridge.callStaticMethod(xm6Class, "k", bleMgr, nv0Agps);
                        logInfo("[AGPS] Queried watch Endpoint 0x0A for AGPS config group (" + xm6Class.getSimpleName() + ".k / " + nv0Class.getSimpleName() + "." + agpsEnumField + ")");
                    }
                }
            }
        } catch (Throwable t) {
            logError("[AGPS] queryWatchAgpsConfigOnEndpoint0A failed", t);
        }
    }

    private static int normalizeAgpsMode(int mode) {
        return (mode == AGPS_MODE_EPO) ? AGPS_MODE_EPO : AGPS_MODE_ELPO;
    }

    private static boolean hasZeppAppToken() {
        return sZeppAppToken != null && !sZeppAppToken.trim().isEmpty();
    }

    private static boolean watchSupportsElpo() {
        return sWatchAgpsCapMask == 0L || (sWatchAgpsCapMask & (0xFL << 16)) != 0L;
    }

    // Inspect the entire container before trusting cached data or accepting unknown ELPO tags.
    private static int validatedAgpsMode(byte[] data, boolean restoreMetadata) {
        if (data == null || data.length < 43 || data[0] != 'U' || data[1] != 'I'
                || data[2] != 'H' || data[3] != 'H' || readUint32LE(data, 22) != data.length - 32) return 0;
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(data, 32, data.length - 32);
        if (crc.getValue() != readUint32LE(data, 12)) return 0;
        int mode = 0;
        Set<Integer> seen = new HashSet<>();
        List<byte[]> records = new ArrayList<>();
        for (int pos = 32; pos < data.length;) {
            if (data.length - pos < 10 || data[pos] != 1) return 0;
            int tag = data[pos + 1] & 255;
            if (!isTagAllowedByWatchMask(tag) || !seen.add(tag)) return 0;
            int type = tag >= 0x95 ? AGPS_MODE_ELPO : AGPS_MODE_EPO;
            if (mode != 0 && mode != type) return 0;
            mode = type;
            int size = (int) readUint32LE(data, pos + 2);
            if (size <= 0 || size > data.length - pos - 10) return 0;
            crc.reset();
            crc.update(data, pos + 10, size);
            if (crc.getValue() != readUint32LE(data, pos + 6)) return 0;
            pos += 10 + size;
            if (size >= 72) records.add(Arrays.copyOfRange(data, pos - 72, pos));
        }
        long expiry = computeAgpsDatExpireMs(records);
        if (expiry > 0L && expiry <= System.currentTimeMillis()) return 0;
        if (restoreMetadata) {
            sLastPackedAgpsLabel = mode == AGPS_MODE_ELPO ? "Zepp 官方 ELPO" : "Zepp OS 6 EPO";
            sLastPackedAgpsExpireMs = expiry;
        }
        return mode;
    }

    private static boolean uihhMatchesDesiredMode(byte[] data, int desiredMode) {
        int mode = validatedAgpsMode(data, false);
        return mode != 0 && (mode == desiredMode || (desiredMode == AGPS_MODE_ELPO
                && mode == AGPS_MODE_EPO && (!hasZeppAppToken() || !watchSupportsElpo())));
    }

    /**
     * Reads cacheDir/agps.bin (or downloads fresh ELPO/EPO zip if missing/stale/wrong format),
     * extracts ELPO (0x95~0x98) or EPO (0x8C~0x8E), wraps in UIHH container (cacheDir/uih.bin), and returns it.
     */
    private static java.io.File prepareZeppOs6AgpsUihFile(Context ctx, ClassLoader cl) throws Exception {
        if (ctx == null) ctx = sAppContext;
        if (ctx == null) return null;

        sAgpsFormatMode = normalizeAgpsMode(sAgpsFormatMode);
        if (!watchSupportsElpo() && sAgpsFormatMode == AGPS_MODE_ELPO) {
            sAgpsFormatMode = AGPS_MODE_EPO;
            saveModuleConfigToNotifyPrefs(cl);
            logInfo("[AGPS] Enforced EPO mode (2) per watch capability bitmask 0x" + Long.toHexString(sWatchAgpsCapMask));
        }

        java.io.File agpsBin = new java.io.File(ctx.getCacheDir(), "agps.bin");
        java.io.File uihBin = new java.io.File(ctx.getCacheDir(), "uih.bin");
        long maxCacheAgeMs = 6L * 3600L * 1000L;

        if (agpsBin.exists() && agpsBin.length() > 32
                && (System.currentTimeMillis() - agpsBin.lastModified() < maxCacheAgeMs)) {
            byte[] rawBytes = readAllBytes(agpsBin);
            if (rawBytes.length > 32) {
                // Case 1: Already a UIHH container ("UIHH" = 0x55, 0x49, 0x48, 0x48)
                if (rawBytes[0] == 0x55 && rawBytes[1] == 0x49 && rawBytes[2] == 0x48 && rawBytes[3] == 0x48) {
                    if (uihhMatchesDesiredMode(rawBytes, sAgpsFormatMode)) {
                        validatedAgpsMode(rawBytes, true);
                        logInfo("[AGPS] Reusing valid UIHH cache (" + rawBytes.length + " bytes, mode=" + sAgpsFormatMode + ")");
                        writeAllBytes(uihBin, rawBytes);
                        java.io.File agpsZip = new java.io.File(ctx.getCacheDir(), "agps.zip");
                        if (!agpsZip.exists() || agpsZip.length() <= 32) {
                            writeAllBytes(agpsZip, rawBytes);
                        }
                        return uihBin;
                    } else {
                        logInfo("[AGPS] Cached agps.bin UIHH does NOT match desired mode=" + sAgpsFormatMode + " -> re-downloading fresh ELPO/EPO");
                    }
                } else if (rawBytes[0] == 0x50 && rawBytes[1] == 0x4B && rawBytes[2] == 0x03 && rawBytes[3] == 0x04) {
                    // Case 2: ZIP archive ("PK\x03\x04")
                    byte[] packed = packAgpsZipBytesToUihh(cl, rawBytes, sAgpsFormatMode);
                    if (validatedAgpsMode(packed, true) != 0 && uihhMatchesDesiredMode(packed, sAgpsFormatMode)) {
                        writeAllBytes(uihBin, packed);
                        return uihBin;
                    }
                    logInfo("[AGPS] agps.bin ZIP did not contain matching ELPO/EPO entries -> downloading fresh package");
                }
            }
        }

        // Case 3: agps.bin missing, stale, or wrong format -> automatically download fresh ELPO (Zepp Cloud) or EPO (FreeMyBand)
        logInfo("[AGPS] Downloading fresh Zepp OS 6 AGPS package (mode=" + sAgpsFormatMode + ")...");
        return downloadAndPackAgpsUihFile(ctx, cl, sAgpsFormatMode);
    }

    private static java.io.File downloadAndPackAgpsUihFile(Context ctx, ClassLoader cl, int mode) throws Exception {
        int normalized = normalizeAgpsMode(mode);
        if (normalized == AGPS_MODE_ELPO) {
            if (!watchSupportsElpo()) {
                logInfo("[AGPS-ELPO] Watch bitmask 0x" + Long.toHexString(sWatchAgpsCapMask) + " lacks ELPO -> using EPO");
            } else if (!hasZeppAppToken()) {
                logInfo("[AGPS-ELPO] Zepp App Token not configured -> falling back to FreeMyBand EPO (0x8C/0x8D/0x8E)");
            } else {
                try {
                    return downloadAndPackElpoUihFile(ctx, cl);
                } catch (Throwable t) {
                    logError("[AGPS-ELPO] Zepp Cloud ELPO download failed, falling back to FreeMyBand EPO", t);
                }
            }
        }
        return downloadAndPackEpoUihFile(ctx, cl);
    }

    /**
     * Downloads official Zepp Cloud ELPO ZIP via /apps/{appName}/fileTypes/ELPO/files
     * (identical to official Zepp app Llak.R / Llak.C / Lr5v.r) and packs supported
     * tags 0x95 (GPS), 0x96 (GLO), 0x97 (GAL), 0x98 (BDS) into Zepp OS 6 UIHH container.
     */
    private static java.io.File downloadAndPackElpoUihFile(Context ctx, ClassLoader cl) throws Exception {
        String token = sZeppAppToken != null ? sZeppAppToken.trim() : "";
        if (token.isEmpty()) {
            throw new java.io.IOException("Missing Zepp App Token");
        }
        java.util.LinkedHashSet<String> hosts = new java.util.LinkedHashSet<>();
        if (sZeppApiHost != null && !sZeppApiHost.trim().isEmpty()) {
            String h = sZeppApiHost.trim();
            while (h.endsWith("/")) h = h.substring(0, h.length() - 1);
            if (!h.startsWith("http://") && !h.startsWith("https://")) h = "https://" + h;
            hosts.add(h);
        }
        hosts.add("https://api-mifit-us2.zepp.com");
        hosts.add("https://api-mifit-sg2.zepp.com");
        hosts.add("https://api-mifit-de2.zepp.com");
        hosts.add("https://api-mifit-cn3.zepp.com");
        hosts.add("https://api-mifit.zepp.com");

        String[] appNames = new String[]{"com.huami.midong", "com.xiaomi.hm.health"};
        String uid = sZeppUserId != null ? sZeppUserId.trim() : "";
        String country = Locale.getDefault().getCountry();
        if (country == null || country.isEmpty()) country = "TW";
        String lang = Locale.getDefault().toString();
        if (lang == null || lang.isEmpty()) lang = "zh_TW";

        String elpoFileUrl = null;
        String elpoYesterdayUrl = null;
        Exception lastErr = null;

        outer:
        for (String host : hosts) {
            for (String appName : appNames) {
                String apiUrl = host + "/apps/" + appName + "/fileTypes/ELPO/files?v=2.0"
                        + "&lang=" + java.net.URLEncoder.encode(lang, "UTF-8")
                        + "&country=" + java.net.URLEncoder.encode(country, "UTF-8")
                        + "&device=android_" + Build.VERSION.SDK_INT
                        + (uid.isEmpty() ? "" : ("&userid=" + java.net.URLEncoder.encode(uid, "UTF-8")));
                try {
                    logInfo("[AGPS-ELPO] Querying Zepp ELPO API: " + host + "/apps/" + appName + "/fileTypes/ELPO/files");
                    byte[] respBytes = httpGetZeppApiBytes(apiUrl, token, appName);
                    String respStr = new String(respBytes, StandardCharsets.UTF_8).trim();
                    if (respStr.startsWith("[")) {
                        org.json.JSONArray arr = new org.json.JSONArray(respStr);
                        for (int i = 0; i < arr.length(); i++) {
                            org.json.JSONObject item = arr.optJSONObject(i);
                            if (item == null) continue;
                            String fu = item.optString("fileUrl", "").trim();
                            String yu = item.optString("yesterdayFileUrl", "").trim();
                            if (!fu.isEmpty()) {
                                elpoFileUrl = fu;
                                elpoYesterdayUrl = yu;
                                logInfo("[AGPS-ELPO] Resolved ELPO fileUrl from " + host + ": " + elpoFileUrl);
                                break outer;
                            }
                        }
                    }
                } catch (Exception e) {
                    lastErr = e;
                    logInfo("[AGPS-ELPO] " + host + " (" + appName + ") failed: " + e.getMessage());
                }
            }
        }

        if (elpoFileUrl == null || elpoFileUrl.isEmpty()) {
            throw (lastErr != null) ? lastErr : new java.io.IOException("No ELPO fileUrl returned by Zepp API");
        }

        byte[] zipBytes;
        try {
            logInfo("[AGPS-ELPO] Downloading ELPO ZIP: " + elpoFileUrl);
            zipBytes = httpGetBytes(elpoFileUrl, null);
        } catch (Exception primaryErr) {
            if (elpoYesterdayUrl != null && !elpoYesterdayUrl.isEmpty()) {
                logInfo("[AGPS-ELPO] Primary fileUrl failed, trying yesterdayFileUrl: " + elpoYesterdayUrl);
                zipBytes = httpGetBytes(elpoYesterdayUrl, null);
            } else {
                throw primaryErr;
            }
        }
        logInfo("[AGPS-ELPO] Downloaded ELPO ZIP: " + zipBytes.length + " bytes");

        byte[] uihBytes = packAgpsZipBytesToUihh(cl, zipBytes, AGPS_MODE_ELPO);
        if (validatedAgpsMode(uihBytes, true) != AGPS_MODE_ELPO) {
            throw new java.io.IOException("Failed to pack ELPO UIHH container from ZIP (" + elpoFileUrl + ")");
        }

        sLastPackedAgpsLabel = "Zepp 官方 ELPO (0x95~0x98)";
        return writePackedAgpsFiles(ctx, uihBytes, zipBytes, AGPS_MODE_ELPO);
    }

    private static java.io.File downloadAndPackEpoUihFile(Context ctx, ClassLoader cl) throws Exception {
        String pageUrl = "https://unlock.freemyband.com/agps.html?v=2";
        String html = new String(httpGetBytes(pageUrl, "https://unlock.freemyband.com/"), StandardCharsets.UTF_8);

        String zipRelPath = null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("href=[\"']([^\"']+\\.zip)[\"']").matcher(html);
        if (m.find()) {
            zipRelPath = m.group(1);
        }
        if (zipRelPath == null || zipRelPath.isEmpty()) {
            java.text.SimpleDateFormat df = new java.text.SimpleDateFormat("yy-MM-dd", Locale.US);
            String datePart = df.format(new java.util.Date());
            zipRelPath = "/huamifw/epo_" + datePart + ".zip";
        }
        String fullZipUrl = zipRelPath.startsWith("http")
                ? zipRelPath
                : ("https://unlock.freemyband.com" + (zipRelPath.startsWith("/") ? "" : "/") + zipRelPath);

        logInfo("[AGPS-EPO] Downloading EPO ZIP from: " + fullZipUrl);
        byte[] zipBytes = httpGetBytes(fullZipUrl, pageUrl);
        logInfo("[AGPS-EPO] Downloaded EPO ZIP: " + zipBytes.length + " bytes");

        byte[] uihBytes = packAgpsZipBytesToUihh(cl, zipBytes, AGPS_MODE_EPO);
        if (validatedAgpsMode(uihBytes, true) != AGPS_MODE_EPO) {
            throw new java.io.IOException("Failed to pack EPO UIHH container from downloaded ZIP (" + fullZipUrl + ")");
        }

        sLastPackedAgpsLabel = "Zepp OS 6 EPO (0x8C~0x8E)";
        return writePackedAgpsFiles(ctx, uihBytes, zipBytes, AGPS_MODE_EPO);
    }

    private static java.io.File writePackedAgpsFiles(Context ctx, byte[] uihBytes, byte[] zipBytes, int mode) throws java.io.IOException {
        java.io.File agpsBin = new java.io.File(ctx.getCacheDir(), "agps.bin");
        java.io.File uihBin = new java.io.File(ctx.getCacheDir(), "uih.bin");
        java.io.File agpsZip = new java.io.File(ctx.getCacheDir(), "agps.zip");

        writeAllBytes(agpsBin, uihBytes);
        writeAllBytes(uihBin, uihBytes);
        // CRITICAL: Notify v24.1.1 Ley.a() checks Lsv.e(ctx).exists() (= cacheDir/agps.zip) BEFORE calling Lsv.c()!
        // Without agps.zip on disk, Ley.a() silently aborts with firmwareKO and the UI stalls forever at 12%.
        writeAllBytes(agpsZip, zipBytes);
        logInfo("[AGPS] Wrote UIHH container (" + uihBytes.length + " bytes, mode=" + mode + ", label=" + sLastPackedAgpsLabel
                + ") to " + uihBin.getAbsolutePath() + " and agps.zip (" + zipBytes.length + " bytes)");
        return uihBin;
    }

    private static boolean isTagAllowedByWatchMask(int tag) {
        if (sWatchAgpsCapMask == 0L) {
            // Default Balance 2 supported set: EPO 0x8C..0x8E and ELPO 0x95..0x98
            return (tag >= 0x8C && tag <= 0x8E) || (tag >= 0x95 && tag <= 0x98);
        }
        switch (tag) {
            case 0x8C: return (sWatchAgpsCapMask & (1L << 10)) != 0L;
            case 0x8D: return (sWatchAgpsCapMask & (1L << 11)) != 0L;
            case 0x8E: return (sWatchAgpsCapMask & (1L << 12)) != 0L;
            case 0x8F: return (sWatchAgpsCapMask & (1L << 13)) != 0L;
            case 0x95: return (sWatchAgpsCapMask & (1L << 16)) != 0L;
            case 0x96: return (sWatchAgpsCapMask & (1L << 17)) != 0L;
            case 0x97: return (sWatchAgpsCapMask & (1L << 18)) != 0L;
            case 0x98: return (sWatchAgpsCapMask & (1L << 19)) != 0L;
            case 0x99: return (sWatchAgpsCapMask & (1L << 20)) != 0L;
            default: return false;
        }
    }

    private static byte[] packAgpsZipBytesToUihh(ClassLoader cl, byte[] zipBytes, int mode) throws Exception {
        java.util.Map<String, byte[]> entries = new java.util.LinkedHashMap<>();
        byte[] manifestBytes = null;
        try (java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zipBytes))) {
            java.util.zip.ZipEntry ze;
            byte[] buf = new byte[8192];
            while ((ze = zis.getNextEntry()) != null) {
                if (ze.isDirectory()) continue;
                String name = new java.io.File(ze.getName()).getName();
                java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                int n;
                while ((n = zis.read(buf)) > 0) {
                    baos.write(buf, 0, n);
                }
                byte[] fileData = baos.toByteArray();
                if ("MANIFEST.MF".equalsIgnoreCase(name)) {
                    manifestBytes = fileData;
                } else {
                    entries.put(name, fileData);
                }
                zis.closeEntry();
            }
        }
        logInfo("[AGPS] Extracted ZIP entries: " + entries.keySet() + " (hasManifest=" + (manifestBytes != null) + ")");

        // 1. Official Zepp MANIFEST.MF JSON parser (matches Lr5v.r() in Zepp APK)
        java.util.LinkedHashMap<Byte, byte[]> elpoItems = new java.util.LinkedHashMap<>();
        java.util.LinkedHashMap<Byte, byte[]> epoItems = new java.util.LinkedHashMap<>();
        if (manifestBytes != null && manifestBytes.length > 10) {
            try {
                String mfStr = new String(manifestBytes, StandardCharsets.UTF_8).trim();
                if (mfStr.startsWith("{")) {
                    org.json.JSONObject mf = new org.json.JSONObject(mfStr);
                    org.json.JSONArray metaData = mf.optJSONArray("metaData");
                    if (metaData != null) {
                        for (int i = 0; i < metaData.length(); i++) {
                            org.json.JSONObject item = metaData.optJSONObject(i);
                            if (item == null) continue;
                            String metaFile = item.optString("metaFile", "").trim();
                            int tagVal = item.optInt("value", -1);
                            String typeStr = item.optString("type", "");
                            if (metaFile.isEmpty() || tagVal <= 0 || tagVal > 0xFF) continue;
                            byte[] payload = entries.get(metaFile);
                            if (payload == null) {
                                for (java.util.Map.Entry<String, byte[]> e : entries.entrySet()) {
                                    if (e.getKey().equalsIgnoreCase(metaFile)) {
                                        payload = e.getValue();
                                        break;
                                    }
                                }
                            }
                            if (payload == null || payload.length == 0) continue;
                            if (!isTagAllowedByWatchMask(tagVal)) {
                                logInfo("[AGPS] Skipping unsupported manifest entry " + typeStr + " (0x"
                                        + Integer.toHexString(tagVal) + ", " + metaFile + ") per watch mask");
                                continue;
                            }
                            if (tagVal >= 0x95 && tagVal <= 0x99) {
                                elpoItems.put((byte) tagVal, payload);
                                logInfo("[AGPS-ELPO] Manifest matched " + typeStr + " -> tag=0x"
                                        + Integer.toHexString(tagVal) + ", file=" + metaFile + " (" + payload.length + " bytes)");
                            } else if (tagVal >= 0x8C && tagVal <= 0x8F) {
                                epoItems.put((byte) tagVal, payload);
                            }
                        }
                    }
                }
            } catch (Throwable t) {
                logInfo("[AGPS] MANIFEST.MF parse fallback (" + t.getMessage() + ")");
            }
        }

        // 2. Fill missing ELPO entries without replacing manifest assignments.
        if (elpoItems.size() < 5) {
            for (java.util.Map.Entry<String, byte[]> e : entries.entrySet()) {
                String up = e.getKey().toUpperCase(Locale.US);
                if (!up.contains("ELPO")) continue;
                int tagVal = -1;
                if (up.contains("GPS") || up.contains("_G_") || up.contains("_G.")) tagVal = 0x95;
                else if (up.contains("GLO") || up.contains("_R_")) tagVal = 0x96;
                else if (up.contains("GAL")) tagVal = 0x97;
                else if (up.contains("BDS") || up.contains("_BD_") || up.contains("BEIDOU")) tagVal = 0x98;
                else if (up.contains("QZS")) tagVal = 0x99;
                if (tagVal > 0 && !elpoItems.containsKey((byte) tagVal) && isTagAllowedByWatchMask(tagVal) && e.getValue() != null && e.getValue().length > 0) {
                    elpoItems.put((byte) tagVal, e.getValue());
                    logInfo("[AGPS-ELPO] Filename matched tag=0x" + Integer.toHexString(tagVal)
                            + ", file=" + e.getKey() + " (" + e.getValue().length + " bytes)");
                }
            }
        }

        // 3. Filename fallback for EPO
        if (epoItems.isEmpty()) {
            if (entries.containsKey("EPO_GR_3.DAT") && isTagAllowedByWatchMask(0x8C)) epoItems.put((byte) 0x8C, entries.get("EPO_GR_3.DAT"));
            if (entries.containsKey("EPO_GAL_7.DAT") && isTagAllowedByWatchMask(0x8D)) epoItems.put((byte) 0x8D, entries.get("EPO_GAL_7.DAT"));
            if (entries.containsKey("EPO_BDS_3.DAT") && isTagAllowedByWatchMask(0x8E)) epoItems.put((byte) 0x8E, entries.get("EPO_BDS_3.DAT"));
        }

        if (mode == AGPS_MODE_ELPO && !elpoItems.isEmpty()) {
            sLastPackedAgpsExpireMs = computeAgpsDatExpireMs(elpoItems.values());
            logInfo("[AGPS-ELPO] Packing " + elpoItems.size() + " ELPO constellation files (tags 0x95~0x98) into UIHH"
                    + (sLastPackedAgpsExpireMs > 0L ? (" (orbit valid until " + formatTimestampDisplay(sLastPackedAgpsExpireMs) + ")") : ""));
            return buildUihhContainerBytes(cl, elpoItems);
        }

        if (!epoItems.isEmpty()) {
            sLastPackedAgpsExpireMs = computeAgpsDatExpireMs(epoItems.values());
            logInfo("[AGPS-EPO] Packing EPO DAT files (" + epoItems.size() + " files) with tags 0x8C/0x8D/0x8E into UIHH"
                    + (sLastPackedAgpsExpireMs > 0L ? (" (orbit valid until " + formatTimestampDisplay(sLastPackedAgpsExpireMs) + ")") : ""));
            return buildUihhContainerBytes(cl, epoItems);
        }

        if (!elpoItems.isEmpty()) {
            sLastPackedAgpsExpireMs = computeAgpsDatExpireMs(elpoItems.values());
            logInfo("[AGPS-ELPO] Packing " + elpoItems.size() + " ELPO constellation files into UIHH");
            return buildUihhContainerBytes(cl, elpoItems);
        }

        return null;
    }

    /**
     * Parses the actual GNSS ephemeris validity end timestamp from Airoha/MTK EPO/ELPO .DAT
     * 72-byte satellite records (first 24 bits LE = hours since GPS epoch 1980-01-06 00:00:00 UTC,
     * each ephemeris slot covers 6 hours).
     */
    private static long computeAgpsDatExpireMs(java.util.Collection<byte[]> datFiles) {
        if (datFiles == null || datFiles.isEmpty()) return 0L;
        final long GPS_EPOCH_MS = 315964800000L; // 1980-01-06T00:00:00Z
        long minValidEndMs = Long.MAX_VALUE;
        for (byte[] data : datFiles) {
            if (data == null || data.length < 72) continue;
            int off = data.length - 72;
            int gpsHours = (data[off] & 0xFF)
                    | ((data[off + 1] & 0xFF) << 8)
                    | ((data[off + 2] & 0xFF) << 16);
            if (gpsHours > 350000 && gpsHours < 700000) { // ~2020..2059 sanity range
                long endMs = GPS_EPOCH_MS + (gpsHours + 6L) * 3600L * 1000L;
                if (endMs < minValidEndMs) {
                    minValidEndMs = endMs;
                }
            }
        }
        return (minValidEndMs != Long.MAX_VALUE) ? minValidEndMs : 0L;
    }

    /**
     * Builds the exact Huami/Zepp UIHH container (Lsx7) using standard IEEE CRC32 (identical to Lqn0.c([B)I).
     */
    private static int computeCrc32Int(byte[] data) {
        java.util.zip.CRC32 crc32 = new java.util.zip.CRC32();
        if (data != null) crc32.update(data);
        return (int) crc32.getValue();
    }

    private static byte[] buildUihhContainerBytes(ClassLoader cl, java.util.Map<Byte, byte[]> items) throws Exception {
        java.io.ByteArrayOutputStream bodyStream = new java.io.ByteArrayOutputStream();
        for (java.util.Map.Entry<Byte, byte[]> entry : items.entrySet()) {
            byte tag = entry.getKey();
            byte[] payload = entry.getValue();
            int crc = computeCrc32Int(payload);
            java.nio.ByteBuffer itemHeader = java.nio.ByteBuffer.allocate(10).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            itemHeader.put((byte) 0x01);
            itemHeader.put(tag);
            itemHeader.putInt(payload.length);
            itemHeader.putInt(crc);
            bodyStream.write(itemHeader.array());
            bodyStream.write(payload);
        }
        byte[] bodyBytes = bodyStream.toByteArray();
        int bodyCrc = computeCrc32Int(bodyBytes);

        java.nio.ByteBuffer header = java.nio.ByteBuffer.allocate(32).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        header.put(new byte[]{0x55, 0x49, 0x48, 0x48}); // "UIHH"
        header.put(new byte[]{0x04, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x01});
        header.putInt(bodyCrc);
        header.put(new byte[]{0x00, 0x00, 0x00, 0x00, 0x00, 0x00});
        header.putInt(bodyBytes.length);
        header.put(new byte[]{0x00, 0x00, 0x00, 0x00, 0x00, 0x00});

        byte[] out = new byte[32 + bodyBytes.length];
        System.arraycopy(header.array(), 0, out, 0, 32);
        System.arraycopy(bodyBytes, 0, out, 32, bodyBytes.length);
        return out;
    }

    private static byte[] httpGetBytes(String urlStr, String referer) throws Exception {
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(urlStr).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36");
        if (referer != null) {
            conn.setRequestProperty("Referer", referer);
        }
        int code = conn.getResponseCode();
        if (code != 200) {
            throw new java.io.IOException("HTTP " + code + " for " + urlStr);
        }
        try (java.io.InputStream is = conn.getInputStream();
             java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) {
                baos.write(buf, 0, n);
            }
            return baos.toByteArray();
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] httpGetZeppApiBytes(String urlStr, String appToken, String appName) throws Exception {
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(urlStr).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("apptoken", appToken);
        conn.setRequestProperty("appname", appName);
        conn.setRequestProperty("appplatform", "android_phone");
        conn.setRequestProperty("User-Agent", "Zepp/9.14.0");
        int code = conn.getResponseCode();
        if (code != 200) {
            throw new java.io.IOException("HTTP " + code + " for " + urlStr);
        }
        try (java.io.InputStream is = conn.getInputStream();
             java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) {
                baos.write(buf, 0, n);
            }
            return baos.toByteArray();
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] readAllBytes(java.io.File file) throws java.io.IOException {
        try (java.io.FileInputStream fis = new java.io.FileInputStream(file);
             java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream((int) file.length())) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) > 0) {
                baos.write(buf, 0, n);
            }
            return baos.toByteArray();
        }
    }

    private static void writeAllBytes(java.io.File file, byte[] data) throws java.io.IOException {
        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(file, false)) {
            fos.write(data);
            fos.flush();
        }
    }

    private static void scheduleTransferTimeout(long id, ClassLoader cl) {
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            if (TRANSFERS.finishAgps(id)) {
                sLastAgpsInstallStatus = 0xFB;
                notifyAgpsProgress(sAppContext, cl, 0, "AGPS 傳輸逾時，尚未確認更新", true, false);
                broadcastFirmwareKo(sAppContext, cl);
            }
        }, 300000L);
    }

    private static void runOneClickAgpsUpdateInService(Context ctx, ClassLoader cl, int mode) {
        if (ctx == null) ctx = sAppContext;
        if (ctx == null) return;
        if (!isAgpsFixEnabled(cl)) {
            notifyAgpsProgress(ctx, cl, 0, "AGPS 修正已關閉", true, false);
            return;
        }
        final long handshakeSeq = TRANSFERS.beginAgps();
        if (handshakeSeq == 0) {
            notifyAgpsProgress(ctx, cl, -1, "已有藍牙傳輸進行中，請稍後再試", true, false);
            return;
        }
        try {
            int normalized = normalizeAgpsMode(mode);
            sAgpsFormatMode = normalized;
            saveModuleConfigToNotifyPrefs(cl);
            String modeLabel = (normalized == AGPS_MODE_ELPO)
                    ? "Zepp 官方 ELPO (0x95~0x98)"
                    : "Zepp OS 6 EPO (0x8C~0x8E)";
            notifyAgpsProgress(ctx, cl, 5, "🌐 正在下載最新 " + modeLabel + " 星曆檔案...", false, true);

            java.io.File uihFile = downloadAndPackAgpsUihFile(ctx, cl, normalized);
            int kb = (int) (uihFile.length() / 1024L);

            // Pre-flight check: verify watch BLE connection & Endpoint 0x42 readiness, and boost BLE priority BEFORE sending [0x03, len]
            Object bleMgr = getBleManagerInstance(cl);
            boolean bleReady = isBleManagerConnected(bleMgr);
            boolean ep42Ready = false;
            if (bleMgr != null) {
                Object epMgr = findEndpointManagerFromBleManager(bleMgr);
                if (epMgr != null) {
                    try {
                        Object ok = HookBridge.callMethod(epMgr, "e", 0x42);
                        ep42Ready = (ok instanceof Boolean) && (Boolean) ok;
                        if (ep42Ready) bleReady = true;
                    } catch (Throwable ignored) {
                    }
                }
            }
            if (!isAgpsFixEnabled(cl)) {
                TRANSFERS.finishAgps(handshakeSeq);
                notifyAgpsProgress(ctx, cl, 0, "AGPS 修正已關閉", true, false);
                return;
            }
            if (!bleReady) {
                TRANSFERS.finishAgps(handshakeSeq);
                logInfo("[OneClickAGPS] Aborting before Endpoint 0x42 handshake: watch BLE not connected (bleMgr=" + (bleMgr != null) + ")");
                notifyAgpsProgress(ctx, cl, 0, "❌ 手錶尚未連線，請確認 Notify 已連上手錶後再試", true, false);
                return;
            }
            boostBlePriorityHigh(bleMgr);
            logInfo("[OneClickAGPS] Pre-flight OK: bleReady=" + bleReady + ", ep42Ready=" + ep42Ready + ", uihKB=" + kb + ", format=" + sLastPackedAgpsLabel);

            notifyAgpsProgress(ctx, cl, 12, "📦 " + sLastPackedAgpsLabel + " 封裝完成 (" + kb + " KB)，正在啟動手錶藍牙傳輸...", false, true);

            Class<?> genericFpClass = findClassSafe(cl, "com.mc.miband1.GenericFileProvider");
            final android.net.Uri fileUri = (genericFpClass != null && hasMethod(genericFpClass, "c", Context.class, java.io.File.class))
                    ? (android.net.Uri) HookBridge.callStaticMethod(genericFpClass, "c", ctx.getApplicationContext(), uihFile)
                    : android.net.Uri.fromFile(uihFile);

            final int agpsTypeExtra = AGPS_MODE_EPO; // Notify's Zepp OS 6 UIHH transfer pipeline uses type=2
            if (!TRANSFERS.ready(handshakeSeq, uihFile)) return;
            scheduleTransferTimeout(handshakeSeq, cl);
            final long dispatchMark = System.currentTimeMillis();
            sLastAgpsInstallStatus = -1;

            dispatchAgpsStartIntent(ctx, cl, agpsTypeExtra, fileUri);

            // Handshake watchdog: if Endpoint 0x42 [0x03, len] gets no response within 6s (stalled at 12%),
            // boost BLE priority and retry ONCE; if still no response after another 10s, fail cleanly instead of hanging at 12%.
            final Context finalCtx = ctx;
            final android.os.Handler mainHandler = new android.os.Handler(android.os.Looper.getMainLooper());
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (TRANSFERS.current() != handshakeSeq) return;
                    if (sAgpsTransferStartMs >= dispatchMark || sLastEndpoint42EventMs >= dispatchMark || sLastAgpsInstallStatus != -1) {
                        return;
                    }
                    logInfo("[OneClickAGPS] Endpoint 0x42 handshake stalled at 12% (>6s) -> boosting BLE & retrying once");
                    notifyAgpsProgress(finalCtx, cl, 12, "🔄 手錶尚未回應 AGPS 握手，自動重試連線中...", false, true);
                    boostBlePriorityHigh(getBleManagerInstance(cl));
                    dispatchAgpsStartIntent(finalCtx, cl, agpsTypeExtra, fileUri);

                    mainHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (TRANSFERS.current() != handshakeSeq) return;
                            if (sAgpsTransferStartMs >= dispatchMark || sLastEndpoint42EventMs >= dispatchMark || sLastAgpsInstallStatus != -1) {
                                return;
                            }
                            logInfo("[OneClickAGPS] Endpoint 0x42 handshake still silent after retry (>16s) -> failing cleanly");
                            if (!TRANSFERS.finishAgps(handshakeSeq)) return;
                            sLastAgpsInstallStatus = 0xFC;
                            notifyAgpsProgress(finalCtx, cl, 0, "❌ 手錶無回應 AGPS 握手 (Endpoint 0x42 超時)，請喚醒手錶螢幕後重試", true, false);
                            broadcastFirmwareKo(finalCtx, cl);
                        }
                    }, 10000L);
                }
            }, 6000L);
        } catch (Throwable t) {
            TRANSFERS.finishAgps(handshakeSeq);
            logError("[OneClickAGPS] Failed to download/start AGPS update", t);
            notifyAgpsProgress(ctx, cl, 0, "❌ 下載或封裝 AGPS 失敗: " + t.getMessage(), true, false);
        }
    }

    private static boolean isBleManagerConnected(Object bleMgr) {
        if (bleMgr == null) return false;
        // v24.1.2: BLEManager.x (boolean); v24.1.1: BLEManager.w (boolean)
        for (String bName : new String[]{"x", "w"}) {
            try {
                Field f = bleMgr.getClass().getDeclaredField(bName);
                if (f.getType() == boolean.class) {
                    f.setAccessible(true);
                    if (f.getBoolean(bleMgr)) return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return getBluetoothGattFromBleManager(bleMgr) != null;
    }

    private static Object findEndpointManagerFromBleManager(Object bleMgr) {
        if (bleMgr == null) return null;
        // v24.1.2: BLEManager.u (Lh90); v24.1.1: BLEManager.t (Lm20)
        for (String fName : new String[]{"u", "t"}) {
            try {
                Field f = bleMgr.getClass().getDeclaredField(fName);
                f.setAccessible(true);
                Object obj = f.get(bleMgr);
                if (obj != null && hasMethodWithReturn(obj.getClass(), "e", boolean.class, int.class)) {
                    return obj;
                }
            } catch (Throwable ignored) {
            }
        }
        for (Field f : bleMgr.getClass().getDeclaredFields()) {
            try {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                Object obj = f.get(bleMgr);
                if (obj != null && hasMethodWithReturn(obj.getClass(), "e", boolean.class, int.class)
                        && hasMethod(obj.getClass(), "b", int.class)) {
                    return obj;
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static void boostBlePriorityHigh(Object bleMgr) {
        if (bleMgr == null) return;
        try {
            for (String cdField : new String[]{"F1", "D1"}) {
                try {
                    HookBridge.setLongField(bleMgr, cdField, 0L);
                    break;
                } catch (Throwable ignored) {
                }
            }
            if (hasMethod(bleMgr.getClass(), "W0", int.class, boolean.class, boolean.class)) {
                HookBridge.callMethod(bleMgr, "W0", 1, false, true);
            } else if (hasMethod(bleMgr.getClass(), "S0", int.class, boolean.class)) {
                HookBridge.callMethod(bleMgr, "S0", 1, false);
            } else if (hasMethod(bleMgr.getClass(), "V0", int.class, boolean.class)) {
                HookBridge.callMethod(bleMgr, "V0", 1, false);
            } else {
                android.bluetooth.BluetoothGatt gatt = getBluetoothGattFromBleManager(bleMgr);
                if (gatt != null) {
                    gatt.requestConnectionPriority(android.bluetooth.BluetoothGatt.CONNECTION_PRIORITY_HIGH);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private static void dispatchAgpsStartIntent(Context ctx, ClassLoader cl, int agpsTypeExtra, android.net.Uri fileUri) {
        boolean dispatched = dispatchNotifyInternalIntent(ctx, cl,
                ACTION_NOTIFY_DO_AGPS_UUID, "com.mc.miband.doAgpsUpdate",
                "4436627f-408a-43f1-a12b-983c5b501c01", "4436627f-408a-43f1-a12b-983c5b501c01",
                agpsTypeExtra, fileUri);
        if (!dispatched) {
            Intent fallback = new Intent(ACTION_NOTIFY_DO_AGPS_UUID);
            fallback.setPackage(TARGET_PACKAGE);
            fallback.putExtra("firmwareFile", fileUri);
            fallback.putExtra("4436627f-408a-43f1-a12b-983c5b501c01", agpsTypeExtra);
            ctx.sendBroadcast(fallback);
            logInfo("[OneClickAGPS] Dispatched AGPS update UUID via standard broadcast fallback");
        }
    }

    // =========================================================================
    // 11. Xiaomi HyperOS Bluetooth Screen Unlock & AGPS Menu in BandSettingsActivity
    // =========================================================================
    private static final String UUID_SERVICE_FE95 = "0000fe95-0000-1000-8000-00805f9b34fb";
    private static final String UUID_SERVICE_FEE0 = "0000fee0-0000-1000-8000-00805f9b34fb";
    private static final String UUID_SERVICE_FEE1 = "0000fee1-0000-1000-8000-00805f9b34fb";
    private static final String UUID_CHAR_FEDD_WRITE = "0000fedd-0000-1000-8000-00805f9b34fb";
    private static final String UUID_CHAR_FEDE_READ = "0000fede-0000-1000-8000-00805f9b34fb";
    private static final String UUID_CHAR_FF0F_PAIR = "0000ff0f-0000-1000-8000-00805f9b34fb";
    private static final String PREF_UNLOCK_RSSI_TYPE = "balance2_unlock_rssi_type"; // 1=Close(-55), 2=Medium(-70), 3=Far(-85)
    private static final String PREF_GATT_SUMMARY = "balance2_gatt_summary";
    private static final String PREF_GATT_HAS_FEE1 = "balance2_gatt_has_fee1";
    private static final String PREF_GATT_HAS_FEDD = "balance2_gatt_has_fedd";
    private static final String PREF_GATT_HAS_FEDE = "balance2_gatt_has_fede";
    private static final String PREF_GATT_HAS_FE95 = "balance2_gatt_has_fe95";
    private static final String PREF_GATT_HAS_FF0F = "balance2_gatt_has_ff0f";

    private void hookBandSettingsUnlockUI(final ClassLoader cl) {
        try {
            final Class<?> bandSettingsClass = findClassSafe(cl, "com.mc.miband1.ui.settings.BandSettingsActivity");
            if (bandSettingsClass == null) {
                logError("Could not find BandSettingsActivity", null);
                return;
            }

            HookBridge.findAndHookMethod(bandSettingsClass, "onCreate", android.os.Bundle.class, new HookBridge.MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        final android.app.Activity activity = (android.app.Activity) param.thisObject;
                        sCurrentBandSettingsActivity = new java.lang.ref.WeakReference<>(activity);
                        loadModuleConfigFromPrefs(activity, cl);
                        injectAgpsSettingRow(activity, cl);
                        injectUnlockSettingRow(activity, cl);
                        // Request live GATT & MiBle dump from :NotifyService in background
                        Intent dumpIntent = new Intent(ACTION_DUMP_GATT);
                        dumpIntent.setPackage(TARGET_PACKAGE);
                        BridgeIpc.sendInternal(activity, dumpIntent);
                    } catch (Throwable t) {
                        logError("BandSettingsActivity.onCreate UI injection failed", t);
                    }
                }
            });

            if (hasMethod(bandSettingsClass, "onResume")) {
                HookBridge.findAndHookMethod(bandSettingsClass, "onResume", new HookBridge.MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            final android.app.Activity activity = (android.app.Activity) param.thisObject;
                            sCurrentBandSettingsActivity = new java.lang.ref.WeakReference<>(activity);
                            loadModuleConfigFromPrefs(activity, cl);
                            updateAgpsRowSubtitle(activity, cl);
                            updateUnlockRowSubtitle(activity, cl);
                            // If already bound to HyperOS unlock and BT unlock switch is enabled, auto-sync RSSI threshold with IBluetoothMiBle
                            if (isBtUnlockEnabled(cl)) {
                                String mac = getWatchBleMac(activity, cl);
                                if (isWatchBoundToHyperOsUnlock(activity, mac)) {
                                    int rssi = getConfiguredUnlockRssi(activity, cl);
                                    connectAndControlMiBleService(activity.getApplicationContext(), mac, rssi, false, null);
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                });
            } else {
                HookBridge.findAndHookMethod(android.app.Activity.class, "onResume", new HookBridge.MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (param.thisObject != null && param.thisObject.getClass() == bandSettingsClass) {
                            try {
                                final android.app.Activity activity = (android.app.Activity) param.thisObject;
                                sCurrentBandSettingsActivity = new java.lang.ref.WeakReference<>(activity);
                                loadModuleConfigFromPrefs(activity, cl);
                                updateAgpsRowSubtitle(activity, cl);
                                updateUnlockRowSubtitle(activity, cl);
                                if (isBtUnlockEnabled(cl)) {
                                    String mac = getWatchBleMac(activity, cl);
                                    if (isWatchBoundToHyperOsUnlock(activity, mac)) {
                                        int rssi = getConfiguredUnlockRssi(activity, cl);
                                        connectAndControlMiBleService(activity.getApplicationContext(), mac, rssi, false, null);
                                    }
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                });
            }

            logInfo("Hooked BandSettingsActivity for AGPS Update & Xiaomi HyperOS Bluetooth Unlock menus");
        } catch (Throwable t) {
            logError("hookBandSettingsUnlockUI failed", t);
        }
    }

    private static void refreshBandSettingsRowsOnUiThread(final ClassLoader cl) {
        try {
            java.lang.ref.WeakReference<android.app.Activity> ref = sCurrentBandSettingsActivity;
            final android.app.Activity activity = (ref != null) ? ref.get() : null;
            if (activity == null || activity.isFinishing()) return;
            activity.runOnUiThread(() -> {
                try {
                    injectAgpsSettingRow(activity, cl);
                    injectUnlockSettingRow(activity, cl);
                    updateAgpsRowSubtitle(activity, cl);
                    updateUnlockRowSubtitle(activity, cl);
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private static void updateCustomAgpsProgressDialogOnUiThread(
            final ClassLoader cl, final int pct, final String msg, final boolean done, final boolean success) {
        try {
            java.lang.ref.WeakReference<android.app.Activity> ref = sCurrentBandSettingsActivity;
            final android.app.Activity activity = (ref != null) ? ref.get() : null;
            if (activity == null || activity.isFinishing()) return;
            activity.runOnUiThread(() -> {
                try {
                    android.app.ProgressDialog pd = sCustomAgpsProgressDialog;
                    if (pd != null && pd.isShowing()) {
                        if (msg != null && !msg.isEmpty()) {
                            pd.setMessage(msg + (pct >= 0 ? " (" + pct + "%)" : ""));
                        }
                        if (done) {
                            try {
                                pd.dismiss();
                            } catch (Throwable ignored) {
                            }
                            sCustomAgpsProgressDialog = null;
                            android.widget.Toast.makeText(activity,
                                    msg != null ? msg : (success ? "✅ AGPS 更新完成" : "❌ AGPS 更新失敗"),
                                    android.widget.Toast.LENGTH_LONG).show();
                        }
                    }
                    updateAgpsRowSubtitle(activity, cl);
                } catch (Throwable ignored) {
                }
            });
        } catch (Throwable ignored) {
        }
    }

    private static String formatTimestampDisplay(long tsMs) {
        if (tsMs <= 0L) return "尚未記錄";
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault());
        return sdf.format(new java.util.Date(tsMs));
    }

    private static String formatExpireDisplay(long expMs) {
        if (expMs <= 0L) return "未知 (更新後自動計算)";
        java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        long diffMs = expMs - System.currentTimeMillis();
        if (diffMs > 0L) {
            long days = diffMs / (24L * 3600L * 1000L);
            long hours = (diffMs % (24L * 3600L * 1000L)) / (3600L * 1000L);
            return sdf.format(new java.util.Date(expMs)) + " (剩餘 " + days + " 天 " + hours + " 小時)";
        } else {
            long overHours = (-diffMs) / (3600L * 1000L);
            return "⚠️ 已過期 (" + sdf.format(new java.util.Date(expMs)) + "，已過期 " + overHours + " 小時)";
        }
    }

    private static android.view.View findViewByResNameOrFallback(android.app.Activity activity, String resName, int... fallbackIds) {
        if (activity == null) return null;
        try {
            int id = activity.getResources().getIdentifier(resName, "id", activity.getPackageName());
            if (id != 0) {
                android.view.View v = activity.findViewById(id);
                if (v != null) return v;
            }
        } catch (Throwable ignored) {
        }
        for (int fid : fallbackIds) {
            android.view.View v = activity.findViewById(fid);
            if (v != null) return v;
        }
        return null;
    }

    private static void injectAgpsSettingRow(final android.app.Activity activity, final ClassLoader cl) {
        android.view.View weatherRow = findViewByResNameOrFallback(activity, "relativeWeather", 0x7f0a0da0, 0x7f0a0d94);
        android.view.ViewGroup parentGroup = null;
        int insertIndex = 0;

        if (weatherRow != null && weatherRow.getParent() instanceof android.view.ViewGroup) {
            parentGroup = (android.view.ViewGroup) weatherRow.getParent();
            insertIndex = parentGroup.indexOfChild(weatherRow);
            if (insertIndex < 0) insertIndex = 0;
        } else {
            android.view.View content = activity.findViewById(android.R.id.content);
            parentGroup = findFirstScrollableLinearLayout(content);
        }

        if (parentGroup == null) {
            return;
        }

        if (parentGroup.findViewWithTag("balance2_agps_update_row") != null) {
            updateAgpsRowSubtitle(activity, cl);
            return;
        }

        float density = activity.getResources().getDisplayMetrics().density;
        int padH = (int) (16 * density + 0.5f);
        int padV = (int) (14 * density + 0.5f);

        int titleColor = 0xFFFFFFFF;
        int subColor = 0xFFB0BEC5;
        android.view.View existingSub = findViewByResNameOrFallback(activity, "textViewWeatherHint", 0x7f0a1535, 0x7f0a1514);
        if (existingSub instanceof android.widget.TextView) {
            subColor = ((android.widget.TextView) existingSub).getCurrentTextColor();
        }
        if (weatherRow instanceof android.view.ViewGroup) {
            android.widget.TextView firstTv = findFirstTextView((android.view.ViewGroup) weatherRow, existingSub);
            if (firstTv != null) {
                titleColor = firstTv.getCurrentTextColor();
            }
        }

        android.widget.LinearLayout row = new android.widget.LinearLayout(activity);
        row.setTag("balance2_agps_update_row");
        row.setOrientation(android.widget.LinearLayout.VERTICAL);
        row.setPadding(padH, padV, padH, padV);
        row.setClickable(true);
        row.setFocusable(true);

        android.util.TypedValue outValue = new android.util.TypedValue();
        if (activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
            row.setBackgroundResource(outValue.resourceId);
        }

        android.widget.TextView titleTv = new android.widget.TextView(activity);
        titleTv.setText("更新 AGPS 衛星定位星曆 (Zepp OS 6)");
        titleTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16);
        titleTv.setTextColor(titleColor);
        titleTv.setTypeface(titleTv.getTypeface(), android.graphics.Typeface.BOLD);

        android.widget.TextView subTv = new android.widget.TextView(activity);
        subTv.setTag("balance2_agps_update_sub");
        subTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
        subTv.setTextColor(subColor);
        subTv.setPadding(0, (int) (4 * density + 0.5f), 0, 0);

        row.addView(titleTv, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(subTv, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));

        row.setOnClickListener(v -> showAgpsUpdateDialog(activity, cl));

        android.view.View divider = new android.view.View(activity);
        divider.setTag("balance2_agps_update_divider");
        divider.setBackgroundColor(0x22888888);
        android.widget.LinearLayout.LayoutParams divLp = new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, (int) (1 * density)));

        parentGroup.addView(row, insertIndex, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        parentGroup.addView(divider, insertIndex + 1, divLp);

        updateAgpsRowSubtitle(activity, cl);
        logInfo("Injected '更新 AGPS 衛星定位星曆 (Zepp OS 6)' row into BandSettingsActivity at index " + insertIndex);
    }

    private static void updateAgpsRowSubtitle(final android.app.Activity activity, final ClassLoader cl) {
        try {
            android.view.View root = activity.findViewById(android.R.id.content);
            if (root == null) return;
            android.view.View rowView = root.findViewWithTag("balance2_agps_update_row");
            android.view.View divView = root.findViewWithTag("balance2_agps_update_divider");
            boolean enabled = isAgpsFixEnabled(cl);
            if (rowView != null) {
                rowView.setVisibility(enabled ? android.view.View.VISIBLE : android.view.View.GONE);
            }
            if (divView != null) {
                divView.setVisibility(enabled ? android.view.View.VISIBLE : android.view.View.GONE);
            }
            if (!enabled) return;

            android.view.View subView = root.findViewWithTag("balance2_agps_update_sub");
            if (!(subView instanceof android.widget.TextView)) return;
            android.widget.TextView subTv = (android.widget.TextView) subView;

            loadModuleConfigFromPrefs(activity, cl);

            String modeStr = (sAgpsFormatMode == AGPS_MODE_ELPO)
                    ? "ELPO 優先 (0x95~0x98，失敗自動回退 EPO)"
                    : "EPO (0x8C/0x8D/0x8E - 免 Token)";

            StringBuilder sb = new StringBuilder();
            sb.append("上次成功更新：").append(formatTimestampDisplay(sAgpsLastUpdateMs)).append("\n");
            sb.append("AGPS 過期時間：").append(formatExpireDisplay(sAgpsExpireMs)).append("\n");
            sb.append("封裝格式：").append(modeStr).append(" | 點擊立即更新或切換設定");

            subTv.setText(sb.toString());
        } catch (Throwable t) {
            logError("updateAgpsRowSubtitle failed", t);
        }
    }

    private static void startOneClickAgpsWithProgressDialog(
            final android.app.Activity activity, final ClassLoader cl, final int mode) {
        int normalized = normalizeAgpsMode(mode);
        sAgpsFormatMode = normalized;
        saveModuleConfigToNotifyPrefs(cl);
        updateAgpsRowSubtitle(activity, cl);

        try {
            if (sCustomAgpsProgressDialog != null && sCustomAgpsProgressDialog.isShowing()) {
                sCustomAgpsProgressDialog.dismiss();
            }
            android.app.ProgressDialog pd = new android.app.ProgressDialog(activity);
            pd.setTitle("正在更新 Balance 2 AGPS 星曆");
            pd.setMessage(normalized == AGPS_MODE_ELPO
                    ? "正在下載 Zepp 官方 ELPO 星曆並打包 UIHH..."
                    : "正在下載 FreeMyBand EPO 星曆並打包 UIHH...");
            pd.setIndeterminate(false);
            pd.setCancelable(true);
            pd.show();
            sCustomAgpsProgressDialog = pd;
        } catch (Throwable ignored) {
        }

        Intent intent = new Intent(BridgeIpc.INTERNAL_AGPS);
        intent.setPackage(TARGET_PACKAGE);
        intent.putExtra(MainActivity.KEY_AGPS_FORMAT, normalized);
        BridgeIpc.sendInternal(activity, intent);
    }

    private static void showAgpsUpdateDialog(final android.app.Activity activity, final ClassLoader cl) {
        loadModuleConfigFromPrefs(activity, cl);

        String modeLabel = (sAgpsFormatMode == AGPS_MODE_ELPO)
                ? "Zepp 官方 ELPO (0x95~0x98: GPS/GLO/GAL/BDS，失敗自動回退 EPO)"
                : "FreeMyBand EPO (0x8C~0x8E: EPO_GR_3/GAL_7/BDS_3.DAT)";

        final String[] items = new String[]{
                "1. 🚀 一鍵更新 AGPS (Zepp 官方 ELPO 優先，推薦)",
                "2. 🛰️ 一鍵更新 AGPS (FreeMyBand EPO，免 Token)",
                "3. 📦 使用原版選單頁面更新 (開啟 Notify 韌體/AGPS 更新頁)",
                "4. 🎛️ 開啟 Balance 2 模組設定中心 (管理各項開關與 Zepp Token)"
        };

        android.app.AlertDialog.Builder builder = new android.app.AlertDialog.Builder(activity);
        builder.setTitle("更新 AGPS 星曆 (Zepp OS 6)");
        builder.setItems(items, (dialog, which) -> {
            if (which == 0) {
                startOneClickAgpsWithProgressDialog(activity, cl, AGPS_MODE_ELPO);
            } else if (which == 1) {
                startOneClickAgpsWithProgressDialog(activity, cl, AGPS_MODE_EPO);
            } else if (which == 2) {
                try {
                    Class<?> updateFwClass = findClassSafe(cl, "com.mc.miband1.ui.updateFirmware.UpdateFirmwareActivity");
                    if (updateFwClass != null) {
                        Intent fwIntent = new Intent(activity, updateFwClass);
                        activity.startActivity(fwIntent);
                    }
                } catch (Throwable t) {
                    android.widget.Toast.makeText(activity, "無法開啟更新頁: " + t.getMessage(), android.widget.Toast.LENGTH_SHORT).show();
                }
            } else if (which == 3) {
                try {
                    Intent modIntent = new Intent();
                    modIntent.setClassName("com.amazfit.balance2fix", "com.amazfit.balance2fix.MainActivity");
                    modIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    activity.startActivity(modIntent);
                } catch (Throwable t) {
                    android.widget.Toast.makeText(activity, "無法開啟模組設定頁: " + t.getMessage(), android.widget.Toast.LENGTH_SHORT).show();
                }
            }
        });
        builder.setNeutralButton("查看詳細狀態", (d, w) -> {
            new android.app.AlertDialog.Builder(activity)
                    .setTitle("Balance 2 (Zepp OS 6) AGPS 狀態與原理")
                    .setMessage("【目前 AGPS 記錄】\n"
                            + "• 上次成功更新：" + formatTimestampDisplay(sAgpsLastUpdateMs) + "\n"
                            + "• AGPS 過期時間：" + formatExpireDisplay(sAgpsExpireMs) + "\n"
                            + "• 預設封裝格式：" + modeLabel + "\n"
                            + "• Zepp Token 狀態：" + (hasZeppAppToken() ? "已設定 (支援官方 ELPO)" : "未設定 (將自動改用 EPO)") + "\n\n"
                            + "【修正內容說明】\n"
                            + "1. 繞過原版 BLEManager 的每包 600ms 強制延遲 (改用 WRITE_TYPE_NO_RESPONSE + HIGH 連線優先級)，數秒內傳完。\n"
                            + "2. 依據 Balance 2 Endpoint 0x0A 硬體遮罩 (0x000F1C00)：第一優先支援 Airoha ELPO (0x95~0x98)，次優先支援 EPO (0x8C~0x8E)，硬體不支援舊版 LTO (0x8B)。")
                    .setPositiveButton("立即更新 (ELPO/EPO)", (d2, w2) -> startOneClickAgpsWithProgressDialog(activity, cl, AGPS_MODE_ELPO))
                    .setNegativeButton("返回", null)
                    .show();
        });
        builder.setNegativeButton("取消", null);
        builder.show();
    }

    private static void injectUnlockSettingRow(final android.app.Activity activity, final ClassLoader cl) {
        // id/relativeWeather is the top Weather setting row in BandSettingsActivity (0x7f0a0da0 in v24.1.1, 0x7f0a0d94 in v24.0.3)
        android.view.View weatherRow = findViewByResNameOrFallback(activity, "relativeWeather", 0x7f0a0da0, 0x7f0a0d94);
        android.view.ViewGroup parentGroup = null;
        int insertIndex = 0;

        if (weatherRow != null && weatherRow.getParent() instanceof android.view.ViewGroup) {
            parentGroup = (android.view.ViewGroup) weatherRow.getParent();
            insertIndex = parentGroup.indexOfChild(weatherRow);
            if (insertIndex < 0) insertIndex = 0;
        } else {
            android.view.View content = activity.findViewById(android.R.id.content);
            parentGroup = findFirstScrollableLinearLayout(content);
        }

        if (parentGroup == null) {
            logError("Could not find parent LinearLayout in BandSettingsActivity", null);
            return;
        }

        // Avoid duplicate injection
        if (parentGroup.findViewWithTag("balance2_hyperos_unlock_row") != null) {
            updateUnlockRowSubtitle(activity, cl);
            return;
        }

        float density = activity.getResources().getDisplayMetrics().density;
        int padH = (int) (16 * density + 0.5f);
        int padV = (int) (14 * density + 0.5f);

        // Extract theme text colors from existing row if possible
        int titleColor = 0xFFFFFFFF;
        int subColor = 0xFFB0BEC5;
        android.view.View existingSub = findViewByResNameOrFallback(activity, "textViewWeatherHint", 0x7f0a1535, 0x7f0a1514);
        if (existingSub instanceof android.widget.TextView) {
            subColor = ((android.widget.TextView) existingSub).getCurrentTextColor();
        }
        if (weatherRow instanceof android.view.ViewGroup) {
            android.widget.TextView firstTv = findFirstTextView((android.view.ViewGroup) weatherRow, existingSub);
            if (firstTv != null) {
                titleColor = firstTv.getCurrentTextColor();
            }
        }

        android.widget.LinearLayout row = new android.widget.LinearLayout(activity);
        row.setTag("balance2_hyperos_unlock_row");
        row.setOrientation(android.widget.LinearLayout.VERTICAL);
        row.setPadding(padH, padV, padH, padV);
        row.setClickable(true);
        row.setFocusable(true);

        // Apply ripple / selectable item background
        android.util.TypedValue outValue = new android.util.TypedValue();
        if (activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
            row.setBackgroundResource(outValue.resourceId);
        }

        android.widget.TextView titleTv = new android.widget.TextView(activity);
        titleTv.setText("小米 HyperOS 藍牙螢幕解鎖 (Balance 2)");
        titleTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16);
        titleTv.setTextColor(titleColor);
        titleTv.setTypeface(titleTv.getTypeface(), android.graphics.Typeface.BOLD);

        android.widget.TextView subTv = new android.widget.TextView(activity);
        subTv.setTag("balance2_hyperos_unlock_sub");
        subTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
        subTv.setTextColor(subColor);
        subTv.setPadding(0, (int) (4 * density + 0.5f), 0, 0);

        row.addView(titleTv, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        row.addView(subTv, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));

        row.setOnClickListener(v -> showBluetoothUnlockDialog(activity, cl));

        // Divider line matching Notify's "line" tag
        android.view.View divider = new android.view.View(activity);
        divider.setTag("balance2_hyperos_unlock_divider");
        divider.setBackgroundColor(0x22888888);
        android.widget.LinearLayout.LayoutParams divLp = new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, (int) (1 * density)));

        parentGroup.addView(row, insertIndex, new android.widget.LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        parentGroup.addView(divider, insertIndex + 1, divLp);

        updateUnlockRowSubtitle(activity, cl);
        logInfo("Injected '小米 HyperOS 藍牙螢幕解鎖 (Balance 2)' row into BandSettingsActivity at index " + insertIndex);
    }

    private static void updateUnlockRowSubtitle(final android.app.Activity activity, final ClassLoader cl) {
        try {
            android.view.View root = activity.findViewById(android.R.id.content);
            if (root == null) return;
            android.view.View rowView = root.findViewWithTag("balance2_hyperos_unlock_row");
            android.view.View divView = root.findViewWithTag("balance2_hyperos_unlock_divider");
            boolean enabled = isBtUnlockEnabled(cl);
            if (rowView != null) {
                rowView.setVisibility(enabled ? android.view.View.VISIBLE : android.view.View.GONE);
            }
            if (divView != null) {
                divView.setVisibility(enabled ? android.view.View.VISIBLE : android.view.View.GONE);
            }
            if (!enabled) return;

            android.view.View subView = root.findViewWithTag("balance2_hyperos_unlock_sub");
            if (!(subView instanceof android.widget.TextView)) return;
            android.widget.TextView subTv = (android.widget.TextView) subView;

            String watchMac = getWatchBleMac(activity, cl);
            boolean keyguardSecure = isKeyguardSecure(activity);
            int sysStatus = getSystemUnlockStatus(activity);
            String sysMac = getSystemUnlockAddress(activity);
            boolean isBoundThisWatch = (sysStatus == 1 && watchMac != null && !watchMac.isEmpty() && watchMac.equalsIgnoreCase(sysMac));

            int rssiType = getConfiguredUnlockRssiType(activity, cl);
            String distStr = (rssiType == 1) ? "近 (-55dBm)" : (rssiType == 3 ? "遠 (-85dBm)" : "適中 (-70dBm)");

            SharedPreferences sp = getNotifySharedPrefs(cl);
            String gattFlag = "尚未掃描";
            if (sp != null && (sp.contains(PREF_GATT_HAS_FEE1) || sp.contains(PREF_GATT_HAS_FE95))) {
                boolean hasFee1 = sp.getBoolean(PREF_GATT_HAS_FEE1, true);
                boolean hasFedd = sp.getBoolean(PREF_GATT_HAS_FEDD, true);
                boolean hasFede = sp.getBoolean(PREF_GATT_HAS_FEDE, true);
                gattFlag = (hasFee1 && hasFedd && hasFede) ? "✅ FEE1(FEDD/FEDE) 支援" : "FEE1=" + hasFee1;
            }

            StringBuilder sb = new StringBuilder();
            if (!keyguardSecure) {
                sb.append("狀態：手機尚未設定螢幕鎖定密碼\n");
            } else if (isBoundThisWatch) {
                sb.append("狀態：✅ 已啟用並綁定 Balance 2 (").append(watchMac).append(")\n");
            } else if (sysStatus == 1 && sysMac != null && !sysMac.isEmpty()) {
                sb.append("狀態：⚠️ 系統目前已綁定其他裝置 (").append(sysMac).append(")\n");
            } else {
                sb.append("狀態：未啟用 (點擊以綁定 Balance 2 解鎖手機)\n");
            }
            sb.append("手錶 BLE MAC：").append(watchMac != null ? watchMac : "未知")
              .append(" | 距離：").append(distStr)
              .append(" | GATT：").append(gattFlag);

            subTv.setText(sb.toString());
        } catch (Throwable t) {
            logError("updateUnlockRowSubtitle failed", t);
        }
    }

    private static void showBluetoothUnlockDialog(final android.app.Activity activity, final ClassLoader cl) {
        final String watchMac = getWatchBleMac(activity, cl);
        final String watchName = getWatchName(activity, cl);
        final int sysStatus = getSystemUnlockStatus(activity);
        final String sysMac = getSystemUnlockAddress(activity);
        final String sysName = getSystemUnlockName(activity);
        final int rssiType = getConfiguredUnlockRssiType(activity, cl);
        final String distLabel = (rssiType == 1) ? "近 (-55 dBm)" : (rssiType == 3 ? "遠 (-85 dBm)" : "適中 (-70 dBm)");

        SharedPreferences sp = getNotifySharedPrefs(cl);
        boolean hasFee1 = sp == null || sp.getBoolean(PREF_GATT_HAS_FEE1, true);
        boolean hasFedd = sp == null || sp.getBoolean(PREF_GATT_HAS_FEDD, true);
        boolean hasFede = sp == null || sp.getBoolean(PREF_GATT_HAS_FEDE, true);

        String header = "手錶名稱：" + (watchName != null ? watchName : "Amazfit Balance 2")
                + "\n手錶 BLE MAC：" + (watchMac != null ? watchMac : "未知")
                + "\n系統解鎖狀態：" + (sysStatus == 1 ? "✅ 已開啟 (status=1)" : "未開啟 (status=" + sysStatus + ")")
                + "\n系統綁定 MAC：" + (sysMac != null && !sysMac.isEmpty() ? sysMac : "無")
                + (sysName != null && !sysName.isEmpty() ? " (" + sysName + ")" : "")
                + "\n目前解鎖距離：" + distLabel
                + "\n韌體解鎖 GATT：FEE1=" + (hasFee1 ? "✅有" : "❌無")
                + ", FEDD(寫)=" + (hasFedd ? "✅有" : "❌無")
                + ", FEDE(讀)=" + (hasFede ? "✅有" : "❌無");

        final String[] items = new String[]{
                "1. 🚀 綁定 Balance 2 為小米藍牙解鎖裝置 (帶入 BLE MAC: " + (watchMac != null ? watchMac : "") + ")",
                "2. ⚙️ 開啟小米系統「藍牙設備解鎖」管理頁面 (檢視/切換開關)",
                "3. 📏 設定解鎖距離門檻 (目前：" + distLabel + ")",
                "4. 🔍 檢視 Balance 2 實機 BLE GATT 服務表與解鎖特徵報告",
                "5. 🔒 開啟小米系統密碼與安全性設定 (備用入口)"
        };

        android.widget.LinearLayout container = new android.widget.LinearLayout(activity);
        container.setOrientation(android.widget.LinearLayout.VERTICAL);
        float density = activity.getResources().getDisplayMetrics().density;
        int pad = (int) (20 * density + 0.5f);

        android.widget.TextView infoTv = new android.widget.TextView(activity);
        infoTv.setText(header);
        infoTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13);
        infoTv.setPadding(pad, (int) (12 * density), pad, (int) (8 * density));
        container.addView(infoTv);

        android.app.AlertDialog.Builder builder = new android.app.AlertDialog.Builder(activity);
        builder.setTitle("小米 HyperOS 藍牙螢幕解鎖 (Balance 2)");
        builder.setCustomTitle(null);
        builder.setItems(items, (dialog, which) -> {
            if (which == 0) {
                // 1. Launch MiuiSecurityBluetoothSettings with BLE MAC in extra.NAME (opens MiuiSecurityBluetoothMatchDeviceFragment directly)
                Intent pairIntent = new Intent(ACTION_PAIR_UNLOCK_CHAR);
                pairIntent.setPackage(TARGET_PACKAGE);
                BridgeIpc.sendInternal(activity, pairIntent);
                launchMiuiSecurityBluetoothSettings(activity, watchMac);
            } else if (which == 1) {
                // 2. Open MiuiSecurityBluetoothSettingsFragment management screen
                try {
                    Intent mgmtIntent = new Intent("android.intent.action.MAIN");
                    mgmtIntent.setClassName("com.android.settings", "com.android.settings.MiuiSecurityBluetoothSettings");
                    mgmtIntent.putExtra(":android:show_fragment", "com.android.settings.MiuiSecurityBluetoothSettingsFragment");
                    activity.startActivity(mgmtIntent);
                } catch (Throwable t) {
                    android.widget.Toast.makeText(activity, "無法開啟藍牙解鎖管理頁: " + t.getMessage(), android.widget.Toast.LENGTH_SHORT).show();
                }
            } else if (which == 2) {
                // 3. Distance threshold selector
                showDistanceSelectionDialog(activity, cl, watchMac);
            } else if (which == 3) {
                // 4. Full GATT & MiBle diagnostic report
                showGattDiagnosticDialog(activity, cl, watchMac);
            } else if (which == 4) {
                // 5. Fallback Security Settings
                try {
                    Intent secIntent = new Intent("android.settings.SECURITY_SETTINGS");
                    activity.startActivity(secIntent);
                } catch (Throwable t) {
                    android.widget.Toast.makeText(activity, "無法開啟安全性設定: " + t.getMessage(), android.widget.Toast.LENGTH_SHORT).show();
                }
            }
        });
        builder.setNeutralButton("狀態說明", (d, w) -> {
            new android.app.AlertDialog.Builder(activity)
                    .setTitle("Balance 2 藍牙解鎖技術說明")
                    .setMessage(header + "\n\n【逆向分析結論】\n"
                            + "1. 經逆向小米 HyperOS 的 MiuiBluetooth.apk (LD0/A UnlockProperty) 與實機掃描 Balance 2 的 BLE GATT 表，證實 Balance 2 韌體完整保留了小米/華米藍牙解鎖專屬的 0xFEE1 服務與 0xFEDD (寫入挑戰金鑰) / 0xFEDE (讀取加密回應) 特徵值！\n"
                            + "2. Zepp App 僅因在產品設定檔中隱藏了 Balance 2 的入口，且小米設定若不帶入 'android.bluetooth.device.extra.NAME' 無法直接掃描已連線的 BLE 手錶。\n"
                            + "3. 點擊選項 1 即會按照 Zepp 原生 ScreenUnlockActivity (Lxtt.h) 的方式將手錶 BLE MAC (" + watchMac + ") 傳入 MiuiSecurityBluetoothMatchDeviceFragment 進行金鑰配對綁定。")
                    .setPositiveButton("返回選單", (d2, w2) -> showBluetoothUnlockDialog(activity, cl))
                    .show();
        });
        builder.setNegativeButton("關閉", null);
        builder.show();
    }

    private static void showDistanceSelectionDialog(final android.app.Activity activity, final ClassLoader cl, final String watchMac) {
        final String[] distOptions = new String[]{
                "近 (Close: -55 dBm)",
                "適中 (Medium: -70 dBm) [預設]",
                "遠 (Farther: -85 dBm)"
        };
        int currentType = getConfiguredUnlockRssiType(activity, cl);
        int checkedItem = Math.max(0, Math.min(2, currentType - 1));

        new android.app.AlertDialog.Builder(activity)
                .setTitle("設定藍牙解鎖距離門檻")
                .setSingleChoiceItems(distOptions, checkedItem, (dialog, which) -> {
                    int newType = which + 1;
                    SharedPreferences sp = getNotifySharedPrefs(cl);
                    if (sp != null) {
                        sp.edit().putInt(PREF_UNLOCK_RSSI_TYPE, newType).apply();
                    }
                    int rssi = (newType == 1) ? -55 : (newType == 3 ? -85 : -70);
                    dialog.dismiss();
                    updateUnlockRowSubtitle(activity, cl);
                    if (watchMac != null && !watchMac.isEmpty()) {
                        connectAndControlMiBleService(activity.getApplicationContext(), watchMac, rssi, false, msg -> {
                            activity.runOnUiThread(() -> {
                                android.widget.Toast.makeText(activity,
                                        "已設定解鎖距離門檻為 " + rssi + " dBm\n" + msg,
                                        android.widget.Toast.LENGTH_LONG).show();
                            });
                        });
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static void showGattDiagnosticDialog(final android.app.Activity activity, final ClassLoader cl, final String watchMac) {
        // Trigger fresh GATT dump in :NotifyService
        Intent dumpIntent = new Intent(ACTION_DUMP_GATT);
        dumpIntent.setPackage(TARGET_PACKAGE);
        BridgeIpc.sendInternal(activity, dumpIntent);

        android.widget.Toast.makeText(activity, "正在讀取手錶 BLE GATT 服務與小米 MiBle 狀態...", android.widget.Toast.LENGTH_SHORT).show();

        new Thread(() -> {
            try {
                Thread.sleep(900L);
            } catch (Throwable ignored) {
            }
            int rssi = getConfiguredUnlockRssi(activity, cl);
            connectAndControlMiBleService(activity.getApplicationContext(), watchMac, rssi, false, miBleReport -> {
                activity.runOnUiThread(() -> {
                    updateUnlockRowSubtitle(activity, cl);
                    SharedPreferences sp = getNotifySharedPrefs(cl);
                    String gattReport = sp != null ? sp.getString(PREF_GATT_SUMMARY, "尚未取得 GATT 服務表 (請確認手錶目前已連線至 Notify)") : "無法讀取 SharedPreferences";
                    String fullText = "=== 小米 HyperOS MiBle 服務診斷 ===\n"
                            + miBleReport
                            + "\n\n=== Amazfit Balance 2 實機 GATT 服務表 ===\n"
                            + gattReport;
                    logInfo("[DiagnosticReport]\n" + fullText);

                    android.widget.ScrollView sv = new android.widget.ScrollView(activity);
                    android.widget.TextView tv = new android.widget.TextView(activity);
                    float density = activity.getResources().getDisplayMetrics().density;
                    int pad = (int) (16 * density + 0.5f);
                    tv.setPadding(pad, pad, pad, pad);
                    tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12);
                    tv.setTextIsSelectable(true);
                    tv.setText(fullText);
                    sv.addView(tv);

                    new android.app.AlertDialog.Builder(activity)
                            .setTitle("Balance 2 GATT 與藍牙解鎖診斷")
                            .setView(sv)
                            .setPositiveButton("確定", null)
                            .setNeutralButton("複製報告", (d, w) -> {
                                android.content.ClipboardManager cm = (android.content.ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                                if (cm != null) {
                                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Balance2GattReport", fullText));
                                    android.widget.Toast.makeText(activity, "診斷報告已複製到剪貼簿", android.widget.Toast.LENGTH_SHORT).show();
                                }
                            })
                            .show();
                });
            });
        }, "Balance2Fix-DiagDialog").start();
    }

    /**
     * Exact implementation of Zepp's Lxtt.h(FragmentActivity, int, String) from com.xiaomi.hm.health.ui.smartplay.ScreenUnlockActivity:
     * Passes the watch BLE MAC address in "android.bluetooth.device.extra.NAME" to com.android.settings.MiuiSecurityBluetoothSettings.
     */
    private static void launchMiuiSecurityBluetoothSettings(final android.app.Activity activity, final String watchBleMac) {
        try {
            boolean keyguardSecure = isKeyguardSecure(activity);
            Intent intent = new Intent();
            if (keyguardSecure && watchBleMac != null && !watchBleMac.isEmpty()) {
                intent.putExtra("android.bluetooth.device.extra.NAME", watchBleMac);
            }
            intent.setComponent(new android.content.ComponentName(
                    "com.android.settings",
                    "com.android.settings.MiuiSecurityBluetoothSettings"));
            logInfo("[UnlockUI] Launching MiuiSecurityBluetoothSettings with extra.NAME=" + watchBleMac + " (keyguardSecure=" + keyguardSecure + ")");
            activity.startActivityForResult(intent, 0x100);
        } catch (Throwable t) {
            logError("[UnlockUI] Failed to launch MiuiSecurityBluetoothSettings", t);
            android.widget.Toast.makeText(activity, "無法啟動 MiuiSecurityBluetoothSettings: " + t.getMessage(), android.widget.Toast.LENGTH_LONG).show();
        }
    }

    /**
     * Executed in :NotifyService to inspect live BluetoothGatt services exposed by Amazfit Balance 2
     */
    private static void dumpWatchGattAndMiBleStatus(final Context ctx, final ClassLoader cl, final boolean verboseLog) {
        try {
            queryWatchAgpsConfigOnEndpoint0A(cl);
            Object bleMgr = getBleManagerInstance(cl);
            if (bleMgr == null) {
                logInfo("[GATT] BLEManager instance is currently null (watch not connected in this process)");
                return;
            }

            android.bluetooth.BluetoothGatt gatt = getBluetoothGattFromBleManager(bleMgr);
            android.bluetooth.BluetoothDevice dev = null;
            if (gatt != null) {
                dev = gatt.getDevice();
            }
            if (dev == null) {
                try {
                    dev = (android.bluetooth.BluetoothDevice) HookBridge.getObjectField(bleMgr, "C");
                } catch (Throwable ignored) {
                }
            }

            String devMac = dev != null ? dev.getAddress() : getWatchBleMac(ctx, cl);
            String devName = dev != null ? dev.getName() : getWatchName(ctx, cl);

            if (gatt == null) {
                logInfo("[GATT] BluetoothGatt is null for device " + devMac);
                return;
            }

            List<android.bluetooth.BluetoothGattService> services = gatt.getServices();
            StringBuilder sb = new StringBuilder();
            sb.append("Device: ").append(devName).append(" (").append(devMac).append(")\n");
            sb.append("Total GATT Services: ").append(services != null ? services.size() : 0).append("\n");

            boolean hasFee1 = false;
            boolean hasFedd = false;
            boolean hasFede = false;
            boolean hasFe95 = false;
            boolean hasFf0f = false;

            if (services != null) {
                for (android.bluetooth.BluetoothGattService svc : services) {
                    if (svc == null || svc.getUuid() == null) continue;
                    String sUuid = svc.getUuid().toString().toLowerCase(Locale.US);
                    String sTag = "";
                    if (UUID_SERVICE_FEE1.equals(sUuid) || sUuid.startsWith("0000fee1")) {
                        hasFee1 = true;
                        sTag = " [★ Xiaomi/Huami UnlockProperty Auth Service FEE1]";
                    } else if (UUID_SERVICE_FE95.equals(sUuid)) {
                        hasFe95 = true;
                        sTag = " [Xiaomi MiService FE95]";
                    } else if (UUID_SERVICE_FEE0.equals(sUuid)) {
                        sTag = " [★ Huami/Amazfit Main Service FEE0]";
                    } else if (sUuid.startsWith("00001802")) {
                        sTag = " [Immediate Alert 1802]";
                    } else if (sUuid.startsWith("00001812")) {
                        sTag = " [HID Service 1812]";
                    }
                    sb.append("\n[Service] ").append(sUuid).append(sTag).append("\n");

                    List<android.bluetooth.BluetoothGattCharacteristic> chars = svc.getCharacteristics();
                    if (chars != null) {
                        for (android.bluetooth.BluetoothGattCharacteristic ch : chars) {
                            if (ch == null || ch.getUuid() == null) continue;
                            String cUuid = ch.getUuid().toString().toLowerCase(Locale.US);
                            int props = ch.getProperties();
                            String cTag = "";
                            if (UUID_CHAR_FEDD_WRITE.equals(cUuid)) {
                                hasFedd = true;
                                cTag = " [★ UnlockProperty Key/Challenge Write FEDD]";
                            } else if (UUID_CHAR_FEDE_READ.equals(cUuid)) {
                                hasFede = true;
                                cTag = " [★ UnlockProperty Encrypted Response Read FEDE]";
                            } else if (UUID_CHAR_FF0F_PAIR.equals(cUuid)) {
                                hasFf0f = true;
                                cTag = " [mCharPair FF0F]";
                            }
                            sb.append("  └─ ").append(cUuid)
                              .append(" (props=0x").append(Integer.toHexString(props))
                              .append(":").append(formatGattProps(props)).append(")")
                              .append(cTag).append("\n");
                        }
                    }
                }
            }

            sb.append("\n結論：小米藍牙解鎖服務 FEE1=").append(hasFee1 ? "✅ 存在" : "❌ 不存在")
              .append(", 金鑰寫入特徵 FEDD=").append(hasFedd ? "✅ 存在" : "❌ 不存在")
              .append(", 加密回應讀取特徵 FEDE=").append(hasFede ? "✅ 存在" : "❌ 不存在");

            String summary = sb.toString();
            if (verboseLog) {
                logInfo("[GATT-DUMP]\n" + summary);
            } else {
                logInfo("[GATT-SUMMARY] Watch=" + devMac + ", services=" + (services != null ? services.size() : 0)
                        + ", hasFEE1=" + hasFee1 + ", hasFEDD=" + hasFedd + ", hasFEDE=" + hasFede);
            }

            SharedPreferences sp = getNotifySharedPrefs(cl);
            if (sp != null) {
                sp.edit()
                        .putString(PREF_GATT_SUMMARY, summary)
                        .putBoolean(PREF_GATT_HAS_FEE1, hasFee1)
                        .putBoolean(PREF_GATT_HAS_FEDD, hasFedd)
                        .putBoolean(PREF_GATT_HAS_FEDE, hasFede)
                        .putBoolean(PREF_GATT_HAS_FE95, hasFe95)
                        .putBoolean(PREF_GATT_HAS_FF0F, hasFf0f)
                        .apply();
            }
        } catch (Throwable t) {
            logError("[GATT] dumpWatchGattAndMiBleStatus failed", t);
        }
    }

    /**
     * Writes 0x02 to 0000ff0f-0000-1000-8000-00805f9b34fb (Lbpt.R2 / Lcmk.c1 in Zepp.apk) if present on watch
     */
    private static void triggerWatchPairCharacteristic(final Context ctx, final ClassLoader cl) {
        try {
            Object bleMgr = getBleManagerInstance(cl);
            if (bleMgr == null) return;
            android.bluetooth.BluetoothGatt gatt = getBluetoothGattFromBleManager(bleMgr);
            if (gatt == null) return;

            android.bluetooth.BluetoothGattService fee0 = gatt.getService(java.util.UUID.fromString(UUID_SERVICE_FEE0));
            if (fee0 != null) {
                android.bluetooth.BluetoothGattCharacteristic ff0f = fee0.getCharacteristic(java.util.UUID.fromString(UUID_CHAR_FF0F_PAIR));
                if (ff0f != null) {
                    ff0f.setValue(new byte[]{0x02});
                    boolean ok = gatt.writeCharacteristic(ff0f);
                    logInfo("[UnlockPair] Wrote 0x02 to FF0F (mCharPair) -> result=" + ok);
                } else {
                    logInfo("[UnlockPair] FF0F characteristic not present in FEE0 service");
                }
            }
        } catch (Throwable t) {
            logError("[UnlockPair] triggerWatchPairCharacteristic failed", t);
        }
    }

    private interface MiBleResultCallback {
        void onResult(String message);
    }

    /**
     * Connects directly to Xiaomi HyperOS's BluetoothMiBleService (miui.bluetooth.ble.IBluetoothMiBle)
     * using raw Binder transactions matching Zepp's IBluetoothMiBle$Stub$Proxy:
     *  - Code 1: registerClient(IBinder token, String mac, ParcelUuid clientId, IBinder callback)
     *  - Code 2: unregisterClient(IBinder token, String mac, ParcelUuid clientId)
     *  - Code 3: isConnected(String mac) -> boolean
     *  - Code 4: connect(String mac, ParcelUuid clientId)
     *  - Code 7: getRssi(String mac, ParcelUuid clientId) -> int
     *  - Code 8: supportProperty(String mac, int property) -> boolean (1 = PROPERTY_UNLOCK)
     *  - Code 14 (0x0e): setRssiThreshold(String mac, ParcelUuid clientId, int rssi) -> boolean
     *  - Code 15 (0x0f): authenticate(String mac, ParcelUuid clientId) -> boolean
     *  - Code 18 (0x12): getServiceVersion() -> int
     */
    private static void connectAndControlMiBleService(
            final Context context,
            final String watchMac,
            final int rssiThreshold,
            final boolean runAuthenticate,
            final MiBleResultCallback callback) {
        if (context == null || watchMac == null || watchMac.isEmpty()) {
            if (callback != null) callback.onResult("Context 或 Watch MAC 為空");
            return;
        }
        try {
            final android.os.ParcelUuid clientId = new android.os.ParcelUuid(java.util.UUID.randomUUID());
            final android.os.IBinder token = new android.os.Binder();

            // Minimal IBluetoothMiBleCallback Stub (Interface: "miui.bluetooth.ble.IBluetoothMiBleCallback")
            final android.os.Binder miBleCallbackBinder = new android.os.Binder() {
                @Override
                protected boolean onTransact(int code, android.os.Parcel data, android.os.Parcel reply, int flags) throws android.os.RemoteException {
                    if (code == 1) { // onConnectionState(ParcelUuid clientId, int state)
                        data.enforceInterface("miui.bluetooth.ble.IBluetoothMiBleCallback");
                        if (data.readInt() != 0) {
                            android.os.ParcelUuid.CREATOR.createFromParcel(data);
                        }
                        int state = data.readInt();
                        logInfo("[MiBleService] onConnectionState callback: state=" + state);
                        if (reply != null) reply.writeNoException();
                        return true;
                    }
                    return super.onTransact(code, data, reply, flags);
                }
            };

            android.content.ServiceConnection conn = new android.content.ServiceConnection() {
                @Override
                public void onServiceConnected(android.content.ComponentName name, final android.os.IBinder service) {
                    final android.content.ServiceConnection selfConn = this;
                    new Thread(() -> {
                        StringBuilder report = new StringBuilder();
                        try {
                            int version = transactGetServiceVersion(service);
                            report.append("MiBleService Version: ").append(version).append("\n");

                            transactRegisterClient(service, token, watchMac, clientId, miBleCallbackBinder);
                            transactConnect(service, watchMac, clientId);
                            Thread.sleep(600L);

                            boolean connected = transactIsConnected(service, watchMac);
                            boolean supportUnlock = transactSupportProperty(service, watchMac, 1); // 1 = PROPERTY_UNLOCK
                            int currentRssi = transactGetRssi(service, watchMac, clientId);
                            boolean rssiSetOk = transactSetRssiThreshold(service, watchMac, clientId, rssiThreshold);

                            report.append("Watch MAC: ").append(watchMac).append("\n")
                                  .append("isConnected(mac): ").append(connected).append("\n")
                                  .append("supportProperty(PROPERTY_UNLOCK=1): ").append(supportUnlock).append("\n")
                                  .append("Current RSSI: ").append(currentRssi).append(" dBm\n")
                                  .append("setRssiThreshold(").append(rssiThreshold).append(" dBm): ").append(rssiSetOk);

                            if (runAuthenticate) {
                                boolean authOk = transactAuthenticate(service, watchMac, clientId);
                                report.append("\nauthenticate(unlock): ").append(authOk);
                            }

                            logInfo("[MiBleService] " + report.toString().replace('\n', ' '));
                        } catch (Throwable t) {
                            logError("[MiBleService] Binder transaction failed", t);
                            report.append("\n錯誤: ").append(t.getMessage());
                        } finally {
                            try {
                                transactUnregisterClient(service, token, watchMac, clientId);
                            } catch (Throwable ignored) {
                            }
                            try {
                                context.unbindService(selfConn);
                            } catch (Throwable ignored) {
                            }
                            if (callback != null) {
                                callback.onResult(report.toString());
                            }
                        }
                    }, "Balance2Fix-MiBleWorker").start();
                }

                @Override
                public void onServiceDisconnected(android.content.ComponentName name) {
                }
            };

            Intent intent = new Intent("miui.bluetooth.mible.Service");
            intent.setClassName("com.xiaomi.bluetooth", "com.android.bluetooth.ble.BluetoothMiBleService");
            intent.setPackage("com.xiaomi.bluetooth");
            boolean bound = context.bindService(intent, conn, Context.BIND_AUTO_CREATE);
            if (!bound) {
                Intent fallback = new Intent("miui.bluetooth.mible.Service");
                fallback.setClassName("com.android.bluetooth", "com.android.bluetooth.ble.BluetoothMiBleService");
                fallback.setPackage("com.android.bluetooth");
                bound = context.bindService(fallback, conn, Context.BIND_AUTO_CREATE);
            }
            if (!bound && callback != null) {
                callback.onResult("無法綁定小米系統 BluetoothMiBleService (com.xiaomi.bluetooth / com.android.bluetooth)");
            }
        } catch (Throwable t) {
            logError("[MiBleService] connectAndControlMiBleService failed", t);
            if (callback != null) callback.onResult("例外錯誤: " + t.getMessage());
        }
    }

    private static final String MIBLE_DESCRIPTOR = "miui.bluetooth.ble.IBluetoothMiBle";

    private static int transactGetServiceVersion(android.os.IBinder remote) throws android.os.RemoteException {
        android.os.Parcel data = android.os.Parcel.obtain();
        android.os.Parcel reply = android.os.Parcel.obtain();
        try {
            data.writeInterfaceToken(MIBLE_DESCRIPTOR);
            remote.transact(18, data, reply, 0);
            reply.readException();
            return reply.readInt();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static void transactRegisterClient(android.os.IBinder remote, android.os.IBinder token, String mac, android.os.ParcelUuid clientId, android.os.IBinder cb) throws android.os.RemoteException {
        android.os.Parcel data = android.os.Parcel.obtain();
        android.os.Parcel reply = android.os.Parcel.obtain();
        try {
            data.writeInterfaceToken(MIBLE_DESCRIPTOR);
            data.writeStrongBinder(token);
            data.writeString(mac);
            data.writeInt(1);
            clientId.writeToParcel(data, 0);
            data.writeStrongBinder(cb);
            remote.transact(1, data, reply, 0);
            reply.readException();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static void transactUnregisterClient(android.os.IBinder remote, android.os.IBinder token, String mac, android.os.ParcelUuid clientId) throws android.os.RemoteException {
        android.os.Parcel data = android.os.Parcel.obtain();
        android.os.Parcel reply = android.os.Parcel.obtain();
        try {
            data.writeInterfaceToken(MIBLE_DESCRIPTOR);
            data.writeStrongBinder(token);
            data.writeString(mac);
            data.writeInt(1);
            clientId.writeToParcel(data, 0);
            remote.transact(2, data, reply, 0);
            reply.readException();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static boolean transactIsConnected(android.os.IBinder remote, String mac) throws android.os.RemoteException {
        android.os.Parcel data = android.os.Parcel.obtain();
        android.os.Parcel reply = android.os.Parcel.obtain();
        try {
            data.writeInterfaceToken(MIBLE_DESCRIPTOR);
            data.writeString(mac);
            remote.transact(3, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static void transactConnect(android.os.IBinder remote, String mac, android.os.ParcelUuid clientId) throws android.os.RemoteException {
        android.os.Parcel data = android.os.Parcel.obtain();
        android.os.Parcel reply = android.os.Parcel.obtain();
        try {
            data.writeInterfaceToken(MIBLE_DESCRIPTOR);
            data.writeString(mac);
            data.writeInt(1);
            clientId.writeToParcel(data, 0);
            remote.transact(4, data, reply, 0);
            reply.readException();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static int transactGetRssi(android.os.IBinder remote, String mac, android.os.ParcelUuid clientId) throws android.os.RemoteException {
        android.os.Parcel data = android.os.Parcel.obtain();
        android.os.Parcel reply = android.os.Parcel.obtain();
        try {
            data.writeInterfaceToken(MIBLE_DESCRIPTOR);
            data.writeString(mac);
            data.writeInt(1);
            clientId.writeToParcel(data, 0);
            remote.transact(7, data, reply, 0);
            reply.readException();
            return reply.readInt();
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static boolean transactSupportProperty(android.os.IBinder remote, String mac, int prop) throws android.os.RemoteException {
        android.os.Parcel data = android.os.Parcel.obtain();
        android.os.Parcel reply = android.os.Parcel.obtain();
        try {
            data.writeInterfaceToken(MIBLE_DESCRIPTOR);
            data.writeString(mac);
            data.writeInt(prop);
            remote.transact(8, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static boolean transactSetRssiThreshold(android.os.IBinder remote, String mac, android.os.ParcelUuid clientId, int rssi) throws android.os.RemoteException {
        android.os.Parcel data = android.os.Parcel.obtain();
        android.os.Parcel reply = android.os.Parcel.obtain();
        try {
            data.writeInterfaceToken(MIBLE_DESCRIPTOR);
            data.writeString(mac);
            data.writeInt(1);
            clientId.writeToParcel(data, 0);
            data.writeInt(rssi);
            remote.transact(14, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static boolean transactAuthenticate(android.os.IBinder remote, String mac, android.os.ParcelUuid clientId) throws android.os.RemoteException {
        android.os.Parcel data = android.os.Parcel.obtain();
        android.os.Parcel reply = android.os.Parcel.obtain();
        try {
            data.writeInterfaceToken(MIBLE_DESCRIPTOR);
            data.writeString(mac);
            data.writeInt(1);
            clientId.writeToParcel(data, 0);
            remote.transact(15, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static String getWatchBleMac(Context ctx, ClassLoader cl) {
        try {
            Class<?> userPrefsClass = findClassSafe(cl, "com.mc.miband1.model.UserPreferences");
            if (userPrefsClass != null && ctx != null) {
                Object prefs = HookBridge.callStaticMethod(userPrefsClass, "getInstance", ctx.getApplicationContext());
                if (prefs != null) {
                    String mac = (String) HookBridge.getObjectField(prefs, "miBandMAC");
                    if (mac != null && !mac.trim().isEmpty()) {
                        return mac.trim();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String getWatchName(Context ctx, ClassLoader cl) {
        try {
            Class<?> userPrefsClass = findClassSafe(cl, "com.mc.miband1.model.UserPreferences");
            if (userPrefsClass != null && ctx != null) {
                Object prefs = HookBridge.callStaticMethod(userPrefsClass, "getInstance", ctx.getApplicationContext());
                if (prefs != null) {
                    String name = (String) HookBridge.getObjectField(prefs, "miBandName");
                    if (name != null && !name.trim().isEmpty()) {
                        return name.trim();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return "Amazfit Balance 2";
    }

    private static SharedPreferences getNotifySharedPrefs(ClassLoader cl) {
        try {
            Class<?> userPrefsClass = findClassSafe(cl, "com.mc.miband1.model.UserPreferences");
            if (userPrefsClass != null && hasMethodWithReturn(userPrefsClass, "N6", SharedPreferences.class)) {
                Object res = HookBridge.callStaticMethod(userPrefsClass, "N6");
                if (res instanceof SharedPreferences) {
                    return (SharedPreferences) res;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Context ctx = sAppContext;
            if (ctx == null && sCurrentBandSettingsActivity != null) {
                ctx = sCurrentBandSettingsActivity.get();
            }
            if (ctx != null) {
                return ctx.getApplicationContext().getSharedPreferences("preferences", Context.MODE_PRIVATE);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static int getConfiguredUnlockRssiType(Context ctx, ClassLoader cl) {
        SharedPreferences sp = getNotifySharedPrefs(cl);
        if (sp != null) {
            return sp.getInt(PREF_UNLOCK_RSSI_TYPE, 2); // Default 2 = Medium (-70 dBm)
        }
        return 2;
    }

    private static int getConfiguredUnlockRssi(Context ctx, ClassLoader cl) {
        int type = getConfiguredUnlockRssiType(ctx, cl);
        if (type == 1) return -55;
        if (type == 3) return -85;
        return -70;
    }

    private static boolean isKeyguardSecure(Context ctx) {
        try {
            android.app.KeyguardManager km = (android.app.KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
            return km != null && km.isKeyguardSecure();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int getSystemUnlockStatus(Context ctx) {
        try {
            return android.provider.Settings.Secure.getInt(ctx.getContentResolver(), "bluetooth_unlock_status", 0);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static String getSystemUnlockAddress(Context ctx) {
        try {
            return android.provider.Settings.Secure.getString(ctx.getContentResolver(), "bluetooth_address_to_unlock");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String getSystemUnlockName(Context ctx) {
        try {
            return android.provider.Settings.Secure.getString(ctx.getContentResolver(), "bluetooth_name_to_unlock");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isWatchBoundToHyperOsUnlock(Context ctx, String watchMac) {
        if (watchMac == null || watchMac.isEmpty()) return false;
        int status = getSystemUnlockStatus(ctx);
        String sysMac = getSystemUnlockAddress(ctx);
        return status == 1 && watchMac.equalsIgnoreCase(sysMac);
    }

    private static String formatGattProps(int props) {
        List<String> list = new ArrayList<>();
        if ((props & android.bluetooth.BluetoothGattCharacteristic.PROPERTY_READ) != 0) list.add("READ");
        if ((props & android.bluetooth.BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) list.add("WRITE");
        if ((props & android.bluetooth.BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) list.add("WRITE_NO_RSP");
        if ((props & android.bluetooth.BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) list.add("NOTIFY");
        if ((props & android.bluetooth.BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) list.add("INDICATE");
        return String.join("|", list);
    }

    private static android.widget.LinearLayout findFirstScrollableLinearLayout(android.view.View root) {
        if (root == null) return null;
        if (root instanceof android.widget.ScrollView && ((android.widget.ScrollView) root).getChildCount() > 0) {
            android.view.View child = ((android.widget.ScrollView) root).getChildAt(0);
            if (child instanceof android.widget.LinearLayout) {
                return (android.widget.LinearLayout) child;
            }
        }
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup vg = (android.view.ViewGroup) root;
            for (int i = 0; i < vg.getChildCount(); i++) {
                android.widget.LinearLayout found = findFirstScrollableLinearLayout(vg.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static android.widget.TextView findFirstTextView(android.view.ViewGroup vg, android.view.View exclude) {
        for (int i = 0; i < vg.getChildCount(); i++) {
            android.view.View c = vg.getChildAt(i);
            if (c == exclude) continue;
            if (c instanceof android.widget.TextView) return (android.widget.TextView) c;
            if (c instanceof android.view.ViewGroup) {
                android.widget.TextView tv = findFirstTextView((android.view.ViewGroup) c, exclude);
                if (tv != null) return tv;
            }
        }
        return null;
    }

    // =========================================================================
    // 10. VoIP Call (LINE / WhatsApp / Telegram) Watch Answering & HFP SCO Audio Routing
    // =========================================================================
    private static volatile boolean sVoipMonitorRegistered = false;
    private static volatile long sLastVoipRingingStartMs = 0L;
    private static volatile long sLastVoipAnsweredMs = 0L;
    private static volatile long sLastHfpScoActiveMs = 0L;
    private static volatile long sLastWatchHfpActiveMs = 0L;
    private static volatile boolean sVoipCallAnswered = false;
    private static volatile boolean sAnsweredFromWatch = false;
    private static volatile boolean sOtherBtHeadsetClaimedAudio = false;
    private static volatile boolean sWatchWasActiveHfpAtRingingStart = false;
    private static volatile boolean sOtherBtConnectedAtRingingStart = false;
    private static volatile boolean sVoipVirtualScoStarted = false;
    private static volatile boolean sForceScoApplied = false;
    private static volatile String sCurrentVoipPackage = null;
    private static volatile String sCurrentVoipCaller = null;
    private static volatile android.app.PendingIntent sCachedVoipAnswerIntent = null;
    private static volatile android.app.PendingIntent sCachedVoipDeclineIntent = null;
    private static volatile android.bluetooth.BluetoothHeadset sCachedBluetoothHeadset = null;
    private static volatile android.os.Handler sVoipHandler = null;

    private static synchronized android.os.Handler getVoipHandler() {
        if (sVoipHandler == null) {
            android.os.HandlerThread ht = new android.os.HandlerThread("Balance2Fix-VoipAudio");
            ht.start();
            sVoipHandler = new android.os.Handler(ht.getLooper());
        }
        return sVoipHandler;
    }

    private static boolean isWithinVoipWindow() {
        long now = System.currentTimeMillis();
        return (now - sLastVoipRingingStartMs) < 90_000L || (sVoipCallAnswered && (now - sLastVoipAnsweredMs) < 3600_000L);
    }

    private static boolean isPhoneInVoipCommunication(Context ctx) {
        if (ctx == null) ctx = sAppContext;
        if (ctx == null) return false;
        try {
            android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                int mode = am.getMode();
                return mode == android.media.AudioManager.MODE_IN_COMMUNICATION;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static volatile String sNs50InstanceField = "w0";
    private static volatile String sNs50DeclineField = "T";
    private static volatile String sNs50AnswerField = "U";

    private static void resolveNotificationService50Fields(Class<?> ns50Class) {
        if (ns50Class == null) return;
        try {
            // 1. Dynamically resolve static singleton field (d1 in v24.1.6, w0/z0 in older versions)
            for (Field f : ns50Class.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers()) && f.getType() == ns50Class) {
                    sNs50InstanceField = f.getName();
                    break;
                }
            }
            // 2. Resolve Decline & Answer PendingIntent fields (v24.1.6: v0/w0; v24.1.1-24.1.2: T/U; v24.0.3: W/X)
            String[][] knownPairs = new String[][]{{"T", "U"}, {"W", "X"}, {"v0", "w0"}};
            for (String[] pair : knownPairs) {
                try {
                    Field f0 = ns50Class.getDeclaredField(pair[0]);
                    Field f1 = ns50Class.getDeclaredField(pair[1]);
                    if (!java.lang.reflect.Modifier.isStatic(f0.getModifiers())
                            && !java.lang.reflect.Modifier.isStatic(f1.getModifiers())
                            && f0.getType() == android.app.PendingIntent.class
                            && f1.getType() == android.app.PendingIntent.class) {
                        sNs50DeclineField = pair[0];
                        sNs50AnswerField = pair[1];
                        return;
                    }
                } catch (Throwable ignored) {
                }
            }
            // Generic fallback: first two non-static PendingIntent fields in declaration order (Decline, Answer)
            List<String> piFields = new ArrayList<>();
            for (Field f : ns50Class.getDeclaredFields()) {
                if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())
                        && f.getType() == android.app.PendingIntent.class) {
                    piFields.add(f.getName());
                }
            }
            if (piFields.size() >= 2) {
                java.util.Collections.sort(piFields);
                sNs50DeclineField = piFields.get(0);
                sNs50AnswerField = piFields.get(1);
            }
        } catch (Throwable ignored) {
        }
    }

    private void hookVoipCallPipeline(final ClassLoader cl) {
        try {
            Class<?> ns50Class = findClassSafe(cl, "com.mc.miband1.NotificationService50");
            resolveNotificationService50Fields(ns50Class);
            logInfo("[VoipFix] Resolved NotificationService50 fields: instance=" + sNs50InstanceField
                    + ", decline=" + sNs50DeclineField + ", answer=" + sNs50AnswerField);
            Class<?> yf0Class = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.voipNotifyHelperClass : null, "zf0", "yf0");
            Class<?> ba8Class = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.voipBa8Class : null, "ba8");
            boolean isV2411Voip = (yf0Class != null && "zf0".equals(yf0Class.getSimpleName()))
                    || (ba8Class != null && ns50Class != null && hasMethod(ba8Class, "f", ns50Class, android.service.notification.StatusBarNotification.class));

            // 10.1 Hook com.mc.miband1.model.d.<voipCallGetter>() (u6 in v24.1.6, s6 in v24.1.1-24.1.2, t6 in v24.0.3)
            // Prevent Notify's legacy notification-spam Runnable from spamming 20 generic alerts over 44s,
            // and allow Endpoint 0x1E native call alert to stop cleanly when VoIP call ends/answers.
            Class<?> callModelClass = findClassSafe(cl, "com.mc.miband1.model.d");
            String autoVoipGetter = sAutoTargets != null ? sAutoTargets.voipCallGetterMethod : null;
            String voipGetterMethod = (callModelClass != null && autoVoipGetter != null && hasMethodWithReturn(callModelClass, autoVoipGetter, boolean.class))
                    ? autoVoipGetter
                    : (isV2411Voip ? "s6" : "t6");
            final java.util.HashSet<String> suppressCallers = new java.util.HashSet<>();
            suppressCallers.add("e64");
            suppressCallers.add("qy");
            if (sAutoTargets != null && sAutoTargets.voipCallSuppressCallers != null) {
                suppressCallers.addAll(sAutoTargets.voipCallSuppressCallers);
            }
            if (callModelClass != null && hasMethodWithReturn(callModelClass, voipGetterMethod, boolean.class)) {
                final String vm = voipGetterMethod;
                HookBridge.findAndHookMethod(callModelClass, voipGetterMethod, new HookBridge.MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!isVoipCallFixEnabled(cl)) return;
                        Boolean orig = (Boolean) param.getResult();
                        if (orig != null && orig) {
                            StackTraceElement[] stack = Thread.currentThread().getStackTrace();
                            for (StackTraceElement el : stack) {
                                String cn = el.getClassName();
                                if (suppressCallers.contains(cn)) {
                                    logInfo("[VoipFix] Suppressing d." + vm + "() (voipCall=true -> false) in " + cn
                                            + " to use clean ZeppOS Endpoint 0x1E native call alert without 20x notification spam");
                                    param.setResult(false);
                                    return;
                                }
                            }
                        }
                    }
                });
                logInfo("[VoipFix] Hooked com.mc.miband1.model.d." + voipGetterMethod + "() (suppressCallers=" + suppressCallers + ")");
            }

            // 10.2 Hook Lzf0.t / Lyf0.t (Context, String, String) - VoIP incoming call trigger in Notify
            if (yf0Class != null && hasMethod(yf0Class, "t", Context.class, String.class, String.class)) {
                HookBridge.findAndHookMethod(yf0Class, "t", Context.class, String.class, String.class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isVoipCallFixEnabled(cl)) return;
                        Context ctx = (Context) param.args[0];
                        String caller = (String) param.args[1];
                        String pkg = (String) param.args[2];
                        // Do NOT wipe active call ownership if a VoIP call is already answered & in communication
                        if (sVoipCallAnswered && isPhoneInVoipCommunication(ctx)) {
                            logInfo("[VoipFix] Ignoring duplicate " + yf0Class.getSimpleName() + ".t during active VoIP call (answeredFromWatch="
                                    + sAnsweredFromWatch + ", otherBtClaimed=" + sOtherBtHeadsetClaimedAudio + ")");
                            return;
                        }
                        sLastVoipRingingStartMs = System.currentTimeMillis();
                        sLastVoipAnsweredMs = 0L;
                        sVoipCallAnswered = false;
                        sAnsweredFromWatch = false;
                        sOtherBtHeadsetClaimedAudio = false;
                        sLastWatchHfpActiveMs = 0L;
                        sLastHfpScoActiveMs = 0L;
                        sCurrentVoipCaller = caller;
                        sCurrentVoipPackage = pkg;
                        if (ctx != null) {
                            registerVoipAudioAndHfpMonitorIfNeeded(ctx.getApplicationContext(), cl);
                            ensureBluetoothHeadsetProxy(ctx.getApplicationContext());
                        }
                        sWatchWasActiveHfpAtRingingStart = isWatchCurrentActiveHfpDevice(ctx, cl);
                        sOtherBtConnectedAtRingingStart = hasOtherConnectedBluetoothHeadset(ctx, cl);
                        logInfo("[VoipFix] Incoming VoIP call detected via " + yf0Class.getSimpleName() + ".t: pkg=" + pkg + ", caller=" + caller
                                + ", otherBtHeadsetConnected=" + sOtherBtConnectedAtRingingStart
                                + ", watchWasActiveHfp=" + sWatchWasActiveHfpAtRingingStart);
                    }
                });
            }

            // 10.3 Hook Lba8.f [v24.1.1] / Lba8.g [v24.0.3] (NotificationService50, StatusBarNotification)
            // Fix Notify's bug where LINE's RemoteViews (fl_btn_left / fl_btn_right) is skipped whenever
            // android.title is non-empty, and accurately extract Answer (U/X) and Decline (T/W) PendingIntents.
            String ba8ParseMethod = (ba8Class != null && ns50Class != null && hasMethod(ba8Class, "f", ns50Class, android.service.notification.StatusBarNotification.class)) ? "f"
                    : ((ba8Class != null && ns50Class != null && hasMethod(ba8Class, "g", ns50Class, android.service.notification.StatusBarNotification.class)) ? "g" : null);
            if (ba8Class != null && ns50Class != null && ba8ParseMethod != null) {
                HookBridge.findAndHookMethod(ba8Class, ba8ParseMethod, ns50Class, android.service.notification.StatusBarNotification.class, new HookBridge.MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!isVoipCallFixEnabled(cl)) return;
                        Object ns50 = param.args[0];
                        android.service.notification.StatusBarNotification sbn =
                                (android.service.notification.StatusBarNotification) param.args[1];
                        if (ns50 == null || sbn == null) return;
                        String pkg = sbn.getPackageName();
                        if (pkg == null) return;

                        Boolean handled = (Boolean) param.getResult();
                        boolean isKnownVoipPkg = "jp.naver.line.android".equals(pkg)
                                || "com.whatsapp".equals(pkg)
                                || "com.whatsapp.w4b".equals(pkg)
                                || "org.telegram.messenger".equals(pkg)
                                || "com.facebook.orca".equals(pkg)
                                || "com.viber.voip".equals(pkg)
                                || "com.tencent.mm".equals(pkg);

                        if ((handled != null && handled) || (isKnownVoipPkg && isWithinVoipWindow())) {
                            extractAndFixVoipPendingIntents(ns50, sbn, cl);
                        }
                    }
                });
                logInfo("[VoipFix] Hooked Lba8." + ba8ParseMethod + "(NotificationService50, StatusBarNotification)");
            }

            // 10.4 Hook Lba8.c [v24.1.6] / Lba8.b [v24.1.1-24.1.2] (NotificationService50, String) - VoIP call notification ended/removed
            String ba8EndMethod = null;
            if (ba8Class != null && ns50Class != null) {
                if (hasMethod(ba8Class, "c", ns50Class, String.class)) {
                    ba8EndMethod = "c";
                } else if (hasMethod(ba8Class, "b", ns50Class, String.class)) {
                    ba8EndMethod = "b";
                } else {
                    for (Method dm : ba8Class.getDeclaredMethods()) {
                        Class<?>[] pts = dm.getParameterTypes();
                        if (dm.getReturnType() == void.class && pts.length == 2
                                && pts[0] == ns50Class && pts[1] == String.class) {
                            ba8EndMethod = dm.getName();
                            break;
                        }
                    }
                }
            }
            if (ba8Class != null && ns50Class != null && ba8EndMethod != null) {
                final String endTag = ba8Class.getSimpleName() + "." + ba8EndMethod;
                HookBridge.findAndHookMethod(ba8Class, ba8EndMethod, ns50Class, String.class, new HookBridge.MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!isVoipCallFixEnabled(cl)) return;
                        String pkg = (String) param.args[1];
                        Context ctx = (param.args[0] instanceof Context)
                                ? ((Context) param.args[0]).getApplicationContext() : sAppContext;
                        // When LINE transitions from incoming ringing notification to active in-call,
                        // ba8.<endMethod> may be called for the ringing notification while AudioManager enters MODE_IN_COMMUNICATION!
                        getVoipHandler().postDelayed(() -> {
                            if (isPhoneInVoipCommunication(ctx)) {
                                sVoipCallAnswered = true;
                                if (sLastVoipAnsweredMs == 0L) sLastVoipAnsweredMs = System.currentTimeMillis();
                                if (shouldRouteVoipToWatch(ctx, cl)) {
                                    logInfo("[VoipFix] " + endTag + " called for " + pkg + " while in MODE_IN_COMMUNICATION (answered from watch) -> Routing audio to watch...");
                                    routeVoipAudioToWatch(ctx, cl, endTag + " transition to MODE_IN_COMMUNICATION (watch answered)");
                                } else {
                                    logInfo("[VoipFix] " + endTag + " called for " + pkg + " while in MODE_IN_COMMUNICATION, but call was answered on PHONE / BT Earbuds -> keeping phone/earbuds audio priority!");
                                }
                            } else if (!isPhoneInVoipCommunication(ctx) && sVoipVirtualScoStarted) {
                                logInfo("[VoipFix] VoIP call ended (" + endTag + " & not in communication) -> releasing watch SCO audio");
                                stopVoipWatchAudioRouting(ctx, endTag + " call ended");
                            }
                        }, 300L);
                    }
                });
                logInfo("[VoipFix] Hooked " + ba8Class.getName() + "." + ba8EndMethod + "(NotificationService50, String)");
            }

            // 10.5 Hook Lq25.f [v24.1.1] / Lpa5.f [v24.0.3] (Lxp, int, byte[]) - ZeppOS Endpoint 0x1E incoming BLE commands from watch
            // NOTE: Endpoint 0x1E only carries 05 01 (Reject/Dismiss), 05 02 (Silence), 05 03 (SMS).
            // Do NOT mark sAnsweredFromWatch here; Watch Answer is strictly detected via HFP ATA
            // (ACTIVE_DEVICE_CHANGED / AUDIO_STATE_CHANGED pointing to watch, or Lzf0/Lyf0.a/b).
            Class<?> pa5Class = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.voipWatchAnswerClass : null, "q25", "pa5");
            Class<?> xpClass = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.bleDevicePacketClass : null, "xp");
            if (pa5Class != null && xpClass != null && hasMethod(pa5Class, "f", xpClass, int.class, byte[].class)) {
                HookBridge.findAndHookMethod(pa5Class, "f", xpClass, int.class, byte[].class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        byte[] data = (byte[]) param.args[2];
                        if (data != null && data.length >= 2 && data[0] == 0x05) {
                            logInfo("[VoipFix] Watch Endpoint 0x1E event received (" + pa5Class.getSimpleName() + ".f): 05 "
                                    + String.format("%02X", data[1])
                                    + " (withinVoip=" + isWithinVoipWindow()
                                    + ", answered=" + sVoipCallAnswered
                                    + ", answeredFromWatch=" + sAnsweredFromWatch
                                    + ", inComm=" + isPhoneInVoipCommunication(sAppContext) + ")");
                        }
                    }
                });
                logInfo("[VoipFix] Hooked Endpoint 0x1E handler: " + pa5Class.getName() + ".f");
            }

            // 10.6 Hook Lyf0.w(Context, boolean) - Reject/Hangup Call
            // Prevents Case 1 (Immediate Call Drop) when the watch answers via HFP ATA and simultaneously
            // dismisses the BLE call alert (sending 05 01 on Endpoint 0x1E -> Loq.run -> Lyf0.w).
            if (yf0Class != null && hasMethod(yf0Class, "w", Context.class, boolean.class)) {
                HookBridge.findAndHookMethod(yf0Class, "w", Context.class, boolean.class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isVoipCallFixEnabled(cl)) return;
                        final Context ctx = (Context) param.args[0];
                        boolean isVoipNow = false;
                        try {
                            Boolean nRes = (Boolean) HookBridge.callMethod(param.thisObject, "n");
                            isVoipNow = (nRes != null && nRes) || isWithinVoipWindow();
                        } catch (Throwable ignored) {
                            isVoipNow = isWithinVoipWindow();
                        }
                        if (!isVoipNow) return;

                        long now = System.currentTimeMillis();
                        boolean inComm = isPhoneInVoipCommunication(ctx);
                        boolean nonWatchCommActive = isNonWatchBtCommunicationActive(ctx, cl);
                        if (nonWatchCommActive && !sAnsweredFromWatch) {
                            sOtherBtHeadsetClaimedAudio = true;
                        }
                        boolean watchIsActiveHfp = isWatchCurrentActiveHfpDevice(ctx, cl);
                        boolean freshWatchSco = sLastHfpScoActiveMs > sLastVoipRingingStartMs && (now - sLastHfpScoActiveMs) < 4500L;
                        boolean freshWatchHfpActive = sLastWatchHfpActiveMs > sLastVoipRingingStartMs && (now - sLastWatchHfpActiveMs) < 4500L;
                        boolean hasOtherBt = hasOtherConnectedBluetoothHeadset(ctx, cl);

                        // NEVER let passive watchIsActiveHfp steal audio when another BT headset is connected or already claimed audio!
                        if (!sOtherBtHeadsetClaimedAudio && !nonWatchCommActive
                                && (freshWatchSco || freshWatchHfpActive || (!hasOtherBt && watchIsActiveHfp))) {
                            sAnsweredFromWatch = true;
                            if (sLastWatchHfpActiveMs == 0L) sLastWatchHfpActiveMs = now;
                        }

                        if (sVoipCallAnswered || inComm || sAnsweredFromWatch) {
                            logInfo("[VoipFix] BLOCKED false Lyf0.w (Reject Call) during active/answered VoIP call! (answered="
                                    + sVoipCallAnswered + ", inComm=" + inComm + ", answeredFromWatch=" + sAnsweredFromWatch
                                    + ", otherBtClaimed=" + sOtherBtHeadsetClaimedAudio
                                    + ", watchActiveHfp=" + watchIsActiveHfp + ")");
                            sVoipCallAnswered = true;
                            if (sLastVoipAnsweredMs == 0L) sLastVoipAnsweredMs = now;
                            param.setResult(null);
                            if (shouldRouteVoipToWatch(ctx, cl)) {
                                routeVoipAudioToWatch(ctx, cl, "Lyf0.w blocked on Watch VoIP answer");
                            }
                            return;
                        }

                        // Delay VoIP reject by 650ms to distinguish between:
                        // (A) User tapped Green Answer on watch -> HFP ATA sets activeDevice=watch & answers call within ~500ms, while BLE 05 01 dismisses overlay
                        // (B) User answered on phone screen / earbuds -> MODE_IN_COMMUNICATION starts within ~500ms (do NOT hang up and do NOT route to watch)
                        // (C) User genuinely tapped Red Hangup on watch -> call is still ringing after 650ms with no watch HFP active / no MODE_IN_COMMUNICATION
                        final android.app.PendingIntent declinePi = getOrExtractVoipIntent(cl, false);
                        logInfo("[VoipFix] Intercepted Lyf0.w during VoIP ringing; deferring 650ms to distinguish Watch Answer vs Genuine Hangup...");
                        param.setResult(null);

                        getVoipHandler().postDelayed(() -> {
                            try {
                                long checkNow = System.currentTimeMillis();
                                boolean nonWatchNow = isNonWatchBtCommunicationActive(ctx, cl);
                                if (nonWatchNow && !sAnsweredFromWatch) {
                                    sOtherBtHeadsetClaimedAudio = true;
                                }
                                boolean freshWatchNow = (sLastHfpScoActiveMs > sLastVoipRingingStartMs && (checkNow - sLastHfpScoActiveMs) < 4500L)
                                        || (sLastWatchHfpActiveMs > sLastVoipRingingStartMs && (checkNow - sLastWatchHfpActiveMs) < 4500L)
                                        || (!hasOtherConnectedBluetoothHeadset(ctx, cl) && isWatchCurrentActiveHfpDevice(ctx, cl));
                                if (!sOtherBtHeadsetClaimedAudio && !nonWatchNow && freshWatchNow) {
                                    sAnsweredFromWatch = true;
                                }
                                boolean answeredNow = sVoipCallAnswered
                                        || isPhoneInVoipCommunication(ctx)
                                        || sAnsweredFromWatch;
                                if (answeredNow) {
                                    logInfo("[VoipFix] 650ms check: VoIP call WAS ANSWERED! Aborting reject. (answeredFromWatch="
                                            + sAnsweredFromWatch + ", freshWatchNow=" + freshWatchNow
                                            + ", otherBtClaimed=" + sOtherBtHeadsetClaimedAudio + ")");
                                    sVoipCallAnswered = true;
                                    if (sLastVoipAnsweredMs == 0L) sLastVoipAnsweredMs = checkNow;
                                    if (shouldRouteVoipToWatch(ctx, cl)) {
                                        routeVoipAudioToWatch(ctx, cl, "650ms post-Lyf0.w watch answer confirmed");
                                    }
                                } else {
                                    logInfo("[VoipFix] 650ms check: VoIP call still ringing (genuine Hangup on watch). Sending Decline PendingIntent: " + declinePi);
                                    if (declinePi != null) {
                                        declinePi.send();
                                    }
                                    clearNotifyVoipIntents(cl);
                                }
                            } catch (Throwable t) {
                                logError("[VoipFix] Deferred VoIP reject check failed", t);
                            }
                        }, 650L);
                    }
                });
            }

            // 10.7 Hook Lyf0.a(Context, boolean) & Lyf0.b(Context) - Answer Call
            // Ensure clean single-shot PendingIntent answer without double KEYCODE_HEADSETHOOK or forced Speakerphone,
            // followed immediately by Watch HFP SCO audio routing!
            if (yf0Class != null && hasMethod(yf0Class, "a", Context.class, boolean.class)) {
                HookBridge.findAndHookMethod(yf0Class, "a", Context.class, boolean.class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isVoipCallFixEnabled(cl)) return;
                        final Context ctx = (Context) param.args[0];
                        boolean isVoipNow = false;
                        try {
                            Boolean nRes = (Boolean) HookBridge.callMethod(param.thisObject, "n");
                            isVoipNow = (nRes != null && nRes) || isWithinVoipWindow();
                        } catch (Throwable ignored) {
                            isVoipNow = isWithinVoipWindow();
                        }
                        if (!isVoipNow) return;

                        sAnsweredFromWatch = true;
                        sLastWatchHfpActiveMs = System.currentTimeMillis();
                        param.setResult(null); // Prevent fallback to Lyf0.b() (which sends 3x KEYCODE_HEADSETHOOK + speakerphone)
                        answerVoipCallAndRouteToWatch(ctx, cl, "Lyf0.a (Watch BLE Answer)");
                    }
                });
            }

            if (yf0Class != null && hasMethod(yf0Class, "b", Context.class)) {
                HookBridge.findAndHookMethod(yf0Class, "b", Context.class, new HookBridge.MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (!isVoipCallFixEnabled(cl)) return;
                        final Context ctx = (Context) param.args[0];
                        if (isWithinVoipWindow()) {
                            logInfo("[VoipFix] Intercepted Lyf0.b during VoIP call -> preventing 3x KEYCODE_HEADSETHOOK & forced speakerphone");
                            sAnsweredFromWatch = true;
                            sLastWatchHfpActiveMs = System.currentTimeMillis();
                            param.setResult(null);
                            answerVoipCallAndRouteToWatch(ctx, cl, "Lyf0.b (Watch BLE Answer)");
                        }
                    }
                });
            }

            logInfo("hookVoipCallPipeline installed successfully");
        } catch (Throwable t) {
            logError("hookVoipCallPipeline failed", t);
        }
    }

    private static void extractAndFixVoipPendingIntents(Object ns50, android.service.notification.StatusBarNotification sbn, ClassLoader cl) {
        try {
            android.app.Notification n = sbn.getNotification();
            if (n == null) return;
            String pkg = sbn.getPackageName();
            Context ctx = (ns50 instanceof Context) ? ((Context) ns50).getApplicationContext() : sAppContext;

            android.app.PendingIntent existingW = (android.app.PendingIntent) HookBridge.getObjectField(ns50, sNs50DeclineField);
            android.app.PendingIntent existingX = (android.app.PendingIntent) HookBridge.getObjectField(ns50, sNs50AnswerField);

            android.app.PendingIntent foundDecline = null;
            android.app.PendingIntent foundAnswer = null;

            // 1. Check Android 12+ CallStyle extras first
            if (n.extras != null) {
                Object ansObj = n.extras.getParcelable("android.callAnswerIntent");
                if (ansObj instanceof android.app.PendingIntent) {
                    foundAnswer = (android.app.PendingIntent) ansObj;
                }
                Object decObj = n.extras.getParcelable("android.callDeclineIntent");
                if (decObj instanceof android.app.PendingIntent) {
                    foundDecline = (android.app.PendingIntent) decObj;
                } else {
                    Object hangObj = n.extras.getParcelable("android.callHangUpIntent");
                    if (hangObj instanceof android.app.PendingIntent) {
                        foundDecline = (android.app.PendingIntent) hangObj;
                    }
                }
            }

            // 2. Check RemoteViews (fl_btn_left / fl_btn_right) for LINE, which Notify's Lba8.g skipped when android.title was non-empty!
            if ((foundAnswer == null || foundDecline == null) && ctx != null && "jp.naver.line.android".equals(pkg)) {
                try {
                    android.content.res.Resources res = ctx.getPackageManager().getResourcesForApplication(pkg);
                    int idLeft = res.getIdentifier("fl_btn_left", "id", pkg);
                    int idRight = res.getIdentifier("fl_btn_right", "id", pkg);
                    android.widget.RemoteViews rv = n.headsUpContentView != null ? n.headsUpContentView
                            : (n.bigContentView != null ? n.bigContentView : n.contentView);
                    if (rv != null && (idLeft != 0 || idRight != 0)) {
                        Field mActionsField = android.widget.RemoteViews.class.getDeclaredField("mActions");
                        mActionsField.setAccessible(true);
                        ArrayList<?> actionsList = (ArrayList<?>) mActionsField.get(rv);
                        if (actionsList != null) {
                            for (Object act : actionsList) {
                                if (act == null) continue;
                                String actClass = act.getClass().getName();
                                if (!actClass.contains("SetOnClickPendingIntent") && !actClass.contains("SetOnClickResponse")) {
                                    continue;
                                }
                                Field viewIdField = findFieldRecursive(act.getClass(), "viewId");
                                if (viewIdField == null) continue;
                                viewIdField.setAccessible(true);
                                int viewId = (Integer) viewIdField.get(act);
                                android.app.PendingIntent pi = extractPendingIntentFromRemoteAction(act);
                                if (pi != null) {
                                    if (idLeft != 0 && viewId == idLeft && foundDecline == null) {
                                        foundDecline = pi;
                                    } else if (idRight != 0 && viewId == idRight && foundAnswer == null) {
                                        foundAnswer = pi;
                                    }
                                }
                            }
                        }
                    }
                } catch (Throwable t) {
                    logError("[VoipFix] RemoteViews fl_btn extraction error", t);
                }
            }

            // 3. Check Notification.actions by title keywords
            if (n.actions != null && n.actions.length > 0) {
                for (android.app.Notification.Action action : n.actions) {
                    if (action == null || action.actionIntent == null) continue;
                    String title = action.title != null ? action.title.toString().toLowerCase(Locale.ROOT) : "";
                    if (title.contains("掛斷") || title.contains("挂断") || title.contains("拒接")
                            || title.contains("拒絕") || title.contains("拒绝") || title.contains("結束")
                            || title.contains("decline") || title.contains("reject") || title.contains("hang")
                            || title.contains("拒否") || title.contains("切断") || title.contains("거절")) {
                        if (foundDecline == null) foundDecline = action.actionIntent;
                    } else if (title.contains("接聽") || title.contains("接听") || title.contains("接通")
                            || title.contains("answer") || title.contains("accept")
                            || title.contains("応答") || title.contains("수락")) {
                        if (foundAnswer == null) foundAnswer = action.actionIntent;
                    }
                }
            }

            if (foundDecline != null) {
                HookBridge.setObjectField(ns50, sNs50DeclineField, foundDecline);
                sCachedVoipDeclineIntent = foundDecline;
            } else {
                sCachedVoipDeclineIntent = existingW;
            }

            if (foundAnswer != null) {
                HookBridge.setObjectField(ns50, sNs50AnswerField, foundAnswer);
                sCachedVoipAnswerIntent = foundAnswer;
            } else {
                sCachedVoipAnswerIntent = existingX;
            }

            logInfo("[VoipFix] Extracted VoIP PendingIntents for " + pkg
                    + " -> Answer(" + sNs50AnswerField + ")=" + sCachedVoipAnswerIntent
                    + ", Decline(" + sNs50DeclineField + ")=" + sCachedVoipDeclineIntent
                    + " (actionsCount=" + (n.actions != null ? n.actions.length : 0) + ")");

            // Check if this notification is actually an active In-Call notification (already answered)
            if (isPhoneInVoipCommunication(ctx)) {
                sVoipCallAnswered = true;
                if (sLastVoipAnsweredMs == 0L) sLastVoipAnsweredMs = System.currentTimeMillis();
                if (shouldRouteVoipToWatch(ctx, cl)) {
                    routeVoipAudioToWatch(ctx, cl, "VoIP notification updated while in MODE_IN_COMMUNICATION (watch answered)");
                } else {
                    logInfo("[VoipFix] VoIP notification updated in MODE_IN_COMMUNICATION, but answered on PHONE/Earbuds -> preserving phone/earbuds audio!");
                }
            }
        } catch (Throwable t) {
            logError("[VoipFix] extractAndFixVoipPendingIntents failed", t);
        }
    }

    private static Field findFieldRecursive(Class<?> clazz, String fieldName) {
        Class<?> curr = clazz;
        while (curr != null && curr != Object.class) {
            try {
                return curr.getDeclaredField(fieldName);
            } catch (NoSuchFieldException ignored) {
                curr = curr.getSuperclass();
            }
        }
        return null;
    }

    private static android.app.PendingIntent extractPendingIntentFromRemoteAction(Object act) {
        try {
            Field piField = findFieldRecursive(act.getClass(), "pendingIntent");
            if (piField != null) {
                piField.setAccessible(true);
                Object val = piField.get(act);
                if (val instanceof android.app.PendingIntent) {
                    return (android.app.PendingIntent) val;
                }
            }
            Field respField = findFieldRecursive(act.getClass(), "mResponse");
            if (respField != null) {
                respField.setAccessible(true);
                Object resp = respField.get(act);
                if (resp != null) {
                    Field respPiField = findFieldRecursive(resp.getClass(), "mPendingIntent");
                    if (respPiField != null) {
                        respPiField.setAccessible(true);
                        Object val = respPiField.get(resp);
                        if (val instanceof android.app.PendingIntent) {
                            return (android.app.PendingIntent) val;
                        }
                    }
                }
            }
            if (act instanceof android.os.Parcelable) {
                android.os.Parcel p = android.os.Parcel.obtain();
                try {
                    ((android.os.Parcelable) act).writeToParcel(p, 0);
                    p.setDataPosition(0);
                    p.readInt(); // viewId
                    return android.app.PendingIntent.readPendingIntentOrNullFromParcel(p);
                } finally {
                    p.recycle();
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static android.app.PendingIntent getOrExtractVoipIntent(ClassLoader cl, boolean isAnswer) {
        try {
            Class<?> ns50Class = findClassSafe(cl, "com.mc.miband1.NotificationService50");
            if (ns50Class != null) {
                resolveNotificationService50Fields(ns50Class);
                Object inst = HookBridge.getStaticObjectField(ns50Class, sNs50InstanceField);
                if (inst != null) {
                    android.app.PendingIntent pi = (android.app.PendingIntent) HookBridge.getObjectField(
                            inst, isAnswer ? sNs50AnswerField : sNs50DeclineField);
                    if (pi != null) return pi;
                }
            }
        } catch (Throwable ignored) {
        }
        return isAnswer ? sCachedVoipAnswerIntent : sCachedVoipDeclineIntent;
    }

    private static void clearNotifyVoipIntents(ClassLoader cl) {
        try {
            Class<?> ns50Class = findClassSafe(cl, "com.mc.miband1.NotificationService50");
            if (ns50Class != null) {
                resolveNotificationService50Fields(ns50Class);
                Object inst = HookBridge.getStaticObjectField(ns50Class, sNs50InstanceField);
                if (inst != null) {
                    HookBridge.setObjectField(inst, sNs50DeclineField, null);
                    HookBridge.setObjectField(inst, sNs50AnswerField, null);
                }
            }
        } catch (Throwable ignored) {
        }
        sCachedVoipAnswerIntent = null;
        sCachedVoipDeclineIntent = null;
    }

    private static void answerVoipCallAndRouteToWatch(final Context ctx, final ClassLoader cl, String triggerSource) {
        try {
            sAnsweredFromWatch = true;
            sLastWatchHfpActiveMs = System.currentTimeMillis();
            boolean alreadyInComm = isPhoneInVoipCommunication(ctx);
            if (!sVoipCallAnswered && !alreadyInComm) {
                android.app.PendingIntent answerPi = getOrExtractVoipIntent(cl, true);
                if (answerPi != null) {
                    logInfo("[VoipFix] Answering VoIP call from WATCH via PendingIntent (" + triggerSource + "): " + answerPi);
                    answerPi.send();
                    sVoipCallAnswered = true;
                    sLastVoipAnsweredMs = System.currentTimeMillis();
                } else {
                    logInfo("[VoipFix] No Answer PendingIntent found in " + triggerSource + "; relying on HFP ATA / Telecom");
                }
            } else {
                logInfo("[VoipFix] VoIP call already answered (inComm=" + alreadyInComm + ") in " + triggerSource);
                sVoipCallAnswered = true;
                if (sLastVoipAnsweredMs == 0L) sLastVoipAnsweredMs = System.currentTimeMillis();
            }
            routeVoipAudioToWatch(ctx, cl, triggerSource);
        } catch (Throwable t) {
            logError("[VoipFix] answerVoipCallAndRouteToWatch failed", t);
        }
    }

    private static boolean isWatchBluetoothDevice(Context ctx, ClassLoader cl, android.bluetooth.BluetoothDevice dev) {
        if (dev == null) return false;
        try {
            String addr = dev.getAddress();
            String watchMac = getConfiguredWatchMac(ctx, cl);
            if (watchMac != null && !watchMac.isEmpty() && watchMac.equalsIgnoreCase(addr)) {
                return true;
            }
            String name = dev.getName();
            if (name != null) {
                String lower = name.toLowerCase(Locale.ROOT);
                if (lower.contains("balance") || lower.contains("amazfit") || lower.contains("zepp")) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean isWatchCurrentActiveHfpDevice(Context ctx, ClassLoader cl) {
        try {
            if (sCachedBluetoothHeadset != null) {
                Method getActive = android.bluetooth.BluetoothHeadset.class.getMethod("getActiveDevice");
                Object activeObj = getActive.invoke(sCachedBluetoothHeadset);
                if (activeObj instanceof android.bluetooth.BluetoothDevice) {
                    return isWatchBluetoothDevice(ctx, cl, (android.bluetooth.BluetoothDevice) activeObj);
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static void setHeadsetForceScoAudio(boolean force) {
        try {
            if (sCachedBluetoothHeadset != null) {
                Method setForce = android.bluetooth.BluetoothHeadset.class.getMethod("setForceScoAudio", boolean.class);
                setForce.invoke(sCachedBluetoothHeadset, force);
                sForceScoApplied = force;
                logInfo("[VoipFix] BluetoothHeadset.setForceScoAudio(" + force + ") invoked successfully");
            }
        } catch (Throwable t) {
            logInfo("[VoipFix] BluetoothHeadset.setForceScoAudio(" + force + ") unavailable: " + t.getMessage());
        }
    }

    private static String getConfiguredWatchMac(Context ctx, ClassLoader cl) {
        String mac = getWatchBleMac(ctx, cl);
        if (mac != null && !mac.isEmpty()) return mac;
        try {
            if (cl != null && ctx != null) {
                Class<?> upClass = findClassSafe(cl, "com.mc.miband1.model.UserPreferences");
                if (upClass != null) {
                    Object up = HookBridge.callStaticMethod(upClass, "getInstance", ctx);
                    if (up != null && hasMethodWithReturn(upClass, "z2", String.class)) {
                        String z2Mac = (String) HookBridge.callMethod(up, "z2");
                        if (z2Mac != null && !z2Mac.isEmpty()) return z2Mac;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean hasOtherConnectedBluetoothHeadset(Context ctx, ClassLoader cl) {
        try {
            if (sCachedBluetoothHeadset != null) {
                List<android.bluetooth.BluetoothDevice> connected = sCachedBluetoothHeadset.getConnectedDevices();
                if (connected != null) {
                    for (android.bluetooth.BluetoothDevice d : connected) {
                        if (d != null && !isWatchBluetoothDevice(ctx, cl, d)) {
                            return true;
                        }
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= 31 && ctx != null) {
                android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                if (am != null) {
                    List<android.media.AudioDeviceInfo> commDevs = am.getAvailableCommunicationDevices();
                    if (commDevs != null) {
                        for (android.media.AudioDeviceInfo info : commDevs) {
                            int type = info.getType();
                            if (type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                                    || type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET
                                    || type == android.media.AudioDeviceInfo.TYPE_HEARING_AID) {
                                CharSequence prod = info.getProductName();
                                String pName = prod != null ? prod.toString().toLowerCase(Locale.ROOT) : "";
                                if (!pName.contains("balance") && !pName.contains("amazfit") && !pName.contains("zepp")) {
                                    return true;
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean isAudioDeviceWatch(Context ctx, ClassLoader cl, android.media.AudioDeviceInfo info) {
        if (info == null) return false;
        try {
            String watchMac = getConfiguredWatchMac(ctx, cl);
            CharSequence prod = info.getProductName();
            String pName = prod != null ? prod.toString().toLowerCase(Locale.ROOT) : "";
            String addr = "";
            try {
                addr = info.getAddress() != null ? info.getAddress() : "";
            } catch (Throwable ignored) {
            }
            return pName.contains("balance") || pName.contains("amazfit") || pName.contains("zepp")
                    || (watchMac != null && !watchMac.isEmpty() && watchMac.equalsIgnoreCase(addr));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isExternalHeadsetAudioDeviceType(int type) {
        return type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                || type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET
                || type == android.media.AudioDeviceInfo.TYPE_HEARING_AID
                || type == android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET
                || type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET;
    }

    /**
     * Checks whether Android's active communication device is ALREADY a non-watch headset/earbuds
     * (Classic BT SCO, LE Audio BLE headset, Hearing Aid, or wired/USB headset).
     */
    private static boolean isNonWatchBtCommunicationActive(Context ctx, ClassLoader cl) {
        if (Build.VERSION.SDK_INT < 31 || ctx == null) return false;
        try {
            android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return false;
            android.media.AudioDeviceInfo cur = am.getCommunicationDevice();
            if (cur != null && isExternalHeadsetAudioDeviceType(cur.getType()) && !isAudioDeviceWatch(ctx, cl, cur)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * Strict decision check: ONLY route VoIP audio to the watch if the call was explicitly
     * answered from the watch (HFP ATA set watch active device during ringing, or watch opened HFP SCO,
     * or BLE Answer), AND another Bluetooth/wired headset has NOT claimed the audio!
     *
     * CRITICAL: Never treat passive {@link #isWatchCurrentActiveHfpDevice} as watch-answer when another
     * Bluetooth headset (Classic HFP or LE Audio) is connected, otherwise answering on earbuds will be
     * hijacked by the watch!
     */
    private static boolean shouldRouteVoipToWatch(Context ctx, ClassLoader cl) {
        if (sOtherBtHeadsetClaimedAudio) {
            return false;
        }
        if (isNonWatchBtCommunicationActive(ctx, cl)) {
            if (!sAnsweredFromWatch) {
                sOtherBtHeadsetClaimedAudio = true;
                return false;
            }
        }
        if (sAnsweredFromWatch) {
            return true;
        }
        long now = System.currentTimeMillis();
        boolean freshWatchEvent = (sLastWatchHfpActiveMs > sLastVoipRingingStartMs && (now - sLastWatchHfpActiveMs) < 4500L)
                || (sLastHfpScoActiveMs > sLastVoipRingingStartMs && (now - sLastHfpScoActiveMs) < 4500L);
        if (freshWatchEvent) {
            sAnsweredFromWatch = true;
            return true;
        }
        // Only fall back to passive active HFP device check when NO other Bluetooth headset is connected at all
        if (!hasOtherConnectedBluetoothHeadset(ctx, cl) && isWatchCurrentActiveHfpDevice(ctx, cl)) {
            sAnsweredFromWatch = true;
            return true;
        }
        return false;
    }

    private static void yieldAudioToNonWatchHeadset(Context ctx, String reason) {
        sOtherBtHeadsetClaimedAudio = true;
        sAnsweredFromWatch = false;
        sLastWatchHfpActiveMs = 0L;
        sLastHfpScoActiveMs = 0L;
        // Immediately cancel any pending delayed routeVoipAudioToWatch (+350/+850/+1600/+2800ms) tasks!
        if (sVoipHandler != null) {
            sVoipHandler.removeCallbacksAndMessages(null);
        }
        if (sVoipVirtualScoStarted || sForceScoApplied) {
            logInfo("[VoipFix] Releasing watch SCO/forceSco immediately to yield to non-watch headset (" + reason + ")");
            if (sForceScoApplied) {
                setHeadsetForceScoAudio(false);
            }
            if (sVoipVirtualScoStarted && ctx != null) {
                sVoipVirtualScoStarted = false;
                try {
                    android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                    if (am != null) {
                        try {
                            am.stopBluetoothSco();
                            am.setBluetoothScoOn(false);
                        } catch (Throwable ignored) {
                        }
                        if (Build.VERSION.SDK_INT >= 31) {
                            try {
                                am.clearCommunicationDevice();
                            } catch (Throwable ignored) {
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static synchronized void registerVoipAudioAndHfpMonitorIfNeeded(final Context ctx, final ClassLoader cl) {
        if (sVoipMonitorRegistered || ctx == null) return;
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                String procName = android.app.Application.getProcessName();
                if (procName != null && !procName.endsWith(":NotifyService")) {
                    return;
                }
            }
            ensureBluetoothHeadsetProxy(ctx);

            // 1. Register Bluetooth HFP Audio, Active Device & Vendor Event Receiver
            BroadcastReceiver hfpReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (intent == null || !isVoipCallFixEnabled(cl)) return;
                    String action = intent.getAction();
                    android.bluetooth.BluetoothDevice dev = intent.getParcelableExtra(android.bluetooth.BluetoothDevice.EXTRA_DEVICE);
                    boolean isWatchDev = isWatchBluetoothDevice(ctx, cl, dev);
                    long now = System.currentTimeMillis();

                    if (android.bluetooth.BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED.equals(action)) {
                        int state = intent.getIntExtra(android.bluetooth.BluetoothProfile.EXTRA_STATE, -1);
                        int prevState = intent.getIntExtra(android.bluetooth.BluetoothProfile.EXTRA_PREVIOUS_STATE, -1);
                        logInfo("[VoipFix] HFP ACTION_AUDIO_STATE_CHANGED: " + prevState + " -> " + state
                                + " (device=" + (dev != null ? dev.getAddress() + "/" + dev.getName() : "null")
                                + ", isWatch=" + isWatchDev
                                + ", withinVoip=" + isWithinVoipWindow() + ")");

                        if (state == android.bluetooth.BluetoothHeadset.STATE_AUDIO_CONNECTING
                                || state == android.bluetooth.BluetoothHeadset.STATE_AUDIO_CONNECTED) {
                            if (isWatchDev) {
                                boolean nonWatchCommNow = isNonWatchBtCommunicationActive(ctx, cl);
                                boolean alreadyAnsweredElsewhere = (sVoipCallAnswered || isPhoneInVoipCommunication(ctx)) && !sAnsweredFromWatch;
                                if (sOtherBtHeadsetClaimedAudio || nonWatchCommNow || alreadyAnsweredElsewhere) {
                                    logInfo("[VoipFix] Ignoring watch HFP SCO (" + state + ") because call is already owned by non-watch headset/phone (otherBtClaimed="
                                            + sOtherBtHeadsetClaimedAudio + ", nonWatchComm=" + nonWatchCommNow
                                            + ", answeredElsewhere=" + alreadyAnsweredElsewhere + ")");
                                } else if (isWithinVoipWindow()) {
                                    sLastHfpScoActiveMs = now;
                                    sLastWatchHfpActiveMs = now;
                                    sAnsweredFromWatch = true;
                                    getVoipHandler().postDelayed(() -> {
                                        if (sOtherBtHeadsetClaimedAudio || isNonWatchBtCommunicationActive(ctx, cl)) {
                                            return;
                                        }
                                        if (isWithinVoipWindow() && !sVoipCallAnswered && !isPhoneInVoipCommunication(ctx)) {
                                            logInfo("[VoipFix] Watch opened HFP SCO while VoIP still ringing -> firing Answer PendingIntent!");
                                            answerVoipCallAndRouteToWatch(ctx, cl, "WATCH_HFP_SCO_CONNECTING");
                                        } else if (isWithinVoipWindow() && shouldRouteVoipToWatch(ctx, cl)) {
                                            sVoipCallAnswered = true;
                                            if (sLastVoipAnsweredMs == 0L) sLastVoipAnsweredMs = System.currentTimeMillis();
                                            routeVoipAudioToWatch(ctx, cl, "WATCH_HFP_SCO_CONNECTED");
                                        }
                                    }, 250L);
                                }
                            } else if (dev != null && isWithinVoipWindow()) {
                                // Another Bluetooth headset/earbuds actively opened SCO audio!
                                // Ignore LINE's brief pre-ringing SCO probe (<1.2s after ringing start while not yet in-call),
                                // otherwise immediately yield and lock earbuds priority.
                                boolean isPreRingingProbe = !sVoipCallAnswered && !isPhoneInVoipCommunication(ctx)
                                        && (now - sLastVoipRingingStartMs) <= 1200L;
                                if (isPreRingingProbe) {
                                    logInfo("[VoipFix] Non-watch headset (" + dev.getName() + ") brief pre-ringing SCO probe (not latching yet)");
                                } else if (!sAnsweredFromWatch || (now - sLastWatchHfpActiveMs) > 2500L) {
                                    logInfo("[VoipFix] Non-watch Bluetooth headset (" + dev.getName() + ") connected SCO audio -> giving priority to Bluetooth headset!");
                                    yieldAudioToNonWatchHeadset(ctx, "HFP SCO on " + dev.getName());
                                }
                            }
                        }
                    } else if ("android.bluetooth.headset.profile.action.ACTIVE_DEVICE_CHANGED".equals(action)
                            || "android.bluetooth.action.LE_AUDIO_ACTIVE_DEVICE_CHANGED".equals(action)) {
                        boolean isLeAudioAction = "android.bluetooth.action.LE_AUDIO_ACTIVE_DEVICE_CHANGED".equals(action);
                        logInfo("[VoipFix] " + (isLeAudioAction ? "LE_AUDIO" : "HFP") + " ACTIVE_DEVICE_CHANGED -> device="
                                + (dev != null ? dev.getAddress() + "/" + dev.getName() : "null")
                                + ", isWatch=" + isWatchDev + ", withinVoip=" + isWithinVoipWindow()
                                + ", answeredFromWatch=" + sAnsweredFromWatch
                                + ", voipAnswered=" + sVoipCallAnswered
                                + ", otherBtClaimed=" + sOtherBtHeadsetClaimedAudio);
                        if (isWithinVoipWindow()) {
                            if (isWatchDev && !isLeAudioAction) {
                                boolean inCommNow = isPhoneInVoipCommunication(ctx);
                                boolean nonWatchCommNow = isNonWatchBtCommunicationActive(ctx, cl);
                                boolean alreadyOwnedByOther = sOtherBtHeadsetClaimedAudio || nonWatchCommNow
                                        || ((sVoipCallAnswered || inCommNow) && !sAnsweredFromWatch);
                                if (alreadyOwnedByOther) {
                                    // Do NOT hijack audio from earbuds/phone once answered or claimed by another headset!
                                    logInfo("[VoipFix] Ignoring WATCH ACTIVE_DEVICE_CHANGED because call is owned by earbuds/phone (otherBtClaimed="
                                            + sOtherBtHeadsetClaimedAudio + ", nonWatchComm=" + nonWatchCommNow
                                            + ", voipAnswered=" + sVoipCallAnswered + ", inComm=" + inCommNow + ")");
                                } else {
                                    // Watch became active HFP device during VoIP ringing -> Watch sent HFP ATA (Green Answer)!
                                    sLastWatchHfpActiveMs = now;
                                    sAnsweredFromWatch = true;
                                    setHeadsetForceScoAudio(true);
                                    // Wait briefly for BluetoothInCallService.answerCall() to put LINE into MODE_IN_COMMUNICATION,
                                    // then open/keep SCO on watch (and defend against Xiaomi's 600ms isWearableWatchDeviceSetActive timer!)
                                    routeVoipAudioToWatch(ctx, cl, "WATCH_HFP_ACTIVE_DEVICE_CHANGED(ATA)");
                                }
                            } else if (sAnsweredFromWatch && (now - sLastWatchHfpActiveMs) < 5000L && dev == null) {
                                // Xiaomi HyperOS HeadsetStateMachine 600ms timer (isWearableWatchDeviceSetActive) kicked watch off
                                // mActiveDevice -> null before LINE finished transitioning to ACTIVE! Defend Watch Answer route!
                                logInfo("[VoipFix] Detected HyperOS kicking watch off mActiveDevice -> null right after Watch Answer! Re-asserting watch audio route...");
                                routeVoipAudioToWatch(ctx, cl, "Defend against HyperOS 600ms watch deactivation");
                            } else if (dev != null && !isWatchDev) {
                                // User answered on earbuds (Classic HFP or LE Audio) or switched active device to earbuds
                                if (!sAnsweredFromWatch || (now - sLastWatchHfpActiveMs) > 2500L) {
                                    logInfo("[VoipFix] Non-watch headset (" + dev.getName() + ") became active device -> locking earbuds priority!");
                                    yieldAudioToNonWatchHeadset(ctx, "ACTIVE_DEVICE_CHANGED to " + dev.getName());
                                }
                            }
                        }
                    } else if (android.bluetooth.BluetoothHeadset.ACTION_VENDOR_SPECIFIC_HEADSET_EVENT.equals(action)) {
                        if (isWatchDev && isWithinVoipWindow()) {
                            logInfo("[VoipFix] Watch HFP VENDOR_SPECIFIC_HEADSET_EVENT received during VoIP window");
                        }
                    }
                }
            };
            IntentFilter filter = new IntentFilter();
            filter.addAction(android.bluetooth.BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED);
            filter.addAction(android.bluetooth.BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED);
            filter.addAction(android.bluetooth.BluetoothHeadset.ACTION_VENDOR_SPECIFIC_HEADSET_EVENT);
            filter.addAction("android.bluetooth.headset.profile.action.ACTIVE_DEVICE_CHANGED");
            filter.addAction("android.bluetooth.action.LE_AUDIO_ACTIVE_DEVICE_CHANGED");
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(hfpReceiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                ctx.registerReceiver(hfpReceiver, filter);
            }

            // 2. Register AudioManager OnModeChangedListener & OnCommunicationDeviceChangedListener (Android 12+ / API 31+)
            if (Build.VERSION.SDK_INT >= 31) {
                android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                if (am != null) {
                    try {
                        am.addOnCommunicationDeviceChangedListener(ctx.getMainExecutor(), new android.media.AudioManager.OnCommunicationDeviceChangedListener() {
                            @Override
                            public void onCommunicationDeviceChanged(android.media.AudioDeviceInfo device) {
                                if (!isVoipCallFixEnabled(cl)) return;
                                if (!isWithinVoipWindow()) return;
                                boolean isWatch = isAudioDeviceWatch(ctx, cl, device);
                                boolean isOtherHeadset = device != null && isExternalHeadsetAudioDeviceType(device.getType()) && !isWatch;
                                logInfo("[VoipFix] CommunicationDevice changed -> "
                                        + (device != null ? (device.getType() + ":" + device.getProductName()) : "null")
                                        + " (isWatch=" + isWatch + ", isOtherHeadset=" + isOtherHeadset
                                        + ", answeredFromWatch=" + sAnsweredFromWatch
                                        + ", inComm=" + isPhoneInVoipCommunication(ctx) + ")");
                                long now = System.currentTimeMillis();
                                boolean inCommNow = isPhoneInVoipCommunication(ctx);
                                boolean isPreRingingProbe = !sVoipCallAnswered && !inCommNow
                                        && (now - sLastVoipRingingStartMs) <= 1200L;
                                if (isOtherHeadset && !isPreRingingProbe
                                        && (!sAnsweredFromWatch || (now - sLastWatchHfpActiveMs) > 2500L)) {
                                    // Non-watch earbuds/headset (Classic SCO or LE Audio) actively became the communication device!
                                    yieldAudioToNonWatchHeadset(ctx, "CommunicationDevice=" + device.getProductName());
                                }
                            }
                        });
                    } catch (Throwable t) {
                        logInfo("[VoipFix] OnCommunicationDeviceChangedListener unavailable: " + t.getMessage());
                    }

                    am.addOnModeChangedListener(ctx.getMainExecutor(), new android.media.AudioManager.OnModeChangedListener() {
                        @Override
                        public void onModeChanged(int mode) {
                            if (!isVoipCallFixEnabled(cl)) return;
                            logInfo("[VoipFix] AudioManager mode changed -> " + mode
                                    + " (withinVoip=" + isWithinVoipWindow()
                                    + ", answeredFromWatch=" + sAnsweredFromWatch
                                    + ", otherBtClaimed=" + sOtherBtHeadsetClaimedAudio
                                    + ", watchActiveHfp=" + isWatchCurrentActiveHfpDevice(ctx, cl)
                                    + ", otherBtHeadset=" + hasOtherConnectedBluetoothHeadset(ctx, cl) + ")");
                            if (mode == android.media.AudioManager.MODE_IN_COMMUNICATION && isWithinVoipWindow()) {
                                sVoipCallAnswered = true;
                                if (sLastVoipAnsweredMs == 0L) sLastVoipAnsweredMs = System.currentTimeMillis();
                                // Wait 150ms in case HFP ACTIVE_DEVICE_CHANGED arrives right alongside MODE_IN_COMMUNICATION
                                getVoipHandler().postDelayed(() -> {
                                    if (shouldRouteVoipToWatch(ctx, cl)) {
                                        logInfo("[VoipFix] MODE_IN_COMMUNICATION confirmed answered from WATCH -> routing audio to watch!");
                                        routeVoipAudioToWatch(ctx, cl, "OnModeChangedListener(MODE_IN_COMMUNICATION from Watch)");
                                    } else {
                                        logInfo("[VoipFix] MODE_IN_COMMUNICATION answered from PHONE or BT Earbuds (otherBtConnected="
                                                + hasOtherConnectedBluetoothHeadset(ctx, cl)
                                                + ", otherBtClaimed=" + sOtherBtHeadsetClaimedAudio
                                                + ") -> NOT routing to watch (preserving earbuds/phone priority)!");
                                    }
                                }, 150L);
                            } else if (mode == android.media.AudioManager.MODE_NORMAL
                                    && (sVoipCallAnswered || sAnsweredFromWatch || sForceScoApplied || sOtherBtHeadsetClaimedAudio || sLastVoipRingingStartMs > 0L)) {
                                getVoipHandler().postDelayed(() -> {
                                    if (!isPhoneInVoipCommunication(ctx)) {
                                        stopVoipWatchAudioRouting(ctx, "OnModeChangedListener(MODE_NORMAL)");
                                    }
                                }, 1200L);
                            }
                        }
                    });
                }
            }

            sVoipMonitorRegistered = true;
            logInfo("[VoipFix] Registered HFP & AudioManager mode monitors in :NotifyService");
        } catch (Throwable t) {
            logError("[VoipFix] registerVoipAudioAndHfpMonitorIfNeeded failed", t);
        }
    }

    private static void ensureBluetoothHeadsetProxy(Context ctx) {
        if (sCachedBluetoothHeadset != null || ctx == null) return;
        try {
            android.bluetooth.BluetoothAdapter adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter();
            if (adapter != null && adapter.isEnabled()) {
                adapter.getProfileProxy(ctx.getApplicationContext(), new android.bluetooth.BluetoothProfile.ServiceListener() {
                    @Override
                    public void onServiceConnected(int profile, android.bluetooth.BluetoothProfile proxy) {
                        if (profile == android.bluetooth.BluetoothProfile.HEADSET && proxy instanceof android.bluetooth.BluetoothHeadset) {
                            sCachedBluetoothHeadset = (android.bluetooth.BluetoothHeadset) proxy;
                            logInfo("[VoipFix] BluetoothHeadset profile proxy connected");
                        }
                    }

                    @Override
                    public void onServiceDisconnected(int profile) {
                        if (profile == android.bluetooth.BluetoothProfile.HEADSET) {
                            sCachedBluetoothHeadset = null;
                        }
                    }
                }, android.bluetooth.BluetoothProfile.HEADSET);
            }
        } catch (Throwable ignored) {
        }
    }

    private static android.bluetooth.BluetoothDevice findWatchHeadsetDevice(Context ctx, ClassLoader cl) {
        try {
            String watchMac = getConfiguredWatchMac(ctx, cl);
            if (sCachedBluetoothHeadset != null) {
                List<android.bluetooth.BluetoothDevice> connected = sCachedBluetoothHeadset.getConnectedDevices();
                if (connected != null && !connected.isEmpty()) {
                    for (android.bluetooth.BluetoothDevice d : connected) {
                        if (isWatchBluetoothDevice(ctx, cl, d)) {
                            return d;
                        }
                    }
                    // Do NOT blindly return connected.get(0) if another Bluetooth headset/earbuds is connected!
                    if (watchMac == null) {
                        return null;
                    }
                }
            }
            if (watchMac != null && android.bluetooth.BluetoothAdapter.checkBluetoothAddress(watchMac)) {
                return android.bluetooth.BluetoothAdapter.getDefaultAdapter().getRemoteDevice(watchMac);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void routeVoipAudioToWatch(final Context ctx, final ClassLoader cl, final String reason) {
        if (ctx == null) return;
        if (!shouldRouteVoipToWatch(ctx, cl)) {
            logInfo("[VoipFix] Skipping routeVoipAudioToWatch (" + reason + ") because call was NOT answered from watch (or other BT headset has priority)");
            return;
        }
        ensureBluetoothHeadsetProxy(ctx);
        // Defend across HyperOS 600ms watch deactivation timer & LINE's initial audio setup
        int[] delaysMs = new int[]{0, 350, 850, 1600, 2800};
        for (final int delay : delaysMs) {
            getVoipHandler().postDelayed(() -> {
                try {
                    if (!shouldRouteVoipToWatch(ctx, cl)) return;
                    boolean inComm = isPhoneInVoipCommunication(ctx);
                    if (delay > 1200 && !inComm) return;

                    android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                    if (am == null) return;

                    // 1. Ensure speakerphone is OFF so it doesn't override Bluetooth SCO
                    if (am.isSpeakerphoneOn()) {
                        am.setSpeakerphoneOn(false);
                    }

                    // 2. Enable forceScoAudio in HeadsetService (ONLY requires BLUETOOTH_CONNECT, verified in Bluetooth.apk!)
                    // so HeadsetService.isScoAcceptable() always returns 0 (ACCEPTABLE) during VoIP transition.
                    if (!sForceScoApplied) {
                        setHeadsetForceScoAudio(true);
                    }

                    // 3. Android 12+ (API 31+) setCommunicationDevice specifically to the Watch Bluetooth SCO device!
                    // AudioService (system_server) handles setActiveDevice(watch) + startScoUsingVirtualVoiceCall() with privileged perms.
                    boolean routedSpecificWatchSco = false;
                    if (Build.VERSION.SDK_INT >= 31) {
                        String watchMac = getConfiguredWatchMac(ctx, cl);
                        android.media.AudioDeviceInfo currentComm = am.getCommunicationDevice();
                        boolean alreadyOnWatchSco = false;
                        if (currentComm != null && currentComm.getType() == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                            CharSequence curProd = currentComm.getProductName();
                            String curName = curProd != null ? curProd.toString().toLowerCase(Locale.ROOT) : "";
                            String curAddr = "";
                            try {
                                curAddr = currentComm.getAddress() != null ? currentComm.getAddress() : "";
                            } catch (Throwable ignored) {
                            }
                            if (curName.contains("balance") || curName.contains("amazfit") || curName.contains("zepp")
                                    || (watchMac != null && watchMac.equalsIgnoreCase(curAddr))
                                    || !hasOtherConnectedBluetoothHeadset(ctx, cl)) {
                                alreadyOnWatchSco = true;
                                routedSpecificWatchSco = true;
                            }
                        }

                        if (!alreadyOnWatchSco) {
                            List<android.media.AudioDeviceInfo> commDevs = am.getAvailableCommunicationDevices();
                            android.media.AudioDeviceInfo targetSco = null;
                            StringBuilder devSummary = (delay == 0 || delay == 350) ? new StringBuilder() : null;
                            if (commDevs != null) {
                                for (android.media.AudioDeviceInfo info : commDevs) {
                                    int type = info.getType();
                                    CharSequence prod = info.getProductName();
                                    String pNameRaw = prod != null ? prod.toString() : "";
                                    String addr = "";
                                    try {
                                        addr = info.getAddress() != null ? info.getAddress() : "";
                                    } catch (Throwable ignored) {
                                    }
                                    if (devSummary != null) {
                                        devSummary.append("[").append(type).append(":").append(pNameRaw)
                                                .append("/").append(addr).append("] ");
                                    }
                                    if (type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                                            || type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET) {
                                        String pName = pNameRaw.toLowerCase(Locale.ROOT);
                                        boolean isWatchInfo = pName.contains("balance") || pName.contains("amazfit") || pName.contains("zepp")
                                                || (watchMac != null && watchMac.equalsIgnoreCase(addr));
                                        if (isWatchInfo) {
                                            targetSco = info;
                                            break;
                                        } else if (targetSco == null && !hasOtherConnectedBluetoothHeadset(ctx, cl)) {
                                            targetSco = info;
                                        }
                                    }
                                }
                            }
                            if (devSummary != null) {
                                logInfo("[VoipFix] AvailableCommDevices [+" + delay + "ms, inComm=" + inComm
                                        + ", curComm=" + (currentComm != null ? currentComm.getType() + ":" + currentComm.getProductName() : "null")
                                        + "]: " + devSummary);
                            }
                            if (targetSco != null) {
                                boolean setOk = am.setCommunicationDevice(targetSco);
                                routedSpecificWatchSco = setOk;
                                if (setOk) {
                                    sVoipVirtualScoStarted = true;
                                }
                                logInfo("[VoipFix] AudioManager.setCommunicationDevice(" + targetSco.getProductName()
                                        + ", type=" + targetSco.getType() + ") -> " + setOk
                                        + " [+" + delay + "ms, " + reason + "]");
                            }
                        }
                    }

                    // 4. Legacy startBluetoothSco fallback ONLY when NO other Bluetooth headset is connected at all!
                    // CRITICAL: Never call device-agnostic am.startBluetoothSco() when earbuds/another headset are connected,
                    // because it creates a sticky bt_sco client for com.mc.amazfit1 that overrides LINE's earbuds route!
                    boolean safeForGenericSco = !hasOtherConnectedBluetoothHeadset(ctx, cl) && !sOtherBtHeadsetClaimedAudio;
                    if (!routedSpecificWatchSco && safeForGenericSco && !am.isBluetoothScoOn()) {
                        am.startBluetoothSco();
                        am.setBluetoothScoOn(true);
                        sVoipVirtualScoStarted = true;
                        logInfo("[VoipFix] Fallback am.startBluetoothSco() triggered [+" + delay + "ms, " + reason + "]");
                    }
                } catch (Throwable t) {
                    logError("[VoipFix] routeVoipAudioToWatch step (+" + delay + "ms) failed", t);
                }
            }, delay);
        }
    }

    private static void stopVoipWatchAudioRouting(Context ctx, String reason) {
        if (ctx == null) ctx = sAppContext;
        try {
            boolean wasRoutedToWatch = sAnsweredFromWatch || sVoipVirtualScoStarted || sForceScoApplied;
            if (sVoipHandler != null) {
                sVoipHandler.removeCallbacksAndMessages(null);
            }
            sVoipCallAnswered = false;
            sAnsweredFromWatch = false;
            sOtherBtHeadsetClaimedAudio = false;
            sWatchWasActiveHfpAtRingingStart = false;
            sOtherBtConnectedAtRingingStart = false;
            sLastVoipRingingStartMs = 0L;
            sLastVoipAnsweredMs = 0L;
            sLastWatchHfpActiveMs = 0L;
            sLastHfpScoActiveMs = 0L;
            if (sForceScoApplied) {
                setHeadsetForceScoAudio(false);
            }
            if (!wasRoutedToWatch) {
                return;
            }
            logInfo("[VoipFix] Stopping VoIP watch audio routing (" + reason + ")");
            sVoipVirtualScoStarted = false;
            if (ctx != null) {
                android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                if (am != null) {
                    try {
                        am.stopBluetoothSco();
                        am.setBluetoothScoOn(false);
                    } catch (Throwable ignored) {
                    }
                    if (Build.VERSION.SDK_INT >= 31) {
                        try {
                            am.clearCommunicationDevice();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }
        } catch (Throwable t) {
            logError("[VoipFix] stopVoipWatchAudioRouting failed", t);
        }
    }

    // =========================================================================
    // 14. Home Assistant Lights BLE Bridge (Endpoint 0xA0, AppID 1066510)
    //     Version-proof dynamic Endpoint 0xA0 discovery for Notify v24.1.1 & v24.0.3
    // =========================================================================
    private void hookHomeAssistantEndpointA0(final ClassLoader cl) {
        try {
            final Class<?> bleMgrClass = findClassSafe(cl, "com.mc.miband1.bluetooth.BLEManager", "com.mc.miband1.ble.BLEManager");

            // 1. Direct Auto-Resolved Endpoint 0xA0 class (immediate hook at startup!)
            if (sAutoTargets != null && sAutoTargets.endpointA0Class != null && !sAutoTargets.endpointA0Class.isEmpty()) {
                Class<?> autoA0 = HookBridge.findClassIfExists(sAutoTargets.endpointA0Class, cl);
                if (autoA0 != null && sHookedHaA0Classes.add(autoA0.getName())) {
                    installHaEndpointA0HandlerHook(autoA0, bleMgrClass, cl);
                }
            }

            // 2. Dynamic runtime fallback: hook Endpoint Manager (int -> BaseEndpoint) lookup for 0xA0
            Class<?> s6Class = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.agpsEndpointS6Class : null, "s6");
            Class<?> baseEndpointClass = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.baseEndpointClass : null);
            if (baseEndpointClass == null) {
                if (sEndpoint14Class != null && sEndpoint14Class.getSuperclass() != null && sEndpoint14Class.getSuperclass() != Object.class) {
                    baseEndpointClass = sEndpoint14Class.getSuperclass();
                } else if (s6Class != null && s6Class.getSuperclass() != null && s6Class.getSuperclass() != Object.class) {
                    baseEndpointClass = s6Class.getSuperclass();
                }
            }

            if (bleMgrClass == null || baseEndpointClass == null) {
                logError("[HABridge] Could not resolve bleMgrClass=" + bleMgrClass + " or baseEndpointClass=" + baseEndpointClass, null);
                return;
            }

            int hookedLookups = 0;
            Set<String> hookedLookupKeys = new HashSet<>();
            Class<?> cur = bleMgrClass;
            while (cur != null && cur != Object.class) {
                for (Field f : cur.getDeclaredFields()) {
                    Class<?> ft = f.getType();
                    if (ft.isPrimitive() || ft.isArray()) continue;
                    String ftName = ft.getName();
                    if (ftName.startsWith("java.") || ftName.startsWith("android.")) continue;
                    for (Method m : ft.getDeclaredMethods()) {
                        Class<?>[] pts = m.getParameterTypes();
                        if (pts.length == 1 && pts[0] == int.class && m.getReturnType() == baseEndpointClass) {
                            String key = ftName + "#" + m.getName();
                            if (!hookedLookupKeys.add(key)) continue;
                            HookBridge.findAndHookMethod(ft, m.getName(), int.class, new HookBridge.MethodHook() {
                                @Override
                                protected void afterHookedMethod(MethodHookParam param) {
                                    if (param.args == null || param.args.length < 1 || !(param.args[0] instanceof Integer)) return;
                                    int ep = (Integer) param.args[0];
                                    if (ep != 0xA0) return;
                                    Object handler = param.getResult();
                                    if (handler == null) return;
                                    Class<?> a0Class = handler.getClass();
                                    if (sHookedHaA0Classes.add(a0Class.getName())) {
                                        installHaEndpointA0HandlerHook(a0Class, bleMgrClass, cl);
                                    }
                                }
                            });
                            hookedLookups++;
                            logInfo("[HABridge] Hooked dynamic Endpoint Manager lookup " + key + "(int) -> " + baseEndpointClass.getName());
                        }
                    }
                }
                cur = cur.getSuperclass();
            }

            if (hookedLookups == 0) {
                logError("[HABridge] No Endpoint Manager (int -> " + baseEndpointClass.getName() + ") lookup method found on " + bleMgrClass.getName(), null);
            }
        } catch (Throwable t) {
            logError("[HABridge] hookHomeAssistantEndpointA0 failed", t);
        }
    }

    private static void installHaEndpointA0HandlerHook(final Class<?> a0Class, final Class<?> bleMgrClass, final ClassLoader cl) {
        try {
            Class<?> xpClass = resolveTargetClass(cl, sAutoTargets != null ? sAutoTargets.bleDevicePacketClass : null, "xp");
            String autoRxMethod = (sAutoTargets != null && sAutoTargets.endpointA0ReceiveMethod != null)
                    ? sAutoTargets.endpointA0ReceiveMethod : "f";
            Method receiveMethod = null;

            // 1. Prefer exact declared method f(xpClass, int, byte[]) on a0Class
            if (xpClass != null) {
                try {
                    receiveMethod = a0Class.getDeclaredMethod(autoRxMethod, xpClass, int.class, byte[].class);
                } catch (NoSuchMethodException ignored) {
                }
            }
            // 2. Fallback: scan a0Class (then superclasses) for any method matching (?, int, byte[])
            if (receiveMethod == null) {
                Class<?> cur = a0Class;
                while (cur != null && cur != Object.class && receiveMethod == null) {
                    for (Method m : cur.getDeclaredMethods()) {
                        Class<?>[] pts = m.getParameterTypes();
                        if (pts.length == 3 && !pts[0].isPrimitive() && pts[1] == int.class && pts[2] == byte[].class) {
                            receiveMethod = m;
                            if ("f".equals(m.getName())) break;
                        }
                    }
                    cur = cur.getSuperclass();
                }
            }

            if (receiveMethod == null) {
                logError("[HABridge] Could not find packet receive method (?, int, byte[]) on Endpoint 0xA0 class " + a0Class.getName(), null);
                return;
            }

            Class<?>[] pts = receiveMethod.getParameterTypes();
            HookBridge.findAndHookMethod(receiveMethod.getDeclaringClass(), receiveMethod.getName(),
                    pts[0], pts[1], pts[2], new HookBridge.MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!isHaBridgeEnabled(cl)) return;
                            if (param.args == null || param.args.length < 3) return;
                            // NOTE: In Lbx.f(Lxp, int, byte[]), param.args[1] is the BLE transport packet sequence number
                            // (Ler.q = 0, 1, 2, ...), NOT the endpoint ID 0xA0! a0Class IS already the dedicated Endpoint 0xA0 handler.
                            int seq = (param.args[1] instanceof Integer) ? (Integer) param.args[1] : -1;
                            byte[] data = (param.args[2] instanceof byte[]) ? (byte[]) param.args[2] : null;
                            if (data == null || data.length < 12) return;
                            if (data[0] != 1 || data[1] != 1) return;

                            long appId = readUint32LE(data, 8);
                            int pktType = data[2] & 0xFF;
                            logInfo("[HABridge] RX 0xA0 packet: seq=" + seq + ", pktType=" + pktType
                                    + ", appId=" + appId + ", len=" + data.length);
                            if (appId != HA_LIGHTS_APP_ID) return;

                            // Consume packet so Notify's built-in 0xA0 handler doesn't reject our custom AppID
                            param.setResult(null);

                            final Object bleMgr = extractBleManagerFromEndpointHandler(param.thisObject, bleMgrClass);
                            if (bleMgr == null) {
                                logError("[HABridge] BLEManager instance not found on " + param.thisObject.getClass().getName(), null);
                                return;
                            }

                            if (pktType == 1) {
                                // Handshake / Connect
                                final byte[] reply = Arrays.copyOf(data, data.length);
                                if (reply.length > 0) reply[reply.length - 1] = 0;
                                if (reply.length > 7) {
                                    reply[6] = (byte) 0xE2;
                                    reply[7] = 3;
                                }
                                logInfo("[HABridge] Watch AppID=" + appId + " handshake (len=" + data.length + ") -> replying ACK on 0xA0");
                                sHaExecutor.execute(() -> sendEndpointA0Raw(cl, bleMgr, reply));
                            } else if (pktType == 2) {
                                logInfo("[HABridge] Watch AppID=" + appId + " disconnected");
                            } else if (pktType == 4) {
                                if (data.length <= 0x52) {
                                    logInfo("[HABridge] Watch AppID=" + appId + " empty RPC packet (len=" + data.length + ")");
                                    return;
                                }
                                final byte[] reqCopy = Arrays.copyOf(data, data.length);
                                sHaExecutor.execute(() -> handleHaWatchRequest(cl, bleMgr, reqCopy));
                            } else {
                                logInfo("[HABridge] Watch AppID=" + appId + " unhandled pktType=" + pktType + " (len=" + data.length + ")");
                            }
                        }
                    });
            logInfo("[HABridge] Installed Endpoint 0xA0 hook on " + receiveMethod.getDeclaringClass().getName()
                    + "." + receiveMethod.getName() + "(" + pts[0].getSimpleName() + ", int, byte[])");
        } catch (Throwable t) {
            logError("[HABridge] installHaEndpointA0HandlerHook failed for " + a0Class.getName(), t);
        }
    }

    private static Object extractBleManagerFromEndpointHandler(Object handlerObj, Class<?> bleMgrClass) {
        if (handlerObj == null) return null;
        if (bleMgrClass != null) {
            Class<?> cur = handlerObj.getClass();
            while (cur != null && cur != Object.class) {
                for (Field f : cur.getDeclaredFields()) {
                    if (bleMgrClass.isAssignableFrom(f.getType())) {
                        try {
                            f.setAccessible(true);
                            Object val = f.get(handlerObj);
                            if (val != null) return val;
                        } catch (Throwable ignored) {
                        }
                    }
                }
                cur = cur.getSuperclass();
            }
        }
        try {
            return HookBridge.getObjectField(handlerObj, "b");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void handleHaWatchRequest(ClassLoader cl, Object bleMgr, byte[] reqData) {
        try {
            int jsonEnd = reqData.length;
            while (jsonEnd > 0x52 && (reqData[jsonEnd - 1] == 0 || reqData[jsonEnd - 1] == ' '
                    || reqData[jsonEnd - 1] == '\r' || reqData[jsonEnd - 1] == '\n')) {
                jsonEnd--;
            }
            String reqJsonStr = new String(reqData, 0x52, Math.max(0, jsonEnd - 0x52), StandardCharsets.UTF_8).trim();
            logInfo("[HABridge] RX Watch RPC: " + reqJsonStr);

            JSONObject reqObj = new JSONObject(reqJsonStr);
            String method = reqObj.optString("method", "");
            JSONObject params = reqObj.optJSONObject("params");

            if ((sHaUrl == null || sHaUrl.isEmpty()) || (sHaToken == null || sHaToken.isEmpty())) {
                loadModuleConfigFromPrefs(sAppContext, cl);
            }

            String baseUrl = sHaUrl != null ? sHaUrl.trim() : "";
            while (baseUrl.endsWith("/")) {
                baseUrl = baseUrl.substring(0, baseUrl.length() - 1).trim();
            }
            String token = sHaToken != null ? sHaToken.trim() : "";
            String filterRaw = sHaFilter != null ? sHaFilter.trim() : "";

            JSONObject resultObj = new JSONObject();
            if (baseUrl.isEmpty() || token.isEmpty()) {
                resultObj.put("ok", false);
                resultObj.put("err", "請先在手機設定 HA 網址與 Token");
                sendEndpointA0JsonRpcReply(cl, bleMgr, reqData, resultObj);
                return;
            }

            if ("HA_GET_LIGHTS".equals(method)) {
                String[] resp = httpRequestHa("GET", baseUrl + "/api/states", token, null);
                int code = Integer.parseInt(resp[0]);
                if (code != 200) {
                    resultObj.put("ok", false);
                    resultObj.put("err", code == 401 ? "HA Token 無效 (401)" : ("HA 錯誤 HTTP " + code));
                } else {
                    org.json.JSONArray states = new org.json.JSONArray(resp[1]);
                    String[] filters = filterRaw.isEmpty() ? new String[0] : filterRaw.split(",");
                    List<JSONObject> onLights = new ArrayList<>();
                    List<JSONObject> offLights = new ArrayList<>();

                    for (int i = 0; i < states.length(); i++) {
                        JSONObject st = states.optJSONObject(i);
                        if (st == null) continue;
                        String eid = st.optString("entity_id", "");
                        if (!eid.startsWith("light.")) continue;
                        String stateStr = st.optString("state", "");
                        if ("unavailable".equalsIgnoreCase(stateStr)) continue;

                        JSONObject attrs = st.optJSONObject("attributes");
                        String fname = (attrs != null) ? attrs.optString("friendly_name", eid) : eid;
                        if (fname == null || fname.trim().isEmpty()) fname = eid;

                        if (filters.length > 0) {
                            boolean hit = false;
                            String eidLow = eid.toLowerCase(Locale.ROOT);
                            String fnLow = fname.toLowerCase(Locale.ROOT);
                            for (String f : filters) {
                                String kw = f.trim().toLowerCase(Locale.ROOT);
                                if (!kw.isEmpty() && (eidLow.contains(kw) || fnLow.contains(kw))) {
                                    hit = true;
                                    break;
                                }
                            }
                            if (!hit) continue;
                        }

                        boolean isOn = "on".equalsIgnoreCase(stateStr);
                        JSONObject item = new JSONObject();
                        item.put("id", eid);
                        item.put("n", fname.length() > 20 ? fname.substring(0, 20) : fname);
                        item.put("on", isOn);
                        if (isOn) {
                            onLights.add(item);
                        } else {
                            offLights.add(item);
                        }
                    }

                    org.json.JSONArray lightsArr = new org.json.JSONArray();
                    int limit = 24;
                    for (JSONObject item : onLights) {
                        if (lightsArr.length() >= limit) break;
                        lightsArr.put(item);
                    }
                    for (JSONObject item : offLights) {
                        if (lightsArr.length() >= limit) break;
                        lightsArr.put(item);
                    }

                    resultObj.put("ok", true);
                    resultObj.put("lights", lightsArr);
                    logInfo("[HABridge] HA_GET_LIGHTS returned " + lightsArr.length() + " lights");
                }
            } else if ("HA_TOGGLE_LIGHT".equals(method)) {
                String entityId = params != null ? params.optString("entity_id", "").trim() : "";
                if (!entityId.startsWith("light.")) {
                    resultObj.put("ok", false);
                    resultObj.put("err", "無效的電燈 entity_id");
                } else {
                    boolean hasTarget = params != null && params.has("target_on");
                    boolean targetOn = params != null && params.optBoolean("target_on", true);
                    String service = hasTarget ? (targetOn ? "turn_on" : "turn_off") : "toggle";

                    JSONObject bodyObj = new JSONObject();
                    bodyObj.put("entity_id", entityId);
                    String[] resp = httpRequestHa("POST", baseUrl + "/api/services/light/" + service, token, bodyObj.toString());
                    int code = Integer.parseInt(resp[0]);
                    if (code >= 200 && code < 300) {
                        boolean finalOn = targetOn;
                        try {
                            org.json.JSONArray changed = new org.json.JSONArray(resp[1]);
                            for (int i = 0; i < changed.length(); i++) {
                                JSONObject c = changed.optJSONObject(i);
                                if (c != null && entityId.equals(c.optString("entity_id"))) {
                                    finalOn = "on".equalsIgnoreCase(c.optString("state", ""));
                                    break;
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                        resultObj.put("ok", true);
                        resultObj.put("id", entityId);
                        resultObj.put("on", finalOn);
                        logInfo("[HABridge] HA_TOGGLE_LIGHT " + entityId + " (" + service + ") -> on=" + finalOn);
                    } else {
                        resultObj.put("ok", false);
                        resultObj.put("err", code == 401 ? "HA Token 無效 (401)" : ("切換失敗 HTTP " + code));
                    }
                }
            } else {
                resultObj.put("ok", false);
                resultObj.put("err", "未知指令: " + method);
            }

            sendEndpointA0JsonRpcReply(cl, bleMgr, reqData, resultObj);
        } catch (Throwable t) {
            logError("[HABridge] handleHaWatchRequest failed", t);
            try {
                JSONObject errObj = new JSONObject();
                errObj.put("ok", false);
                errObj.put("err", "無法連線 HA (" + t.getClass().getSimpleName() + ")");
                sendEndpointA0JsonRpcReply(cl, bleMgr, reqData, errObj);
            } catch (Throwable ignored) {
            }
        }
    }

    private static String[] httpRequestHa(String httpMethod, String urlStr, String token, String jsonBody) throws Exception {
        java.net.HttpURLConnection conn = null;
        try {
            java.net.URL url = new java.net.URL(urlStr);
            conn = (java.net.HttpURLConnection) url.openConnection();
            conn.setRequestMethod(httpMethod);
            conn.setConnectTimeout(4500);
            conn.setReadTimeout(6500);
            conn.setRequestProperty("Authorization", "Bearer " + token);
            conn.setRequestProperty("Accept", "application/json");
            if (jsonBody != null) {
                byte[] outBytes = jsonBody.getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                conn.setFixedLengthStreamingMode(outBytes.length);
                try (java.io.OutputStream os = conn.getOutputStream()) {
                    os.write(outBytes);
                }
            }
            int code = conn.getResponseCode();
            java.io.InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (is != null) {
                try (java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(is, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        sb.append(line);
                    }
                }
            }
            return new String[]{String.valueOf(code), sb.toString()};
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void sendEndpointA0JsonRpcReply(ClassLoader cl, Object bleMgr, byte[] reqData, JSONObject resultObj) {
        try {
            JSONObject envelope = new JSONObject();
            envelope.put("jsonrpc", "hmrpcv1");
            envelope.put("result", resultObj);
            byte[] payloadBytes = envelope.toString().getBytes(StandardCharsets.UTF_8);

            byte[] header = Arrays.copyOfRange(reqData, 0, 0x52);
            writeUint32LE(header, 0x20, payloadBytes.length);
            writeUint32LE(header, 0x24, payloadBytes.length);
            header[0x28] = 2; // TYPE_RESPONSE
            writeUint32LE(header, 0x2A, System.currentTimeMillis() % 10000000L);

            byte[] packet = new byte[header.length + payloadBytes.length];
            System.arraycopy(header, 0, packet, 0, header.length);
            System.arraycopy(payloadBytes, 0, packet, header.length, payloadBytes.length);

            sendEndpointA0Raw(cl, bleMgr, packet);
        } catch (Throwable t) {
            logError("[HABridge] sendEndpointA0JsonRpcReply failed", t);
        }
    }

    private static void sendEndpointA0Raw(ClassLoader cl, Object bleMgr, byte[] packet) {
        try {
            Method m = sHaSendRawMethod;
            boolean is5Args = sHaSendRawIs5Args;

            if (m == null) {
                Class<?> bleMgrClass = bleMgr.getClass();
                String autoSender = (sAutoTargets != null) ? sAutoTargets.bleRawSenderClass : null;
                String auto5Arg = (sAutoTargets != null && sAutoTargets.bleRawSenderMethod != null) ? sAutoTargets.bleRawSenderMethod : "g";
                String auto3Arg = (sAutoTargets != null && sAutoTargets.bleRawSender3ArgMethod != null) ? sAutoTargets.bleRawSender3ArgMethod : "l";
                String[] candidates = new String[]{autoSender, "ac2", "gc2", "fc2", "cc2", "bc2", "dc2", "ec2", "hc2"};
                for (String name : candidates) {
                    if (name == null || name.isEmpty()) continue;
                    Class<?> c = findClassSafe(cl, name);
                    if (c == null) continue;
                    // Check static g(BLEManager, int, <callback/bytes>, byte[], boolean)
                    for (Method dm : c.getDeclaredMethods()) {
                        if (!java.lang.reflect.Modifier.isStatic(dm.getModifiers())) continue;
                        Class<?>[] pts = dm.getParameterTypes();
                        if ((auto5Arg.equals(dm.getName()) || "g".equals(dm.getName())) && pts.length == 5
                                && pts[0].isAssignableFrom(bleMgrClass)
                                && pts[1] == int.class
                                && !pts[2].isPrimitive()
                                && pts[3] == byte[].class
                                && pts[4] == boolean.class) {
                            dm.setAccessible(true);
                            m = dm;
                            is5Args = true;
                            break;
                        }
                    }
                    if (m != null) break;
                    // Fallback: check static l(BLEManager, int, byte[])
                    for (Method dm : c.getDeclaredMethods()) {
                        if (!java.lang.reflect.Modifier.isStatic(dm.getModifiers())) continue;
                        Class<?>[] pts = dm.getParameterTypes();
                        if ((auto3Arg.equals(dm.getName()) || "l".equals(dm.getName())) && pts.length == 3
                                && pts[0].isAssignableFrom(bleMgrClass)
                                && pts[1] == int.class
                                && pts[2] == byte[].class) {
                            dm.setAccessible(true);
                            m = dm;
                            is5Args = false;
                            break;
                        }
                    }
                    if (m != null) break;
                }
                if (m != null) {
                    sHaSendRawMethod = m;
                    sHaSendRawIs5Args = is5Args;
                    logInfo("[HABridge] Resolved Endpoint 0xA0 sender: " + m.getDeclaringClass().getName()
                            + "." + m.getName() + " (" + (is5Args ? "5-arg" : "3-arg") + ")");
                }
            }

            if (m == null) {
                logError("[HABridge] Cannot send Endpoint 0xA0 packet: raw sender method not found", null);
                return;
            }
            if (is5Args) {
                m.invoke(null, bleMgr, 0xA0, null, packet, false);
            } else {
                m.invoke(null, bleMgr, 0xA0, packet);
            }
            logInfo("[HABridge] TX Endpoint 0xA0 packet (" + packet.length + " bytes)");
        } catch (Throwable t) {
            logError("[HABridge] sendEndpointA0Raw failed", t);
        }
    }

    private static long readUint32LE(byte[] buf, int offset) {
        return ((buf[offset] & 0xFFL))
                | ((buf[offset + 1] & 0xFFL) << 8)
                | ((buf[offset + 2] & 0xFFL) << 16)
                | ((buf[offset + 3] & 0xFFL) << 24);
    }

    private static void writeUint32LE(byte[] buf, int offset, long val) {
        buf[offset] = (byte) (val & 0xFF);
        buf[offset + 1] = (byte) ((val >>> 8) & 0xFF);
        buf[offset + 2] = (byte) ((val >>> 16) & 0xFF);
        buf[offset + 3] = (byte) ((val >>> 24) & 0xFF);
    }

    // =========================================================================
    // 15. Official Zepp DfuV5 Safe Watch Mini-Program Installer
    //     GATT Service 00001530 / CPT 00001531 / PKT 00001532
    //     Opcodes: 0xD0 -> 0xD1 -> 0xD2 (FIRMWARE_LITE_APP = 0xA0) -> 0xD3 0x01
    //              -> data chunks + 0xD4 ACK -> 0xD5 CRC32 verify -> 0xD6 install
    // =========================================================================
    private static final java.util.UUID UUID_DFU_SVC = java.util.UUID.fromString("00001530-0000-3512-2118-0009af100700");
    private static final java.util.UUID UUID_DFU_CPT = java.util.UUID.fromString("00001531-0000-3512-2118-0009af100700");
    private static final java.util.UUID UUID_DFU_PKT = java.util.UUID.fromString("00001532-0000-3512-2118-0009af100700");
    private static final java.util.UUID UUID_GATT_CCCD = java.util.UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    private static final byte DFU_TYPE_FIRMWARE_LITE_APP = (byte) 0xA0; // Official Zepp.apk Ligk.v

    private static volatile boolean sZpkInstallActive = false;
    private static final java.util.concurrent.LinkedBlockingQueue<byte[]> sZpkDfuNotifyQueue =
            new java.util.concurrent.LinkedBlockingQueue<>();
    private static volatile CountDownLatch sZpkWriteLatch = null;
    private static volatile int sZpkLastWriteStatus = -1;
    private static volatile int sZpkLastWriteRc = -1;
    private static volatile boolean sZpkLastWriteLatchHit = false;
    private static volatile CountDownLatch sZpkDescLatch = null;
    private static volatile int sZpkLastDescStatus = -1;
    private static final Set<String> sHookedGattCallbackClasses = Collections.synchronizedSet(new HashSet<>());

    private void hookZeppDfuV5AppInstaller(final ClassLoader cl) {
        try {
            // 1. Hook all BluetoothGattCallback subclasses discovered by NotifyAutoResolver (e.g. Lfs, Lvt$a)
            if (sAutoTargets != null && !sAutoTargets.gattCallbackClasses.isEmpty()) {
                for (String cbName : sAutoTargets.gattCallbackClasses) {
                    Class<?> cbClass = HookBridge.findClassIfExists(cbName, cl);
                    if (cbClass != null && android.bluetooth.BluetoothGattCallback.class.isAssignableFrom(cbClass)) {
                        installDfuGattCallbackHooks(cbClass);
                    }
                }
            }
            // 2. Also probe known fallback name "fs" if it extends BluetoothGattCallback
            Class<?> fsCand = HookBridge.findClassIfExists("fs", cl);
            if (fsCand != null && android.bluetooth.BluetoothGattCallback.class.isAssignableFrom(fsCand)) {
                installDfuGattCallbackHooks(fsCand);
            }
            // 3. Also scan BLEManager fields (in case a future version stores callback directly)
            Class<?> bleMgrClass = findClassSafe(cl, "com.mc.miband1.bluetooth.BLEManager", "com.mc.miband1.ble.BLEManager");
            if (bleMgrClass != null) {
                Class<?> cur = bleMgrClass;
                while (cur != null && cur != Object.class) {
                    for (Field f : cur.getDeclaredFields()) {
                        Class<?> ft = f.getType();
                        if (android.bluetooth.BluetoothGattCallback.class.isAssignableFrom(ft)
                                && ft != android.bluetooth.BluetoothGattCallback.class) {
                            installDfuGattCallbackHooks(ft);
                        }
                    }
                    cur = cur.getSuperclass();
                }
            }
        } catch (Throwable t) {
            logError("[ZeppDfuV5] hookZeppDfuV5AppInstaller failed", t);
        }
    }

    private static void installDfuGattCallbackHooks(Class<?> cbClass) {
        if (cbClass == null || !sHookedGattCallbackClasses.add(cbClass.getName())) return;
        try {
            // 1. onCharacteristicChanged (API 33+ 3-arg if declared)
            if (hasMethod(cbClass, "onCharacteristicChanged",
                    android.bluetooth.BluetoothGatt.class,
                    android.bluetooth.BluetoothGattCharacteristic.class,
                    byte[].class)) {
                HookBridge.findAndHookMethod(cbClass, "onCharacteristicChanged",
                        android.bluetooth.BluetoothGatt.class,
                        android.bluetooth.BluetoothGattCharacteristic.class,
                        byte[].class, new HookBridge.MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (!sZpkInstallActive) return;
                                android.bluetooth.BluetoothGattCharacteristic ch =
                                        (android.bluetooth.BluetoothGattCharacteristic) param.args[1];
                                byte[] val = (byte[]) param.args[2];
                                if (ch != null && UUID_DFU_CPT.equals(ch.getUuid()) && val != null) {
                                    sZpkDfuNotifyQueue.offer(Arrays.copyOf(val, val.length));
                                    param.setResult(null);
                                }
                            }
                        });
            }
            // 2. onCharacteristicChanged (2-arg legacy / bridged on API 33+)
            if (hasMethod(cbClass, "onCharacteristicChanged",
                    android.bluetooth.BluetoothGatt.class,
                    android.bluetooth.BluetoothGattCharacteristic.class)) {
                HookBridge.findAndHookMethod(cbClass, "onCharacteristicChanged",
                        android.bluetooth.BluetoothGatt.class,
                        android.bluetooth.BluetoothGattCharacteristic.class, new HookBridge.MethodHook() {
                            @Override
                            @SuppressWarnings("deprecation")
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (!sZpkInstallActive) return;
                                android.bluetooth.BluetoothGattCharacteristic ch =
                                        (android.bluetooth.BluetoothGattCharacteristic) param.args[1];
                                if (ch != null && UUID_DFU_CPT.equals(ch.getUuid())) {
                                    byte[] val = ch.getValue();
                                    if (val != null) {
                                        sZpkDfuNotifyQueue.offer(Arrays.copyOf(val, val.length));
                                    }
                                    param.setResult(null);
                                }
                            }
                        });
            }
            // 3. onCharacteristicWrite
            if (hasMethod(cbClass, "onCharacteristicWrite",
                    android.bluetooth.BluetoothGatt.class,
                    android.bluetooth.BluetoothGattCharacteristic.class,
                    int.class)) {
                HookBridge.findAndHookMethod(cbClass, "onCharacteristicWrite",
                        android.bluetooth.BluetoothGatt.class,
                        android.bluetooth.BluetoothGattCharacteristic.class,
                        int.class, new HookBridge.MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (!sZpkInstallActive) return;
                                android.bluetooth.BluetoothGattCharacteristic ch =
                                        (android.bluetooth.BluetoothGattCharacteristic) param.args[1];
                                if (ch != null && (UUID_DFU_CPT.equals(ch.getUuid()) || UUID_DFU_PKT.equals(ch.getUuid()))) {
                                    sZpkLastWriteStatus = (Integer) param.args[2];
                                    CountDownLatch l = sZpkWriteLatch;
                                    if (l != null) l.countDown();
                                    param.setResult(null);
                                }
                            }
                        });
            }
            // 4. onDescriptorWrite
            if (hasMethod(cbClass, "onDescriptorWrite",
                    android.bluetooth.BluetoothGatt.class,
                    android.bluetooth.BluetoothGattDescriptor.class,
                    int.class)) {
                HookBridge.findAndHookMethod(cbClass, "onDescriptorWrite",
                        android.bluetooth.BluetoothGatt.class,
                        android.bluetooth.BluetoothGattDescriptor.class,
                        int.class, new HookBridge.MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (!sZpkInstallActive) return;
                                android.bluetooth.BluetoothGattDescriptor desc =
                                        (android.bluetooth.BluetoothGattDescriptor) param.args[1];
                                if (desc != null && desc.getCharacteristic() != null
                                        && UUID_DFU_CPT.equals(desc.getCharacteristic().getUuid())) {
                                    sZpkLastDescStatus = (Integer) param.args[2];
                                    CountDownLatch l = sZpkDescLatch;
                                    if (l != null) l.countDown();
                                    param.setResult(null);
                                }
                            }
                        });
            }
            logInfo("[ZeppDfuV5] Hooked BluetoothGattCallback for safe DfuV5 install: " + cbClass.getName());
        } catch (Throwable t) {
            logError("[ZeppDfuV5] installDfuGattCallbackHooks failed for " + cbClass.getName(), t);
        }
    }

    private static void broadcastZpkProgress(Context ctx, String msg, boolean done, boolean success) {
        if (ctx == null) ctx = sAppContext;
        if (ctx == null) return;
        try {
            Intent i = new Intent(MainActivity.ACTION_ZPK_INSTALL_PROGRESS);
            i.setPackage("com.amazfit.balance2fix");
            i.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            i.putExtra("msg", msg);
            i.putExtra("done", done);
            i.putExtra("success", success);
            BridgeIpc.sendReport(ctx, i);
        } catch (Throwable ignored) {
        }
    }

    private static void runOfficialZeppDfuV5ZpkInstall(Context ctx, ClassLoader cl, byte[] deviceZipBytes, String appLabel) {
        String label = (appLabel != null && !appLabel.isEmpty()) ? appLabel : "ZeppOS 小程式";
        if (!TRANSFERS.beginInstall()) {
            broadcastZpkProgress(ctx, "⚠️ 已有其他藍牙傳輸正在進行中，請稍候完成再試。", true, false);
            return;
        }

        try {
            installDeviceZip(ctx, cl, deviceZipBytes, label);
        } catch (Throwable t) {
            logError("[ZeppDfuV5] Installation failed", t);
            broadcastZpkProgress(ctx, "小程式安裝失敗，請確認藍牙連線", true, false);
        } finally {
            TRANSFERS.finishInstall();
        }
    }

    private static void installDeviceZip(Context ctx, ClassLoader cl, byte[] deviceZipBytes, String label) {
        // Triple Safety Check #1 (service-side re-validation before touching BLE!)
        if (deviceZipBytes == null || deviceZipBytes.length < 512 || deviceZipBytes.length > 450 * 1024
                || deviceZipBytes[0] != 0x50 || deviceZipBytes[1] != 0x4B
                || deviceZipBytes[2] != 0x03 || deviceZipBytes[3] != 0x04) {
            broadcastZpkProgress(ctx, "❌ 服務端安全驗證失敗：無效的 device.zip 資料。", true, false);
            return;
        }
        try {
            boolean hasAppJson = false;
            boolean hasAppBin = false;
            String appJsonText = null;
            try (java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(deviceZipBytes))) {
                java.util.zip.ZipEntry ze;
                while ((ze = zis.getNextEntry()) != null) {
                    String n = ze.getName();
                    String low = n.toLowerCase(Locale.ROOT);
                    if (low.startsWith("meta/") || low.endsWith(".fw") || low.contains("firmware.bin") || low.contains("bootloader")) {
                        broadcastZpkProgress(ctx, "🛡️ 服務端安全封鎖：拒絕系統韌體檔案 (" + n + ")！", true, false);
                        return;
                    }
                    if ("app.json".equals(n)) {
                        hasAppJson = true;
                        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                        byte[] tmp = new byte[4096];
                        int r;
                        while ((r = zis.read(tmp)) != -1) {
                            if (baos.size() + r > 128 * 1024) throw new java.io.IOException("app.json too large");
                            baos.write(tmp, 0, r);
                        }
                        appJsonText = new String(baos.toByteArray(), StandardCharsets.UTF_8);
                    } else if ("app.bin".equals(n)) {
                        hasAppBin = true;
                    }
                }
            }
            if (!hasAppJson || !hasAppBin || appJsonText == null) {
                broadcastZpkProgress(ctx, "❌ 服務端驗證失敗：缺少 app.json 或 app.bin。", true, false);
                return;
            }
            JSONObject appNode = new JSONObject(appJsonText).optJSONObject("app");
            if (appNode == null || !"app".equalsIgnoreCase(appNode.optString("appType", "")) || appNode.optInt("appId", 0) <= 0) {
                broadcastZpkProgress(ctx, "❌ 服務端驗證失敗：僅允許標準小程式 (appType=app)。", true, false);
                return;
            }
        } catch (Throwable t) {
            broadcastZpkProgress(ctx, "❌ 服務端安全驗證例外：" + t.getMessage(), true, false);
            return;
        }

        Object bleMgr = getBleManagerInstance(cl);
        if (bleMgr == null) {
            broadcastZpkProgress(ctx, "❌ 找不到 Notify BLEManager（請先確認 Notify 已連線手錶）。", true, false);
            return;
        }
        // Ensure the live GATT callback subclass is hooked even if initialized lazily
        try {
            Class<?> cur = bleMgr.getClass();
            while (cur != null && cur != Object.class) {
                for (Field f : cur.getDeclaredFields()) {
                    if (android.bluetooth.BluetoothGattCallback.class.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        Object cbObj = f.get(bleMgr);
                        if (cbObj != null) installDfuGattCallbackHooks(cbObj.getClass());
                    }
                }
                cur = cur.getSuperclass();
            }
        } catch (Throwable ignored) {
        }

        android.bluetooth.BluetoothGatt gatt = getBluetoothGattFromBleManager(bleMgr);
        if (gatt == null) {
            broadcastZpkProgress(ctx, "❌ 手錶尚未建立藍牙 GATT 連線，請確認 Notify 已連線 Balance 2。", true, false);
            return;
        }
        // Runtime belt-and-suspenders: also inspect BluetoothGatt.mCallback directly!
        try {
            Class<?> cur = gatt.getClass();
            while (cur != null && cur != Object.class) {
                for (Field f : cur.getDeclaredFields()) {
                    if (android.bluetooth.BluetoothGattCallback.class.isAssignableFrom(f.getType())) {
                        f.setAccessible(true);
                        Object cbObj = f.get(gatt);
                        if (cbObj != null) {
                            installDfuGattCallbackHooks(cbObj.getClass());
                        }
                    }
                }
                cur = cur.getSuperclass();
            }
        } catch (Throwable ignored) {
        }
        logInfo("[ZeppDfuV5] Active hooked BluetoothGattCallback classes: " + sHookedGattCallbackClasses);

        android.bluetooth.BluetoothGattService dfuSvc = gatt.getService(UUID_DFU_SVC);
        if (dfuSvc == null) {
            broadcastZpkProgress(ctx, "❌ 手錶未暴露 DFU 服務 (0x1530)，請重新連線手錶後再試。", true, false);
            return;
        }
        android.bluetooth.BluetoothGattCharacteristic cpt = dfuSvc.getCharacteristic(UUID_DFU_CPT);
        android.bluetooth.BluetoothGattCharacteristic pkt = dfuSvc.getCharacteristic(UUID_DFU_PKT);
        if (cpt == null || pkt == null) {
            broadcastZpkProgress(ctx, "❌ 找不到 DFU 特徵 (0x1531 / 0x1532)。", true, false);
            return;
        }

        // Compute standard IEEE CRC32 of device.zip
        java.util.zip.CRC32 crc32 = new java.util.zip.CRC32();
        crc32.update(deviceZipBytes);
        long totalCrc = crc32.getValue() & 0xFFFFFFFFL;
        int totalSize = deviceZipBytes.length;

        sZpkInstallActive = true;
        sZpkDfuNotifyQueue.clear();

        try {
            // Boost BLE connection priority for fast & stable transfer
            try {
                gatt.requestConnectionPriority(android.bluetooth.BluetoothGatt.CONNECTION_PRIORITY_HIGH);
            } catch (Throwable ignored) {
            }

            // Read negotiated MTU safely (v24.1.2: g.v; v24.1.1: g.w)
            int negotiatedMtu = getNegotiatedBleMtu(bleMgr, 23);
            int blePacketSize = Math.max(20, Math.min(negotiatedMtu - 3, 240));
            logInfo("[ZeppDfuV5] START install '" + label + "': size=" + totalSize
                    + ", crc32=0x" + Long.toHexString(totalCrc) + ", mtu=" + negotiatedMtu + ", pktSize=" + blePacketSize);

            // Step 0: Enable notifications on 0x1531 (cpt)
            broadcastZpkProgress(ctx, "⏳ [1/6] 開啟官方 DfuV5 控制通道 (0x1531)...", false, true);
            gatt.setCharacteristicNotification(cpt, true);
            android.bluetooth.BluetoothGattDescriptor cccd = cpt.getDescriptor(UUID_GATT_CCCD);
            if (cccd != null) {
                writeGattDescriptorSync(gatt, cccd, android.bluetooth.BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            }
            Thread.sleep(150L);
            sZpkDfuNotifyQueue.clear();

            int cptWriteType = ((cpt.getProperties() & android.bluetooth.BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0)
                    ? android.bluetooth.BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                    : android.bluetooth.BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
            int pktWriteType = ((pkt.getProperties() & android.bluetooth.BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0)
                    ? android.bluetooth.BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                    : android.bluetooth.BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;

            // Step 1: 0xD0 Query Protocol
            broadcastZpkProgress(ctx, "⏳ [2/6] 查詢手錶 DfuV5 協定 (0xD0)...", false, true);
            if (!writeGattCharSync(gatt, cpt, new byte[]{(byte) 0xD0}, cptWriteType)) {
                broadcastZpkProgress(ctx, "❌ 寫入 0xD0 失敗 (rc=" + sZpkLastWriteRc
                        + ", cbHit=" + sZpkLastWriteLatchHit
                        + ", status=" + sZpkLastWriteStatus
                        + ", props=0x" + Integer.toHexString(cpt.getProperties())
                        + ", cbs=" + sHookedGattCallbackClasses.size() + ")，已安全中止。", true, false);
                return;
            }
            byte[] respD0 = waitForDfuResponse((byte) 0xD0, 5000L);
            if (respD0 == null || respD0.length < 3 || respD0[2] != 0x01) {
                broadcastZpkProgress(ctx, "❌ 手錶 0xD0 回應異常 (" + (respD0 != null ? bytesToHex(respD0) : "逾時") + ")，已安全中止。", true, false);
                return;
            }
            int watchChunkSize = 2048;
            if (respD0.length >= 6) {
                int rawChunk = (respD0[4] & 0xFF) | ((respD0[5] & 0xFF) << 8);
                if (rawChunk >= 256 && rawChunk <= 16384) watchChunkSize = rawChunk;
            }
            logInfo("[ZeppDfuV5] 0xD0 OK: " + bytesToHex(respD0) + ", watchChunkSize=" + watchChunkSize);

            // Step 2: 0xD1 Query Status
            if (writeGattCharSync(gatt, cpt, new byte[]{(byte) 0xD1}, cptWriteType)) {
                byte[] respD1 = waitForDfuResponse((byte) 0xD1, 3000L);
                logInfo("[ZeppDfuV5] 0xD1 resp: " + (respD1 != null ? bytesToHex(respD1) : "timeout"));
            }

            // Step 3: 0xD2 Prepare Transfer (Official Zepp FIRMWARE_LITE_APP = 0xA0)
            broadcastZpkProgress(ctx, "⏳ [3/6] 申請手錶小程式沙盒分區 (0xD2, type=0xA0)...", false, true);
            byte[] pktD2 = new byte[13];
            pktD2[0] = (byte) 0xD2;
            pktD2[1] = DFU_TYPE_FIRMWARE_LITE_APP; // 0xA0 = FIRMWARE_LITE_APP (NEVER system firmware!)
            writeUint32LE(pktD2, 2, totalSize);
            writeUint32LE(pktD2, 6, totalCrc);
            pktD2[10] = (byte) (watchChunkSize & 0xFF);
            pktD2[11] = (byte) ((watchChunkSize >>> 8) & 0xFF);
            pktD2[12] = 0x00;

            if (!writeGattCharSync(gatt, cpt, pktD2, cptWriteType)) {
                broadcastZpkProgress(ctx, "❌ 寫入 0xD2 失敗，已安全中止。", true, false);
                return;
            }
            byte[] respD2 = waitForDfuResponse((byte) 0xD2, 5000L);
            if (respD2 == null || respD2.length < 3 || respD2[2] != 0x01) {
                broadcastZpkProgress(ctx, "❌ 手錶 0xD2 拒絕小程式預備 (" + (respD2 != null ? bytesToHex(respD2) : "逾時") + ")，手錶未受任何影響。", true, false);
                return;
            }
            logInfo("[ZeppDfuV5] 0xD2 OK: " + bytesToHex(respD2));

            // Step 4: 0xD3 Start Fresh Transfer ([0xD3, 0x01])
            broadcastZpkProgress(ctx, "⏳ [4/6] 啟動資料傳輸 (0xD3)...", false, true);
            if (!writeGattCharSync(gatt, cpt, new byte[]{(byte) 0xD3, 0x01}, cptWriteType)) {
                broadcastZpkProgress(ctx, "❌ 寫入 0xD3 失敗，已安全中止。", true, false);
                return;
            }
            byte[] respD3 = waitForDfuResponse((byte) 0xD3, 5000L);
            if (respD3 == null || respD3.length < 3 || respD3[2] != 0x01) {
                broadcastZpkProgress(ctx, "❌ 手錶 0xD3 啟動失敗 (" + (respD3 != null ? bytesToHex(respD3) : "逾時") + ")，已安全中止。", true, false);
                return;
            }
            logInfo("[ZeppDfuV5] 0xD3 OK: " + bytesToHex(respD3));

            // Step 5: Stream device.zip chunks to 0x1532 with 0xD4 window ACK
            int sent = 0;
            while (sent < totalSize) {
                int windowEnd = Math.min(sent + watchChunkSize, totalSize);
                int pos = sent;
                while (pos < windowEnd) {
                    int end = Math.min(pos + blePacketSize, windowEnd);
                    byte[] slice = Arrays.copyOfRange(deviceZipBytes, pos, end);
                    if (!writeGattCharSync(gatt, pkt, slice, pktWriteType)) {
                        broadcastZpkProgress(ctx, "❌ 藍牙資料封包寫入失敗 (offset=" + pos + ")，已安全中止。", true, false);
                        return;
                    }
                    pos = end;
                }
                byte[] ackD4 = waitForDfuResponse((byte) 0xD4, 12000L);
                boolean d4Ok = validDfuAck(ackD4, windowEnd, totalSize);
                if (!d4Ok) {
                    broadcastZpkProgress(ctx, "❌ 手錶分塊確認 (0xD4) 異常 (" + (ackD4 != null ? bytesToHex(ackD4) : "逾時") + ")，已安全中止。", true, false);
                    return;
                }
                sent = windowEnd;
                int pct = (int) ((sent * 100L) / totalSize);
                broadcastZpkProgress(ctx, "⏳ [4/6] 正在安全傳送 " + label + "：" + pct + "% (" + (sent / 1024) + "/" + (totalSize / 1024) + " KB)", false, true);
            }
            logInfo("[ZeppDfuV5] All " + totalSize + " bytes transferred & ACKed");

            // Step 6: 0xD5 Validate Full CRC32
            broadcastZpkProgress(ctx, "⏳ [5/6] 手錶正在校驗完整 CRC32 (0xD5)...", false, true);
            if (!writeGattCharSync(gatt, cpt, new byte[]{(byte) 0xD5}, cptWriteType)) {
                broadcastZpkProgress(ctx, "❌ 寫入 0xD5 校驗指令失敗，已安全中止。", true, false);
                return;
            }
            byte[] respD5 = waitForDfuResponse((byte) 0xD5, 15000L);
            if (respD5 == null || respD5.length < 3 || respD5[2] != 0x01) {
                broadcastZpkProgress(ctx, "❌ 手錶 CRC32 校驗未通過 (" + (respD5 != null ? bytesToHex(respD5) : "逾時") + ")，已中止安裝（未寫入）。", true, false);
                return;
            }
            logInfo("[ZeppDfuV5] 0xD5 CRC32 PASS: " + bytesToHex(respD5));

            // Step 7: 0xD6 Apply / Install into Sandboxed App List
            broadcastZpkProgress(ctx, "⏳ [6/6] 正在安裝小程式至手錶應用程式列表 (0xD6)...", false, true);
            if (!writeGattCharSync(gatt, cpt, new byte[]{(byte) 0xD6}, cptWriteType)) {
                broadcastZpkProgress(ctx, "❌ 寫入 0xD6 安裝指令失敗。", true, false);
                return;
            }
            byte[] respD6 = waitForDfuResponse((byte) 0xD6, 20000L);
            logInfo("[ZeppDfuV5] 0xD6 resp: " + (respD6 != null ? bytesToHex(respD6) : "timeout"));
            if (respD6 != null && respD6.length >= 3 && respD6[2] == 0x01) {
                ZeppAppMetadataManager.extractAndCacheFromDeviceZip(ctx, deviceZipBytes);
                broadcastZpkProgress(ctx, "🎉 安裝完成！" + label + " 已成功安裝至 Balance 2，請在手錶應用程式列表開啟使用！", true, true);
            } else {
                broadcastZpkProgress(ctx, "⚠️ 手錶 0xD6 回應 (" + (respD6 != null ? bytesToHex(respD6) : "逾時") + ")，請檢查手錶應用程式列表是否已出現。", true, false);
            }
        } catch (Throwable t) {
            logError("[ZeppDfuV5] runOfficialZeppDfuV5ZpkInstall failed", t);
            broadcastZpkProgress(ctx, "❌ 安裝過程發生例外：" + t.getMessage(), true, false);
        } finally {
            try {
                android.bluetooth.BluetoothGattDescriptor cccdCleanup = cpt.getDescriptor(UUID_GATT_CCCD);
                if (cccdCleanup != null) {
                    writeGattDescriptorSync(gatt, cccdCleanup, android.bluetooth.BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE);
                }
                gatt.setCharacteristicNotification(cpt, false);
            } catch (Throwable ignored) {
            }
            sZpkInstallActive = false;
            sZpkWriteLatch = null;
            sZpkDescLatch = null;
            sZpkDfuNotifyQueue.clear();
        }
    }

    @SuppressWarnings("deprecation")
    private static boolean writeGattCharSync(android.bluetooth.BluetoothGatt gatt,
                                             android.bluetooth.BluetoothGattCharacteristic ch,
                                             byte[] data,
                                             int writeType) throws InterruptedException {
        int curWriteType = writeType;
        for (int attempt = 0; attempt < 6; attempt++) {
            CountDownLatch latch = new CountDownLatch(1);
            sZpkWriteLatch = latch;
            sZpkLastWriteStatus = -1;
            sZpkLastWriteRc = -1;
            sZpkLastWriteLatchHit = false;
            boolean initiated;
            if (Build.VERSION.SDK_INT >= 33) {
                int rc = gatt.writeCharacteristic(ch, data, curWriteType);
                sZpkLastWriteRc = rc;
                initiated = (rc == 0); // BluetoothStatusCodes.SUCCESS == 0
                if (rc == 201) { // ERROR_GATT_WRITE_REQUEST_BUSY
                    Thread.sleep(35L);
                    continue;
                }
                if (!initiated) {
                    int props = ch.getProperties();
                    if (curWriteType == android.bluetooth.BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                            && (props & android.bluetooth.BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) {
                        curWriteType = android.bluetooth.BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;
                    } else if (curWriteType == android.bluetooth.BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                            && (props & android.bluetooth.BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
                        curWriteType = android.bluetooth.BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE;
                    }
                    Thread.sleep(35L);
                    continue;
                }
            } else {
                ch.setWriteType(curWriteType);
                ch.setValue(data);
                initiated = gatt.writeCharacteristic(ch);
                sZpkLastWriteRc = initiated ? 0 : -2;
            }
            if (!initiated) {
                Thread.sleep(35L);
                continue;
            }
            boolean done = latch.await(4000L, java.util.concurrent.TimeUnit.MILLISECONDS);
            sZpkLastWriteLatchHit = done;
            if (done && sZpkLastWriteStatus == android.bluetooth.BluetoothGatt.GATT_SUCCESS) {
                return true;
            }
            logInfo("[ZeppDfuV5] writeGattCharSync retry attempt=" + attempt + ", rc=" + sZpkLastWriteRc
                    + ", done=" + done + ", status=" + sZpkLastWriteStatus + ", writeType=" + curWriteType);
            Thread.sleep(40L);
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    private static void writeGattDescriptorSync(android.bluetooth.BluetoothGatt gatt,
                                                android.bluetooth.BluetoothGattDescriptor desc,
                                                byte[] val) {
        try {
            CountDownLatch latch = new CountDownLatch(1);
            sZpkDescLatch = latch;
            sZpkLastDescStatus = -1;
            boolean ok;
            if (Build.VERSION.SDK_INT >= 33) {
                ok = (gatt.writeDescriptor(desc, val) == 0);
            } else {
                desc.setValue(val);
                ok = gatt.writeDescriptor(desc);
            }
            if (ok) {
                latch.await(2000L, java.util.concurrent.TimeUnit.MILLISECONDS);
            }
        } catch (Throwable ignored) {
        }
    }

    static boolean validDfuAck(byte[] ack, int end, int total) {
        // DfuV5: 10 D4 <cumulative count LE32> <retry> <continue=1 / complete=2>
        return ack != null && ack.length >= 8 && ack[0] == 0x10 && (ack[1] & 255) == 0xD4
                && readUint32LE(ack, 2) == end && ack[6] == 0 && ack[7] == (end == total ? 2 : 1);
    }

    private static byte[] waitForDfuResponse(byte expectedCmd, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            long rem = Math.max(50L, deadline - System.currentTimeMillis());
            byte[] pkt = sZpkDfuNotifyQueue.poll(rem, java.util.concurrent.TimeUnit.MILLISECONDS);
            if (pkt == null) return null;
            logInfo("[ZeppDfuV5] RX 0x1531: " + bytesToHex(pkt));
            if (pkt.length >= 2 && pkt[0] == 0x10 && pkt[1] == expectedCmd) {
                return pkt;
            }
        }
        return null;
    }
}
