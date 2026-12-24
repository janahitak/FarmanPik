package com.hokmpik.game.ui

import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.RecyclerView
import com.hokmpik.game.R
import com.hokmpik.game.databinding.ItemCardBinding
import com.hokmpik.game.model.Card

class CardAdapter(
    private val onCardClicked: (Card) -> Unit
) : RecyclerView.Adapter<CardAdapter.CardViewHolder>() {

    private var cards: List<Card> = emptyList()
    private var selectedCardId: String? = null
    private var isVisionMode: Boolean = false

    fun submitData(newCards: List<Card>, selectedId: String?, visionMode: Boolean) {
        cards = newCards
        selectedCardId = selectedId
        isVisionMode = visionMode
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CardViewHolder {
        val binding = ItemCardBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return CardViewHolder(binding)
    }

    override fun getItemCount(): Int = cards.size

    override fun onBindViewHolder(holder: CardViewHolder, position: Int) {
        holder.bind(cards[position])
    }

    inner class CardViewHolder(private val binding: ItemCardBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(card: Card) {
            val ctx = binding.root.context
            val isSelected = card.id == selectedCardId

            binding.tvCardSymbol.text = card.suit.symbol
            binding.tvCardRank.text = card.rank.shortLabel
            binding.tvCardFullName.text = card.persianName

            if (isSelected) {
                binding.cardContainer.setBackgroundResource(R.drawable.bg_card_selected)
                binding.cardContainer.translationY = -14f
            } else {
                binding.cardContainer.setBackgroundResource(
                    if (isVisionMode) R.drawable.bg_card_vision else R.drawable.bg_card_normal
                )
                binding.cardContainer.translationY = 0f
            }

            val textColor = when {
                isSelected || isVisionMode -> ContextCompat.getColor(ctx, R.color.vision_text)
                card.suit.isRed() -> ContextCompat.getColor(ctx, R.color.normal_card_text_red)
                else -> ContextCompat.getColor(ctx, R.color.normal_card_text_black)
            }
            binding.tvCardSymbol.setTextColor(textColor)
            binding.tvCardRank.setTextColor(textColor)
            binding.tvCardFullName.setTextColor(textColor)

            binding.tvCardSymbol.textSize = if (isVisionMode) 26f else 22f
            binding.tvCardRank.textSize = if (isVisionMode) 19f else 17f
            binding.tvCardFullName.textSize = if (isVisionMode) 14f else 12f

            // Merge TalkBack announcement into a single coherent Persian label with selection state
            binding.root.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            binding.tvCardSymbol.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            binding.tvCardRank.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            binding.tvCardFullName.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            binding.root.contentDescription = if (isSelected) {
                "${card.persianName}، انتخاب‌شده"
            } else {
                card.persianName
            }
            ViewCompat.setStateDescription(binding.root, if (isSelected) "انتخاب‌شده" else null)

            binding.root.setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onCardClicked(card)
            }
        }
    }
}
