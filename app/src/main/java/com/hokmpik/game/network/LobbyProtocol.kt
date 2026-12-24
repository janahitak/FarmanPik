package com.hokmpik.game.network

import com.hokmpik.game.model.GameStateSnapshot
import com.hokmpik.game.model.LobbySeat
import com.hokmpik.game.model.PlayerProfile

sealed class LobbyMessage {
    data class Hello(val name: String, val emoji: String, val sessionToken: String = "") : LobbyMessage()
    data class LobbyState(val yourSeat: Int, val burnMode: Int, val seats: List<LobbySeat>) : LobbyMessage()
    data class StartMatch(val yourSeat: Int, val burnMode: Int, val seats: List<LobbySeat>, val sessionToken: String = "") : LobbyMessage()
    data class GameAction(val action: String, val intArg: Int = 0, val strArg: String = "") : LobbyMessage()
    data class GameState(val snapshot: GameStateSnapshot) : LobbyMessage()
}

data class HostBeaconPayload(
    val hostName: String,
    val hostEmoji: String,
    val tcpPort: Int,
    val connectedCount: Int,
    val maxPlayers: Int
)

/**
 * Pure-Kotlin JSON line protocol for local TCP communication & UDP hotspot discovery (v0.1.0).
 * Safely handles special characters (:, ,, ", \, newlines), Persian text, multi-codepoint emojis,
 * and malformed JSON inputs (strict progress guards prevent infinite loops) with zero external dependencies.
 */
object LobbyProtocol {

    const val DISCOVERY_PROBE = "DISCOVER_FARMANPIK"

    fun encodeHello(name: String, emoji: String, sessionToken: String = ""): String {
        val safeName = PlayerProfile.sanitizeName(name)
        val safeEmoji = PlayerProfile.sanitizeEmoji(emoji)
        return """{"type":"HELLO","name":"${escapeJson(safeName)}","emoji":"${escapeJson(safeEmoji)}","sessionToken":"${escapeJson(sessionToken)}"}"""
    }

    fun encodeLobbyState(yourSeat: Int, burnMode: Int, seats: List<LobbySeat>): String {
        return """{"type":"LOBBY_STATE","yourSeat":$yourSeat,"burnMode":$burnMode,"seats":[${encodeSeats(seats)}]}"""
    }

    fun encodeStartMatch(yourSeat: Int, burnMode: Int, seats: List<LobbySeat>, sessionToken: String = ""): String {
        return """{"type":"START","yourSeat":$yourSeat,"burnMode":$burnMode,"sessionToken":"${escapeJson(sessionToken)}","seats":[${encodeSeats(seats)}]}"""
    }

    fun encodeGameAction(action: LobbyMessage.GameAction): String {
        return """{"type":"GAME_ACTION","action":"${escapeJson(action.action)}","intArg":${action.intArg},"strArg":"${escapeJson(action.strArg)}"}"""
    }

    fun encodeGameState(snapshot: GameStateSnapshot): String {
        val scoresJson = snapshot.teamScores.joinToString(",")
        val bidsJson = snapshot.teamBids.joinToString(",")
        val tricksJson = snapshot.teamTricksWon.joinToString(",")
        val handJson = snapshot.myHand.joinToString(",") { "\"${escapeJson(it)}\"" }
        val trickJson = snapshot.currentTrick.joinToString(",") { (playerIdx, cardId) ->
            """{"p":$playerIdx,"c":"${escapeJson(cardId)}"}"""
        }
        val discJson = snapshot.disconnectedSeats.joinToString(",")
        return """{"type":"GAME_STATE","phase":"${escapeJson(snapshot.phase)}","roundNumber":${snapshot.roundNumber},"dealerIndex":${snapshot.dealerIndex},"rulerIndex":${snapshot.rulerIndex},"trumpSuit":"${escapeJson(snapshot.trumpSuit)}","currentTurnPlayer":${snapshot.currentTurnPlayer},"trickNumber":${snapshot.trickNumber},"teamScores":[$scoresJson],"teamBids":[$bidsJson],"teamTricksWon":[$tricksJson],"isLawrence":${snapshot.isLawrence},"bid10Or13Chooser":${snapshot.bid10Or13Chooser},"winningTeam":${snapshot.winningTeam},"lastTrickWinner":${snapshot.lastTrickWinner},"lastFoul":"${escapeJson(snapshot.lastFoul)}","lastPlayedBy":${snapshot.lastPlayedBy},"lastPlayedCardId":"${escapeJson(snapshot.lastPlayedCardId)}","lastEventAudio":"${escapeJson(snapshot.lastEventAudio)}","statusMessage":"${escapeJson(snapshot.statusMessage)}","myHand":[$handJson],"currentTrick":[$trickJson],"disconnectedSeats":[$discJson]}"""
    }

