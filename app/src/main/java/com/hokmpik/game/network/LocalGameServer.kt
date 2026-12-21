package com.hokmpik.game.network

import android.util.Log
import com.hokmpik.game.model.LobbySeat
import com.hokmpik.game.model.PlayerProfile
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID

class LocalGameServer(
    private val hostProfile: PlayerProfile,
    private val port: Int = 8765,
    @Volatile var onLobbyUpdated: ((seats: List<LobbySeat>) -> Unit)? = null
) {
    private class ClientSession(
        val socket: Socket,
        val writer: PrintWriter,
        var name: String,
        var emoji: String
    )

    @Volatile
    var onGameActionReceived: ((seatIndex: Int, action: LobbyMessage.GameAction) -> Unit)? = null

    @Volatile
    var onServerError: ((String) -> Unit)? = null

    @Volatile
    var onPlayerDisconnected: ((seatIndex: Int) -> Unit)? = null

    @Volatile
    var onPlayerReconnected: ((seatIndex: Int) -> Unit)? = null

    private var serverSocket: ServerSocket? = null
    private val seatLock = Any()
    private val seatSessions: Array<ClientSession?> = arrayOfNulls(4)
    private val seatTokens: Array<String?> = arrayOfNulls(4)
    private val seatProfiles: Array<PlayerProfile?> = arrayOfNulls(4)
    private var currentBurnMode: Int = 3
    @Volatile
    private var acceptingConnections: Boolean = true
    @Volatile
    private var matchStarted: Boolean = false
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val outboundQueue = Channel<List<Pair<ClientSession, String>>>(Channel.UNLIMITED)

    fun start() {
        acceptingConnections = true
        notifyHostUi()
        scope.launch {
            for (batch in outboundQueue) {
                batch.forEach { (session, message) ->
                    try {
                        session.writer.println(message)
                    } catch (_: Exception) {
                    }
                }
            }
        }
        scope.launch {
            try {
                val ss = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(port))
                }
                serverSocket = ss
                while (isActive && acceptingConnections) {
                    val socket = ss.accept()
                    if (!acceptingConnections) {
                        try { socket.close() } catch (_: Exception) {}
                        break
                    }
                    if (matchStarted) {
                        launch { handleMidGameReconnect(socket) }
                        continue
                    }
                    val assignedSeat = assignOpenSeat(socket)
                    if (assignedSeat == null) {
                        try { socket.close() } catch (_: Exception) {}
                        continue
                    }
                    broadcastLobbyState()
                    val session = synchronized(seatLock) { seatSessions[assignedSeat] } ?: continue
                    launch { listenClient(session) }
                }
            } catch (e: Exception) {
                Log.d("LocalGameServer", "Server stopped: ${e.message}")
                if (isActive && acceptingConnections) {
                    withContext(Dispatchers.Main) {
                        onServerError?.invoke(e.message ?: "خطا در راه‌اندازی سرور روی درگاه $port")
                    }
                }
            }
        }
    }

    private fun assignOpenSeat(socket: Socket): Int? {
        synchronized(seatLock) {
            for (seat in 1..3) {
                if (seatSessions[seat] == null) {
                    val writer = PrintWriter(socket.getOutputStream(), true)
                    seatSessions[seat] = ClientSession(
                        socket = socket,
                        writer = writer,
                        name = "بازیکن ${seat + 1}",
                        emoji = PlayerProfile.DEFAULT_EMOJI
                    )
                    return seat
                }
            }
            return null
        }
    }

    private fun findSeatIndex(session: ClientSession): Int? {
        synchronized(seatLock) {
            for (seat in 1..3) {
                if (seatSessions[seat] === session) return seat
            }
            return null
        }
    }

    private suspend fun listenClient(session: ClientSession) {
        try {
            val reader = BufferedReader(InputStreamReader(session.socket.getInputStream()))
            var line: String? = null
            while (reader.readLine().also { line = it } != null) {
                val msg = LobbyProtocol.decode(line ?: continue)
                when (msg) {
                    is LobbyMessage.Hello -> {
                        if (!matchStarted) {
                            synchronized(seatLock) {
                                session.name = PlayerProfile.sanitizeName(msg.name)
                                session.emoji = PlayerProfile.sanitizeEmoji(msg.emoji)
                            }
                            broadcastLobbyState()
                        }
                    }
                    is LobbyMessage.GameAction -> {
                        val seat = findSeatIndex(session) ?: continue
                        withContext(Dispatchers.Main) {
                            onGameActionReceived?.invoke(seat, msg)
                        }
                    }
                    else -> {}
                }
            }
        } catch (_: Exception) {
        } finally {
            val removedSeat = removeSession(session)
            if (matchStarted) {
                if (removedSeat != null && acceptingConnections) {
                    withContext(Dispatchers.Main) {
                        onPlayerDisconnected?.invoke(removedSeat)
                    }
                }
            } else {
                broadcastLobbyState()
            }
        }
    }

    private suspend fun handleMidGameReconnect(socket: Socket) {
        try {
            socket.soTimeout = 5000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val firstLine = reader.readLine()
            val hello = firstLine?.let { LobbyProtocol.decode(it) } as? LobbyMessage.Hello
            if (hello == null || hello.sessionToken.isBlank()) {
                try { socket.close() } catch (_: Exception) {}
                return
            }

            val reclaimedSeat: Int?
            val newSession: ClientSession?
            synchronized(seatLock) {
                val matchingSeat = (1..3).firstOrNull { seat ->
                    seatSessions[seat] == null &&
                        seatTokens[seat] != null &&
                        seatTokens[seat] == hello.sessionToken
                }
                if (matchingSeat == null) {
                    reclaimedSeat = null
                    newSession = null
                } else {
                    val savedProfile = seatProfiles[matchingSeat]
                    val writer = PrintWriter(socket.getOutputStream(), true)
                    val session = ClientSession(
                        socket = socket,
                        writer = writer,
                        name = savedProfile?.name ?: PlayerProfile.sanitizeName(hello.name),
                        emoji = savedProfile?.emoji ?: PlayerProfile.sanitizeEmoji(hello.emoji)
                    )
                    seatSessions[matchingSeat] = session
                    reclaimedSeat = matchingSeat
                    newSession = session
                }
            }

            if (reclaimedSeat == null || newSession == null) {
                try { socket.close() } catch (_: Exception) {}
                return
            }

            socket.soTimeout = 0
            withContext(Dispatchers.Main) {
                onPlayerReconnected?.invoke(reclaimedSeat)
            }
            listenClient(newSession)
        } catch (_: Exception) {
            try { socket.close() } catch (_: Exception) {}
        }
    }

    private fun removeSession(session: ClientSession): Int? {
        var removedSeat: Int? = null
        synchronized(seatLock) {
            for (seat in 1..3) {
                if (seatSessions[seat] === session) {
                    seatSessions[seat] = null
                    removedSeat = seat
                }
            }
        }
        try { session.socket.close() } catch (_: Exception) {}
        return removedSeat
    }

    fun getConnectedCount(): Int {
        synchronized(seatLock) {
            var count = 1 // Host at seat 0
            for (seat in 1..3) {
                if (seatSessions[seat] != null) count++
            }
            return count
        }
    }

    fun getCurrentSeats(): List<LobbySeat> {
        synchronized(seatLock) {
            return (0..3).map { seat ->
                if (seat == 0) {
                    LobbySeat(
                        seatIndex = 0,
                        name = hostProfile.name,
                        emoji = hostProfile.emoji,
                        connected = true
                    )
                } else {
                    val s = seatSessions[seat]
                    if (s != null) {
                        LobbySeat(seatIndex = seat, name = s.name, emoji = s.emoji, connected = true)
                    } else {
                        LobbySeat(
                            seatIndex = seat,
                            name = "در انتظار بازیکن...",
                            emoji = "⏳",
                            connected = false
                        )
                    }
                }
            }
        }
    }

    fun updateBurnMode(burnMode: Int) {
        currentBurnMode = burnMode
        broadcastLobbyState()
    }

    fun swapGuestSeats(seatA: Int, seatB: Int) {
        if (seatA !in 1..3 || seatB !in 1..3 || seatA == seatB) return
        synchronized(seatLock) {
            val tmp = seatSessions[seatA]
            seatSessions[seatA] = seatSessions[seatB]
            seatSessions[seatB] = tmp
        }
        broadcastLobbyState()
    }

    fun randomizeTeams() {
        synchronized(seatLock) {
            val guests = mutableListOf(seatSessions[1], seatSessions[2], seatSessions[3])
            guests.shuffle()
            seatSessions[1] = guests[0]
            seatSessions[2] = guests[1]
            seatSessions[3] = guests[2]
        }
        broadcastLobbyState()
    }

    private fun broadcastLobbyState() {
        val seats = getCurrentSeats()
        notifyHostUi(seats)
        val payloads = synchronized(seatLock) {
            (1..3).mapNotNull { seat ->
                seatSessions[seat]?.let { session ->
                    session to LobbyProtocol.encodeLobbyState(seat, currentBurnMode, seats)
                }
            }
        }
        outboundQueue.trySend(payloads)
    }

    fun broadcastStart(burnMode: Int): List<LobbySeat> {
        currentBurnMode = burnMode
        val seats = getCurrentSeats()
        val payloads = synchronized(seatLock) {
            matchStarted = true
            (1..3).mapNotNull { seat ->
                val session = seatSessions[seat]
                if (session != null) {
                    val token = UUID.randomUUID().toString()
                    seatTokens[seat] = token
                    seatProfiles[seat] = PlayerProfile(session.name, session.emoji)
                    session to LobbyProtocol.encodeStartMatch(seat, burnMode, seats, token)
                } else {
                    seatTokens[seat] = null
                    seatProfiles[seat] = null
                    null
                }
            }
        }
        outboundQueue.trySend(payloads)
        return seats
    }

    fun broadcastGameState(buildJsonForSeat: (seatIndex: Int) -> String) {
        val payloads = synchronized(seatLock) {
            (1..3).mapNotNull { seat ->
                seatSessions[seat]?.let { session ->
                    session to buildJsonForSeat(seat)
                }
            }
        }
        outboundQueue.trySend(payloads)
    }

    private fun notifyHostUi(seats: List<LobbySeat> = getCurrentSeats()) {
        scope.launch(Dispatchers.Main) {
            onLobbyUpdated?.invoke(seats)
        }
    }

    fun stop() {
        acceptingConnections = false
        matchStarted = false
        onLobbyUpdated = null
        onGameActionReceived = null
        onServerError = null
        onPlayerDisconnected = null
        onPlayerReconnected = null
        outboundQueue.close()
        scope.cancel()
        synchronized(seatLock) {
            for (seat in 1..3) {
                try { seatSessions[seat]?.socket?.close() } catch (_: Exception) {}
                seatSessions[seat] = null
                seatTokens[seat] = null
                seatProfiles[seat] = null
            }
        }
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
    }

    companion object {
        fun getLocalIpAddress(): String {
            return try {
                val interfaces = NetworkInterface.getNetworkInterfaces()
                var fallbackIp: String? = null
                var privateIp: String? = null
                while (interfaces != null && interfaces.hasMoreElements()) {
                    val intf = interfaces.nextElement()
                    if (!intf.isUp || intf.isLoopback || intf.isVirtual) continue
                    val name = intf.name.lowercase()
                    val isExcluded = name.startsWith("tun") ||
                        name.startsWith("tap") ||
                        name.startsWith("ppp") ||
                        name.startsWith("rmnet") ||
                        name.startsWith("ccmni") ||
                        name.startsWith("pdp")
                    val isWifiOrHotspot = name.startsWith("ap") ||
                        name.startsWith("wlan") ||
                        name.startsWith("swlan") ||
                        name.startsWith("softap") ||
                        name.startsWith("wifi")

                    val addrs = intf.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (!addr.isLoopbackAddress && addr is Inet4Address) {
                            val hostAddr = addr.hostAddress ?: continue
                            if (isWifiOrHotspot && addr.isSiteLocalAddress) {
                                return hostAddr
                            }
                            if (!isExcluded && addr.isSiteLocalAddress && privateIp == null) {
                                privateIp = hostAddr
                            }
                            if (!isExcluded && fallbackIp == null) {
                                fallbackIp = hostAddr
                            }
                        }
                    }
                }
                privateIp ?: fallbackIp ?: "192.168.43.1"
            } catch (_: Exception) {
                "192.168.43.1"
            }
        }
    }
}
