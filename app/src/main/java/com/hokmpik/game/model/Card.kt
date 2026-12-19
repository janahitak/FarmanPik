package com.hokmpik.game.model

enum class Suit(val persianName: String, val symbol: String, val audioKey: String) {
    SPADES("پیک", "♠", "spades"),
    CLUBS("گشنیز", "♣", "clubs"),
    HEARTS("دل", "♥", "hearts"),
    DIAMONDS("خشت", "♦", "diamonds"),
    JOKER("جوکر", "★", "joker");

    fun isRed(): Boolean = this == HEARTS || this == DIAMONDS
}

enum class Rank(val value: Int, val persianName: String, val shortLabel: String) {
    TWO(2, "دو", "۲"),
    THREE(3, "سه", "۳"),
    FOUR(4, "چهار", "۴"),
    FIVE(5, "پنج", "۵"),
    SIX(6, "شش", "۶"),
    SEVEN(7, "هفت", "۷"),
    EIGHT(8, "هشت", "۸"),
    NINE(9, "نه", "۹"),
    TEN(10, "ده", "۱۰"),
    JACK(11, "سرباز", "سرباز"),
    QUEEN(12, "بی‌بی", "بی‌بی"),
    KING(13, "شاه", "شاه"),
    ACE(14, "تک", "تک"),
    JOKER_BW(15, "جوکر سیاه‌وسفید", "جوکر"),
    JOKER_COLOR(16, "سرجوکر", "سرجوکر")
}

data class Card(
    val suit: Suit,
    val rank: Rank
) {
    val id: String
        get() = when (rank) {
            Rank.JOKER_BW -> "JOKER_BW"
            Rank.JOKER_COLOR -> "JOKER_COLOR"
            else -> "${suit.name}_${rank.value}"
        }

    val isBwJoker: Boolean get() = rank == Rank.JOKER_BW
    val isColorJoker: Boolean get() = rank == Rank.JOKER_COLOR
    val isAnyJoker: Boolean get() = isBwJoker || isColorJoker

    val persianName: String
        get() = when (rank) {
            Rank.JOKER_BW -> "جوکر سیاه‌وسفید"
            Rank.JOKER_COLOR -> "سرجوکر"
            else -> "${rank.persianName} ${suit.persianName}"
        }

    val audioFileName: String
        get() = when (rank) {
            Rank.JOKER_BW -> "c_joker_bw.mp3"
            Rank.JOKER_COLOR -> "c_joker_color.mp3"
            else -> "c_${suit.audioKey}_${rank.value}.mp3"
        }

    companion object {
        fun fromId(cardId: String): Card? {
            if (cardId == "JOKER_BW") return Card(Suit.JOKER, Rank.JOKER_BW)
            if (cardId == "JOKER_COLOR") return Card(Suit.JOKER, Rank.JOKER_COLOR)
            val parts = cardId.split("_")
            if (parts.size != 2) return null
            val suit = Suit.values().firstOrNull { it.name == parts[0] } ?: return null
            val rankVal = parts[1].toIntOrNull() ?: return null
            val rank = Rank.values().firstOrNull { it.value == rankVal } ?: return null
            return Card(suit, rank)
        }

        fun createStandardDeck(): List<Card> {
            val deck = mutableListOf<Card>()
            val regularRanks = listOf(
                Rank.TWO, Rank.THREE, Rank.FOUR, Rank.FIVE, Rank.SIX, Rank.SEVEN,
                Rank.EIGHT, Rank.NINE, Rank.TEN, Rank.JACK, Rank.QUEEN, Rank.KING, Rank.ACE
            )
            for (suit in listOf(Suit.SPADES, Suit.CLUBS, Suit.HEARTS, Suit.DIAMONDS)) {
                for (rank in regularRanks) {
                    if ((suit == Suit.HEARTS || suit == Suit.DIAMONDS) && rank == Rank.TWO) {
                        continue
                    }
                    deck.add(Card(suit, rank))
                }
            }
            deck.add(Card(Suit.JOKER, Rank.JOKER_BW))
            deck.add(Card(Suit.JOKER, Rank.JOKER_COLOR))
            return deck
        }
    }
}
