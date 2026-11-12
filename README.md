# ScanBridge

**Wireless Barcode & QR Scanner — Android to Windows over Local Wi-Fi**

ScanBridge transforms your Android smartphone into an ultra-fast, professional wireless barcode scanner gun for Windows PCs. It transmits decoded barcodes over local Wi-Fi with sub-50ms latency and automatically pastes and types into whichever window or cell your cursor is in (Microsoft Excel, Google Sheets, ERP portals, Notepad, Web Browsers).

---

## 🚀 Key Features

- **Dual-Mode Auto-Paste & Direct Typing:** Copies the scanned barcode to the Windows Clipboard and instantly injects it at the active cursor via Win32 `SendInput` (`Ctrl + V` + Hardware Scan Code `Enter` / `Tab`).
- **Excel & Spreadsheet Auto-Row Jump:** Specially engineered 65ms settle buffer and physical hardware scan code (`0x1C`) ensuring Excel commits the cell value and automatically jumps to the next row (`Row 1 ➔ Enter ➔ Row 2`).
- **Tactile "HOLD TO SCAN" Trigger:** Camera scanning only activates while holding the bottom button. Drops all frames when idle (0% CPU/battery usage) and automatically releases upon successful scan to eliminate duplicates.
- **Strict Screen-Space Viewfinder Bounding:** Only barcodes framed strictly inside the visible on-screen square boundary are processed. Neighboring codes (such as QR codes on shipping labels) are 100% ignored.
- **Smart Distance Auto-Zoom (1x to 3x):** Automatically detects distant or small barcodes and zooms in to `2.0x` for effortless long-range scanning, smoothly resetting to `1.0x` when done.
- **Authentic Hardware Scanner Gun Beep:** Real-time synthesized 2800 Hz sound loaded into Android `SoundPool` (`USAGE_MEDIA`). Loud and clear even when phone system sounds are muted.
- **Zero-QR Auto-Discovery:** Windows broadcasts a local UDP beacon on port 8766. Android finds the PC automatically and connects in 1 tap (or secondary QR pairing).
- **Run in Background & Mutex Protection:** Single-instance mutex prevents port collisions. "Run in background" setting controls whether closing minimizes to tray or completely exits.
- **Warm Editorial Claude UI:** Modern aesthetic on both platforms (warm cream canvas `#FAF9F5`, coral accents `#CC785C`, dark product surfaces `#181715`, and custom minimalist scrollbars).

---

## 📁 Repository Layout

```
ScanBridge/
├── android/                   # Android Jetpack Compose + ML Kit application
│   ├── app/src/main/java/com/scanbridge/app/
│   │   ├── core/              # Shared domain models
│   │   ├── network/           # WebSocket client & UDP discovery listener
│   │   ├── scanner/           # BarcodeAnalyzer (screen-space ROI) & FeedbackManager (SoundPool)
│   │   └── ui/                # ScannerScreen & ScannerViewModel
│   └── build.gradle.kts
│
├── windows/                   # Windows .NET 10 WPF desktop solution
│   ├── ScanBridge.App/        # WPF Dashboard & System Tray
│   ├── ScanBridge.Core/       # Contracts & Settings
│   ├── ScanBridge.Input/      # Win32 SendInput Unicode & paste injector
│   ├── ScanBridge.Network/    # WebSocket server & UDP beacon
│   ├── ScanBridge.Pairing/    # QR Code & Token Generator
│   └── ScanBridge.Tests/      # xUnit test suite (17 passed tests)
│
├── dist/                      # Pre-built release binaries
│   ├── android/
│   │   ├── ScanBridge-v1.0.0-release.apk
│   │   └── ScanBridge-v1.0.0-debug.apk
│   └── windows/
│       └── ScanBridge.App.exe
│
├── AGENTS.md                  # Comprehensive AI Agent & Architecture Reference
├── DESIGN-claude.md           # Visual design tokens & styling guide
├── PRD.md                     # Original Product Requirements Document
└── PROJECT_STATUS.md          # Chronological development & enhancement ledger
```

---

## 🛠️ Building & Verification

### Windows App (.NET 10)
```powershell
# Run unit tests
dotnet test "windows\ScanBridge.Tests\ScanBridge.Tests.csproj"

# Publish single-file portable executable
dotnet publish "windows\ScanBridge.App\ScanBridge.App.csproj" -c Release -r win-x64 --self-contained false -p:PublishSingleFile=true -o "dist\windows"
```

### Android App (Kotlin / Compose)
```powershell
cd android
# Build debug and release APKs
.\gradlew.bat assembleRelease assembleDebug
```

---

## 📦 Production Deliverables

- **Windows Desktop App:** [dist/windows/ScanBridge.App.exe](file:///d:/1.%20Projects/ScanBridge/dist/windows/ScanBridge.App.exe)
- **Android Release APK:** [dist/android/ScanBridge-v1.0.0-release.apk](file:///d:/1.%20Projects/ScanBridge/dist/android/ScanBridge-v1.0.0-release.apk)
- **Android Debug APK:** [dist/android/ScanBridge-v1.0.0-debug.apk](file:///d:/1.%20Projects/ScanBridge/dist/android/ScanBridge-v1.0.0-debug.apk)
