package com.amazfit.balance2fix;

import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHeadset;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.OutcomeReceiver;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.os.UserHandle;
import android.telecom.CallAttributes;
import android.telecom.CallControl;
import android.telecom.CallControlCallback;
import android.telecom.CallEndpoint;
import android.telecom.CallEventCallback;
import android.telecom.CallException;
import android.telecom.DisconnectCause;
import android.telecom.TelecomManager;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Dual-layer VoIP Bluetooth audio routing guard with direction & answer-source awareness.
 *
 * Routing policy when BOTH a Bluetooth headset (e.g. WF-1000XM5) and a smartwatch (e.g. Amazfit Balance 2)
 * are connected simultaneously:
 *   1) Outgoing VoIP calls (DIRECTION_OUTGOING):
 *        Watches cannot originate VoIP calls -> ALWAYS route audio to the Bluetooth headset and prevent
 *        VoIP apps (e.g. LINE Core-Telecom TSW.rCEC) from switching to the watch.
 *   2) Incoming VoIP calls (DIRECTION_INCOMING):
 *        - While RINGING (before anyone answers): block/no-op premature app-initiated Bluetooth endpoint
 *          switches (e.g. LINE calling requestCallEndpointChange(Watch) 2s into ringing) so neither
 *          mBluetoothAddressForRinging nor mActiveBluetoothDevice is poisoned before the user answers.
 *        - Answered on WATCH (Watch sends HFP ATA -> ACTIVE_DEVICE_CHANGED / AUDIO_STATE_CHANGED to watch):
 *            Audio MUST go to the WATCH and stay on the watch!
 *        - Answered on EARBUDS or PHONE (no Watch HFP ATA):
 *            Audio MUST go to the EARBUDS! Redirect any app-initiated switch to Watch -> Earbuds, and if
 *            watch SCO ever drops unexpectedly (HCI_ERR_PEER_USER), fall back to Earbuds instead of Earpiece.
 *   3) When NO other Bluetooth headset is connected (only watch connected):
 *        Neither layer interferes; watch calling works completely normally.
 *
 * Strictly uses HookBridge with ZERO references to de.robv.android.xposed.* or io.github.libxposed.*.
 */
public final class VoipTelecomGuard {

    private static final String TAG = "Balance2WeatherFix";
    private static final String PREFS_NAME = MainActivity.PREFS_NAME;
    private static final String KEY_VOIP_CALL_FIX = "enable_voip_call_fix";

    private static final String ACTION_HFP_ACTIVE_DEVICE_CHANGED =
            "android.bluetooth.headset.profile.action.ACTIVE_DEVICE_CHANGED";

    private static final int ENDPOINT_TYPE_BLUETOOTH = 2; // CallEndpoint.TYPE_BLUETOOTH
    private static final int DEVICE_TYPE_BLE_HEADSET = 26; // AudioDeviceInfo.TYPE_BLE_HEADSET
    private static final int BT_METADATA_DEVICE_TYPE = 17; // BluetoothDevice.METADATA_DEVICE_TYPE
    private static final int BT_CLASS_WRIST_WATCH = 0x0704; // BluetoothClass.Device.WEARABLE_WRIST_WATCH

    private static final int TELECOM_CALL_STATE_RINGING = 4; // com.android.server.telecom.CallState.RINGING
    private static final int TELECOM_FOCUS_NO_FOCUS = 1;
    private static final int TELECOM_FOCUS_ACTIVE = 2;
    private static final int TELECOM_FOCUS_RINGING = 3;

    private static final AtomicBoolean sSystemServerHooked = new AtomicBoolean(false);
    private static final AtomicBoolean sTelecomHooked = new AtomicBoolean(false);
    private static final AtomicBoolean sVoipAppHooked = new AtomicBoolean(false);
    private static final AtomicBoolean sClientHfpReceiverRegistered = new AtomicBoolean(false);

    private static volatile boolean sCachedEnabled = true;
    private static volatile long sLastPrefCheckMs = 0L;

    // ==================== Layer A (Telecom) State ====================
    private static volatile long sServerRingingStartTs = 0L;
    private static volatile long sServerWatchHfpTs = 0L;
    private static volatile long sServerHeadsetHfpTs = 0L;
    private static volatile boolean sServerWatchAnswered = false;
    private static volatile boolean sServerHeadsetAnswered = false;

    // ==================== Layer B (Client VoIP App) State ====================
    private static volatile ClientCallState sCurrentCall = null;
    private static volatile Object sLastNonWatchBtEndpoint = null;
    private static volatile long sLastNonWatchBtTs = 0L;
    private static volatile Object sLastWatchBtEndpoint = null;
    private static volatile long sLastWatchBtTs = 0L;
    private static volatile long sClientWatchHfpTs = 0L;
    private static volatile long sClientHeadsetHfpTs = 0L;

    private static final class ClientCallState {
        final boolean isOutgoing;
        final boolean isIncoming;
        final long startTs;
        volatile boolean answered;
        volatile long answeredTs;
        volatile boolean answeredByWatch;
        volatile boolean answeredByHeadset;
        volatile Object callControl;
        volatile Object watchBtEndpoint;
        volatile Object headsetBtEndpoint;

        ClientCallState(boolean isOutgoing) {
            this.isOutgoing = isOutgoing;
            this.isIncoming = !isOutgoing;
            this.startTs = SystemClock.elapsedRealtime();
            this.answered = isOutgoing;
            this.answeredTs = isOutgoing ? this.startTs : 0L;
        }
    }

    private VoipTelecomGuard() {
    }

    static void setEnabled(boolean enabled) {
        sCachedEnabled = enabled;
        sLastPrefCheckMs = SystemClock.elapsedRealtime();
    }

    private static boolean isGuardEnabled() {
        long now = SystemClock.elapsedRealtime();
        if (!SwitchReceiver.received && now - sLastPrefCheckMs > 10_000L) {
            sLastPrefCheckMs = now;
            try {
                SharedPreferences prefs = HookBridge.getModulePreferences(PREFS_NAME);
                if (prefs != null) {
                    sCachedEnabled = prefs.getBoolean(KEY_VOIP_CALL_FIX, sCachedEnabled);
                }
            } catch (Throwable ignored) {
            }
        }
        return sCachedEnabled;
    }

    // ==================== Layer A: system_server / Telecom ====================

