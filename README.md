<p align="center">
  <img src="docs/logo.svg" width="128" height="128" alt="BatteryLock Logo">
</p>

<h1 align="center">BatteryLock</h1>

<p align="center">
  <b>Child-safe Android battery guard that locks at &le; 20% and enforces anti-yo-yo dynamic charging commitments (min 50%, +20% up to 80%) — with 3-stage traffic-light handoff to ChargeLock and remote parent override via Google Family Link.</b>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Platform-Android%20Phone%20%7C%20Tablet-3DDC84?logo=android&logoColor=white" alt="Platform">
  <img src="https://img.shields.io/badge/Min%20SDK-30%20(Android%2011%2B)-0091EA" alt="Min SDK">
  <img src="https://img.shields.io/badge/Anti--Yo--Yo-%E2%89%A420%25%20%7C%20%2B20%25%20%E2%86%92%2080%25-FF1744" alt="Threshold">
  <img src="https://img.shields.io/badge/Companion-ChargeLock-00C853" alt="Companion App">
  <img src="https://img.shields.io/badge/License-MIT-00C853" alt="License">
</p>

---

## Overview

**BatteryLock** protects children's tablets and phones from deep-discharge battery wear and eliminates micro-charging ("yo-yo" charging at `21% → 25% → 21%`).

- When battery level drops to **20% or below**, BatteryLock immediately locks the screen and requires charging to **at least 50%**.
- Whenever a charger (`AC`, `USB`, or wireless) is plugged in while battery is **below 80%**, BatteryLock strictly commits a dynamic charge target at second 0: **`min(80%, max(50%, startLevel + 20%))`** (persisted in `DeviceProtectedStorage` across reboots).
  - Plugging in at `21%` → must charge to **`50%`** (closes the `21%` loophole).
  - Plugging in at `48%` → must charge to **`68%`** (prevents shifting micro-charging to `48%–50%`).
  - Plugging in at `65%` → must charge to **`80%`** (Li-ion friendly ceiling).
  - Plugging in at `≥ 80%` → **free zone** (no mandatory commitment).

