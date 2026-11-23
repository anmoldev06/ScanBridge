# ScanBridge Project Status

**Current Version:** 1.8.0  
**Last Updated:** 2026-11-23  
**Active Phase:** Standalone Windows Installer Wizard & System Integration

---

## 1. Latest Enhancements (v1.8.0)

1. **Standalone Windows Installer App (`ScanBridge.Installer` -> `ScanBridge-Setup.exe`):**
   - **Self-Contained Setup Wizard:** Built modern WPF .NET 10 standalone installer application (`ScanBridge-Setup.exe`) styled with Claude warm editorial design system (`#FAF9F5` canvas, `#181715` header, `#CC785C` coral accents).
   - **Embedded Application Payload:** Embeds `ScanBridge.App.exe` directly inside installer resources; runs without needing any external installer dependencies (Inno Setup/WiX).
   - **Customizable System Integration Options:**
     - `[x] Create Desktop Shortcut`: Creates `%USERPROFILE%\Desktop\ScanBridge.lnk` with proper icons and working directory via COM.
     - `[x] Pin to Taskbar`: Pins ScanBridge directly to the Windows 10/11 Taskbar using Explorer Command Handler `{90AA3A4E-1CBA-4233-B8BB-535773D48449}` and user-pinned shortcuts.
     - `[x] Create Start Menu Shortcut`: Integrates with Windows Start Menu for instant Win key search.
     - `[ ] Launch on Windows Startup`: Auto-configures `HKCU\...\Run` for background tray startup on PC boot.
   - **Progress & Completion View:** Animated progress bar with step-by-step reporting, free disk space calculation, and 1-click `"Launch ScanBridge now"` checkbox.
   - **Windows Add/Remove Programs (Uninstaller) Support:**
     - Registers uninstaller in `HKCU\Software\Microsoft\Windows\CurrentVersion\Uninstall\ScanBridge`.
     - Supports `--uninstall` CLI flag to cleanly purge application files, desktop shortcuts, taskbar pins, and registry entries.

---

## 2. Prior Enhancements (v1.7.1)

1. **Multi-PC Discovery & Real-Time Server List (Android):**
   - **Multi-PC Tracking Engine (`DiscoveryListener.kt`):** Replaced single-server holder with a concurrent server map keyed by `ip:port`. Listens for all incoming UDP beacons on port 8766.
   - **Auto-Pruning:** Periodically purges offline PCs whose beacons haven't arrived in >6 seconds.
   - **Available Computers UI (`ScannerScreen.kt`):**
     - Lists all discovered PCs on the same Wi-Fi simultaneously with their PC Name, IP, and dynamic status badges.
     - 1-tap `[CONNECT]` button for each discovered PC.
     - Allows instant switching between PCs directly from the main scanning viewfinder.

2. **Connection Approval & Authorization Protocol (Windows PC & Phone):**
   - **Interactive Connection Request Overlay (`MainWindow.xaml`):**
     - When an unapproved phone attempts to connect, the PC displays a Claude-styled modal: `"Incoming Connection Request: Device '...' (IP) wants to connect."`
     - Prominently surfaces `[Accept & Connect]` and `[Decline]` buttons, with a `"Remember this device (auto-accept in future)"` checkbox.
     - Automatically brings the ScanBridge desktop window to front and focuses it when a request arrives.
   - **Protocol Handshake (`BarcodeWebSocketServer.cs` & `ScanBridgeWebSocketClient.kt`):**
     - Server sends `pairing_pending` when awaiting user approval; phone displays an amber `"WAITING PC..."` badge with prompt guide.
     - If user clicks `[Accept & Connect]`, PC sends `pair_success` and both devices transition to `CONNECTED`.
     - If user clicks `[Decline]` or 35s timeout elapses, PC closes with `CONNECTION_DECLINED` / `CONNECTION_TIMEOUT`, and phone cleanly displays the reason.
   - **Automated Verification:** Added 2 new unit tests for connection approval/decline in `WebSocketServerTests.cs` (28/28 tests passing).

