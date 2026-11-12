# ScanBridge Communication Protocol v1

## Overview
ScanBridge uses WebSocket over TCP on the local Wi-Fi network (default port `8765`). No external cloud infrastructure or internet access is required.

## Pairing Payload (QR Code)
Windows generates a QR code containing a JSON payload:
```json
{
  "version": 1,
  "ip": "192.168.1.100",
  "port": 8765,
  "token": "4f9d2b8c9e...",
  "name": "MY-PC"
}
```

## Protocol Messages

### 1. Pair Request (`pair`) - Client to Server
Sent immediately upon WebSocket connection establishment.
```json
{
  "type": "pair",
  "protocolVersion": 1,
  "token": "4f9d2b8c9e...",
  "deviceName": "Samsung Galaxy S22"
}
```

### 2. Pair Success (`pair_success`) - Server to Client
```json
{
  "type": "pair_success",
  "protocolVersion": 1,
  "serverName": "MY-PC"
}
```

### 3. Barcode Scan (`barcode`) - Client to Server
```json
{
  "type": "barcode",
  "protocolVersion": 1,
  "scanId": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
  "value": "MA123050949IN",
  "format": "CODE_128",
  "timestamp": 1794470000000
}
```

### 4. Acknowledgement (`ack`) - Server to Client
```json
{
  "type": "ack",
  "scanId": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
  "status": "success",
  "timestamp": 1794470000010
}
```

### 5. Heartbeat (`heartbeat` & `heartbeat_response`)
Bidirectional keep-alive every 5 seconds if idle.
```json
{
  "type": "heartbeat",
  "timestamp": 1794470000000
}
```
Response:
```json
{
  "type": "heartbeat_response",
  "timestamp": 1794470000010
}
```

### 6. Error (`error`)
```json
{
  "type": "error",
  "code": "AUTH_FAILED",
  "message": "Invalid pairing token"
}
```

### 7. Disconnect (`disconnect`)
```json
{
  "type": "disconnect",
  "reason": "user_disconnected"
}
```