> **Companion Ecosystem**: Built as a sibling APK to [**ChargeLock**](https://github.com/Ravizikrillah/ChargeLock) so parents can independently toggle/block **BatteryLock** remotely in **Google Family Link** (e.g., while traveling without a charger) while keeping **ChargeLock** active.

---

## 3-Stage Traffic-Light Handoff (`Red → Amber → Green`)

<p align="center">
  <img src="docs/screen-preview.svg" width="720" alt="BatteryLock to ChargeLock Seamless Handoff">
</p>

---

## Key Features

- **Anti-Yo-Yo Dynamic Charge Commitment (`BatteryLockState`)**:
  - **Low-Battery Floor (`≤ 20%`)**: Activates mandatory charge commitment (`target = 50%`), persisted in `DeviceProtectedStorage` across reboots.
  - **Strict Plug-In Commitment (`< 80%`)**: Connecting any charger (`AC`, `USB`, wireless) below `80%` immediately locks a dynamic target `min(80%, max(50%, startLevel + 20%))`.
  - **Immutable Target Until Fulfilled**: Once committed, the target stays fixed even if the cable is unplugged and re-plugged (fair against loose cables) or if the battery drains lower (prevents draining to lower the target).
  - **Anti-Cheat Early Unplug**: Unplugging before reaching the target immediately re-locks with *"⚠️ BELOW X% TARGET"*.
  - **Clean Release (`≥ target` or `BATTERY_STATUS_FULL`)**: Clears commitment cleanly — safe for hardware Battery Protection / Conservation Mode — and stays satisfied for the remainder of that plug-in session without re-triggering on subsequent `+1%` ticks.

- **Zero-Flicker Traffic-Light Morph & Sync with [ChargeLock](https://github.com/Ravizikrillah/ChargeLock)**:
  - Uses the exact same `#0F0F0F` obsidian canvas, `220dp` animated ring, and `54sp` typography as **ChargeLock**.
  - Syncs active dynamic target (`SYNC_TARGET` / `REQUEST_TARGET_SYNC`) to **ChargeLock** so kids get clear traffic-light cues: **Red** (unplugged lock) → **Amber** (charging toward target with progress bar) → **Green** (target reached, ready to unplug).

- **Remote Parental Override via Google Family Link**:
  - No secret PINs for kids to guess on-device.
  - Because **BatteryLock** is a standalone APK (`com.ravi.batterylock`), parents can remotely **Block** `BatteryLock` from **Google Family Link** during travel emergencies. When **Unblocked** later (`MY_PACKAGE_UNSUSPENDED`), any old unfinished commitment is automatically reset before resuming live monitoring.

- **Stealth Launcher Footprint**:
  - Uses `CATEGORY_INFO` + `excludeFromRecents="true"` — completely hidden from the Home Screen, App Drawer, and Recent Apps list.

- **Automatic Multi-Language Localization**:
  - Automatically follows the device's system language (`ACTION_LOCALE_CHANGED` + Android 13+ `localeConfig`) out-of-the-box: **English**, **Bahasa Indonesia**, **Bahasa Melayu**, **Japanese (日本語)**, **Korean (한국어)**, **Simplified Chinese (简体中文)**, **Arabic (العربية — RTL)**, and **Spanish (Español)**.

---

## State Machine & Architecture

```mermaid
stateDiagram-v2
    [*] --> NormalUsage : Battery > 20% (Unplugged)
    NormalUsage --> LowBatteryLock : Drops to <= 20% (Target = 50%, Red)
    NormalUsage --> ChargingAmber : Plugged in at < 80% (Target = min(80, max(50, level + 20)))
    NormalUsage --> ChargingGreen : Plugged in at >= 80% (Free Zone)
    LowBatteryLock --> ChargingAmber : Charger Plugged In (Red -> Amber Morph)
    ChargingAmber --> EarlyUnplugLock : Unplugged before Target (Red)
    EarlyUnplugLock --> ChargingAmber : Re-plugged (Keeps Original Target)
    ChargingAmber --> ChargingGreen : Reaches Target or BATTERY_STATUS_FULL (Amber -> Green)
    ChargingGreen --> NormalUsage : Charger Unplugged
```

---

## Quick Install & One-Command ADB Setup

```bash
# 1. Build Debug APK
./gradlew assembleDebug

# 2. Install APK
adb install -r app/build/outputs/apk/debug/app-debug.apk

# 3. Grant Overlay, Notification, & OEM Background Exemptions (Samsung One UI / Xiaomi / etc.)
adb shell appops set com.ravi.batterylock SYSTEM_ALERT_WINDOW allow
adb shell appops set com.ravi.batterylock RUN_IN_BACKGROUND allow
adb shell appops set com.ravi.batterylock RUN_ANY_IN_BACKGROUND allow
adb shell pm grant com.ravi.batterylock android.permission.POST_NOTIFICATIONS
adb shell dumpsys deviceidle whitelist +com.ravi.batterylock

# 4. Start Monitoring Service Immediately
adb shell am broadcast -a com.ravi.batterylock.WAKE_CHECK -p com.ravi.batterylock
```

---

## Project Structure

```text
app/src/main/
├── AndroidManifest.xml
├── java/com/ravi/batterylock/
│   ├── BatteryLockApp.kt         # Auto-starts foreground service when unsuspended
│   ├── BatteryLockState.kt       # Direct-boot safe 20% -> 50% hysteresis persistence
│   ├── BootReceiver.kt           # Boot, package update, & Family Link unblock receiver
│   ├── BatteryMonitorService.kt  # Real-time battery threshold monitor
│   ├── LockActivity.kt           # Full-screen Compose lock UI with seamless color morph
│   ├── MainActivity.kt           # Permission diagnostics & status screen
│   └── ui/theme/                 # Material 3 crimson/amber theme definitions
└── res/                          # Custom vector icons & zero-flicker lock theme
```

---

## Companion App

| App | Role | Family Link Control |
| :--- | :--- | :--- |
| [**ChargeLock**](https://github.com/Ravizikrillah/ChargeLock) | Locks device **while charging** until cable is unplugged | Keep **Always Allowed** |
| **BatteryLock** *(this repo)* | Locks device at **≤ 20%** until charged to **≥ 50%** | **Block** temporarily in Family Link during travel emergencies |

---

## License

Released under the [MIT License](LICENSE).
