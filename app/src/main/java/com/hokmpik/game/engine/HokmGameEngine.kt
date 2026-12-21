package com.hokmpik.game.engine

import com.hokmpik.game.model.*

class HokmGameEngine(
    private val shuffleDeck: (List<Card>) -> List<Card> = { it.shuffled() }
) {
    val state = MatchState()

    fun setupMatch(playerNames: List<String>, burnMode: JokerBurnMode = JokerBurnMode.MODE_3) {
        require(playerNames.size == 4) { "Exactly 4 players are required." }
        state.players.clear()
        playerNames.forEachIndexed { idx, name ->
            state.players.add(Player(index = idx, name = name))
        }
        state.jokerBurnMode = burnMode
        state.teamScores[0] = 0
        state.teamScores[1] = 0
        state.teamClearedMandatoryEight[0] = false
        state.teamClearedMandatoryEight[1] = false
        state.lastDealerTeam = 0
        state.winningTeam = null
        state.isInTieBreak = false
        startNewRound(roundNumber = 1)
    }

    fun startNewRound(roundNumber: Int = state.round.roundNumber + 1) {
        val dealerIndex = determineDealerIndex(roundNumber)
        val rulerIndex = (dealerIndex + 1) % 4
        state.lastDealerTeam = dealerIndex % 2

        state.round = RoundState(
            roundNumber = roundNumber,
            dealerIndex = dealerIndex,
            rulerIndex = rulerIndex,
            trumpSuit = Suit.SPADES,
            trumpBidLevel = 0,
            currentTurnPlayer = rulerIndex,
            trickNumber = 1
        )
        state.phase = GamePhase.DEALING
        dealCards()
    }

    private fun determineDealerIndex(roundNumber: Int): Int {
        if (roundNumber == 1) return 0
        val dealerTeam = when {
            state.teamScores[0] > state.teamScores[1] -> 0
            state.teamScores[1] > state.teamScores[0] -> 1
            else -> state.lastDealerTeam
        }
        return if (dealerTeam == 0) 0 else 1
    }

    private fun dealCards() {
        val deck = shuffleDeck(Card.createStandardDeck())
        state.players.forEach { it.hand.clear() }
        for (i in 0 until 52) {
            state.players[i % 4].hand.add(deck[i])
        }
        state.players.forEach { p ->
            p.hand.sortWith(compareBy<Card> { it.suit.ordinal }.thenBy { it.rank.value })
        }

        val ruler = state.players[state.round.rulerIndex]
        val rulerHasSpades = ruler.hand.any { it.suit == Suit.SPADES }
        if (!rulerHasSpades) {
            state.phase = GamePhase.CHECK_RULER_SPADES
            state.statusMessage = "حاکم هیچ پیکی ندارد؛ می‌تواند دور را باطل کند."
        } else {
            state.phase = GamePhase.BIDDING
            state.round.currentTurnPlayer = state.round.rulerIndex
            state.statusMessage = "مرحلهٔ خواندن دست (نوبت حاکم)"
        }
    }

    fun resolveRulerNoSpades(cancelRound: Boolean) {
        require(state.phase == GamePhase.CHECK_RULER_SPADES)
        if (cancelRound) {
            state.statusMessage = "حاکم دور را باطل کرد"
            dealCards()
        } else {
            state.phase = GamePhase.BIDDING
            state.round.currentTurnPlayer = state.round.rulerIndex
            state.statusMessage = "مرحلهٔ خواندن دست"
        }
    }

    fun isMandatoryEightRequired(teamId: Int): Boolean {
        return state.teamScores[teamId] >= 40 && !state.teamClearedMandatoryEight[teamId]
    }

    fun submitBid(playerIndex: Int, bid: Int): Boolean {
        if (state.phase != GamePhase.BIDDING) return false
        if (playerIndex != state.round.currentTurnPlayer) return false
        if (bid < 2 || bid > 13) return false
        if (bid == 13 && state.round.isLawrence) return false

        val teamId = playerIndex % 2
        val teammateIndex = (playerIndex + 2) % 4
        val teammateBid = state.round.playerBids[teammateIndex]

        if (isMandatoryEightRequired(teamId) && teammateBid != null) {
            if (teammateBid + bid < 8) return false
        }

        state.round.playerBids[playerIndex] = bid

        if (bid == 13 || bid == 10) {
            state.round.playerBids[teammateIndex] = 0
            state.round.teamBids[teamId] = bid
            if (bid > state.round.trumpBidLevel) {
                state.round.trumpBidLevel = bid
                state.round.bid10Or13Chooser = playerIndex
                if (bid == 13) {
                    state.round.isLawrence = true
                    state.round.lawrenceTeam = teamId
                    state.statusMessage = "لارنس اعلام شد"
                } else {
                    state.statusMessage = "مرحلهٔ خواندن دست"
                }
                state.phase = GamePhase.CHOOSE_TRUMP
                return true
            }
        }

        state.statusMessage = "مرحلهٔ خواندن دست"
        recalculateTeamBids()
        advanceBiddingTurn()
        return true
    }

    fun chooseTrump(playerIndex: Int, suit: Suit) {
        require(state.phase == GamePhase.CHOOSE_TRUMP)
        require(playerIndex == state.round.bid10Or13Chooser)
        require(suit != Suit.JOKER)
        state.round.trumpSuit = suit
        recalculateTeamBids()
        if (allPlayersAccountedForBidding()) {
            finishBiddingPhase()
        } else {
            state.phase = GamePhase.BIDDING
            advanceBiddingTurn()
        }
    }

    private fun recalculateTeamBids() {
        state.round.teamBids[0] = (state.round.playerBids[0] ?: 0) + (state.round.playerBids[2] ?: 0)
        state.round.teamBids[1] = (state.round.playerBids[1] ?: 0) + (state.round.playerBids[3] ?: 0)
    }

    private fun allPlayersAccountedForBidding(): Boolean = state.round.playerBids.size == 4

    private fun advanceBiddingTurn() {
        if (allPlayersAccountedForBidding()) {
            finishBiddingPhase()
            return
        }
        var next = (state.round.currentTurnPlayer + 1) % 4
        while (state.round.playerBids.containsKey(next)) {
            next = (next + 1) % 4
        }
        state.round.currentTurnPlayer = next
    }

    private fun finishBiddingPhase() {
        val combinedBids = state.round.teamBids[0] + state.round.teamBids[1]
        if (combinedBids <= 13 && !state.round.isLawrence) {
            state.phase = GamePhase.RULER_PLAY_DECISION
            state.round.currentTurnPlayer = state.round.rulerIndex
            state.statusMessage = "نوبت تصمیم حاکم است"
        } else {
            startPlayingTricks()
        }
    }

    fun resolveRulerPlayDecision(playRound: Boolean) {
        require(state.phase == GamePhase.RULER_PLAY_DECISION)
        if (!playRound) {
            state.teamScores[0] += state.round.teamBids[0]
            state.teamScores[1] += state.round.teamBids[1]
            if (state.round.teamBids[0] >= 8) state.teamClearedMandatoryEight[0] = true
            if (state.round.teamBids[1] >= 8) state.teamClearedMandatoryEight[1] = true
            state.statusMessage = "دور بدون بازی ثبت شد"
            checkMatchEndOrNextRound()
        } else {
            startPlayingTricks()
        }
    }

    private fun startPlayingTricks() {
        state.phase = GamePhase.PLAYING
        state.round.trickNumber = 1
        state.round.currentTrick.clear()
        state.round.currentTurnPlayer = state.round.rulerIndex
        state.statusMessage = "آغاز بازی دست اول"
    }

    fun isBwJokerBurned(trickNumber: Int = state.round.trickNumber): Boolean {
        return when (state.jokerBurnMode) {
            JokerBurnMode.MODE_1 -> trickNumber >= 12
            JokerBurnMode.MODE_2, JokerBurnMode.MODE_3 -> trickNumber == 13
        }
    }

    fun isColorJokerBurned(trickNumber: Int = state.round.trickNumber): Boolean {
        return trickNumber == 13
    }

    fun isColorJokerUnlocked(trickNumber: Int = state.round.trickNumber): Boolean {
        if (state.round.bwJokerPlayed) return true
        if (state.jokerBurnMode == JokerBurnMode.MODE_2 && trickNumber == 12) return true
        return false
    }

    fun effectiveSuit(card: Card, trickNumber: Int = state.round.trickNumber): Suit {
        if (card.isBwJoker && isBwJokerBurned(trickNumber)) return Suit.DIAMONDS
        if (card.isColorJoker && isColorJokerBurned(trickNumber)) return Suit.HEARTS
        return card.suit
    }

    fun isEffectiveActiveJoker(card: Card, trickNumber: Int = state.round.trickNumber): Boolean {
        if (card.isBwJoker && !isBwJokerBurned(trickNumber)) return true
        if (card.isColorJoker && !isColorJokerBurned(trickNumber)) return true
        return false
    }

    fun playCard(playerIndex: Int, card: Card): FoulType? {
        require(state.phase == GamePhase.PLAYING)
        require(playerIndex == state.round.currentTurnPlayer)
        val player = state.players[playerIndex]
        val removed = player.hand.remove(card)
        require(removed) { "Player does not hold card ${card.id}" }

        val trickNum = state.round.trickNumber
        val foul = detectFoul(player, card, trickNum)

        state.round.currentTrick.add(TrickCard(playerIndex, card))
        if (card.isBwJoker) {
            state.round.bwJokerPlayed = true
        }

        if (foul != null) {
            applyFoulPenalty(player.teamId, foul)
            return foul
        }

        if (state.round.currentTrick.size == 4) {
            resolveTrick()
        } else {
            state.round.currentTurnPlayer = (playerIndex + 1) % 4
        }
        return null
    }

    private fun detectFoul(player: Player, playedCard: Card, trickNum: Int): FoulType? {
        val isLeading = state.round.currentTrick.isEmpty()
        val activeJoker = isEffectiveActiveJoker(playedCard, trickNum)

        if (playedCard.isColorJoker && !isColorJokerBurned(trickNum) && !isColorJokerUnlocked(trickNum)) {
            return FoulType.COLOR_JOKER_ORDER_FOUL
        }

        if (isLeading && activeJoker) {
            return FoulType.JOKER_LEAD_FOUL
        }

        if (!isLeading && !activeJoker) {
            val ledCard = state.round.currentTrick.first().card
            val ledSuit = effectiveSuit(ledCard, trickNum)
            val playedSuit = effectiveSuit(playedCard, trickNum)
            if (playedSuit != ledSuit) {
                val stillHoldsLedSuit = player.hand.any { c ->
                    !isEffectiveActiveJoker(c, trickNum) && effectiveSuit(c, trickNum) == ledSuit
                }
                if (stillHoldsLedSuit) {
                    return FoulType.SUIT_FOUL
                }
            }
        }
        return null
    }

    private fun applyFoulPenalty(offendingTeam: Int, foul: FoulType) {
        val opposingTeam = 1 - offendingTeam
        state.round.lastFoul = foul
        state.round.foulOffendingTeam = offendingTeam

        val offendingPenalty = if (state.round.isLawrence && state.round.lawrenceTeam == offendingTeam) {
            26
        } else {
            state.round.teamBids[offendingTeam]
        }
        val opposingReward = state.round.teamBids[opposingTeam]

        state.teamScores[offendingTeam] -= offendingPenalty
        state.teamScores[opposingTeam] += opposingReward
        state.statusMessage = foul.persianMessage
        checkMatchEndOrNextRound()
    }

    private fun resolveTrick() {
        val trickNum = state.round.trickNumber
        val ledSuit = effectiveSuit(state.round.currentTrick.first().card, trickNum)
        val winnerTrickCard = state.round.currentTrick.maxWith(compareBy { tc ->
            cardPowerInTrick(tc.card, ledSuit, state.round.trumpSuit, trickNum)
        })

        val winnerIndex = winnerTrickCard.playerIndex
        val winningTeam = winnerIndex % 2
        state.round.teamTricksWon[winningTeam] += 1
        state.round.lastTrickWinner = winnerIndex

        if (state.round.trickNumber >= 13) {
            scoreCompletedRound()
        } else {
            state.round.trickNumber += 1
            state.round.currentTrick.clear()
            state.round.currentTurnPlayer = winnerIndex
        }
    }

    private fun cardPowerInTrick(card: Card, ledSuit: Suit, trumpSuit: Suit, trickNum: Int): Int {
        if (card.isColorJoker && !isColorJokerBurned(trickNum)) return 1000
        if (card.isBwJoker && !isBwJokerBurned(trickNum)) return 900

        val effSuit = effectiveSuit(card, trickNum)
        val effRankValue = if (card.isAnyJoker) 2 else card.rank.value

        return when (effSuit) {
            trumpSuit -> 500 + effRankValue
            ledSuit -> 100 + effRankValue
            else -> effRankValue
        }
    }

    private fun scoreCompletedRound() {
        state.phase = GamePhase.SCORING
        for (teamId in 0..1) {
            val bid = state.round.teamBids[teamId]
            val won = state.round.teamTricksWon[teamId]

            if (state.round.isLawrence && state.round.lawrenceTeam == teamId) {
                if (won == 13) {
                    state.teamScores[teamId] += 26
                    state.teamClearedMandatoryEight[teamId] = true
                } else {
                    state.teamScores[teamId] -= 26
                }
            } else {
                if (won < bid) {
                    state.teamScores[teamId] -= bid
                } else if (won == 13 && bid < 13) {
                    state.teamScores[teamId] += 13
                    state.teamClearedMandatoryEight[teamId] = true
                } else {
                    state.teamScores[teamId] += bid
                    if (bid >= 8) {
                        state.teamClearedMandatoryEight[teamId] = true
                    }
                }
            }
        }
        checkMatchEndOrNextRound()
    }

    fun forfeitByTeam(losingTeam: Int) {
        require(losingTeam == 0 || losingTeam == 1)
        state.phase = GamePhase.GAME_OVER
        state.winningTeam = 1 - losingTeam
        val teamLabel = if (losingTeam == 0) "الف" else "ب"
        state.statusMessage = "بازی توسط میزبان پایان یافت؛ تیم $teamLabel بازنده اعلام شد."
    }

    private fun checkMatchEndOrNextRound() {
        val t0 = state.teamScores[0]
        val t1 = state.teamScores[1]
        val diff = t0 - t1

        if (state.isInTieBreak) {
            when {
                diff >= MatchState.TIE_BREAK_MARGIN -> {
                    state.phase = GamePhase.GAME_OVER
                    state.winningTeam = 0
                    state.statusMessage = "پایان بازی! تیم برنده مشخص شد."
                }
                -diff >= MatchState.TIE_BREAK_MARGIN -> {
                    state.phase = GamePhase.GAME_OVER
                    state.winningTeam = 1
                    state.statusMessage = "پایان بازی! تیم برنده مشخص شد."
                }
                else -> {
                    state.phase = GamePhase.SCORING
                    state.statusMessage = "بازی در حالت شکست تساوی ادامه دارد (نیاز به اختلاف ۵ امتیاز)."
                }
            }
            return
        }

        if (t0 >= MatchState.TARGET_SCORE || t1 >= MatchState.TARGET_SCORE) {
            if (t0 == t1) {
                state.isInTieBreak = true
                state.phase = GamePhase.SCORING
                state.statusMessage = "تساوی در امتیاز ۵۴ یا بیشتر! بازی تا اختلاف ۵ امتیاز ادامه دارد."
            } else {
                state.phase = GamePhase.GAME_OVER
                state.winningTeam = if (t0 > t1) 0 else 1
                state.statusMessage = "پایان بازی! تیم برنده مشخص شد."
            }
        } else {
            state.phase = GamePhase.SCORING
        }
    }
}
