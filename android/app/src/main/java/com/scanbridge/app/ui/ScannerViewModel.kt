package com.scanbridge.app.ui

import android.app.Application
import android.content.Context
import androidx.camera.core.Camera
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.scanbridge.app.core.BarcodeMessage
import com.scanbridge.app.core.ConnectionState
import com.scanbridge.app.core.PairingPayload
import com.scanbridge.app.core.ScannerSettings
import com.scanbridge.app.database.ScanHistoryDbHelper
import com.scanbridge.app.database.ScanRecord
import com.scanbridge.app.network.DiscoveryListener
import com.scanbridge.app.network.ScanBridgeWebSocketClient
import com.scanbridge.app.network.WebSocketListenerCallback
import com.scanbridge.app.scanner.BarcodeAnalyzer
import com.scanbridge.app.scanner.FeedbackManager
import com.scanbridge.app.scanner.ScannedBarcodeResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class ScannerUiState(
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val pairedPc: PairingPayload? = null,
    val discoveredPc: PairingPayload? = null,
    val lastBarcode: String = "",
    val lastFormat: String = "",
    val scanCount: Int = 0,
    val latencyMs: Long = 0,
    val isTorchOn: Boolean = false,
    val isTriggerHeld: Boolean = false,
    val isHandsFreeLocked: Boolean = false,
    val zoomRatio: Float = 1.0f,
    val isAutoZoomEnabled: Boolean = false,
    val settings: ScannerSettings = ScannerSettings(),
    val isHistoryOpen: Boolean = false,
    val isPairingMode: Boolean = false,
    val isSettingsOpen: Boolean = false,
    val historyScans: List<ScanRecord> = emptyList(),
    val statusMessage: String = ""
)

class ScannerViewModel(application: Application) : AndroidViewModel(application), WebSocketListenerCallback {

