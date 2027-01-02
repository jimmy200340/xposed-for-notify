package com.amazfit.balance2fix;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {

    public static final String PREFS_NAME = "balance2_module_prefs";
    public static final String KEY_WEATHER_FIX = "enable_weather_fix";
    public static final String KEY_AGPS_FIX = "enable_agps_fix";
    public static final String KEY_BT_UNLOCK = "enable_bt_unlock";
    public static final String KEY_VOIP_CALL_FIX = "enable_voip_call_fix";
    public static final String KEY_HA_BRIDGE_FIX = "enable_ha_bridge";
    public static final String KEY_WHOSCALL_BRIDGE = "enable_whoscall_bridge";
    public static final String KEY_FW_UPDATE_CHECK = "enable_fw_update_check";
    public static final String KEY_WATCH_FW_VERSION = "watch_fw_version";
    public static final String KEY_WATCH_HW_VERSION = "watch_hw_version";
    public static final String KEY_WATCH_DEVICE_SOURCE = "watch_device_source";
    public static final String KEY_WATCH_PRODUCT_ID = "watch_product_id";
    public static final String KEY_WATCH_PRODUCT_VERSION = "watch_product_version";
    public static final String KEY_FW_LAST_CHECK_MS = "fw_last_check_ms";
    public static final String KEY_FW_LATEST_VERSION = "fw_latest_version";
    public static final String KEY_FW_HAS_UPDATE = "fw_has_update";
    public static final String KEY_FW_CHANGELOG = "fw_changelog";
    public static final String KEY_FW_TOTAL_BYTES = "fw_total_bytes";
    public static final String KEY_FW_CHECKED_FOR_VER = "fw_checked_for_ver";
    public static final String KEY_FW_FILE_NAME = "fw_file_name";
    public static final String KEY_HA_URL = "ha_url";
    public static final String KEY_HA_TOKEN = "ha_token";
    public static final String KEY_HA_FILTER = "ha_light_filter";
    public static final String KEY_ZEPP_APP_TOKEN = "zepp_app_token";
    public static final String KEY_ZEPP_USER_ID = "zepp_user_id";
    public static final String KEY_ZEPP_API_HOST = "zepp_api_host";
    public static final String KEY_CUSTOM_APP_NAMES = "custom_app_names";
    public static final String KEY_AGPS_FORMAT = "agps_format_mode"; // 5 = ELPO (0x95~0x98, auto-fallback EPO), 2 = EPO (0x8C~0x8E)
    public static final String KEY_AGPS_MIGRATED_EPO_V1 = "agps_migrated_epo_v1";
    public static final String KEY_AGPS_LAST_UPDATE = "agps_last_update_ms";
    public static final String KEY_AGPS_EXPIRE = "agps_expire_ms";

    public static final String ACTION_UPDATE_CONFIG = "com.amazfit.balance2fix.ACTION_UPDATE_CONFIG";
    public static final String ACTION_REQUEST_STATUS = "com.amazfit.balance2fix.ACTION_REQUEST_STATUS";
    public static final String ACTION_STATUS_REPORT = "com.amazfit.balance2fix.ACTION_STATUS_REPORT";
    public static final String ACTION_ONE_CLICK_AGPS = "com.amazfit.balance2fix.ACTION_ONE_CLICK_AGPS";
    public static final String ACTION_INSTALL_ZPK = "com.amazfit.balance2fix.ACTION_INSTALL_ZPK";
    public static final String ACTION_ZPK_INSTALL_PROGRESS = "com.amazfit.balance2fix.ACTION_ZPK_INSTALL_PROGRESS";
    public static final String ACTION_IMPORT_APP_META_BUNDLE = "com.amazfit.balance2fix.ACTION_IMPORT_APP_META_BUNDLE";
    private static final int REQ_PICK_ZPK = 4091;

    private Switch swWeather;
    private Switch swAgps;
    private Switch swBtUnlock;
    private Switch swVoipCall;
    private Switch swHaBridge;
    private Switch swWhoscall;
    private Switch swFwUpdateCheck;
    private TextView tvFwWatchInfo;
    private TextView tvFwCheckStatus;
    private TextView tvFwChangeLog;
    private TextView tvWhoscallLast;
    private EditText etHaUrl;
    private EditText etHaToken;
    private EditText etHaFilter;
    private TextView tvHaTestResult;
    private TextView tvHaZpkProgress;
    private TextView tvZpkProgress;
    private EditText etZeppToken;
    private EditText etCustomAppNames;
    private TextView tvZeppTokenResult;
    private TextView tvHookStatus;
    private TextView tvAgpsUpdate;
    private TextView tvAgpsExpire;
    private TextView tvAgpsProgress;
    private boolean suppressSwitchCallback = false;

    // 4-Tab Bottom Navigation state
    private static final String KEY_LAST_TAB = "ui_last_selected_tab";
    private final ScrollView[] tabPages = new ScrollView[4];
    private final LinearLayout[] tabButtons = new LinearLayout[4];
    private final TextView[] tabIcons = new TextView[4];
    private final TextView[] tabLabels = new TextView[4];
    private int currentTabIndex = 0;

    private final BroadcastReceiver statusReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if (!BridgeIpc.trustedReport(this, WhoscallCallerIdBridge.ACTION_WHOSCALL_CALLER_ID.equals(action))) return;
            if (ACTION_STATUS_REPORT.equals(action)) {
                long lastUpdate = intent.getLongExtra(KEY_AGPS_LAST_UPDATE, 0L);
                long expire = intent.getLongExtra(KEY_AGPS_EXPIRE, 0L);
                String progressMsg = intent.getStringExtra("agps_progress_msg");
                boolean hookActive = intent.getBooleanExtra("hook_active", true);

                SharedPreferences prefs = getSafePrefs();
                SharedPreferences.Editor ed = prefs.edit();
                if (lastUpdate > 0L) ed.putLong(KEY_AGPS_LAST_UPDATE, lastUpdate);
                if (lastUpdate > 0L || expire > 0L) ed.putLong(KEY_AGPS_EXPIRE, expire);
                String watchFw = intent.getStringExtra(KEY_WATCH_FW_VERSION);
                if (watchFw != null && !watchFw.isEmpty()) ed.putString(KEY_WATCH_FW_VERSION, watchFw);
                String watchHw = intent.getStringExtra(KEY_WATCH_HW_VERSION);
                if (watchHw != null && !watchHw.isEmpty()) ed.putString(KEY_WATCH_HW_VERSION, watchHw);
                int watchSrc = intent.getIntExtra(KEY_WATCH_DEVICE_SOURCE, 0);
                if (watchSrc > 0) ed.putInt(KEY_WATCH_DEVICE_SOURCE, watchSrc);
                int watchPid = intent.getIntExtra(KEY_WATCH_PRODUCT_ID, 0);
                if (watchPid > 0) ed.putInt(KEY_WATCH_PRODUCT_ID, watchPid);
                int watchPver = intent.getIntExtra(KEY_WATCH_PRODUCT_VERSION, 0);
                if (watchPver > 0) ed.putInt(KEY_WATCH_PRODUCT_VERSION, watchPver);
                long fwCheckMs = intent.getLongExtra(KEY_FW_LAST_CHECK_MS, 0L);
                if (fwCheckMs > prefs.getLong(KEY_FW_LAST_CHECK_MS, 0L)) {
                    ed.putLong(KEY_FW_LAST_CHECK_MS, fwCheckMs);
                    String latestVer = intent.getStringExtra(KEY_FW_LATEST_VERSION);
                    ed.putString(KEY_FW_LATEST_VERSION, latestVer != null ? latestVer : "");
                    ed.putBoolean(KEY_FW_HAS_UPDATE, intent.getBooleanExtra(KEY_FW_HAS_UPDATE, false));
                    String cl = intent.getStringExtra(KEY_FW_CHANGELOG);
                    ed.putString(KEY_FW_CHANGELOG, cl != null ? cl : "");
                    ed.putLong(KEY_FW_TOTAL_BYTES, intent.getLongExtra(KEY_FW_TOTAL_BYTES, 0L));
                    String chkVer = intent.getStringExtra(KEY_FW_CHECKED_FOR_VER);
                    ed.putString(KEY_FW_CHECKED_FOR_VER, chkVer != null ? chkVer : "");
                    String fn = intent.getStringExtra(KEY_FW_FILE_NAME);
                    ed.putString(KEY_FW_FILE_NAME, fn != null ? fn : "");
                }
                ed.apply();

                if (hookActive && tvHookStatus != null) {
                    String notifyVer = intent.getStringExtra("notify_version");
                    String xposedApi = intent.getStringExtra("xposed_api");
                    String resolverStatus = intent.getStringExtra("resolver_status");
                    String verLabel = (notifyVer != null && !notifyVer.isEmpty()) ? ("Notify v" + notifyVer) : "Notify";
                    String apiSuffix = (xposedApi != null && !xposedApi.isEmpty()) ? (" · " + xposedApi) : "";
                    String resolverLine = (resolverStatus != null && !resolverStatus.isEmpty())
                            ? ("\n● Dynamic Auto-Resolver: " + resolverStatus)
                            : "";
                    tvHookStatus.setText("● LSPosed 模組已生效 (" + verLabel + apiSuffix + " 已連線)" + resolverLine);
                    tvHookStatus.setTextColor(Color.parseColor("#66BB6A"));
                }
                if (progressMsg != null && tvAgpsProgress != null) {
                    tvAgpsProgress.setVisibility(View.VISIBLE);
                    tvAgpsProgress.setText(progressMsg);
                }
                refreshAgpsTimestampsUI();
                refreshFirmwareCardUI();
            } else if (ACTION_ZPK_INSTALL_PROGRESS.equals(action)) {
                String zpkMsg = intent.getStringExtra("msg");
                boolean done = intent.getBooleanExtra("done", false);
                boolean success = intent.getBooleanExtra("success", true);
                if (zpkMsg != null) {
                    String colorHex = done ? (success ? "#81C784" : "#FF8A80") : "#4FC3F7";
                    setZpkStatus(zpkMsg, colorHex);
                }
            } else if (WhoscallCallerIdBridge.ACTION_WHOSCALL_CALLER_ID.equals(action)) {
                String phone = intent.getStringExtra("phone");
                String label = intent.getStringExtra("label");
                if (tvWhoscallLast != null && label != null && !label.isEmpty()) {
                    String p = (phone != null && !phone.isEmpty()) ? (phone + " → ") : "";
                    tvWhoscallLast.setVisibility(View.VISIBLE);
                    tvWhoscallLast.setText("● 最近攔截 Whoscall：" + p + label);
                    tvWhoscallLast.setTextColor(Color.parseColor("#81C784"));
                }
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        migratePrivateSettings();
        if (savedInstanceState != null) {
            currentTabIndex = savedInstanceState.getInt(KEY_LAST_TAB, 0);
        } else if (getIntent() != null && getIntent().hasExtra("open_tab")) {
            currentTabIndex = getIntent().getIntExtra("open_tab", 0);
        } else {
            currentTabIndex = getSafePrefs().getInt(KEY_LAST_TAB, 0);
        }
        if (currentTabIndex < 0 || currentTabIndex >= 4) currentTabIndex = 0;
        buildUI();
        loadPrefsIntoUI();
        selectTab(currentTabIndex, false);
        broadcastConfigToNotify(false);
        requestStatusFromNotify();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(KEY_LAST_TAB, currentTabIndex);
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter filter = new IntentFilter();
        filter.addAction(ACTION_STATUS_REPORT);
        filter.addAction(ACTION_ZPK_INSTALL_PROGRESS);
        filter.addAction(WhoscallCallerIdBridge.ACTION_WHOSCALL_CALLER_ID);
        BridgeIpc.registerReports(this, statusReceiver, filter);
        refreshAgpsTimestampsUI();
        refreshFirmwareCardUI();
        requestStatusFromNotify();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.hasExtra("open_tab")) {
            selectTab(intent.getIntExtra("open_tab", 0), false);
        }
    }

    private void refreshFirmwareCardUI() {
        if (tvFwWatchInfo == null || tvFwCheckStatus == null) return;
        SharedPreferences prefs = getSafePrefs();
        String watchFw = ZeppFirmwareChecker.stripLeadingV(prefs.getString(KEY_WATCH_FW_VERSION, ""));
        int devSrc = prefs.getInt(KEY_WATCH_DEVICE_SOURCE, 0);
        int effSrc = ZeppFirmwareChecker.resolveDeviceSource(
                devSrc,
                prefs.getInt(KEY_WATCH_PRODUCT_ID, 0),
                prefs.getInt(KEY_WATCH_PRODUCT_VERSION, 0));

        if (!watchFw.isEmpty()) {
            tvFwWatchInfo.setText("目前手錶韌體：v" + watchFw + "  (deviceSource=" + effSrc + ")");
        } else {
            tvFwWatchInfo.setText("目前手錶韌體：等待 Notify 回報（預設 Balance 2 deviceSource=" + effSrc + "）");
        }

        long lastCheckMs = prefs.getLong(KEY_FW_LAST_CHECK_MS, 0L);
        String latestVer = prefs.getString(KEY_FW_LATEST_VERSION, "");
        boolean hasUpdate = prefs.getBoolean(KEY_FW_HAS_UPDATE, false);
        String changeLog = prefs.getString(KEY_FW_CHANGELOG, "");
        long totalBytes = prefs.getLong(KEY_FW_TOTAL_BYTES, 0L);
        String fileName = prefs.getString(KEY_FW_FILE_NAME, "");

        // If the watch has already updated to >= latestVer since the last check, clear the stale update flag.
        if (hasUpdate && !watchFw.isEmpty() && !latestVer.isEmpty()
                && ZeppFirmwareChecker.compareVersions(latestVer, watchFw) <= 0) {
            hasUpdate = false;
        }

        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
        String timePart = lastCheckMs > 0L ? (" · 上次檢查：" + sdf.format(new Date(lastCheckMs))) : "";

        if (lastCheckMs <= 0L) {
            tvFwCheckStatus.setText("尚未檢查過官方新版韌體（點下方按鈕可立即查詢，免開 Zepp）");
            tvFwCheckStatus.setTextColor(Color.parseColor("#B0BEC5"));
        } else if (hasUpdate && !latestVer.isEmpty()) {
            String sizePart = totalBytes > 0L ? ("（" + ZeppFirmwareChecker.formatSize(totalBytes) + "）") : "";
            tvFwCheckStatus.setText("🆕 發現官方新版韌體：v" + latestVer + sizePart + timePart);
            tvFwCheckStatus.setTextColor(Color.parseColor("#FFD54F"));
        } else {
            String curLabel = !watchFw.isEmpty() ? ("v" + watchFw) : (!latestVer.isEmpty() ? ("v" + latestVer) : "最新");
            tvFwCheckStatus.setText("✅ 目前已是最新官方版本 (" + curLabel + ")" + timePart);
            tvFwCheckStatus.setTextColor(Color.parseColor("#81C784"));
        }

        if (tvFwChangeLog != null) {
            if (changeLog != null && !changeLog.trim().isEmpty()) {
                String header = !latestVer.isEmpty()
                        ? ("📄 官方 v" + latestVer
                        + (totalBytes > 0L ? (" · " + ZeppFirmwareChecker.formatSize(totalBytes)) : "")
                        + (!fileName.isEmpty() ? ("\n📦 " + fileName) : "")
                        + "\n\n")
                        : "";
                tvFwChangeLog.setText(header + changeLog.trim());
                tvFwChangeLog.setVisibility(View.VISIBLE);
            } else {
                tvFwChangeLog.setVisibility(View.GONE);
            }
        }
    }

    private void runManualFirmwareCheck(final boolean previewLatestRelease) {
        if (tvFwCheckStatus == null) return;
        SharedPreferences prefs = getSafePrefs();
        final String realFw = ZeppFirmwareChecker.stripLeadingV(prefs.getString(KEY_WATCH_FW_VERSION, ""));
        final String watchHw = prefs.getString(KEY_WATCH_HW_VERSION, "");
        final int devSrc = prefs.getInt(KEY_WATCH_DEVICE_SOURCE, 0);
        final int pid = prefs.getInt(KEY_WATCH_PRODUCT_ID, 0);
        final int pver = prefs.getInt(KEY_WATCH_PRODUCT_VERSION, 0);
        final boolean effectivePreview = previewLatestRelease || realFw.isEmpty();
        final String queryFw = effectivePreview ? ZeppFirmwareChecker.PREVIEW_BASELINE_VERSION : realFw;

        final String appToken = credentials().getString(KEY_ZEPP_APP_TOKEN, "");
        final String userId = credentials().getString(KEY_ZEPP_USER_ID, "");
        final String apiHost = credentials().getString(KEY_ZEPP_API_HOST, "");

        tvFwCheckStatus.setText(effectivePreview
                ? "⏳ 正在向 Zepp 官方雲端查詢最新正式版與更新日誌..."
                : "⏳ 正在比對官方新版韌體 (目前 v" + realFw + ")...");
        tvFwCheckStatus.setTextColor(Color.parseColor("#4FC3F7"));

        new Thread(new Runnable() {
            @Override
            public void run() {
                final ZeppFirmwareChecker.WatchInfo wi =
                        new ZeppFirmwareChecker.WatchInfo(queryFw, watchHw, devSrc, pid, pver);
                final ZeppFirmwareChecker.UpdateResult res =
                        ZeppFirmwareChecker.checkForUpdate(wi, appToken, userId, apiHost);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isDestroyed() || isFinishing()) return;
                        if (!res.ok) {
                            tvFwCheckStatus.setText("❌ 檢查失敗：" + res.errorMessage);
                            tvFwCheckStatus.setTextColor(Color.parseColor("#FF8A80"));
                            return;
                        }
                        boolean realHasUpdate = !effectivePreview
                                ? res.hasUpdate
                                : (!realFw.isEmpty() && !res.latestVersion.isEmpty()
                                        && ZeppFirmwareChecker.compareVersions(res.latestVersion, realFw) > 0);
                        String shownLatest = !res.latestVersion.isEmpty() ? res.latestVersion : realFw;

                        SharedPreferences.Editor ed = getSafePrefs().edit()
                                .putLong(KEY_FW_LAST_CHECK_MS, res.checkedAtMs)
                                .putString(KEY_FW_LATEST_VERSION, shownLatest)
                                .putBoolean(KEY_FW_HAS_UPDATE, realHasUpdate)
                                .putString(KEY_FW_CHECKED_FOR_VER, realFw);
                        if (!res.changeLog.isEmpty()) {
                            ed.putString(KEY_FW_CHANGELOG, res.changeLog.length() > 4000
                                    ? res.changeLog.substring(0, 4000)
                                    : res.changeLog);
                        }
                        if (res.totalBytes > 0L) {
                            ed.putLong(KEY_FW_TOTAL_BYTES, res.totalBytes);
                        }
                        if (!res.primaryFileName.isEmpty()) {
                            ed.putString(KEY_FW_FILE_NAME, res.primaryFileName);
                        }
                        ed.apply();

                        refreshFirmwareCardUI();
                        if (effectivePreview && realFw.isEmpty() && !res.latestVersion.isEmpty()) {
                            tvFwCheckStatus.setText("ℹ️ 官方最新正式版：v" + res.latestVersion
                                    + (res.totalBytes > 0L ? ("（" + ZeppFirmwareChecker.formatSize(res.totalBytes) + "）") : "")
                                    + "（尚未收到 Notify 回報手錶目前版本）");
                            tvFwCheckStatus.setTextColor(Color.parseColor("#4FC3F7"));
                        }
                    }
                });
            }
        }, "Balance2Fix-ManualFwCheck").start();
    }

    @Override
    protected void onPause() {
        super.onPause();
        try {
            unregisterReceiver(statusReceiver);
        } catch (Throwable ignored) {}
    }

    private SharedPreferences getSafePrefs() {
        return getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private SharedPreferences credentials() {
        return getSharedPreferences("private_credentials", Context.MODE_PRIVATE);
    }

    private void migratePrivateSettings() {
        File dir = new File(getApplicationInfo().dataDir, "shared_prefs");
        // Revoke file permissions left by earlier releases, including a possible backup.
        for (File file : new File[]{dir, new File(dir, PREFS_NAME + ".xml"), new File(dir, PREFS_NAME + ".xml.bak")}) {
            if (!file.exists()) continue;
            try {
                android.system.Os.chmod(file.getPath(), file.isDirectory() ? 0700 : 0600);
            } catch (android.system.ErrnoException ignored) {}
        }
        SharedPreferences old = getSafePrefs();
        SharedPreferences secret = credentials();
        SharedPreferences.Editor copy = secret.edit();
        SharedPreferences.Editor remove = old.edit();
        boolean migrate = false;
        for (String key : new String[]{KEY_HA_TOKEN, KEY_ZEPP_APP_TOKEN, KEY_ZEPP_USER_ID, KEY_ZEPP_API_HOST}) {
            if (old.contains(key)) {
                if (!secret.contains(key)) copy.putString(key, old.getString(key, ""));
                remove.remove(key);
                migrate = true;
            }
        }
        if (migrate && copy.commit()) remove.commit();
    }

    private void sendWithReceipt(Intent command, boolean showSuccess) {
        android.os.Handler handler = new android.os.Handler(getMainLooper());
        String action = command.getAction();
        Runnable timeout = () -> {
            if (isDestroyed() || isFinishing()) return;
            String msg = "尚未收到 Notify 確認，請開啟 Notify 並確認模組已載入後重試";
            if (ACTION_INSTALL_ZPK.equals(action)) setZpkStatus(msg, "#FFB74D");
            else if (ACTION_ONE_CLICK_AGPS.equals(action)) tvAgpsProgress.setText(msg);
            else Toast.makeText(this, "設定已儲存。" + msg, Toast.LENGTH_LONG).show();
        };
        command.putExtra("receipt", new android.os.ResultReceiver(handler) {
            private boolean delivered;
            @Override protected void onReceiveResult(int code, Bundle data) {
                if (delivered) return;
                delivered = true;
                handler.removeCallbacks(timeout);
                if (showSuccess && !isDestroyed() && !isFinishing()) {
                    Toast.makeText(MainActivity.this, "Notify 已收到設定", Toast.LENGTH_SHORT).show();
                }
            }
        });
        handler.postDelayed(timeout, 8000L);
        sendBroadcast(command);
    }

    private void loadPrefsIntoUI() {
        SharedPreferences prefs = getSafePrefs();
        if (!prefs.getBoolean(KEY_AGPS_MIGRATED_EPO_V1, false)) {
            int curFmt = prefs.getInt(KEY_AGPS_FORMAT, 5);
            if (curFmt != 2 && curFmt != 5) curFmt = 5;
            prefs.edit()
                    .putInt(KEY_AGPS_FORMAT, curFmt)
                    .putBoolean(KEY_AGPS_MIGRATED_EPO_V1, true)
                    .apply();
        }
        suppressSwitchCallback = true;
        swWeather.setChecked(prefs.getBoolean(KEY_WEATHER_FIX, true));
        swAgps.setChecked(prefs.getBoolean(KEY_AGPS_FIX, true));
        swBtUnlock.setChecked(prefs.getBoolean(KEY_BT_UNLOCK, true));
        if (swVoipCall != null) {
            swVoipCall.setChecked(prefs.getBoolean(KEY_VOIP_CALL_FIX, true));
        }
        if (swHaBridge != null) {
            swHaBridge.setChecked(prefs.getBoolean(KEY_HA_BRIDGE_FIX, true));
        }
        if (swWhoscall != null) {
            swWhoscall.setChecked(prefs.getBoolean(KEY_WHOSCALL_BRIDGE, true));
        }
        if (swFwUpdateCheck != null) {
            swFwUpdateCheck.setChecked(prefs.getBoolean(KEY_FW_UPDATE_CHECK, true));
        }
        if (etHaUrl != null) {
            etHaUrl.setText(prefs.getString(KEY_HA_URL, ""));
        }
        if (etHaToken != null) {
            etHaToken.setText(credentials().getString(KEY_HA_TOKEN, ""));
        }
        if (etHaFilter != null) {
            etHaFilter.setText(prefs.getString(KEY_HA_FILTER, ""));
        }
        if (etZeppToken != null) {
            etZeppToken.setText(credentials().getString(KEY_ZEPP_APP_TOKEN, ""));
        }
        if (etCustomAppNames != null) {
            etCustomAppNames.setText(prefs.getString(KEY_CUSTOM_APP_NAMES, ""));
        }
        suppressSwitchCallback = false;
        refreshAgpsTimestampsUI();
        refreshFirmwareCardUI();
    }

    private static String normalizeHaUrl(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1).trim();
        }
        return s;
    }

    private void saveAndSyncConfig() {
        if (suppressSwitchCallback) return;
        SharedPreferences prefs = getSafePrefs();
        String haUrl = etHaUrl != null ? normalizeHaUrl(etHaUrl.getText().toString()) : prefs.getString(KEY_HA_URL, "");
        String haToken = etHaToken != null ? etHaToken.getText().toString().trim() : credentials().getString(KEY_HA_TOKEN, "");
        String haFilter = etHaFilter != null ? etHaFilter.getText().toString().trim() : prefs.getString(KEY_HA_FILTER, "");
        String zeppToken = etZeppToken != null ? etZeppToken.getText().toString().trim() : credentials().getString(KEY_ZEPP_APP_TOKEN, "");
        String customAppNames = etCustomAppNames != null ? etCustomAppNames.getText().toString() : prefs.getString(KEY_CUSTOM_APP_NAMES, "");
        prefs.edit()
                .putBoolean(KEY_WEATHER_FIX, swWeather.isChecked())
                .putBoolean(KEY_AGPS_FIX, swAgps.isChecked())
                .putBoolean(KEY_BT_UNLOCK, swBtUnlock.isChecked())
                .putBoolean(KEY_VOIP_CALL_FIX, swVoipCall != null ? swVoipCall.isChecked() : true)
                .putBoolean(KEY_HA_BRIDGE_FIX, swHaBridge != null ? swHaBridge.isChecked() : true)
                .putBoolean(KEY_WHOSCALL_BRIDGE, swWhoscall != null ? swWhoscall.isChecked() : true)
                .putBoolean(KEY_FW_UPDATE_CHECK, swFwUpdateCheck != null ? swFwUpdateCheck.isChecked() : true)
                .putString(KEY_HA_URL, haUrl)
                .putString(KEY_HA_FILTER, haFilter)
                .putString(KEY_CUSTOM_APP_NAMES, customAppNames)
                .apply();
        credentials().edit().putString(KEY_HA_TOKEN, haToken).putString(KEY_ZEPP_APP_TOKEN, zeppToken).apply();
        broadcastConfigToNotify(true);
    }

    private void broadcastConfigToNotify(boolean showToast) {
        SharedPreferences prefs = getSafePrefs();
        Intent intent = new Intent(ACTION_UPDATE_CONFIG);
        intent.setPackage("com.mc.amazfit1");
        intent.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
        intent.putExtra(KEY_WEATHER_FIX, prefs.getBoolean(KEY_WEATHER_FIX, true));
        intent.putExtra(KEY_AGPS_FIX, prefs.getBoolean(KEY_AGPS_FIX, true));
        intent.putExtra(KEY_BT_UNLOCK, prefs.getBoolean(KEY_BT_UNLOCK, true));
        intent.putExtra(KEY_VOIP_CALL_FIX, prefs.getBoolean(KEY_VOIP_CALL_FIX, true));
        intent.putExtra(KEY_HA_BRIDGE_FIX, prefs.getBoolean(KEY_HA_BRIDGE_FIX, true));
        intent.putExtra(KEY_WHOSCALL_BRIDGE, prefs.getBoolean(KEY_WHOSCALL_BRIDGE, true));
        intent.putExtra(KEY_FW_UPDATE_CHECK, prefs.getBoolean(KEY_FW_UPDATE_CHECK, true));
        intent.putExtra(KEY_HA_URL, prefs.getString(KEY_HA_URL, ""));
        intent.putExtra(KEY_HA_TOKEN, credentials().getString(KEY_HA_TOKEN, ""));
        intent.putExtra(KEY_HA_FILTER, prefs.getString(KEY_HA_FILTER, ""));
        intent.putExtra(KEY_ZEPP_APP_TOKEN, credentials().getString(KEY_ZEPP_APP_TOKEN, ""));
        intent.putExtra(KEY_ZEPP_USER_ID, credentials().getString(KEY_ZEPP_USER_ID, ""));
        intent.putExtra(KEY_ZEPP_API_HOST, credentials().getString(KEY_ZEPP_API_HOST, ""));
        intent.putExtra(KEY_CUSTOM_APP_NAMES, prefs.getString(KEY_CUSTOM_APP_NAMES, ""));
        int fmt = prefs.getInt(KEY_AGPS_FORMAT, 5);
        if (fmt != 2 && fmt != 5) fmt = 5;
        intent.putExtra(KEY_AGPS_FORMAT, fmt);
        SwitchReceiver.publish(this);
        if (showToast) sendWithReceipt(intent, true);
        else sendBroadcast(intent);
    }

    private void requestStatusFromNotify() {
        Intent intent = new Intent(ACTION_REQUEST_STATUS);
        intent.setPackage("com.mc.amazfit1");
        intent.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
        sendBroadcast(intent);
    }

    private void refreshAgpsTimestampsUI() {
        if (tvAgpsUpdate == null || tvAgpsExpire == null) return;
        SharedPreferences prefs = getSafePrefs();
        long lastUpdate = prefs.getLong(KEY_AGPS_LAST_UPDATE, 0L);
        long expire = prefs.getLong(KEY_AGPS_EXPIRE, 0L);
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());

        if (lastUpdate > 0L) {
            tvAgpsUpdate.setText("上次成功更新：" + sdf.format(new Date(lastUpdate)));
        } else {
            tvAgpsUpdate.setText("上次成功更新：尚無紀錄 (可於下方或手環設定更新)");
        }

        if (expire > 0L) {
            long now = System.currentTimeMillis();
            boolean valid = expire > now;
            long diffHours = Math.abs(expire - now) / (3600L * 1000L);
            long days = diffHours / 24L;
            long hours = diffHours % 24L;
            String stateStr = valid
                    ? ("有效，剩餘 " + days + " 天 " + hours + " 小時")
                    : ("已過期 " + days + " 天");
            tvAgpsExpire.setText("AGPS 過期時間：" + sdf.format(new Date(expire)) + " (" + stateStr + ")");
            tvAgpsExpire.setTextColor(valid ? Color.parseColor("#81C784") : Color.parseColor("#FF8A80"));
        } else {
            tvAgpsExpire.setText("AGPS 過期時間：尚未同步");
            tvAgpsExpire.setTextColor(Color.parseColor("#B0BEC5"));
        }
    }

    private void buildUI() {
        try {
            if (Build.VERSION.SDK_INT >= 21 && getWindow() != null) {
                getWindow().setStatusBarColor(Color.parseColor("#141C27"));
                getWindow().setNavigationBarColor(Color.parseColor("#141C27"));
            }
        } catch (Throwable ignored) {}

        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(Color.parseColor("#0F1419"));
        shell.setFitsSystemWindows(true);

        // =====================================================================
        // Fixed Compact Header Bar (Visible across all 4 tabs)
        // =====================================================================
        LinearLayout headerBar = new LinearLayout(this);
        headerBar.setOrientation(LinearLayout.VERTICAL);
        headerBar.setBackgroundColor(Color.parseColor("#141C27"));
        headerBar.setPadding(dp(18), dp(14), dp(18), dp(12));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(this);
        title.setText("Notify Balance 2 Fix");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleRow.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView badge = new TextView(this);
        String verBadge = "Zepp OS 6";
        try {
            String vn = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            if (vn != null && !vn.isEmpty()) verBadge = "v" + vn;
        } catch (Throwable ignored) {}
        badge.setText(verBadge);
        badge.setTextColor(Color.parseColor("#90CAF9"));
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setPadding(dp(9), dp(3), dp(9), dp(3));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setColor(Color.parseColor("#1E2E42"));
        badgeBg.setCornerRadius(dp(10));
        badgeBg.setStroke(dp(1), Color.parseColor("#2E4A6B"));
        badge.setBackground(badgeBg);
        titleRow.addView(badge);

        headerBar.addView(titleRow);

        tvHookStatus = new TextView(this);
        tvHookStatus.setText("● 等待 Notify for Amazfit 回應狀態...");
        tvHookStatus.setTextColor(Color.parseColor("#FFD54F"));
        tvHookStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvHookStatus.setPadding(0, dp(5), 0, 0);
        headerBar.addView(tvHookStatus);

        shell.addView(headerBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        View headerDivider = new View(this);
        headerDivider.setBackgroundColor(Color.parseColor("#263447"));
        shell.addView(headerDivider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));

        // =====================================================================
        // Tab Content Container (4 Independent Scrollable Pages)
        // =====================================================================
        FrameLayout tabContainer = new FrameLayout(this);
        shell.addView(tabContainer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        tabPages[0] = buildOverviewTabPage();
        tabPages[1] = buildAgpsTabPage();
        tabPages[2] = buildHaTabPage();
        tabPages[3] = buildAppsTabPage();

        for (int i = 0; i < 4; i++) {
            tabPages[i].setVisibility(i == currentTabIndex ? View.VISIBLE : View.GONE);
            tabContainer.addView(tabPages[i], new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }

        // =====================================================================
        // Bottom Navigation Bar (4 Tabs: 總覽 / AGPS / HA / 小程式)
        // =====================================================================
        View navDivider = new View(this);
        navDivider.setBackgroundColor(Color.parseColor("#263447"));
        shell.addView(navDivider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));

        LinearLayout bottomNav = new LinearLayout(this);
        bottomNav.setOrientation(LinearLayout.HORIZONTAL);
        bottomNav.setBackgroundColor(Color.parseColor("#141C27"));
        bottomNav.setPadding(dp(8), dp(6), dp(8), dp(8));

        final String[] icons = new String[]{"🎛️", "🛰️", "💡", "🧩"};
        final String[] labels = new String[]{"總覽", "AGPS", "HA", "小程式"};

        for (int i = 0; i < 4; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setPadding(dp(4), dp(6), dp(4), dp(6));

            TextView tvIcon = new TextView(this);
            tvIcon.setText(icons[i]);
            tvIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            tvIcon.setGravity(Gravity.CENTER);
            item.addView(tvIcon);

            TextView tvLabel = new TextView(this);
            tvLabel.setText(labels[i]);
            tvLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            tvLabel.setGravity(Gravity.CENTER);
            tvLabel.setPadding(0, dp(2), 0, 0);
            item.addView(tvLabel);

            item.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectTab(idx, true);
                }
            });

            tabButtons[i] = item;
            tabIcons[i] = tvIcon;
            tabLabels[i] = tvLabel;

            LinearLayout.LayoutParams lpItem = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lpItem.setMargins(dp(3), 0, dp(3), 0);
            bottomNav.addView(item, lpItem);
        }

        shell.addView(bottomNav, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        setContentView(shell);
    }

    private ScrollView createTabScrollContainer(LinearLayout[] outRoot) {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#0F1419"));
        scroll.setFillViewport(true);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(22));
        scroll.addView(root);
        outRoot[0] = root;
        return scroll;
    }

    private TextView createSectionTitle(String text, String colorHex) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor(colorHex));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(4), 0, 0, dp(8));
        return tv;
    }

    private void selectTab(int index, boolean persist) {
        if (index < 0 || index >= 4) index = 0;
        currentTabIndex = index;

        for (int i = 0; i < 4; i++) {
            boolean active = (i == index);
            if (tabPages[i] != null) {
                tabPages[i].setVisibility(active ? View.VISIBLE : View.GONE);
            }
            if (tabButtons[i] != null) {
                if (active) {
                    GradientDrawable gd = new GradientDrawable();
                    gd.setColor(Color.parseColor("#1E2E42"));
                    gd.setCornerRadius(dp(12));
                    gd.setStroke(dp(1), Color.parseColor("#2E4A6B"));
                    tabButtons[i].setBackground(gd);
                } else {
                    tabButtons[i].setBackground(null);
                }
            }
            if (tabIcons[i] != null) {
                tabIcons[i].setAlpha(active ? 1.0f : 0.55f);
            }
            if (tabLabels[i] != null) {
                tabLabels[i].setTextColor(Color.parseColor(active ? "#4FC3F7" : "#78909C"));
                tabLabels[i].setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            }
        }

        if (persist) {
            try {
                getSafePrefs().edit().putInt(KEY_LAST_TAB, index).apply();
            } catch (Throwable ignored) {}
        }
    }

    // -------------------------------------------------------------------------
    // Tab 0: 總覽 / 核心 Hook 開關
    // -------------------------------------------------------------------------
    private ScrollView buildOverviewTabPage() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView scroll = createTabScrollContainer(holder);
        LinearLayout root = holder[0];

        root.addView(createSectionTitle("模組 Hook 功能開關 (即時生效)", "#80CBC4"));

        swWeather = new Switch(this);
        root.addView(createSwitchCard(
                "🌤️ 天氣同步修正 (Weather Hook)",
                "修復 Zepp OS 6 天氣封包結構與真實地點名稱提取 (支援 v24.1.1 原生與加強修正)",
                swWeather
        ));
        addSpacer(root, 10);

        swAgps = new Switch(this);
        root.addView(createSwitchCard(
                "🛰️ AGPS 星曆更新修正與選單 (GPS Hook)",
                "修復 Zepp OS 6 AGPS 傳輸延遲 (支援官方 ELPO 0x95~0x98 與 EPO 0x8C~0x8E 封裝)，並於「裝置 > 手環設定 > 設定」新增 AGPS 更新選單",
                swAgps
        ));
        addSpacer(root, 10);

        swBtUnlock = new Switch(this);
        root.addView(createSwitchCard(
                "🔓 小米 HyperOS 藍牙螢幕解鎖 (BT Unlock Hook)",
                "提供手機端雙模 GATT Server 模擬，並於「裝置 > 手環設定 > 設定」新增小米藍牙解鎖綁定選單",
                swBtUnlock
        ));
        addSpacer(root, 10);

        swVoipCall = new Switch(this);
        root.addView(createSwitchCard(
                "📞 VoIP 網路電話手錶通話修正 (VoIP Call Hook)",
                "修復 LINE / WhatsApp 等網路電話於手錶接聽時斷線或無聲問題，自動保護藍牙音訊路由與 HFP SCO 雙向語音通話",
                swVoipCall
        ));
        addSpacer(root, 10);

        swHaBridge = new Switch(this);
        root.addView(createSwitchCard(
                "💡 Home Assistant 電燈藍牙橋接 (Endpoint 0xA0)",
                "免安裝官方 Zepp App！讓手錶上的「HA 電燈」小程式透過 Notify 藍牙通道即時控制家中 Home Assistant 電燈",
                swHaBridge
        ));
        addSpacer(root, 10);

        swWhoscall = new Switch(this);
        root.addView(createSwitchCard(
                "🛡️ Whoscall 陌生來電辨識轉傳手錶 (HFP + Telecom)",
                "非聯絡人電信來電時，透過藍牙 HFP (+CLIP) 與系統 Telecom 將 Whoscall 辨識名稱／詐騙標籤直接顯示於手錶來電畫面與最近通話（需於 LSPosed 勾選 Whoscall 與 藍牙 作用域）",
                swWhoscall
        ));
        addSpacer(root, 10);

        swFwUpdateCheck = new Switch(this);
        root.addView(createSwitchCard(
                "🔔 官方韌體新版檢查與提醒 (免開 Zepp)",
                "每天自動向 Zepp 官方雲端比對手錶最新系統韌體（免安裝 Zepp、免填 Token 即可運作），發現新版時自動發送系統通知並顯示更新日誌",
                swFwUpdateCheck
        ));

        CompoundButton.OnCheckedChangeListener listener = new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                saveAndSyncConfig();
            }
        };
        swWeather.setOnCheckedChangeListener(listener);
        swAgps.setOnCheckedChangeListener(listener);
        swBtUnlock.setOnCheckedChangeListener(listener);
        swVoipCall.setOnCheckedChangeListener(listener);
        swHaBridge.setOnCheckedChangeListener(listener);
        swWhoscall.setOnCheckedChangeListener(listener);
        swFwUpdateCheck.setOnCheckedChangeListener(listener);

        addSpacer(root, 16);
        root.addView(createSectionTitle("📦 官方韌體更新檢查 (免 Zepp)", "#80CBC4"));

        LinearLayout fwCard = createCard("#18202C", "#2B3A4E");

        tvFwWatchInfo = new TextView(this);
        tvFwWatchInfo.setTextColor(Color.parseColor("#CFD8DC"));
        tvFwWatchInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvFwWatchInfo.setPadding(0, 0, 0, dp(4));
        fwCard.addView(tvFwWatchInfo);

        tvFwCheckStatus = new TextView(this);
        tvFwCheckStatus.setTextColor(Color.parseColor("#B0BEC5"));
        tvFwCheckStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvFwCheckStatus.setPadding(0, 0, 0, dp(10));
        fwCard.addView(tvFwCheckStatus);

        tvFwChangeLog = new TextView(this);
        tvFwChangeLog.setTextColor(Color.parseColor("#DCE775"));
        tvFwChangeLog.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvFwChangeLog.setPadding(dp(10), dp(8), dp(10), dp(8));
        GradientDrawable clBg = new GradientDrawable();
        clBg.setColor(Color.parseColor("#111923"));
        clBg.setCornerRadius(dp(8));
        clBg.setStroke(dp(1), Color.parseColor("#243344"));
        tvFwChangeLog.setBackground(clBg);
        tvFwChangeLog.setVisibility(View.GONE);
        LinearLayout.LayoutParams lpCl = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lpCl.bottomMargin = dp(10);
        fwCard.addView(tvFwChangeLog, lpCl);

        Button btnCheckFwNow = createStyledButton("🔍 立即檢查官方新版韌體", "#0277BD");
        btnCheckFwNow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runManualFirmwareCheck(false);
            }
        });
        fwCard.addView(btnCheckFwNow);

        addSpacer(fwCard, 8);

        Button btnPreviewFwLog = createStyledButton("📋 查看最新正式版更新日誌 (預覽)", "#37474F");
        btnPreviewFwLog.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runManualFirmwareCheck(true);
            }
        });
        fwCard.addView(btnPreviewFwLog);

        root.addView(fwCard);

        addSpacer(root, 16);
        root.addView(createSectionTitle("快速捷徑與測試", "#80CBC4"));

        LinearLayout quickCard = createCard("#18202C", "#2B3A4E");

        tvWhoscallLast = new TextView(this);
        tvWhoscallLast.setTextColor(Color.parseColor("#B0BEC5"));
        tvWhoscallLast.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvWhoscallLast.setPadding(0, 0, 0, dp(10));
        tvWhoscallLast.setVisibility(View.GONE);
        quickCard.addView(tvWhoscallLast);

        Button btnOpenSettingsOverview = createStyledButton("⚙️ 開啟 Notify「裝置 > 手環設定 > 設定」", "#37474F");
        btnOpenSettingsOverview.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openNotifyBandSettings();
            }
        });
        quickCard.addView(btnOpenSettingsOverview);

        addSpacer(quickCard, 10);

        Button btnTestWhoscall = createStyledButton("🧪 測試 Whoscall 來電辨識通道 (注入測試號碼 0987654321)", "#4527A0");
        btnTestWhoscall.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                long now = System.currentTimeMillis();
                String[] targets = new String[]{
                        "android",
                        WhoscallCallerIdBridge.BLUETOOTH_PACKAGE,
                        "com.mc.amazfit1",
                        "com.amazfit.balance2fix"
                };
                for (String pkg : targets) {
                    Intent test = new Intent(WhoscallCallerIdBridge.ACTION_WHOSCALL_CALLER_ID);
                    test.setPackage(pkg);
                    test.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
                    test.putExtra("phone", "0987654321");
                    test.putExtra("e164", "+886987654321");
                    test.putExtra("label", "⚠️ 推銷測試 (推銷)");
                    test.putExtra("type", "UNWANTED");
                    test.putExtra("is_spam", true);
                    test.putExtra("source", "self_test");
                    test.putExtra("ts", now);
                    BridgeIpc.sendReport(MainActivity.this, test);
                }
                if (tvWhoscallLast != null) {
                    tvWhoscallLast.setVisibility(View.VISIBLE);
                    tvWhoscallLast.setText("✅ 已發送測試辨識資料給 藍牙 HFP / Telecom / Notify (0987654321 → ⚠️ 推銷測試 (推銷))");
                    tvWhoscallLast.setTextColor(Color.parseColor("#81C784"));
                }
            }
        });
        quickCard.addView(btnTestWhoscall);
        root.addView(quickCard);

        return scroll;
    }

    // -------------------------------------------------------------------------
    // Tab 1: AGPS 衛星定位星曆
    // -------------------------------------------------------------------------
    private ScrollView buildAgpsTabPage() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView scroll = createTabScrollContainer(holder);
        LinearLayout root = holder[0];

        root.addView(createSectionTitle("AGPS 衛星定位星曆狀態與更新", "#80CBC4"));

        LinearLayout agpsCard = createCard("#18202C", "#2B3A4E");

        tvAgpsUpdate = new TextView(this);
        tvAgpsUpdate.setText("上次成功更新：讀取中...");
        tvAgpsUpdate.setTextColor(Color.WHITE);
        tvAgpsUpdate.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        agpsCard.addView(tvAgpsUpdate);

        tvAgpsExpire = new TextView(this);
        tvAgpsExpire.setText("AGPS 過期時間：讀取中...");
        tvAgpsExpire.setTextColor(Color.parseColor("#B0BEC5"));
        tvAgpsExpire.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tvAgpsExpire.setPadding(0, dp(6), 0, dp(10));
        agpsCard.addView(tvAgpsExpire);

        tvAgpsProgress = new TextView(this);
        tvAgpsProgress.setTextColor(Color.parseColor("#4FC3F7"));
        tvAgpsProgress.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvAgpsProgress.setPadding(0, 0, 0, dp(10));
        tvAgpsProgress.setVisibility(View.GONE);
        agpsCard.addView(tvAgpsProgress);

        Button btnOneClickElpo = createStyledButton("🚀 一鍵更新 AGPS (Zepp 官方 ELPO，自動回退 EPO)", "#1E88E5");
        btnOneClickElpo.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!swAgps.isChecked()) {
                    Toast.makeText(MainActivity.this, "請先到「總覽」分頁開啟「AGPS 星曆更新修正與選單」開關", Toast.LENGTH_SHORT).show();
                    return;
                }
                getSafePrefs().edit().putInt(KEY_AGPS_FORMAT, 5).apply();
                tvAgpsProgress.setVisibility(View.VISIBLE);
                tvAgpsProgress.setText("⏳ 正在通知 Notify 背景下載最新 Zepp 官方 ELPO 星曆（無 Token 自動改 EPO）...");
                Intent intent = new Intent(ACTION_ONE_CLICK_AGPS);
                intent.setPackage("com.mc.amazfit1");
                intent.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
                intent.putExtra(KEY_AGPS_FORMAT, 5);
                sendWithReceipt(intent, false);
            }
        });
        agpsCard.addView(btnOneClickElpo);

        addSpacer(agpsCard, 10);

        Button btnOneClickEpo = createStyledButton("🛰️ 一鍵更新 AGPS (FreeMyBand EPO，免 Token)", "#00897B");
        btnOneClickEpo.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!swAgps.isChecked()) {
                    Toast.makeText(MainActivity.this, "請先到「總覽」分頁開啟「AGPS 星曆更新修正與選單」開關", Toast.LENGTH_SHORT).show();
                    return;
                }
                getSafePrefs().edit().putInt(KEY_AGPS_FORMAT, 2).apply();
                tvAgpsProgress.setVisibility(View.VISIBLE);
                tvAgpsProgress.setText("⏳ 正在通知 Notify 背景下載最新 FreeMyBand EPO 星曆並高速傳送至手錶...");
                Intent intent = new Intent(ACTION_ONE_CLICK_AGPS);
                intent.setPackage("com.mc.amazfit1");
                intent.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
                intent.putExtra(KEY_AGPS_FORMAT, 2);
                sendWithReceipt(intent, false);
            }
        });
        agpsCard.addView(btnOneClickEpo);

        addSpacer(agpsCard, 10);

        Button btnOpenSettings = createStyledButton("⚙️ 開啟 Notify「裝置 > 手環設定 > 設定」", "#37474F");
        btnOpenSettings.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openNotifyBandSettings();
            }
        });
        agpsCard.addView(btnOpenSettings);

        root.addView(agpsCard);

        addSpacer(root, 14);

        LinearLayout tipCard = createCard("#151D28", "#243244");
        TextView tvTip = new TextView(this);
        tvTip.setText("💡 說明\n"
                + "• Balance 2 (Zepp OS 6, Airoha GNSS) 支援 ELPO (0x95~0x98) 與 EPO (0x8C~0x8E)，硬體不支援舊版 Broadcom LTO (0x8B)。\n"
                + "• ELPO 為達發 (Airoha) 新一代四星系獨立星曆（GPS/GLONASS/Galileo/北斗），官方 Zepp App 優先採用；需先於「小程式」分頁完成 Zepp Token 讀取，未設定或失敗時會自動無縫回退至 EPO。\n"
                + "• 本模組會自動略過舊版 600ms/包 限速並修正 12% 寫入卡住問題，完整傳送約需數秒。");
        tvTip.setTextColor(Color.parseColor("#90A4AE"));
        tvTip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tipCard.addView(tvTip);
        root.addView(tipCard);

        return scroll;
    }

    // -------------------------------------------------------------------------
    // Tab 2: Home Assistant 智慧家庭 + 內建 HA 電燈小程式安裝
    // -------------------------------------------------------------------------
    private ScrollView buildHaTabPage() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView scroll = createTabScrollContainer(holder);
        LinearLayout root = holder[0];

        root.addView(createSectionTitle("Home Assistant 區域網路電燈設定", "#80CBC4"));

        LinearLayout haCard = createCard("#18202C", "#2B3A4E");

        TextView lblHaUrl = new TextView(this);
        lblHaUrl.setText("Home Assistant 網址 (例：http://192.168.1.100:8123)");
        lblHaUrl.setTextColor(Color.parseColor("#CFD8DC"));
        lblHaUrl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        haCard.addView(lblHaUrl);

        etHaUrl = createStyledInput("http://192.168.1.100:8123", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        haCard.addView(etHaUrl);
        addSpacer(haCard, 10);

        TextView lblHaToken = new TextView(this);
        lblHaToken.setText("長期存取權杖 (Long-Lived Access Token)");
        lblHaToken.setTextColor(Color.parseColor("#CFD8DC"));
        lblHaToken.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        haCard.addView(lblHaToken);

        etHaToken = createStyledInput("貼上 HA 個人檔案 > 安全性建立的 Token", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        haCard.addView(etHaToken);
        addSpacer(haCard, 10);

        TextView lblHaFilter = new TextView(this);
        lblHaFilter.setText("電燈篩選關鍵字 (選填，逗號分隔，空白代表顯示全部 light.*)");
        lblHaFilter.setTextColor(Color.parseColor("#CFD8DC"));
        lblHaFilter.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        haCard.addView(lblHaFilter);

        etHaFilter = createStyledInput("例：客廳, 臥室, light.desk (留空顯示全部)", InputType.TYPE_CLASS_TEXT);
        haCard.addView(etHaFilter);
        addSpacer(haCard, 12);

        tvHaTestResult = new TextView(this);
        tvHaTestResult.setTextColor(Color.parseColor("#B0BEC5"));
        tvHaTestResult.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvHaTestResult.setPadding(0, 0, 0, dp(10));
        tvHaTestResult.setVisibility(View.GONE);
        haCard.addView(tvHaTestResult);

        Button btnSaveHa = createStyledButton("💾 儲存並即時同步 HA 設定至 Notify", "#2E7D32");
        btnSaveHa.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String normalized = normalizeHaUrl(etHaUrl.getText().toString());
                etHaUrl.setText(normalized);
                saveAndSyncConfig();
                if (tvHaTestResult != null) {
                    tvHaTestResult.setVisibility(View.VISIBLE);
                    tvHaTestResult.setText("✅ 已儲存並同步至 Notify！可在手錶開啟「HA 電燈」測試。");
                    tvHaTestResult.setTextColor(Color.parseColor("#81C784"));
                }
            }
        });
        haCard.addView(btnSaveHa);

        addSpacer(haCard, 10);

        Button btnTestHa = createStyledButton("🔍 測試 HA 連線並預覽電燈清單", "#0277BD");
        btnTestHa.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                testHomeAssistantConnection();
            }
        });
        haCard.addView(btnTestHa);

        root.addView(haCard);

        addSpacer(root, 16);
        root.addView(createSectionTitle("HA 電燈手錶小程式 (內建 Balance 2 專用)", "#80CBC4"));

        LinearLayout haZpkCard = createCard("#18202C", "#2B3A4E");

        TextView tvHaZpkInfo = new TextView(this);
        tvHaZpkInfo.setText("採用官方 Zepp DfuV5 安全協定 (FIRMWARE_LITE_APP 0xA0)，僅寫入小程式沙盒分區，可直接安裝內建「HA 電燈」(AppID 1066510) 到 Balance 2。");
        tvHaZpkInfo.setTextColor(Color.parseColor("#B0BEC5"));
        tvHaZpkInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvHaZpkInfo.setPadding(0, 0, 0, dp(10));
        haZpkCard.addView(tvHaZpkInfo);

        tvHaZpkProgress = new TextView(this);
        tvHaZpkProgress.setTextColor(Color.parseColor("#4FC3F7"));
        tvHaZpkProgress.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvHaZpkProgress.setPadding(0, 0, 0, dp(10));
        tvHaZpkProgress.setVisibility(View.GONE);
        haZpkCard.addView(tvHaZpkProgress);

        Button btnInstallBundledHa = createStyledButton("📲 一鍵安裝內建「HA 電燈」手錶小程式 (Balance 2)", "#00897B");
        btnInstallBundledHa.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                installBundledHaLightsZpk();
            }
        });
        haZpkCard.addView(btnInstallBundledHa);

        root.addView(haZpkCard);

        return scroll;
    }

    // -------------------------------------------------------------------------
    // Tab 3: 手錶小程式管理 (自訂 .zpk 安裝 + 名稱與縮圖修復)
    // -------------------------------------------------------------------------
    private ScrollView buildAppsTabPage() {
        LinearLayout[] holder = new LinearLayout[1];
        ScrollView scroll = createTabScrollContainer(holder);
        LinearLayout root = holder[0];

        root.addView(createSectionTitle("自訂手錶小程式安裝器 (官方 Zepp DfuV5 安全協定)", "#80CBC4"));

        LinearLayout zpkCard = createCard("#18202C", "#2B3A4E");

        TextView tvZpkInfo = new TextView(this);
        tvZpkInfo.setText("採用官方 Zepp App 同款 DfuV5 協定 (0xD0~0xD6 + FIRMWARE_LITE_APP 0xA0)，僅寫入手錶小程式沙盒分區，傳輸前強制驗證 app.json / app.bin 與 CRC32 並封鎖任何系統韌體，絕不會導致變磚。");
        tvZpkInfo.setTextColor(Color.parseColor("#B0BEC5"));
        tvZpkInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvZpkInfo.setPadding(0, 0, 0, dp(12));
        zpkCard.addView(tvZpkInfo);

        tvZpkProgress = new TextView(this);
        tvZpkProgress.setTextColor(Color.parseColor("#4FC3F7"));
        tvZpkProgress.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tvZpkProgress.setPadding(0, 0, 0, dp(10));
        tvZpkProgress.setVisibility(View.GONE);
        zpkCard.addView(tvZpkProgress);

        Button btnPickCustomZpk = createStyledButton("📂 選擇其他 .zpk 手錶小程式安裝 (安全驗證)", "#455A64");
        btnPickCustomZpk.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    pick.addCategory(Intent.CATEGORY_OPENABLE);
                    pick.setType("*/*");
                    startActivityForResult(pick, REQ_PICK_ZPK);
                } catch (Throwable t) {
                    Toast.makeText(MainActivity.this, "無法開啟檔案選擇器: " + t.getMessage(), Toast.LENGTH_SHORT).show();
                }
            }
        });
        zpkCard.addView(btnPickCustomZpk);

        root.addView(zpkCard);

        addSpacer(root, 16);

        root.addView(createSectionTitle("手錶小程式名稱與縮圖修復 (裝置 > 應用程式)", "#CE93D8"));

        LinearLayout appMetaCard = createCard("#18202C", "#2B3A4E");

        TextView tvAppMetaInfo = new TextView(this);
        tvAppMetaInfo.setText("• 透過本模組安裝的 .zpk（含內建 HA 電燈 1066510）會自動解析名稱與縮圖並轉換為 PNG，免填 Token。\n• 官方 Zepp 商店小程式需填入 Zepp apptoken 才能向官方商店抓取真實名稱與縮圖（抓取後自動本地快取）。");
        tvAppMetaInfo.setTextColor(Color.parseColor("#B0BEC5"));
        tvAppMetaInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvAppMetaInfo.setPadding(0, 0, 0, dp(10));
        appMetaCard.addView(tvAppMetaInfo);

        TextView lblZeppToken = new TextView(this);
        lblZeppToken.setText("Zepp 官方帳號 apptoken (選填)");
        lblZeppToken.setTextColor(Color.parseColor("#CFD8DC"));
        lblZeppToken.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        appMetaCard.addView(lblZeppToken);

        etZeppToken = createStyledInput("可按下方「一鍵讀取 (Root)」或手動貼上 apptoken", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        appMetaCard.addView(etZeppToken);
        addSpacer(appMetaCard, 10);

        Button btnReadZeppToken = createStyledButton("🔑 一鍵從 Zepp App 讀取 apptoken (Root)", "#6A1B9A");
        btnReadZeppToken.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                readZeppTokenViaRoot();
            }
        });
        appMetaCard.addView(btnReadZeppToken);
        addSpacer(appMetaCard, 8);

        Button btnTestZeppToken = createStyledButton("🔍 測試 Token 並查詢官方小程式名稱", "#0277BD");
        btnTestZeppToken.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                testZeppTokenAndLookup();
            }
        });
        appMetaCard.addView(btnTestZeppToken);
        addSpacer(appMetaCard, 10);

        tvZeppTokenResult = new TextView(this);
        tvZeppTokenResult.setTextColor(Color.parseColor("#B0BEC5"));
        tvZeppTokenResult.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvZeppTokenResult.setPadding(0, 0, 0, dp(10));
        tvZeppTokenResult.setVisibility(View.GONE);
        appMetaCard.addView(tvZeppTokenResult);

        TextView lblCustomNames = new TextView(this);
        lblCustomNames.setText("自訂小程式名稱對照表 (選填，每行一筆 AppID=名稱)");
        lblCustomNames.setTextColor(Color.parseColor("#CFD8DC"));
        lblCustomNames.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        appMetaCard.addView(lblCustomNames);

        etCustomAppNames = createStyledInput("例：\n1049670=我的小程式\n1052426=計時器", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        etCustomAppNames.setMinLines(3);
        etCustomAppNames.setGravity(Gravity.TOP | Gravity.START);
        appMetaCard.addView(etCustomAppNames);
        addSpacer(appMetaCard, 10);

        Button btnSaveAppMeta = createStyledButton("💾 儲存並同步小程式名稱設定至 Notify", "#2E7D32");
        btnSaveAppMeta.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveAndSyncConfig();
                if (tvZeppTokenResult != null) {
                    tvZeppTokenResult.setVisibility(View.VISIBLE);
                    tvZeppTokenResult.setText("✅ 已儲存並同步！重新進入 Notify「裝置 > 應用程式」即可看到名稱與縮圖。");
                    tvZeppTokenResult.setTextColor(Color.parseColor("#81C784"));
                }
            }
        });
        appMetaCard.addView(btnSaveAppMeta);

        root.addView(appMetaCard);

        return scroll;
    }

    private void openNotifyBandSettings() {
        try {
            broadcastConfigToNotify(false);
            Intent openBs = new Intent("com.amazfit.balance2fix.OPEN_BAND_SETTINGS");
            openBs.setPackage("com.mc.amazfit1");
            openBs.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
            sendBroadcast(openBs);
        } catch (Throwable t) {
            Toast.makeText(MainActivity.this, "無法開啟 BandSettingsActivity: " + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void readZeppTokenViaRoot() {
        if (tvZeppTokenResult != null) {
            tvZeppTokenResult.setVisibility(View.VISIBLE);
            tvZeppTokenResult.setText("⏳ 正在透過 Root 解密讀取 Zepp App (hm_id_sdk_android MMKV) 與本機小程式快取...");
            tvZeppTokenResult.setTextColor(Color.parseColor("#4FC3F7"));
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                String foundToken = null;
                String foundUid = null;
                String foundApiHost = null;
                int importedLocalApps = 0;
                String errMsg = null;
                try {
                    // 0. Verify su availability & permission first so errors are crystal clear
                    StringBuilder suErr = new StringBuilder();
                    byte[] idOut = runRootCommandBytes("id", suErr);
                    if (idOut == null || !new String(idOut, StandardCharsets.UTF_8).contains("uid=0")) {
                        errMsg = "Root 權限未授予（請在 KernelSU / Magisk 授予本 App 超級使用者權限）。"
                                + (suErr.length() > 0 ? (" [" + suErr.toString().trim() + "]") : "");
                    } else {
                        // 1. Primary (Zepp v8/v9+): AES-128-CFB128 encrypted MMKV at files/mmkv/hm_id_sdk_android
                        // Use --mount-master + /data_mirror/data_ce/null/0 fallback for Android 13-16 App Data Isolation!
                        byte[] mmkvBin = readZeppRootFileBytes("files/mmkv/hm_id_sdk_android");
                        byte[] mmkvCrc = readZeppRootFileBytes("files/mmkv/hm_id_sdk_android.crc");
                        if (mmkvBin != null && mmkvBin.length > 8 && mmkvCrc != null && mmkvCrc.length >= 28) {
                            int actualSize = (mmkvBin[0] & 0xFF)
                                    | ((mmkvBin[1] & 0xFF) << 8)
                                    | ((mmkvBin[2] & 0xFF) << 16)
                                    | ((mmkvBin[3] & 0xFF) << 24);
                            if (actualSize > 0 && actualSize <= mmkvBin.length - 4) {
                                byte[] key = "huami_kv_persist".getBytes(StandardCharsets.UTF_8);
                                byte[] iv = java.util.Arrays.copyOfRange(mmkvCrc, 12, 28);
                                byte[] plain = decryptAes128Cfb128(mmkvBin, 4, actualSize, key, iv);
                                String dump = new String(plain, StandardCharsets.UTF_8);
                                foundToken = extractAppTokenFromDump(dump);
                                foundUid = extractUserIdFromDump(dump);
                                foundApiHost = extractMifitHostFromDump(dump);
                            }
                        }

                        // 2. Fallback (older Zepp): plaintext shared_prefs/hm_id_sdk_android.xml
                        if (foundToken == null || foundToken.isEmpty()) {
                            byte[] xmlBytes = readZeppRootFileBytes("shared_prefs/hm_id_sdk_android.xml");
                            if (xmlBytes != null && xmlBytes.length > 0) {
                                String dump = new String(xmlBytes, StandardCharsets.UTF_8);
                                foundToken = extractAppTokenFromDump(dump);
                                if (foundUid == null) foundUid = extractUserIdFromDump(dump);
                            }
                        }

                        // 3. Also import local Zepp light_app_store device.zip icons & names (pre-installed system apps like Weather/SunMoon/AmazHA)
                        importedLocalApps = scanAndImportZeppLocalAppsViaRoot();

                        if (foundToken == null || foundToken.isEmpty()) {
                            errMsg = "找不到 app_token（mmkvBin=" + (mmkvBin != null ? mmkvBin.length : 0)
                                    + "B, mmkvCrc=" + (mmkvCrc != null ? mmkvCrc.length : 0)
                                    + "B；請確認已登入官方 Zepp App）。";
                        }
                    }
                } catch (Throwable t) {
                    errMsg = "Root 讀取失敗：" + t.getClass().getSimpleName() + ": " + t.getMessage();
                }
                final String tok = foundToken;
                final String uid = foundUid != null ? foundUid : "";
                final String apiHost = foundApiHost != null ? foundApiHost : "";
                final int localCount = importedLocalApps;
                final String err = errMsg;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (tok != null && !tok.isEmpty()) {
                            if (etZeppToken != null) etZeppToken.setText(tok);
                            credentials().edit()
                                    .putString(KEY_ZEPP_APP_TOKEN, tok)
                                    .putString(KEY_ZEPP_USER_ID, uid)
                                    .putString(KEY_ZEPP_API_HOST, apiHost)
                                    .apply();
                            saveAndSyncConfig();
                            if (tvZeppTokenResult != null) {
                                String extra = (uid.isEmpty() ? "" : (" | uid=" + uid))
                                        + (apiHost.isEmpty() ? "" : (" | " + apiHost))
                                        + (localCount > 0 ? ("\n📦 已同步 " + localCount + " 個 Zepp 本機快取小程式名稱與縮圖") : "");
                                tvZeppTokenResult.setText("✅ 成功讀取 Zepp apptoken" + extra + "\n⏳ 正在自動測試雲端查詢...");
                                tvZeppTokenResult.setTextColor(Color.parseColor("#81C784"));
                            }
                            testZeppTokenAndLookup();
                        } else if (tvZeppTokenResult != null) {
                            String extra = localCount > 0 ? ("\n📦 已同步 " + localCount + " 個 Zepp 本機快取小程式。") : "";
                            tvZeppTokenResult.setText("❌ " + err + extra);
                            tvZeppTokenResult.setTextColor(Color.parseColor("#FF8A80"));
                        }
                    }
                });
            }
        }, "ZeppToken-Root").start();
    }

    /**
     * Pure AES-128-CFB128 decryption implemented on top of AES/ECB/NoPadding.
     * Works identically on every Android Conscrypt/BoringSSL and JVM build (matches MMKV OpenSSL AES_cfb128_encrypt).
     */
    private static byte[] decryptAes128Cfb128(byte[] data, int offset, int length, byte[] key, byte[] iv) throws Exception {
        javax.crypto.Cipher ecb = javax.crypto.Cipher.getInstance("AES/ECB/NoPadding");
        ecb.init(javax.crypto.Cipher.ENCRYPT_MODE, new javax.crypto.spec.SecretKeySpec(key, "AES"));
        byte[] feedback = java.util.Arrays.copyOf(iv, 16);
        byte[] out = new byte[length];
        int pos = 0;
        while (pos < length) {
            byte[] keystream = ecb.doFinal(feedback);
            int chunk = Math.min(16, length - pos);
            for (int i = 0; i < chunk; i++) {
                byte ct = data[offset + pos + i];
                out[pos + i] = (byte) (ct ^ keystream[i]);
                feedback[i] = ct;
            }
            pos += chunk;
        }
        return out;
    }

    private int scanAndImportZeppLocalAppsViaRoot() {
        try {
            JSONArray bundle = new JSONArray();
            java.util.Set<Integer> seenAppIds = new java.util.HashSet<>();

            // 1. Scan local Zepp light_app_store/*/device.zip (offline icons + i18n names)
            byte[] listOut = runRootCommandBytes(
                    "find /data/data/com.huami.watch.hmwatchmanager/files/light_app_store /data_mirror/data_ce/null/0/com.huami.watch.hmwatchmanager/files/light_app_store -name device.zip 2>/dev/null | head -n 40",
                    null);
            if (listOut != null && listOut.length > 0) {
                String[] paths = new String(listOut, StandardCharsets.UTF_8).split("\\r?\\n");
                for (String p : paths) {
                    String trimmed = p.trim();
                    if (trimmed.isEmpty() || !trimmed.endsWith("device.zip")) continue;
                    byte[] devZip = readRootFileBytes(trimmed);
                    if (devZip == null || devZip.length < 32) continue;
                    JSONObject item = ZeppAppMetadataManager.extractCompactMetaFromDeviceZip(devZip);
                    if (item != null && seenAppIds.add(item.optInt("appId", 0))) {
                        bundle.put(item);
                    }
                }
            }

            // 2. Also read Zepp's watch-face Room SQLite DB (InstalledProductInfo table) for system apps without device.zip (e.g. 1049670 World Clock, 1047865 HRV)
            importInstalledProductsFromZeppDb(bundle, seenAppIds);

            if (bundle.length() > 0) {
                Intent intent = new Intent(ACTION_IMPORT_APP_META_BUNDLE);
                intent.setPackage("com.mc.amazfit1");
                intent.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
                intent.putExtra("meta_bundle_json", bundle.toString());
                sendBroadcast(intent);
                return bundle.length();
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    private void importInstalledProductsFromZeppDb(JSONArray bundle, java.util.Set<Integer> seenAppIds) {
        java.io.File tmpDb = new java.io.File(getCacheDir(), "zepp_wf_tmp.db");
        java.io.File tmpWal = new java.io.File(getCacheDir(), "zepp_wf_tmp.db-wal");
        java.io.File tmpShm = new java.io.File(getCacheDir(), "zepp_wf_tmp.db-shm");
        android.database.sqlite.SQLiteDatabase db = null;
        try {
            byte[] dbBytes = readZeppRootFileBytes("databases/watch-face");
            if (dbBytes == null || dbBytes.length < 1024) return;
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(tmpDb)) {
                fos.write(dbBytes);
            }
            byte[] walBytes = readZeppRootFileBytes("databases/watch-face-wal");
            if (walBytes != null && walBytes.length > 0) {
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(tmpWal)) {
                    fos.write(walBytes);
                }
            } else if (tmpWal.exists()) {
                tmpWal.delete();
            }
            byte[] shmBytes = readZeppRootFileBytes("databases/watch-face-shm");
            if (shmBytes != null && shmBytes.length > 0) {
                try (java.io.FileOutputStream fos = new java.io.FileOutputStream(tmpShm)) {
                    fos.write(shmBytes);
                }
            } else if (tmpShm.exists()) {
                tmpShm.delete();
            }
            db = android.database.sqlite.SQLiteDatabase.openDatabase(
                    tmpDb.getAbsolutePath(), null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY);
            android.database.Cursor c = db.rawQuery(
                    "SELECT appId, name, brief_description, image FROM InstalledProductInfo WHERE appId > 0", null);
            try {
                while (c.moveToNext()) {
                    int appId = c.getInt(0);
                    String name = c.isNull(1) ? "" : c.getString(1).trim();
                    String desc = c.isNull(2) ? "" : c.getString(2).trim();
                    String img = c.isNull(3) ? "" : c.getString(3).trim();
                    if (appId > 0 && (!name.isEmpty() || !img.isEmpty()) && seenAppIds.add(appId)) {
                        JSONObject item = new JSONObject();
                        item.put("appId", appId);
                        item.put("name", name);
                        item.put("desc", desc);
                        item.put("iconUrl", img);
                        bundle.put(item);
                    }
                }
            } finally {
                c.close();
            }
        } catch (Throwable ignored) {
        } finally {
            if (db != null) {
                try { db.close(); } catch (Throwable ignored) {}
            }
            if (tmpDb.exists()) tmpDb.delete();
            if (tmpWal.exists()) tmpWal.delete();
            if (tmpShm.exists()) tmpShm.delete();
        }
    }

    private static byte[] readZeppRootFileBytes(String relPath) {
        String[] roots = new String[]{
                "/data/data/com.huami.watch.hmwatchmanager/",
                "/data/user/0/com.huami.watch.hmwatchmanager/",
                "/data_mirror/data_ce/null/0/com.huami.watch.hmwatchmanager/"
        };
        for (String root : roots) {
            byte[] data = readRootFileBytes(root + relPath);
            if (data != null && data.length > 0) {
                return data;
            }
        }
        return null;
    }

    private static byte[] runRootCommandBytes(String cmd, StringBuilder errOut) {
        // CRITICAL: On Android 13-16 with KernelSU/Magisk App Data Isolation, apps run in an isolated
        // mount namespace where other apps' /data/data/<pkg> is hidden unless --mount-master (-M/-mm) is used!
        String[][] invocations = new String[][]{
                {"su", "--mount-master", "-c", cmd},
                {"/system/bin/su", "--mount-master", "-c", cmd},
                {"su", "-mm", "-c", cmd},
                {"su", "-c", cmd},
                {"/system/bin/su", "-c", cmd}
        };
        for (String[] argv : invocations) {
            try {
                Process proc = Runtime.getRuntime().exec(argv);
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                try (InputStream is = proc.getInputStream()) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = is.read(buf)) > 0) {
                        bos.write(buf, 0, n);
                        if (bos.size() > 4 * 1024 * 1024) break;
                    }
                }
                if (errOut != null) {
                    try (InputStream es = proc.getErrorStream()) {
                        byte[] buf = new byte[1024];
                        int n = es.read(buf);
                        if (n > 0 && errOut.length() == 0) {
                            errOut.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                        }
                    } catch (Throwable ignored) {
                    }
                }
                int rc = proc.waitFor();
                if (rc == 0 && bos.size() > 0) {
                    return bos.toByteArray();
                }
            } catch (Throwable t) {
                if (errOut != null && errOut.length() == 0) {
                    errOut.append(t.getMessage());
                }
            }
        }
        return null;
    }

    private static byte[] readRootFileBytes(String path) {
        return runRootCommandBytes("cat '" + path + "'", null);
    }

    private static String extractAppTokenFromDump(String dump) {
        if (dump == null || dump.isEmpty()) return null;
        // Pattern 1 (Primary for Zepp MMKV JSON): "app_token":"VALUE" or &quot;app_token&quot;:&quot;VALUE&quot;
        java.util.regex.Matcher mJson = java.util.regex.Pattern
                .compile("(?i)(?:\"|&quot;)app_?token(?:\"|&quot;)\\s*:\\s*(?:\"|&quot;)([^\"&\\s]{16,})(?:\"|&quot;)")
                .matcher(dump);
        if (mJson.find()) return mJson.group(1).trim();
        // Pattern 2 (Fallback for legacy XML): <string name="...app_token...">VALUE</string>
        java.util.regex.Matcher mXml = java.util.regex.Pattern
                .compile("(?i)<string[^>]*app_?token[^>]*>([^<\\s]{16,})</string>")
                .matcher(dump);
        if (mXml.find()) return mXml.group(1).trim();
        return null;
    }

    private static String extractUserIdFromDump(String dump) {
        if (dump == null || dump.isEmpty()) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)\"user_id\"\\s*:\\s*\"?([0-9]{5,})\"?")
                .matcher(dump);
        return m.find() ? m.group(1).trim() : null;
    }

    private static String extractMifitHostFromDump(String dump) {
        if (dump == null || dump.isEmpty()) return null;
        // Look for account regional CNAME like api-mifit-cn3.zepp.com / api-mifit-us2.zepp.com
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("api-mifit-[a-zA-Z0-9\\-]+\\.zepp\\.com")
                .matcher(dump);
        if (m.find()) return "https://" + m.group(0);
        return "https://api-mifit.zepp.com";
    }

    private void testZeppTokenAndLookup() {
        final String token = etZeppToken != null ? etZeppToken.getText().toString().trim() : "";
        if (token.isEmpty()) {
            if (tvZeppTokenResult != null) {
                tvZeppTokenResult.setVisibility(View.VISIBLE);
                tvZeppTokenResult.setText("⚠️ 請先填入 Zepp apptoken 或按「一鍵讀取 (Root)」。");
                tvZeppTokenResult.setTextColor(Color.parseColor("#FFB74D"));
            }
            return;
        }
        final String uid = credentials().getString(KEY_ZEPP_USER_ID, "");
        final String apiHost = credentials().getString(KEY_ZEPP_API_HOST, "");
        saveAndSyncConfig();
        if (tvZeppTokenResult != null) {
            tvZeppTokenResult.setVisibility(View.VISIBLE);
            tvZeppTokenResult.setText("⏳ 正在向官方 Zepp 商店查詢小程式名稱與縮圖"
                    + (apiHost.isEmpty() ? "" : (" (" + apiHost + ")")) + "...");
            tvZeppTokenResult.setTextColor(Color.parseColor("#4FC3F7"));
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final java.util.List<Integer> sampleIds = java.util.Arrays.asList(
                        1049670, 1047865, 1109730, 1109731, 1001129, 1000025, 1116854);
                final java.util.Map<Integer, ZeppAppMetadataManager.AppMeta> map =
                        ZeppAppMetadataManager.queryZeppStoreBatch(sampleIds, token, uid, apiHost);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (tvZeppTokenResult == null) return;
                        if (map.isEmpty()) {
                            String hint = uid.isEmpty()
                                    ? "缺少 Zepp user_id，請先按上方「🔑 一鍵從 Zepp App 讀取 apptoken (Root)」自動取得 apptoken 與 userid。"
                                    : "查詢無結果（可能 apptoken 已過期或輸入的是 BLE Auth Key 而非 208 字元 Zepp apptoken）。請按「一鍵讀取 (Root)」重新取得。";
                            tvZeppTokenResult.setText("❌ " + hint);
                            tvZeppTokenResult.setTextColor(Color.parseColor("#FF8A80"));
                        } else {
                            StringBuilder sb = new StringBuilder("✅ 雲端查詢成功！共查到 " + map.size() + " 個官方小程式：\n");
                            for (ZeppAppMetadataManager.AppMeta m : map.values()) {
                                sb.append("• ").append(m.appId).append(" → ").append(m.name)
                                        .append(m.iconUrl.isEmpty() ? "" : " [有縮圖]").append('\n');
                            }
                            sb.append("重新進入 Notify「裝置 > 應用程式」即可看到完整名稱與圖示。");
                            tvZeppTokenResult.setText(sb.toString().trim());
                            tvZeppTokenResult.setTextColor(Color.parseColor("#81C784"));
                        }
                    }
                });
            }
        }, "ZeppToken-Test").start();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_ZPK && resultCode == RESULT_OK && data != null && data.getData() != null) {
            final android.net.Uri uri = data.getData();
            installZpkFromUri(uri);
        }
    }

    private void installBundledHaLightsZpk() {
        setZpkStatus("⏳ 正在讀取內建 HA_Lights_Balance2.zpk 並執行安全檢查...", "#4FC3F7");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try (InputStream is = getAssets().open("HA_Lights_Balance2.zpk")) {
                    byte[] rawBytes = readAllBytes(is, 4 * 1024 * 1024);
                    validateAndDispatchZpk(rawBytes, "HA 電燈 (內建)");
                } catch (final Throwable t) {
                    setZpkStatusOnUi("❌ 讀取內建 .zpk 失敗：" + t.getMessage(), "#FF8A80");
                }
            }
        }, "ZPK-Bundled").start();
    }

    private void installZpkFromUri(final android.net.Uri uri) {
        setZpkStatus("⏳ 正在讀取選擇的檔案並執行官方小程式格式驗證...", "#4FC3F7");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try (InputStream is = getContentResolver().openInputStream(uri)) {
                    if (is == null) {
                        setZpkStatusOnUi("❌ 無法開啟所選檔案串流", "#FF8A80");
                        return;
                    }
                    byte[] rawBytes = readAllBytes(is, 4 * 1024 * 1024);
                    validateAndDispatchZpk(rawBytes, "自訂 .zpk");
                } catch (final Throwable t) {
                    setZpkStatusOnUi("❌ 讀取檔案失敗：" + t.getMessage(), "#FF8A80");
                }
            }
        }, "ZPK-Custom").start();
    }

    private void validateAndDispatchZpk(byte[] rawBytes, String sourceLabel) throws Exception {
        if (rawBytes == null || rawBytes.length < 64
                || rawBytes[0] != 0x50 || rawBytes[1] != 0x4B || rawBytes[2] != 0x03 || rawBytes[3] != 0x04) {
            setZpkStatusOnUi("❌ 檔案無效：不是標準 ZIP / .zpk 壓縮格式", "#FF8A80");
            return;
        }

        // 1. Extract device.zip if this is an outer .zpk (or accept direct device.zip containing app.json)
        byte[] deviceZipBytes = null;
        boolean directHasAppJson = false;
        try (java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(rawBytes))) {
            java.util.zip.ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) {
                String name = ze.getName();
                if ("device.zip".equals(name)) {
                    deviceZipBytes = readAllBytes(zis, 4 * 1024 * 1024);
                    break;
                } else if ("app.json".equals(name)) {
                    directHasAppJson = true;
                }
            }
        }
        if (deviceZipBytes == null) {
            if (directHasAppJson) {
                deviceZipBytes = rawBytes;
            } else {
                setZpkStatusOnUi("❌ 格式檢查未通過：找不到 device.zip 或 app.json（若是 .zab 請先改選 .zpk）", "#FF8A80");
                return;
            }
        }

        // 2. Strict Anti-Brick Safety Check on device.zip BEFORE sending to Notify
        boolean hasAppJson = false;
        boolean hasAppBin = false;
        String appJsonText = null;
        try (java.util.zip.ZipInputStream zis = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(deviceZipBytes))) {
            java.util.zip.ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) {
                String name = ze.getName();
                String low = name.toLowerCase(Locale.ROOT);
                if (low.startsWith("meta/") || low.endsWith(".fw") || low.contains("firmware.bin") || low.contains("bootloader")) {
                    setZpkStatusOnUi("🛡️ 安全封鎖：偵測到系統韌體檔案 (" + name + ")，已拒絕傳輸以保護手錶！", "#FF8A80");
                    return;
                }
                if ("app.json".equals(name)) {
                    hasAppJson = true;
                    appJsonText = new String(readAllBytes(zis, 128 * 1024), StandardCharsets.UTF_8);
                } else if ("app.bin".equals(name)) {
                    hasAppBin = true;
                }
            }
        }

        if (!hasAppJson || !hasAppBin || appJsonText == null) {
            setZpkStatusOnUi("❌ 格式檢查未通過：device.zip 缺少 app.json 或 app.bin", "#FF8A80");
            return;
        }

        JSONObject rootJson = new JSONObject(appJsonText);
        JSONObject appNode = rootJson.optJSONObject("app");
        String appType = appNode != null ? appNode.optString("appType", "") : "";
        int appId = appNode != null ? appNode.optInt("appId", 0) : 0;
        String appName = appNode != null ? appNode.optString("appName", sourceLabel) : sourceLabel;
        if (!"app".equalsIgnoreCase(appType) || appId <= 0) {
            setZpkStatusOnUi("❌ 安全檢查未通過：appType=" + appType + ", appId=" + appId + "（僅允許標準小程式 app）", "#FF8A80");
            return;
        }
        if (deviceZipBytes.length > 450 * 1024) {
            setZpkStatusOnUi("❌ device.zip 過大 (" + (deviceZipBytes.length / 1024) + " KB，目前上限 450 KB)", "#FF8A80");
            return;
        }

        final String label = appName + " (AppID " + appId + ", " + (deviceZipBytes.length / 1024) + " KB)";
        setZpkStatusOnUi("✅ 安全驗證通過：" + label + "\n⏳ 正在交由 Notify 透過官方 Zepp DfuV5 (0xA0) 安裝至手錶...", "#4FC3F7");

        Intent installIntent = new Intent(ACTION_INSTALL_ZPK);
        installIntent.setPackage("com.mc.amazfit1");
        installIntent.addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
        installIntent.putExtra("zpk_device_zip_bytes", deviceZipBytes);
        installIntent.putExtra("zpk_app_label", label);
        runOnUiThread(() -> sendWithReceipt(installIntent, false));
    }

    private static byte[] readAllBytes(InputStream is, int maxBytes) throws Exception {
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int total = 0;
        int n;
        while ((n = is.read(buf)) != -1) {
            total += n;
            if (total > maxBytes) {
                throw new IllegalArgumentException("檔案超過安全大小限制");
            }
            baos.write(buf, 0, n);
        }
        return baos.toByteArray();
    }

    private void setZpkStatus(String msg, String colorHex) {
        int color = Color.parseColor(colorHex);
        if (tvZpkProgress != null) {
            tvZpkProgress.setVisibility(View.VISIBLE);
            tvZpkProgress.setText(msg);
            tvZpkProgress.setTextColor(color);
        }
        if (tvHaZpkProgress != null) {
            tvHaZpkProgress.setVisibility(View.VISIBLE);
            tvHaZpkProgress.setText(msg);
            tvHaZpkProgress.setTextColor(color);
        }
    }

    private void setZpkStatusOnUi(final String msg, final String colorHex) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                setZpkStatus(msg, colorHex);
            }
        });
    }

    private EditText createStyledInput(String hint, int inputType) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(Color.parseColor("#607D8B"));
        et.setTextColor(Color.WHITE);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        et.setInputType(inputType);
        et.setSingleLine(true);
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor("#0F1722"));
        gd.setCornerRadius(dp(8));
        gd.setStroke(dp(1), Color.parseColor("#37474F"));
        et.setBackground(gd);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(4);
        et.setLayoutParams(lp);
        return et;
    }

    private void testHomeAssistantConnection() {
        final String baseUrl = normalizeHaUrl(etHaUrl != null ? etHaUrl.getText().toString() : "");
        final String token = etHaToken != null ? etHaToken.getText().toString().trim() : "";
        final String filterRaw = etHaFilter != null ? etHaFilter.getText().toString().trim() : "";

        if (baseUrl.isEmpty() || token.isEmpty()) {
            tvHaTestResult.setVisibility(View.VISIBLE);
            tvHaTestResult.setText("❌ 請先填寫 Home Assistant 網址與長期存取權杖 (Token)");
            tvHaTestResult.setTextColor(Color.parseColor("#FF8A80"));
            return;
        }

        if (etHaUrl != null) etHaUrl.setText(baseUrl);
        saveAndSyncConfig();

        tvHaTestResult.setVisibility(View.VISIBLE);
        tvHaTestResult.setText("⏳ 正在透過手機 Wi-Fi 連線至 " + baseUrl + "/api/states ...");
        tvHaTestResult.setTextColor(Color.parseColor("#4FC3F7"));

        new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection conn = null;
                try {
                    URL url = new URL(baseUrl + "/api/states");
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(5000);
                    conn.setReadTimeout(7000);
                    conn.setRequestProperty("Authorization", "Bearer " + token);
                    conn.setRequestProperty("Accept", "application/json");

                    int code = conn.getResponseCode();
                    InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
                    StringBuilder sb = new StringBuilder();
                    if (is != null) {
                        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
                            String line;
                            while ((line = br.readLine()) != null) {
                                sb.append(line);
                            }
                        }
                    }

                    if (code != 200) {
                        final String err = "❌ HA 回應 HTTP " + code + (code == 401 ? " (Token 無效或過期)" : "");
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                tvHaTestResult.setText(err);
                                tvHaTestResult.setTextColor(Color.parseColor("#FF8A80"));
                            }
                        });
                        return;
                    }

                    JSONArray arr = new JSONArray(sb.toString());
                    String[] filters = filterRaw.isEmpty() ? new String[0] : filterRaw.split(",");
                    StringBuilder preview = new StringBuilder();
                    int matched = 0;
                    int onCount = 0;
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject st = arr.optJSONObject(i);
                        if (st == null) continue;
                        String eid = st.optString("entity_id", "");
                        if (!eid.startsWith("light.")) continue;
                        String state = st.optString("state", "");
                        if ("unavailable".equalsIgnoreCase(state)) continue;
                        JSONObject attrs = st.optJSONObject("attributes");
                        String fname = (attrs != null) ? attrs.optString("friendly_name", eid) : eid;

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

                        boolean isOn = "on".equalsIgnoreCase(state);
                        if (isOn) onCount++;
                        matched++;
                        if (matched <= 12) {
                            preview.append("\n  • ").append(fname).append(isOn ? " [開啟]" : " [關閉]");
                        }
                    }

                    final String msg = "✅ 連線成功！共找到 " + matched + " 盞電燈 (" + onCount + " 盞開啟)"
                            + (matched > 12 ? "，前 12 盞預覽：" : "：") + preview.toString();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            tvHaTestResult.setText(msg);
                            tvHaTestResult.setTextColor(Color.parseColor("#81C784"));
                        }
                    });
                } catch (final Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            tvHaTestResult.setText("❌ 連線失敗：" + t.getClass().getSimpleName() + ": " + t.getMessage());
                            tvHaTestResult.setTextColor(Color.parseColor("#FF8A80"));
                        }
                    });
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
        }, "HA-ConnTest").start();
    }

    private LinearLayout createCard(String bgHex, String strokeHex) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        card.setPadding(p, p, p, p);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(bgHex));
        gd.setCornerRadius(dp(14));
        gd.setStroke(dp(1), Color.parseColor(strokeHex));
        card.setBackground(gd);
        return card;
    }

    private LinearLayout createSwitchCard(String titleText, String descText, final Switch sw) {
        LinearLayout card = createCard("#18202C", "#263238");
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(titleText);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lpTitle = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        topRow.addView(tvTitle, lpTitle);

        topRow.addView(sw);
        card.addView(topRow);

        TextView tvDesc = new TextView(this);
        tvDesc.setText(descText);
        tvDesc.setTextColor(Color.parseColor("#90A4AE"));
        tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvDesc.setPadding(0, dp(6), 0, 0);
        card.addView(tvDesc);

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sw.setChecked(!sw.isChecked());
            }
        });
        return card;
    }

    private Button createStyledButton(String text, String colorHex) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setTextColor(Color.WHITE);
        btn.setAllCaps(false);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(colorHex));
        gd.setCornerRadius(dp(10));
        btn.setBackground(gd);
        btn.setPadding(dp(12), dp(10), dp(12), dp(10));
        return btn;
    }

    private void addSpacer(LinearLayout parent, int dpHeight) {
        View v = new View(this);
        parent.addView(v, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(dpHeight)));
    }

    private int dp(float val) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, val, getResources().getDisplayMetrics());
    }
}
