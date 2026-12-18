package com.hokmpik.game

import com.hokmpik.game.engine.HokmGameEngine
import com.hokmpik.game.model.*
import com.hokmpik.game.network.LobbyMessage
import com.hokmpik.game.network.LobbyProtocol
import org.junit.Assert.*
import org.junit.Test

class HokmGameEngineTest {

    @Test
    fun deckHasExactly52CardsWithTwoJokersAndNo2HeartsOr2Diamonds() {
        val deck = Card.createStandardDeck()
        assertEquals(52, deck.size)
        assertFalse(deck.any { it.suit == Suit.HEARTS && it.rank == Rank.TWO })
        assertFalse(deck.any { it.suit == Suit.DIAMONDS && it.rank == Rank.TWO })
        assertTrue(deck.any { it.isBwJoker })
        assertTrue(deck.any { it.isColorJoker })
    }

    @Test
    fun relativePlayerNumberingMapsCorrectly() {
        val state = MatchState()
        assertEquals(1, state.getRelativePlayerNumber(viewerIndex = 2, targetIndex = 2))
        assertEquals(2, state.getRelativePlayerNumber(viewerIndex = 2, targetIndex = 3))
        assertEquals(3, state.getRelativePlayerNumber(viewerIndex = 2, targetIndex = 0))
        assertEquals(4, state.getRelativePlayerNumber(viewerIndex = 2, targetIndex = 1))
    }

    @Test
    fun jokerBurnModesBehavePerSpec() {
        val engine1 = HokmGameEngine()
        engine1.state.jokerBurnMode = JokerBurnMode.MODE_1
        assertTrue(engine1.isBwJokerBurned(12))
        assertFalse(engine1.isColorJokerBurned(12))
        assertTrue(engine1.isColorJokerBurned(13))

        val engine2 = HokmGameEngine()
        engine2.state.jokerBurnMode = JokerBurnMode.MODE_2
        assertFalse(engine2.isBwJokerBurned(12))
        assertTrue(engine2.isColorJokerUnlocked(12))

        val engine3 = HokmGameEngine()
        engine3.state.jokerBurnMode = JokerBurnMode.MODE_3
        assertFalse(engine3.isBwJokerBurned(12))
        assertFalse(engine3.isColorJokerUnlocked(12))
        assertTrue(engine3.isBwJokerBurned(13))
        assertTrue(engine3.isColorJokerBurned(13))
    }

    @Test
    fun mandatoryEightOnlyTriggersAt40OrHigher() {
        val engine = HokmGameEngine()
        engine.state.teamScores[0] = 39
        assertFalse(engine.isMandatoryEightRequired(0))

        engine.state.teamScores[0] = 40
        assertTrue(engine.isMandatoryEightRequired(0))

        engine.state.teamClearedMandatoryEight[0] = true
        assertFalse(engine.isMandatoryEightRequired(0))
    }

    @Test
    fun colorJokerPlayedBeforeBwJokerTriggersAutomaticFoulPenalty() {
        val engine = HokmGameEngine(shuffleDeck = { it })
        engine.setupMatch(listOf("P0", "P1", "P2", "P3"), JokerBurnMode.MODE_3)
        if (engine.state.phase == GamePhase.CHECK_RULER_SPADES) {
            engine.resolveRulerNoSpades(false)
        }
        assertTrue(engine.submitBid(1, 4))
        assertTrue(engine.submitBid(2, 4))
        assertTrue(engine.submitBid(3, 4))
        assertTrue(engine.submitBid(0, 4))
        assertEquals(GamePhase.PLAYING, engine.state.phase)

        val colorJoker = Card(Suit.JOKER, Rank.JOKER_COLOR)
        engine.state.players[1].hand.add(colorJoker)
        val foul = engine.playCard(1, colorJoker)
        assertEquals(FoulType.COLOR_JOKER_ORDER_FOUL, foul)
        assertEquals(-8, engine.state.teamScores[1])
        assertEquals(8, engine.state.teamScores[0])
    }

    @Test
    fun playerProfileSanitizesEmptyAndLongNames() {
        assertEquals(PlayerProfile.DEFAULT_NAME, PlayerProfile.sanitizeName("   "))
        assertEquals(PlayerProfile.DEFAULT_NAME, PlayerProfile.sanitizeName(null))
        assertEquals(16, PlayerProfile.sanitizeName("12345678901234567890").length)
        assertEquals("🦁", PlayerProfile.sanitizeEmoji("invalid"))
        assertEquals("🦅", PlayerProfile.sanitizeEmoji("🦅"))
    }

    @Test
    fun lobbyProtocolHandlesSpecialCharsAndEmojisSafely() {
        val trickyName = "علی: \"۱,۲\""
        val helloJson = LobbyProtocol.encodeHello(trickyName, "🦊")
        val decodedHello = LobbyProtocol.decode(helloJson) as? LobbyMessage.Hello
        assertNotNull(decodedHello)
        assertEquals(PlayerProfile.sanitizeName(trickyName), decodedHello?.name)
        assertEquals("🦊", decodedHello?.emoji)

        val seats = listOf(
            LobbySeat(0, "میزبان: الف", "👑", true),
            LobbySeat(1, "سارا, ب", "🦅", true),
            LobbySeat(2, "رضا", "🐯", true),
            LobbySeat(3, "مینا", "🐬", false)
        )
        val startJson = LobbyProtocol.encodeStartMatch(yourSeat = 2, burnMode = 3, seats = seats)
        val decodedStart = LobbyProtocol.decode(startJson) as? LobbyMessage.StartMatch
        assertNotNull(decodedStart)
        assertEquals(2, decodedStart?.yourSeat)
        assertEquals(3, decodedStart?.burnMode)
        assertEquals(4, decodedStart?.seats?.size)
        assertEquals("میزبان: الف", decodedStart?.seats?.get(0)?.name)
        assertEquals("🦅", decodedStart?.seats?.get(1)?.emoji)
    }
}
