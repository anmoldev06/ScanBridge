# ScanBridge — AI Agent & Developer Reference Guide (`AGENTS.md`)

## 1. Project Overview & Architecture

**ScanBridge** is an ultra-fast, wireless barcode and QR scanner bridge that turns an Android smartphone into a physical handheld barcode scanner gun for Windows. 
It transmits decoded barcodes over local Wi-Fi with sub-50ms latency and injects them directly into the active Windows cursor using simulated keystrokes / clipboard paste.

```
+---------------------------+                +------------------------------+
|   Android Scanner App     |                |     Windows Receiver App     |
| (Jetpack Compose, CameraX)|                |    (WPF, .NET 10, Win32)     |
+---------------------------+                +------------------------------+
              |                                              |
              | --- UDP Auto-Discovery (Port 8766 Beacon) -> |
              |                                              |
              | <======== WebSocket (Port 8765) ===========> |
              |             Encrypted JSON Payloads          |
              |                                              |
              | -- Scan Done: Audio & Haptic Feedback        | -- Win32 SendInput Paste (Ctrl+V)
              | -- Strict Screen-Space Viewfinder ROI        | -- Hardware Scan Code Enter (0x1C)
              | -- Smart Distance Auto-Zoom (1x - 3x)        | -- System Tray & Mutex Protection
```

---

## 2. Repository Structure

```
ScanBridge/
├── android/                         # Android application (Kotlin, Jetpack Compose, CameraX)
│   ├── app/src/main/
│   │   ├── java/com/scanbridge/app/
│   │   │   ├── core/Models.kt       # Data contracts, state definitions
│   │   │   ├── network/             # WebSocket client, UDP discovery listener
│   │   │   ├── scanner/
│   │   │   │   ├── BarcodeAnalyzer.kt   # Screen-space ROI & ML Kit vision analysis
│   │   │   │   ├── FeedbackManager.kt   # 2800 Hz PCM SoundPool beep & haptics
│   │   │   │   └── OcrManager.kt        # ML Kit on-device Text Recognition
│   │   │   └── ui/
│   │   │       ├── ScannerScreen.kt       # Main scanner routing entry point
│   │   │       ├── ScannerScreenModern.kt # Apple-grade camera HUD, lens dial, shutter physics
│   │   │       ├── ScannerDialogs.kt      # iOS Inset Grouped Settings, History & Update sheets
│   │   │       ├── ScannerViewModel.kt    # State machine, hold trigger, auto-zoom
│   │   │       └── ThemeTokens.kt         # Centralized Apple Human Interface & Claude design tokens
│   │   └── res/                     # Icons, drawables, XML layouts
├── windows/                         # Windows desktop solution (.NET 10 C#)
│   ├── ScanBridge.App/              # WPF application & UI (Claude-styled warm editorial)
│   ├── ScanBridge.Core/             # Interfaces, domain models, settings
│   ├── ScanBridge.Input/            # Win32 SendInput Unicode & paste injector
│   ├── ScanBridge.Installer/        # Standalone Windows Setup Wizard & Uninstaller
│   ├── ScanBridge.Network/          # HttpListener WebSocket server, UDP beacon
│   ├── ScanBridge.Pairing/          # Token security, QR generator, IP resolver
│   └── ScanBridge.Tests/            # xUnit automated test suite (28 tests)
├── dist/                            # Production distribution binaries
│   ├── android/                     # Production APKs (ScanBridge.apk & ScanBridge-release.apk)
│   └── windows/                     # Standalone ScanBridge.App.exe & ScanBridge-Setup.exe
├── DESIGN-claude.md                 # Design system guidelines (warm editorial)
├── PRD.md                           # Original Product Requirements Document
└── PROJECT_STATUS.md                # Running changelog and development ledger
```

---

## 3. Core Android Subsystems

