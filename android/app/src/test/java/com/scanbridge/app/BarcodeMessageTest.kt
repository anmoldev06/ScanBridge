package com.scanbridge.app

import com.scanbridge.app.core.BarcodeMessage
import com.scanbridge.app.core.PairingPayload
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BarcodeMessageTest {

    @Test
    fun testBarcodeMessage_PreservesLeadingZerosAndExactString() {
        val rawValue = "000012398457"
        val msg = BarcodeMessage(
            scanId = "test-uuid-1",
            value = rawValue,
            format = "CODE_128",
            timestamp = 1700000000000L
        )

        val jsonString = msg.toJson()
        val json = JSONObject(jsonString)

        assertEquals("barcode", json.getString("type"))
        assertEquals("test-uuid-1", json.getString("scanId"))
        assertEquals(rawValue, json.getString("value")) // Verifies string preservation, not converted to integer 12398457
        assertEquals("CODE_128", json.getString("format"))
        assertEquals(1700000000000L, json.getLong("timestamp"))
    }

    @Test
    fun testPairingPayload_FromJson_ParsesCorrectly() {
        val qrJson = """
            {
              "version": 1,
              "ip": "192.168.1.150",
              "port": 8765,
              "token": "4f9d2b8c9e012345",
              "name": "WORKSTATION-PC"
            }
        """.trimIndent()

        val payload = PairingPayload.fromJson(qrJson)
        assertNotNull(payload)
        assertEquals(1, payload!!.version)
        assertEquals("192.168.1.150", payload.ip)
        assertEquals(8765, payload.port)
        assertEquals("4f9d2b8c9e012345", payload.token)
        assertEquals("WORKSTATION-PC", payload.name)
    }

    @Test
    fun testPairingPayload_InvalidJson_ReturnsNull() {
        val corruptedJson = "not a json payload"
        val payload = PairingPayload.fromJson(corruptedJson)
        assertNull(payload)
    }

    @Test
    fun testDuplicateSuppressionLogic() {
        var lastBarcode: String? = null
        var lastTimestamp = 0L
        val suppressionWindow = 1000L

        fun shouldProcess(barcode: String, now: Long): Boolean {
            val isSame = barcode == lastBarcode
            val withinWindow = (now - lastTimestamp) < suppressionWindow
            if (isSame && withinWindow) {
                return false
            }
            lastBarcode = barcode
            lastTimestamp = now
            return true
        }

        val t0 = 10000L
        // First scan of "ITEM-1" -> accepted
        assertTrue(shouldProcess("ITEM-1", t0))

        // Repeated scan of "ITEM-1" within 300ms -> suppressed
        assertFalse(shouldProcess("ITEM-1", t0 + 300))

        // Different barcode "ITEM-2" immediately -> accepted!
        assertTrue(shouldProcess("ITEM-2", t0 + 400))

        // "ITEM-1" again after suppression window (1500ms later) -> accepted!
        assertTrue(shouldProcess("ITEM-1", t0 + 2000))
    }

    @Test
    fun testAppUpdater_VersionComparison() {
        assertTrue(com.scanbridge.app.updater.AppUpdater.isNewerVersion("1.0.0", "1.1.0"))
        assertTrue(com.scanbridge.app.updater.AppUpdater.isNewerVersion("1.1.0", "1.1.1"))
        assertTrue(com.scanbridge.app.updater.AppUpdater.isNewerVersion("1.1.0", "2.0.0"))
        assertFalse(com.scanbridge.app.updater.AppUpdater.isNewerVersion("1.1.0", "1.1.0"))
        assertFalse(com.scanbridge.app.updater.AppUpdater.isNewerVersion("1.2.0", "1.1.0"))
    }
}
