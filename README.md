# NotifyBalance2Fix (v3.10.0)

Dual-API LSPosed / Xposed companion patch module (**libxposed API 101/102** + **legacy Xposed API 82**) for **Notify for Amazfit** (`com.mc.amazfit1`, verified across **v24.0.3 – v24.1.6**, with on-device DEX auto-resolution across R8 obfuscated updates) targeting **Amazfit Balance 2** (`MILI_LYON` / `0x920100`, Zepp OS 6) on **Xiaomi 17 Ultra (`25128PNA1G`, Android 16 / HyperOS)**.

---

## Dual Xposed API Architecture & Dynamic Auto-Resolver

- **Modern libxposed API (`minApiVersion=101`, `targetApiVersion=102`)**: Entry point [`ModernXposedEntry`](src/com/amazfit/balance2fix/ModernXposedEntry.java) registered via `META-INF/xposed/{module.prop,java_init.list,scope.list}`. Strictly isolated with zero references to `de.robv.android.xposed.*` (enforced by automated `dexsql` verification in `build.ps1`).
- **Legacy Xposed API (`82+`)**: Entry point [`LegacyXposedEntry`](src/com/amazfit/balance2fix/LegacyXposedEntry.java) registered via `assets/xposed_init` and manifest `<meta-data>`.
- **On-Device DEX Auto-Resolver ([`NotifyAutoResolver`](src/com/amazfit/balance2fix/NotifyAutoResolver.java))**: Pure-Java DEX bytecode scanner (schema `1.8`, **29/29** core targets + dynamic field/method descriptors) that locates obfuscated Weather, AGPS, UIHH validator, BLE MTU, VoIP, Whoscall, and Home Assistant targets directly from Notify's `base.apk` in ~230–300ms on first launch after a Notify update (`0ms` cached on subsequent launches).
- **Shared Core Modules**: [`HookBridge`](src/com/amazfit/balance2fix/HookBridge.java), [`NotifyWeatherHook`](src/com/amazfit/balance2fix/NotifyWeatherHook.java), [`VoipTelecomGuard`](src/com/amazfit/balance2fix/VoipTelecomGuard.java), [`ZeppAppMetadataManager`](src/com/amazfit/balance2fix/ZeppAppMetadataManager.java), [`ZeppFirmwareChecker`](src/com/amazfit/balance2fix/ZeppFirmwareChecker.java), and [`WhoscallCallerIdBridge`](src/com/amazfit/balance2fix/WhoscallCallerIdBridge.java).

### Recommended LSPosed Scope
| Package | Display Name | Purpose |
| :--- | :--- | :--- |
| `com.mc.amazfit1` | Notify for Amazfit | Weather v6, 7-day ELPO/EPO AGPS, HyperOS BT Unlock, HA `0xA0` Bridge, `.zpk` DfuV5 Installer, Mini-App Metadata, Official Firmware Update Check, VoIP BLE fix, Whoscall Notify lookup |
| `system` | 系統框架 (System Framework) | `system_server` Telecom hooks: dual-layer VoIP Bluetooth routing guard & early `CallerDisplayName` injection |
| `jp.naver.line.android` | LINE (and optional VoIP apps) | Client-side Core-Telecom VoIP audio routing protection |
| `gogolook.callgogolook2` | Whoscall | Captures offline & real-time cloud Caller ID / spam labels |
| `com.android.bluetooth` | 藍牙 (System App) | Injects Whoscall Caller ID into Bluetooth HFP `+CLIP` `<alpha>` for Balance 2 incoming call screen & Recent Calls |

---

## Companion App UI & Features

The companion app ([`MainActivity`](src/com/amazfit/balance2fix/MainActivity.java)) provides a **4-tab bottom navigation UI** (`總覽`, `AGPS`, `HA`, `小程式`) with **7 feature toggles** plus dedicated firmware update, AGPS, Home Assistant, and mini-app management panels:

### 1. Weather Sync Fix
- Fixes Weather v6 sync (`Endpoint 14` + `BLE HTTP Proxy`) and blocks stale GNSS cache overwrites on Zepp OS 6, injecting accurate `place` metadata (`locationKey`, city/district, coordinates) into v6 JSON payloads.
- Dynamically resolves shifted `UserPreferences` getters/setters & coordinates (`L7`/`Cv`/`O7`/`P7`/`Q7`), `Weather`/`Daily`/`Hourly` model fields (preserving Hourly UV index), 1-arg/2-arg `WeatherSync` triggers, Weather v6 JSON Builder 12-arg `singleHour` method, and `WeatherActivity` manual update triggers across Notify updates.

