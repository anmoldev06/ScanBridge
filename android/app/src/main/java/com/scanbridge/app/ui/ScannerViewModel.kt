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
import com.scanbridge.app.updater.AppUpdater
import com.scanbridge.app.updater.UpdateStatus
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
    val statusMessage: String = "",
    // Adjustable Viewfinder Properties
    val viewfinderWidthDp: Float = 260f,
    val viewfinderHeightDp: Float = 260f,
    val isCustomViewfinderSize: Boolean = false,
    // In-App OTA Update State
    val updateStatus: UpdateStatus = UpdateStatus.Idle,
    val isUpdateDialogVisible: Boolean = false,
    // Custom Device Name
    val customDeviceName: String = "",
    val defaultDeviceName: String = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim()
)

class ScannerViewModel(application: Application) : AndroidViewModel(application), WebSocketListenerCallback {

    private val dbHelper = ScanHistoryDbHelper(application)
    private val feedbackManager = FeedbackManager(application)
    private val prefs = application.getSharedPreferences("scanbridge_prefs", Context.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(ScannerUiState())
    val uiState = _uiState.asStateFlow()

    private val wsClient = ScanBridgeWebSocketClient(this) { _uiState.value.customDeviceName }
    private val discoveryListener = DiscoveryListener(application)
    val appUpdater = AppUpdater(application)

    private var activeCamera: Camera? = null
    var activeAnalyzer: BarcodeAnalyzer? = null
        private set
    private var autoZoomJob: kotlinx.coroutines.Job? = null

    init {
        loadSavedPairing()
        loadHistory()
        startAutoDiscovery()
        loadSavedViewfinderSize()
        loadSavedDeviceName()
        observeUpdates()
        checkUpdatesSilently()
    }

    private fun loadSavedDeviceName() {
        val saved = prefs.getString("custom_device_name", "") ?: ""
        _uiState.update { it.copy(customDeviceName = saved) }
    }

    fun setCustomDeviceName(name: String) {
        val trimmed = name.trim()
        prefs.edit().putString("custom_device_name", trimmed).apply()
        _uiState.update { it.copy(customDeviceName = trimmed) }
        // Reconnect if currently connected to transmit updated device name to PC
        if (wsClient.isConnected) {
            _uiState.value.pairedPc?.let { wsClient.connect(it) }
        }
    }

    private fun loadSavedViewfinderSize() {
        val w = prefs.getFloat("viewfinder_width_dp", 260f)
        val h = prefs.getFloat("viewfinder_height_dp", 260f)
        _uiState.update {
            it.copy(
                viewfinderWidthDp = w,
                viewfinderHeightDp = h,
                isCustomViewfinderSize = (w != 260f || h != 260f)
            )
        }
    }

    fun adjustViewfinderSize(deltaWidthDp: Float, deltaHeightDp: Float) {
        val currentW = _uiState.value.viewfinderWidthDp
        val currentH = _uiState.value.viewfinderHeightDp
        val newW = (currentW + deltaWidthDp).coerceIn(160f, 360f)
        val newH = (currentH + deltaHeightDp).coerceIn(100f, 400f)
        _uiState.update {
            it.copy(
                viewfinderWidthDp = newW,
                viewfinderHeightDp = newH,
                isCustomViewfinderSize = (newW != 260f || newH != 260f)
            )
        }
        prefs.edit().putFloat("viewfinder_width_dp", newW).putFloat("viewfinder_height_dp", newH).apply()
    }

    fun setViewfinderDimensions(widthDp: Float, heightDp: Float) {
        val w = widthDp.coerceIn(160f, 360f)
        val h = heightDp.coerceIn(100f, 400f)
        _uiState.update {
            it.copy(
                viewfinderWidthDp = w,
                viewfinderHeightDp = h,
                isCustomViewfinderSize = (w != 260f || h != 260f)
            )
        }
        prefs.edit().putFloat("viewfinder_width_dp", w).putFloat("viewfinder_height_dp", h).apply()
    }

    fun resetViewfinderSize() {
        _uiState.update {
            it.copy(
                viewfinderWidthDp = 260f,
                viewfinderHeightDp = 260f,
                isCustomViewfinderSize = false
            )
        }
        prefs.edit().putFloat("viewfinder_width_dp", 260f).putFloat("viewfinder_height_dp", 260f).apply()
    }

    private fun observeUpdates() {
        viewModelScope.launch {
            appUpdater.status.collect { status ->
                val showPopup = status is UpdateStatus.UpdateAvailable ||
                                status is UpdateStatus.Downloading ||
                                status is UpdateStatus.ReadyToInstall ||
                                (status is UpdateStatus.UpToDate && _uiState.value.isSettingsOpen) ||
                                (status is UpdateStatus.Error && _uiState.value.isSettingsOpen)

                _uiState.update {
                    it.copy(
                        updateStatus = status,
                        isUpdateDialogVisible = if (showPopup) true else it.isUpdateDialogVisible
                    )
                }
            }
        }
    }

    private fun getInstalledVersion(): String {
        return try {
            val pInfo = getApplication<Application>().packageManager.getPackageInfo(getApplication<Application>().packageName, 0)
            pInfo.versionName ?: "1.1.0"
        } catch (e: Exception) {
            "1.1.0"
        }
    }

    private fun checkUpdatesSilently() {
        viewModelScope.launch {
            appUpdater.checkForUpdates(getInstalledVersion(), isManualCheck = false)
        }
    }

    fun checkUpdatesManual() {
        viewModelScope.launch {
            _uiState.update { it.copy(isUpdateDialogVisible = true) }
            appUpdater.checkForUpdates(getInstalledVersion(), isManualCheck = true)
        }
    }

    fun startUpdateDownload(url: String) {
        viewModelScope.launch {
            appUpdater.downloadAndInstall(url)
        }
    }

    fun dismissUpdateDialog() {
        appUpdater.dismissUpdate()
        _uiState.update { it.copy(isUpdateDialogVisible = false) }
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
        camera.cameraControl.setZoomRatio(_uiState.value.zoomRatio)
    }

    fun setZoom(ratio: Float) {
        _uiState.update { it.copy(zoomRatio = ratio) }
        applyZoomRatio(ratio)
    }

    fun setManualZoom(ratio: Float) {
        if (_uiState.value.isAutoZoomEnabled) {
            _uiState.update { it.copy(isAutoZoomEnabled = false) }
        }
        setZoom(ratio)
    }

    fun switchCamera() {
        val current = _uiState.value.settings.isBackCamera
        _uiState.update { it.copy(settings = it.settings.copy(isBackCamera = !current)) }
    }

    fun toggleAutoZoom() {
        val newState = !_uiState.value.isAutoZoomEnabled
        _uiState.update { it.copy(isAutoZoomEnabled = newState) }
        prefs.edit().putBoolean("auto_zoom", newState).apply()
    }

    private fun applyZoomRatio(ratio: Float) {
        val cam = activeCamera ?: return
        try {
            val zoomState = cam.cameraInfo.zoomState.value
            val minZoom = zoomState?.minZoomRatio ?: 1.0f
            val maxZoom = zoomState?.maxZoomRatio ?: 5.0f
            val clamped = ratio.coerceIn(minZoom, maxZoom)
            cam.cameraControl.setZoomRatio(clamped)
            _uiState.update { it.copy(zoomRatio = clamped) }
        } catch (e: Exception) {
            // Ignore zoom error
        }
    }

    fun setPairingMode(active: Boolean) {
        _uiState.update { it.copy(isPairingMode = active) }
        syncAnalyzerScanningState()
    }

    fun openPairingMode(active: Boolean) {
        setPairingMode(active)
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
        } catch (e: Exception) {
            // Ignore torch exception
        }
    }