    fun encodeHostBeacon(
        hostName: String,
        hostEmoji: String,
        tcpPort: Int,
        connectedCount: Int,
        maxPlayers: Int = 4
    ): String {
        val safeName = PlayerProfile.sanitizeName(hostName)
        val safeEmoji = PlayerProfile.sanitizeEmoji(hostEmoji)
        return """{"type":"HOST_BEACON","hostName":"${escapeJson(safeName)}","hostEmoji":"${escapeJson(safeEmoji)}","tcpPort":$tcpPort,"connected":$connectedCount,"maxPlayers":$maxPlayers}"""
    }

    fun decodeHostBeacon(rawLine: String): HostBeaconPayload? {
        val line = rawLine.trim()
        if (line.isEmpty()) return null
        return try {
            val obj = parseJsonObject(line) ?: return null
            if (obj["type"] as? String != "HOST_BEACON") return null
            HostBeaconPayload(
                hostName = PlayerProfile.sanitizeName(obj["hostName"] as? String, "میزبان"),
                hostEmoji = PlayerProfile.sanitizeEmoji(obj["hostEmoji"] as? String),
                tcpPort = (obj["tcpPort"] as? Number)?.toInt() ?: 8765,
                connectedCount = (obj["connected"] as? Number)?.toInt()?.coerceIn(1, 4) ?: 1,
                maxPlayers = (obj["maxPlayers"] as? Number)?.toInt()?.coerceIn(2, 4) ?: 4
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun encodeSeats(seats: List<LobbySeat>): String {
        return seats.sortedBy { it.seatIndex }.joinToString(",") { s ->
            """{"seat":${s.seatIndex},"team":${s.teamId},"name":"${escapeJson(s.name)}","emoji":"${escapeJson(s.emoji)}","connected":${s.connected}}"""
        }
    }

    fun decode(rawLine: String): LobbyMessage? {
        val line = rawLine.trim()
        if (line.isEmpty()) return null

        // Backward-compatible support for legacy v0.0.2 START:<mode>
        if (line.startsWith("START:")) {
            val mode = line.removePrefix("START:").toIntOrNull() ?: 3
            return LobbyMessage.StartMatch(yourSeat = 1, burnMode = mode, seats = defaultSeats())
        }

        return try {
            val obj = parseJsonObject(line) ?: return null
            when (obj["type"] as? String) {
                "HELLO" -> LobbyMessage.Hello(
                    name = PlayerProfile.sanitizeName(obj["name"] as? String),
                    emoji = PlayerProfile.sanitizeEmoji(obj["emoji"] as? String),
                    sessionToken = (obj["sessionToken"] as? String).orEmpty()
                )
                "LOBBY_STATE" -> LobbyMessage.LobbyState(
                    yourSeat = (obj["yourSeat"] as? Number)?.toInt() ?: 0,
                    burnMode = (obj["burnMode"] as? Number)?.toInt() ?: 3,
                    seats = parseSeats(obj["seats"])
                )
                "START" -> LobbyMessage.StartMatch(
                    yourSeat = (obj["yourSeat"] as? Number)?.toInt() ?: 0,
                    burnMode = (obj["burnMode"] as? Number)?.toInt() ?: 3,
                    seats = parseSeats(obj["seats"]),
                    sessionToken = (obj["sessionToken"] as? String).orEmpty()
                )
                "GAME_ACTION" -> LobbyMessage.GameAction(
                    action = (obj["action"] as? String).orEmpty(),
                    intArg = (obj["intArg"] as? Number)?.toInt() ?: 0,
                    strArg = (obj["strArg"] as? String).orEmpty()
                )
                "GAME_STATE" -> LobbyMessage.GameState(
                    snapshot = parseGameStateSnapshot(obj)
                )
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseGameStateSnapshot(obj: Map<String, Any?>): GameStateSnapshot {
        fun parseIntPair(raw: Any?): List<Int> {
            val list = (raw as? List<Any?>)?.mapNotNull { (it as? Number)?.toInt() } ?: emptyList()
            return if (list.size >= 2) list.take(2) else listOf(0, 0)
        }

        val myHand = (obj["myHand"] as? List<Any?>)?.mapNotNull { it as? String } ?: emptyList()
        val trickRaw = obj["currentTrick"] as? List<Map<String, Any?>> ?: emptyList()
        val trick = trickRaw.mapNotNull { item ->
            val p = (item["p"] as? Number)?.toInt() ?: return@mapNotNull null
            val c = item["c"] as? String ?: return@mapNotNull null
            p to c
        }

        return GameStateSnapshot(
            phase = (obj["phase"] as? String) ?: "LOBBY",
            roundNumber = (obj["roundNumber"] as? Number)?.toInt() ?: 1,
            dealerIndex = (obj["dealerIndex"] as? Number)?.toInt() ?: 0,
            rulerIndex = (obj["rulerIndex"] as? Number)?.toInt() ?: 1,
            trumpSuit = (obj["trumpSuit"] as? String) ?: "SPADES",
            currentTurnPlayer = (obj["currentTurnPlayer"] as? Number)?.toInt() ?: 0,
            trickNumber = (obj["trickNumber"] as? Number)?.toInt() ?: 1,
            teamScores = parseIntPair(obj["teamScores"]),
            teamBids = parseIntPair(obj["teamBids"]),
            teamTricksWon = parseIntPair(obj["teamTricksWon"]),
            isLawrence = obj["isLawrence"] as? Boolean ?: false,
            bid10Or13Chooser = (obj["bid10Or13Chooser"] as? Number)?.toInt() ?: -1,
            winningTeam = (obj["winningTeam"] as? Number)?.toInt() ?: -1,
            lastTrickWinner = (obj["lastTrickWinner"] as? Number)?.toInt() ?: -1,
            lastFoul = (obj["lastFoul"] as? String).orEmpty(),
            lastPlayedBy = (obj["lastPlayedBy"] as? Number)?.toInt() ?: -1,
            lastPlayedCardId = (obj["lastPlayedCardId"] as? String).orEmpty(),
            lastEventAudio = (obj["lastEventAudio"] as? String).orEmpty(),
            statusMessage = (obj["statusMessage"] as? String).orEmpty(),
            myHand = myHand,
            currentTrick = trick,
            disconnectedSeats = (obj["disconnectedSeats"] as? List<Any?>)
                ?.mapNotNull { (it as? Number)?.toInt() }
                ?.filter { it in 1..3 }
                ?.distinct()
                ?: emptyList()
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseSeats(raw: Any?): List<LobbySeat> {
        val list = raw as? List<Map<String, Any?>> ?: return defaultSeats()
        val parsed = list.mapNotNull { item ->
            val seat = (item["seat"] as? Number)?.toInt() ?: return@mapNotNull null
            val name = PlayerProfile.sanitizeName(item["name"] as? String, "بازیکن ${seat + 1}")
            val emoji = PlayerProfile.sanitizeEmoji(item["emoji"] as? String)
            val connected = item["connected"] as? Boolean ?: false
            LobbySeat(seatIndex = seat, name = name, emoji = emoji, connected = connected)
        }.sortedBy { it.seatIndex }
        return if (parsed.size == 4) parsed else defaultSeats()
    }

    fun defaultSeats(): List<LobbySeat> = (0..3).map { idx ->
        LobbySeat(
            seatIndex = idx,
            name = "بازیکن ${idx + 1}",
            emoji = PlayerProfile.DEFAULT_EMOJI,
            connected = idx == 0
        )
    }

    fun escapeJson(value: String): String {
        val sb = StringBuilder(value.length + 8)
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private class JsonReader(private val s: String) {
        var pos = 0

        fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        fun readValue(): Any? {
            skipWs()
            if (pos >= s.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (val ch = s[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't', 'f' -> readBoolean()
                'n' -> readNull()
                '-', in '0'..'9' -> readNumber()
                else -> throw IllegalArgumentException("Unexpected JSON token '$ch' at $pos")
            }
        }

        fun readObject(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            if (pos >= s.length || s[pos] != '{') throw IllegalArgumentException("Expected '{'")
            pos++ // '{'
            skipWs()
            if (pos < s.length && s[pos] == '}') {
                pos++
                return map
            }
            while (pos < s.length) {
                skipWs()
                if (pos >= s.length || s[pos] != '"') throw IllegalArgumentException("Expected string key at $pos")
                val key = readString()
                skipWs()
                if (pos >= s.length || s[pos] != ':') throw IllegalArgumentException("Expected ':' at $pos")
                pos++
                val value = readValue()
                map[key] = value
                skipWs()
                if (pos < s.length && s[pos] == ',') {
                    pos++
                    continue
                }
                if (pos < s.length && s[pos] == '}') {
                    pos++
                    return map
                }
                throw IllegalArgumentException("Expected ',' or '}' at $pos")
            }
            throw IllegalArgumentException("Unterminated JSON object")
        }

        fun readArray(): List<Any?> {
            val list = ArrayList<Any?>()
            if (pos >= s.length || s[pos] != '[') throw IllegalArgumentException("Expected '['")
            pos++ // '['
            skipWs()
            if (pos < s.length && s[pos] == ']') {
                pos++
                return list
            }
            while (pos < s.length) {
                val before = pos
                list.add(readValue())
                if (pos == before) throw IllegalArgumentException("Parser made no progress in array at $pos")
                skipWs()
                if (pos < s.length && s[pos] == ',') {
                    pos++
                    continue
                }
                if (pos < s.length && s[pos] == ']') {
                    pos++
                    return list
                }
                throw IllegalArgumentException("Expected ',' or ']' at $pos")
            }
            throw IllegalArgumentException("Unterminated JSON array")
        }

        fun readString(): String {
            if (pos >= s.length || s[pos] != '"') throw IllegalArgumentException("Expected '\"' at $pos")
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < s.length) {
                val ch = s[pos++]
                if (ch == '"') return sb.toString()
                if (ch == '\\' && pos < s.length) {
                    when (val esc = s[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 <= s.length) {
                                val hex = s.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: throw IllegalArgumentException("Invalid unicode escape: $hex")
                                sb.append(code.toChar())
                                pos += 4
                            } else {
                                throw IllegalArgumentException("Truncated unicode escape")
                            }
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(ch)
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }

        fun readBoolean(): Boolean {
            return when {
                s.startsWith("true", pos) -> {
                    pos += 4
                    true
                }
                s.startsWith("false", pos) -> {
                    pos += 5
                    false
                }
                else -> throw IllegalArgumentException("Invalid boolean at $pos")
            }
        }

        fun readNull(): Any? {
            if (s.startsWith("null", pos)) {
                pos += 4
                return null
            }
            throw IllegalArgumentException("Invalid null literal at $pos")
        }

        fun readNumber(): Int {
            val start = pos
            if (pos < s.length && s[pos] == '-') pos++
            val digitsStart = pos
            while (pos < s.length && s[pos].isDigit()) pos++
            if (pos == digitsStart) throw IllegalArgumentException("Invalid number at $start")
            return s.substring(start, pos).toIntOrNull()
                ?: throw IllegalArgumentException("Out-of-range integer at $start")
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseJsonObject(json: String): Map<String, Any?>? {
        val reader = JsonReader(json)
        val parsed = reader.readValue() as? Map<String, Any?> ?: return null
        reader.skipWs()
        return if (reader.pos == json.length) parsed else null
    }
}