### 2. Zepp OS 6 Official 7-Day ELPO AGPS & Fast Transfer ([`docs/AGPS_FIX.md`](docs/AGPS_FIX.md))
- **Official Zepp 7-Day ELPO (`0x95~0x98`, Default)** + **3-Day MediaTek EPO Fallback (`0x8C~0x8E`)**: Queries Zepp's official ELPO API (`manifest.json`), packs all 4 constellation ephemeris files (`ELPO_GPS`, `ELPO_GLO`, `ELPO_GAL`, `ELPO_BD_07days.DAT`) into a valid 234 KB UIHH container (`uih.bin`), and falls back cleanly to EPO if unavailable. Unsupported Broadcom LTO (`0x8B`) has been removed based on Balance 2's hardware capability mask (`0x000F1C00`: `LTO_0x8B=false`, `EPO_0x8C_8E=true`, `ELPO_0x95_98=true`).
- **Real `.DAT` Orbit Expiry Parser**: Decodes the actual 72-byte GPS-week/TOW orbit header from `.DAT` ephemeris records to report true satellite validity windows instead of hardcoded day offsets.
- **Notify `24.1.2+` UIHH Validator Bypass**: Dynamically hooks Notify's UIHH container validator (`e49.b` / `w79.b`) so valid ELPO containers (`0x95~0x98`, omitted from Notify's built-in `f49`/`x79` enum) are accepted instead of aborting at 12% before Endpoint `0x42` handshake.
- **Fast BLE Transfer (~3.9s for 234 KB ELPO)**: Dynamically hooks `BLEManager.B1`/`x1` (`mode=2`, zero 600ms sleep + `WRITE_TYPE_NO_RESPONSE`), requests `CONNECTION_PRIORITY_HIGH` via `W0(1, false, true)` bypassing the 120s cooldown, reads live negotiated MTU (`ble.g.y`/`v`/`w`), relaxes the 40ms write timeout, protects against merged chunk-timeout `Runnable` stalls (`naa.k()` / `v52.run()`), and reports real-time progress & `0x07 0x01` flash completion (`kaa.v(int)` / `.l(boolean)`).
- **Endpoint `0x0A` Hardware Inspection**: Supports both 4-arg (`jr7.k` / `lu7.k` with dynamic config item enum) and 2-arg queries to display real watch hardware AGPS update/expiration timestamps in both the `AGPS` tab and Notify's *Device > Band Settings > Settings*.

### 3. Xiaomi HyperOS Bluetooth Screen Unlock
- Injects Xiaomi HyperOS Bluetooth unlock configuration directly inside Notify's Band Settings menu.

### 4. Dual-Layer Answer-Aware VoIP Bluetooth Routing ([`docs/VOIP_CALL_FIX.md`](docs/VOIP_CALL_FIX.md))
- **Watch Answering & Notification Fix (`NotifyWeatherHook`)**:
  - Dynamically hooks `com.mc.miband1.model.d.<voipCallGetter>()` (`u6()` in `24.1.6`) and its obfuscated `Runnable` callers to prevent 20× generic notification spam in favor of clean native Endpoint `0x1E` call alerts.
  - Dynamically resolves `NotificationService50` singleton & Decline/Answer `PendingIntent` fields (`d1` / `v0` / `w0` in `24.1.6`) and call-ended callbacks (`nl9.g` / `nl9.c`) to fix LINE RemoteViews action extraction.
  - Prevents immediate call drops when tapping Green Answer on Balance 2 (blocks false BLE `05 01` rejection while preserving genuine Red Hangup) and defends HFP SCO voice routing against HyperOS's 600ms watch deactivation timer.
- **Dual-Device Audio Guard (`VoipTelecomGuard`, `system_server` + VoIP app)**: When **both** Bluetooth earbuds (e.g., Sony WF-1000XM5) and Amazfit Balance 2 are connected simultaneously:
  - **Outgoing VoIP calls**: Always stay on the Bluetooth earbuds (never hijacked to the watch).
  - **Incoming VoIP calls (Ringing)**: Suppresses premature app-initiated endpoint switches before the user answers.
  - **Answered on Watch**: Keeps two-way audio on the watch.
  - **Answered on Earbuds / Phone**: Keeps audio strictly on the earbuds and recovers back to earbuds if watch SCO drops.

