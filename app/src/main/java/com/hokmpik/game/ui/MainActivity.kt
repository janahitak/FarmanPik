package com.hokmpik.game.ui

import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import com.hokmpik.game.R
import com.hokmpik.game.accessibility.VisionModeManager
import com.hokmpik.game.audio.AudioManager
import com.hokmpik.game.databinding.ActivityMainBinding
import com.hokmpik.game.network.LocalGameClient
import com.hokmpik.game.network.LocalGameServer

interface VisionModeListener {
    fun onVisionModeChanged(isVisionMode: Boolean)
}

interface VolumeUpActionHandler {
    fun onVolumeUpPressed(): Boolean
}

class MainActivity : AppCompatActivity() {

    lateinit var binding: ActivityMainBinding
    lateinit var visionManager: VisionModeManager
    lateinit var audioManager: AudioManager

    var activeServer: LocalGameServer? = null
    var activeClient: LocalGameClient? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Android 15 (API 35+) enforces edge-to-edge; apply safe system-bar & cutout padding
        ViewCompat.setOnApplyWindowInsetsListener(binding.rootContainer) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            windowInsets
        }

        visionManager = VisionModeManager(this)
        audioManager = AudioManager(this)

        visionManager.bindAccessibleButton(
            view = binding.btnVisionToggle,
            audioManager = audioManager,
            audioFileName = "btn_vision.mp3"
        ) {
            val enabled = visionManager.toggleVisionMode()
            binding.btnVisionToggle.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            applyThemeToShell()
            notifyActiveFragment()
            val announcement = if (enabled) "حالت بینایی روشن شد" else "حالت بینایی خاموش شد"
            binding.btnVisionToggle.announceForAccessibility(announcement)
        }

        applyThemeToShell()

        if (savedInstanceState == null) {
            if (!visionManager.isOnboardingCompleted) {
                navigateTo(OnboardingFragment(), addToBackStack = false)
            } else {
                navigateTo(HomeFragment(), addToBackStack = false)
            }
        }
    }

    fun closeNetworkSession() {
        activeServer?.stop()
        activeServer = null
        activeClient?.disconnect()
        activeClient = null
    }

    fun navigateTo(fragment: Fragment, addToBackStack: Boolean = true) {
        val tx = supportFragmentManager.beginTransaction()
            .replace(R.id.fragmentContainer, fragment)
        if (addToBackStack) tx.addToBackStack(null)
        tx.commit()
    }

    fun applyThemeToShell() {
        val isVision = visionManager.isVisionMode
        val bgColor = ContextCompat.getColor(this, if (isVision) R.color.vision_bg else R.color.normal_bg)
        val titleColor = ContextCompat.getColor(this, if (isVision) R.color.vision_text else R.color.normal_text)
        binding.rootContainer.setBackgroundColor(bgColor)
        binding.tvAppTitle.setTextColor(titleColor)
        val stateLabel = if (isVision) "روشن" else "خاموش"
        binding.btnVisionToggle.contentDescription = "${getString(R.string.btn_vision_label)}، وضعیت: $stateLabel"
        ViewCompat.setStateDescription(binding.btnVisionToggle, stateLabel)
    }

    private fun notifyActiveFragment() {
        val current = supportFragmentManager.findFragmentById(R.id.fragmentContainer)
        if (current is VisionModeListener) {
            current.onVisionModeChanged(visionManager.isVisionMode)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP && visionManager.isVisionMode) {
            val current = supportFragmentManager.findFragmentById(R.id.fragmentContainer)
            if (current is VolumeUpActionHandler && current.onVolumeUpPressed()) {
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        super.onDestroy()
        closeNetworkSession()
        audioManager.stopAll()
    }
}
