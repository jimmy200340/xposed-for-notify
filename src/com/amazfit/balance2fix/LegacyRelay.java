package com.amazfit.balance2fix;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;

/** Android 28–33 lacks shared broadcast sender identity. Check the Binder caller instead. */
public final class LegacyRelay extends ContentProvider {
    @Override public boolean onCreate() { return true; }

    @Override public Bundle call(String action, String target, Bundle extras) {
        if (Build.VERSION.SDK_INT >= 34 || target == null || action == null) return null;
        String sender = getCallingPackage();
        if (WhoscallCallerIdBridge.WHOSCALL_PACKAGE.equals(sender)) {
            if (!WhoscallCallerIdBridge.ACTION_WHOSCALL_CALLER_ID.equals(action)
                    || !("android".equals(target) || WhoscallCallerIdBridge.BLUETOOTH_PACKAGE.equals(target)
                    || NotifyWeatherHook.TARGET_PACKAGE.equals(target) || BridgeIpc.MODULE.equals(target))) return null;
        } else if (NotifyWeatherHook.TARGET_PACKAGE.equals(sender)) {
            if (BridgeIpc.MODULE.equals(target)) {
                if (!MainActivity.ACTION_STATUS_REPORT.equals(action)
                        && !MainActivity.ACTION_ZPK_INSTALL_PROGRESS.equals(action)) return null;
            } else if (!NotifyWeatherHook.TARGET_PACKAGE.equals(target)
                    || !NotifyWeatherHook.isInternalAction(action)) return null;
        } else return null;
        Intent report = new Intent(action).setPackage(target);
        if (extras != null) report.putExtras(extras);
        long token = Binder.clearCallingIdentity();
        try {
            getContext().sendBroadcast(report);
        } finally {
            Binder.restoreCallingIdentity(token);
        }
        return Bundle.EMPTY;
    }

    @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