### 5. Home Assistant Endpoint `0xA0` Bridge
- Hooks Zepp OS BLE HTTP Proxy Endpoint `0xA0` and dynamic Endpoint Manager lookup (`s90#b` / `h90#b`) to bridge watch Home Assistant mini-apps directly to your Home Assistant instance with configurable URL, Long-Lived Access Token, and entity filter (`HA` tab).

### 6. Zepp OS 6 Mini-App `.zpk` Installer & Metadata Resolver
- **Safe DfuV5 `.zpk` Installer**: Installs local `.zpk` watch mini-apps directly from the `小程式` tab using negotiated BLE MTU packet sizing without corrupting Notify's BLE GATT callback state.
- **App Name & Icon Recovery ([`ZeppAppMetadataManager`](src/com/amazfit/balance2fix/ZeppAppMetadataManager.java))**: Dynamically hooks `ZeppOsAppsStoreActivity` (`m0()` in `24.1.6`) and its adapter/list fields to restore missing mini-app names and thumbnails in Notify's *Device > Apps* by decoding local `.zpk` `"SOMH"` TGA icons to PNG, reading Zepp's MMKV `apptoken` (AES-128-CFB) or manual token, and querying the official Zepp Store metadata API (plus optional custom name overrides).

### 7. Whoscall Unknown Caller ID Bridge ([`WhoscallCallerIdBridge`](src/com/amazfit/balance2fix/WhoscallCallerIdBridge.java))
- Bridges **Whoscall** offline database & real-time cloud Caller ID results to Amazfit Balance 2 for **non-contact cellular calls** (never overrides saved phonebook contacts):
  - **Whoscall Hook (`gogolook.callgogolook2`)**: Dynamically hooks Whoscall's `NumberDisplayInfo` builder and `RowInfo$Builder`, formatting clean business names (e.g. `Example Corp`) and localized spam/scam warnings (e.g. `⚠️ Example Promo (推銷)`).
  - **Bluetooth HFP `+CLIP` Injection (`com.android.bluetooth`)**: Hooks `HeadsetService.phoneStateChanged` and `HeadsetNativeInterface.phoneStateChange`. Known contacts and VoIP/non-cellular handles pass through with **0ms delay**; unknown cellular calls briefly defer the initial HFP ring (up to 750ms, typically released in ~40–70ms once Whoscall responds) so the very first HFP `+CLIP` carries the Whoscall name onto Balance 2's native incoming call screen and **Recent Calls** history.
  - **Telecom & Notify Integration (`system` + `com.mc.amazfit1`)**: Injects `Call.setCallerDisplayName()` in `system_server` (skipping self-managed VoIP calls) and hooks Notify's dynamically auto-resolved caller lookup (`bp0.f -> ap0` in `24.1.6`) for missed-call / BLE alerts.

### 8. Standalone Official Firmware Update Checker ([`ZeppFirmwareChecker`](src/com/amazfit/balance2fix/ZeppFirmwareChecker.java))
- Queries Zepp's official `/devices/ALL/hasNewVersion` firmware endpoint directly using live Balance 2 metadata (`firmwareVersion`, `hardwareVersion`, `deviceSource`, `productId`, `productVersion`) read from Notify's `UserPreferences` — **no Zepp App, account login, or `apptoken` required**.
- Runs automatic background checks every 24 hours (with regional API host fallback) and posts an Android notification (`balance2_fw_update` channel) when a newer official firmware version is published.
- Shows current vs. latest firmware version, package size, release notes preview, and a manual check button in the `總覽` tab; pairs with Balance 2's built-in watch Wi-Fi OTA update menu to keep firmware updated without Zepp.

---

## Building & Deploying

### Prerequisites
- **JDK 17+** (`JAVA_HOME` set, or `javac` on `PATH`)
- **Android SDK** (`ANDROID_HOME` or `ANDROID_SDK_ROOT` set, with `platforms/android-34` and `build-tools/34.0.0` or newer)
- No Gradle installation required — `xposed_stubs/` is bundled in this repository and compiled as `compileOnly`.

### Offline regression checks

Run `python tests/check.py` from the project root on Windows with JDK 17, Android SDK platform 34, Python 3, Node.js and Windows PowerShell. The checks use local Android and Notify test doubles, simulated HA responses and temporary build tools. They do not install an APK or connect to a watch. Verify actual LSPosed scope, calls, location updates, Bluetooth transfers and HA commands on paired hardware.

### Build Command (Windows PowerShell)
```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
```
The build publishes `NotifyBalance2Fix.apk` after signature validation and the available DEX checks pass. Set `$env:NOTIFY_MOD_KEYSTORE` to the existing signing key for updates. If `dexsql` is unavailable, the build reports that the DEX checks were skipped.

