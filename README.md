# NotifyBalance2Fix (v3.5)

Dual-API LSPosed / Xposed companion patch module (**libxposed API 101/102** + **legacy Xposed API 82**) for **Notify for Amazfit** (`com.mc.amazfit1`, verified on **v24.1.1+**, with dynamic auto-resolution across obfuscated updates) targeting **Amazfit Balance 2** (`MILI_LYON` / `0x920100`, Zepp OS 6) on **Xiaomi 17 Ultra (`25128PNA1G`, Android 16 / HyperOS)**.

---

## Dual Xposed API Architecture & LSPosed Scope

- **Modern libxposed API (`minApiVersion=101`, `targetApiVersion=102`)**: Entry point [`ModernXposedEntry`](src/com/amazfit/balance2fix/ModernXposedEntry.java) registered via `META-INF/xposed/{module.prop,java_init.list,scope.list}`. Strictly isolated with zero references to `de.robv.android.xposed.*` (enforced by automated `dexsql` verification in `build.ps1`).
- **Legacy Xposed API (`82+`)**: Entry point [`LegacyXposedEntry`](src/com/amazfit/balance2fix/LegacyXposedEntry.java) registered via `assets/xposed_init` and manifest `<meta-data>`.
- **Shared Core & Auto-Resolver**: [`HookBridge`](src/com/amazfit/balance2fix/HookBridge.java), [`NotifyAutoResolver`](src/com/amazfit/balance2fix/NotifyAutoResolver.java), [`NotifyWeatherHook`](src/com/amazfit/balance2fix/NotifyWeatherHook.java), [`VoipTelecomGuard`](src/com/amazfit/balance2fix/VoipTelecomGuard.java), [`ZeppAppMetadataManager`](src/com/amazfit/balance2fix/ZeppAppMetadataManager.java), and [`WhoscallCallerIdBridge`](src/com/amazfit/balance2fix/WhoscallCallerIdBridge.java).

### Recommended LSPosed Scope
| Package | Display Name | Purpose |
| :--- | :--- | :--- |
| `com.mc.amazfit1` | Notify for Amazfit | Weather, AGPS, BT Unlock, HA Bridge, `.zpk` Installer, Mini-App Metadata, VoIP BLE fix, Whoscall Notify lookup |
| `android` | 系統框架 (System Framework) | `system_server` Telecom hooks: dual-layer VoIP Bluetooth routing guard & early CallerDisplayName injection |
| `jp.naver.line.android` | LINE (and optional VoIP apps) | Client-side Core-Telecom VoIP audio routing protection |
| `gogolook.callgogolook2` | Whoscall | Captures offline & real-time cloud Caller ID / spam labels |
| `com.android.bluetooth` | 藍牙 (System App) | Injects Whoscall Caller ID into Bluetooth HFP `+CLIP` `<alpha>` for Balance 2 incoming call screen & Recent Calls |

---

## Features (6 Toggles in 4-Tab App UI)

The companion app ([`MainActivity`](src/com/amazfit/balance2fix/MainActivity.java)) is organized into a **4-tab bottom navigation UI** (`總覽`, `AGPS`, `HA`, `小程式`):

### 1. Weather Sync Fix
- Fixes Weather v6 sync and prevents stale GNSS cache overwrites on Zepp OS 6.

### 2. Zepp OS 6 AGPS Fix & Fast Transfer ([`docs/AGPS_FIX.md`](docs/AGPS_FIX.md))
- Reads real watch AGPS capability bitmask (`0x000F1C00`) and hardware update/expiration timestamps on Endpoint `0x0A` (`04 01 00 ...`, tags `0x08`/`0x09`/`0x0A`).
- Downloads & packs EPO (`0x8C`/`0x8D`/`0x8E`) or LTO (`0x8B`) into valid UIHH containers (`uih.bin`).
- Fixes the 12% BLE transfer stall and accelerates transfer from several minutes down to ~2.9 seconds (`BLEManager.x1` `mode=2` + `WRITE_TYPE_NO_RESPONSE`, `CONNECTION_PRIORITY_HIGH`, relaxed write timeout ceiling).
- Injects a one-click **Update AGPS** row with last-update & expiration timestamps into *Device > Band Settings > Settings*.

### 3. Xiaomi HyperOS Bluetooth Screen Unlock
- Integrates Xiaomi HyperOS Bluetooth unlock configuration directly inside Notify's Band Settings.

### 4. Dual-Layer Answer-Aware VoIP Bluetooth Routing ([`docs/VOIP_CALL_FIX.md`](docs/VOIP_CALL_FIX.md))
- **Watch Answering Fix (`NotifyWeatherHook`)**: Prevents immediate call drop when tapping Green Answer on Balance 2 (blocks false BLE `05 01` rejection while preserving genuine Red Hangup) and routes two-way HFP SCO voice audio cleanly while defending against HyperOS's 600ms watch deactivation timer.
- **Dual-Device Guard (`VoipTelecomGuard`, `system_server` + VoIP app)**: When **both** Bluetooth earbuds (e.g., Sony WF-1000XM5) and Amazfit Balance 2 are connected simultaneously:
  - **Outgoing VoIP calls**: Always stay on the Bluetooth earbuds (never hijacked to the watch).
  - **Incoming VoIP calls (Ringing)**: Suppresses premature app-initiated endpoint switches before the user answers.
  - **Answered on Watch**: Keeps two-way audio on the watch.
  - **Answered on Earbuds / Phone**: Keeps audio strictly on the earbuds and recovers back to earbuds if watch SCO drops.