    public static void initForSystemServer(ClassLoader systemClassLoader) {
        if (tryHookTelecom(systemClassLoader)) {
            return;
        }
        if (!sSystemServerHooked.compareAndSet(false, true)) {
            return;
        }
        HookBridge.logInfo(TAG, "[VoipGuard][System] Watching for com.android.server.telecom ClassLoader...");
        try {
            Class<?> contextImplClass = HookBridge.findClassIfExists("android.app.ContextImpl", systemClassLoader);
            if (contextImplClass != null) {
                HookBridge.findAndHookMethod(
                        contextImplClass,
                        "createPackageContextAsUser",
                        String.class,
                        int.class,
                        UserHandle.class,
                        new HookBridge.MethodHook() {
                            @Override
                            protected void afterHookedMethod(MethodHookParam param) {
                                if (sTelecomHooked.get()) return;
                                if (param.args == null || param.args.length < 1) return;
                                if (!"com.android.server.telecom".equals(param.args[0])) return;
                                Object res = param.getResult();
                                if (res instanceof Context) {
                                    SwitchReceiver.listen((Context) res);
                                    ClassLoader telecomCl = ((Context) res).getClassLoader();
                                    if (telecomCl != null) {
                                        tryHookTelecom(telecomCl);
                                    }
                                }
                            }
                        }
                );
            }
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[VoipGuard][System] Failed to hook ContextImpl.createPackageContextAsUser", t);
        }
    }

    public static boolean tryHookTelecom(ClassLoader cl) {
        if (sTelecomHooked.get() || cl == null) {
            return sTelecomHooked.get();
        }
        Class<?> endpointCtrlClass = HookBridge.findClassIfExists(
                "com.android.server.telecom.CallEndpointController", cl);
        Class<?> routeCtrlClass = HookBridge.findClassIfExists(
                "com.android.server.telecom.CallAudioRouteController", cl);
        if (endpointCtrlClass == null && routeCtrlClass == null) {
            return false;
        }
        if (!sTelecomHooked.compareAndSet(false, true)) {
            return true;
        }

        HookBridge.logInfo(TAG, "[VoipGuard][Telecom] Installing answer-aware Telecom VoIP Bluetooth guard (endpointCtrl="
                + (endpointCtrlClass != null) + ", routeCtrl=" + (routeCtrlClass != null) + ")");

        if (endpointCtrlClass != null) {
            hookCallEndpointController(endpointCtrlClass, cl);
        }
        if (routeCtrlClass != null) {
            hookCallAudioRouteController(routeCtrlClass);
        }
        try {
            Class<?> thread = HookBridge.findClassIfExists("android.app.ActivityThread", cl);
            if (thread != null) SwitchReceiver.listen((Context) HookBridge.callStaticMethod(thread, "currentApplication"));
        } catch (Throwable ignored) {
            // The call hooks also register once a Context becomes available.
        }
        WhoscallCallerIdBridge.initForTelecom(cl);
        return true;
    }

