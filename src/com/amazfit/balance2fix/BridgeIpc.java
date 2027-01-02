package com.amazfit.balance2fix;

import android.app.BroadcastOptions;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.Uri;
import android.os.Build;

/** Module commands use a signature permission. Reports originate in separately signed apps. */
final class BridgeIpc {
    static final String MODULE = "com.amazfit.balance2fix";
    static final String COMMAND = MODULE + ".permission.COMMAND";
    static final String INTERNAL_AGPS = MODULE + ".INTERNAL_AGPS";
    static final String FLAGS = MODULE + ".SWITCHES";
    static final String REQUEST = MODULE + ".REQUEST_SWITCHES";

    static void register(Context ctx, BroadcastReceiver receiver, IntentFilter filter, String permission) {
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.registerReceiver(receiver, filter, permission, null, Context.RECEIVER_EXPORTED);
        } else {
            ctx.registerReceiver(receiver, filter, permission, null);
        }
    }

    static void registerReports(Context ctx, BroadcastReceiver receiver, IntentFilter filter) {
        register(ctx, receiver, filter, Build.VERSION.SDK_INT >= 34 ? null : COMMAND);
    }

    static void registerInternal(Context ctx, BroadcastReceiver receiver, IntentFilter filter) {
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            register(ctx, receiver, filter, COMMAND);
        }
    }

    static void sendInternal(Context ctx, Intent intent) {
        if (Build.VERSION.SDK_INT >= 33) ctx.sendBroadcast(intent);
        else sendReport(ctx, intent);
    }

    static boolean trustedReport(BroadcastReceiver receiver, boolean callerId) {
        if (Build.VERSION.SDK_INT < 34) return true; // Registered with COMMAND for relayed messages.
        return trustedSender(receiver.getSentFromPackage(), callerId);
    }

    static boolean trustedSender(String sender, boolean callerId) {
        return callerId ? WhoscallCallerIdBridge.WHOSCALL_PACKAGE.equals(sender) || MODULE.equals(sender)
                        : NotifyWeatherHook.TARGET_PACKAGE.equals(sender);
    }

    static void sendReport(Context ctx, Intent report) {
        if (Build.VERSION.SDK_INT >= 34) {
            ctx.sendBroadcast(report, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
        } else if (MODULE.equals(ctx.getPackageName())) {
            ctx.sendBroadcast(report);
        } else {
            ctx.getContentResolver().call(Uri.parse("content://" + MODULE + ".relay"),
                    report.getAction(), report.getPackage(), report.getExtras());
        }
    }
}
