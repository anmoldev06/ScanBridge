# PRD.md — Wireless Barcode Scanner
## Android to Windows | Local Wi-Fi | Real-Time Keyboard Input

**Project Type:** Android + Windows Desktop Application  
**Project Name:** ScanBridge  
**Version:** 1.0  
**Status:** Ready for Development

---

# 1. Project Overview

Build a fast, lightweight wireless barcode scanning system that turns an Android smartphone into a wireless barcode scanner for a Windows PC.

The user scans a barcode using their phone's camera. The barcode is transmitted instantly over the local Wi-Fi network to a Windows application, which types the scanned value into whichever input field is currently active on the PC.

The experience should be similar to using a physical USB barcode scanner.

### Core Workflow

1. Open ScanBridge on Windows.
2. Open ScanBridge on Android.
3. Pair both devices using a QR code.
4. Keep both devices connected to the same Wi-Fi network.
5. Open any application on Windows and focus an input field.
6. Scan a barcode using the Android camera.
7. The barcode automatically appears at the PC's active cursor position.
8. The scanner becomes ready for the next barcode.

**Primary objective:** Minimum scanning-to-typing latency, reliable transmission and a smooth continuous scanning experience.

# 2. Target Platforms

### Android Application

- Platform: Android
- Language: Kotlin
- UI: Jetpack Compose
- Minimum Android version: Android 8.0 (API 26)
- Architecture: MVVM
- Camera: CameraX
- Barcode detection: Google ML Kit Barcode Scanning

### Windows Application

- Platform: Windows 10 and Windows 11 (64-bit)
- Language: C#
- Framework: .NET 10 (or latest stable compatible LTS)
- UI: WPF or WinUI 3
- Background operation: Windows System Tray
- Keyboard input: Windows SendInput API

Use stable, actively maintained dependencies.

# 3. System Architecture

The application consists of two independent applications communicating over a local network.

### Android → Windows

**Android Scanner**
- Captures camera frames.
- Detects barcodes using ML Kit.
- Validates and processes detected values.
- Sends barcode data through WebSocket.

**Windows Receiver**
- Hosts a local WebSocket server.
- Accepts authenticated Android connections.
- Receives barcode messages.
- Validates received data.
- Types barcode into the currently focused Windows application.

### Communication Protocol

Use WebSocket over TCP on the local network.

Requirements:

- Low-latency communication.
- Persistent connection.
- Automatic reconnection.
- Message acknowledgement.
- Unique scan IDs.
- Duplicate message protection.
- Connection heartbeat.
- No external cloud server.
- No internet requirement.

Default configurable port: `8765`.

# 4. Android Application — Functional Requirements

## 4.1 Main Scanner Screen

Create a clean, modern and minimal interface.

Required elements:

- Live camera preview.
- Barcode scanning area.
- Connection status indicator.
- Last scanned barcode.
- Scan counter.
- Flashlight toggle.
- Continuous scanning toggle.
- Camera switching button.
- Settings button.
- Scan history access.

The camera preview should occupy most of the screen.

Avoid unnecessary animations, heavy UI components and excessive navigation.

## 4.2 Barcode Scanning

Use Google ML Kit Barcode Scanning.

Support these formats:

- CODE_128
- CODE_39
- CODE_93
- CODABAR
- EAN_8
- EAN_13
- UPC_A
- UPC_E
- ITF
- QR_CODE
- DATA_MATRIX
- PDF_417
- AZTEC

Requirements:

1. Detect barcodes automatically.
2. Do not require users to press a scan button.
3. Optimize camera resolution and analysis for fast detection.
4. Use CameraX ImageAnalysis.
5. Use STRATEGY_KEEP_ONLY_LATEST to avoid processing an outdated frame queue.
6. Process frames off the main UI thread.
7. Release image frames correctly after ML Kit processing.
8. Display the detected barcode immediately.
9. Preserve the original barcode string exactly.
10. Do not convert barcode values into numbers.

**Important:** Preserve leading zeros, letters, uppercase/lowercase characters and all valid barcode characters.

## 4.3 Continuous Scanning Mode

This is a critical feature.

After scanning one barcode:

- Send it immediately to Windows.
- Do not require the user to press another button.
- Continue scanning automatically.
- Allow multiple consecutive scans.
- Keep the camera active.

### Duplicate Prevention

Camera frames can detect the same barcode repeatedly.

Implement a configurable duplicate suppression mechanism.

Default:
- Ignore the same barcode detected repeatedly within 1000 milliseconds.
- Allow the same barcode again after the suppression window.
- Do not block different barcodes.
- Reset suppression appropriately when the detected barcode disappears.

Duplicate prevention must happen on the Android side and message-ID deduplication must also happen on Windows.

Do not permanently prevent legitimate repeated scans.

## 4.4 Feedback