    private val dbHelper = ScanHistoryDbHelper(application)
    private val feedbackManager = FeedbackManager(application)
    private val prefs = application.getSharedPreferences("scanbridge_prefs", Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(ScannerUiState())
    val uiState = _uiState.asStateFlow()

    private val wsClient = ScanBridgeWebSocketClient(this)
    private val discoveryListener = DiscoveryListener(application)
    private var activeCamera: Camera? = null
    var activeAnalyzer: BarcodeAnalyzer? = null
        private set
    private var autoZoomJob: kotlinx.coroutines.Job? = null

    init {
        loadSavedPairing()
        loadHistory()
        startAutoDiscovery()
    }

    fun registerAnalyzer(analyzer: BarcodeAnalyzer) {
        activeAnalyzer = analyzer
        syncAnalyzerScanningState()
    }

    private fun syncAnalyzerScanningState() {
        val state = _uiState.value
        val shouldScan = state.isTriggerHeld || state.isHandsFreeLocked || state.isPairingMode
        activeAnalyzer?.isScanningActive = shouldScan
    }

    fun setTriggerHeld(held: Boolean) {
        if (_uiState.value.isTriggerHeld == held) return
        _uiState.update { it.copy(isTriggerHeld = held) }
        syncAnalyzerScanningState()
        if (held) {
            feedbackManager.vibrate()
            if (_uiState.value.isAutoZoomEnabled) {
                autoZoomJob?.cancel()
                autoZoomJob = viewModelScope.launch {
                    kotlinx.coroutines.delay(420)
                    if (_uiState.value.isTriggerHeld && _uiState.value.isAutoZoomEnabled && _uiState.value.zoomRatio == 1.0f) {
                        applyZoomRatio(2.0f)
                    }
                }
            }
        } else {
            autoZoomJob?.cancel()
            if (_uiState.value.isAutoZoomEnabled && _uiState.value.zoomRatio != 1.0f) {
                applyZoomRatio(1.0f)
            }
        }
    }

    fun toggleHandsFreeLock() {
        val newLocked = !_uiState.value.isHandsFreeLocked
        _uiState.update { it.copy(isHandsFreeLocked = newLocked) }
        syncAnalyzerScanningState()
    }

    private fun startAutoDiscovery() {
        discoveryListener.startListening()
        viewModelScope.launch {
            discoveryListener.discoveredServer.collect { discovered ->
                _uiState.update { it.copy(discoveredPc = discovered) }

                // Auto-connect to discovered PC if not connected
                if (discovered != null && !wsClient.isConnected) {
                    val saved = _uiState.value.pairedPc
                    if (saved == null || saved.name == discovered.name) {
                        _uiState.update { it.copy(pairedPc = discovered) }
                        savePairing(discovered)
                        wsClient.connect(discovered)
                    }
                }
            }
        }
    }

    private fun savePairing(payload: PairingPayload) {
        val json = org.json.JSONObject().apply {
            put("version", payload.version)
            put("ip", payload.ip)
            put("port", payload.port)
            put("token", payload.token)
            put("name", payload.name)
        }.toString()
        prefs.edit().putString("saved_pairing", json).apply()
    }

    fun connectToDiscovered() {
        val discovered = _uiState.value.discoveredPc ?: return
        savePairing(discovered)
        _uiState.update { it.copy(pairedPc = discovered) }
        wsClient.connect(discovered)
    }

    fun updateViewfinderScreenBounds(
        screenWidth: Float,
        screenHeight: Float,
        boxLeft: Float,
        boxTop: Float,
        boxRight: Float,
        boxBottom: Float
    ) {
        activeAnalyzer?.updateViewfinderGeometry(
            screenWidth, screenHeight, boxLeft, boxTop, boxRight, boxBottom
        )
    }

    fun setCamera(camera: Camera) {
        activeCamera = camera
        updateTorchState(_uiState.value.isTorchOn)
        try {
            camera.cameraControl.setZoomRatio(_uiState.value.zoomRatio)
        } catch (e: Exception) { }
    }

    fun setManualZoom(ratio: Float) {
        autoZoomJob?.cancel()
        _uiState.update { it.copy(isAutoZoomEnabled = false) }
        applyZoomRatio(ratio)
    }

    fun toggleAutoZoom() {
        val newAuto = !_uiState.value.isAutoZoomEnabled
        _uiState.update { it.copy(isAutoZoomEnabled = newAuto) }
        if (newAuto) {
            applyZoomRatio(1.0f)
        }
    }

    fun applyZoomRatio(ratio: Float) {
        _uiState.update { it.copy(zoomRatio = ratio) }
        try {
            activeCamera?.cameraControl?.setZoomRatio(ratio)
        } catch (e: Exception) { }
    }

    private fun loadSavedPairing() {
        val savedJson = prefs.getString("saved_pairing", null)
        if (!savedJson.isNullOrEmpty()) {
            val pairing = PairingPayload.fromJson(savedJson)
            if (pairing != null) {
                _uiState.update { it.copy(pairedPc = pairing) }
                wsClient.connect(pairing)
            }
        }
    }

    fun pairWithQrJson(jsonStr: String): Boolean {
        val pairing = PairingPayload.fromJson(jsonStr) ?: return false
        savePairing(pairing)
        _uiState.update { it.copy(pairedPc = pairing, isPairingMode = false) }
        wsClient.connect(pairing)
        syncAnalyzerScanningState()
        return true
    }

    fun onBarcodeDetected(result: ScannedBarcodeResult) {
        val state = _uiState.value

        // QR Pairing Mode
        if (state.isPairingMode) {
            val paired = pairWithQrJson(result.rawValue)
            if (paired) {
                feedbackManager.playBeep()
                feedbackManager.vibrate()
                return
            }
        }

        val scanId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()

        // 1. Audio Beep & Haptic Vibration on scan done
        if (state.settings.beepEnabled) {
            feedbackManager.playBeep()
        }
        if (state.settings.vibrationEnabled) {
            feedbackManager.vibrate()
        }

        // 2. Instant transmission to Windows
        val barcodeMsg = BarcodeMessage(
            scanId = scanId,
            value = result.rawValue,
            format = result.format,
            timestamp = now
        )
        wsClient.sendBarcode(barcodeMsg)

        // 3. UI update & Auto-release trigger after successful scan
        autoZoomJob?.cancel()
        _uiState.update {
            it.copy(
                lastBarcode = result.rawValue,
                lastFormat = result.format,
                scanCount = it.scanCount + 1,
                isTriggerHeld = false,
                isHandsFreeLocked = false
            )
        }
        syncAnalyzerScanningState()

        // Unzoom back to 1.0x if auto-zoom was active
        if (_uiState.value.isAutoZoomEnabled && _uiState.value.zoomRatio != 1.0f) {
            applyZoomRatio(1.0f)
        }

        // 4. Save to local DB
        viewModelScope.launch {
            val record = ScanRecord(
                scanId = scanId,
                value = result.rawValue,
                format = result.format,
                timestamp = now,
                destinationPc = state.pairedPc?.name ?: "None",
                status = if (wsClient.isConnected) "PENDING" else "QUEUED"
            )
            dbHelper.insertScan(record)
            loadHistory()
        }
    }

    fun toggleTorch() {
        val newState = !_uiState.value.isTorchOn
        _uiState.update { it.copy(isTorchOn = newState) }
        updateTorchState(newState)
    }

    private fun updateTorchState(on: Boolean) {
        try {
            activeCamera?.cameraControl?.enableTorch(on)
        } catch (e: Exception) { }
    }

    fun toggleBeep() {
        _uiState.update {
            it.copy(settings = it.settings.copy(beepEnabled = !it.settings.beepEnabled))
        }
    }

    fun toggleVibration() {
        _uiState.update {
            it.copy(settings = it.settings.copy(vibrationEnabled = !it.settings.vibrationEnabled))
        }
    }

    fun switchCamera() {
        _uiState.update {
            it.copy(settings = it.settings.copy(isBackCamera = !it.settings.isBackCamera))
        }
    }

    fun openPairingMode(open: Boolean) {
        _uiState.update { it.copy(isPairingMode = open) }
        syncAnalyzerScanningState()
    }

    fun openHistory(open: Boolean) {
        _uiState.update { it.copy(isHistoryOpen = open) }
        if (open) loadHistory()
    }

    fun openSettings(open: Boolean) {
        _uiState.update { it.copy(isSettingsOpen = open) }
    }

    fun reconnect() {
        val pairing = _uiState.value.discoveredPc ?: _uiState.value.pairedPc
        if (pairing != null) {
            wsClient.connect(pairing)
        }
    }

    fun disconnect() {
        wsClient.disconnect()
        _uiState.update { it.copy(connectionState = ConnectionState.DISCONNECTED) }
    }

    fun clearSavedPairing() {
        disconnect()
        prefs.edit().remove("saved_pairing").apply()
        _uiState.update { it.copy(pairedPc = null) }
    }

    fun loadHistory(query: String = "") {
        viewModelScope.launch {
            val list = dbHelper.getRecentScans(100, query)
            _uiState.update { it.copy(historyScans = list) }
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            dbHelper.clearHistory()
            _uiState.update { it.copy(historyScans = emptyList(), scanCount = 0) }
        }
    }

    fun deleteScan(scanId: String) {
        viewModelScope.launch {
            dbHelper.deleteScan(scanId)
            loadHistory()
        }
    }

    override fun onStateChanged(state: ConnectionState, message: String) {
        _uiState.update { it.copy(connectionState = state, statusMessage = message) }
    }

    override fun onAckReceived(scanId: String) {
        viewModelScope.launch {
            dbHelper.updateStatus(scanId, "SENT")
            loadHistory()
        }
    }

    override fun onLatencyMeasured(latencyMs: Long) {
        _uiState.update { it.copy(latencyMs = latencyMs) }
    }

    override fun onError(error: String) {
        _uiState.update { it.copy(statusMessage = error) }
        if (error.contains("AUTH_FAILED")) {
            val discovered = _uiState.value.discoveredPc
            if (discovered != null) {
                savePairing(discovered)
                _uiState.update { it.copy(pairedPc = discovered) }
                wsClient.connect(discovered)
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        discoveryListener.stop()
        feedbackManager.release()
        wsClient.release()
    }
}
