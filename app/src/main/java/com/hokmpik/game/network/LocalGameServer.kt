package com.hokmpik.game.network

import android.util.Log
import com.hokmpik.game.model.LobbySeat
import com.hokmpik.game.model.PlayerProfile
import kotlinx.coroutines.*
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket

class LocalGameServer(
    private val hostProfile: PlayerProfile,
    private val port: Int = 8765,
    private val onLobbyUpdated: (seats: List<LobbySeat>) -> Unit
) {
    private class ClientSession(
        val socket: Socket,
        val writer: PrintWriter,
        var name: String,
        var emoji: String
    )

    private var serverSocket: ServerSocket? = null
    private val seatLock = Any()
    private val seatSessions: Array<ClientSession?> = arrayOfNulls(4)
    private var currentBurnMode: Int = 3
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    fun start() {
        notifyHostUi()
        scope.launch {
            try {
                serverSocket = ServerSocket(port)
                while (isActive) {
                    val socket = serverSocket?.accept() ?: break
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

    private suspend fun listenClient(session: ClientSession) {
        try {
            val reader = BufferedReader(InputStreamReader(session.socket.getInputStream()))
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                val msg = LobbyProtocol.decode(line ?: continue)
                if (msg is LobbyMessage.Hello) {
                    synchronized(seatLock) {
                        session.name = PlayerProfile.sanitizeName(msg.name)
                        session.emoji = PlayerProfile.sanitizeEmoji(msg.emoji)
                    }
                    broadcastLobbyState()
                }
            }
        } catch (_: Exception) {
        } finally {
            removeSession(session)
            broadcastLobbyState()
        }
    }

    private fun removeSession(session: ClientSession) {
        synchronized(seatLock) {
            for (seat in 1..3) {
                if (seatSessions[seat] === session) {
                    seatSessions[seat] = null
                }
            }
        }
        try { session.socket.close() } catch (_: Exception) {}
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
        scope.launch {
            val snapshot = synchronized(seatLock) {
                (1..3).mapNotNull { seat -> seatSessions[seat]?.let { seat to it } }
            }
            snapshot.forEach { (seat, session) ->
                try {
                    session.writer.println(LobbyProtocol.encodeLobbyState(seat, currentBurnMode, seats))
                } catch (_: Exception) {
                }
            }
        }
    }

    fun broadcastStart(burnMode: Int): List<LobbySeat> {
        currentBurnMode = burnMode
        val seats = getCurrentSeats()
        scope.launch {
            val snapshot = synchronized(seatLock) {
                (1..3).mapNotNull { seat -> seatSessions[seat]?.let { seat to it } }
            }
            snapshot.forEach { (seat, session) ->
                try {
                    session.writer.println(LobbyProtocol.encodeStartMatch(seat, burnMode, seats))
                } catch (_: Exception) {
                }
            }
        }
        return seats
    }

    private fun notifyHostUi(seats: List<LobbySeat> = getCurrentSeats()) {
        scope.launch(Dispatchers.Main) {
            onLobbyUpdated(seats)
        }
    }

    fun stop() {
        scope.cancel()
        synchronized(seatLock) {
            for (seat in 1..3) {
                try { seatSessions[seat]?.socket?.close() } catch (_: Exception) {}
                seatSessions[seat] = null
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
                while (interfaces.hasMoreElements()) {
                    val intf = interfaces.nextElement()
                    val addrs = intf.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (!addr.isLoopbackAddress && addr is Inet4Address) {
                            return addr.hostAddress ?: "192.168.43.1"
                        }
                    }
                }
                "192.168.43.1"
            } catch (_: Exception) {
                "192.168.43.1"
            }
        }
    }
}
