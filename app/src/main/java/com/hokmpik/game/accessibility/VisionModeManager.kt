package com.hokmpik.game.accessibility

import android.content.Context
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import com.hokmpik.game.audio.AudioManager

class VisionModeManager(context: Context) {

    companion object {
        private const val PREFS_NAME = "hokm_pik_prefs"
        private const val KEY_ONBOARDING_DONE = "onboarding_done"
        private const val KEY_VISION_MODE = "vision_mode_enabled"
        private const val DOUBLE_TAP_WINDOW_MS = 1200L
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var isOnboardingCompleted: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_DONE, false)
        set(value) = prefs.edit().putBoolean(KEY_ONBOARDING_DONE, value).apply()

    var isVisionMode: Boolean
        get() = prefs.getBoolean(KEY_VISION_MODE, false)
        set(value) = prefs.edit().putBoolean(KEY_VISION_MODE, value).apply()

    fun toggleVisionMode(): Boolean {
        val next = !isVisionMode
        isVisionMode = next
        return next
    }

    fun bindAccessibleButton(
        view: View,
        audioManager: AudioManager,
        audioFileName: String,
        onExecute: () -> Unit
    ) {
        var lastTapTime = 0L
        view.setOnClickListener {
            if (!isVisionMode) {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onExecute()
                return@setOnClickListener
            }
            val now = SystemClock.elapsedRealtime()
            if (now - lastTapTime <= DOUBLE_TAP_WINDOW_MS) {
                lastTapTime = 0L
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onExecute()
            } else {
                lastTapTime = now
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                audioManager.speakImmediate(audioFileName)
            }
        }
    }

    /**
     * Vision-Mode two-tap binding for secondary buttons that do not have a bundled MP3 clip.
     * First tap announces the Persian label via TalkBack + tactile feedback; second tap executes.
     */
    fun bindAccessibleButtonWithAnnouncement(
        view: View,
        announcementText: String,
        onExecute: () -> Unit
    ) {
        var lastTapTime = 0L
        view.setOnClickListener {
            if (!isVisionMode) {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onExecute()
                return@setOnClickListener
            }
            val now = SystemClock.elapsedRealtime()
            if (now - lastTapTime <= DOUBLE_TAP_WINDOW_MS) {
                lastTapTime = 0L
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onExecute()
            } else {
                lastTapTime = now
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                it.announceForAccessibility("$announcementText. برای اجرا دوباره لمس کنید")
            }
        }
    }
}
