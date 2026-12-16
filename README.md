<div align="center">

  <img src="docs/logo.png" alt="ScanBridge Logo" width="140" />

  # ScanBridge

  **Turn your Android phone into an ultra-fast wireless barcode & QR scanner gun for Windows.**  
  *Sub-50ms local Wi-Fi transmission • Win32 keystroke & spreadsheet injection • On-device Text OCR • Zero cloud dependency.*

  [![Platform](https://img.shields.io/badge/Platform-Windows%2010%20%7C%2011%20%E2%80%A2%20Android%208%2B-181715?style=for-the-badge&logo=windows)](https://github.com/anmoldev06/ScanBridge/releases)
  [![.NET](https://img.shields.io/badge/.NET-10.0%20WPF-512BD4?style=for-the-badge&logo=dotnet)](https://dotnet.microsoft.com)
  [![Kotlin](https://img.shields.io/badge/Android-Kotlin%20%2B%20Compose-3DDC84?style=for-the-badge&logo=android)](https://developer.android.com)
  [![Release](https://img.shields.io/badge/Release-v1.4.3-CC785C?style=for-the-badge)](https://github.com/anmoldev06/ScanBridge/releases/latest)
  [![Latency](https://img.shields.io/badge/Latency-%3C50ms%20Local%20Wi--Fi-5DB872?style=for-the-badge)](#)

  <br />

  [**Download Latest Release**](https://github.com/anmoldev06/ScanBridge/releases/latest) • [**Features**](#-features) • [**Quick Start**](#-quick-start) • [**Controls & Modes**](#-controls--modes) • [**Architecture**](#-architecture--tech-stack) • [**Build From Source**](#-building-from-source)

</div>

---

## ⚡ Overview

**ScanBridge** replaces expensive dedicated USB and Bluetooth barcode guns with the smartphone already in your pocket. Powered by **CameraX** and **Google ML Kit** on Android and a native **.NET 10 WPF + Win32 `SendInput`** receiver on Windows, it decodes 1D/2D barcodes and printed text on-device and injects them directly into whatever window or spreadsheet cell your cursor is focused on.

Everything runs **100% locally over your Wi-Fi network** with no cloud servers, no subscriptions, and sub-50ms end-to-end latency. Whether you are entering inventory into **Microsoft Excel**, **Google Sheets**, an **ERP portal**, or a **POS terminal**, ScanBridge handles clipboard pasting, direct typing, modifier key cleanup, and automatic `Enter`/`Tab` row advancement seamlessly.

---

## ✨ Features

- 🎯 **Apple-Grade Fluid Camera HUD:** Edge-to-edge camera viewport, 2.5dp framing brackets, pulsating connection status dot, circular lens zoom dial (`AUTO`, `1x`, `1.5x`, `2x`, `3x`), and physical shutter spring physics.
- 🔒 **Continuous Hands-Free Lock Mode:** Lock the scanner active for rapid multi-item warehouse or retail scanning without holding the trigger, protected by a `1000ms` duplicate suppression window.
- 📝 **On-Device Text OCR Mode:** 1-tap mode switch from `BARCODE` to `TEXT OCR` using Google ML Kit Text Recognition to snap and beam printed serial numbers, invoices, and labels straight to your PC.
- 📊 **Excel & Google Sheets Auto-Row Jump:** Engineered `125ms` paste settle buffer, trailing `\r\n` sanitization, explicit modifier key release (`Ctrl`, `Shift`, `Alt`), and hardware scan code `Enter` (`0x1C`) so spreadsheets commit and move cleanly to the next row.
- ⌨️ **Dual-Mode Input Injection:** Switch between ultra-fast **Clipboard Paste (`Ctrl + V`)** and **Direct Keystroke Typing** (Win32 Unicode `SendInput`) for legacy ERPs that block paste.
- 📐 **Strict Screen-Space Viewfinder Bounding:** Only barcodes centered inside your resizable on-screen viewfinder box are decoded — neighboring codes on crowded shipping labels are ignored. Includes `1D Wide`, `Square QR`, and `Reset` presets.
- 🔭 **Smart Distance Auto-Zoom:** Automatically steps camera zoom to `2.0x` when holding on distant or tiny barcodes, then resets to `1.0x` immediately after decode.
- 🔊 **2800 Hz Hardware Scanner Beep:** Synthesized 85ms PCM wave played via Android `SoundPool` (`USAGE_MEDIA`) so acoustic scan confirmation stays loud even when notification volume is muted.
- 📡 **Zero-Config UDP Auto-Discovery & Approval:** Windows broadcasts a local UDP beacon on port `8766`. Android discovers nearby PCs in 1 tap (or via QR code pairing) with an interactive PC approval modal.
- 💿 **Standalone Windows Setup Wizard (`ScanBridge-Setup.exe`):** Self-contained installer with Desktop shortcut, **Pin to Taskbar**, Start Menu integration, Windows Startup toggle, and clean Control Panel uninstallation.
- ⚡ **In-App OTA Auto-Updates:** Built-in GitHub Releases updaters for both Android (APK download + package installer) and Windows (atomic executable replacement).

---

## 🚀 Quick Start

### 1. Install the Windows Receiver
Download and run **`ScanBridge-Setup.exe`** from the [Latest Release](https://github.com/anmoldev06/ScanBridge/releases/latest) (or run the portable single-file `ScanBridge.App.exe` directly with zero installation).
- Choose whether to create a **Desktop Shortcut**, **Pin to Taskbar**, or **Launch on Windows Startup**.

### 2. Install the Android Scanner
Download **`ScanBridge-release.apk`** from the [Latest Release](https://github.com/anmoldev06/ScanBridge/releases/latest) on your Android phone (Android 8.0+) and install it, granting **Camera** permission when prompted.

### 3. Connect & Scan
Ensure both devices are on the **same local Wi-Fi network**:
1. Open **ScanBridge** on Windows — it automatically starts listening on port `8765` and broadcasting on UDP `8766`.
2. Open **ScanBridge** on Android — tap **CONNECT** on the discovered PC banner (or tap the QR icon to scan the PC's pairing QR code), then click **Accept & Connect** on Windows.
3. Place your cursor in Excel, Notepad, or any app, and hold the shutter button (or enable **Lock Mode**) to scan!

---

## 🎮 Controls & Modes

| Platform | Control / Mode | Action |
| :--- | :--- | :--- |
| **Android** | **Hold Shutter Button** | Activates live ML Kit barcode scanning; auto-releases on decode |
| **Android** | **Lock Button** | Toggles continuous **Hands-Free Lock Mode** for rapid multi-item scanning |
| **Android** | **Mode Carousel (`BARCODE` / `TEXT OCR`)** | Switches between live barcode decoding and snap-to-capture Text OCR |
| **Android** | **Lens Dial (`AUTO`, `1x`, `1.5x`, `2x`, `3x`)** | Adjusts optical/digital zoom or enables automatic distance zoom |
| **Android** | **Viewfinder Drag Handle & Presets** | Resizes the active scan ROI (`1D Wide`, `Square QR`, `Reset`) |
| **Android** | **History / Settings** | Searchable local scan history with 1-tap copy & iOS grouped settings |
| **Windows** | **Injection Mode Toggle** | Switches between **Auto-Paste (`Ctrl + V`)** and **Direct Keystroke Typing** |
| **Windows** | **Suffix Selector** | Appends `Enter`, `Tab`, or `None` after each injected scan |
| **Windows** | **Run in Background** | Minimizes to System Tray on close (`[X]`) with single-instance mutex protection |

---

## 🛠️ Architecture & Tech Stack

```
+---------------------------+                +------------------------------+
|   Android Scanner App     |                |     Windows Receiver App     |
| (Jetpack Compose, CameraX)|                |    (WPF, .NET 10, Win32)     |
+---------------------------+                +------------------------------+
              |                                              |
              | --- UDP Auto-Discovery (Port 8766 Beacon) -> |
              |                                              |
              | <======== WebSocket (Port 8765) ===========> |
              |             Token-Authenticated JSON         |
              |                                              |
              | -- 2800 Hz SoundPool Beep & Haptics          | -- Win32 SendInput Paste / Typing
              | -- Strict Screen-Space Viewfinder ROI        | -- Hardware Scan Code Enter (0x1C)
              | -- On-Device ML Kit Barcode & Text OCR       | -- System Tray & Mutex Protection
```

### Repository Layout

```text
ScanBridge/
├── android/                         # Android application (Kotlin, Jetpack Compose, CameraX, ML Kit)
│   └── app/src/main/java/com/scanbridge/app/
│       ├── core/                    # Domain models & settings contracts
│       ├── network/                 # OkHttp WebSocket client & UDP discovery listener
│       ├── scanner/                 # BarcodeAnalyzer (ROI), FeedbackManager (SoundPool), OcrManager
│       ├── ui/                      # ScannerScreenModern, ScannerDialogs, ThemeTokens, ViewModel
│       └── updater/                 # In-app GitHub Releases APK updater
├── windows/                         # Windows desktop solution (.NET 10 C#)
│   ├── ScanBridge.App/              # WPF UI, system tray & OTA desktop updater
│   ├── ScanBridge.Core/             # Interfaces, domain models & settings
│   ├── ScanBridge.Input/            # Win32 SendInput Unicode & clipboard paste injector
│   ├── ScanBridge.Installer/        # Standalone Setup Wizard & Uninstaller (--uninstall)
│   ├── ScanBridge.Network/          # HttpListener WebSocket server & UDP discovery beacon
│   ├── ScanBridge.Pairing/          # SHA-256 token security, QR generator & IP resolver
│   └── ScanBridge.Tests/            # xUnit automated test suite (28 tests)
├── dist/                            # Release deliverables
│   ├── android/                     # ScanBridge-release.apk
│   └── windows/                     # ScanBridge-Setup.exe & ScanBridge.App.exe
├── docs/                            # Documentation assets (logo.png)
├── AGENTS.md                        # AI Agent & Developer Reference Guide
├── DESIGN-claude.md                 # Warm editorial design tokens
├── PRD.md                           # Product Requirements Document
└── PROJECT_STATUS.md                # Chronological changelog & release ledger
```

---

## 💻 Building From Source

### Prerequisites
- **Windows:** [.NET 10 SDK](https://dotnet.microsoft.com/download) (Windows 10 / 11 x64)
- **Android:** JDK 21 + Android SDK (API 34)

### Windows App & Installer
```powershell
# Run unit tests (28 tests)
dotnet test "windows\ScanBridge.Tests\ScanBridge.Tests.csproj"

# Publish standalone portable executable
dotnet publish "windows\ScanBridge.App\ScanBridge.App.csproj" -c Release -r win-x64 --self-contained false -p:PublishSingleFile=true -o "dist\windows"

# Publish standalone setup wizard (embeds ScanBridge.App.exe)
dotnet publish "windows\ScanBridge.Installer\ScanBridge.Installer.csproj" -c Release -r win-x64 --self-contained false -p:PublishSingleFile=true -o "dist\windows"
```

### Android App
```powershell
cd android

# Run unit tests
.\gradlew.bat testDebugUnitTest

# Assemble Release APK
.\gradlew.bat assembleRelease
```

---

## 📦 Release Deliverables

- **Windows Setup Wizard:** [`dist/windows/ScanBridge-Setup.exe`](dist/windows/ScanBridge-Setup.exe)
- **Windows Portable App:** [`dist/windows/ScanBridge.App.exe`](dist/windows/ScanBridge.App.exe)
- **Android Release APK:** [`dist/android/ScanBridge-release.apk`](dist/android/ScanBridge-release.apk)