### Upgrading from v3.9

Check that LSPosed shows System Framework (`system`) in the module scope after installation. Reboot once to reload `system_server`. The modern scope uses `system`. The legacy Xposed package callback and Android broadcast targets still use `android`.

### Upgrading from v3.8

Restart the scoped processes after updating. A reboot reloads system hooks. Start Notify, then open the module settings once to move existing HA and Zepp credentials to private preferences and synchronize them with Notify. Update the watch mini-app to HA Lights 1.0.1 separately to pick up the watch UI changes. The current app ID is unchanged.

### Deploy via ADB
```powershell
adb install -r .\NotifyBalance2Fix.apk
adb shell am force-stop com.mc.amazfit1
adb shell am force-stop gogolook.callgogolook2
adb shell monkey -p com.mc.amazfit1 -c android.intent.category.LAUNCHER 1
```
*(Toggle Bluetooth OFF/ON to reload `com.android.bluetooth` immediately; reboot once to reload `system_server` Telecom hooks.)*

---

## Version History

- **v3.10.0**: Added standalone official Balance 2 firmware update checker and 24-hour background reminder ([`ZeppFirmwareChecker`](src/com/amazfit/balance2fix/ZeppFirmwareChecker.java)) without requiring the Zepp App or a Zepp account token, plus an Overview tab firmware status/manual-check card, release notes preview, and `POST_NOTIFICATIONS` alert support.
- **v3.9.2** restores the Whoscall 8.53 caller display hook, searches one level deeper for renamed builders and retries failed registrations. Startup logs identify registered Whoscall methods without call data.

- **v3.9.1** corrects the modern System Framework scope and logs successful Telecom hook registration without call data.
- **v3.9** improves VoIP action selection and exact caller matching, isolates weather caches by location, and preserves failure reports. AGPS and mini-app transfers share a reservation. AGPS validates container data and waits for watch confirmation. DfuV5 checks each acknowledged offset. Module commands require a signing permission, reports check their source, and call-related processes receive only the two relevant switches. HA Lights 1.0.1 handles explicit power targets, HTTP errors and concurrent refreshes.
- **v3.8**: Full compatibility with **Notify `v24.1.2 – v24.1.6`** and expanded **`NotifyAutoResolver` (schema `1.8`, 29/29 targets)**:
  - Bypassed Notify `24.1.2+` UIHH container validator (`e49.b` / `w79.b`) to allow official Zepp ELPO tags (`0x95~0x98`) through Endpoint `0x42`.
  - Dynamic resolution for `BLEManager` Context/MTU (`C`/`B`, `ble.g.y`/`v`/`w`), `B1`/`W0(1, false, true)`, 4-arg Endpoint `0x0A` (`jr7.k`/`lu7.k` + config item enum), merged AGPS timeout `Runnable` (`c52`/`v52`), AGPS progress/completion hooks (`kaa.v`/`l` & `b11`/`z11.g`), `UpdateFirmwareActivity` `ProgressDialog`, `WeatherActivity` manual update (`q0`), `ZeppOsAppsStoreActivity` (`m0`), `WhoscallBridge` (`po0`/`bp0`), and VoIP (`model.d.u6` + callers, `NotificationService50` `d1`/`v0`/`w0`, `nl9.g`/`c`).
- **v3.6**: Switched default AGPS mode to official **Zepp 7-day ELPO (`0x95~0x98`)** with real 72-byte `.DAT` orbit expiry parsing, automatic EPO fallback, and removal of unsupported Broadcom LTO (`0x8B`).
- **v3.5**: Whoscall Caller ID bridge to Balance 2 via Bluetooth HFP (`+CLIP`), Telecom, and Notify; clean business/spam formatting; cellular-only guard protecting VoIP HFP ringing.
- **v3.4**: Reorganized companion UI into 4 tabs (`總覽`, `AGPS`, `HA`, `小程式`) with bottom navigation bar and compact fixed header.
- **v3.3**: Dual-layer answer-aware VoIP Bluetooth routing guard (`system_server` + client VoIP app).
- **v3.2**: Fixed AGPS 12% stall, Zepp OS 6 mini-app metadata, and VoIP BT headset hijack.
- **v3.1**: Resolved missing watch mini-app names and thumbnails in `ZeppOsAppsStoreActivity`.
- **v3.0**: Added Home Assistant Endpoint `0xA0` bridge, Dynamic Auto-Resolver, and safe DfuV5 `.zpk` installer.