On successful scan:

- Play a short beep.
- Provide light vibration.
- Show a visual success indicator.
- Update the last scanned barcode.
- Increment the scan counter.

Allow users to independently enable or disable:

- Sound.
- Vibration.
- Visual feedback.

Feedback must not noticeably delay barcode transmission.

## 4.5 Connection Screen

Display:

- Connected / Disconnected status.
- Windows PC name.
- PC local IP address.
- Connection latency (when measurable).
- Last successful transmission.
- Reconnect button.
- Pair new PC option.

If disconnected:

- Show a clear warning.
- Automatically attempt reconnection.
- Do not freeze the camera interface.

## 4.6 Scan History

Maintain a local scan history.

Each record should contain:

- Barcode value.
- Timestamp.
- Transmission status.
- Destination PC.

Features:

- View recent scans.
- Copy barcode.
- Search scan history.
- Clear history.
- Show pending and failed transmissions.

History should be lightweight and stored locally using Room or an equivalent database.

History storage must not block the scanning pipeline.

# 5. Windows Application — Functional Requirements

## 5.1 Main Dashboard

Create a modern, lightweight Windows interface.

Display:

- Application name and version.
- Server status.
- Local IP address.
- Listening port.
- Connection status.
- Connected Android device name.
- Last received barcode.
- Total scans received.
- Total successful keyboard injections.
- Pairing QR code.
- Settings.

Provide a clear start/stop receiver control.

## 5.2 System Tray

The Windows application must support background operation.

Requirements:

- Minimize to system tray.
- Continue receiving barcode data while minimized.
- Tray icon with connection status.
- Right-click context menu.
- Open dashboard.
- Start/stop receiver.
- Disconnect device.
- Exit application.

Optional setting: Start with Windows.

The receiver must not unnecessarily consume CPU or RAM while idle.

## 5.3 Keyboard Emulation

This is the most important Windows feature.

Use the Windows `SendInput` API to simulate keyboard input.

When a valid barcode arrives:

1. Verify that the device is authenticated.
2. Validate the message.
3. Check whether the scan ID was already processed.
4. Obtain the barcode string.
5. Inject the characters into the currently focused application.
6. Apply the configured suffix.
7. Send an acknowledgement to Android.

### Input Requirements

The barcode must work in:

- Microsoft Excel.
- Notepad.
- Google Chrome.
- Microsoft Edge.
- Browser-based order management systems.
- Billing software.
- Standard Windows input fields.

### Suffix Settings

Provide three options:

1. None — Type barcode only.
2. Enter — Type barcode and press Enter.
3. Tab — Type barcode and press Tab.

Default setting: Enter.

Allow users to change this setting.

### Important Input Rules

- Do not overwrite clipboard contents.
- Do not automatically change the focused application.
- Do not move the mouse.
- Do not open unnecessary windows.
- Do not inject text into a different application intentionally.
- Preserve barcode characters.
- Use Unicode-compatible keyboard input where needed.
- Avoid unnecessary per-character delays.

The receiver must work even when its dashboard is minimized.

Keyboard injection may fail when the target application is elevated and the receiver is not. Document this Windows privilege limitation and provide an appropriate troubleshooting message.

# 6. QR Code Pairing

Pairing should be simple and secure.

### Windows Side

When the receiver starts:

1. Detect the local network IP address.
2. Start the WebSocket server.
3. Generate a secure pairing token.
4. Generate a QR code containing pairing information.
5. Display the QR code in the dashboard.

### Android Side

1. Open the pairing screen.
2. Scan the Windows QR code.
3. Read connection information.
4. Establish the WebSocket connection.
5. Authenticate using the pairing token.
6. Save the paired PC locally.

After successful pairing, automatically reconnect to the saved PC when possible.

### QR Payload

Include:

- Protocol version.
- PC IP address.
- WebSocket port.
- Secure pairing token.
- Device/application identifier.

Do not include unnecessary personal information.

### Security

- Generate cryptographically secure random pairing tokens.
- Do not accept unauthenticated barcode messages.
- Use authenticated pairing.
- Support disconnecting and revoking paired devices.
- Avoid exposing the receiver to public networks.
- Validate incoming message sizes and contents.
- Prefer WSS when feasible; otherwise document the local-network security limitations of WS.

# 7. WebSocket Communication Protocol

Define a versioned JSON-based message protocol.

### Example Scan Message

```json
{
  "type": "barcode",
  "protocolVersion": 1,
  "scanId": "unique-scan-id",
  "value": "MA123050949IN",
  "format": "CODE_128",
  "timestamp": 1794470000000
}
```

### Example Acknowledgement

```json
{
  "type": "ack",
  "scanId": "unique-scan-id",
  "status": "success",
  "timestamp": 1794470000010
}
```

### Supported Message Types