### 5. Home Assistant Endpoint `0xA0` Bridge
- Hooks Zepp OS BLE HTTP Proxy Endpoint `0xA0` to bridge watch Home Assistant mini-apps directly to your Home Assistant instance with configurable URL, Long-Lived Access Token, and entity filter (`HA` tab).

### 6. Zepp OS 6 Mini-App `.zpk` Installer & Metadata Resolver
- **Safe DfuV5 `.zpk` Installer**: Installs local `.zpk` watch mini-apps directly from the `小程式` tab without corrupting BLE transfer state.
- **App Name & Icon Recovery ([`ZeppAppMetadataManager`](src/com/amazfit/balance2fix/ZeppAppMetadataManager.java))**: Resolves missing watch mini-app names and thumbnails in Notify's *Device > Apps* (`ZeppOsAppsStoreActivity`) by decoding local `.zpk` `"SOMH"` TGA icons to PNG, reading Zepp's MMKV `apptoken` (AES-128-CFB) or manual token, and querying the official Zepp Store metadata API (plus optional custom name overrides).

### 7. Whoscall Unknown Caller ID Bridge (`v3.5`, [`WhoscallCallerIdBridge`](src/com/amazfit/balance2fix/WhoscallCallerIdBridge.java))
- Bridges **Whoscall** offline database & real-time cloud Caller ID results to Amazfit Balance 2 for **non-contact cellular calls** (never overrides saved phonebook contacts):
  - **Whoscall Hook (`gogolook.callgogolook2`)**: Dynamically hooks Whoscall's `NumberDisplayInfo` builder and `RowInfo$Builder`, formatting clean business names (e.g. `Example Corp`) and localized spam/scam warnings (e.g. `⚠️ Example Promo (推銷)`).
  - **Bluetooth HFP `+CLIP` Injection (`com.android.bluetooth`)**: Hooks `HeadsetService.phoneStateChanged` and `HeadsetNativeInterface.phoneStateChange`. Known contacts and VoIP/non-cellular handles pass through with **0ms delay**; unknown cellular calls briefly defer the initial HFP ring (up to 750ms, typically released in ~40–70ms as soon as Whoscall responds) so the very first HFP `+CLIP` carries the Whoscall name onto Balance 2's native incoming call screen and **Recent Calls** history.
  - **Telecom & Notify Integration (`android` + `com.mc.amazfit1`)**: Injects `Call.setCallerDisplayName()` in `system_server` (skipping self-managed VoIP calls) and hooks Notify's caller lookup for missed-call / BLE alerts.

---

## Building & Deploying

### Prerequisites
- **JDK 17+** (`JAVA_HOME` set, or `javac` on `PATH`)
- **Android SDK** (`ANDROID_HOME` or `ANDROID_SDK_ROOT` set, with `platforms/android-34` and `build-tools/34.0.0` or newer)
- No Gradle installation required — `xposed_stubs/` is bundled in this repository and compiled as `compileOnly`.

### Build Command (Windows PowerShell)
```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
```
Output APK: `NotifyBalance2Fix.apk` (APK Signature Scheme v3; set `$env:NOTIFY_MOD_KEYSTORE` to reuse your existing signing key for seamless `adb install -r`). `build.ps1` automatically runs `dexsql` verification to guarantee zero framework stubs and strict libxposed API 102 isolation.

### Deploy via ADB
```powershell
adb install -r .\NotifyBalance2Fix.apk
adb shell am force-stop com.mc.amazfit1
adb shell am force-stop gogolook.callgogolook2
adb shell monkey -p com.mc.amazfit1 -c android.intent.category.LAUNCHER 1
```
*(Toggle Bluetooth OFF/ON to reload `com.android.bluetooth` immediately; reboot once to reload `system_server` Telecom hooks.)*

---

## Recent Version History
- **v3.5**: Whoscall Caller ID bridge to Balance 2 via Bluetooth HFP (`+CLIP`), Telecom, and Notify; clean business/spam formatting; cellular-only guard protecting VoIP HFP ringing.
- **v3.4**: Reorganized companion UI into 4 tabs (`總覽`, `AGPS`, `HA`, `小程式`) with bottom navigation bar and compact fixed header.
- **v3.3**: Dual-layer answer-aware VoIP Bluetooth routing guard (`system_server` + client VoIP app).
- **v3.2**: Fixed AGPS 12% stall, Zepp OS 6 mini-app metadata, and VoIP BT headset hijack.
- **v3.1**: Resolved missing watch mini-app names and thumbnails in `ZeppOsAppsStoreActivity`.
- **v3.0**: Added Home Assistant Endpoint `0xA0` bridge, Dynamic Auto-Resolver, and safe DfuV5 `.zpk` installer.
