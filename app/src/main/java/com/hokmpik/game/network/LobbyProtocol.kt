package com.hokmpik.game.network

import com.hokmpik.game.model.LobbySeat
import com.hokmpik.game.model.PlayerProfile

sealed class LobbyMessage {
    data class Hello(val name: String, val emoji: String) : LobbyMessage()
    data class LobbyState(val yourSeat: Int, val burnMode: Int, val seats: List<LobbySeat>) : LobbyMessage()
    data class StartMatch(val yourSeat: Int, val burnMode: Int, val seats: List<LobbySeat>) : LobbyMessage()
}

/**
 * Pure-Kotlin JSON line protocol for local TCP communication (v0.0.3).
 * Safely handles special characters (:, ,, ", \, newlines), Persian text, and multi-codepoint emojis
 * with zero external dependencies and full JUnit compatibility.
 */
object LobbyProtocol {

    fun encodeHello(name: String, emoji: String): String {
        val safeName = PlayerProfile.sanitizeName(name)
        val safeEmoji = PlayerProfile.sanitizeEmoji(emoji)
        return """{"type":"HELLO","name":"${escapeJson(safeName)}","emoji":"${escapeJson(safeEmoji)}"}"""
    }

    fun encodeLobbyState(yourSeat: Int, burnMode: Int, seats: List<LobbySeat>): String {
        return """{"type":"LOBBY_STATE","yourSeat":$yourSeat,"burnMode":$burnMode,"seats":[${encodeSeats(seats)}]}"""
    }

    fun encodeStartMatch(yourSeat: Int, burnMode: Int, seats: List<LobbySeat>): String {
        return """{"type":"START","yourSeat":$yourSeat,"burnMode":$burnMode,"seats":[${encodeSeats(seats)}]}"""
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
                    emoji = PlayerProfile.sanitizeEmoji(obj["emoji"] as? String)
                )
                "LOBBY_STATE" -> LobbyMessage.LobbyState(
                    yourSeat = (obj["yourSeat"] as? Number)?.toInt() ?: 0,
                    burnMode = (obj["burnMode"] as? Number)?.toInt() ?: 3,
                    seats = parseSeats(obj["seats"])
                )
                "START" -> LobbyMessage.StartMatch(
                    yourSeat = (obj["yourSeat"] as? Number)?.toInt() ?: 0,
                    burnMode = (obj["burnMode"] as? Number)?.toInt() ?: 3,
                    seats = parseSeats(obj["seats"])
                )
                else -> null
            }
        } catch (_: Exception) {
            null
        }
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
            if (pos >= s.length) return null
            return when (s[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't', 'f' -> readBoolean()
                'n' -> { pos += 4; null }
                else -> readNumber()
            }
        }

        fun readObject(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            pos++ // '{'
            skipWs()
            if (pos < s.length && s[pos] == '}') { pos++; return map }
            while (pos < s.length) {
                skipWs()
                val key = readString()
                skipWs()
                if (pos < s.length && s[pos] == ':') pos++
                val value = readValue()
                map[key] = value
                skipWs()
                if (pos < s.length && s[pos] == ',') { pos++; continue }
                if (pos < s.length && s[pos] == '}') { pos++; break }
                break
            }
            return map
        }

        fun readArray(): List<Any?> {
            val list = ArrayList<Any?>()
            pos++ // '['
            skipWs()
            if (pos < s.length && s[pos] == ']') { pos++; return list }
            while (pos < s.length) {
                list.add(readValue())
                skipWs()
                if (pos < s.length && s[pos] == ',') { pos++; continue }
                if (pos < s.length && s[pos] == ']') { pos++; break }
                break
            }
            return list
        }

        fun readString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < s.length) {
                val ch = s[pos++]
                if (ch == '"') break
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
                                sb.append(hex.toInt(16).toChar())
                                pos += 4
                            }
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(ch)
                }
            }
            return sb.toString()
        }

        fun readBoolean(): Boolean {
            return if (s.startsWith("true", pos)) {
                pos += 4; true
            } else {
                pos += 5; false
            }
        }

        fun readNumber(): Int {
            val start = pos
            if (pos < s.length && s[pos] == '-') pos++
            while (pos < s.length && s[pos].isDigit()) pos++
            return s.substring(start, pos).toIntOrNull() ?: 0
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun parseJsonObject(json: String): Map<String, Any?>? {
        val reader = JsonReader(json)
        return reader.readValue() as? Map<String, Any?>
    }
}
