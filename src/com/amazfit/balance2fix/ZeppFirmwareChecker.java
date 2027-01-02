package com.amazfit.balance2fix;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * Official Zepp cloud firmware update checker for Amazfit Balance 2 (and compatible Zepp OS watches).
 *
 * Verified against official Zepp Android 10.11.4-play (Lqdl.run / Lsdl.S / Lwdl.i / Liul.h):
 *   GET https://api-mifit[-region].zepp.com/devices/ALL/hasNewVersion
 *
 * Key properties verified on live Balance 2 (deviceSource=9568512):
 *   - Read-only check; never modifies watch state or flashes firmware.
 *   - Works even without Zepp App installed and without apptoken (if an apptoken is configured it is
 *     included so account-gated rollouts are visible, with automatic anonymous retry on HTTP 401/403).
 *   - Returns localized release notes (changeLog), target version, and component metadata.
 *
 * NOTE: Zero references to de.robv.android.xposed.* or io.github.libxposed.*.
 */
public final class ZeppFirmwareChecker {

    private static final String TAG = "Balance2WeatherFix";

    public static final int DEFAULT_DEVICE_SOURCE = 9568512; // MILI_LYON (Amazfit Balance 2, 0x920100)
    public static final long CHECK_INTERVAL_MS = 24L * 3600L * 1000L; // 24 hours
    public static final String PREVIEW_BASELINE_VERSION = "0.0.0.1";

    private static final String ZEPP_APP_ID = "2882303761517383915";
    private static final String ZEPP_APP_NAME = "com.huami.midong";
    private static final String ZEPP_CHANNEL = "googleplay";
    private static final String ZEPP_VN = "10.11.4-play";
    private static final String ZEPP_VB = "152035";
    private static final String ZEPP_CV = ZEPP_VB + "_" + ZEPP_VN;
    private static final String ZEPP_APP_VERSION = ZEPP_VN + "_" + ZEPP_VB;

    private static final String NOTIF_CHANNEL_ID = "balance2_fw_update";
    private static final int NOTIF_ID = 0xB2F001;

    private static final String[] DEFAULT_HOSTS = new String[]{
            "https://api-mifit.zepp.com",
            "https://api-mifit-cn3.zepp.com",
            "https://api-mifit-us2.zepp.com",
            "https://api-mifit-sg2.zepp.com",
            "https://api-mifit-de2.zepp.com"
    };

    private static final String[] COMPONENT_PREFIXES = new String[]{
            "firmware", "resource", "font", "gps", "baseResource", "extResource"
    };

    private ZeppFirmwareChecker() {
    }

    public static final class WatchInfo {
        public final String firmwareVersion;
        public final String hardwareVersion;
        public final int deviceSource;
        public final int productId;
        public final int productVersion;

        public WatchInfo(String firmwareVersion, String hardwareVersion, int deviceSource, int productId, int productVersion) {
            this.firmwareVersion = stripLeadingV(firmwareVersion);
            this.hardwareVersion = stripLeadingV(hardwareVersion);
            this.deviceSource = resolveDeviceSource(deviceSource, productId, productVersion);
            this.productId = productId;
            this.productVersion = productVersion;
        }
    }

    public static final class ComponentInfo {
        public final String kind;
        public final String version;
        public final long length;
        public final String md5;
        public final String urlHost;
        public final String fileName;

        public ComponentInfo(String kind, String version, long length, String md5, String urlHost, String fileName) {
            this.kind = kind != null ? kind : "";
            this.version = version != null ? version : "";
            this.length = Math.max(0L, length);
            this.md5 = md5 != null ? md5 : "";
            this.urlHost = urlHost != null ? urlHost : "";
            this.fileName = fileName != null ? fileName : "";
        }
    }

