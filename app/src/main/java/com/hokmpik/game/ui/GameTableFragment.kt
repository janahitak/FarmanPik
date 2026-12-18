package com.hokmpik.game.ui

import android.os.Bundle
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

class GameTableFragment : Fragment(), VisionModeListener, VolumeUpActionHandler {

    companion object {
        private const val ARG_BURN_MODE = "arg_burn_mode"
        private const val ARG_LOCAL_SEAT = "arg_local_seat"
        private const val ARG_PLAYER_NAMES = "arg_player_names"
        private const val ARG_PLAYER_EMOJIS = "arg_player_emojis"

        fun newInstance(
            burnModeCode: Int,
            localSeatIndex: Int = 0,
            playerNames: ArrayList<String> = arrayListOf("بازیکن ۱", "بازیکن ۲", "بازیکن ۳", "بازیکن ۴"),
            playerEmojis: ArrayList<String> = arrayListOf("🦁", "🦅", "🦊", "🐼")
        ) = GameTableFragment().apply {
            arguments = Bundle().apply {
                putInt(ARG_BURN_MODE, burnModeCode)
                putInt(ARG_LOCAL_SEAT, localSeatIndex)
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
    private var playerNames: List<String> = listOf("بازیکن ۱", "بازیکن ۲", "بازیکن ۳", "بازیکن ۴")
    private var playerEmojis: List<String> = listOf("🦁", "🦅", "🦊", "🐼")
    private var lastAnnouncedPhase: GamePhase? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentGameTableBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val activity = requireActivity() as MainActivity
        val modeCode = arguments?.getInt(ARG_BURN_MODE, 3) ?: 3
        val burnMode = JokerBurnMode.values().firstOrNull { it.code == modeCode } ?: JokerBurnMode.MODE_3

        localViewerIndex = (arguments?.getInt(ARG_LOCAL_SEAT, 0) ?: 0).coerceIn(0, 3)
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

        setupMatchWithProfiles(burnMode)
        renderGameState()
        onVisionModeChanged(activity.visionManager.isVisionMode)
    }

    private fun setupMatchWithProfiles(burnMode: JokerBurnMode) {
        engine.setupMatch(playerNames = playerNames, burnMode = burnMode)
        engine.state.players.forEachIndexed { idx, p ->
            p.emoji = playerEmojis.getOrElse(idx) { PlayerProfile.DEFAULT_EMOJI }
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
        if (state.phase == GamePhase.PLAYING &&
            state.round.currentTurnPlayer == localViewerIndex &&
            selectedCard != null
        ) {
            sendSelectedCardIfReady()
            return true
        }
        return false
    }

    private fun sendSelectedCardIfReady() {
        val activity = requireActivity() as MainActivity
        val card = selectedCard ?: return
        val state = engine.state
        if (state.phase != GamePhase.PLAYING) return

        val currentPlayer = state.round.currentTurnPlayer
        if (currentPlayer != localViewerIndex) return

        val foul = engine.playCard(currentPlayer, card)
        selectedCard = null

        if (activity.visionManager.isVisionMode) {
            if (foul != null) {
                activity.audioManager.playSequence(foul.audioFileName)
            } else {
                activity.audioManager.playSequence(
                    relativePlayerAudioFile(currentPlayer),
                    card.audioFileName,
                    "act_played.mp3"
                )
                announceTrickWinnerIfFinished()
            }
        }
        renderGameState()
    }

    private fun announceTrickWinnerIfFinished() {
        val activity = requireActivity() as MainActivity
        val winner = engine.state.round.lastTrickWinner ?: return
        if (engine.state.round.currentTrick.isEmpty()) {
            val audio = if (winner % 2 == localViewerIndex % 2) "act_win_my_team.mp3" else "act_win_opp_team.mp3"
            activity.audioManager.playSequence(audio)
        }
    }

    private fun renderGameState() {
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

        if (activity.visionManager.isVisionMode && lastAnnouncedPhase != state.phase) {
            when (state.phase) {
                GamePhase.RULER_PLAY_DECISION -> activity.audioManager.playSequence("evt_ruler_decision.mp3")
                GamePhase.PLAYING -> {
                    if (round.currentTurnPlayer == localViewerIndex) {
                        activity.audioManager.playSequence("act_your_turn.mp3")
                    }
                }
                else -> {}
            }
            lastAnnouncedPhase = state.phase
        }

        renderPhaseActions()
        renderHand()
    }

    private fun renderPhaseActions() {
        val activity = requireActivity() as MainActivity
        val panel = binding.phaseActionPanel
        panel.removeAllViews()

        when (engine.state.phase) {
            GamePhase.CHECK_RULER_SPADES -> {
                panel.visibility = View.VISIBLE
                addActionButton(panel, getString(R.string.btn_cancel_round), "btn_cancel_round.mp3") {
                    engine.resolveRulerNoSpades(cancelRound = true)
                    if (activity.visionManager.isVisionMode) activity.audioManager.playSequence("evt_round_cancelled.mp3")
                    renderGameState()
                }
                addActionButton(panel, "ادامهٔ دور", "btn_play_yes.mp3") {
                    engine.resolveRulerNoSpades(cancelRound = false)
                    renderGameState()
                }
            }
            GamePhase.BIDDING -> {
                panel.visibility = View.VISIBLE
                val currentBidder = engine.state.round.currentTurnPlayer
                binding.tvStatusBanner.text = "نوبت خواندن دست: ${formatPlayerDisplay(currentBidder)}"
                val rows = listOf((2..7).toList(), (8..13).toList())
                rows.forEach { bidRow ->
                    val row = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL }
                    bidRow.forEach { bidVal ->
                        val btn = Button(requireContext()).apply {
                            text = bidVal.toString()
                            minWidth = 0
                            minimumWidth = 0
                            setPadding(14, 8, 14, 8)
                        }
                        activity.visionManager.bindAccessibleButton(btn, activity.audioManager, "num_$bidVal.mp3") {
                            if (engine.submitBid(currentBidder, bidVal)) {
                                if (bidVal == 13 && activity.visionManager.isVisionMode) {
                                    activity.audioManager.playSequence("evt_lawrence.mp3")
                                }
                                renderGameState()
                            }
                        }
                        row.addView(btn)
                    }
                    panel.addView(row)
                }
            }
            GamePhase.CHOOSE_TRUMP -> {
                panel.visibility = View.VISIBLE
                val chooser = engine.state.round.bid10Or13Chooser ?: 0
                listOf(Suit.SPADES, Suit.HEARTS, Suit.DIAMONDS, Suit.CLUBS).forEach { suit ->
                    addActionButton(panel, "حکم ${suit.persianName}", "trump_${suit.audioKey}.mp3") {
                        engine.chooseTrump(chooser, suit)
                        renderGameState()
                    }
                }
            }
            GamePhase.RULER_PLAY_DECISION -> {
                panel.visibility = View.VISIBLE
                addActionButton(panel, getString(R.string.btn_play_yes), "btn_play_yes.mp3") {
                    engine.resolveRulerPlayDecision(playRound = true)
                    renderGameState()
                }
                addActionButton(panel, getString(R.string.btn_play_no), "btn_play_no.mp3") {
                    engine.resolveRulerPlayDecision(playRound = false)
                    if (activity.visionManager.isVisionMode) activity.audioManager.playSequence("evt_round_skipped.mp3")
                    renderGameState()
                }
            }
            GamePhase.SCORING -> {
                panel.visibility = View.VISIBLE
                addActionButton(panel, "شروع دور تازه", "act_new_round.mp3") {
                    engine.startNewRound()
                    if (activity.visionManager.isVisionMode) activity.audioManager.playSequence("act_new_round.mp3")
                    renderGameState()
                }
            }
            GamePhase.GAME_OVER -> {
                panel.visibility = View.VISIBLE
                addActionButton(panel, getString(R.string.btn_play_again), "btn_start.mp3") {
                    setupMatchWithProfiles(engine.state.jokerBurnMode)
                    renderGameState()
                }
            }
            else -> {
                panel.visibility = View.GONE
            }
        }
    }

    private fun addActionButton(parent: LinearLayout, label: String, audioFile: String, onClick: () -> Unit) {
        val activity = requireActivity() as MainActivity
        val btn = Button(requireContext()).apply {
            text = label
            textSize = 15f
        }
        activity.visionManager.bindAccessibleButton(btn, activity.audioManager, audioFile, onClick)
        parent.addView(btn)
    }

    private fun renderHand() {
        val activity = requireActivity() as MainActivity
        val player = engine.state.players.getOrNull(localViewerIndex) ?: return
        cardAdapter.submitData(player.hand.toList(), selectedCard?.id, activity.visionManager.isVisionMode)
    }

    override fun onVisionModeChanged(isVisionMode: Boolean) {
        val textColor = ContextCompat.getColor(
            requireContext(),
            if (isVisionMode) R.color.vision_text else R.color.normal_text
        )
        binding.tvScoreBoard.setTextColor(textColor)
        binding.tvRoundInfo.setTextColor(textColor)
        binding.tvStatusBanner.setTextColor(textColor)
        binding.tvCenterTrick.setTextColor(textColor)
        binding.tvHandLabel.setTextColor(textColor)
        binding.btnSendCard.visibility = View.VISIBLE
        renderHand()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
