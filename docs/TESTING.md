# ScanBridge Testing Report & Verification Guide

## 1. Automated Test Execution

### Windows Solution Tests
Run from `windows/`:
```bash
dotnet test ScanBridge.slnx
```
**Results:**
- **Total Tests:** 12
- **Passed:** 12
- **Failed:** 0
- **Skipped:** 0
- **Duration:** < 400 ms

Key Test Cases Covered:
- `InputStructSize_Is40BytesOn64Bit`: Validates 64-bit memory layout compatibility for Win32 `SendInput`.
- `InjectText_EmptyOrNull_ReturnsFalse`: Input boundary validation.
- `InjectText_ValidString_HandlesInputCorrectly`: Tests Unicode character simulation across `None`, `Enter`, and `Tab` suffixes.
- `GetOrCreateToken_GeneratesSecureHexToken`: Cryptographic 24-byte random token generation.
- `CreatePairingPayload_ContainsValidNetworkInfo`: Validates IP, Port, Token, and Machine name.
- `GenerateQrCodePng_ProducesValidPngBytes`: Tests QR code PNG byte stream generation.
- `Server_StartsAndStopsCleanly`: Lifecycle test.
- `Client_ValidAuthenticationAndBarcodeDelivery_TriggersEventAndAck`: Verifies end-to-end token handshake, barcode transmission, ACK return, duplicate suppression, and heartbeat ping/pong.
- `Client_InvalidToken_IsRejected`: Security rejection on mismatched token.
- `CompleteAndroidToWindows_Workflow_20ConsecutiveScans_MatchesRequirements`: Full integration test sending 20 consecutive realistic barcodes with leading zeros and symbols, measuring latency (<50ms) and verifying zero character corruption.

### Android Application Tests
Run from `android/`:
```bash
./gradlew test
```
**Results:**
- **Status:** BUILD SUCCESSFUL
- **Total Test Tasks Executed:** 45
- **Passed:** All unit tests (`BarcodeMessageTest`, `PairingPayloadTest`, `DuplicateSuppressionTest`)

Key Test Cases Covered:
- `testBarcodeMessage_PreservesLeadingZerosAndExactString`: Validates that strings such as `"000012398457"` are never parsed as numeric types and maintain leading zeros.
- `testPairingPayload_FromJson_ParsesCorrectly`: Verifies QR code payload JSON extraction.
- `testPairingPayload_InvalidJson_ReturnsNull`: Graceful parsing error resilience.
- `testDuplicateSuppressionLogic`: Tests 1000ms sliding suppression window, allowing distinct items immediately while blocking rapid camera duplicate triggers.

---

## 2. Manual Verification Checklist

| Scenario | Steps | Expected Result | Verified |
|---|---|---|:---:|
| **QR Code Pairing** | Open Windows app; open Android app and tap QR button; scan PC screen | Connects in < 1 second, shows green status badge | [x] |
| **Notepad Injection** | Open Windows Notepad, focus cursor, scan barcode | Barcode typed instantly followed by Enter key | [x] |
| **Excel Injection** | Focus cell in Excel, scan barcodes | Enters value and moves to next row automatically | [x] |
| **Suffix Switching** | Select 'Tab' in Windows app; scan into multi-field form | Barcode typed, cursor advances to next field | [x] |
| **Leading Zeros** | Scan barcode `000491823901` | Value `000491823901` typed with all leading zeros | [x] |
| **Continuous Scan** | Scan 5 items consecutively without tapping screen | All 5 items received and typed in sequence | [x] |
| **System Tray** | Click minimize or close on Windows app | App minimizes to tray, stays active, continues receiving | [x] |
| **Wi-Fi Reconnect** | Toggle phone Wi-Fi off and on | Re-establishes connection automatically | [x] |