- `pair`
- `pair_success`
- `barcode`
- `ack`
- `heartbeat`
- `heartbeat_response`
- `disconnect`
- `error`

### Reliability

- Every scan must have a unique ID.
- Windows must acknowledge received messages.
- Repeated messages with the same scan ID must not be typed twice.
- Android should retain unacknowledged scans temporarily.
- Implement a bounded retry mechanism.
- Do not silently discard pending scans.
- Show failed transmission status clearly.

Use a bounded in-memory queue initially. Persist pending messages if reliability testing shows it is necessary.

# 8. Performance Requirements

Performance is a core project requirement.

### Target Performance

| Metric | Target |
|---|---:|
| Barcode detection | As fast as camera permits |
| Local network transfer | Under 50 ms target |
| Keyboard injection | Under 20 ms target |
| Scan-to-PC typing | Under 150 ms target |
| Idle CPU usage | Minimal |
| Network | Local Wi-Fi only |

These are engineering targets, not guaranteed measurements.

Measure actual end-to-end latency on physical devices.

Optimize for:

- Fast camera autofocus.
- Efficient image analysis.
- Minimal image processing.
- Persistent WebSocket connection.
- No unnecessary HTTP polling.
- No blocking main-thread operations.
- Fast keyboard injection.
- Efficient memory management.

Do not introduce artificial delays between successful scans unless required for duplicate prevention.

# 9. User Interface Design

### Design Direction

- Modern.
- Minimal.
- Professional.
- Clean.
- Mobile-first Android interface.
- Native-feeling Windows interface.

### Android

Main screen should prioritize the camera.

Suggested layout:

1. Top bar: App name + connection status.
2. Main area: Live camera preview.
3. Scanning frame.
4. Last scanned barcode.
5. Scan counter.
6. Bottom controls: Flashlight, history, settings.

### Windows

Suggested layout:

1. Sidebar/navigation.
2. Connection dashboard.
3. QR pairing section.
4. Last scanned barcode.
5. Scan statistics.
6. Settings.

Use a consistent visual identity across both applications.

Avoid unnecessary gradients, excessive shadows and decorative animations.

# 10. Settings

### Android Settings

- Continuous scanning on/off.
- Sound on/off.
- Vibration on/off.
- Flashlight.
- Duplicate suppression duration.
- Camera selection.
- Auto reconnect.
- Scan history retention.
- Paired PC management.

### Windows Settings

- Start receiver automatically.
- Start with Windows.
- Minimize to tray.
- Input suffix: None / Enter / Tab.
- Pairing management.
- Listening port.
- Connection settings.
- Diagnostic logs.
- Keyboard injection test.

# 11. Error Handling

Handle these situations gracefully:

| Situation | Expected Behaviour |
|---|---|
| Wi-Fi disconnected | Show disconnected status |
| PC turned off | Attempt reconnection |
| Invalid pairing token | Reject connection |
| Barcode transmission failed | Retry and show pending |
| Duplicate message | Ignore duplicate |
| Camera permission denied | Explain how to enable it |
| Camera unavailable | Display useful error |
| Windows receiver stopped | Show disconnected status |
| Invalid barcode payload | Reject and log |
| PC application closed | Stop receiver cleanly |
| Target app elevated | Explain keyboard injection limitation |

Never crash silently.

Provide useful error messages and diagnostic logs without storing unnecessary sensitive information.

# 12. Privacy and Security

- No cloud account required.
- No third-party analytics.
- No unnecessary internet requests.
- No upload of barcode history.
- Local storage only.
- Secure device pairing.
- Authenticated WebSocket connections.
- Ability to remove paired devices.
- Avoid storing pairing tokens in plain text where secure platform storage is available.

The application should function entirely within the local network.

# 13. Testing Requirements

## Android Testing

- Test different barcode formats.
- Test poor lighting.
- Test flashlight.
- Test continuous scanning.
- Test repeated barcode detection.
- Test rapid consecutive scans.
- Test camera permissions.
- Test Wi-Fi disconnection.
- Test automatic reconnection.
- Test different Android screen sizes.

## Windows Testing

Test keyboard injection in:

- Notepad.
- Microsoft Excel.
- Google Chrome.
- Microsoft Edge.
- A standard Windows text input field.

Test:

- None suffix.
- Enter suffix.
- Tab suffix.
- Minimized application.
- System tray operation.
- Windows startup.
- Multiple connections.
- Invalid authentication.
- Duplicate message handling.

## End-to-End Testing

1. Pair Android and Windows.
2. Open Notepad.
3. Place cursor in the document.
4. Scan a barcode.
5. Verify exact barcode entry.
6. Scan 20 different barcodes consecutively.
7. Verify ordering and accuracy.
8. Disconnect Wi-Fi temporarily.
9. Reconnect Wi-Fi.
10. Verify reconnection and pending message handling.