    fun toggleBeep() {
        val current = _uiState.value.settings.beepEnabled
        _uiState.update { it.copy(settings = it.settings.copy(beepEnabled = !current)) }
    }

    fun toggleVibration() {
        val current = _uiState.value.settings.vibrationEnabled
        _uiState.update { it.copy(settings = it.settings.copy(vibrationEnabled = !current)) }
    }

    fun toggleHistory(open: Boolean? = null) {
        _uiState.update { it.copy(isHistoryOpen = open ?: !it.isHistoryOpen) }
    }

    fun openHistory(open: Boolean) {
        _uiState.update { it.copy(isHistoryOpen = open) }
    }

    fun toggleSettings(open: Boolean? = null) {
        _uiState.update { it.copy(isSettingsOpen = open ?: !it.isSettingsOpen) }
    }

    fun openSettings(open: Boolean) {
        _uiState.update { it.copy(isSettingsOpen = open) }
    }

    fun reconnect() {
        val pairing = _uiState.value.pairedPc ?: _uiState.value.discoveredPc
        if (pairing != null) {
            wsClient.connect(pairing)
        }
    }

    private fun loadSavedPairing() {
        val json = prefs.getString("saved_pairing", null) ?: return
        val pairing = PairingPayload.fromJson(json)
        _uiState.update { it.copy(pairedPc = pairing) }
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