    public static final class UpdateResult {
        public final boolean ok;
        public final int httpStatus;
        public final String errorMessage;
        public final boolean hasUpdate;
        public final String currentVersion;
        public final String latestVersion;
        public final int upgradeType;
        public final int deviceSource;
        public final int productionSource;
        public final String changeLog;
        public final long totalBytes;
        public final boolean diffUpgrade;
        public final boolean needUpgradeApp;
        public final String primaryFileName;
        public final List<ComponentInfo> components;
        public final String apiHostUsed;
        public final long checkedAtMs;

        public UpdateResult(
                boolean ok,
                int httpStatus,
                String errorMessage,
                boolean hasUpdate,
                String currentVersion,
                String latestVersion,
                int upgradeType,
                int deviceSource,
                int productionSource,
                String changeLog,
                long totalBytes,
                boolean diffUpgrade,
                boolean needUpgradeApp,
                String primaryFileName,
                List<ComponentInfo> components,
                String apiHostUsed,
                long checkedAtMs) {
            this.ok = ok;
            this.httpStatus = httpStatus;
            this.errorMessage = errorMessage != null ? errorMessage : "";
            this.hasUpdate = hasUpdate;
            this.currentVersion = currentVersion != null ? currentVersion : "";
            this.latestVersion = latestVersion != null ? latestVersion : "";
            this.upgradeType = upgradeType;
            this.deviceSource = deviceSource;
            this.productionSource = productionSource;
            this.changeLog = changeLog != null ? changeLog : "";
            this.totalBytes = Math.max(0L, totalBytes);
            this.diffUpgrade = diffUpgrade;
            this.needUpgradeApp = needUpgradeApp;
            this.primaryFileName = primaryFileName != null ? primaryFileName : "";
            this.components = components != null
                    ? Collections.unmodifiableList(new ArrayList<>(components))
                    : Collections.emptyList();
            this.apiHostUsed = apiHostUsed != null ? apiHostUsed : "";
            this.checkedAtMs = checkedAtMs;
        }

        public static UpdateResult error(String currentVersion, int deviceSource, int httpStatus, String message, String host, long nowMs) {
            return new UpdateResult(false, httpStatus, message, false,
                    stripLeadingV(currentVersion), "", 0, deviceSource, 0, "", 0L,
                    false, false, "", Collections.emptyList(), host, nowMs);
        }
    }

    public static String stripLeadingV(String version) {
        if (version == null) return "";
        String s = version.trim();
        if (s.length() >= 2 && (s.charAt(0) == 'V' || s.charAt(0) == 'v') && Character.isDigit(s.charAt(1))) {
            return s.substring(1).trim();
        }
        return s;
    }

    public static int resolveDeviceSource(int bandSource, int productId, int productVersion) {
        if (bandSource > 0) return bandSource;
        if (productId > 0 && productVersion >= 0) {
            return (productId << 16) | (productVersion & 0xFFFF);
        }
        return DEFAULT_DEVICE_SOURCE;
    }

