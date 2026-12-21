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

    private var socket: Socket? = null
    private var writer: PrintWriter? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    companion object {
        private const val CONNECT_TIMEOUT_MS = 5000
    }

    fun connect(hostIp: String, port: Int = 8765) {
        scope.launch {
            try {
                val s = Socket()
                socket = s
                s.connect(InetSocketAddress(hostIp, port), CONNECT_TIMEOUT_MS)
                val out = PrintWriter(s.getOutputStream(), true)
                writer = out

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
                if (isActive) {
                    withContext(Dispatchers.Main) { onError?.invoke("اتصال با میزبان قطع شد.") }
                }
            } catch (e: Exception) {
                if (isActive) {
                    withContext(Dispatchers.Main) { onError?.invoke(e.message ?: "خطا در اتصال به میزبان") }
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

    fun disconnect() {
        detachListeners()
        lastGameState = null
        scope.cancel()
        try {
            socket?.close()
        } catch (_: Exception) {
        }
    }
}
