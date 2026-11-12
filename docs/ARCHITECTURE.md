# ScanBridge Architecture

## System Diagram

```
+------------------------------------+           Local Wi-Fi Network           +-------------------------------------+
|         Android Scanner            |       WebSocket over TCP (:8765)        |          Windows Receiver           |
|                                    | <=====================================> |                                     |
|  - CameraX ImageAnalysis           |                                         |  - HttpListener / WebSocket Server  |
|  - ML Kit Barcode Analyzer         |                                         |  - Token Authentication             |
|  - Duplicate Suppression (1000ms)  |                                         |  - Deduplication Cache              |
|  - Room Scan History               |                                         |  - Windows Win32 SendInput API      |
|  - Persistent WebSocket Client     |                                         |  - Suffix Appender (None/Enter/Tab) |
|  - Jetpack Compose UI              |                                         |  - WPF / System Tray UI             |
+------------------------------------+                                         +-------------------------------------+
```

## Key Architectural Principles

1. **Zero External Dependency / Zero Cloud:** Direct device-to-PC connection via local IP socket.
2. **Speed-First Pipeline:**
   - Android ML Kit frame processing in background executor with `STRATEGY_KEEP_ONLY_LATEST`.
   - String values preserved without type loss (keeps leading zeros, special characters).
   - WebSocket transmission triggers immediately before UI updates and DB writes.
   - Windows receiver executes `SendInput` using `KEYEVENTF_UNICODE` for rapid, zero-clipboard typing.
3. **Robust Deduplication & Delivery Guarantee:**
   - Fast time-window duplicate suppression on phone (default 1000ms).
   - Unique UUID scanId generated per scan.
   - Windows server tracks processed scanIds with bounded LRU cache to prevent double-typing.
   - Immediate protocol-level `ack` return with scanId.
4. **Resilient Network Handling:**
   - Auto-reconnect with exponential backoff on Wi-Fi drop.
   - Ping/pong heartbeat keepalive.
