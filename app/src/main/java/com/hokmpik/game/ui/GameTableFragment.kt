package com.hokmpik.game.ui

import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import com.hokmpik.game.R
import com.hokmpik.game.databinding.FragmentGameTableBinding
import com.hokmpik.game.engine.HokmGameEngine
import com.hokmpik.game.model.*
import com.hokmpik.game.network.LobbyMessage
import com.hokmpik.game.network.LobbyProtocol

class GameTableFragment : Fragment(), VisionModeListener, VolumeUpActionHandler {

    companion object {
        private const val ARG_BURN_MODE = "arg_burn_mode"
        private const val ARG_LOCAL_SEAT = "arg_local_seat"
        private const val ARG_IS_HOST = "arg_is_host"
        private const val ARG_PLAYER_NAMES = "arg_player_names"
        private const val ARG_PLAYER_EMOJIS = "arg_player_emojis"

        private const val ACTION_RULER_NO_SPADES = "RULER_NO_SPADES"
        private const val ACTION_BID = "BID"
        private const val ACTION_CHOOSE_TRUMP = "CHOOSE_TRUMP"
        private const val ACTION_RULER_PLAY_DECISION = "RULER_PLAY_DECISION"
        private const val ACTION_PLAY_CARD = "PLAY_CARD"
        private const val ACTION_NEW_ROUND = "NEW_ROUND"
        private const val ACTION_PLAY_AGAIN = "PLAY_AGAIN"

        private const val AUTO_RECONNECT_DELAY_MS = 3000L

        fun newInstance(
            burnModeCode: Int,
            localSeatIndex: Int = 0,
            isHost: Boolean = (localSeatIndex == 0),
            playerNames: ArrayList<String> = arrayListOf("بازیکن ۱", "بازیکن ۲", "بازیکن ۳", "بازیکن ۴"),
            playerEmojis: ArrayList<String> = arrayListOf("🦁", "🦅", "🦊", "🐼")
        ) = GameTableFragment().apply {
            arguments = Bundle().apply {
                putInt(ARG_BURN_MODE, burnModeCode)
                putInt(ARG_LOCAL_SEAT, localSeatIndex)
                putBoolean(ARG_IS_HOST, isHost)
                putStringArrayList(ARG_PLAYER_NAMES, playerNames)
                putStringArrayList(ARG_PLAYER_EMOJIS, playerEmojis)
            }
        }
    }

    private var _binding: FragmentGameTableBinding? = null
    private val binding get() = _binding!!

    private val engine = HokmGameEngine()
    private lateinit var cardAdapter: CardAdapter
    private var selectedCard: Card? = null
    private var localViewerIndex: Int = 0
    private var isHost: Boolean = true
    private var playerNames: List<String> = listOf("بازیکن ۱", "بازیکن ۲", "بازیکن ۳", "بازیکن ۴")
    private var playerEmojis: List<String> = listOf("🦁", "🦅", "🦊", "🐼")
    private var lastAnnouncedPhase: GamePhase? = null
    private var lastAnnouncedTurnKey: String? = null
    private val disconnectedSeats: LinkedHashSet<Int> = linkedSetOf()

    private var isLocalGuestDisconnected: Boolean = false
    private val reconnectHandler = Handler(Looper.getMainLooper())
    private var autoReconnectRunnable: Runnable? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentGameTableBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val activity = requireActivity() as MainActivity
        val modeCode = arguments?.getInt(ARG_BURN_MODE, 3) ?: 3
        val burnMode = JokerBurnMode.values().firstOrNull { it.code == modeCode } ?: JokerBurnMode.MODE_3

        localViewerIndex = (arguments?.getInt(ARG_LOCAL_SEAT, 0) ?: 0).coerceIn(0, 3)
        isHost = arguments?.getBoolean(ARG_IS_HOST, localViewerIndex == 0) ?: (localViewerIndex == 0)

        val argNames = arguments?.getStringArrayList(ARG_PLAYER_NAMES)
        val argEmojis = arguments?.getStringArrayList(ARG_PLAYER_EMOJIS)
        if (argNames != null && argNames.size == 4) {
            playerNames = argNames
        }
        if (argEmojis != null && argEmojis.size == 4) {
            playerEmojis = argEmojis
        }

