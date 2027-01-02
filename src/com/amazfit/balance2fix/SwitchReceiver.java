package com.amazfit.balance2fix;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;

/** Only two non-secret switches are published to call-related processes. */
public final class SwitchReceiver extends BroadcastReceiver {
    private static volatile boolean listening;
    static volatile boolean received;
    private static final String[] TARGETS = {"android", "com.android.server.telecom", NotifyWeatherHook.TARGET_PACKAGE,
            WhoscallCallerIdBridge.BLUETOOTH_PACKAGE, WhoscallCallerIdBridge.WHOSCALL_PACKAGE,
            "jp.naver.line.android", "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger",
            "com.facebook.orca", "com.viber.voip", "com.tencent.mm"};

    @Override public void onReceive(Context context, Intent intent) {
        if (BridgeIpc.REQUEST.equals(intent.getAction())) publish(context);
    }

    static void publish(Context context) {
        SharedPreferences sp = context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE);
        Intent flags = new Intent(BridgeIpc.FLAGS)
                .putExtra(MainActivity.KEY_WHOSCALL_BRIDGE, sp.getBoolean(MainActivity.KEY_WHOSCALL_BRIDGE, true))
                .putExtra(MainActivity.KEY_VOIP_CALL_FIX, sp.getBoolean(MainActivity.KEY_VOIP_CALL_FIX, true));
        for (String pkg : TARGETS) context.sendBroadcast(new Intent(flags).setPackage(pkg));
    }

    static synchronized void listen(Context ctx) {
        if (listening || ctx == null) return;
        try {
            Context app = ctx.getApplicationContext();
            if (app == null) app = ctx;
            BridgeIpc.register(app, new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent intent) {
                    boolean voip = intent.getBooleanExtra(MainActivity.KEY_VOIP_CALL_FIX, true);
                    boolean whoscall = intent.getBooleanExtra(MainActivity.KEY_WHOSCALL_BRIDGE, true);
                    if (NotifyWeatherHook.TARGET_PACKAGE.equals(c.getPackageName())) {
                        NotifyWeatherHook.updateCallSwitches(voip, whoscall);
                    } else {
                        WhoscallCallerIdBridge.setEnabled(whoscall);
                        VoipTelecomGuard.setEnabled(voip);
                    }
                    received = true;
                }
            }, new IntentFilter(BridgeIpc.FLAGS), BridgeIpc.COMMAND);
            listening = true;
            android.os.UserManager users = app.getSystemService(android.os.UserManager.class);
            if (users != null && !users.isUserUnlocked()) {
                BridgeIpc.registerInternal(app, new BroadcastReceiver() {
                    @Override public void onReceive(Context context, Intent intent) {
                        request(context);
                    }
                }, new IntentFilter(Intent.ACTION_USER_UNLOCKED));
            }
            if (users == null || users.isUserUnlocked()) request(app);
        } catch (Throwable e) {
            HookBridge.logError("Balance2WeatherFix", "Switch registration failed", e);
        }
    }

    private static void request(Context app) {
        try {
            app.sendBroadcast(new Intent(BridgeIpc.REQUEST)
                    .setClassName(BridgeIpc.MODULE, BridgeIpc.MODULE + ".SwitchReceiver"));
        } catch (Throwable e) {
            HookBridge.logError("Balance2WeatherFix", "Switch request failed", e);
        }
    }
}
