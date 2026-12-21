package com.hokmpik.game.model

import android.content.Context

enum class JokerBurnMode(val code: Int) {
    MODE_1(1),
    MODE_2(2),
    MODE_3(3)
}

enum class GamePhase {
    LOBBY,
    DEALING,
    CHECK_RULER_SPADES,
    BIDDING,
    CHOOSE_TRUMP,
    RULER_PLAY_DECISION,
    PLAYING,
    SCORING,
    GAME_OVER
}

enum class FoulType(val persianMessage: String, val audioFileName: String) {
    SUIT_FOUL("خطای خال رخ داد، دور پایان یافت", "foul_suit.mp3"),
    JOKER_LEAD_FOUL("خطای آغاز با جوکر، دور پایان یافت", "foul_joker_lead.mp3"),
    COLOR_JOKER_ORDER_FOUL("خطای سرجوکر، دور پایان یافت", "foul_color_joker.mp3")
}

data class TrickCard(
    val playerIndex: Int,
    val card: Card
)

data class Player(
    val index: Int,
    var name: String,
    val hand: MutableList<Card> = mutableListOf(),
    var emoji: String = PlayerProfile.DEFAULT_EMOJI
) {
    val teamId: Int get() = index % 2
    val displayLabel: String get() = "$emoji $name"
}

data class LobbySeat(
    val seatIndex: Int,
    val name: String,
    val emoji: String,
    val connected: Boolean
) {
    val teamId: Int get() = seatIndex % 2
    val teamPersianName: String get() = if (teamId == 0) "تیم الف" else "تیم ب"
}

data class DiscoveredHost(
    val ip: String,
    val port: Int,
    val hostName: String,
    val hostEmoji: String,
    val connectedCount: Int,
    val maxPlayers: Int,
    val lastSeenMs: Long
)

data class GameStateSnapshot(
    val phase: String,
    val roundNumber: Int,
    val dealerIndex: Int,
    val rulerIndex: Int,
    val trumpSuit: String,
    val currentTurnPlayer: Int,
    val trickNumber: Int,
    val teamScores: List<Int>,
    val teamBids: List<Int>,
    val teamTricksWon: List<Int>,
    val isLawrence: Boolean,
    val bid10Or13Chooser: Int,
    val winningTeam: Int,
    val lastTrickWinner: Int,
    val lastFoul: String,
    val lastPlayedBy: Int,
    val lastPlayedCardId: String,
    val lastEventAudio: String,
    val statusMessage: String,
    val myHand: List<String>,
    val currentTrick: List<Pair<Int, String>>,
    val disconnectedSeats: List<Int> = emptyList()
)

data class EmojiAvatar(
    val emoji: String,
    val persianDescription: String
)

data class PlayerProfile(
    val name: String,
    val emoji: String
) {
    companion object {
        const val MAX_NAME_LENGTH = 16
        const val DEFAULT_NAME = "بازیکن"
        const val DEFAULT_EMOJI = "🦁"

        val PRESET_EMOJIS: List<EmojiAvatar> = listOf(
            EmojiAvatar("🦁", "آواتار شیر"),
            EmojiAvatar("🦅", "آواتار عقاب"),
            EmojiAvatar("🦊", "آواتار روباه"),
            EmojiAvatar("🐼", "آواتار پاندا"),
            EmojiAvatar("🐯", "آواتار ببر"),
            EmojiAvatar("🐺", "آواتار گرگ"),
            EmojiAvatar("🦉", "آواتار جغد"),
            EmojiAvatar("🐬", "آواتار دلفین"),
            EmojiAvatar("👑", "آواتار تاج"),
            EmojiAvatar("🎯", "آواتار هدف")
        )

        fun sanitizeName(raw: String?, fallback: String = DEFAULT_NAME): String {
            val cleaned = (raw ?: "")
                .replace("\r", " ")
                .replace("\n", " ")
                .trim()
                .take(MAX_NAME_LENGTH)
            return if (cleaned.isEmpty()) fallback else cleaned
        }

        fun sanitizeEmoji(raw: String?): String {
            val trimmed = (raw ?: "").trim()
            return if (PRESET_EMOJIS.any { it.emoji == trimmed }) trimmed else DEFAULT_EMOJI
        }
    }
}

class PlayerProfilePrefs(context: Context) {
    companion object {
        private const val PREFS_NAME = "hokm_pik_profile_prefs"
        private const val KEY_PLAYER_NAME = "player_name"
        private const val KEY_PLAYER_EMOJI = "player_emoji"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): PlayerProfile {
        val name = PlayerProfile.sanitizeName(prefs.getString(KEY_PLAYER_NAME, null))
        val emoji = PlayerProfile.sanitizeEmoji(prefs.getString(KEY_PLAYER_EMOJI, null))
        return PlayerProfile(name = name, emoji = emoji)
    }

    fun save(rawName: String?, rawEmoji: String?): PlayerProfile {
        val profile = PlayerProfile(
            name = PlayerProfile.sanitizeName(rawName),
            emoji = PlayerProfile.sanitizeEmoji(rawEmoji)
        )
        prefs.edit()
            .putString(KEY_PLAYER_NAME, profile.name)
            .putString(KEY_PLAYER_EMOJI, profile.emoji)
            .apply()
        return profile
    }
}

data class RoundState(
    val roundNumber: Int = 1,
    val dealerIndex: Int = 0,
    val rulerIndex: Int = 1,
    var trumpSuit: Suit = Suit.SPADES,
    var trumpBidLevel: Int = 0,
    val playerBids: MutableMap<Int, Int> = mutableMapOf(),
    val teamBids: IntArray = intArrayOf(0, 0),
    val teamTricksWon: IntArray = intArrayOf(0, 0),
    var isLawrence: Boolean = false,
    var lawrenceTeam: Int? = null,
    var bid10Or13Chooser: Int? = null,
    var currentTurnPlayer: Int = 1,
    var trickNumber: Int = 1,
    val currentTrick: MutableList<TrickCard> = mutableListOf(),
    var bwJokerPlayed: Boolean = false,
    var lastFoul: FoulType? = null,
    var foulOffendingTeam: Int? = null,
    var lastTrickWinner: Int? = null
)

data class MatchState(
    var phase: GamePhase = GamePhase.LOBBY,
    var jokerBurnMode: JokerBurnMode = JokerBurnMode.MODE_3,
    val players: MutableList<Player> = mutableListOf(),
    val teamScores: IntArray = intArrayOf(0, 0),
    val teamClearedMandatoryEight: BooleanArray = booleanArrayOf(false, false),
    var lastDealerTeam: Int = 0,
    var round: RoundState = RoundState(),
    var winningTeam: Int? = null,
    var isInTieBreak: Boolean = false,
    var statusMessage: String = ""
) {
    companion object {
        const val TARGET_SCORE = 54
        const val TIE_BREAK_MARGIN = 5
    }

    fun getRelativePlayerNumber(viewerIndex: Int, targetIndex: Int): Int {
        return ((targetIndex - viewerIndex + 4) % 4) + 1
    }

    fun getRelativePlayerPersian(viewerIndex: Int, targetIndex: Int): String {
        return when (getRelativePlayerNumber(viewerIndex, targetIndex)) {
            1 -> "شماره یک"
            2 -> "شماره دو"
            3 -> "شماره سه"
            else -> "شماره چهار"
        }
    }
}
