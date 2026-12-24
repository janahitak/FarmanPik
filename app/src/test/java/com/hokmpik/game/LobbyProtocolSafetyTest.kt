package com.hokmpik.game

import com.hokmpik.game.network.LobbyMessage
import com.hokmpik.game.network.LobbyProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LobbyProtocolSafetyTest {

    @Test(timeout = 1000)
    fun malformedJsonInputsReturnNullWithoutHanging() {
        val malformed = listOf(
            "{",
            "[",
            "{invalid}",
            """{"type":"HELLO","name":invalid}""",
            """{"type":"LOBBY_STATE","seats":[invalid]}""",
            """{"type":"HELLO","name":"unterminated""",
            """{"type":"HELLO","name":"\uZZZZ"}""",
            """{"type":"GAME_ACTION","intArg":-}""",
            """{"type":"HELLO","name":"ok"} trailing""",
            "just plain text"
        )
        malformed.forEach { raw ->
            assertNull("Expected null for malformed input: $raw", LobbyProtocol.decode(raw))
            assertNull("Expected null beacon for malformed input: $raw", LobbyProtocol.decodeHostBeacon(raw))
        }
    }

    @Test
    fun helloRoundTripPreservesSessionTokenAndPersian() {
        val encoded = LobbyProtocol.encodeHello("علی", "🦁", "tok-abc-123")
        val decoded = LobbyProtocol.decode(encoded)
        assertTrue(decoded is LobbyMessage.Hello)
        val hello = decoded as LobbyMessage.Hello
        assertEquals("علی", hello.name)
        assertEquals("🦁", hello.emoji)
        assertEquals("tok-abc-123", hello.sessionToken)
    }
}