        cardAdapter = CardAdapter { card -> onCardTapped(card) }
        binding.rvHand.layoutManager = LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.rvHand.adapter = cardAdapter

        activity.visionManager.bindAccessibleButton(
            binding.btnSendCard,
            activity.audioManager,
            "btn_send.mp3"
        ) {
            sendSelectedCardIfReady()
        }

        if (isHost) {
            setupMatchWithProfiles(burnMode)
            attachHostNetwork(activity)
            broadcastCurrentState(activity)
        } else {
            initGuestPlayerShell(burnMode)
            attachGuestNetwork(activity)
        }

        renderGameState()
        onVisionModeChanged(activity.visionManager.isVisionMode)
    }

    private fun setupMatchWithProfiles(burnMode: JokerBurnMode) {
        engine.setupMatch(playerNames = playerNames, burnMode = burnMode)
        engine.state.players.forEachIndexed { idx, p ->
            p.emoji = playerEmojis.getOrElse(idx) { PlayerProfile.DEFAULT_EMOJI }
        }
    }

    private fun initGuestPlayerShell(burnMode: JokerBurnMode) {
        engine.state.jokerBurnMode = burnMode
        engine.state.players.clear()
        playerNames.forEachIndexed { idx, name ->
            engine.state.players.add(
                Player(
                    index = idx,
                    name = name,
                    emoji = playerEmojis.getOrElse(idx) { PlayerProfile.DEFAULT_EMOJI }
                )
            )
        }
        engine.state.statusMessage = "در حال همگام‌سازی میز با میزبان..."
    }

    private fun attachHostNetwork(activity: MainActivity) {
        val server = activity.activeServer ?: return
        server.onGameActionReceived = { seatIndex, action ->
            if (_binding != null && isAdded) {
                handleAuthoritativeAction(activity, seatIndex, action)
            }
        }
        server.onPlayerDisconnected = { seatIndex ->
            if (_binding != null && isAdded && engine.state.phase != GamePhase.GAME_OVER) {
                disconnectedSeats.add(seatIndex)
                val msg = "بازیکن ${formatPlayerDisplay(seatIndex)} قطع شد. منتظر اتصال مجدد یا پایان بازی..."
                engine.state.statusMessage = msg
                binding.tvStatusBanner.announceForAccessibility(msg)
                broadcastCurrentState(activity)
                renderGameState()
            }
        }
        server.onPlayerReconnected = { seatIndex ->
            if (_binding != null && isAdded) {
                disconnectedSeats.remove(seatIndex)
                val msg = if (disconnectedSeats.isEmpty()) {
                    "بازیکن ${formatPlayerDisplay(seatIndex)} دوباره متصل شد. بازی ادامه می‌یابد."
                } else {
                    val nextSeat = disconnectedSeats.first()
                    "بازیکن ${formatPlayerDisplay(seatIndex)} متصل شد. هنوز منتظر ${formatPlayerDisplay(nextSeat)} هستیم."
                }
                engine.state.statusMessage = msg
                binding.tvStatusBanner.announceForAccessibility(msg)
                broadcastCurrentState(activity)
                renderGameState()
            }
        }
    }

    private fun attachGuestNetwork(activity: MainActivity) {
        val client = activity.activeClient
        if (client == null) {
            isLocalGuestDisconnected = true
            engine.state.statusMessage = "اتصال با میزبان برقرار نیست."
            return
        }
        client.onConnected = {
            if (_binding != null && isAdded) {
                isLocalGuestDisconnected = false
                cancelAutoReconnect()
                engine.state.statusMessage = "اتصال با میزبان برقرار شد؛ در حال همگام‌سازی..."
                binding.tvStatusBanner.announceForAccessibility(engine.state.statusMessage)
                renderGameState()
            }
        }
        client.onMessageReceived = { msg ->
            if (_binding != null && isAdded && msg is LobbyMessage.GameState) {
                isLocalGuestDisconnected = false
                cancelAutoReconnect()
                applyRemoteGameState(activity, msg.snapshot)
            }
        }
        client.onError = { err ->
            if (_binding != null && isAdded) {
                isLocalGuestDisconnected = true
                val msg = "اتصال با میزبان قطع شد ($err). تلاش مجدد خودکار تا ۳ ثانیه دیگر..."
                engine.state.statusMessage = msg
                binding.tvStatusBanner.announceForAccessibility(msg)
                scheduleAutoReconnect(activity)
                renderGameState()
            }
        }
        client.lastGameState?.let { buffered ->
            applyRemoteGameState(activity, buffered.snapshot)
        }
    }

    private fun scheduleAutoReconnect(activity: MainActivity) {
        cancelAutoReconnect()
        val runnable = Runnable {
            if (_binding != null && isAdded && isLocalGuestDisconnected) {
                attemptGuestReconnect(activity)
            }
        }
        autoReconnectRunnable = runnable
        reconnectHandler.postDelayed(runnable, AUTO_RECONNECT_DELAY_MS)
    }

    private fun cancelAutoReconnect() {
        autoReconnectRunnable?.let { reconnectHandler.removeCallbacks(it) }
        autoReconnectRunnable = null
    }

    private fun attemptGuestReconnect(activity: MainActivity) {
        cancelAutoReconnect()
        val client = activity.activeClient ?: return
        engine.state.statusMessage = "در حال اتصال مجدد به میزبان..."
        renderGameState()
        val started = client.reconnect()
        if (!started) {
            engine.state.statusMessage = "نشانی میزبان در دسترس نیست؛ لطفاً به لابی برگردید."
            renderGameState()
        }
    }

    private fun handleAuthoritativeAction(
        activity: MainActivity,
        actorSeat: Int,
        action: LobbyMessage.GameAction
    ) {
        val state = engine.state
        if (disconnectedSeats.isNotEmpty() && state.phase != GamePhase.GAME_OVER) {
            return
        }
        var lastPlayedBy = -1
        var lastPlayedCardId = ""
        var lastEventAudio = ""
        var stateChanged = false

        when (action.action) {
            ACTION_RULER_NO_SPADES -> {
                if (state.phase == GamePhase.CHECK_RULER_SPADES && actorSeat == state.round.rulerIndex) {
                    val cancel = action.intArg == 1
                    engine.resolveRulerNoSpades(cancelRound = cancel)
                    if (cancel) lastEventAudio = "evt_round_cancelled.mp3"
                    stateChanged = true
                }
            }
            ACTION_BID -> {
                if (state.phase == GamePhase.BIDDING && actorSeat == state.round.currentTurnPlayer) {
                    val ok = engine.submitBid(actorSeat, action.intArg)
                    if (ok) {
                        if (action.intArg == 13) lastEventAudio = "evt_lawrence.mp3"
                        stateChanged = true
                    } else {
                        state.statusMessage = if (action.intArg == 13 && state.round.isLawrence) {
                            "لارنس قبلاً در این دور اعلام شده است."
                        } else {
                            "امتیاز تیم ۴۰ به بالاست؛ جمع خوانده تیم باید حداقل ۸ باشد!"
                        }
                        if (actorSeat == localViewerIndex) {
                            binding.tvStatusBanner.announceForAccessibility(state.statusMessage)
                        }
                        stateChanged = true
                    }
                }
            }
            ACTION_CHOOSE_TRUMP -> {
                if (state.phase == GamePhase.CHOOSE_TRUMP && actorSeat == state.round.bid10Or13Chooser) {
                    val suit = Suit.values().firstOrNull { it.name == action.strArg && it != Suit.JOKER }
                    if (suit != null) {
                        engine.chooseTrump(actorSeat, suit)
                        lastEventAudio = "trump_${suit.audioKey}.mp3"
                        stateChanged = true
                    }
                }
            }
            ACTION_RULER_PLAY_DECISION -> {
                if (state.phase == GamePhase.RULER_PLAY_DECISION && actorSeat == state.round.rulerIndex) {
                    val playRound = action.intArg == 1
                    engine.resolveRulerPlayDecision(playRound = playRound)
                    if (!playRound) lastEventAudio = "evt_round_skipped.mp3"
                    stateChanged = true
                }
            }
            ACTION_PLAY_CARD -> {
                if (state.phase == GamePhase.PLAYING && actorSeat == state.round.currentTurnPlayer) {
                    val card = engine.state.players[actorSeat].hand.firstOrNull { it.id == action.strArg }
                    if (card != null) {
                        val foul = engine.playCard(actorSeat, card)
                        if (actorSeat == localViewerIndex) {
                            selectedCard = null
                        }
                        lastPlayedBy = actorSeat
                        lastPlayedCardId = card.id
                        if (foul != null) {
                            lastEventAudio = foul.audioFileName
                            binding.root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        }
                        stateChanged = true
                    }
                }
            }
            ACTION_NEW_ROUND -> {
                if (state.phase == GamePhase.SCORING && actorSeat == 0) {
                    engine.startNewRound()
                    lastEventAudio = "act_new_round.mp3"
                    stateChanged = true
                }
            }
            ACTION_PLAY_AGAIN -> {
                if (state.phase == GamePhase.GAME_OVER && actorSeat == 0) {
                    setupMatchWithProfiles(engine.state.jokerBurnMode)
                    lastEventAudio = "act_new_round.mp3"
                    stateChanged = true
                }
            }
        }

        if (stateChanged) {
            announceTransitionAudio(
                activity = activity,
                lastPlayedBy = lastPlayedBy,
                lastPlayedCardId = lastPlayedCardId,
                lastEventAudio = lastEventAudio
            )
            broadcastCurrentState(
                activity = activity,
                lastPlayedBy = lastPlayedBy,
                lastPlayedCardId = lastPlayedCardId,
                lastEventAudio = lastEventAudio
            )
            renderGameState()
        }
    }

    private fun broadcastCurrentState(
        activity: MainActivity,
        lastPlayedBy: Int = -1,
        lastPlayedCardId: String = "",
        lastEventAudio: String = ""
    ) {
        val server = activity.activeServer ?: return
        val state = engine.state
        val round = state.round
        val trickPairs = round.currentTrick.map { it.playerIndex to it.card.id }
        val scores = listOf(state.teamScores[0], state.teamScores[1])
        val bids = listOf(round.teamBids[0], round.teamBids[1])
        val tricks = listOf(round.teamTricksWon[0], round.teamTricksWon[1])

        server.broadcastGameState { seat ->
            val seatHandIds = state.players.getOrNull(seat)?.hand?.map { it.id } ?: emptyList()
            val snapshot = GameStateSnapshot(
                phase = state.phase.name,
                roundNumber = round.roundNumber,
                dealerIndex = round.dealerIndex,
                rulerIndex = round.rulerIndex,
                trumpSuit = round.trumpSuit.name,
                currentTurnPlayer = round.currentTurnPlayer,
                trickNumber = round.trickNumber,
                teamScores = scores,
                teamBids = bids,
                teamTricksWon = tricks,
                isLawrence = round.isLawrence,
                bid10Or13Chooser = round.bid10Or13Chooser ?: -1,
                winningTeam = state.winningTeam ?: -1,
                lastTrickWinner = round.lastTrickWinner ?: -1,
                lastFoul = round.lastFoul?.name.orEmpty(),
                lastPlayedBy = lastPlayedBy,
                lastPlayedCardId = lastPlayedCardId,
                lastEventAudio = lastEventAudio,
                statusMessage = state.statusMessage,
                myHand = seatHandIds,
                currentTrick = trickPairs,
                disconnectedSeats = disconnectedSeats.toList()
            )
            LobbyProtocol.encodeGameState(snapshot)
        }
    }

    private fun applyRemoteGameState(activity: MainActivity, snapshot: GameStateSnapshot) {
        val state = engine.state
        state.phase = GamePhase.values().firstOrNull { it.name == snapshot.phase } ?: GamePhase.LOBBY
        state.teamScores[0] = snapshot.teamScores.getOrElse(0) { 0 }
        state.teamScores[1] = snapshot.teamScores.getOrElse(1) { 0 }
        state.winningTeam = if (snapshot.winningTeam in 0..1) snapshot.winningTeam else null
        state.statusMessage = snapshot.statusMessage

        val trump = Suit.values().firstOrNull { it.name == snapshot.trumpSuit } ?: Suit.SPADES
        val foul = FoulType.values().firstOrNull { it.name == snapshot.lastFoul }
        val trickCards = snapshot.currentTrick.mapNotNull { (pIdx, cId) ->
            Card.fromId(cId)?.let { TrickCard(pIdx, it) }
        }.toMutableList()

        state.round = RoundState(
            roundNumber = snapshot.roundNumber,
            dealerIndex = snapshot.dealerIndex,
            rulerIndex = snapshot.rulerIndex,
            trumpSuit = trump,
            teamBids = intArrayOf(
                snapshot.teamBids.getOrElse(0) { 0 },
                snapshot.teamBids.getOrElse(1) { 0 }
            ),
            teamTricksWon = intArrayOf(
                snapshot.teamTricksWon.getOrElse(0) { 0 },
                snapshot.teamTricksWon.getOrElse(1) { 0 }
            ),
            isLawrence = snapshot.isLawrence,
            bid10Or13Chooser = if (snapshot.bid10Or13Chooser in 0..3) snapshot.bid10Or13Chooser else null,
            currentTurnPlayer = snapshot.currentTurnPlayer,
            trickNumber = snapshot.trickNumber,
            currentTrick = trickCards,
            lastFoul = foul,
            lastTrickWinner = if (snapshot.lastTrickWinner in 0..3) snapshot.lastTrickWinner else null
        )

        disconnectedSeats.clear()
        disconnectedSeats.addAll(snapshot.disconnectedSeats.filter { it in 1..3 })

        val myPlayer = state.players.getOrNull(localViewerIndex)
        if (myPlayer != null) {
            myPlayer.hand.clear()
            snapshot.myHand.mapNotNull { Card.fromId(it) }.forEach { myPlayer.hand.add(it) }
            if (selectedCard != null && myPlayer.hand.none { it.id == selectedCard?.id }) {
                selectedCard = null
            }
        }

        if (snapshot.lastEventAudio.startsWith("foul_")) {
            binding.root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        }

        announceTransitionAudio(
            activity = activity,
            lastPlayedBy = snapshot.lastPlayedBy,
            lastPlayedCardId = snapshot.lastPlayedCardId,
            lastEventAudio = snapshot.lastEventAudio
        )
        renderGameState()
    }

    private fun announceTransitionAudio(
        activity: MainActivity,
        lastPlayedBy: Int,
        lastPlayedCardId: String,
        lastEventAudio: String
    ) {
        if (!activity.visionManager.isVisionMode) return

        val clips = mutableListOf<String>()
        if (lastPlayedBy in 0..3 && lastPlayedCardId.isNotEmpty()) {
            val playedCard = Card.fromId(lastPlayedCardId)
            if (lastEventAudio.startsWith("foul_")) {
                clips.add(lastEventAudio)
            } else if (playedCard != null) {
                clips.add(relativePlayerAudioFile(lastPlayedBy))
                clips.add(playedCard.audioFileName)
                clips.add("act_played.mp3")
                val winner = engine.state.round.lastTrickWinner
                val trickCompleted = engine.state.round.currentTrick.isEmpty() ||
                    engine.state.phase == GamePhase.SCORING ||
                    engine.state.phase == GamePhase.GAME_OVER
                if (winner != null && trickCompleted) {
                    clips.add(
                        if (winner % 2 == localViewerIndex % 2) "act_win_my_team.mp3" else "act_win_opp_team.mp3"
                    )
                }
            }
        } else if (lastEventAudio.isNotEmpty()) {
            clips.add(lastEventAudio)
        }

        if (clips.isNotEmpty()) {
            activity.audioManager.playSequence(*clips.toTypedArray())
        }
    }

    private fun dispatchLocalAction(activity: MainActivity, action: LobbyMessage.GameAction) {
        if (isHost) {
            handleAuthoritativeAction(activity, localViewerIndex, action)
        } else {
            activity.activeClient?.sendGameAction(action)
        }
    }

    private fun formatPlayerDisplay(targetIndex: Int): String {
        val rel = engine.state.getRelativePlayerPersian(localViewerIndex, targetIndex)
        val p = engine.state.players.getOrNull(targetIndex)
        return if (p != null) "$rel (${p.displayLabel})" else rel
    }

    private fun relativePlayerAudioFile(targetIndex: Int): String {
        val relNum = engine.state.getRelativePlayerNumber(localViewerIndex, targetIndex)
        return "p$relNum.mp3"
    }

    private fun onCardTapped(card: Card) {
        val activity = requireActivity() as MainActivity
        if (activity.visionManager.isVisionMode) {
            selectedCard = card
            activity.audioManager.speakImmediate(card.audioFileName)
            renderHand()
        } else {
            if (selectedCard?.id == card.id) {
                sendSelectedCardIfReady()
            } else {
                selectedCard = card
                renderHand()
            }
        }
    }

    override fun onVolumeUpPressed(): Boolean {
        val state = engine.state
        if (!isLocalGuestDisconnected &&
            disconnectedSeats.isEmpty() &&
            state.phase == GamePhase.PLAYING &&
            state.round.currentTurnPlayer == localViewerIndex &&
            selectedCard != null
        ) {
            binding.root.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            sendSelectedCardIfReady()
            return true
        }
        return false
    }

    private fun sendSelectedCardIfReady() {
        val activity = requireActivity() as MainActivity
        val card = selectedCard ?: return
        val state = engine.state
        if (isLocalGuestDisconnected || disconnectedSeats.isNotEmpty()) return
        if (state.phase != GamePhase.PLAYING) return
        if (state.round.currentTurnPlayer != localViewerIndex) return

        dispatchLocalAction(activity, LobbyMessage.GameAction(ACTION_PLAY_CARD, strArg = card.id))
    }

    private fun renderGameState() {
        if (_binding == null || !isAdded) return
        val activity = requireActivity() as MainActivity
        val state = engine.state
        val round = state.round
        val myTeam = localViewerIndex % 2
        val oppTeam = 1 - myTeam

        binding.tvScoreBoard.text =
            "امتیاز تیم تو (۱ و ۳): ${state.teamScores[myTeam]}  |  تیم رقیب (۲ و ۴): ${state.teamScores[oppTeam]}  (هدف: ${MatchState.TARGET_SCORE})"
        binding.tvRoundInfo.text =
            "دور ${round.roundNumber} | حکم: ${round.trumpSuit.persianName} | دست: ${round.trickNumber} از ۱۳ | خوانده: ${round.teamBids[myTeam]} به ${round.teamBids[oppTeam]}"
        binding.tvStatusBanner.text = state.statusMessage
        binding.tvHandLabel.text = "ورق‌های تو — ${formatPlayerDisplay(localViewerIndex)}:"

        if (round.currentTrick.isEmpty()) {
            binding.tvCenterTrick.text = "میز خالی است"
        } else {
            val lines = round.currentTrick.joinToString("\n") { tc ->
                "${formatPlayerDisplay(tc.playerIndex)}: ${tc.card.persianName}"
            }
            binding.tvCenterTrick.text = lines
        }

        if (activity.visionManager.isVisionMode) {
            if (lastAnnouncedPhase != state.phase) {
                if (state.phase == GamePhase.RULER_PLAY_DECISION) {
                    activity.audioManager.playSequence("evt_ruler_decision.mp3")
                }
                lastAnnouncedPhase = state.phase
            }
            if (state.phase == GamePhase.PLAYING && round.currentTurnPlayer == localViewerIndex) {
                val turnKey = "${round.roundNumber}_${round.trickNumber}_${round.currentTurnPlayer}"
                if (lastAnnouncedTurnKey != turnKey) {
                    activity.audioManager.playSequence("act_your_turn.mp3")
                    lastAnnouncedTurnKey = turnKey
                }
            } else {
                lastAnnouncedTurnKey = null
            }
        }

        renderPhaseActions()
        renderHand()
    }

    private fun renderPhaseActions() {
        val activity = requireActivity() as MainActivity
        val panel = binding.phaseActionPanel
        panel.removeAllViews()

        // Guest lost connection to Host: provide immediate manual reconnect alongside auto-retry
        if (!isHost && isLocalGuestDisconnected) {
            panel.visibility = View.VISIBLE
            addActionButtonWithAnnouncement(panel, "تلاش مجدد اتصال به میزبان") {
                attemptGuestReconnect(activity)
            }
            return
        }

        if (disconnectedSeats.isNotEmpty() && engine.state.phase != GamePhase.GAME_OVER) {
            val missingSeat = disconnectedSeats.first()
            binding.tvStatusBanner.text = "بازیکن ${formatPlayerDisplay(missingSeat)} قطع شده است؛ بازی متوقف است."
            if (isHost) {
                panel.visibility = View.VISIBLE
                addActionButton(panel, "پایان بازی", "btn_cancel_round.mp3") {
                    val losingTeam = missingSeat % 2
                    engine.forfeitByTeam(losingTeam)
                    disconnectedSeats.clear()
                    broadcastCurrentState(activity)
                    renderGameState()
                }
            } else {
                panel.visibility = View.GONE
            }
            return
        }

        when (engine.state.phase) {
            GamePhase.CHECK_RULER_SPADES -> {
                if (engine.state.round.rulerIndex == localViewerIndex) {
                    panel.visibility = View.VISIBLE
                    addActionButton(panel, getString(R.string.btn_cancel_round), "btn_cancel_round.mp3") {
                        dispatchLocalAction(activity, LobbyMessage.GameAction(ACTION_RULER_NO_SPADES, intArg = 1))
                    }
                    addActionButton(panel, "ادامهٔ دور", "btn_play_yes.mp3") {
                        dispatchLocalAction(activity, LobbyMessage.GameAction(ACTION_RULER_NO_SPADES, intArg = 0))
                    }
                } else {
                    panel.visibility = View.GONE
                }
            }
            GamePhase.BIDDING -> {
                val currentBidder = engine.state.round.currentTurnPlayer
                val currentStatus = engine.state.statusMessage
                val isBidWarning = currentStatus.contains("حداقل ۸") || currentStatus.contains("قبلاً")
                binding.tvStatusBanner.text = if (isBidWarning) {
                    "نوبت خواندن دست: ${formatPlayerDisplay(currentBidder)}\n$currentStatus"
                } else {
                    "نوبت خواندن دست: ${formatPlayerDisplay(currentBidder)}"
                }
                if (currentBidder == localViewerIndex) {
                    panel.visibility = View.VISIBLE
                    val density = resources.displayMetrics.density
                    val minHeightPx = (48 * density).toInt()
                    val marginPx = (4 * density).toInt()
                    val isVision = activity.visionManager.isVisionMode
                    val rows = listOf((2..5).toList(), (6..9).toList(), (10..13).toList())
                    rows.forEach { bidRow ->
                        val row = LinearLayout(requireContext()).apply {
                            orientation = LinearLayout.HORIZONTAL
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply {
                                bottomMargin = marginPx
                            }
                        }
                        bidRow.forEach { bidVal ->
                            val btn = Button(requireContext()).apply {
                                text = bidVal.toString()
                                contentDescription = "خواندن $bidVal دست"
                                textSize = if (isVision) 18f else 15f
                                minimumHeight = minHeightPx
                                if (isVision) {
                                    backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.vision_btn_bg))
                                    setTextColor(ContextCompat.getColor(context, R.color.vision_btn_fg))
                                }
                                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                    marginStart = marginPx
                                    marginEnd = marginPx
                                }
                            }
                            activity.visionManager.bindAccessibleButton(btn, activity.audioManager, "num_$bidVal.mp3") {
                                if (!isHost && bidVal == 13 && engine.state.round.isLawrence) {
                                    val msg = "لارنس قبلاً در این دور اعلام شده است."
                                    binding.tvStatusBanner.text = msg
                                    binding.tvStatusBanner.announceForAccessibility(msg)
                                    return@bindAccessibleButton
                                }
                                dispatchLocalAction(activity, LobbyMessage.GameAction(ACTION_BID, intArg = bidVal))
                            }
                            row.addView(btn)
                        }
                        panel.addView(row)
                    }
                } else {
                    panel.visibility = View.GONE
                }
            }
            GamePhase.CHOOSE_TRUMP -> {
                val chooser = engine.state.round.bid10Or13Chooser ?: -1
                if (chooser == localViewerIndex) {
                    panel.visibility = View.VISIBLE
                    listOf(Suit.SPADES, Suit.HEARTS, Suit.DIAMONDS, Suit.CLUBS).forEach { suit ->
                        addActionButton(panel, "حکم ${suit.persianName}", "trump_${suit.audioKey}.mp3") {
                            dispatchLocalAction(activity, LobbyMessage.GameAction(ACTION_CHOOSE_TRUMP, strArg = suit.name))
                        }
                    }
                } else {
                    panel.visibility = View.GONE
                    binding.tvStatusBanner.text = "در انتظار انتخاب حکم توسط ${formatPlayerDisplay(chooser.coerceIn(0, 3))}"
                }
            }
            GamePhase.RULER_PLAY_DECISION -> {
                if (engine.state.round.rulerIndex == localViewerIndex) {
                    panel.visibility = View.VISIBLE
                    addActionButton(panel, getString(R.string.btn_play_yes), "btn_play_yes.mp3") {
                        dispatchLocalAction(activity, LobbyMessage.GameAction(ACTION_RULER_PLAY_DECISION, intArg = 1))
                    }
                    addActionButton(panel, getString(R.string.btn_play_no), "btn_play_no.mp3") {
                        dispatchLocalAction(activity, LobbyMessage.GameAction(ACTION_RULER_PLAY_DECISION, intArg = 0))
                    }
                } else {
                    panel.visibility = View.GONE
                }
            }
            GamePhase.SCORING -> {
                if (isHost) {
                    panel.visibility = View.VISIBLE
                    addActionButton(panel, "شروع دور تازه", "act_new_round.mp3") {
                        dispatchLocalAction(activity, LobbyMessage.GameAction(ACTION_NEW_ROUND))
                    }
                } else {
                    panel.visibility = View.GONE
                }
            }
            GamePhase.GAME_OVER -> {
                if (isHost) {
                    panel.visibility = View.VISIBLE
                    addActionButton(panel, getString(R.string.btn_play_again), "btn_start.mp3") {
                        dispatchLocalAction(activity, LobbyMessage.GameAction(ACTION_PLAY_AGAIN))
                    }
                } else {
                    panel.visibility = View.GONE
                }
            }
            else -> {
                panel.visibility = View.GONE
            }
        }
    }

    private fun createStyledActionButton(label: String): Button {
        val activity = requireActivity() as MainActivity
        val isVision = activity.visionManager.isVisionMode
        val density = resources.displayMetrics.density
        val minHeightPx = (48 * density).toInt()
        val marginBottomPx = (8 * density).toInt()
        return Button(requireContext()).apply {
            text = label
            contentDescription = label
            textSize = if (isVision) 17f else 15f
            minimumHeight = minHeightPx
            if (isVision) {
                backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.vision_btn_bg))
                setTextColor(ContextCompat.getColor(context, R.color.vision_btn_fg))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = marginBottomPx
            }
        }
    }

    private fun addActionButton(parent: LinearLayout, label: String, audioFile: String, onClick: () -> Unit) {
        val activity = requireActivity() as MainActivity
        val btn = createStyledActionButton(label)
        activity.visionManager.bindAccessibleButton(btn, activity.audioManager, audioFile, onClick)
        parent.addView(btn)
    }

    private fun addActionButtonWithAnnouncement(parent: LinearLayout, label: String, onClick: () -> Unit) {
        val activity = requireActivity() as MainActivity
        val btn = createStyledActionButton(label)
        activity.visionManager.bindAccessibleButtonWithAnnouncement(btn, label, onClick)
        parent.addView(btn)
    }

    private fun renderHand() {
        val activity = requireActivity() as MainActivity
        val player = engine.state.players.getOrNull(localViewerIndex) ?: return
        cardAdapter.submitData(player.hand.toList(), selectedCard?.id, activity.visionManager.isVisionMode)
    }

    override fun onVisionModeChanged(isVisionMode: Boolean) {
        if (_binding == null || !isAdded) return
        val ctx = requireContext()
        val textColor = ContextCompat.getColor(
            ctx,
            if (isVisionMode) R.color.vision_text else R.color.normal_text
        )
        binding.tvScoreBoard.setTextColor(textColor)
        binding.tvRoundInfo.setTextColor(textColor)
        binding.tvStatusBanner.setTextColor(textColor)
        binding.tvCenterTrick.setTextColor(textColor)
        binding.tvHandLabel.setTextColor(textColor)
        binding.btnSendCard.visibility = View.VISIBLE
        if (isVisionMode) {
            binding.btnSendCard.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.vision_btn_bg))
            binding.btnSendCard.setTextColor(ContextCompat.getColor(ctx, R.color.vision_btn_fg))
        } else {
            binding.btnSendCard.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.accent_primary))
            binding.btnSendCard.setTextColor(ContextCompat.getColor(ctx, R.color.vision_btn_fg))
        }
        renderPhaseActions()
        renderHand()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        cancelAutoReconnect()
        reconnectHandler.removeCallbacksAndMessages(null)
        (activity as? MainActivity)?.let { act ->
            act.activeServer?.onGameActionReceived = null
            act.activeServer?.onPlayerDisconnected = null
            act.activeServer?.onPlayerReconnected = null
            act.activeClient?.detachListeners()
        }
        _binding = null
    }
}
