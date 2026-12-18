package com.hokmpik.game.network

import com.hokmpik.game.model.PlayerProfile
import kotlinx.coroutines.*
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.Socket

class LocalGameClient(
    private val profile: PlayerProfile,
    private val onConnected: () -> Unit,
    private val onMessageReceived: (LobbyMessage) -> Unit,
    private val onError: (String) -> Unit
) {
    private var socket: Socket? = null
    private var writer: PrintWriter? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    fun connect(hostIp: String, port: Int = 8765) {
        scope.launch {
            try {
                val s = Socket(hostIp, port)
                socket = s
                val out = PrintWriter(s.getOutputStream(), true)
                writer = out

                out.println(LobbyProtocol.encodeHello(profile.name, profile.emoji))
                withContext(Dispatchers.Main) { onConnected() }

                val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                var line: String? = null
                while (isActive && reader.readLine().also { line = it } != null) {
                    val decoded = LobbyProtocol.decode(line ?: continue) ?: continue
                    withContext(Dispatchers.Main) { onMessageReceived(decoded) }
                }
                if (isActive) {
                    withContext(Dispatchers.Main) { onError("اتصال با میزبان قطع شد.") }
                }
            } catch (e: Exception) {
                if (isActive) {
                    withContext(Dispatchers.Main) { onError(e.message ?: "خطا در اتصال به میزبان") }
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

    fun disconnect() {
        scope.cancel()
        try {
            socket?.close()
        } catch (_: Exception) {
        }
    }
}
