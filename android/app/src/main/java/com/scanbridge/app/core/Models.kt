package com.scanbridge.app.core

import org.json.JSONObject

data class BarcodeMessage(
    val scanId: String,
    val value: String,
    val format: String,
    val timestamp: Long = System.currentTimeMillis(),
    val protocolVersion: Int = 1
) {
    fun toJson(): String {
        val obj = JSONObject()
        obj.put("type", "barcode")
        obj.put("protocolVersion", protocolVersion)
        obj.put("scanId", scanId)
        obj.put("value", value)
        obj.put("format", format)
        obj.put("timestamp", timestamp)
        return obj.toString()
    }
}

data class PairingPayload(
    val version: Int,
    val ip: String,
    val port: Int,
    val token: String,
    val name: String
) {
    companion object {
        fun fromJson(jsonStr: String): PairingPayload? {
            return try {
                val obj = JSONObject(jsonStr)
                PairingPayload(
                    version = obj.optInt("version", 1),
                    ip = obj.getString("ip"),
                    port = obj.getInt("port"),
                    token = obj.getString("token"),
                    name = obj.optString("name", "Windows PC")
                )
            } catch (e: Exception) {
                null
            }
        }
    }
}

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    WAITING_APPROVAL,
    CONNECTED,
    ERROR
}

enum class ScannerMode {
    BARCODE,
    OCR
}

data class ScannerSettings(
    val continuousScanning: Boolean = true,
    val beepEnabled: Boolean = true,
    val vibrationEnabled: Boolean = true,
    val autoZoomEnabled: Boolean = false,
    val duplicateWindowMs: Long = 1000L,
    val isBackCamera: Boolean = true,
    val useModernUi: Boolean = true
)
