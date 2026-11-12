# ScanBridge — Android Scanner

## Architecture
- **Language:** Kotlin
- **UI:** Jetpack Compose + Material3 (dark theme)
- **Min SDK:** 26 (Android 8.0) | **Target SDK:** 34
- **Camera:** CameraX (`ImageAnalysis` with `STRATEGY_KEEP_ONLY_LATEST`)
- **Barcode Detection:** Google ML Kit Barcode Scanning (13+ formats)
- **Network:** OkHttp WebSocket client with automatic reconnection
- **Persistence:** SQLite database (`ScanHistoryDbHelper`)

## Supported Barcode Formats
- 1D: Code 128, Code 39, Code 93, Codabar, EAN-13, EAN-8, UPC-A, UPC-E, ITF
- 2D: QR Code, Data Matrix, PDF-417, Aztec

## Build Instructions
```bash
# Run unit tests
.\gradlew.bat test

# Build Release and Debug APKs
.\gradlew.bat assembleRelease assembleDebug
```
Output APKs:
- `dist/android/ScanBridge-v1.0.0-release.apk`
- `dist/android/ScanBridge-v1.0.0-debug.apk`
