package com.scanbridge.app.network

import android.content.Context
import android.net.wifi.WifiManager
import com.scanbridge.app.core.PairingPayload
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

class DiscoveryListener(private val context: Context) {

    private val _discoveredServer = MutableStateFlow<PairingPayload?>(null)
    val discoveredServer = _discoveredServer.asStateFlow()

    private var job: Job? = null
    private var multicastLock: WifiManager.MulticastLock? = null

    fun startListening() {
        if (job?.isActive == true) return

        try {
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wifi?.createMulticastLock("scanbridge_discovery")?.apply {
                setReferenceCounted(true)
                acquire()
            }
        } catch (e: Exception) { }

        job = CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket(8766).apply {
                    broadcast = true
                    soTimeout = 3000
                }

                // Send initial probe
                try {
                    val probeData = "{\"scanbridge\":true}".toByteArray()
                    val probePacket = DatagramPacket(
                        probeData,
                        probeData.size,
                        InetAddress.getByName("255.255.255.255"),
                        8766
                    )
                    socket.send(probePacket)
                } catch (e: Exception) { }

                val buffer = ByteArray(2048)
                val packet = DatagramPacket(buffer, buffer.size)

                while (isActive) {
                    try {
                        socket.receive(packet)
                        val jsonStr = String(packet.data, 0, packet.length, Charsets.UTF_8)
                        val obj = JSONObject(jsonStr)

                        if (obj.optString("service") == "scanbridge") {
                            val ip = obj.optString("ip", packet.address.hostAddress ?: "")
                            val port = obj.optInt("port", 8765)
                            val token = obj.optString("token")
                            val name = obj.optString("name", "Windows PC")

                            if (token.isNotEmpty()) {
                                val payload = PairingPayload(
                                    version = obj.optInt("version", 1),
                                    ip = ip,
                                    port = port,
                                    token = token,
                                    name = name
                                )
                                _discoveredServer.value = payload
                            }
                        }
                    } catch (e: Exception) {
                        // Socket timeout, loop continues
                    }

                    // Periodically send a probe if none discovered yet
                    if (_discoveredServer.value == null) {
                        try {
                            val probeData = "{\"scanbridge\":true}".toByteArray()
                            val probePacket = DatagramPacket(
                                probeData,
                                probeData.size,
                                InetAddress.getByName("255.255.255.255"),
                                8766
                            )
                            socket.send(probePacket)
                        } catch (e: Exception) { }
                    }

                    delay(1000)
                }
            } catch (e: Exception) {
                // Binding failure or network unavailable
            } finally {
                try { socket?.close() } catch (e: Exception) { }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        try {
            multicastLock?.let {
                if (it.isHeld) it.release()
            }
        } catch (e: Exception) { }
        multicastLock = null
    }
}