### A. Strict Screen-Space Viewfinder Bounding & Dynamic Sizing
- Barcode candidates returned by ML Kit are mapped from camera image space into **physical screen pixels** using `PreviewView.ScaleType.FILL_CENTER` aspect ratio scaling:
  ```kotlin
  val scale = max(screenWidth / imgW, screenHeight / imgH)
  val barcodeScreenX = box.centerX() * scale + ((screenWidth - imgW * scale) / 2f)
  val barcodeScreenY = box.centerY() * scale + ((screenHeight - imgH * scale) / 2f)
  ```
- Any barcode whose center falls outside the visible viewfinder boundary (`boxLeft..boxRight`, `boxTop..boxBottom`) is **completely discarded**.
- If multiple barcodes are inside the boundary, the analyzer selects the candidate closest to the exact crosshair center: `(dx^2 + dy^2)`.
- Viewfinder geometry is freely adjustable via bottom-right drag handle, with quick presets for 1D wide barcodes (320 × 130 dp) and square QR codes (260 × 260 dp), accompanied by an instant 1-tap "Reset" button.

### B. Apple-Grade Fluid HUD & Viewfinder UI (`ScannerScreenModern.kt`)
- Full edge-to-edge camera canvas eliminating heavy opaque cards.
- Refined 2.5dp corner brackets with subtle Apple Camera Yellow (`#FFD60A`) accent and precision autofocus crosshairs.
- Dynamic Island floating frosted glass status bar with pulsating connection dot (Green/Red) and PC name.
- Circular lens dial (`AUTO`, `1x`, `1.5x`, `2x`, `3x`) and horizontal mode carousel (`BARCODE`, `TEXT OCR`).
- Physical camera shutter trigger with pointer-down spring compression (`scale: 0.92f`, critically damped spring).
- Interactive floating result capsule with monospace barcode preview, format badge, and 1-tap copy button with checkmark feedback.

### C. iOS Inset Grouped Settings & Dialogs (`ScannerDialogs.kt`)
- Dark OLED (`#1C1C1E`) inset grouped layout matching Apple Human Interface Guidelines.
- Colored squircle icon badges for each setting (Zoom: Blue, Beep: Yellow, Vibration: Orange, Viewfinder: Green, Device: Cyan, PC: Indigo, Updates: Purple).
- Smooth iOS switches with `AppleCameraOrange` tracks.
- Dark frosted History Sheet with search filtering, format pills, and instant copy/delete controls.

### D. SoundPool Beep Engine (`FeedbackManager.kt`)
- Generates a standalone 85ms 2800 Hz sine-wave RIFF/WAV buffer with 5ms attack/decay ramps.
- Loaded into `SoundPool` with `AudioAttributes.USAGE_MEDIA`.
- Guaranteed loud, audible acoustic feedback even when system/notification volume is silenced.

### E. Hold-to-Scan & Auto-Zoom State Machine
- Touching "HOLD TO SCAN" (`ACTION_DOWN`) activates ML Kit analysis (`isScanningActive = true`).
- Lifting the finger (`ACTION_UP`) drops incoming frames at `ImageAnalysis` entry with 0% CPU/battery usage.
- Upon successful scan, trigger auto-releases, halting the camera stream immediately to prevent duplicate scans.
- When `AUTO` zoom is enabled, holding the trigger for >420ms without a decode automatically steps the camera to `2.0x` zoom, snapping back to `1.0x` immediately when scan completes.

### F. In-App Self-Updating / OTA Updates (`AppUpdater.kt`)
- Direct APK updates via GitHub Releases API (`anmoldev06/ScanBridge/releases/latest`).
- Detects newer semantic versions (`isNewerVersion`) and prompts user with an update modal and release changelog.
- In-app progress-tracked download into internal cache.
- Dispatches Android package installer intent via `FileProvider` (`REQUEST_INSTALL_PACKAGES`) for seamless on-device upgrading without PC.

---

## 4. Core Windows Subsystems

### A. Dual-Mode Input Injection (`WindowsKeyboardInjector.cs`)
- **Direct Paste (`Ctrl + V`)**: Fires `VK_CONTROL` + `VK_V` followed by a **125ms settle delay**.
- **Explicit Modifier Key Cleanup**:
  - Before firing Enter/Tab, the injector explicitly forces `KEYEVENTF_KEYUP` for `VK_CONTROL`, `VK_LCONTROL`, `VK_SHIFT`, and `VK_MENU` (Alt).
  - This prevents Excel and Google Sheets from misidentifying Enter as `Ctrl + Enter` (which commits cell value while remaining on the same row).
