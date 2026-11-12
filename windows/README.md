# ScanBridge — Windows Receiver

## Architecture
- **Framework:** .NET 10 (WPF)
- **Protocol:** WebSocket over TCP on local port `8765` (RFC 6455 handshake)
- **Input Method:** Win32 `SendInput` (`KEYEVENTF_UNICODE`)
- **Pairing:** QRCoder PNG generation with cryptographic random tokens

## Project Structure
- `ScanBridge.Core`: Shared models, message contracts, settings, and interfaces.
- `ScanBridge.Input`: Low-latency Unicode keyboard injection and suffix handling.
- `ScanBridge.Network`: High-performance WebSocket server with authentication and LRU deduplication.
- `ScanBridge.Pairing`: Network IP discovery, secure token management, and QR code generator.
- `ScanBridge.App`: WPF dark-slate user dashboard and system tray icon.
- `ScanBridge.Tests`: Unit, integration, and end-to-end test suite.

## Build Instructions
```bash
# Debug build
dotnet build ScanBridge.slnx

# Run tests
dotnet test ScanBridge.slnx

# Standalone Portable Release Executable
dotnet publish ScanBridge.App\ScanBridge.App.csproj -c Release -r win-x64 --self-contained -p:PublishSingleFile=true -o ..\dist\windows
```
Output executable: `dist/windows/ScanBridge.App.exe`