---

## 2. Prior Enhancements (v1.7.0)

1. **Spreadsheet Enter Auto-Commit & Next-Row Jump Fix (Excel, Google Sheets, Chromium):**
   - **Root Cause:** When `Ctrl+V` paste was injected, Windows often still reported modifier key state (`VK_CONTROL`) when `VK_RETURN` was fired. In Excel and Google Sheets, `Ctrl + Enter` commits the cell value **without moving the cursor to the next row**! Additionally, 65ms was too fast for Chromium's async clipboard handler in Google Sheets, causing the Enter keystroke to be dropped. QR codes also frequently had trailing `\r\n` characters that locked cells into multi-line edit mode.
   - **Fix Implemented:**
     - **Explicit Modifier Release:** Before dispatching Enter/Tab suffix, `WindowsKeyboardInjector` explicitly forces `KEYEVENTF_KEYUP` for `VK_CONTROL`, `VK_LCONTROL`, `VK_SHIFT`, and `VK_MENU` (Alt), ensuring Enter is 100% pure Enter.
     - **Expanded Settle Delay:** Increased settle buffer to 125ms to allow Excel and web-based Google Sheets enough time to complete clipboard parsing before committing.
     - **Keystroke Hold Duration:** Suffix keypress hold duration extended to 35ms with hardware scan codes (`SCAN_RETURN = 0x1C`).
     - **Trailing Return Sanitization:** Cleaned `\r\n` from scanned QR codes so single cells receive clean strings without expanding into multi-line blocks.
     - **Dual Injection Mode Toggle:** Added UI toggle between **Auto-Paste (Ctrl+V)** (fastest) and **Direct Keystroke Typing** (simulates physical USB hardware scanner gun character-by-character).

2. **Windows Desktop App OTA Auto-Updater (`DesktopUpdateService.cs`):**
   - Direct In-App update engine for Windows portable executable (`ScanBridge.App.exe`).
   - Connects to GitHub Releases API (`anmoldev06/ScanBridge/releases/latest`) on startup and via manual button.
   - Live download progress bar within the WPF dashboard.
   - Self-updating script (`scanbridge_ota_update.bat`) seamlessly swaps the running `.exe` after process termination and auto-restarts into the new version with zero user ceremony.
   - Notification pill badge in the top bar: `⚡ Update Available`.

3. **Windows Startup Window Display & Null Safety Guard Fix:**
   - Added strict null guards in `MainWindow.xaml.cs` (`RadioMode_Checked`, `RadioSuffix_Checked`, `ChkRunInBackground_Changed`, `AddLog`, `UpdateModeLabel`).
   - Disambiguated `MessageBox` to `System.Windows.MessageBox.Show` in `App.xaml.cs`.
   - Redesigned "Connected Device" card layout into a two-line block to permanently prevent device name and IP strings from overlapping the section label.

4. **Spreadsheet Enter Key & Alt Key Focus Stealing Fix (Excel, Google Sheets, LibreOffice Calc):**
   - **Root Cause of "Enter works in Notepad but NOT in Spreadsheets":**
     - In `InjectSuffix`, the code was previously sending a synthetic `KEYEVENTF_KEYUP` for `VK_MENU` (Alt).
     - In Windows, tapping/releasing the Alt key fires `WM_SYSCOMMAND` (`SC_KEYMENU`), which **activates the Ribbon menu in Microsoft Excel and the top menu in Google Sheets / Calc**, immediately stealing keyboard focus away from the active cell editor!
     - When `VK_RETURN` was fired 15ms later, the cell was no longer focused — the Enter key was consumed by the Menu bar instead of the spreadsheet cell! In simple editors like Notepad, bare Alt keyup had no effect, which is why Enter worked everywhere else except spreadsheets.
   - **Fix Implemented:**
     - **Eliminated `VK_MENU` and `VK_SHIFT` releases:** Alt is never touched during key injection.
     - **Conditional Control Release:** Only releases `VK_CONTROL` if `GetKeyState(VK_CONTROL) < 0`.
     - **Default to Direct Keystrokes (Hardware Gun Style):** Sets `DirectTyping` as the recommended default mode (`KEYEVENTF_UNICODE` typing with 100ms settle delay and 40ms `VK_RETURN` keydown hold), accurately replicating physical USB barcode scanner guns without clipboard interference.
     - Synchronized both `dist/windows/ScanBridge.App.exe` and `C:\ScanBridge.exe`.