    /**
     * Compares dotted version strings numerically segment by segment (e.g. "6.5.13.10" > "6.5.13.5").
     */
    public static int compareVersions(String a, String b) {
        String na = stripLeadingV(a);
        String nb = stripLeadingV(b);
        if (na.equals(nb)) return 0;
        if (na.isEmpty()) return -1;
        if (nb.isEmpty()) return 1;
        String[] pa = na.split("\\.");
        String[] pb = nb.split("\\.");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            String sa = i < pa.length ? pa[i].trim() : "0";
            String sb = i < pb.length ? pb[i].trim() : "0";
            int ia = parseLeadingInt(sa);
            int ib = parseLeadingInt(sb);
            if (ia != ib) return Integer.compare(ia, ib);
            if (ia < 0 && !sa.equals(sb)) return sa.compareTo(sb);
        }
        return 0;
    }

    private static int parseLeadingInt(String segment) {
        if (segment == null || segment.isEmpty()) return 0;
        int end = 0;
        while (end < segment.length() && Character.isDigit(segment.charAt(end))) {
            end++;
        }
        if (end == 0) return -1;
        try {
            return Integer.parseInt(segment.substring(0, end));
        } catch (Throwable ignored) {
            return -1;
        }
    }

    public static String cleanChangeLog(String raw) {
        if (raw == null) return "";
        String s = raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        int idx = s.indexOf("###summary###");
        if (idx >= 0) {
            String main = s.substring(0, idx).trim();
            if (!main.isEmpty()) {
                s = main;
            } else {
                s = s.substring(idx + "###summary###".length()).trim();
            }
        }
        return s;
    }

    public static String formatSize(long bytes) {
        if (bytes <= 0L) return "0 B";
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024L * 1024L) {
            return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        }
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    public static boolean shouldRunPeriodicCheck(boolean enabled, long lastCheckMs, long nowMs, String watchFwVersion) {
        if (!enabled) return false;
        if (stripLeadingV(watchFwVersion).isEmpty()) return false;
        if (lastCheckMs <= 0L) return true;
        return (nowMs - lastCheckMs) >= CHECK_INTERVAL_MS;
    }

    static String normalizeHost(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        if (!s.startsWith("http://") && !s.startsWith("https://")) {
            s = "https://" + s;
        }
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    public static String buildQueryUrl(String host, WatchInfo watch, String userId, Locale locale, TimeZone tz) {
        String baseHost = normalizeHost(host);
        if (baseHost.isEmpty()) baseHost = DEFAULT_HOSTS[0];
        Locale loc = locale != null ? locale : Locale.getDefault();
        String lang = formatLangParam(loc);
        String country = (loc.getCountry() != null && !loc.getCountry().isEmpty()) ? loc.getCountry() : "TW";
        String tzId = (tz != null && tz.getID() != null && !tz.getID().isEmpty()) ? tz.getID() : "Asia/Taipei";

        Map<String, String> params = new LinkedHashMap<>();
        params.put("v", "2.0");
        params.put("appid", ZEPP_APP_ID);
        params.put("lang", lang);
        params.put("country", country);
        params.put("timezone", tzId);
        params.put("channel", ZEPP_CHANNEL);
        params.put("device", "android_" + Math.max(28, Build.VERSION.SDK_INT));
        params.put("device_type", "android_phone");
        params.put("cv", ZEPP_CV);
        params.put("appVersion", ZEPP_APP_VERSION);
        params.put("deviceType", "ALL");
        params.put("support8Bytes", "true");
        params.put("deviceSource", String.valueOf(watch != null ? watch.deviceSource : DEFAULT_DEVICE_SOURCE));
        if (watch != null && !watch.firmwareVersion.isEmpty()) {
            params.put("firmwareVersion", watch.firmwareVersion);
        }
        if (watch != null && !watch.hardwareVersion.isEmpty()) {
            params.put("hardwareVersion", watch.hardwareVersion);
        }
        if (watch != null && watch.productId > 0) {
            params.put("productId", String.valueOf(watch.productId));
        }
        if (watch != null && watch.productVersion > 0) {
            params.put("productionSource", String.valueOf(watch.productVersion));
        }
        String uid = userId != null ? userId.trim() : "";
        if (!uid.isEmpty()) {
            params.put("userid", uid);
            params.put("userId", uid);
        }

        StringBuilder sb = new StringBuilder(baseHost).append("/devices/ALL/hasNewVersion?");
        boolean first = true;
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (e.getValue() == null || e.getValue().isEmpty()) continue;
            if (!first) sb.append('&');
            first = false;
            sb.append(urlEncode(e.getKey())).append('=').append(urlEncode(e.getValue()));
        }
        return sb.toString();
    }

    private static String formatLangParam(Locale loc) {
        if (loc == null) return "zh_TW";
        String language = loc.getLanguage();
        String country = loc.getCountry();
        if (language == null || language.isEmpty()) return "zh_TW";
        if (country != null && !country.isEmpty()) {
            return language + "_" + country;
        }
        return language;
    }

    private static String urlEncode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Throwable ignored) {
            return s;
        }
    }

    /**
     * Parses raw Zepp JSON response on Android using org.json.JSONObject and delegates
     * decision logic to {@link #parseResponseFields(Map, String, int, String, long)}.
     */
    public static UpdateResult parseResponseJson(
            String jsonBody,
            String currentVersion,
            int fallbackDeviceSource,
            String apiHost,
            long checkedAtMs) {
        if (jsonBody == null || jsonBody.trim().isEmpty()) {
            return UpdateResult.error(currentVersion, fallbackDeviceSource, 200, "Empty response", apiHost, checkedAtMs);
        }
        try {
            JSONObject obj = new JSONObject(jsonBody);
            Map<String, Object> fields = new LinkedHashMap<>();
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                if (!obj.isNull(k)) {
                    fields.put(k, obj.opt(k));
                }
            }
            return parseResponseFields(fields, currentVersion, fallbackDeviceSource, apiHost, checkedAtMs);
        } catch (Throwable t) {
            return UpdateResult.error(currentVersion, fallbackDeviceSource, 200,
                    "JSON parse error: " + t.getMessage(), apiHost, checkedAtMs);
        }
    }

    /**
     * Pure-Java parser for top-level Zepp hasNewVersion fields (unit-testable without org.json stubs).
     */
    static UpdateResult parseResponseFields(
            Map<String, Object> fields,
            String currentVersion,
            int fallbackDeviceSource,
            String apiHost,
            long checkedAtMs) {
        String curVer = stripLeadingV(currentVersion);
        if (fields == null) {
            return UpdateResult.error(curVer, fallbackDeviceSource, 200, "Null response", apiHost, checkedAtMs);
        }
        if (fields.containsKey("code") && !fields.containsKey("ignore")) {
            int code = optInt(fields, "code", 0);
            if (code != 0 && code != 1) {
                String msg = optString(fields, "message", "API error code " + code);
                return UpdateResult.error(curVer, fallbackDeviceSource, 200, msg, apiHost, checkedAtMs);
            }
        }

        boolean ignore = optBool(fields, "ignore", false);
        int upgradeType = optInt(fields, "upgradeType", 0);
        int deviceSource = optInt(fields, "deviceSource", fallbackDeviceSource);
        int productionSource = optInt(fields, "productionSource", 0);
        boolean diffUpgrade = optBool(fields, "diffUpgradeFlag", false);
        boolean needUpgradeApp = optBool(fields, "needUpgradeApp", false);
        String changeLog = cleanChangeLog(optString(fields, "changeLog", ""));

        List<ComponentInfo> components = new ArrayList<>();
        long totalBytes = 0L;
        String latestVersion = stripLeadingV(optString(fields, "firmwareVersion", ""));
        String primaryFileName = "";

        for (String prefix : COMPONENT_PREFIXES) {
            String url = optString(fields, prefix + "Url", "");
            String ver = stripLeadingV(optString(fields, prefix + "Version", ""));
            long len = optLong(fields, prefix + "Length", 0L);
            String md5 = optString(fields, prefix + "Md5", "");
            if (!url.isEmpty() || !ver.isEmpty() || len > 0L) {
                String host = extractUrlHost(url);
                String fileName = extractFileName(url);
                components.add(new ComponentInfo(prefix, ver, len, md5, host, fileName));
                totalBytes += Math.max(0L, len);
                if (primaryFileName.isEmpty() && !fileName.isEmpty()) {
                    primaryFileName = fileName;
                }
                if (latestVersion.isEmpty() && !ver.isEmpty()) {
                    latestVersion = ver;
                }
            }
        }

        boolean hasUpdate = !ignore
                && !latestVersion.isEmpty()
                && !components.isEmpty()
                && (curVer.isEmpty() || compareVersions(latestVersion, curVer) > 0);

        return new UpdateResult(
                true,
                200,
                "",
                hasUpdate,
                curVer,
                latestVersion,
                upgradeType,
                deviceSource,
                productionSource,
                changeLog,
                totalBytes,
                diffUpgrade,
                needUpgradeApp,
                primaryFileName,
                components,
                apiHost,
                checkedAtMs
        );
    }

    private static String extractUrlHost(String url) {
        if (url == null || url.isEmpty()) return "";
        try {
            return new URL(url).getHost();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String extractFileName(String url) {
        if (url == null || url.isEmpty()) return "";
        String noQuery = url;
        int q = noQuery.indexOf('?');
        if (q >= 0) noQuery = noQuery.substring(0, q);
        int slash = noQuery.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < noQuery.length()) {
            return noQuery.substring(slash + 1);
        }
        return "";
    }

    private static String optString(Map<String, Object> m, String key, String def) {
        Object v = m.get(key);
        return v == null ? def : String.valueOf(v);
    }

    private static int optInt(Map<String, Object> m, String key, int def) {
        Object v = m.get(key);
        if (v instanceof Number) return ((Number) v).intValue();
        if (v instanceof String) {
            try {
                return Integer.parseInt(((String) v).trim());
            } catch (Throwable ignored) {
            }
        }
        return def;
    }

    private static long optLong(Map<String, Object> m, String key, long def) {
        Object v = m.get(key);
        if (v instanceof Number) return ((Number) v).longValue();
        if (v instanceof String) {
            try {
                return Long.parseLong(((String) v).trim());
            } catch (Throwable ignored) {
            }
        }
        return def;
    }

    private static boolean optBool(Map<String, Object> m, String key, boolean def) {
        Object v = m.get(key);
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof String) return Boolean.parseBoolean(((String) v).trim());
        return def;
    }

    /**
     * Performs a live read-only check against Zepp's official /devices/ALL/hasNewVersion API.
     * Must be invoked on a background thread.
     */
    public static UpdateResult checkForUpdate(
            WatchInfo watch,
            String appToken,
            String userId,
            String preferredHost) {
        long nowMs = System.currentTimeMillis();
        if (watch == null || watch.firmwareVersion.isEmpty()) {
            return UpdateResult.error("", watch != null ? watch.deviceSource : DEFAULT_DEVICE_SOURCE,
                    0, "尚未取得手錶韌體版本", "", nowMs);
        }

        List<String> hosts = new ArrayList<>();
        String pref = normalizeHost(preferredHost);
        if (!pref.isEmpty()) {
            hosts.add(pref);
        }
        for (String h : DEFAULT_HOSTS) {
            if (!hosts.contains(h)) hosts.add(h);
        }

        Locale loc = Locale.getDefault();
        TimeZone tz = TimeZone.getDefault();
        String tok = appToken != null ? appToken.trim() : "";
        String uid = userId != null ? userId.trim() : "";

        UpdateResult lastErr = null;
        int attempts = Math.min(hosts.size(), 3);
        for (int i = 0; i < attempts; i++) {
            String host = hosts.get(i);
            UpdateResult res = querySingleHost(host, watch, tok, uid, loc, tz, nowMs);
            if (res.ok) {
                return res;
            }
            // If configured apptoken is stale/expired (401/403), retry same host anonymously.
            if (!tok.isEmpty() && (res.httpStatus == 401 || res.httpStatus == 403)) {
                HookBridge.logInfo(TAG, "[FwCheck] Auth HTTP " + res.httpStatus + " on " + host + "; retrying anonymously");
                UpdateResult anon = querySingleHost(host, watch, "", "", loc, tz, nowMs);
                if (anon.ok) {
                    return anon;
                }
                lastErr = anon;
            } else {
                lastErr = res;
            }
        }
        return lastErr != null ? lastErr
                : UpdateResult.error(watch.firmwareVersion, watch.deviceSource, 0, "無法連線至 Zepp 伺服器", "", nowMs);
    }

    private static UpdateResult querySingleHost(
            String host,
            WatchInfo watch,
            String appToken,
            String userId,
            Locale loc,
            TimeZone tz,
            long nowMs) {
        String urlStr = buildQueryUrl(host, watch, userId, loc, tz);
        String langParam = formatLangParam(loc);
        String country = (loc.getCountry() != null && !loc.getCountry().isEmpty()) ? loc.getCountry() : "TW";
        String tzId = (tz != null && tz.getID() != null && !tz.getID().isEmpty()) ? tz.getID() : "Asia/Taipei";

        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            if (appToken != null && !appToken.isEmpty()) {
                conn.setRequestProperty("apptoken", appToken);
            }
            conn.setRequestProperty("appname", ZEPP_APP_NAME);
            conn.setRequestProperty("appplatform", "android_phone");
            conn.setRequestProperty("channel", ZEPP_CHANNEL);
            conn.setRequestProperty("cv", ZEPP_CV);
            conn.setRequestProperty("vn", ZEPP_VN);
            conn.setRequestProperty("vb", ZEPP_VB);
            conn.setRequestProperty("v", "2.0");
            conn.setRequestProperty("lang", langParam);
            conn.setRequestProperty("country", country);
            conn.setRequestProperty("timezone", tzId);
            conn.setRequestProperty("hm-privacy-diagnostics", "false");
            conn.setRequestProperty("hm-privacy-ceip", "true");
            conn.setRequestProperty("Accept", "application/json");

            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String body = readStreamUtf8(is);
            if (code < 200 || code >= 300) {
                return UpdateResult.error(watch.firmwareVersion, watch.deviceSource, code,
                        "HTTP " + code, host, nowMs);
            }
            return parseResponseJson(body, watch.firmwareVersion, watch.deviceSource, host, nowMs);
        } catch (Throwable t) {
            return UpdateResult.error(watch.firmwareVersion, watch.deviceSource, 0,
                    t.getClass().getSimpleName() + ": " + t.getMessage(), host, nowMs);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readStreamUtf8(InputStream is) {
        if (is == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            char[] buf = new char[2048];
            int n;
            int total = 0;
            while ((n = br.read(buf)) != -1) {
                total += n;
                if (total > 256 * 1024) break;
                sb.append(buf, 0, n);
            }
        } catch (Throwable ignored) {
        }
        return sb.toString();
    }

    /**
     * Reads Balance 2 watch metadata from Notify's UserPreferences singleton (unobfuscated Gson fields)
     * with fallback to Notify's local {@code files/prefs.json}.
     */
    public static WatchInfo readWatchInfoFromNotify(Context ctx, ClassLoader cl) {
        if (ctx == null) return null;
        String fw = "";
        String hw = "";
        int bandSource = 0;
        int productId = 0;
        int productVersion = 0;

        // 1. Live UserPreferences singleton (unobfuscated serialized field names)
        try {
            ClassLoader loader = cl != null ? cl : ctx.getClassLoader();
            Class<?> upCls = HookBridge.findClassIfExists("com.mc.miband1.model.UserPreferences", loader);
            if (upCls != null) {
                Method getInst = upCls.getDeclaredMethod("getInstance", Context.class);
                getInst.setAccessible(true);
                Object up = getInst.invoke(null, ctx.getApplicationContext());
                if (up != null) {
                    fw = readStringField(up, "firmwareVersion");
                    bandSource = readIntField(up, "bandSource", 0);
                    productId = readIntField(up, "deviceProductID", 0);
                    productVersion = readIntField(up, "deviceProductVersion", 0);
                    Object bandInfo = readObjectField(up, "bandInfo");
                    if (bandInfo != null) {
                        hw = readStringField(bandInfo, "hardwareRevision");
                        if (fw.isEmpty()) {
                            fw = readStringField(bandInfo, "softwareRevision");
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        // 2. Fallback: Notify's persisted files/prefs.json inside Notify's own sandbox
        if (fw.isEmpty() || bandSource <= 0) {
            try {
                File f = new File(ctx.getApplicationContext().getFilesDir(), "prefs.json");
                if (f.exists() && f.isFile() && f.length() > 16 && f.length() < 4 * 1024 * 1024) {
                    String raw;
                    try (FileInputStream fis = new FileInputStream(f)) {
                        raw = readStreamUtf8(fis);
                    }
                    if (!raw.isEmpty()) {
                        JSONObject j = new JSONObject(raw);
                        if (fw.isEmpty()) fw = j.optString("firmwareVersion", "");
                        if (bandSource <= 0) bandSource = j.optInt("bandSource", 0);
                        if (productId <= 0) productId = j.optInt("deviceProductID", 0);
                        if (productVersion <= 0) productVersion = j.optInt("deviceProductVersion", 0);
                        JSONObject bi = j.optJSONObject("bandInfo");
                        if (bi != null) {
                            if (hw.isEmpty()) hw = bi.optString("hardwareRevision", "");
                            if (fw.isEmpty()) fw = bi.optString("softwareRevision", "");
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        fw = stripLeadingV(fw);
        hw = stripLeadingV(hw);
        if (fw.isEmpty() && bandSource <= 0 && productId <= 0) {
            return null;
        }
        return new WatchInfo(fw, hw, bandSource, productId, productVersion);
    }

    private static Object readObjectField(Object target, String name) {
        Class<?> cur = target.getClass();
        while (cur != null && cur != Object.class) {
            try {
                Field f = cur.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(target);
            } catch (Throwable ignored) {
            }
            cur = cur.getSuperclass();
        }
        return null;
    }

    private static String readStringField(Object target, String name) {
        Object v = readObjectField(target, name);
        return v instanceof String ? ((String) v).trim() : "";
    }

    private static int readIntField(Object target, String name, int def) {
        Object v = readObjectField(target, name);
        return v instanceof Number ? ((Number) v).intValue() : def;
    }

    /**
     * Posts a clean Android notification when a newer official firmware is discovered.
     */
    public static void postUpdateNotification(Context ctx, UpdateResult res) {
        if (ctx == null || res == null || !res.ok || !res.hasUpdate) return;
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(
                        NOTIF_CHANNEL_ID,
                        "手錶官方韌體更新提醒",
                        NotificationManager.IMPORTANCE_DEFAULT);
                ch.setDescription("免開 Zepp App 自動檢查 Balance 2 官方新版韌體與更新日誌");
                nm.createNotificationChannel(ch);
            }

            Intent launch = new Intent();
            launch.setClassName(BridgeIpc.MODULE, BridgeIpc.MODULE + ".MainActivity");
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            launch.putExtra("open_tab", 0);
            int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) {
                piFlags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pi = PendingIntent.getActivity(ctx, 0xB2F0, launch, piFlags);

            String title = "⌚ Balance 2 官方新版韌體：v" + res.latestVersion;
            String sizePart = res.totalBytes > 0L ? ("（" + formatSize(res.totalBytes) + "）") : "";
            String shortText = "目前 v" + res.currentVersion + " → 新版 v" + res.latestVersion + sizePart + "，點擊查看更新日誌";
            String bigText = shortText;
            if (!res.changeLog.isEmpty()) {
                String logPreview = res.changeLog.length() > 900
                        ? (res.changeLog.substring(0, 900) + "…")
                        : res.changeLog;
                bigText = shortText + "\n\n" + logPreview;
            }

            Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                    ? new Notification.Builder(ctx, NOTIF_CHANNEL_ID)
                    : new Notification.Builder(ctx);
            b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(title)
                    .setContentText(shortText)
                    .setStyle(new Notification.BigTextStyle().bigText(bigText))
                    .setContentIntent(pi)
                    .setAutoCancel(true);
            nm.notify(NOTIF_ID, b.build());
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[FwCheck] postUpdateNotification failed", t);
        }
    }
}