- **Hardware Scan Code Suffix**:
  - `Enter`: `VK_RETURN = 0x0D`, `SCAN_RETURN = 0x1C` (35ms hold duration).
  - `Tab`: `VK_TAB = 0x09`, `SCAN_TAB = 0x0F`.
- **Direct Keystroke Typing Fallback**: Allows typing character-by-character directly via Unicode inputs for ERPs and forms that reject clipboard paste.

### B. Windows In-App Self-Updating / OTA Updates (`DesktopUpdateService.cs`)
- Connects to GitHub Releases API (`anmoldev06/ScanBridge/releases/latest`) on startup and via UI.
- Progress-tracked download of single-file executable into temporary directory.
- Dispatches atomic replacement batch script (`scanbridge_ota_update.bat`) that waits for process exit, overwrites the target executable, and relaunches the updated app.

### C. Single-Instance Mutex & Tray Lifecycle
- Named Mutex `ScanBridge_SingleInstance_App_Mutex` prevents port 8765 address collisions (`WSAEADDRINUSE`).
- If another instance is launched, it restores and focuses the existing window via `SetForegroundWindow` and terminates immediately.
- "Run in background" checkbox controls whether clicking `[X]` minimizes to system tray or cleanly calls `Application.Current.Shutdown()`.

### D. Standalone Windows Setup Wizard & Uninstaller (`ScanBridge.Installer`)
- **Self-Contained Installer (`ScanBridge-Setup.exe`)**: Embeds `ScanBridge.App.exe` directly inside its assembly resources; extracts and provisions without external dependencies.
- **Integration Options**:
  - Desktop Shortcut (`%USERPROFILE%\Desktop\ScanBridge.lnk`) via WScript COM shell.
  - Pin to Windows Taskbar via explorer command handler (`{90AA3A4E-1CBA-4233-B8BB-535773D48449}`) & user-pinned shortcuts.
  - Start Menu Shortcut (`%APPDATA%\Microsoft\Windows\Start Menu\Programs\ScanBridge.lnk`).
  - Windows Startup auto-run (`HKCU\Software\Microsoft\Windows\CurrentVersion\Run`).
- **Windows Uninstaller Registration**: Registers clean entry in `HKCU\Software\Microsoft\Windows\CurrentVersion\Uninstall\ScanBridge` for Windows Settings / Control Panel uninstallation (`--uninstall`).

---

## 5. Build & Verification Commands

### Windows Verification
```powershell
# Run unit tests
dotnet test "windows\ScanBridge.Tests\ScanBridge.Tests.csproj"

# Build and publish single-file portable release
dotnet publish "windows\ScanBridge.App\ScanBridge.App.csproj" -c Release -r win-x64 --self-contained false -p:PublishSingleFile=true -o "dist\windows"

# Build and publish standalone installer wizard (ScanBridge-Setup.exe)
dotnet publish "windows\ScanBridge.Installer\ScanBridge.Installer.csproj" -c Release -r win-x64 --self-contained false -p:PublishSingleFile=true -o "dist\windows"
```

### Android Verification
```powershell
# Run unit tests
cd android
.\gradlew.bat testDebugUnitTest

# Assemble Release APK
.\gradlew.bat assembleRelease
```

---

## 6. Security & Networking Protocol

| Channel | Protocol | Port | Description |
| :--- | :--- | :--- | :--- |
| **Discovery** | UDP Broadcast | `8766` | PC broadcasts `{ service: "scanbridge", name: "PC", ip: "...", port: 8765, token: "..." }` every 1.5s |
| **Control & Data** | WebSocket | `8765` | Android establishes persistent connection; sends `{ type: "barcode", value: "...", format: "..." }` |
| **Token Guard** | SHA-256 Auth | Header | PC token persisted in `%LOCALAPPDATA%\ScanBridge\pairing_token.txt` |
