# ScanBridge

**Ultra-Fast Wireless Barcode & QR Scanner — Android to Windows over Local Wi-Fi**

ScanBridge transforms your Android smartphone into an ultra-fast, professional wireless handheld barcode scanner gun for Windows PCs. It transmits decoded barcodes and text over local Wi-Fi with sub-50ms latency and automatically injects them directly into the active cursor (Microsoft Excel, Google Sheets, ERP systems, Notepad, Point-of-Sale, Web Browsers).

---

## 🚀 Key Features

- **Dual-Mode Auto-Paste & Direct Typing:** Copies the scanned barcode to the Windows Clipboard and instantly injects it at the active cursor via Win32 `SendInput` (`Ctrl + V` + Hardware Scan Code `Enter` / `Tab`).
- **Excel & Spreadsheet Auto-Row Jump:** Specially engineered 125ms settle buffer and physical hardware scan code (`0x1C`) with explicit modifier release (`VK_CONTROL`, `VK_SHIFT`, `Alt`), ensuring Excel and Google Sheets commit the cell value and jump to the next row (`Row 1 ➔ Enter ➔ Row 2`).
- **Apple-Grade Fluid Camera HUD:** Full edge-to-edge camera canvas, precision 2.5dp corner brackets, live connection beacon dot, circular lens dial (`AUTO`, `1x`, `1.5x`, `2x`, `3x`), and physical shutter spring compression (`scale: 0.92f`).
- **Dual Scanning Modes (Barcode & Text OCR):** Instant 1-tap carousel switch between 1D/2D Barcode scanning and Google ML Kit on-device Text OCR snap.
- **Standalone Windows Setup Wizard (`ScanBridge-Setup.exe`):** Self-contained modern installer wizard with customizable destination, Desktop shortcut, Taskbar Pinning, Start Menu shortcut, Windows startup auto-run, and clean uninstaller registration.
- **Strict Screen-Space Viewfinder Bounding:** Only barcodes framed strictly inside the visible on-screen boundary are processed. Surrounding codes on shipping labels are 100% ignored. Viewfinder is dynamically resizable with 1D Wide & Square QR presets.
- **Smart Distance Auto-Zoom (1x to 3x):** Automatically detects distant or small barcodes and steps camera zoom to `2.0x`, smoothly resetting to `1.0x` upon decode.
- **Authentic Hardware Scanner Gun Beep:** Synthesized 85ms 2800 Hz sine wave loaded into Android `SoundPool` (`USAGE_MEDIA`). Loud and clear even when phone notification sounds are muted.
- **Zero-Config UDP Auto-Discovery:** Windows broadcasts a local UDP beacon on port 8766. Android discovers the PC automatically and connects in 1 tap, with interactive connection approval dialogs.
- **In-App OTA Auto-Updates:** Direct GitHub Releases update engines for both Android (APK download & package installer intent) and Windows (atomic process replacement).

---

## 📁 Repository Layout

```
ScanBridge/
├── android/                         # Android application (Kotlin, Jetpack Compose, CameraX)
│   ├── app/src/main/
│   │   ├── java/com/scanbridge/app/
│   │   │   ├── core/Models.kt       # Data contracts, settings state
│   │   │   ├── network/             # WebSocket client & UDP discovery listener
│   │   │   ├── scanner/             # BarcodeAnalyzer, FeedbackManager (SoundPool), OcrManager
│   │   │   └── ui/                  # ScannerScreenModern, ScannerDialogs, ThemeTokens, ViewModel
│   │   └── res/                     # Vector icons, drawables, XML layouts
├── windows/                         # Windows desktop solution (.NET 10 C#)
│   ├── ScanBridge.App/              # WPF application & UI (Claude-styled warm editorial)
│   ├── ScanBridge.Core/             # Interfaces, domain models, settings
│   ├── ScanBridge.Input/            # Win32 SendInput Unicode & paste injector
│   ├── ScanBridge.Installer/        # Standalone Windows Setup Wizard & Uninstaller
│   ├── ScanBridge.Network/          # HttpListener WebSocket server, UDP beacon
│   ├── ScanBridge.Pairing/          # Token security, QR generator, IP resolver
│   └── ScanBridge.Tests/            # xUnit automated test suite (28 tests)
├── dist/                            # Production distribution binaries
│   ├── android/                     # Production APK (ScanBridge-release.apk)
│   └── windows/                     # Standalone ScanBridge.App.exe & ScanBridge-Setup.exe
├── AGENTS.md                        # Comprehensive AI Agent & Architecture Reference
├── DESIGN-claude.md                 # Visual design tokens & styling guide
├── PRD.md                           # Original Product Requirements Document
└── PROJECT_STATUS.md                # Chronological development & enhancement ledger
```

---

## 🛠️ Building & Verification

### Windows App & Installer (.NET 10)
```powershell
# Run automated test suite (28 tests)
dotnet test "windows\ScanBridge.Tests\ScanBridge.Tests.csproj"

# Build single-file portable release
dotnet publish "windows\ScanBridge.App\ScanBridge.App.csproj" -c Release -r win-x64 --self-contained false -p:PublishSingleFile=true -o "dist\windows"

# Build standalone installer wizard (ScanBridge-Setup.exe)
dotnet publish "windows\ScanBridge.Installer\ScanBridge.Installer.csproj" -c Release -r win-x64 --self-contained false -p:PublishSingleFile=true -o "dist\windows"
```

### Android App (Kotlin / Compose)
```powershell
cd android

# Run unit tests
.\gradlew.bat testDebugUnitTest

# Assemble Release APK
.\gradlew.bat assembleRelease
```

---

## 📦 Production Deliverables

- **Windows Setup Wizard:** [dist/windows/ScanBridge-Setup.exe](file:///d:/1.%20Projects/ScanBridge/dist/windows/ScanBridge-Setup.exe)
- **Windows Standalone Portable App:** [dist/windows/ScanBridge.App.exe](file:///d:/1.%20Projects/ScanBridge/dist/windows/ScanBridge.App.exe)
- **Android Release APK:** [dist/android/ScanBridge-release.apk](file:///d:/1.%20Projects/ScanBridge/dist/android/ScanBridge-release.apk)
