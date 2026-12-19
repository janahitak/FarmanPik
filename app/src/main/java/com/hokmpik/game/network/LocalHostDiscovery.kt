package com.hokmpik.game.network

import android.content.Context
import android.net.wifi.WifiManager
import android.os.SystemClock
import com.hokmpik.game.model.DiscoveredHost
import com.hokmpik.game.model.PlayerProfile
import kotlinx.coroutines.*
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException

/**
 * Zero-dependency UDP Hotspot / LAN host discovery (v0.0.5).
 *
 * Host side: periodically broadcasts a HOST_BEACON JSON datagram on UDP 8766 to all local subnet
 * broadcast addresses and also responds via direct unicast to guest DISCOVER_FARMANPIK probes.
 * Guest side: listens for HOST_BEACON datagrams and sends DISCOVER_FARMANPIK probes to broadcast
 * addresses AND the Wi-Fi DHCP gateway IP (the Android hotspot host itself).
 */
object LocalHostDiscovery {
    const val DISCOVERY_PORT = 8766
    private const val BEACON_INTERVAL_MS = 1000L
    private const val PROBE_INTERVAL_MS = 1500L
    private const val HOST_TTL_MS = 5000L
    private const val SOCKET_TIMEOUT_MS = 1000

    class HostBeaconBroadcaster(
        private val hostProfile: PlayerProfile,
        private val tcpPort: Int = 8765,
        private val getConnectedCount: () -> Int
    ) {
        private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        private var listenSocket: DatagramSocket? = null
        private var sendSocket: DatagramSocket? = null

        fun start() {
            scope.launch { runBeaconLoop() }
            scope.launch { runProbeResponderLoop() }
        }

        private suspend fun runBeaconLoop() {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket().apply { broadcast = true }
                sendSocket = socket
                while (currentCoroutineContext().isActive) {
                    val payload = buildBeaconBytes()
                    val targets = collectBroadcastAddresses()
                    for (addr in targets) {
                        try {
                            socket.send(DatagramPacket(payload, payload.size, addr, DISCOVERY_PORT))
                        } catch (_: Exception) {
                        }
                    }
                    delay(BEACON_INTERVAL_MS)
                }
            } catch (_: Exception) {
            } finally {
                try { socket?.close() } catch (_: Exception) {}
                sendSocket = null
            }
        }