5. **Custom Device Name Configuration (Windows PC & Android Phone):**
   - **Windows PC Custom Display Name:**
     - Added "PC Display Name" input field in the Connection Details card on the Windows dashboard.
     - Persists custom name in `%LOCALAPPDATA%\ScanBridge\settings.json` (defaults to `Environment.MachineName`).
     - Updates UDP Auto-Discovery Beacon broadcasts, QR code pairing payload, and WebSocket `pair_success` payload dynamically when saved.
   - **Android Phone Custom Scanner Name:**
     - Added "Scanner Device Name" input field inside the Settings Dialog on the Android app.
     - Persists in `SharedPreferences` (defaults to `Build.MANUFACTURER + " " + Build.MODEL`).
     - Transmits custom scanner name in WebSocket `pair` handshake so the Windows receiver immediately displays the custom name (e.g., "Warehouse Scanner 1").
     - Reconnects automatically to push updated names in real-time.

## 2. Previous Enhancements (v1.6.0)

1. **In-App Self-Updating / OTA (Over-The-Air) Updates:**
   - Standalone GitHub Releases updater service (`AppUpdater.kt`) for sideloaded/direct APK distributions.
   - Automatically queries `anmoldev06/ScanBridge/releases/latest` in background or manually via Settings.
   - Shows a Claude-styled update card with version badge, package size, and release changelog.
   - In-app background APK downloader with live progress percentage bar.
   - Native `FileProvider` (`REQUEST_INSTALL_PACKAGES`) triggers the Android package installer directly on-device without needing a PC or manual browser download.

2. **Freely Adjustable & Resizable Scanner Viewfinder:**
   - Replaced static 260dp box with dynamic draggable viewfinder.
   - Tactile bottom-right drag handle (`Icons.Default.OpenInFull`) allows resizing width and height freely to fit any barcode shape.
   - **Aspect Ratio Presets:** 1-tap switches for **`1D Barcode`** (320 × 130 dp wide for parcel/shipping labels) and **`Square QR`** (260 × 260 dp standard).
   - **1-Tap Reset Button:** A dedicated "↺ Reset" button instantly restores the viewfinder to default 260 × 260 dp.
   - Dynamically adapts the 52% dark vignette camera mask, laser sweep line, and mathematical screen-space ROI candidate filter.
   - Viewfinder preference persisted across app restarts via `SharedPreferences`.

3. **Release-Only APK Distribution:**
   - Debug APK builds discontinued; exclusively builds signed release packages (`ScanBridge-v1.1.0-release.apk` & `ScanBridge-release.apk`).

---

## 2. Previous Enhancements (v1.5.2)

1. **Excel & Spreadsheet Enter Key Auto-Commit:**
   - Microsoft Excel requires a tiny buffer window to populate its cell from clipboard before accepting a commit key.
   - Fixed by introducing a 65ms settle delay between `Ctrl + V` (or typing) and the suffix key.
   - Suffix key (`Enter` / `Tab`) now transmits the physical hardware scan code (`SCAN_RETURN = 0x1C`, `SCAN_TAB = 0x0F`) with a 25ms keypress hold duration.
   - Results in flawless automatic row jumping in Excel (`Row 1 -> Enter -> Row 2 -> Enter -> Row 3`), Google Sheets, and accounting/inventory software.

