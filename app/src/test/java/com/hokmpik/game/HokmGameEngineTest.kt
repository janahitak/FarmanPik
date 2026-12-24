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
    fun cardFromIdRoundTripsAll52Cards() {
        val deck = Card.createStandardDeck()
        deck.forEach { card ->
            assertEquals(card, Card.fromId(card.id))
        }
        assertNull(Card.fromId("INVALID_CARD"))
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
    fun secondBid10OrDuplicateLawrenceCannotOverwriteExistingTrumpOrLawrence() {
        val engine = HokmGameEngine(shuffleDeck = { it })
        engine.setupMatch(listOf("P0", "P1", "P2", "P3"), JokerBurnMode.MODE_3)
        if (engine.state.phase == GamePhase.CHECK_RULER_SPADES) {
            engine.resolveRulerNoSpades(false)
        }
        assertTrue(engine.submitBid(1, 13))
        assertEquals(GamePhase.CHOOSE_TRUMP, engine.state.phase)
        engine.chooseTrump(1, Suit.HEARTS)
        assertEquals(Suit.HEARTS, engine.state.round.trumpSuit)
        assertTrue(engine.state.round.isLawrence)
        assertEquals(1, engine.state.round.lawrenceTeam)

        // Opposing team cannot declare a second Lawrence
        assertFalse(engine.submitBid(2, 13))
        // Opposing team bidding 10 must NOT overwrite Lawrence trump suit
        assertTrue(engine.submitBid(2, 10))
        assertEquals(Suit.HEARTS, engine.state.round.trumpSuit)
        assertEquals(1, engine.state.round.lawrenceTeam)
        assertEquals(GamePhase.PLAYING, engine.state.phase)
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

    @Test
    fun lobbyProtocolRoundTripsGameActionGameStateAndHostBeacon() {
        val actionJson = LobbyProtocol.encodeGameAction(LobbyMessage.GameAction("PLAY_CARD", 0, "SPADES_14"))
        val decodedAction = LobbyProtocol.decode(actionJson) as? LobbyMessage.GameAction
        assertNotNull(decodedAction)
        assertEquals("PLAY_CARD", decodedAction?.action)
        assertEquals("SPADES_14", decodedAction?.strArg)

        val snap = GameStateSnapshot(
            phase = GamePhase.PLAYING.name,
            roundNumber = 2,
            dealerIndex = 1,
            rulerIndex = 2,
            trumpSuit = Suit.HEARTS.name,
            currentTurnPlayer = 3,
            trickNumber = 5,
            teamScores = listOf(12, -4),
            teamBids = listOf(6, 7),
            teamTricksWon = listOf(2, 2),
            isLawrence = false,
            bid10Or13Chooser = -1,
            winningTeam = -1,
            lastTrickWinner = 1,
            lastFoul = "",
            lastPlayedBy = 2,
            lastPlayedCardId = "HEARTS_14",
            lastEventAudio = "",
            statusMessage = "آغاز بازی دست اول",
            myHand = listOf("SPADES_14", "JOKER_BW"),
            currentTrick = listOf(2 to "HEARTS_14")
        )
        val stateJson = LobbyProtocol.encodeGameState(snap)
        val decodedState = LobbyProtocol.decode(stateJson) as? LobbyMessage.GameState
        assertNotNull(decodedState)
        assertEquals(snap, decodedState?.snapshot)

        val beaconJson = LobbyProtocol.encodeHostBeacon("میزبان: علی", "👑", 8765, 2, 4)
        val beacon = LobbyProtocol.decodeHostBeacon(beaconJson)
        assertNotNull(beacon)
        assertEquals("میزبان: علی", beacon?.hostName)
        assertEquals("👑", beacon?.hostEmoji)
        assertEquals(8765, beacon?.tcpPort)
        assertEquals(2, beacon?.connectedCount)
    }

    @Test
    fun exactTieAt54PlusContinuesUntilFivePointLeadWins() {
        val engine = HokmGameEngine(shuffleDeck = { it })
        engine.setupMatch(listOf("P0", "P1", "P2", "P3"), JokerBurnMode.MODE_3)
        if (engine.state.phase == GamePhase.CHECK_RULER_SPADES) {
            engine.resolveRulerNoSpades(false)
        }
        // Simulate a team that already passed the 40-point threshold through a valid bid.
        engine.state.teamClearedMandatoryEight[0] = true
        engine.state.teamClearedMandatoryEight[1] = true
        engine.state.teamScores[0] = 52
        engine.state.teamScores[1] = 52
        assertTrue(engine.submitBid(1, 2))
        assertTrue(engine.submitBid(2, 2))
        assertTrue(engine.submitBid(3, 2))
        assertTrue(engine.submitBid(0, 2))
        assertEquals(GamePhase.RULER_PLAY_DECISION, engine.state.phase)
        engine.resolveRulerPlayDecision(playRound = false)
        // Tied at 56-56 -> MUST continue in tie-break mode
        assertEquals(56, engine.state.teamScores[0])
        assertEquals(56, engine.state.teamScores[1])
        assertTrue(engine.state.isInTieBreak)
        assertEquals(GamePhase.SCORING, engine.state.phase)
        assertNull(engine.state.winningTeam)

        // Lead of only 4 (60-56) must NOT end the match in tie-break
        engine.startNewRound()
        if (engine.state.phase == GamePhase.CHECK_RULER_SPADES) {
            engine.resolveRulerNoSpades(false)
        }
        engine.state.teamScores[0] = 58
        engine.state.teamScores[1] = 54
        assertTrue(engine.submitBid(1, 2))
        assertTrue(engine.submitBid(2, 2))
        assertTrue(engine.submitBid(3, 2))
        assertTrue(engine.submitBid(0, 2))
        engine.resolveRulerPlayDecision(playRound = false)
        assertEquals(GamePhase.SCORING, engine.state.phase)

        // Lead of 5 (63-58) MUST declare Team 0 winner
        engine.startNewRound()
        if (engine.state.phase == GamePhase.CHECK_RULER_SPADES) {
            engine.resolveRulerNoSpades(false)
        }
        engine.state.teamScores[0] = 59
        engine.state.teamScores[1] = 56
        assertTrue(engine.submitBid(1, 2))
        assertTrue(engine.submitBid(2, 4))
        assertTrue(engine.submitBid(3, 2))
        assertTrue(engine.submitBid(0, 4))
        engine.resolveRulerPlayDecision(playRound = false)
        assertEquals(GamePhase.GAME_OVER, engine.state.phase)
        assertEquals(0, engine.state.winningTeam)
    }

    @Test
    fun forfeitByTeamDeclaresOpposingTeamWinnerAndGameOver() {
        val engine = HokmGameEngine()
        engine.setupMatch(listOf("P0", "P1", "P2", "P3"), JokerBurnMode.MODE_3)
        engine.forfeitByTeam(losingTeam = 1)
        assertEquals(GamePhase.GAME_OVER, engine.state.phase)
        assertEquals(0, engine.state.winningTeam)
    }

    @Test
    fun lobbyProtocolRoundTripsSessionTokenAndDisconnectedSeats() {
        val hello = LobbyProtocol.encodeHello("علی", "🦁", "tok-123")
        val decodedHello = LobbyProtocol.decode(hello) as? LobbyMessage.Hello
        assertEquals("tok-123", decodedHello?.sessionToken)

        val seats = LobbyProtocol.defaultSeats()
        val start = LobbyProtocol.encodeStartMatch(2, 3, seats, "tok-abc")
        val decodedStart = LobbyProtocol.decode(start) as? LobbyMessage.StartMatch
        assertEquals("tok-abc", decodedStart?.sessionToken)
    }
}
