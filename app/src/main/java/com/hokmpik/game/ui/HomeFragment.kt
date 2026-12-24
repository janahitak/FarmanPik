package com.hokmpik.game.ui

import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.fragment.app.Fragment
import com.hokmpik.game.R
import com.hokmpik.game.databinding.FragmentHomeBinding
import com.hokmpik.game.model.PlayerProfile
import com.hokmpik.game.model.PlayerProfilePrefs

class HomeFragment : Fragment(), VisionModeListener {

    private var _binding: FragmentHomeBinding? = null
    private val binding get() = _binding!!

    private lateinit var profilePrefs: PlayerProfilePrefs
    private var selectedEmoji: String = PlayerProfile.DEFAULT_EMOJI
    private val emojiButtons = mutableListOf<Pair<String, Button>>()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val activity = requireActivity() as MainActivity
        profilePrefs = PlayerProfilePrefs(requireContext())

        val savedProfile = profilePrefs.load()
        binding.etPlayerName.setText(savedProfile.name)
        selectedEmoji = savedProfile.emoji
        buildEmojiPicker()

        activity.visionManager.bindAccessibleButton(
            binding.btnHostGame,
            activity.audioManager,
            "btn_host.mp3"
        ) {
            saveCurrentProfile()
            activity.navigateTo(LobbyFragment.newInstance(isHost = true))
        }

        activity.visionManager.bindAccessibleButton(
            binding.btnJoinGame,
            activity.audioManager,
            "btn_join.mp3"
        ) {
            saveCurrentProfile()
            activity.navigateTo(LobbyFragment.newInstance(isHost = false))
        }

        onVisionModeChanged(activity.visionManager.isVisionMode)
    }

    private fun buildEmojiPicker() {
        val row = binding.emojiPickerRow
        row.removeAllViews()
        emojiButtons.clear()

        val density = resources.displayMetrics.density
        val sizePx = (52 * density).toInt()
        val marginPx = (8 * density).toInt()

        PlayerProfile.PRESET_EMOJIS.forEach { avatar ->
            val btn = Button(requireContext()).apply {
                text = avatar.emoji
                textSize = 20f
                contentDescription = "انتخاب ${avatar.persianDescription}"
                setPadding(0, 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    marginEnd = marginPx
                }
                setOnClickListener {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    selectedEmoji = avatar.emoji
                    saveCurrentProfile()
                    updateEmojiHighlights()
                    announceForAccessibility("${avatar.persianDescription} انتخاب شد")
                }
            }
            emojiButtons.add(avatar.emoji to btn)
            row.addView(btn)
        }
        updateEmojiHighlights()
    }

    private fun updateEmojiHighlights() {
        val ctx = context ?: return
        val isVision = (activity as? MainActivity)?.visionManager?.isVisionMode == true
        val normalBg = ContextCompat.getColor(ctx, if (isVision) R.color.vision_surface else R.color.normal_surface)

        emojiButtons.forEach { (emoji, btn) ->
            val isSelected = emoji == selectedEmoji
            if (isSelected) {
                btn.backgroundTintList = null
                btn.setBackgroundResource(R.drawable.bg_emoji_selected)
            } else {
                btn.backgroundTintList = null
                btn.setBackgroundColor(normalBg)
            }
            btn.isSelected = isSelected
            ViewCompat.setStateDescription(btn, if (isSelected) "انتخاب‌شده" else null)
        }
    }

    private fun saveCurrentProfile(): PlayerProfile {
        val rawName = binding.etPlayerName.text?.toString()
        val saved = profilePrefs.save(rawName, selectedEmoji)
        if (binding.etPlayerName.text?.toString()?.trim().isNullOrEmpty()) {
            binding.etPlayerName.setText(saved.name)
        }
        return saved
    }

    override fun onVisionModeChanged(isVisionMode: Boolean) {
        val ctx = requireContext()
        val textColor = ContextCompat.getColor(ctx, if (isVisionMode) R.color.vision_text else R.color.normal_text)
        val inputBg = ContextCompat.getColor(ctx, if (isVisionMode) R.color.vision_surface else R.color.normal_surface)

        binding.tvProfileTitle.setTextColor(textColor)
        binding.tvEmojiLabel.setTextColor(textColor)
        binding.tvHomeQuestion.setTextColor(textColor)
        binding.tvHomeQuestion.textSize = if (isVisionMode) 22f else 20f

        binding.etPlayerName.setTextColor(textColor)
        binding.etPlayerName.setBackgroundColor(inputBg)
        updateEmojiHighlights()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
