package com.hokmpik.game.network

import com.hokmpik.game.model.PlayerProfile
import kotlinx.coroutines.*
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.InetSocketAddress
import java.net.Socket

class LocalGameClient(
    private val profile: PlayerProfile,
    @Volatile var onConnected: (() -> Unit)? = null,
    @Volatile var onMessageReceived: ((LobbyMessage) -> Unit)? = null,
    @Volatile var onError: ((String) -> Unit)? = null
) {
    @Volatile
    var lastGameState: LobbyMessage.GameState? = null
        private set

    @Volatile
    var sessionToken: String = ""
        private set

    @Volatile
    var lastHostIp: String? = null
        private set

    @Volatile
    var lastPort: Int = 8765
        private set

    @Volatile
    var isConnected: Boolean = false
        private set

    private var socket: Socket? = null
    private var writer: PrintWriter? = null
    private var connectionJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    companion object {
        private const val CONNECT_TIMEOUT_MS = 5000
    }

    fun connect(hostIp: String, port: Int = 8765) {
        lastHostIp = hostIp
        lastPort = port
        startConnection(hostIp, port)
    }

    fun reconnect(): Boolean {
        val ip = lastHostIp ?: return false
        startConnection(ip, lastPort)
        return true
    }

    private fun startConnection(hostIp: String, port: Int) {
        connectionJob?.cancel()
        closeSocketQuietly()
        isConnected = false

        connectionJob = scope.launch {
            var currentSocket: Socket? = null
            try {
                val s = Socket()
                currentSocket = s
                socket = s
                s.connect(InetSocketAddress(hostIp, port), CONNECT_TIMEOUT_MS)
                val out = PrintWriter(s.getOutputStream(), true)
                writer = out
                isConnected = true

                out.println(LobbyProtocol.encodeHello(profile.name, profile.emoji, sessionToken))
                withContext(Dispatchers.Main) { onConnected?.invoke() }

                val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                var line: String? = null
                while (isActive && reader.readLine().also { line = it } != null) {
                    val decoded = LobbyProtocol.decode(line ?: continue) ?: continue
                    if (decoded is LobbyMessage.StartMatch && decoded.sessionToken.isNotBlank()) {
                        sessionToken = decoded.sessionToken
                    } else if (decoded is LobbyMessage.GameState) {
                        lastGameState = decoded
                    }
                    withContext(Dispatchers.Main) { onMessageReceived?.invoke(decoded) }
                }
                isConnected = false
                if (isActive) {
                    withContext(Dispatchers.Main) { onError?.invoke("اتصال با میزبان قطع شد.") }
                }
            } catch (e: CancellationException) {
                isConnected = false
                throw e
            } catch (e: Exception) {
                isConnected = false
                if (isActive) {
                    withContext(Dispatchers.Main) { onError?.invoke(e.message ?: "خطا در اتصال به میزبان") }
                }
            } finally {
                if (socket === currentSocket) {
                    writer = null
                }
                try {
                    currentSocket?.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    fun send(message: String) {
        scope.launch {
            try {
                writer?.println(message)
            } catch (_: Exception) {
            }
        }
    }

    fun sendGameAction(action: LobbyMessage.GameAction) {
        send(LobbyProtocol.encodeGameAction(action))
    }

    fun detachListeners() {
        onConnected = null
        onMessageReceived = null
        onError = null
    }

    private fun closeSocketQuietly() {
        writer = null
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        socket = null
    }

    fun disconnect() {
        detachListeners()
        lastGameState = null
        isConnected = false
        connectionJob?.cancel()
        scope.cancel()
        closeSocketQuietly()
    }
}