    private static void hookCallEndpointController(Class<?> endpointCtrlClass, ClassLoader cl) {
        try {
            Class<?> callEndpointClass = HookBridge.findClassIfExists("android.telecom.CallEndpoint", cl);
            if (callEndpointClass == null) return;

            HookBridge.findAndHookMethod(
                    endpointCtrlClass,
                    "requestCallEndpointChange",
                    callEndpointClass,
                    ResultReceiver.class,
                    new HookBridge.MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!isGuardEnabled()) return;
                            if (param.args == null || param.args.length < 2 || param.args[0] == null) return;

                            Object requested = param.args[0];
                            if (!isEndpointBluetooth(requested)) return;

                            Object fgCall = getForegroundCallFromEndpointCtrl(param.thisObject);
                            if (fgCall != null && !isVoipCallObject(fgCall)) return;

                            boolean reqIsWatch = isWatchEndpointServer(param.thisObject, requested);
                            Object nonWatchBt = reqIsWatch
                                    ? findNonWatchBtEndpointServer(param.thisObject, requested)
                                    : requested;
                            Object watchBt = reqIsWatch
                                    ? requested
                                    : findWatchBtEndpointServer(param.thisObject);

                            // Only apply dual-device guard when BOTH watch & non-watch headset are present
                            if (nonWatchBt == null || watchBt == null) return;

                            boolean isIncoming = fgCall != null && isCallIncoming(fgCall);
                            boolean isRinging = fgCall != null && getCallState(fgCall) == TELECOM_CALL_STATE_RINGING;

                            // Case 1: Outgoing VoIP call -> watch cannot dial VoIP, always route to headset
                            if (!isIncoming) {
                                if (reqIsWatch) {
                                    param.args[0] = nonWatchBt;
                                    HookBridge.logInfo(TAG, "[VoipGuard][Telecom] Outgoing VoIP: redirected watch ("
                                            + describeEndpoint(requested) + ") -> headset ("
                                            + describeEndpoint(nonWatchBt) + ")");
                                }
                                return;
                            }

                            // Case 2: Incoming VoIP call STILL RINGING -> do NOT let app poison BT route before user answers
                            if (isRinging) {
                                HookBridge.logInfo(TAG, "[VoipGuard][Telecom] Incoming VoIP RINGING: suppressed premature endpoint switch to "
                                        + describeEndpoint(requested) + " (waiting for user answer source)");
                                sendServerEndpointSuccess((ResultReceiver) param.args[1]);
                                param.setResult(null);
                                return;
                            }

                            // Case 3: Incoming VoIP call ACTIVE -> honor whoever answered!
                            boolean watchWon = isServerWatchAnswerWinner();
                            if (watchWon) {
                                if (reqIsWatch) {
                                    HookBridge.logInfo(TAG, "[VoipGuard][Telecom] Incoming VoIP answered on WATCH: allowing watch endpoint ("
                                            + describeEndpoint(requested) + ")");
                                } else if (SystemClock.elapsedRealtime() - sServerWatchHfpTs < 4500L) {
                                    param.args[0] = watchBt;
                                    HookBridge.logInfo(TAG, "[VoipGuard][Telecom] Incoming VoIP answered on WATCH: kept watch ("
                                            + describeEndpoint(watchBt) + ") against auto-switch to "
                                            + describeEndpoint(requested));
                                }
                            } else {
                                if (reqIsWatch) {
                                    param.args[0] = nonWatchBt;
                                    HookBridge.logInfo(TAG, "[VoipGuard][Telecom] Incoming VoIP answered on HEADSET/PHONE: redirected watch ("
                                            + describeEndpoint(requested) + ") -> headset ("
                                            + describeEndpoint(nonWatchBt) + ")");
                                }
                            }
                        }
                    }
            );
            HookBridge.logInfo(TAG, "[VoipGuard][Telecom] Hooked CallEndpointController.requestCallEndpointChange");
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[VoipGuard][Telecom] Failed to hook CallEndpointController.requestCallEndpointChange", t);
        }
    }

    private static void hookCallAudioRouteController(Class<?> routeCtrlClass) {
        // Track call focus transitions (NO_FOCUS / RINGING / ACTIVE)
        try {
            HookBridge.findAndHookMethod(
                    routeCtrlClass,
                    "handleSwitchFocus",
                    int.class,
                    int.class,
                    new HookBridge.MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args == null || param.args.length < 1) return;
                            int focus = (Integer) param.args[0];
                            if (focus == TELECOM_FOCUS_NO_FOCUS) {
                                sServerRingingStartTs = 0L;
                                sServerWatchAnswered = false;
                                sServerHeadsetAnswered = false;
                            } else if (focus == TELECOM_FOCUS_RINGING) {
                                sServerRingingStartTs = SystemClock.elapsedRealtime();
                                sServerWatchAnswered = false;
                                sServerHeadsetAnswered = false;
                            } else if (focus == TELECOM_FOCUS_ACTIVE) {
                                // Clear any stale ringing address if HFP ATA switched active device
                                if (sServerWatchAnswered || sServerHeadsetAnswered) {
                                    try {
                                        HookBridge.setObjectField(param.thisObject, "mBluetoothAddressForRinging", null);
                                    } catch (Throwable ignored) {
                                    }
                                }
                            }
                        }
                    }
            );
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[VoipGuard][Telecom] Failed to hook handleSwitchFocus", t);
        }

        // Track Bluetooth HFP active device switches (caused by Watch ATA vs Headset ATA)
        try {
            HookBridge.findAndHookMethod(
                    routeCtrlClass,
                    "handleBtActiveDevicePresent",
                    int.class,
                    String.class,
                    new HookBridge.MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args == null || param.args.length < 2) return;
                            String addr = (String) param.args[1];
                            if (addr == null || addr.isEmpty()) return;
                            if (sServerRingingStartTs == 0L) return;

                            long now = SystemClock.elapsedRealtime();
                            if (isAddressWatchInRouteCtrl(param.thisObject, addr)) {
                                sServerWatchHfpTs = now;
                                sServerWatchAnswered = true;
                                sServerHeadsetAnswered = false;
                                try {
                                    HookBridge.setObjectField(param.thisObject, "mBluetoothAddressForRinging", null);
                                } catch (Throwable ignored) {
                                }
                                HookBridge.logInfo(TAG, "[VoipGuard][Telecom] HFP active device switched to WATCH ("
                                        + addr + ") during incoming call -> watchAnswered=true");
                            } else {
                                sServerHeadsetHfpTs = now;
                                sServerHeadsetAnswered = true;
                                sServerWatchAnswered = false;
                                try {
                                    HookBridge.setObjectField(param.thisObject, "mBluetoothAddressForRinging", null);
                                } catch (Throwable ignored) {
                                }
                                HookBridge.logInfo(TAG, "[VoipGuard][Telecom] HFP active device switched to HEADSET ("
                                        + addr + ") during incoming call -> headsetAnswered=true");
                            }
                        }
                    }
            );
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[VoipGuard][Telecom] Failed to hook handleBtActiveDevicePresent", t);
        }

        // Track SCO becoming active on Watch vs Headset
        try {
            HookBridge.findAndHookMethod(
                    routeCtrlClass,
                    "handleBtAudioActive",
                    BluetoothDevice.class,
                    new HookBridge.MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args == null || param.args.length < 1) return;
                            if (!(param.args[0] instanceof BluetoothDevice)) return;
                            if (sServerRingingStartTs == 0L) return;
                            BluetoothDevice dev = (BluetoothDevice) param.args[0];
                            long now = SystemClock.elapsedRealtime();
                            if (isAddressWatchInRouteCtrl(param.thisObject, dev.getAddress())
                                    || isWatchBluetoothDevice(dev)) {
                                sServerWatchHfpTs = now;
                                if (!sServerHeadsetAnswered) {
                                    sServerWatchAnswered = true;
                                }
                            } else {
                                sServerHeadsetHfpTs = now;
                                sServerHeadsetAnswered = true;
                                sServerWatchAnswered = false;
                            }
                        }
                    }
            );
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[VoipGuard][Telecom] Failed to hook handleBtAudioActive", t);
        }

        // Hook A2: handleSwitchBluetooth(String address, boolean isExplicitUserRequest)
        try {
            HookBridge.findAndHookMethod(
                    routeCtrlClass,
                    "handleSwitchBluetooth",
                    String.class,
                    boolean.class,
                    new HookBridge.MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!isGuardEnabled()) return;
                            if (param.args == null || param.args.length < 1) return;
                            String addr = (String) param.args[0];
                            if (addr == null || addr.isEmpty()) return;

                            Object fgCall = getForegroundCallFromRouteCtrl(param.thisObject);
                            if (fgCall == null || !isVoipCallObject(fgCall)) return;
                            if (!isAddressWatchInRouteCtrl(param.thisObject, addr)) return;

                            String replacementAddr = findNonWatchBtAddressInRouteCtrl(param.thisObject, addr);
                            if (replacementAddr == null) return;

                            boolean isIncoming = isCallIncoming(fgCall);
                            if (!isIncoming) {
                                param.args[0] = replacementAddr;
                                HookBridge.logInfo(TAG, "[VoipGuard][Telecom] Outgoing VoIP handleSwitchBluetooth: watch ("
                                        + addr + ") -> headset (" + replacementAddr + ")");
                            } else if (!isServerWatchAnswerWinner()) {
                                param.args[0] = replacementAddr;
                                HookBridge.logInfo(TAG, "[VoipGuard][Telecom] Incoming VoIP (not watch-answered) handleSwitchBluetooth: watch ("
                                        + addr + ") -> headset (" + replacementAddr + ")");
                            } else {
                                HookBridge.logInfo(TAG, "[VoipGuard][Telecom] Incoming VoIP answered on WATCH: allowing handleSwitchBluetooth("
                                        + addr + ")");
                            }
                        }
                    }
            );
            HookBridge.logInfo(TAG, "[VoipGuard][Telecom] Hooked CallAudioRouteController.handleSwitchBluetooth");
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[VoipGuard][Telecom] Failed to hook handleSwitchBluetooth", t);
        }

        // Hook A3: handleSwitchBaselineRoute(boolean isExplicitUserRequest, boolean includeBluetooth, String btAddressToExclude)
        try {
            HookBridge.findAndHookMethod(
                    routeCtrlClass,
                    "handleSwitchBaselineRoute",
                    boolean.class,
                    boolean.class,
                    String.class,
                    new HookBridge.MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (!isGuardEnabled()) return;
                            if (param.args == null || param.args.length < 3) return;
                            boolean isExplicit = Boolean.TRUE.equals(param.args[0]);
                            boolean includeBt = Boolean.TRUE.equals(param.args[1]);
                            String excludedAddr = (String) param.args[2];
                            if (isExplicit || includeBt || excludedAddr == null || excludedAddr.isEmpty()) return;

                            if (!isAddressWatchInRouteCtrl(param.thisObject, excludedAddr)) return;

                            String otherHeadset = findNonWatchBtAddressInRouteCtrl(param.thisObject, excludedAddr);
                            if (otherHeadset != null) {
                                param.args[1] = Boolean.TRUE;
                                HookBridge.logInfo(TAG, "[VoipGuard][Telecom] Watch (" + excludedAddr
                                        + ") SCO dropped -> forcing baseline includeBluetooth=true to preserve headset ("
                                        + otherHeadset + ") instead of EARPIECE");
                            }
                        }
                    }
            );
            HookBridge.logInfo(TAG, "[VoipGuard][Telecom] Hooked CallAudioRouteController.handleSwitchBaselineRoute");
        } catch (Throwable t) {
            HookBridge.logError(TAG, "[VoipGuard][Telecom] Failed to hook handleSwitchBaselineRoute", t);
        }
    }

    private static boolean isServerWatchAnswerWinner() {
        if (sServerWatchAnswered && !sServerHeadsetAnswered) return true;
        if (sServerRingingStartTs > 0L
                && sServerWatchHfpTs >= sServerRingingStartTs
                && sServerWatchHfpTs > sServerHeadsetHfpTs) {
            return true;
        }
        return false;
    }

    private static void sendServerEndpointSuccess(ResultReceiver receiver) {
        if (receiver == null) return;
        try {
            receiver.send(0, new Bundle());
        } catch (Throwable ignored) {
        }
    }

    // ==================== Layer B: Client VoIP App (Zero Reboot) ====================

    public static void initForVoipApp(final String pkg, ClassLoader cl) {
        if (pkg == null || pkg.isEmpty() || "com.amazfit.balance2fix".equals(pkg)) return;
        if (!sVoipAppHooked.compareAndSet(false, true)) return;

        HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg + "] Initializing answer-aware VoIP Bluetooth guard (SDK "
                + Build.VERSION.SDK_INT + ")");

        try {
            HookBridge.findAndHookMethod(android.app.Application.class, "attach", Context.class,
                    new HookBridge.MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam p) {
                            SwitchReceiver.listen((Context) p.thisObject);
                        }
                    });
        } catch (Throwable ignored) {}
        if (Build.VERSION.SDK_INT >= 34) {
            Api34ClientHooks.install(pkg);
        }
        if (Build.VERSION.SDK_INT >= 31) {
            Api31AudioHooks.install(pkg);
        }
    }

    private static void ensureClientHfpReceiver(final String pkg, Context ctx) {
        if (sClientHfpReceiverRegistered.get()) return;
        Context appCtx = null;
        if (ctx != null) {
            appCtx = ctx.getApplicationContext();
            if (appCtx == null) appCtx = ctx;
        }
        if (appCtx == null) {
            try {
                Class<?> atClass = Class.forName("android.app.ActivityThread");
                Object app = HookBridge.callStaticMethod(atClass, "currentApplication");
                if (app instanceof Context) appCtx = (Context) app;
            } catch (Throwable ignored) {
            }
        }
        if (appCtx == null) return;
        SwitchReceiver.listen(appCtx);
        if (!sClientHfpReceiverRegistered.compareAndSet(false, true)) return;

        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(ACTION_HFP_ACTIVE_DEVICE_CHANGED);
            filter.addAction(BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED);
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (intent == null) return;
                    String action = intent.getAction();
                    BluetoothDevice dev = null;
                    try {
                        dev = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                    } catch (Throwable ignored) {
                    }
                    if (dev == null) return;

                    long now = SystemClock.elapsedRealtime();
                    boolean isWatch = isWatchBluetoothDevice(dev);

                    if (ACTION_HFP_ACTIVE_DEVICE_CHANGED.equals(action)) {
                        if (isWatch) {
                            sClientWatchHfpTs = now;
                            ClientCallState st = sCurrentCall;
                            if (st != null && st.isIncoming) {
                                st.answeredByWatch = true;
                                st.answeredByHeadset = false;
                                HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg
                                        + "] HFP ACTIVE_DEVICE_CHANGED -> WATCH (" + safeDeviceLabel(dev)
                                        + ") during incoming call => answeredByWatch=true");
                            }
                        } else {
                            sClientHeadsetHfpTs = now;
                            ClientCallState st = sCurrentCall;
                            if (st != null && st.isIncoming) {
                                st.answeredByHeadset = true;
                                st.answeredByWatch = false;
                                HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg
                                        + "] HFP ACTIVE_DEVICE_CHANGED -> HEADSET (" + safeDeviceLabel(dev)
                                        + ") during incoming call => answeredByHeadset=true");
                            }
                        }
                    } else if (BluetoothHeadset.ACTION_AUDIO_STATE_CHANGED.equals(action)) {
                        int state = intent.getIntExtra(BluetoothHeadset.EXTRA_STATE, -1);
                        if (state == BluetoothHeadset.STATE_AUDIO_CONNECTING
                                || state == BluetoothHeadset.STATE_AUDIO_CONNECTED) {
                            ClientCallState st = sCurrentCall;
                            if (isWatch) {
                                sClientWatchHfpTs = now;
                                if (st != null && st.isIncoming && !st.answeredByHeadset) {
                                    st.answeredByWatch = true;
                                    HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg
                                            + "] HFP AUDIO_STATE(" + state + ") -> WATCH (" + safeDeviceLabel(dev)
                                            + ") during incoming call => answeredByWatch=true");
                                }
                            } else {
                                // Ignore ringing-time in-band ringtone SCO on earbuds; only count post-answer SCO
                                // as headset answer so Watch HFP ATA is never shadowed by earbuds in-band ringtone.
                                if (st != null && st.isIncoming && st.answered) {
                                    sClientHeadsetHfpTs = now;
                                    st.answeredByHeadset = true;
                                    st.answeredByWatch = false;
                                    HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg
                                            + "] HFP AUDIO_STATE(" + state + ") -> HEADSET (" + safeDeviceLabel(dev)
                                            + ") after answer => answeredByHeadset=true");
                                }
                            }
                        }
                    }
                }
            };
            if (Build.VERSION.SDK_INT >= 33) {
                appCtx.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                appCtx.registerReceiver(receiver, filter);
            }
            HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg + "] Registered HFP active/audio BroadcastReceiver");
        } catch (Throwable t) {
            sClientHfpReceiverRegistered.set(false);
            HookBridge.logError(TAG, "[VoipGuard][App:" + pkg + "] Failed to register HFP BroadcastReceiver", t);
        }
    }

    private static boolean isClientWatchAnswerWinner(ClientCallState st) {
        if (st == null || st.isOutgoing) return false;
        if (st.answeredByWatch && !st.answeredByHeadset) return true;
        if (sClientWatchHfpTs >= st.startTs && sClientWatchHfpTs > sClientHeadsetHfpTs) {
            return true;
        }
        return false;
    }

    private static final class Api34ClientHooks {
        @SuppressWarnings("unchecked")
        static void install(final String pkg) {
            // Hook B1: TelecomManager.addCall(...) -> track direction, wrap pendingControl, CallControlCallback, CallEventCallback
            try {
                HookBridge.findAndHookMethod(
                        TelecomManager.class,
                        "addCall",
                        CallAttributes.class,
                        Executor.class,
                        OutcomeReceiver.class,
                        CallControlCallback.class,
                        CallEventCallback.class,
                        new HookBridge.MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (param.args == null || param.args.length < 5) return;

                                Context tmCtx = null;
                                try {
                                    Object c = HookBridge.getObjectField(param.thisObject, "mContext");
                                    if (c instanceof Context) tmCtx = (Context) c;
                                } catch (Throwable ignored) {
                                }
                                ensureClientHfpReceiver(pkg, tmCtx);
                                if (!isGuardEnabled()) return;

                                boolean isOutgoing = false;
                                if (param.args[0] instanceof CallAttributes) {
                                    int dir = ((CallAttributes) param.args[0]).getDirection();
                                    isOutgoing = (dir == CallAttributes.DIRECTION_OUTGOING);
                                }
                                final ClientCallState callState = new ClientCallState(isOutgoing);
                                sCurrentCall = callState;

                                HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg + "] TelecomManager.addCall(direction="
                                        + (isOutgoing ? "OUTGOING" : "INCOMING") + ")");

                                // Wrap args[2]: OutcomeReceiver<CallControl, CallException> to capture CallControl
                                if (param.args[2] instanceof OutcomeReceiver) {
                                    final OutcomeReceiver<CallControl, CallException> origRecv =
                                            (OutcomeReceiver<CallControl, CallException>) param.args[2];
                                    param.args[2] = new OutcomeReceiver<CallControl, CallException>() {
                                        @Override
                                        public void onResult(CallControl result) {
                                            callState.callControl = result;
                                            origRecv.onResult(result);
                                        }

                                        @Override
                                        public void onError(CallException error) {
                                            origRecv.onError(error);
                                        }
                                    };
                                }

                                // Wrap args[3]: CallControlCallback to detect external answer (Watch HFP ATA / Headset HFP ATA)
                                if (param.args[3] instanceof CallControlCallback) {
                                    final CallControlCallback origCtrlCb = (CallControlCallback) param.args[3];
                                    param.args[3] = new GuardedCallControlCallback(pkg, callState, origCtrlCb);
                                }

                                // Wrap args[4]: CallEventCallback
                                if (param.args[4] instanceof CallEventCallback) {
                                    final CallEventCallback origEventCb = (CallEventCallback) param.args[4];
                                    param.args[4] = new GuardedCallEventCallback(pkg, callState, origEventCb);
                                }
                            }
                        }
                );
                HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg + "] Hooked TelecomManager.addCall");
            } catch (Throwable t) {
                HookBridge.logError(TAG, "[VoipGuard][App:" + pkg + "] Failed to hook TelecomManager.addCall", t);
            }

            // Hook B2: CallControl.answer(int, Executor, OutcomeReceiver) -> user answered from phone UI or notification
            try {
                HookBridge.findAndHookMethod(
                        CallControl.class,
                        "answer",
                        int.class,
                        Executor.class,
                        OutcomeReceiver.class,
                        new HookBridge.MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                ClientCallState st = sCurrentCall;
                                if (st != null && st.isIncoming) {
                                    st.answered = true;
                                    if (st.answeredTs == 0L) st.answeredTs = SystemClock.elapsedRealtime();
                                    boolean watchWon = isClientWatchAnswerWinner(st);
                                    HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg
                                            + "] CallControl.answer invoked (watchWon=" + watchWon
                                            + ", answeredByWatch=" + st.answeredByWatch
                                            + ", answeredByHeadset=" + st.answeredByHeadset + ")");
                                }
                            }
                        }
                );
            } catch (Throwable t) {
                HookBridge.logError(TAG, "[VoipGuard][App:" + pkg + "] Failed to hook CallControl.answer", t);
            }

            // Hook B3: CallControl.disconnect(DisconnectCause, Executor, OutcomeReceiver) -> reset call state
            try {
                HookBridge.findAndHookMethod(
                        CallControl.class,
                        "disconnect",
                        DisconnectCause.class,
                        Executor.class,
                        OutcomeReceiver.class,
                        new HookBridge.MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                ClientCallState st = sCurrentCall;
                                if (st != null && (st.callControl == null || st.callControl == param.thisObject)) {
                                    sCurrentCall = null;
                                }
                            }
                        }
                );
            } catch (Throwable t) {
                HookBridge.logError(TAG, "[VoipGuard][App:" + pkg + "] Failed to hook CallControl.disconnect", t);
            }

            // Hook B4: CallControl.requestCallEndpointChange(CallEndpoint, Executor, OutcomeReceiver)
            try {
                HookBridge.findAndHookMethod(
                        CallControl.class,
                        "requestCallEndpointChange",
                        CallEndpoint.class,
                        Executor.class,
                        OutcomeReceiver.class,
                        new HookBridge.MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (!isGuardEnabled()) return;
                                if (param.args == null || param.args.length < 3) return;
                                if (!(param.args[0] instanceof CallEndpoint)) return;

                                CallEndpoint req = (CallEndpoint) param.args[0];
                                if (req.getEndpointType() != CallEndpoint.TYPE_BLUETOOTH) return;

                                ClientCallState st = sCurrentCall;
                                boolean reqIsWatch = isWatchName(req.getEndpointName());

                                CallEndpoint headset = resolveClientHeadsetEndpoint(st);
                                CallEndpoint watch = resolveClientWatchEndpoint(st);

                                // Only intervene when BOTH watch and a non-watch Bluetooth headset are present
                                if (headset == null || (!reqIsWatch && watch == null)) return;

                                // Case 1: Outgoing VoIP call -> ALWAYS route to headset
                                if (st != null && st.isOutgoing) {
                                    if (reqIsWatch) {
                                        param.args[0] = headset;
                                        HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg
                                                + "] Outgoing VoIP requestCallEndpointChange: watch ("
                                                + req.getEndpointName() + ") -> headset ("
                                                + headset.getEndpointName() + ")");
                                    }
                                    return;
                                }

                                // Case 2: Incoming VoIP call STILL RINGING -> suppress premature BT switch so neither device is poisoned
                                if (st != null && st.isIncoming && !st.answered) {
                                    HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg
                                            + "] Incoming VoIP RINGING: suppressed premature CallControl.requestCallEndpointChange("
                                            + req.getEndpointName() + ") until answered");
                                    completeClientOutcomeSuccess(
                                            (Executor) param.args[1],
                                            (OutcomeReceiver<Void, CallException>) param.args[2]);
                                    param.setResult(null);
                                    return;
                                }

                                // Case 3: Incoming VoIP call ANSWERED -> route to whoever answered!
                                boolean watchWon = isClientWatchAnswerWinner(st);
                                if (watchWon) {
                                    if (reqIsWatch) {
                                        HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg
                                                + "] Incoming VoIP answered on WATCH: allowing requestCallEndpointChange("
                                                + req.getEndpointName() + ")");
                                    } else if (st != null && watch != null
                                            && (SystemClock.elapsedRealtime() - st.answeredTs) < 4500L) {
                                        param.args[0] = watch;
                                        HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg
                                                + "] Incoming VoIP answered on WATCH: kept watch ("
                                                + watch.getEndpointName() + ") against auto-switch to "
                                                + req.getEndpointName());
                                    }
                                } else {
                                    if (reqIsWatch) {
                                        param.args[0] = headset;
                                        HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg
                                                + "] Incoming VoIP answered on HEADSET/PHONE: redirected watch ("
                                                + req.getEndpointName() + ") -> headset ("
                                                + headset.getEndpointName() + ")");
                                    }
                                }
                            }
                        }
                );
                HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg + "] Hooked CallControl.requestCallEndpointChange");
            } catch (Throwable t) {
                HookBridge.logError(TAG, "[VoipGuard][App:" + pkg + "] Failed to hook CallControl.requestCallEndpointChange", t);
            }
        }

        private static CallEndpoint resolveClientHeadsetEndpoint(ClientCallState st) {
            if (st != null && st.headsetBtEndpoint instanceof CallEndpoint) {
                return (CallEndpoint) st.headsetBtEndpoint;
            }
            if (sLastNonWatchBtEndpoint instanceof CallEndpoint
                    && (SystemClock.elapsedRealtime() - sLastNonWatchBtTs) < 180_000L) {
                return (CallEndpoint) sLastNonWatchBtEndpoint;
            }
            return null;
        }

        private static CallEndpoint resolveClientWatchEndpoint(ClientCallState st) {
            if (st != null && st.watchBtEndpoint instanceof CallEndpoint) {
                return (CallEndpoint) st.watchBtEndpoint;
            }
            if (sLastWatchBtEndpoint instanceof CallEndpoint
                    && (SystemClock.elapsedRealtime() - sLastWatchBtTs) < 180_000L) {
                return (CallEndpoint) sLastWatchBtEndpoint;
            }
            return null;
        }

        private static void completeClientOutcomeSuccess(Executor executor,
                                                         final OutcomeReceiver<Void, CallException> callback) {
            if (callback == null) return;
            Runnable r = new Runnable() {
                @Override
                public void run() {
                    try {
                        callback.onResult(null);
                    } catch (Throwable ignored) {
                    }
                }
            };
            if (executor != null) {
                try {
                    executor.execute(r);
                    return;
                } catch (Throwable ignored) {
                }
            }
            r.run();
        }
    }

    private static final class GuardedCallControlCallback implements CallControlCallback {
        private final String pkg;
        private final ClientCallState callState;
        private final CallControlCallback delegate;

        GuardedCallControlCallback(String pkg, ClientCallState callState, CallControlCallback delegate) {
            this.pkg = pkg;
            this.callState = callState;
            this.delegate = delegate;
        }

        @Override
        public void onSetActive(Consumer<Boolean> wasCompleted) {
            callState.answered = true;
            if (callState.answeredTs == 0L) callState.answeredTs = SystemClock.elapsedRealtime();
            delegate.onSetActive(wasCompleted);
        }

        @Override
        public void onSetInactive(Consumer<Boolean> wasCompleted) {
            delegate.onSetInactive(wasCompleted);
        }

        @Override
        public void onAnswer(int videoState, Consumer<Boolean> wasCompleted) {
            callState.answered = true;
            callState.answeredTs = SystemClock.elapsedRealtime();
            boolean watchWon = isClientWatchAnswerWinner(callState);
            HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg
                    + "] CallControlCallback.onAnswer (external/HFP answer: watchWon=" + watchWon
                    + ", answeredByWatch=" + callState.answeredByWatch
                    + ", answeredByHeadset=" + callState.answeredByHeadset + ")");
            delegate.onAnswer(videoState, wasCompleted);
        }

        @Override
        public void onDisconnect(DisconnectCause disconnectCause, Consumer<Boolean> wasCompleted) {
            if (sCurrentCall == callState) {
                sCurrentCall = null;
            }
            delegate.onDisconnect(disconnectCause, wasCompleted);
        }

        @Override
        public void onCallStreamingStarted(Consumer<Boolean> wasCompleted) {
            delegate.onCallStreamingStarted(wasCompleted);
        }
    }

    private static final class GuardedCallEventCallback implements CallEventCallback {
        private final String pkg;
        private final ClientCallState callState;
        private final CallEventCallback delegate;

        GuardedCallEventCallback(String pkg, ClientCallState callState, CallEventCallback delegate) {
            this.pkg = pkg;
            this.callState = callState;
            this.delegate = delegate;
        }

        @Override
        public void onCallEndpointChanged(CallEndpoint newCallEndpoint) {
            if (newCallEndpoint != null) {
                boolean isBt = newCallEndpoint.getEndpointType() == CallEndpoint.TYPE_BLUETOOTH;
                boolean isWatch = isBt && isWatchName(newCallEndpoint.getEndpointName());
                HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg + "] onCallEndpointChanged -> "
                        + newCallEndpoint.getEndpointName() + " (type=" + newCallEndpoint.getEndpointType()
                        + ", dir=" + (callState.isOutgoing ? "OUT" : "IN")
                        + ", answered=" + callState.answered + ")");
                long now = SystemClock.elapsedRealtime();
                if (isBt) {
                    if (isWatch) {
                        callState.watchBtEndpoint = newCallEndpoint;
                        sLastWatchBtEndpoint = newCallEndpoint;
                        sLastWatchBtTs = now;
                        // If Telecom itself routed to watch right when an incoming call became answered
                        // (after we blocked premature ringing switches), Watch HFP ATA won the answer!
                        if (callState.isIncoming && callState.answered && !callState.answeredByHeadset
                                && (now - callState.answeredTs) < 2500L) {
                            callState.answeredByWatch = true;
                            HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg
                                    + "] Telecom routed answered incoming call to WATCH -> confirmed answeredByWatch=true");
                        }
                    } else {
                        callState.headsetBtEndpoint = newCallEndpoint;
                        sLastNonWatchBtEndpoint = newCallEndpoint;
                        sLastNonWatchBtTs = now;
                    }
                }
            }
            delegate.onCallEndpointChanged(newCallEndpoint);
        }

        @Override
        public void onAvailableCallEndpointsChanged(List<CallEndpoint> availableEndpoints) {
            if (availableEndpoints == null || availableEndpoints.isEmpty()) {
                delegate.onAvailableCallEndpointsChanged(availableEndpoints);
                return;
            }

            CallEndpoint bestNonWatchBt = null;
            CallEndpoint bestWatchBt = null;
            for (CallEndpoint ep : availableEndpoints) {
                if (ep == null || ep.getEndpointType() != CallEndpoint.TYPE_BLUETOOTH) continue;
                if (isWatchName(ep.getEndpointName())) {
                    if (bestWatchBt == null) bestWatchBt = ep;
                } else {
                    if (bestNonWatchBt == null) bestNonWatchBt = ep;
                }
            }

            long now = SystemClock.elapsedRealtime();
            if (bestNonWatchBt != null) {
                callState.headsetBtEndpoint = bestNonWatchBt;
                sLastNonWatchBtEndpoint = bestNonWatchBt;
                sLastNonWatchBtTs = now;
            }
            if (bestWatchBt != null) {
                callState.watchBtEndpoint = bestWatchBt;
                sLastWatchBtEndpoint = bestWatchBt;
                sLastWatchBtTs = now;
            }

            // ONLY filter watch out of available endpoints for OUTGOING calls (watch cannot originate VoIP).
            // For INCOMING calls, keep BOTH watch and headset available so whoever answers gets the audio!
            if (isGuardEnabled() && callState.isOutgoing && bestWatchBt != null && bestNonWatchBt != null) {
                List<CallEndpoint> filtered = new ArrayList<>(availableEndpoints.size());
                StringBuilder removed = new StringBuilder();
                for (CallEndpoint ep : availableEndpoints) {
                    if (ep != null && ep.getEndpointType() == CallEndpoint.TYPE_BLUETOOTH
                            && isWatchName(ep.getEndpointName())) {
                        if (removed.length() > 0) removed.append(", ");
                        removed.append(ep.getEndpointName());
                        continue;
                    }
                    filtered.add(ep);
                }
                HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg
                        + "] Outgoing VoIP: filtered watch endpoint(s) [" + removed
                        + "] from onAvailableCallEndpointsChanged; keeping headset: "
                        + bestNonWatchBt.getEndpointName());
                delegate.onAvailableCallEndpointsChanged(filtered);
                return;
            }

            delegate.onAvailableCallEndpointsChanged(availableEndpoints);
        }

        @Override
        public void onMuteStateChanged(boolean isMuted) {
            delegate.onMuteStateChanged(isMuted);
        }

        @Override
        public void onCallStreamingFailed(int reason) {
            delegate.onCallStreamingFailed(reason);
        }

        @Override
        public void onEvent(String event, Bundle extras) {
            delegate.onEvent(event, extras);
        }
    }

    private static final class Api31AudioHooks {
        static void install(final String pkg) {
            try {
                HookBridge.findAndHookMethod(
                        AudioManager.class,
                        "setCommunicationDevice",
                        AudioDeviceInfo.class,
                        new HookBridge.MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam param) {
                                if (!isGuardEnabled()) return;
                                if (param.args == null || param.args.length < 1) return;
                                if (!(param.args[0] instanceof AudioDeviceInfo)) return;
                                AudioDeviceInfo req = (AudioDeviceInfo) param.args[0];
                                int type = req.getType();
                                if (type != AudioDeviceInfo.TYPE_BLUETOOTH_SCO && type != DEVICE_TYPE_BLE_HEADSET) {
                                    return;
                                }
                                if (!isWatchName(req.getProductName())) return;

                                // If user answered an incoming call on the watch, ALLOW setCommunicationDevice(Watch)!
                                ClientCallState st = sCurrentCall;
                                if (isClientWatchAnswerWinner(st)) {
                                    HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg
                                            + "] Incoming VoIP answered on WATCH: allowing AudioManager.setCommunicationDevice("
                                            + req.getProductName() + ")");
                                    return;
                                }

                                if (param.thisObject instanceof AudioManager) {
                                    AudioManager am = (AudioManager) param.thisObject;
                                    List<AudioDeviceInfo> avail = am.getAvailableCommunicationDevices();
                                    if (avail != null) {
                                        for (AudioDeviceInfo dev : avail) {
                                            if (dev == null) continue;
                                            int dt = dev.getType();
                                            if ((dt == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || dt == DEVICE_TYPE_BLE_HEADSET)
                                                    && !isWatchName(dev.getProductName())) {
                                                param.args[0] = dev;
                                                HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg
                                                        + "] Redirected AudioManager.setCommunicationDevice: watch ("
                                                        + req.getProductName() + ") -> headset ("
                                                        + dev.getProductName() + ")");
                                                return;
                                            }
                                        }
                                    }
                                }
                            }
                        }
                );
                HookBridge.logInfo(TAG, "[VoipGuard][App:" + pkg + "] Hooked AudioManager.setCommunicationDevice");
            } catch (Throwable t) {
                HookBridge.logError(TAG, "[VoipGuard][App:" + pkg + "] Failed to hook AudioManager.setCommunicationDevice", t);
            }
        }
    }

    // ==================== Server-side Telecom Helpers ====================

    private static Object getForegroundCallFromEndpointCtrl(Object endpointCtrl) {
        try {
            Object callsManager = HookBridge.getObjectField(endpointCtrl, "mCallsManager");
            if (callsManager == null) return null;
            return HookBridge.callMethod(callsManager, "getForegroundCall");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object getForegroundCallFromRouteCtrl(Object routeCtrl) {
        try {
            try {
                Object cam = HookBridge.getObjectField(routeCtrl, "mCallAudioManager");
                if (cam != null) {
                    Object fg = HookBridge.callMethod(cam, "getForegroundCall");
                    if (fg != null) return fg;
                }
            } catch (Throwable ignored) {
            }
            Object cm = HookBridge.getObjectField(routeCtrl, "mCallsManager");
            if (cm != null) return HookBridge.callMethod(cm, "getForegroundCall");
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean isVoipCallObject(Object call) {
        if (call == null) return false;
        try {
            if (Boolean.TRUE.equals(HookBridge.callMethod(call, "isTransactionalCall"))) return true;
        } catch (Throwable ignored) {
        }
        try {
            if (Boolean.TRUE.equals(HookBridge.callMethod(call, "isSelfManaged"))) return true;
        } catch (Throwable ignored) {
        }
        try {
            if (Boolean.TRUE.equals(HookBridge.callMethod(call, "getIsVoipAudioMode"))) return true;
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean isCallIncoming(Object call) {
        if (call == null) return false;
        try {
            return Boolean.TRUE.equals(HookBridge.callMethod(call, "isIncoming"));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int getCallState(Object call) {
        if (call == null) return -1;
        try {
            Object s = HookBridge.callMethod(call, "getState");
            return s instanceof Integer ? (Integer) s : -1;
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private static boolean isEndpointBluetooth(Object callEndpoint) {
        try {
            Object type = HookBridge.callMethod(callEndpoint, "getEndpointType");
            return type instanceof Integer && ((Integer) type) == ENDPOINT_TYPE_BLUETOOTH;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isWatchEndpointServer(Object endpointCtrl, Object callEndpoint) {
        try {
            Object name = HookBridge.callMethod(callEndpoint, "getEndpointName");
            if (name instanceof CharSequence && isWatchName((CharSequence) name)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            Object macObj = HookBridge.callMethod(endpointCtrl, "getBluetoothAddress", callEndpoint);
            if (macObj instanceof String) {
                Object callsManager = HookBridge.getObjectField(endpointCtrl, "mCallsManager");
                if (callsManager != null) {
                    Object cam = HookBridge.callMethod(callsManager, "getCallAudioManager");
                    if (cam != null) {
                        Object routeCtrl = HookBridge.callMethod(cam, "getCallAudioRouteAdapter");
                        if (routeCtrl != null && isAddressWatchInRouteCtrl(routeCtrl, (String) macObj)) {
                            return true;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static Object findNonWatchBtEndpointServer(Object endpointCtrl, Object excludeEndpoint) {
        try {
            Object availObj = HookBridge.getObjectField(endpointCtrl, "mAvailableCallEndpoints");
            if (!(availObj instanceof Collection)) return null;
            Object excludeId = null;
            try {
                if (excludeEndpoint != null) excludeId = HookBridge.callMethod(excludeEndpoint, "getIdentifier");
            } catch (Throwable ignored) {
            }
            for (Object ep : (Collection<?>) availObj) {
                if (ep == null || ep == excludeEndpoint) continue;
                if (!isEndpointBluetooth(ep)) continue;
                if (excludeId != null) {
                    try {
                        Object id = HookBridge.callMethod(ep, "getIdentifier");
                        if (excludeId.equals(id)) continue;
                    } catch (Throwable ignored) {
                    }
                }
                if (!isWatchEndpointServer(endpointCtrl, ep)) {
                    return ep;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Object findWatchBtEndpointServer(Object endpointCtrl) {
        try {
            Object availObj = HookBridge.getObjectField(endpointCtrl, "mAvailableCallEndpoints");
            if (!(availObj instanceof Collection)) return null;
            for (Object ep : (Collection<?>) availObj) {
                if (ep == null || !isEndpointBluetooth(ep)) continue;
                if (isWatchEndpointServer(endpointCtrl, ep)) {
                    return ep;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static boolean isAddressWatchInRouteCtrl(Object routeCtrl, String address) {
        if (address == null || address.isEmpty()) return false;
        try {
            Object routesObj = HookBridge.getObjectField(routeCtrl, "mBluetoothRoutes");
            if (routesObj instanceof Map) {
                Object brm = null;
                try {
                    brm = HookBridge.getObjectField(routeCtrl, "mBluetoothRouteManager");
                } catch (Throwable ignored) {
                }
                for (Object val : ((Map<?, ?>) routesObj).values()) {
                    if (!(val instanceof BluetoothDevice)) continue;
                    BluetoothDevice dev = (BluetoothDevice) val;
                    if (!address.equalsIgnoreCase(dev.getAddress())) continue;
                    if (brm != null) {
                        try {
                            if (Boolean.TRUE.equals(HookBridge.callMethod(brm, "isWatch", dev))) {
                                return true;
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                    return isWatchBluetoothDevice(dev);
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static String findNonWatchBtAddressInRouteCtrl(Object routeCtrl, String excludeAddress) {
        try {
            Object routesObj = HookBridge.getObjectField(routeCtrl, "mBluetoothRoutes");
            if (!(routesObj instanceof Map)) return null;
            Object brm = null;
            try {
                brm = HookBridge.getObjectField(routeCtrl, "mBluetoothRouteManager");
            } catch (Throwable ignored) {
            }
            for (Object val : ((Map<?, ?>) routesObj).values()) {
                if (!(val instanceof BluetoothDevice)) continue;
                BluetoothDevice dev = (BluetoothDevice) val;
                String addr = dev.getAddress();
                if (addr == null || addr.isEmpty()) continue;
                if (excludeAddress != null && excludeAddress.equalsIgnoreCase(addr)) continue;

                boolean isWatch = false;
                if (brm != null) {
                    try {
                        isWatch = Boolean.TRUE.equals(HookBridge.callMethod(brm, "isWatch", dev));
                    } catch (Throwable ignored) {
                    }
                }
                if (!isWatch) {
                    isWatch = isWatchBluetoothDevice(dev);
                }
                if (!isWatch) {
                    return addr;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    // ==================== Shared Watch Detection ====================

    public static boolean isWatchBluetoothDevice(BluetoothDevice device) {
        if (device == null) return false;
        try {
            BluetoothClass btClass = device.getBluetoothClass();
            if (btClass != null && btClass.getDeviceClass() == BT_CLASS_WRIST_WATCH) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            Method getMeta = BluetoothDevice.class.getMethod("getMetadata", int.class);
            byte[] meta = (byte[]) getMeta.invoke(device, BT_METADATA_DEVICE_TYPE);
            if (meta != null && "Watch".equalsIgnoreCase(new String(meta))) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            return isWatchName(device.getName());
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isWatchName(CharSequence rawName) {
        if (rawName == null) return false;
        String lower = rawName.toString().trim().toLowerCase(Locale.US);
        if (lower.isEmpty()) return false;

        // Explicitly never classify headphones / earbuds as a watch
        if (lower.contains("wf-")
                || lower.contains("wh-")
                || lower.contains("airpods")
                || lower.contains("buds")
                || lower.contains("earbud")
                || lower.contains("earphone")
                || lower.contains("headphone")
                || lower.contains("headset")
                || lower.contains("freebuds")
                || lower.contains("beats")
                || lower.contains("bose")
                || lower.contains("jabra")
                || lower.contains("sennheiser")
                || lower.contains("shokz")
                || lower.contains("soundcore")
                || lower.contains("sony")
                || lower.contains("xm3")
                || lower.contains("xm4")
                || lower.contains("xm5")
                || lower.contains("xm6")
                || lower.contains("pods")) {
            return false;
        }

        return lower.contains("amazfit")
                || lower.contains("balance")
                || lower.contains("zepp")
                || lower.contains("huami")
                || lower.contains("t-rex")
                || lower.contains("trex")
                || lower.contains("cheetah")
                || lower.contains("falcon")
                || lower.contains("gtr")
                || lower.contains("gts")
                || lower.contains("bip")
                || lower.contains("garmin")
                || lower.contains("watch");
    }

    private static String safeDeviceLabel(BluetoothDevice dev) {
        if (dev == null) return "null";
        String name = "";
        try {
            name = dev.getName() != null ? dev.getName() : "";
        } catch (Throwable ignored) {
        }
        return dev.getAddress() + "/" + name;
    }

    private static String describeEndpoint(Object ep) {
        if (ep == null) return "null";
        try {
            Object name = HookBridge.callMethod(ep, "getEndpointName");
            Object id = HookBridge.callMethod(ep, "getIdentifier");
            return String.valueOf(name) + "/" + String.valueOf(id);
        } catch (Throwable ignored) {
            return ep.toString();
        }
    }
}
