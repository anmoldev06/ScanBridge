package com.scanbridge.app.network

import android.os.Build
import com.scanbridge.app.core.BarcodeMessage
import com.scanbridge.app.core.ConnectionState
import com.scanbridge.app.core.PairingPayload
import kotlinx.coroutines.*
import okhttp3.*
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit

interface WebSocketListenerCallback {
    fun onStateChanged(state: ConnectionState, message: String = "")
    fun onAckReceived(scanId: String)
    fun onLatencyMeasured(latencyMs: Long)
    fun onError(error: String)
    fun onServerUpdateAvailable(version: String, downloadUrl: String, sizeBytes: Long, notes: String) {}
}

class ScanBridgeWebSocketClient(
    private val callback: WebSocketListenerCallback,
    private val deviceNameProvider: () -> String = { "${Build.MANUFACTURER} ${Build.MODEL}".trim() },
    private val appVersionProvider: () -> String = { "1.3.0" }
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .pingInterval(10, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    private var webSocket: WebSocket? = null
    private var currentPairing: PairingPayload? = null
    private var isManuallyDisconnected = false

    private val coroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var reconnectJob: Job? = null
    private var heartbeatJob: Job? = null

    // Pending unacknowledged messages queue
    private val pendingQueue = ConcurrentLinkedQueue<BarcodeMessage>()
    private val inflightScans = ConcurrentHashMap<String, Long>()

    val isConnected: Boolean
        get() = currentConnectionState == ConnectionState.CONNECTED

    private var currentConnectionState = ConnectionState.DISCONNECTED
        set(value) {
            field = value
            callback.onStateChanged(value)
        }

    fun connect(pairing: PairingPayload) {
        currentPairing = pairing
        isManuallyDisconnected = false
        reconnectJob?.cancel()
        try { webSocket?.cancel() } catch (e: Exception) { }
        webSocket = null
        doConnect()
    }

    private fun doConnect() {
        val pairing = currentPairing ?: return
        currentConnectionState = ConnectionState.CONNECTING

        val wsUrl = "ws://${pairing.ip}:${pairing.port}/"
        val request = Request.Builder().url(wsUrl).build()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                // Connection open - immediately send pair authentication
                sendPairHandshake(ws, pairing.token)
            }

            override fun onMessage(ws: WebSocket, text: String) {
                handleIncomingMessage(text)
            }

            override fun onClosing(ws: WebSocket, code: Int, reason: String) {
                currentConnectionState = ConnectionState.DISCONNECTED
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                currentConnectionState = ConnectionState.DISCONNECTED
                if (!isManuallyDisconnected) {
                    scheduleReconnect()
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                currentConnectionState = ConnectionState.ERROR
                callback.onError("Connection error: ${t.localizedMessage ?: "Unreachable"}")
                if (!isManuallyDisconnected) {
                    scheduleReconnect()
                }
            }
        })
    }

    private fun sendPairHandshake(ws: WebSocket, token: String) {
        val customName = try { deviceNameProvider() } catch (e: Exception) { "" }
        val deviceName = if (customName.isNotBlank()) customName.trim() else "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        val appVer = try { appVersionProvider() } catch (e: Exception) { "1.3.0" }
        val pairJson = JSONObject().apply {
            put("type", "pair")
            put("protocolVersion", 1)
            put("token", token)
            put("deviceName", deviceName)
            put("appVersion", appVer)
        }.toString()

        ws.send(pairJson)
    }

    private fun handleIncomingMessage(text: String) {
        try {
            val json = JSONObject(text)
            when (json.optString("type")) {
                "pairing_pending" -> {
                    val msg = json.optString("message", "Waiting for PC approval...")
                    currentConnectionState = ConnectionState.WAITING_APPROVAL
                    callback.onStateChanged(ConnectionState.WAITING_APPROVAL, msg)
                }
                "pair_success" -> {
                    currentConnectionState = ConnectionState.CONNECTED
                    startHeartbeat()
                    flushPendingQueue()

                    val latestApkVer = json.optString("latestApkVersion", "").trim()
                    val downloadPath = json.optString("apkDownloadPath", "/api/apk")
                    val sizeBytes = json.optLong("apkSizeBytes", 0L)
                    val notes = json.optString("releaseNotes", "Local update from PC")
                    val pairing = currentPairing
                    if (latestApkVer.isNotEmpty() && pairing != null) {
                        val downloadUrl = "http://${pairing.ip}:${pairing.port}$downloadPath"
                        callback.onServerUpdateAvailable(latestApkVer, downloadUrl, sizeBytes, notes)
                    }
                }
                "ack" -> {
                    val scanId = json.optString("scanId")
                    if (scanId.isNotEmpty()) {
                        inflightScans.remove(scanId)
                        callback.onAckReceived(scanId)
                    }
                }
                "heartbeat_response" -> {
                    val timestamp = json.optLong("timestamp")
                    if (timestamp > 0) {
                        val latency = System.currentTimeMillis() - timestamp
                        if (latency >= 0) {
                            callback.onLatencyMeasured(latency)
                        }
                    }
                }
                "error" -> {
                    val code = json.optString("code")
                    val message = json.optString("message")
                    if (code == "CONNECTION_DECLINED") {
                        isManuallyDisconnected = true
                        currentConnectionState = ConnectionState.ERROR
                        callback.onError("Connection declined by PC user")
                        disconnect()
                    } else if (code == "CONNECTION_TIMEOUT") {
                        isManuallyDisconnected = true
                        currentConnectionState = ConnectionState.ERROR
                        callback.onError("Connection request timed out on PC")
                        disconnect()
                    } else {
                        callback.onError("Server error [$code]: $message")
                        if (code == "AUTH_FAILED") {
                            disconnect()
                        }
                    }
                }
            }
        } catch (e: Exception) {
            callback.onError("Malformed message: ${e.message}")
        }
    }

    fun sendBarcode(barcode: BarcodeMessage) {
        pendingQueue.offer(barcode)
        flushPendingQueue()
    }

    private fun flushPendingQueue() {
        if (!isConnected) return
        val ws = webSocket ?: return

        while (pendingQueue.isNotEmpty()) {
            val msg = pendingQueue.peek() ?: break
            inflightScans[msg.scanId] = System.currentTimeMillis()
            val sent = ws.send(msg.toJson())
            if (sent) {
                pendingQueue.poll()
            } else {
                break
            }
        }
    }

    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = coroutineScope.launch {
            while (isActive && isConnected) {
                delay(5000)
                val pingJson = JSONObject().apply {
                    put("type", "heartbeat")
                    put("timestamp", System.currentTimeMillis())
                }.toString()
                webSocket?.send(pingJson)
            }
        }
    }

    private fun scheduleReconnect() {
        if (isManuallyDisconnected) return
        reconnectJob?.cancel()
        reconnectJob = coroutineScope.launch {
            delay(2000)
            if (isActive && !isManuallyDisconnected && !isConnected) {
                doConnect()
            }
        }
    }

    fun disconnect() {
        isManuallyDisconnected = true
        reconnectJob?.cancel()
        heartbeatJob?.cancel()
        try {
            val dcJson = JSONObject().apply {
                put("type", "disconnect")
                put("reason", "user_requested")
            }.toString()
            webSocket?.send(dcJson)
            webSocket?.close(1000, "User disconnected")
        } catch (e: Exception) {
            // Ignore
        } finally {
            webSocket = null
            currentConnectionState = ConnectionState.DISCONNECTED
        }
    }

    fun release() {
        disconnect()
        coroutineScope.cancel()
    }
}