        private suspend fun runProbeResponderLoop() {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    soTimeout = SOCKET_TIMEOUT_MS
                    bind(InetSocketAddress(DISCOVERY_PORT))
                }
                listenSocket = socket
                val buffer = ByteArray(1024)
                while (currentCoroutineContext().isActive) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                        val msg = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                        if (msg == LobbyProtocol.DISCOVERY_PROBE) {
                            val reply = buildBeaconBytes()
                            val replyPacket = DatagramPacket(reply, reply.size, packet.address, packet.port)
                            socket.send(replyPacket)
                        }
                    } catch (_: SocketTimeoutException) {
                    } catch (_: Exception) {
                        if (!currentCoroutineContext().isActive) break
                    }
                }
            } catch (_: Exception) {
            } finally {
                try { socket?.close() } catch (_: Exception) {}
                listenSocket = null
            }
        }

        private fun buildBeaconBytes(): ByteArray {
            val json = LobbyProtocol.encodeHostBeacon(
                hostName = hostProfile.name,
                hostEmoji = hostProfile.emoji,
                tcpPort = tcpPort,
                connectedCount = getConnectedCount()
            )
            return json.toByteArray(Charsets.UTF_8)
        }

        fun stop() {
            scope.cancel()
            try { listenSocket?.close() } catch (_: Exception) {}
            try { sendSocket?.close() } catch (_: Exception) {}
            listenSocket = null
            sendSocket = null
        }
    }

    class HostDiscoveryScanner(
        context: Context,
        private val onHostsUpdated: (List<DiscoveredHost>) -> Unit
    ) {
        private val appContext = context.applicationContext
        private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        private val hostsLock = Any()
        private val discoveredMap = LinkedHashMap<String, DiscoveredHost>()
        private var socket: DatagramSocket? = null
        private var multicastLock: WifiManager.MulticastLock? = null

        fun start() {
            acquireMulticastLock()
            scope.launch { runScanLoop() }
        }

        private suspend fun runScanLoop() {
            var activeSocket: DatagramSocket? = null
            try {
                activeSocket = try {
                    DatagramSocket(null).apply {
                        reuseAddress = true
                        broadcast = true
                        soTimeout = SOCKET_TIMEOUT_MS
                        bind(InetSocketAddress(DISCOVERY_PORT))
                    }
                } catch (_: Exception) {
                    DatagramSocket().apply {
                        broadcast = true
                        soTimeout = SOCKET_TIMEOUT_MS
                    }
                }
                socket = activeSocket

                val probeJob = scope.launch {
                    val probeBytes = LobbyProtocol.DISCOVERY_PROBE.toByteArray(Charsets.UTF_8)
                    while (isActive) {
                        val targets = LinkedHashSet<InetAddress>()
                        getWifiGatewayAddress(appContext)?.let { targets.add(it) }
                        targets.addAll(collectBroadcastAddresses())
                        for (addr in targets) {
                            try {
                                activeSocket?.send(DatagramPacket(probeBytes, probeBytes.size, addr, DISCOVERY_PORT))
                            } catch (_: Exception) {
                            }
                        }
                        pruneExpiredAndNotify()
                        delay(PROBE_INTERVAL_MS)
                    }
                }

                val buffer = ByteArray(2048)
                while (currentCoroutineContext().isActive) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        activeSocket?.receive(packet)
                        val text = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                        val beacon = LobbyProtocol.decodeHostBeacon(text) ?: continue
                        val senderIp = packet.address?.hostAddress ?: continue
                        if (senderIp == "127.0.0.1") continue

                        val now = SystemClock.elapsedRealtime()
                        val host = DiscoveredHost(
                            ip = senderIp,
                            port = beacon.tcpPort,
                            hostName = beacon.hostName,
                            hostEmoji = beacon.hostEmoji,
                            connectedCount = beacon.connectedCount,
                            maxPlayers = beacon.maxPlayers,
                            lastSeenMs = now
                        )
                        val key = "${host.ip}:${host.port}"
                        val snapshot = synchronized(hostsLock) {
                            discoveredMap[key] = host
                            pruneLocked(now)
                            discoveredMap.values.toList()
                        }
                        withContext(Dispatchers.Main) { onHostsUpdated(snapshot) }
                    } catch (_: SocketTimeoutException) {
                        pruneExpiredAndNotify()
                    } catch (_: Exception) {
                        if (!currentCoroutineContext().isActive) break
                    }
                }
                probeJob.cancel()
            } catch (_: Exception) {
            } finally {
                try { activeSocket?.close() } catch (_: Exception) {}
                socket = null
                releaseMulticastLock()
            }
        }

        private suspend fun pruneExpiredAndNotify() {
            val now = SystemClock.elapsedRealtime()
            val changedSnapshot = synchronized(hostsLock) {
                val before = discoveredMap.size
                pruneLocked(now)
                if (discoveredMap.size != before) discoveredMap.values.toList() else null
            }
            if (changedSnapshot != null) {
                withContext(Dispatchers.Main) { onHostsUpdated(changedSnapshot) }
            }
        }

        private fun pruneLocked(now: Long) {
            val iter = discoveredMap.entries.iterator()
            while (iter.hasNext()) {
                if (now - iter.next().value.lastSeenMs > HOST_TTL_MS) {
                    iter.remove()
                }
            }
        }

        private fun acquireMulticastLock() {
            try {
                val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
                val lock = wifi.createMulticastLock("farmanpik_host_discovery").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                multicastLock = lock
            } catch (_: Exception) {
            }
        }

        private fun releaseMulticastLock() {
            try {
                val lock = multicastLock
                multicastLock = null
                if (lock != null && lock.isHeld) {
                    lock.release()
                }
            } catch (_: Exception) {
            }
        }

        fun stop() {
            scope.cancel()
            try { socket?.close() } catch (_: Exception) {}
            socket = null
            releaseMulticastLock()
        }
    }

    private fun collectBroadcastAddresses(): List<InetAddress> {
        val result = LinkedHashSet<InetAddress>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val intf = interfaces.nextElement()
                if (!intf.isUp || intf.isLoopback || intf.isVirtual) continue
                for (ifAddr in intf.interfaceAddresses) {
                    val bcast = ifAddr.broadcast
                    if (bcast is Inet4Address && !bcast.isLoopbackAddress) {
                        result.add(bcast)
                    }
                }
            }
        } catch (_: Exception) {
        }
        try {
            result.add(InetAddress.getByName("255.255.255.255"))
        } catch (_: Exception) {
        }
        return result.toList()
    }

    @Suppress("DEPRECATION")
    private fun getWifiGatewayAddress(context: Context): InetAddress? {
        return try {
            val wifi = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
            val gwInt = wifi.dhcpInfo?.gateway ?: 0
            if (gwInt == 0) return null
            val bytes = byteArrayOf(
                (gwInt and 0xFF).toByte(),
                ((gwInt ushr 8) and 0xFF).toByte(),
                ((gwInt ushr 16) and 0xFF).toByte(),
                ((gwInt ushr 24) and 0xFF).toByte()
            )
            InetAddress.getByAddress(bytes)
        } catch (_: Exception) {
            null
        }
    }
}