2. **Pixel-Perfect Screen-Space Viewfinder Bounding:**
   - Barcode bounding boxes are now mathematically transformed from camera sensor space directly into **physical on-screen pixel coordinates** (`scale` + aspect ratio crop offset).
   - Dynamically tracks the exact screen location of the square viewfinder box via Compose `onGloballyPositioned`.
   - Any barcode or QR code outside the visible square boundary (such as neighboring QR codes on shipping labels) is **100% strictly rejected**.
   - If multiple codes are visible, only the code whose center is positioned directly inside the square crosshair is scanned.

2. **Custom Minimalist ScrollBars (Windows UI):**
   - Replaced ugly default Win32 gray scrollbars with slim, elegant Claude-styled rounded pill scrollbars (8px width, transparent track, warm beige `#D1CAC0` thumb that highlights in Coral `#CC785C` on hover).
   - Fixed text overlap bug in `Connected Device` label for long phone model names.

3. **Smart Auto-Zoom & Manual Zoom Modes (Mobile App):**
   - Added **`[ ⚡ AUTO ]`** mode alongside manual zoom pills (`1x`, `1.5x`, `2x`, `3x`).
   - Automatically zooms in to `2.0x` on far codes and un-zooms back to `1.0x` upon scan complete.

3. **Custom Brand Logo & Icons (PC & Mobile):**
   - Official bridge + barcode laser logo integrated on both Windows and Android launcher, tray, and window headers.

2. **Ultra-Strong Long-Distance Barcode Scanning:**
   - **Full HD 1080p Sensor Feed:** Camera pipeline switched to high-resolution 1080p (`1920x1080`) frame analysis, maintaining fine barcode stripe contrast from 2 to 3 meters away.
   - **Distance Zoom Selector:** Added `[ 1x | 1.5x | 2x | 3x ]` quick optical/digital zoom pills above the controls. Far-away barcodes can be zoomed instantly without losing focus.
   - **Continuous AF & Exposure:** Sensor continuously keeps barcodes sharply in focus.

3. **Darkened Screen Vignette Mask:**
   - Shaded overlay (52% opacity) covers everything outside the square viewfinder. Only the square active scanning area remains clear and illuminated.

4. **Strict Centered Code Disambiguation:**
   - When multiple barcodes/QRs appear in the camera view (e.g. shipping label containing an AWB barcode right next to a QR code), the analyzer strictly filters by boundary and mathematically selects the code closest to the crosshair center of the square. Codes outside the square boundary are completely rejected.

5. **SoundPool Scanner Gun Beep Engine:**
   - Real-time synthesized 2800 Hz WAV sound loaded directly into Android `SoundPool` with `USAGE_MEDIA`. Guaranteed loud, zero-latency playback that works even when phone ringtone/system sound is silenced. Auto-boosts media volume if muted.

6. **Auto-Release Trigger on Scan:**
   - Button immediately releases upon successful barcode decode, instantly halting camera analysis.

7. **Run in Background Toggle (Windows Desktop App):**
   - Checkbox to choose whether `[X]` minimizes to tray or completely terminates the application.

4. **Auto-Paste (Ctrl+V) + Clipboard Copy Dual Mode:**
   - Universal compatibility: Instead of raw unicode characters which can be dropped by browsers/Electron/ERP inputs, ScanBridge copies to clipboard and instantly fires a virtual `Ctrl + V` paste keystroke at the cursor.
   - Preserves user clipboard data and appends suffix key (Enter / Tab).

5. **Single-Instance Protection (Mutex):**
   - Eliminated socket address collisions (`WSAEADDRINUSE`) when launching multiple app instances.
   - Brings existing ScanBridge window to the front if opened again.

---

## 2. Test Execution Summary

- **Windows Tests:** 12 Passed, 0 Failed (`ScanBridge.Tests.dll`).
- **Android Tests:** Unit and UI builds successful (`assembleDebug`, Gradle).

---

## 3. Production Deliverables

- **Windows App:** [ScanBridge.App.exe](file:///d:/1.%20Projects/ScanBridge/dist/windows/ScanBridge.App.exe)
- **Android APK:** [ScanBridge-v1.0.0-debug.apk](file:///d:/1.%20Projects/ScanBridge/dist/android/ScanBridge-v1.0.0-debug.apk)