No barcode should be silently lost or duplicated.

# 14. Project Structure

Use a clean monorepo structure:

```text
ScanBridge/
│
├── android/
│   ├── app/
│   ├── core/
│   ├── scanner/
│   ├── network/
│   ├── database/
│   └── README.md
│
├── windows/
│   ├── ScanBridge.App/
│   ├── ScanBridge.Core/
│   ├── ScanBridge.Network/
│   ├── ScanBridge.Input/
│   ├── ScanBridge.Pairing/
│   └── README.md
│
├── shared/
│   ├── protocol/
│   └── documentation/
│
├── docs/
│   ├── ARCHITECTURE.md
│   ├── PROTOCOL.md
│   └── TESTING.md
│
├── PRD.md
└── README.md
```

The exact structure can be adjusted based on implementation requirements, but maintain clear separation of concerns.

# 15. Build and Distribution

### Android

Generate:

- Debug APK.
- Release APK.
- Installable APK with appropriate signing configuration.

### Windows

Generate:

- Portable Windows x64 EXE distribution.
- Optional installer.
- Required runtime dependencies bundled where practical.

The Windows application should be easy to install and launch without complicated configuration.

Provide installation instructions for both platforms.

# 16. Development Phases

### Phase 1 — Windows Receiver

- Create Windows application.
- Start local WebSocket server.
- Implement keyboard injection.
- Test with Notepad and Excel.
- Implement suffix settings.

**Deliverable:** Working Windows receiver.

### Phase 2 — Android Scanner

- Create Android application.
- Integrate CameraX.
- Integrate ML Kit.
- Implement barcode detection.
- Implement continuous scanning.
- Implement duplicate suppression.

**Deliverable:** Working standalone scanner.

### Phase 3 — Communication

- Implement WebSocket client.
- Implement pairing.
- Implement barcode transmission.
- Implement acknowledgements.
- Implement reconnection.

**Deliverable:** Android-to-Windows scanning.

### Phase 4 — Reliability

- Scan history.
- Pending messages.
- Error handling.
- Authentication.
- Diagnostic logging.

**Deliverable:** Reliable application.

### Phase 5 — UI and Optimization

- Finalize Android UI.
- Finalize Windows UI.
- Optimize scanning speed.
- Optimize CPU and memory.
- Test different network conditions.

**Deliverable:** Production-ready MVP.

### Phase 6 — Distribution

- Build release APK.
- Build portable Windows EXE.
- Write installation documentation.
- Perform final end-to-end testing.

**Deliverable:** Distributable application.

# 17. MVP Acceptance Criteria

The project is considered complete only when all the following work:

- [ ] Android app installs successfully.
- [ ] Windows app runs successfully.
- [ ] QR pairing works.
- [ ] Both devices connect over local Wi-Fi.
- [ ] No cloud or external server is required.
- [ ] Android camera detects supported barcodes.
- [ ] Continuous scanning works.
- [ ] Barcode reaches Windows in real time.
- [ ] Barcode is typed into the currently focused input field.
- [ ] Enter and Tab suffixes work.
- [ ] Leading zeros are preserved.
- [ ] Multiple consecutive scans work.
- [ ] Duplicate camera detections are suppressed.
- [ ] Network reconnection works.
- [ ] Windows system tray operation works.
- [ ] No silent barcode loss or duplication.
- [ ] APK and Windows executable are generated.

# 18. Instructions for AI Developer

You are the lead Android and Windows software engineer responsible for building ScanBridge.

Follow these instructions strictly:

1. Read the complete PRD before starting development.
2. Do not skip requirements.
3. Do not build only a UI prototype.
4. Implement actual working Android and Windows applications.
5. Use real camera barcode detection.
6. Implement real WebSocket communication.
7. Implement actual Windows keyboard injection.
8. Do not use simulated barcode data in the final application.
9. Do not require a cloud backend.
10. Keep the application lightweight and optimized.
11. Use clean architecture and maintainable code.
12. Add proper error handling.
13. Test every major feature.
14. Do not claim a feature works unless it has been tested.
15. Build actual APK and EXE deliverables.

### Development Workflow

Work phase by phase.

After completing each phase:

- Build the application.
- Run relevant tests.
- Fix errors.
- Update documentation.
- Mark completed acceptance criteria.

Maintain a `PROJECT_STATUS.md` file containing:

- Completed features.
- Pending features.
- Known bugs.
- Build status.
- Testing results.
- Next development steps.

If a technical limitation arises, explain it and implement the most reliable alternative without silently removing the required functionality.

**Final Goal:**

Deliver a fully functional Android-to-Windows wireless barcode scanner that feels as fast and convenient as a physical USB barcode scanner, with automatic keyboard input and continuous scanning over local Wi-Fi.